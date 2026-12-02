#!/usr/bin/env python3
"""Live check of every streaming/download server Tarab can use.

Runs in CI (the cloud container cannot reach these hosts). For each server it does
what the app does: get an audio link for a test video, then fetch the first bytes
of that link and make sure it is real audio. Prints a ranked table and writes
server_check.json.
"""
import json, time, urllib.request, urllib.parse, ssl, concurrent.futures as cf, sys, base64

VIDS = ["dQw4w9WgXcQ", "kJQP7kiw5Fk"]
UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36"
CTX = ssl.create_default_context()

def req(url, data=None, headers=None, timeout=20, method=None):
    h = {"User-Agent": UA, "Accept": "*/*"}
    h.update(headers or {})
    r = urllib.request.Request(url, data=data, headers=h, method=method)
    try:
        with urllib.request.urlopen(r, timeout=timeout, context=CTX) as resp:
            return resp.status, resp.headers, resp.read(400_000)
    except urllib.error.HTTPError as e:
        try: body = e.read(4000)
        except Exception: body = b""
        return e.code, e.headers, body
    except Exception as e:
        return 0, {}, str(e).encode()[:200]

def jget(url, timeout=15, headers=None):
    c, _, b = req(url, timeout=timeout, headers=headers)
    try: return c, json.loads(b)
    except Exception: return c, None

def is_audio(url, referer=None, timeout=15):
    h = {"Range": "bytes=0-4095"}
    if referer: h["Referer"] = referer
    c, hd, b = req(url, headers=h, timeout=timeout)
    if c not in (200, 206) or len(b) < 64: return False, f"probe {c} {len(b)}B"
    ct = (hd.get("Content-Type") or "").lower() if hd else ""
    if "text/html" in ct or b.lstrip()[:1] in (b"<", b"{"): return False, f"probe not audio ({ct})"
    return True, ct

PIPED = """https://api.piped.private.coffee https://pipedapi.ducks.party https://pipedapi.kavin.rocks
https://pipedapi-libre.kavin.rocks https://pipedapi.leptons.xyz https://pipedapi.adminforge.de
https://pipedapi.nosebs.ru https://piped-api.privacy.com.de https://api.piped.yt https://pipedapi.drgns.space
https://pipedapi.owo.si https://piped-api.codespace.cz https://pipedapi.reallyaweso.me
https://pipedapi.darkness.services https://pipedapi.orangenet.cc https://pipedapi.r4fo.com
https://pipedapi.smnz.de https://api.piped.projectsegfau.lt https://pipedapi.in.projectsegfau.lt
https://pipedapi.colinslegacy.com https://piped-api.lunar.icu https://pipedapi.tokhmi.xyz
https://pipedapi.syncpundit.io https://api-piped.mha.fi https://pipedapi.ngn.tf
https://pipedapi.phoenixthrush.com https://pipedapi.frontendfriendly.xyz https://piapi.ggtyler.dev
https://pipedapi.qdi.fi https://pipedapi.nadeko.net https://pipedapi.osphost.fi https://pipedapi.coldforge.xyz
https://pipedapi.wireway.ch https://api.piped.privacydev.net https://pipedapi.us.projectsegfau.lt""".split()

INVIDIOUS = """https://invidious.f5.si https://iv.melmac.space https://invidious.nerdvpn.de https://inv.nadeko.net
https://yewtu.be https://vid.puffyan.us https://inv.in.projectsegfau.lt https://invidious.privacyredirect.com
https://inv.tux.pizza https://invidious.jing.rocks https://yt.artemislena.eu https://invidious.materialio.us
https://iv.ggtyler.dev https://invidious.reallyaweso.me https://invidious.private.coffee
https://invidious.protokolla.fi https://invidious.einfachzocken.eu https://invidious.perennialte.ch
https://iv.datura.network https://invidious.lunar.icu https://inv.zzls.xyz https://invidious.adminforge.de
https://invidious.darkness.services https://invidious.0011.lt https://nyc1.iv.ggtyler.dev
https://inv.thepixora.com https://yt.chocolatemoo53.com https://invidious.ducks.party
https://iv.duti.dev https://invidious.schenkel.eti.br https://invidious.tiekoetter.com""".split()

