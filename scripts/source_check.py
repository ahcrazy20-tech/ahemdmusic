#!/usr/bin/env python3
"""Deeper check of the *sources* (server_check.py only reads the first bytes).

Answers three questions: does "This phone" (the same request NewPipe Extractor makes)
get a whole song or only the first MiB, how much of SoundCloud still has the plain mp3
the app needs, and what cnv.cx's "320" file really is.
"""
import concurrent.futures as cf, json, os, re, subprocess, sys, urllib.parse, urllib.request
from server_check import req, jget, UA

VUA = "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; GB)"
MIB = 1024 * 1024


def fetch(url, headers=None, start=0, size=65536):
    h = {"Range": f"bytes={start}-{start + size - 1}", **(headers or {})}
    c, hd, b = req(url, headers=h, timeout=20)
    return c, len(b), (hd.get("Content-Range") if hd else None)


def youtube(vid):
    client = {"clientName": "VISIONOS", "clientVersion": "1.04", "clientScreen": "WATCH", "platform": "MOBILE",
              "deviceMake": "Apple", "deviceModel": "RealityDevice17,1", "osName": "visionOS",
              "osVersion": "26.6.0.23O770", "hl": "en", "gl": "EG", "utcOffsetMinutes": 0}
    ctx = {"context": {"client": client, "request": {"internalExperimentFlags": [], "useSsl": True},
                       "user": {"lockedSafetyMode": False}}}
    h = {"User-Agent": VUA, "Content-Type": "application/json", "X-Goog-Api-Format-Version": "2"}
    _, _, b = req("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false", json.dumps(ctx).encode(), h)
    client["visitorData"] = json.loads(b)["responseContext"]["visitorData"]
    body = json.dumps({**ctx, "videoId": vid, "contentCheckOk": True, "racyCheckOk": True}).encode()
    r = urllib.request.Request(f"https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false&id={vid}", body, h)
    j = json.load(urllib.request.urlopen(r, timeout=20))
    st, sd = j.get("playabilityStatus", {}), j.get("streamingData", {})
    print(f"YT {vid}: {st.get('status')} {st.get('reason', '')} hls={'hlsManifestUrl' in sd}")
    for f in sd.get("adaptiveFormats", []):
        if not f["mimeType"].startswith("audio"): continue
        u, n = f.get("url"), int(f.get("contentLength", 0))
        line = f"  itag {f['itag']} {f['mimeType'][:32]} avg {f.get('averageBitrate', 0) // 1000}k size {n}"
        if u:
            line += f" | start {fetch(u, {'User-Agent': VUA})[0]}"
            line += f" | after 1 MiB {fetch(u, {'User-Agent': VUA}, MIB + 200000)[0]} | end {fetch(u, {'User-Agent': VUA}, max(0, n - 65536))[0]}"
        print(line)
    if sd.get("hlsManifestUrl"):
        c, _, m = req(sd["hlsManifestUrl"], headers={"User-Agent": VUA})
        for l in re.findall(r"#EXT-X-MEDIA:.*TYPE=AUDIO.*", m.decode("utf8", "replace")):
            u = re.search(r'URI="([^"]+)"', l)
            if not u: continue
            _, _, p = req(u[1], headers={"User-Agent": VUA})
            seg = [x for x in p.decode("utf8", "replace").splitlines() if x and x[0] != "#"]
            if "itag/234" in u[1]: assemble("YT234", u[1], {"User-Agent": VUA})
            if seg: print(f"  HLS {re.search(r'itag/([0-9]+)', u[1])[1]}: {len(seg)} parts, last part http {fetch(urllib.parse.urljoin(u[1], seg[-1]), {'User-Agent': VUA})[0]}")


def assemble(name, url, headers):
    """Joins the parts of an HLS playlist the way the app does, then asks ffmpeg if it is a whole song."""
    _, _, p = req(url, headers=headers)
    lines = p.decode("utf8", "replace").splitlines()
    print(f"{name} playlist: {[l[:110] for l in lines[:9]]}")
    m = next((re.search(r'URI="([^"]+)"', l)[1] for l in lines if l.startswith("#EXT-X-MAP")), None)
    seg = ([m] if m else []) + [x for x in lines if x and x[0] != "#"]
    want = sum(float(l[8:].split(",")[0]) for l in lines if l.startswith("#EXTINF:"))
    def get(x):
        r = urllib.request.Request(urllib.parse.urljoin(url, x), headers={"User-Agent": UA, **headers})
        return urllib.request.urlopen(r, timeout=20).read()
    def again(x):
        for i in range(3):      # the test machine loses its network now and then
            try: return get(x)
            except OSError:
                if i == 2: raise
    with cf.ThreadPoolExecutor(4) as ex: parts = list(ex.map(again, seg))
    print(f"{name} first bytes {parts[0][:24].hex()} / {parts[1][:24].hex()}")
    fn = name.replace(" ", "_") + ".bin"
    open(fn, "wb").write(b"".join(parts))
    r = subprocess.run(["ffmpeg", "-v", "error", "-stats", "-i", fn, "-f", "null", "-"], capture_output=True, text=True)
    q = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "stream=codec_name,profile,sample_rate,bit_rate:format=format_name", "-of", "csv", fn], capture_output=True, text=True)
    print(f"{name} joined {sum(map(len, parts))} bytes, {want:.0f}s expected = {sum(map(len, parts)) * 8 / 1000 / want:.0f}k; {q.stdout.split()} decoded: {r.stderr.strip()[-160:]!r}")
    # the same song through the app's own code (scripts/JoinCheck.kt)
    if os.path.exists("join.jar"):
        j = subprocess.run(["java", "-jar", "join.jar", url, fn + ".m4a"], capture_output=True, text=True,
                           env={**os.environ, "JOIN_UA": headers.get("User-Agent", UA)})
        q = subprocess.run(["ffprobe", "-v", "warning", "-show_entries", "stream=codec_name,sample_rate,duration,bit_rate", "-of", "csv", fn + ".m4a"], capture_output=True, text=True)
        d = subprocess.run(["ffmpeg", "-v", "warning", "-ss", "100", "-i", fn + ".m4a", "-f", "null", "-"], capture_output=True, text=True)
        print(f"{name} APP {j.stdout.strip()} {j.stderr.strip()[-200:]} | {q.stdout.strip()} {q.stderr.strip()} | problems after a jump: {d.stderr.strip()[-200:]!r}")


