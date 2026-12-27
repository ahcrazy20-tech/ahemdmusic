#!/usr/bin/env python3
"""How well does Tarab time the words of real Arabic songs?

Takes songs whose line times somebody typed by hand (LRCLIB), finds the same recording on
SoundCloud, lets the word listener time the bare words and compares. Runs in CI only: the
cloud container reaches neither. Prints numbers, keeps nothing.
"""
import json, os, re, subprocess, sys, time, urllib.parse, urllib.request
import numpy as np
from server_check import UA
from words_lab import *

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


def voice(x):
    """The studio's own network, on stereo 44.1 kHz."""
    s = ort.InferenceSession("voice.onnx", o); N, H, F, B = 6144, 1024, 256, 2048
    C = H * (F - 1); E = N // 2; step = C - 2 * E; w = 0.5 - 0.5 * np.cos(2 * np.pi * np.arange(N) / N)
    n = x.shape[1]; y = np.pad(x, ((0, 0), (E, C))); out = np.zeros_like(y); p = 0
    ix = np.arange(F)[:, None] * H + np.arange(N)[None]
    ww = np.zeros(C + N); np.add.at(ww, ix, w * w)
    while p < n:
        c = np.pad(y[:, p:p + C], ((0, 0), (N // 2, N // 2)), mode="reflect")
        S = np.fft.rfft(c[:, ix] * w, axis=-1)[..., :B].transpose(0, 2, 1); S[:, :3] = 0
        i = np.stack([S[0].real, S[0].imag, S[1].real, S[1].imag]).astype(np.float32)[None]
        r = s.run(None, {"input": i})[0][0]
        V = np.zeros((2, F, N // 2 + 1), complex); V[0, :, :B] = (r[0] + 1j * r[1]).T; V[1, :, :B] = (r[2] + 1j * r[3]).T
        f = np.fft.irfft(V, N, axis=-1) * w; z = np.zeros((2, C + N))
        for ch in (0, 1): np.add.at(z[ch], ix, f[ch])
        z = (z / np.maximum(ww, 1e-6))[:, N // 2:N // 2 + C]
        out[:, p + E:p + C - E] = z[:, E:C - E]; p += step
    return out[:, E:E + n]


def down(x):
    import soundfile as sf
    sf.write("t.wav", x.T, 44100); subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", "t.wav", "-ac", "1", "-ar", "16000", "u.wav"])
    return sf.read("u.wav", dtype="float32")[0]


def main(songs):
    import soundfile as sf
    cid = client(); print("client", bool(cid))
    for q in songs:
        try:
            c = lrc(q); hit = None
            for dur, a, t, L in c[:8]:
                hit = find(cid, f"{a} {t}", dur) or find(cid, q, dur)
                if hit: break
            if not hit: print(f"-- {q}: {len(c)} timed sheets, no same recording"); continue
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", hit[1], "-ac", "2", "-ar", "44100", "s.wav"], check=True)
            x = sf.read("s.wav", dtype="float32")[0].T
            t0 = time.time(); v = voice(x); tv = time.time() - t0
            L = [(s, clean(w)) for s, w in L]; L = [(s, w) for s, w in L if w and re.search("[\u0600-\u06ff]", "".join(w))]
            print(f"== {q} | {a} - {t} | SC {hit[0]} | {x.shape[1] / 44100:.0f}s, {len(L)} lines, voice net {tv:.0f}s")
            for name, y in (("mix", x), ("voice", v)):
                t0 = time.time(); E = encodeAll(down(y)); T, W, d, Hd = follow(E, [w for _, w in L]); dt = time.time() - t0
                i = 0; e = []
                for s, w in L:
                    if T[i] is not None: e.append(T[i] - s)
                    i += len(w)
                e = np.array(e) if e else np.array([99.]); m = np.median(e); r = abs(e - m)
                print(f"   {name:5} direct {d:.2f} heard {len(Hd)}/{len(W)} timed {sum(z is not None for z in T) / len(T):.2f} | lines {len(e)} shift {m:+.2f} abs {np.median(r):.2f} <.5s {(r < .5).mean():.2f} <1s {(r < 1).mean():.2f} <2s {(r < 2).mean():.2f} | {dt:.1f}s")
        except Exception as e: print(f"-- {q}: {e!r}"[:300])
        sys.stdout.flush()


if __name__ == "__main__":
    k, n = int(sys.argv[1]), int(sys.argv[2])
    main(SONGS[k::n])