def extend_lists():
    c, d = jget("https://api.invidious.io/instances.json?sort_by=health", 20)
    if isinstance(d, list):
        for name, info in d:
            if info.get("type") == "https" and info.get("api") is not False:
                u = info.get("uri", "").rstrip("/")
                if u and u not in INVIDIOUS: INVIDIOUS.append(u)
    c, d = jget("https://piped-instances.kavin.rocks/", 20)
    if isinstance(d, list):
        for i in d:
            u = (i.get("api_url") or "").rstrip("/")
            if u and u not in PIPED: PIPED.append(u)

def cobalt_list():
    out = []
    c, d = jget("https://instances.cobalt.best/api/instances.json", 20, {"User-Agent": "tarab-server-check/1.0 (+github)"})
    if isinstance(d, list):
        for i in d:
            api = i.get("api") or i.get("api_url") or ""
            proto = i.get("protocol", "https")
            if api and not api.startswith("http"): api = f"{proto}://{api}"
            if api: out.append(api.rstrip("/"))
    for u in ["https://cobalt-api.meowing.de", "https://cobalt-backend.canine.tools", "https://capi.3kh0.net",
              "https://cobalt-api.kwiatekmiki.com", "https://downloadapi.stuff.solutions", "https://co.eepy.today",
              "https://cobalt.255x.ru", "https://api.cobalt.liubquanti.click", "https://cobalt.alpha.wolfy.love"]:
        if u not in out: out.append(u)
    return out

# ------------------------------------------------------------------ testers

def t_piped(base, vid):
    c, j = jget(f"{base}/streams/{vid}", 12)
    if not isinstance(j, dict): return False, f"http {c}"
    if "error" in j: return False, str(j.get("error"))[:80]
    arr = j.get("audioStreams") or []
    if not arr: return False, "no audioStreams"
    best = sorted(arr, key=lambda o: (("m4a" in (o.get("format") or "").lower() or "mp4" in (o.get("mimeType") or "")), o.get("bitrate") or 0))[-1]
    return is_audio(best["url"])

def t_inv(base, vid):
    return is_audio(f"{base}/latest_version?id={vid}&itag=140&local=true")

def t_inv_api(base, vid):
    c, j = jget(f"{base}/api/v1/videos/{vid}?local=true&fields=adaptiveFormats", 12)
    if not isinstance(j, dict): return False, f"api http {c}"
    fm = [f for f in j.get("adaptiveFormats", []) if (f.get("type") or "").startswith("audio")]
    if not fm: return False, "api: " + str(j.get("error", "no audio"))[:60]
    return is_audio(fm[0]["url"])

def t_cobalt(base, vid):
    body = json.dumps({"url": f"https://www.youtube.com/watch?v={vid}", "downloadMode": "audio", "audioFormat": "mp3"}).encode()
    c, _, b = req(base + "/", data=body, headers={"Accept": "application/json", "Content-Type": "application/json"}, timeout=40)
    try: j = json.loads(b)
    except Exception: return False, f"http {c}"
    st = j.get("status")
    if st in ("tunnel", "redirect", "stream"):
        return is_audio(j.get("url"), timeout=40)
    return False, f"{st}: {json.dumps(j.get('error', ''))[:80]}"

def t_cnvcx(_base, vid):
    ref = "https://mp3youtube.cc/"
    c, j = jget(f"https://cnv.cx/v2/sanity/key?id={vid}", 15, {"Referer": ref, "Origin": "https://mp3youtube.cc"})
    if not isinstance(j, dict) or not j.get("key"): return False, f"key http {c}"
    form = urllib.parse.urlencode({"link": f"https://www.youtube.com/watch?v={vid}", "format": "mp3",
                                   "audioBitrate": "320", "videoQuality": "1080", "vCodec": "h264"}).encode()
    c, _, b = req("https://cnv.cx/v2/converter", data=form, timeout=60, headers={
        "key": j["key"], "Referer": ref, "Origin": "https://mp3youtube.cc",
        "Content-Type": "application/x-www-form-urlencoded"})
    try: r = json.loads(b)
    except Exception: return False, f"convert http {c}"
    if not r.get("url"): return False, str(r)[:80]
    return is_audio(r["url"], ref, 40)

