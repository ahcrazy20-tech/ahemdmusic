#!/usr/bin/env python3
"""How well does Tarab time the words of real Arabic songs?

Takes songs whose line times somebody typed by hand (LRCLIB), finds the same recording on
SoundCloud, lets the word listener time the bare words and compares. Runs in CI only: the
cloud container reaches neither. Prints numbers, keeps nothing.
"""
import json, os, re, subprocess, sys, time, urllib.parse, urllib.request
import numpy as np
from server_check import UA

SONGS = ["عمرو دياب تملي معاك", "عمرو دياب نور العين", "تامر حسني عيش بشوقك", "تامر عاشور هيجيلي موجوع", "شيرين صبري قليل",
         "أم كلثوم انت عمري", "حماقي ما بلاش", "رامي صبري", "نانسي عجرم", "اليسا", "ويجز البخت", "محمد منير", "وائل كفوري", "مسار اجباري",
         "كايروكي", "حسن شاكوش بنت الجيران", "عبد الحليم حافظ", "بهاء سلطان", "انغام", "احمد سعد"]


def get(u, tries=3):
    for i in range(tries):
        try: return urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": UA}), timeout=25).read()
        except Exception as e:
            if i == tries - 1: raise
            time.sleep(2)


def client():
    page = get("https://soundcloud.com/").decode("utf8", "replace")
    m = re.search(r'"hydratable":"apiClient","data":\{"id":"([a-zA-Z0-9]{20,60})"', page) or re.search(r'client_?id"?\s*[:=]\s*"([a-zA-Z0-9]{20,60})"', page, re.I)
    if m: return m[1]
    for s in reversed(re.findall(r'(?:src|href)="([^"]+\.js[^"]*)"', page)):
        m = re.search(r'client_id\s*[:=]\s*"([a-zA-Z0-9]{20,60})"', get(urllib.parse.urljoin("https://soundcloud.com/", s)).decode("utf8", "replace"))
        if m: return m[1]


def lrc(q):
    out = []
    for x in json.loads(get("https://lrclib.net/api/search?q=" + urllib.parse.quote(q))):
        s = x.get("syncedLyrics") or ""
        L = [(int(a) * 60 + float(b), c.strip()) for a, b, c in re.findall(r"\[(\d+):([\d.]+)\](.*)", s)]
        if sum(bool(re.search("[\u0600-\u06ff]", c)) for _, c in L) >= 10: out.append((x["duration"], x["artistName"], x["trackName"], L))
    return out


def find(cid, q, dur):
    d = json.loads(get(f"https://api-v2.soundcloud.com/search/tracks?q={urllib.parse.quote(q)}&client_id={cid}&limit=40"))["collection"]
    for x in d:
        tr = [t for t in (x.get("media") or {}).get("transcodings", []) if not t.get("snipped") and t["format"]["protocol"] == "hls"]
        if tr and abs(x["duration"] / 1000 - dur) <= 1.5:
            return x["title"], json.loads(get(f"{tr[0]['url']}?client_id={cid}"))["url"]


def timer(*sheets):
    """Each sheet = [(seconds or None, text)]. Returns (share really heard, [(seconds, text)]) for each."""
    names = []
    for i, L in enumerate(sheets):
        names.append(f"sheet{i}.txt"); open(names[-1], "w").write("\n".join(f"{'' if s is None else s}|{t}" for s, t in L))
    r = subprocess.run(["java", "-cp", "words.jar:onnxruntime.jar:json.jar", "com.ahmedsoliman.asmusic.core.WordsCheckKt", "nawah", "s.f32", *names], capture_output=True, text=True)
    if r.returncode: raise RuntimeError(r.stderr[-600:])
    out = []; ms = 0
    for l in r.stdout.splitlines():
        if l.startswith("#heard"): ms = l
        elif l.startswith("#sheet"): out.append((float(l.split()[1]), []))
        else: a, t = l.split("|", 1); out[-1][1].append((float(a), t))
    return ms, out


def compare(L, got):
    """Every hand-timed line against the nearest line with the same words."""
    e = []
    for s, t in L:
        c = [g - s for g, x in got if x == t]
        e.append(min(c, key=abs) if c else 99.)
    e = np.array(e); m = np.median(e[abs(e) < 90]) if (abs(e) < 90).any() else 0; r = abs(e - m)
    return f"shift {m:+.2f} abs {np.median(r):.2f} <.5s {(r < .5).mean():.2f} <1s {(r < 1).mean():.2f} <2s {(r < 2).mean():.2f} | {len(got)} lines out"


def main(songs):
    cid = client(); print("client", bool(cid))
    for q in songs:
        try:
            c = lrc(q); done = 0
            for dur, a, t, L in c[:10]:
                hit = find(cid, f"{a} {t}", dur)
                if not hit: continue
                subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", hit[1], "-ac", "1", "-ar", "16000", "-f", "f32le", "s.f32"], check=True)
                L = [(s, " ".join(x.split())) for s, x in L if x.strip()]
                once, seen = [], set()
                for s, x in L:
                    if x not in seen: seen.add(x); once.append((None, x))
                ms, r = timer(L, [(None, x) for _, x in L], once)
                print(f"== {q} | {a} - {t} | SC {hit[0]} | {dur:.0f}s, {len(L)} lines, {len(once)} different | {ms}")
                for name, (sure, got) in zip(("timed", "plain", "once"), r): print(f"   {name:6} sure {sure:.2f} {compare(L, got) if got else 'refused'}")
                done += 1
                if done == 2: break
            if not done: print(f"-- {q}: {len(c)} timed sheets, no same recording")
        except Exception as e: print(f"-- {q}: {e!r}"[:900])
        sys.stdout.flush()


if __name__ == "__main__":
    k, n = int(sys.argv[1]), int(sys.argv[2])
    main(SONGS[k::n])