def soundcloud():
    c, _, h = req("https://soundcloud.com/")
    cid = None
    page = h.decode("utf8", "replace")
    old = re.findall(r'src="(https://[a-z0-9\-.]*sndcdn\.com/assets/[^"]+\.js)"', page)   # what the app looks for
    every = re.findall(r'(?:src|href)="([^"]+\.js[^"]*)"', page)
    print(f"SC page: http {c}, {len(page)} chars, {len(old)} scripts the app knows, {len(every)} in all, e.g. {every[-2:]}")
    m = re.search(r'client_?id"?\s*[:=]\s*"([a-zA-Z0-9]{20,60})"', page, re.I)
    m2 = re.search(r'"hydratable":"apiClient","data":\{"id":"([a-zA-Z0-9]{20,60})"', page)
    if m or m2: cid = (m or m2)[1]; print("SC: id is in the page itself, old pattern:", bool(m))
    for s in [] if cid else [urllib.parse.urljoin("https://soundcloud.com/", x) for x in reversed(every)]:
        # bundles can be larger than server_check's read limit
        js = urllib.request.urlopen(urllib.request.Request(s, headers={"User-Agent": UA}), timeout=20).read().decode("utf8", "replace")
        m = re.search(r'client_id\s*[:=]\s*"([a-zA-Z0-9]{20,60})"', js)
        if m: cid = m[1]; break
    if not cid: return print("SC: no client id")
    for q in ("عمرو دياب", "ام كلثوم", "مهرجانات", "lofi", "tamer hosny"):
        u = f"https://api-v2.soundcloud.com/search/tracks?q={urllib.parse.quote(q)}&client_id={cid}&limit=20"
        d = json.loads(urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": UA}), timeout=20).read())["collection"]
        tr = [[(t["format"]["protocol"], t.get("preset", "")) for t in (x.get("media") or {}).get("transcodings", [])] for x in d]
        kinds = {}
        for t in tr:
            for k in set(t): kinds[k] = kinds.get(k, 0) + 1
        full = [x for x in d if not any(t.get("snipped") for t in x["media"]["transcodings"])]
        print(f"SC {q}: {len(d) - len(full)} are 30 s previews")
        for want in ("aac_160k", "aac_96k"):
            t = next((t for x in full for t in x["media"]["transcodings"] if t.get("preset") == want and t["format"]["protocol"] == "hls"), None)
            if t and q in ("lofi", "tamer hosny"):
                c, r = jget(f"{t['url']}?client_id={cid}")
                print(f"SC {want}: {t['url'][-12:]} http {c} {str((r or {}).get('url'))[:90]}")
                if r and r.get("url"): safe(assemble, f"SC {want} {q[:4]}", r["url"], {})
        print(f"SC {q}: {len(d)} songs, plain mp3 {sum(any(p == 'progressive' for p, _ in t) for t in tr)}, {kinds}")


def archive():
    for q in ("ام كلثوم", "عبد الحليم", "umm kulthum", "arabic music"):
        for extra in ("", " AND format:(FLAC)"):
            _, j = jget("https://archive.org/advancedsearch.php?rows=0&output=json&q=" +
                        urllib.parse.quote(f"mediatype:(audio) AND ({q}){extra}"), 25)
            print(f"IA {q}{extra}: {(j or {}).get('response', {}).get('numFound')}")


def cnvcx():
    ref = {"Referer": "https://mp3youtube.cc/", "Origin": "https://mp3youtube.cc"}
    _, j = jget("https://cnv.cx/v2/sanity/key?id=dQw4w9WgXcQ", 15, ref)
    f = urllib.parse.urlencode({"link": "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "format": "mp3",
                                "audioBitrate": "320", "videoQuality": "1080", "vCodec": "h264"}).encode()
    _, _, b = req("https://cnv.cx/v2/converter", f, {**ref, "key": j["key"], "Content-Type": "application/x-www-form-urlencoded"}, 60)
    data = urllib.request.urlopen(urllib.request.Request(json.loads(b)["url"], headers={"User-Agent": UA, **ref}), timeout=60).read()
    print(f"cnv.cx: {len(data)} bytes for a 213 s song = {len(data) * 8 // 213000} kbps")
    open("cnvcx.mp3", "wb").write(data)


def safe(f, *a):
    try: f(*a)
    except Exception as e: print(f"{f.__name__} {a}: {e!r}"[:200])


if __name__ == "__main__":
    only = sys.argv[1:]
    with cf.ThreadPoolExecutor(5) as ex:
        for v in ("dQw4w9WgXcQ", "kJQP7kiw5Fk"):
            if not only or "youtube" in only: ex.submit(safe, youtube, v)
        for g in (soundcloud, archive, cnvcx):
            if not only or g.__name__ in only: ex.submit(safe, g)