def t_worker(_base, vid):
    W = "https://fancy-sea-5d3d.holy-breeze-fec5.workers.dev/?m=i"
    c, j = jget(f"{W}&v={vid}&f=mp3&_={int(time.time()*1000)}", 25)
    if not isinstance(j, dict) or j.get("error"): return False, f"http {c} {str(j)[:60]}"
    def dec(s):
        if "u=" not in s: return s
        u = urllib.parse.parse_qs(urllib.parse.urlparse(s).query).get("u", [s])[0]
        try: return base64.b64decode(u + "=" * (-len(u) % 4)).decode()
        except Exception: return s
    if j.get("downloadURL"): return is_audio(dec(j["downloadURL"]), "https://mp3juice.sc/", 30)
    p = j.get("progressURL")
    for _ in range(30):
        time.sleep(1.5)
        c, q = jget(p, 15)
        if isinstance(q, dict) and q.get("status") == "download":
            return is_audio(dec(q["downloadURL"]), "https://mp3juice.sc/", 30)
    return False, "progress timeout"

def t_cnvmp3(_base, vid):
    ref = "https://cnvmp3.com/v55"
    watch = f"https://www.youtube.com/watch?v={vid}"
    c, _, b = req("https://cnvmp3.com/get_video_data.php", data=json.dumps({"url": watch, "token": "1234"}).encode(),
                  headers={"Referer": ref, "Content-Type": "application/json"}, timeout=20)
    try: title = json.loads(b).get("title") or vid
    except Exception: return False, f"info http {c}"
    time.sleep(2.5)
    c, _, b = req("https://cnvmp3.com/download_video_ucep.php", timeout=90, headers={"Referer": ref, "Content-Type": "application/json"},
                  data=json.dumps({"url": watch, "quality": 4, "title": title, "formatValue": 1}).encode())
    try: j = json.loads(b)
    except Exception: return False, f"convert http {c}"
    if not j.get("success"): return False, str(j)[:80]
    return is_audio(j["download_link"], "https://cnvmp3.com/", 30)

def run(kind, base, fn):
    t0 = time.time()
    ok, note, okcount = False, "", 0
    for vid in VIDS:
        try:
            r, n = fn(base, vid)
        except Exception as e:
            r, n = False, repr(e)[:80]
        if r: okcount += 1
        note = n if not r else note
        ok = ok or r
        if kind in ("cnvmp3", "Mp3Juice"): break  # rate-limited: one try
    return {"kind": kind, "url": base, "ok": ok, "okCount": okcount, "ms": int((time.time() - t0) * 1000), "note": note}

def main():
    extend_lists()
    jobs = [("cnv.cx", "https://cnv.cx", t_cnvcx), ("Mp3Juice", "worker", t_worker), ("cnvmp3", "https://cnvmp3.com", t_cnvmp3)]
    jobs += [("Piped", b, t_piped) for b in PIPED]
    jobs += [("Invidious", b, t_inv) for b in INVIDIOUS]
    jobs += [("Invidious-api", b, t_inv_api) for b in INVIDIOUS]
    jobs += [("Cobalt", b, t_cobalt) for b in cobalt_list()]
    with cf.ThreadPoolExecutor(32) as ex:
        res = list(ex.map(lambda j: run(*j), jobs))
    res.sort(key=lambda r: (not r["ok"], r["kind"], r["ms"]))
    json.dump(res, open("server_check.json", "w"), indent=1)
    print(f"tested {len(res)} servers, {sum(r['ok'] for r in res)} working")
    for r in res:
        print(f"{'OK ' if r['ok'] else 'DEAD'} {r['okCount']}/{len(VIDS)} {r['ms']:>6}ms {r['kind']:<14} {r['url']}  {r['note']}")

if __name__ == "__main__":
    main()
