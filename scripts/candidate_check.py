#!/usr/bin/env python3
"""Tries download sites Tarab does not use yet, with whole songs.

server_check.py only reads the first bytes. Here the whole file is fetched and measured
with ffprobe, because a converter that answers with a cut, silent or wrong song is worse
than none. Only sites that answer without a borrowed key or a human check are tried.
"""
import concurrent.futures as cf, json, subprocess, tempfile, time, urllib.parse, urllib.request
from server_check import req, jget, UA, CTX

# video id -> length in seconds (None = only print it)
SONGS = {"dQw4w9WgXcQ": 213, "kJQP7kiw5Fk": 282, "EgmXTmj62ic": None}
W = "https://www.youtube.com/watch?v="


def q(**k): return urllib.parse.urlencode(k)


def link_in(d, depth=0):
    """The first download address anywhere in a JSON answer."""
    if depth > 6 or not isinstance(d, (dict, list)): return None
    if isinstance(d, list): return next((x for x in (link_in(i, depth + 1) for i in d) if x), None)
    for k in ("download_url", "downloadUrl", "download", "audioUrl", "proxyUrl", "mp3Url", "url", "link", "mp3", "audio"):
        v = d.get(k)
        if isinstance(v, str) and v.startswith("http") and "youtube.com/watch" not in v and "youtu.be" not in v: return v
    return next((x for x in (link_in(v, depth + 1) for v in d.values()) if x), None)


def fail(why): raise RuntimeError(str(why)[:140])


def yttowav(v, fmt="mp3"):
    c, j = jget("https://yttowav.net/convert.php?" + q(url=W + v, format=fmt), 25, {"Referer": "https://yttowav.net/id/"})
    if not isinstance(j, dict) or not j.get("job_id"): fail(f"start {c} {j}")
    h = {"Origin": "https://yttowav.net", "Referer": "https://yttowav.net/"}
    way = "wait"
    for _ in range(60):
        c, p = jget(f"https://api.yttowav.net/api/{way}/{j['job_id']}", 25, h)
        if c == 404 and way == "wait": way = "status"; continue
        if not isinstance(p, dict) or c >= 400: fail(f"status {c} {p}")
        if p.get("error") or p.get("status") in ("error", "failed"): fail(p)
        u = p.get("download_url") or p.get("url")
        if u: return urllib.parse.urljoin("https://api.yttowav.net", u), h["Referer"]
        time.sleep(1)
    fail("too slow")


def simple(url):
    def go(v):
        for _ in range(8):
            c, j = jget(url.replace("{v}", v), 60)
            if isinstance(j, dict) and isinstance(j.get("result"), dict) and j["result"].get("pending"): time.sleep(3); continue
            return (link_in(j) or fail(f"{c} {json.dumps(j)[:120]}")), None
        fail("still waiting")
    return go


def cobalt(base):
    def go(v):
        b = json.dumps({"url": W + v, "downloadMode": "audio", "audioFormat": "mp3"}).encode()
        c, _, r = req(base + "/", b, {"Accept": "application/json", "Content-Type": "application/json"}, 60)
        j = json.loads(r)
        if j.get("status") not in ("tunnel", "redirect", "stream"): fail(f"{c} {j.get('status')} {j.get('error')}")
        return j["url"], None
    return go


# Tried on 2026-12-27 and left out: snapyt and ytultra hand out YouTube links that only open
# for some songs, ytmp3.mobi and nexray are gone, and most public cobalts ask for a human check.
# azbry cut a song after 15 seconds.
SITES = {"yttowav": yttowav,
         "azbry": simple("https://api.azbry.com/api/download/ytplay2?q=" + W + "{v}"),
         "api-cloud": simple("https://api-cloud.my.id/downloader/ytmp3?url=" + W + "{v}"),
         "ytdl-neww": simple("https://ytdl-neww.vercel.app/api/v2/ytmp3?url=" + W + "{v}")}
for host in "rue-cobalt.xenon.zone cobaltapi.cjs.nz api.cobalt.liubquanti.click".split():
    SITES["cobalt " + host] = cobalt("https://" + host)


def try_one(name, v):
    t = time.time()
    try:
        url, ref = SITES[name](v)
        got = time.time() - t
        r = urllib.request.Request(url, headers={"User-Agent": UA, **({"Referer": ref} if ref else {})})
        with tempfile.NamedTemporaryFile() as f:
            with urllib.request.urlopen(r, timeout=60, context=CTX) as resp:
                size = 0
                while size < 60_000_000 and (b := resp.read(1 << 17)): f.write(b); size += len(b)
            f.flush()
            p = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "a:0", "-show_entries",
                                "stream=codec_name,bit_rate:format=duration", "-of", "json", f.name], capture_output=True, text=True)
        i = json.loads(p.stdout or "{}")
        if not i.get("streams"): fail(f"not audio, {size} bytes")
        long, want = float(i["format"]["duration"]), SONGS[v]
        good = long > 30 and (want is None or abs(long - want) < 5)
        note = f"{i['streams'][0]['codec_name']} {size * 8 / 1000 / long:.0f}k {long:.0f}s, link {got:.1f}s, whole {time.time() - t:.1f}s from {urllib.parse.urlparse(url).hostname}"
        return good, note
    except Exception as e:
        return False, f"{e!r}"[:170] + f" after {time.time() - t:.0f}s"


def site(name):
    out = []
    for v in SONGS:
        out.append(try_one(name, v)); time.sleep(1)
    return name, out


def manners(name):
    """What the player and the downloader need: pieces on request, a known size, several songs at once."""
    try:
        url, ref = SITES[name]("dQw4w9WgXcQ")
        h = {"Referer": ref} if ref else {}
        for r in ("bytes=0-4095", "bytes=1000000-1004095"):
            c, hd, b = req(url, headers={**h, "Range": r})
            print(f"{name} {r}: http {c}, {len(b)}B, {hd.get('Content-Type')}, {hd.get('Content-Range')}")
    except Exception as e: print(f"{name} pieces: {e!r}"[:200])
    more = ["fJ9rUzIMcZQ", "9bZkp7q19f0", "JGwWNGJdvx8", "RgKAFK5djSk", "OPf0YbXqDm0", "hT_nvWreIhg"]
    with cf.ThreadPoolExecutor(6) as ex:
        def one(v):
            try: SITES[name](v); return "ok"
            except Exception as e: return f"{e!r}"[:90]
        print(f"{name} six at once: {list(ex.map(one, more))}")


SITES["yttowav m4a"] = lambda v: yttowav(v, "m4a")
SITES["ytdl-neww m4a"] = simple("https://ytdl-neww.vercel.app/api/v2/ytmp3?quality=m4a&url=" + W + "{v}")

if __name__ == "__main__":
    for n in ("yttowav", "ytdl-neww", "api-cloud"): manners(n)
    with cf.ThreadPoolExecutor(8) as ex: res = list(ex.map(site, SITES))
    for name, out in sorted(res, key=lambda r: -sum(g for g, _ in r[1])):
        print(f"{sum(g for g, _ in out)}/{len(out)} {name}")
        for v, (g, n) in zip(SONGS, out): print(f"     {'ok ' if g else 'bad'} {v} {n}")
