#!/usr/bin/env python3
"""Uses Tarab on a virtual phone like a person would, and reports what broke.

  python3 scripts/phone_tour.py app-release.apk out [player|pages|strain|edge|car|studio|party|eight]

Needs a booted emulator (root), ffmpeg, uiautomator2 and pillow. Each step runs on its
own, so one that fails never hides the next. The result ends with a list of PASS / FAIL
lines; the exit code is 1 when the app crashed, froze or a playback check failed.
Screens are only photographed (out/shots, out/sheets): looking at them is a person's job.
"""
import os, random, re, subprocess, sys, time, traceback

APK, OUT = sys.argv[1], sys.argv[2]
PKG = "com.ahmedsoliman.asmusic4"
MUSIC = f"/sdcard/Android/data/{PKG}/files/Music"
HERE = os.path.dirname(os.path.abspath(__file__))
for d in ("shots", "sheets", "songs"):
    os.makedirs(f"{OUT}/{d}", exist_ok=True)

AR = {}
for line in open(f"{HERE}/../android/app/src/main/res/raw/ar.txt", encoding="utf-8"):
    if "|" in line and not line.startswith("#"):
        en, ar = line.rstrip("\n").split("|", 1)
        AR[en] = ar

results, shots = [], []


def sh(*a, timeout=60):
    try:
        r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
        return (r.stdout + r.stderr).decode("utf-8", "replace")
    except subprocess.TimeoutExpired:
        return "(timeout)"


def shell(cmd, timeout=60):
    return sh("shell", cmd, timeout=timeout)


def report(ok, name, detail=""):
    results.append((ok, name, detail))
    print(("PASS " if ok else "FAIL ") + name + (f"  [{detail}]" if detail else ""), flush=True)


def note(name, detail):
    print(f"INFO {name}: {detail}", flush=True)


# ------------------------------------------------------------ the phone and the app

def pid():
    return shell(f"pidof {PKG}").strip()


def media():
    """(state, position ms, title) of Tarab's media session; state 3 = playing, 2 = paused."""
    t = shell("dumpsys media_session")
    i = t.find(f"package={PKG}")
    if i < 0:
        return 0, 0, ""
    b = t[i:i + 3000]
    s = re.search(r"state=(?:\w+\()?(\d+)\)?, position=(-?\d+)", b)
    m = re.search(r"description=([^\n]*)", b)
    return (int(s[1]) if s else 0), (int(s[2]) if s else 0), (m[1].strip() if m else "")


def wait(test, seconds=15, step=0.7):
    end = time.time() + seconds
    while time.time() < end:
        v = test()
        if v:
            return v
        time.sleep(step)
    return None


seen_crashes = 0


def crashed(where):
    """Reports crashes and freezes since the last look."""
    global seen_crashes
    ev = [l for l in shell("logcat -b events -d -s am_crash am_anr").splitlines() if PKG in l]
    if len(ev) > seen_crashes:
        for l in ev[seen_crashes:]:
            report(False, f"crash or freeze: {where}", l.split("am_", 1)[-1][:400])
        seen_crashes = len(ev)
        time.sleep(4)
        # where the main thread was stuck: the phone's own record of the freeze
        print(shell("f=$(ls -t /data/anr/* 2>/dev/null | head -1); [ -n \"$f\" ] && grep -A45 '\"main\" prio' \"$f\" | cut -c1-170"))
        tap_system()
        return True
    return False


def tap_system():
    for label in ("Close app", "Wait", "OK"):
        if d(text=label, packageName="android").exists:
            d(text=label, packageName="android").click()
            time.sleep(1)


def shot(name):
    n = len(shots) + 1
    p = f"{OUT}/shots/{n:03d}-{re.sub(r'[^A-Za-z0-9]+', '-', name)}.png"
    with open(p, "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=30)
    shots.append((name, p))


def start(extra=""):
    shell(f"am start -n {PKG}/com.ahmedsoliman.asmusic.MainActivity {extra}")
    wait(pid)
    time.sleep(4)


def words(s):
    return [AR.get(s, s), s]


def find(s, seconds=3):
    end = time.time() + seconds
    while time.time() < end:
        for w in words(s):
            for q in (dict(text=w), dict(description=w)):
                e = d(packageName=PKG, **q)
                if e.exists:
                    return e
        time.sleep(0.3)
    return None


def tap(s, seconds=3, scroll=False):
    e = find(s, 1 if scroll else seconds)
    tries = 0
    while e is None and scroll and tries < 7:
        d.swipe(0.5, 0.72, 0.5, 0.38, 0.15)
        time.sleep(0.6)
        e = find(s, 0.6)
        tries += 1
    if e is None:
        note("not found", s)
        return False
    try:
        try:
            e.click()
        except u2.exceptions.RPCUnknownError as x:
            # the screen was drawn again between finding it and pressing it: look once more
            if "StaleObject" not in str(x): raise
            time.sleep(0.5)
            e.click()
    except u2.exceptions.UiObjectNotFoundError:
        # the short test songs end by themselves: the name in the mini player was there a moment ago
        note("gone before the tap", s)
        return False
    time.sleep(1.3)
    return True


NAV = {"Home": "Home", "Discover": "Discover", "Library": "Library", "Lists": "Lists", "Downloads": "Downloads", "More": "More"}


def nav(tab):
    """The bottom bar: the lowest text with this name."""
    best = None
    for w in words(tab):
        for q in (dict(text=w), dict(description=w)):
            for e in d(packageName=PKG, **q):
                try:
                    y = e.info["bounds"]["top"]
                except Exception:          # gone between the look and the question
                    continue
                if best is None or y > best[0]:
                    best = (y, e)
    if best is None or best[0] < d.window_size()[1] * 0.75:
        return False
    try:
        best[1].click()
    except Exception:
        return False
    time.sleep(1.5)
    return True


def home_base(tab):
    """Back to a tab from anywhere, restarting the app only when back does not get there."""
    for _ in range(5):
        if d.app_current()["package"] != PKG:
            start()
        if nav(tab):
            return True
        d.press("back")
        time.sleep(0.9)
    shell(f"am force-stop {PKG}")
    start()
    return nav(tab)


def step(name, fn):
    print(f"\n== {name}", flush=True)
    t = time.time()
    try:
        fn()
    except Exception as e:
        report(False, f"step stopped: {name}", f"{type(e).__name__}: {e}"[:300])
        traceback.print_exc()
    try:
        crashed(name)
    except Exception:
        pass
    print(f"   ({time.time() - t:.0f} s)", flush=True)


# ------------------------------------------------------------ songs

SONGS = [
    ("عمرو دياب", ["تملي معاك", "نور العين", "قمرين", "وياه", "الليلة"]),
    ("أم كلثوم", ["إنت عمري", "ألف ليلة وليلة", "سيرة الحب"]),
    ("عبد الحليم حافظ", ["قارئة الفنجان", "جانا الهوى", "أهواك"]),
    ("Sherine", ["Sabry Aleel", "Ah Ya Leil", "Garh Tany"]),
    ("فيروز", ["نسم علينا الهوى", "سألوني الناس", "زهرة المدائن"]),
    ("Mohamed Mounir", ["Shababeek", "El Leila Samra", "Hadouta Masreya"]),
    ("Nancy Ajram", ["Ah W Noss", "Ya Tabtab", "Akhasmak Ah"]),
    ("محمد عبده", ["الأماكن", "بعاد", "ليلة خميس"]),
]


def make_songs():
    from PIL import Image, ImageDraw
    n, made = 0, []
    for artist, titles in SONGS:
        for t in titles:
            n += 1
            cover = f"{OUT}/songs/c.jpg"
            im = Image.new("RGB", (500, 500), tuple(random.Random(n).choices(range(40, 230), k=3)))
            ImageDraw.Draw(im).ellipse((90, 90, 410, 410), fill=tuple(random.Random(n + 99).choices(range(40, 230), k=3)))
            im.save(cover)
            f = f"{OUT}/songs/{artist} - {t}.mp3"
            # every second song has a beat, the others are one soft tone: the app should hear the difference
            bpm = 100 + n
            sound = (f"aevalsrc=0.7*sin(2*PI*70*t)*exp(-14*mod(t\\,{60 / bpm:.5f}))+0.5*(random(0)*2-1)*exp(-40*mod(t+{30 / bpm:.5f}\\,{60 / bpm:.5f})):d=60:s=44100"
                     if n % 2 else f"aevalsrc=0.06*sin(2*PI*{180 + n * 23}*t):d=60:s=44100")
            subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", sound,
                            "-i", cover, "-map", "0:a", "-map", "1:v", "-c:v", "mjpeg", "-disposition:v", "attached_pic", "-id3v2_version", "3",
                            "-b:a", "96k", "-metadata", f"title={t}", "-metadata", f"artist={artist}", "-metadata", f"album={artist} 2020", f], check=True)
            made.append(f)
    long = f"{OUT}/songs/فرقة لها اسم طويل جدا جدا - {'أغنية باسم طويل جدا لا ينتهي ' * 3}.mp3"
    subprocess.run(["cp", made[0], long], check=True)
    lrc = made[0][:-4] + ".lrc"
    open(lrc, "w", encoding="utf-8").write("\n".join(f"[00:{s:02d}.00]سطر رقم {s // 4 + 1} من كلمات الأغنية" for s in range(0, 60, 4)))
    broken = f"{OUT}/songs/Broken - Damaged file.mp3"
    open(broken, "wb").write(os.urandom(40000))
    empty = f"{OUT}/songs/Empty - Zero bytes.mp3"
    open(empty, "wb").close()
    return made + [long, lrc, broken, empty]


# ------------------------------------------------------------ steps

def first_run():
    print(sh("install", "-r", "-g", APK, timeout=180).strip()[-200:])
    start()
    crashed("first open")
    shot("first open empty")
    report(bool(pid()), "opens on a new phone")
    for t in ("Library", "Lists", "Downloads"):
        nav(t)
        shot(f"empty {t}")


def load_songs():
    files = make_songs()
    shell(f"am force-stop {PKG}")
    shell(f"mkdir -p {MUSIC}")
    for f in files:
        sh("push", f, f"{MUSIC}/{os.path.basename(f)}")
    note("songs on the phone", shell(f"ls {MUSIC} | wc -l").strip())
    start()


def tabs():
    for t in ("Home", "Discover", "Library", "Lists", "Downloads", "More"):
        home_base(t)
        shot(t)
        d.swipe(0.5, 0.7, 0.5, 0.25, 0.15)
        time.sleep(1)
        shot(f"{t} lower")
        crashed(t)


def library_views():
    home_base("Library")
    for v in ("Artists", "Albums", "Genres", "Songs"):
        if tap(v):
            shot(f"library {v}")
            crashed(f"library {v}")


def play(title="تملي معاك"):
    home_base("Library")
    tap("Songs", 1)
    if not tap(title, 2):
        tap(title, scroll=True)
    return wait(lambda: media()[0] == 3, 12)


def playback():
    report(bool(play()), "a song plays when tapped", str(media()))
    a = media()[1]; time.sleep(4); b = media()[1]
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    report(bool(wait(lambda: media()[0] == 2, 5)), "pause key", str(media()))
    shell("input keyevent KEYCODE_MEDIA_PLAY")
    report(bool(wait(lambda: media()[0] == 3, 5)), "play key", str(media()))
    t = media()[2]
    shell("input keyevent KEYCODE_MEDIA_NEXT")
    report(bool(wait(lambda: media()[2] != t and media()[0] == 3, 8)), "next key", f"{t} -> {media()[2]}")
    shell("input keyevent KEYCODE_SLEEP"); time.sleep(8)
    report(media()[0] == 3, "keeps playing with the screen off", str(media()))
    shell("input keyevent KEYCODE_WAKEUP"); shell("wm dismiss-keyguard"); time.sleep(1)


def app_file(name):
    import json
    try:
        return json.loads(shell(f"cat /data/data/{PKG}/files/{name}"))
    except Exception:
        return {}


def counting():
    """Opening the app or tapping past songs is no play; half a minute of listening is one."""
    total = lambda: sum(app_file("library.json").get("plays", {}).values())
    a = total()
    shell(f"am force-stop {PKG}"); start(); time.sleep(3)
    play("قمرين"); time.sleep(3)
    shell("input keyevent KEYCODE_MEDIA_NEXT"); time.sleep(5)
    b = total()
    report(b == a, "opening the app and skipping don't count as plays", f"{a} -> {b}")
    time.sleep(32)
    c = total()
    report(c == b + 1, "half a minute of listening is one play", f"{b} -> {c}")


def hears_the_songs():
    """The app listens to the library by itself: songs with a beat must come out livelier."""
    wait(lambda: len(app_file("song_sense.json")) >= 26, 150, 5)
    sense, meta = app_file("song_sense.json"), {}
    import uuid, hashlib
    def ident(name):                                      # Java's UUID.nameUUIDFromBytes
        h = bytearray(hashlib.md5(name.encode()).digest()); h[6] = h[6] & 0x0F | 0x30; h[8] = h[8] & 0x3F | 0x80
        return str(uuid.UUID(bytes=bytes(h)))
    n, beat, soft, speeds = 0, [], [], []
    for artist, titles in SONGS:
        for t in titles:
            n += 1
            v = sense.get(ident(f"{artist} - {t}.mp3"), "")
            if not v:
                continue
            v = [float(x) for x in v.split(",")]
            (beat if n % 2 else soft).append(v[1])
            if n % 2: speeds.append((100 + n, int(v[0])))
    note("energy with a beat / soft", f"{beat} / {soft}")
    note("speed made / heard", speeds)
    report(bool(beat) and bool(soft) and min(beat) > max(soft), "tells lively songs from calm ones", f"{len(sense)} songs heard")
    ok = sum(abs(a - b) <= 2 or abs(a / 2 - b) <= 2 for a, b in speeds)
    report(speeds and ok >= len(speeds) * 0.8, "hears the speed of a song", f"{ok} of {len(speeds)}")


def phone_call():
    play()
    sh("emu", "gsm", "call", "5551234")
    paused = wait(lambda: media()[0] != 3, 10)
    report(bool(paused), "pauses for a phone call", str(media()))
    sh("emu", "gsm", "cancel", "5551234")
    report(bool(wait(lambda: media()[0] == 3, 12)), "goes on after the call", str(media()))
    d.press("home"); time.sleep(1); start()


def full_player():
    play()
    song = media()[2].split(",")[0]
    home_base("Home")
    if not tap(song, 3):
        w, h = d.window_size(); d.click(w * 0.6, h * 0.86); time.sleep(1.5)
    time.sleep(1)
    shot("player")
    names = [e.info.get("contentDescription") or e.info.get("text") for e in d(packageName=PKG, clickable=True)]
    note("player buttons", names)
    for b in ("Lyrics", "Queue", "Sleep timer", "Speed", "More"):
        if tap(b, 1.5):
            shot(f"player {b}")
            crashed(f"player {b}")
            d.press("back"); time.sleep(1)
            if not find("Shuffle", 1) and d.app_current()["package"] == PKG:
                pass
    d.press("back"); time.sleep(1)


def broken_songs():
    for t in ("Damaged file", "Zero bytes"):
        home_base("Library")
        tap("Songs", 1)
        if tap(t, scroll=True):
            time.sleep(6)
            shot(f"after {t}")
            note(f"after tapping '{t}'", media())
        crashed(t)
    report(bool(play()), "a good song still plays after a damaged one", str(media()))


def more_pages():
    for p in ("Radio", "Quran", "Podcasts", "Ask Tarab", "Identify a song", "Car mode", "Import a playlist", "Your taste", "Wrapped", "Browser", "Library health", "App health"):
        home_base("More")
        if tap(p, scroll=True):
            time.sleep(3)
            shot(f"more {p}")
            crashed(p)


def ask():
    for q in ("شغل لي عمرو دياب.", "شغل نور العين", "كم اغنية عندي", "اعمل بلاي ليست لعمرو دياب", "وقف بعد نص ساعة"):
        home_base("More")
        tap("Ask Tarab", scroll=True)
        time.sleep(1)
        box = d(packageName=PKG, className="android.widget.EditText")
        if not box.wait(timeout=8):
            note("ask", "no text box"); shot("ask without box"); return
        try:
            box.click(); box.set_text(q); time.sleep(0.5)
        except Exception as e:
            shot("ask box gone"); report(False, "typing to Ask Tarab", str(e)); return
        if not tap("Send", 1.5):
            d.press("enter")
        time.sleep(7)
        if "عمرو دياب." in q:
            # it used to wait for the slowest search server and look stuck
            time.sleep(6)
            stuck = [w for w in ("Thinking…", "Searching…", "Doing it…") if d(text=w).exists]
            report(not stuck, "a singer's name is answered within 13 seconds", ", ".join(stuck))
        shot(f"ask {q}")
        b = d(packageName=PKG, className="android.widget.EditText")
        report(b.exists and find("Ask Tarab", 1) is not None, f"title and text box stay in view: {q}")
        note(f"asked '{q}'", media())
        crashed(f"ask {q}")


SETTINGS = ["Sound", "Appearance", "Downloads", "Library & backup", "Servers", "AI", "Car", "Statistics", "Advanced", "About"]


def settings():
    home_base("More"); tap("Settings", scroll=True); time.sleep(1)
    shot("settings")
    seen = [e.get("text") for e in texts()]
    d.swipe(0.5, 0.75, 0.5, 0.25, 0.15); time.sleep(1)
    shot("settings lower")
    seen += [e.get("text") for e in texts() if e.get("text") not in seen]
    note("settings texts", seen)
    src = open(f"{HERE}/../android/app/src/main/java/com/ahmedsoliman/asmusic/ui/SettingsScreen.kt", encoding="utf-8").read()
    titles = re.findall(r'(?:Hub|Nav|Page|Section)\w*\([^"\n]*"([A-Z][^"]+)"', src)
    for s in dict.fromkeys(SETTINGS + titles):
        if not any(w in seen for w in words(s)):
            continue
        home_base("More"); tap("Settings", scroll=True)
        if not tap(s, scroll=True):
            continue
        time.sleep(1)
        shot(f"settings {s}")
        tap("More options", 1) or tap("Show more", 0.6)
        for i in range(3):
            d.swipe(0.5, 0.75, 0.5, 0.25, 0.15); time.sleep(0.8)
        shot(f"settings {s} lower")
        crashed(f"settings {s}")


def texts():
    import xml.etree.ElementTree as ET
    root = ET.fromstring(d.dump_hierarchy().encode("utf-8"))
    return [n.attrib for n in root.iter("node") if n.attrib.get("package") == PKG and (n.attrib.get("text") or "").strip()]


def search_online():
    home_base("Discover")
    box = d(packageName=PKG, className="android.widget.EditText")
    if not box.wait(timeout=8):
        shot("discover without box"); report(False, "search box in Discover"); return
    box.click(); box.set_text("حمزة نمرة داري يا قلبي"); d.press("enter")
    time.sleep(12)
    shot("search results")
    crashed("search")
    hit = [e for e in texts() if "نمرة" in e["text"] or "Namira" in e["text"]]
    note("search hits on screen", [h["text"][:50] for h in hit][:8])


def rotate():
    play("Ah W Noss")       # not the song of the bar below: a tap there opens the player instead
    for o in ("left", "natural"):
        d.set_orientation(o); time.sleep(3)
        shot(f"rotated {o}")
        crashed(f"rotation {o}")
    report(media()[0] == 3, "keeps playing when the phone turns", str(media()))


def big_text():
    shell("settings put system font_scale 1.5"); time.sleep(3)
    for t in ("Home", "Library", "More"):
        home_base(t); shot(f"big text {t}")
    crashed("big text")
    shell("settings put system font_scale 1.0"); time.sleep(3)


def small_phone():
    shell("wm size 720x1280; wm density 320"); time.sleep(4)
    for t in ("Home", "Library"):
        home_base(t); shot(f"small phone {t}")
    play(); w, h = d.window_size(); d.click(w * 0.6, h * 0.83); time.sleep(2); shot("small phone player")
    crashed("small phone")
    shell("wm size reset; wm density reset"); time.sleep(4)


def offline():
    shell("svc wifi disable; svc data disable"); time.sleep(3)
    shell(f"am force-stop {PKG}"); start()
    crashed("open without internet")
    report(bool(play("Ah Ya Leil")), "plays without internet", str(media()))
    home_base("Discover"); time.sleep(3); shot("offline discover")
    home_base("Home"); shot("offline home")
    crashed("offline")
    shell("svc wifi enable; svc data enable"); time.sleep(6)


def killed():
    play("نور العين")
    time.sleep(9)
    before = media()[2]
    d.press("home"); time.sleep(2)
    shell(f"kill -9 {pid()}"); time.sleep(4)
    start(); time.sleep(3)
    after = media()
    shot("after being killed")
    report(before.split(",")[0] != "" and before.split(",")[0] in after[2] or bool(find(before.split(",")[0], 2)),
           "remembers the song after the system closes the app", f"{before} -> {after}")


def speed(name="26 songs"):
    out = []
    for _ in range(4):
        shell(f"am force-stop {PKG}"); time.sleep(1.5)
        r = shell(f"am start -W -n {PKG}/com.ahmedsoliman.asmusic.MainActivity")
        m = re.search(r"TotalTime: (\d+)", r)
        out.append(int(m[1]) if m else -1); time.sleep(4)
    note(f"cold start ms, {name}", out)
    home_base("Library"); tap("Songs", 1)
    shell(f"dumpsys gfxinfo {PKG} reset")
    for _ in range(12):
        d.swipe(0.5, 0.8, 0.5, 0.2, 0.06)
    g = shell(f"dumpsys gfxinfo {PKG}")
    note(f"scroll, {name}", [l.strip() for l in g.splitlines() if re.search(r"Total frames|Janky frames:|(50|90|99)th percentile", l)][:5])
    note(f"memory, {name}", [l.strip() for l in shell(f"dumpsys meminfo {PKG}").splitlines() if re.search(r"TOTAL PSS|Java Heap|Native Heap:|Graphics:", l)])


def idle_battery():
    shell("input keyevent KEYCODE_MEDIA_PAUSE"); d.press("home"); time.sleep(12)
    def ticks():
        f = shell(f"cat /proc/{pid()}/stat").rsplit(")", 1)[-1].split()
        return int(f[11]) + int(f[12]) if len(f) > 12 else -1
    a = ticks(); time.sleep(20); b = ticks()
    note("processor time while paused in the background", f"{(b - a) / 100 / 20 * 100:.1f}% of one core")
    start(); time.sleep(5)
    a = ticks(); time.sleep(15); b = ticks()
    note("processor time with the home page open and nothing touched", f"{(b - a) / 100 / 15 * 100:.1f}% of one core")
    time.sleep(45)      # the online part of the page has settled by now
    shell(f"dumpsys gfxinfo {PKG} reset")
    a = ticks(); time.sleep(15); b = ticks()
    drawn = re.search(r"Total frames rendered: (\d+)", shell(f"dumpsys gfxinfo {PKG}"))
    note("the same a minute later", f"{(b - a) / 100 / 15 * 100:.1f}% of one core, {drawn.group(1) if drawn else '?'} pictures drawn in 15 s")
    print(shell(f"top -H -b -n 1 -p {pid()} | head -16"))


def big_library():
    shell(f"am force-stop {PKG}")
    f = f"{OUT}/songs/tiny.mp3"
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "sine=frequency=300:duration=4", "-b:a", "48k", f], check=True)
    sh("push", f, "/data/local/tmp/tiny.mp3")
    shell(f"i=0; while [ $i -lt 3000 ]; do cp /data/local/tmp/tiny.mp3 \"{MUSIC}/Singer $((i%150)) - Track number $i.mp3\"; i=$((i+1)); done", timeout=300)
    note("songs on the phone", shell(f"ls {MUSIC} | wc -l").strip())
    start(); time.sleep(5); crashed("3000 songs")
    speed("3000 songs")
    for v in ("Artists", "Albums", "Genres"):
        home_base("Library"); tap(v); time.sleep(2); shot(f"3000 songs {v}")
    crashed("3000 songs views")


def random_taps():
    shell("logcat -b crash -c")
    for seed in (7, 42, 2026):
        start()
        out = shell(f"monkey -p {PKG} -s {seed} --throttle 90 --pct-touch 55 --pct-motion 20 --pct-nav 8 --pct-majornav 7 --pct-appswitch 4 --pct-syskeys 0 --pct-anyevent 0 --pct-trackball 0 --pct-flip 0 "
                    f"--pct-rotation 2 --pct-pinchzoom 4 --ignore-crashes --ignore-timeouts --ignore-security-exceptions 3500", timeout=600)
        lines = out.strip().splitlines()
        note(f"random taps {seed}", lines[:3] + ["..."] + lines[-2:])
        crashed(f"random taps {seed}")
        d.set_orientation("natural")
    shell("svc wifi enable; svc data enable")
    shot("after random taps")


# ------------------------------------------------------------ the car

CAR = "com.ahmedsoliman.cartest"

# rows of the photo the user sent of their own car, and other names the web gives songs
MESSY = [
    ("Tamer Hosny", "اتنين مجانين تامر حسني و ياسمينا العبد Etneen Magneen Tamer Hosny (feat. Yasmina El Abd Tamer Hosny)", "اتنين مجانين"),
    ("Ramy Sabry", "الكلام كله عادي تعالي", "الكلام كله عادي تعالي"),
    ("Tamer Hosny", "Tamer Hosny Kefaiak a'azar تامر حسني كفاياك أعذار ڤيديو", "كفاياك أعذار"),
    ("Amr Diab", "Amr Diab - Tamally Maak | عمرو دياب - تملي معاك (Official Video)", "تملي معاك"),
    ("Mohamed Hamaki", "حماقي - حاجة مستخبية (Official Lyrics Video)", "حاجة مستخبية"),
    ("Sherine", "شيرين - كتر خيري Sherine - Kattar Kheiry [HD]", "كتر خيري"),
]


def car_say(**extra):
    """Sends the pretend car screen (android/cartest) somewhere and returns what it saw."""
    shell("logcat -c -b main")
    args = " ".join(f"--{'ei' if isinstance(v, int) else 'es'} {k} {v if isinstance(v, int) else chr(39) + v.replace(chr(39), chr(39) + chr(92) + chr(39) + chr(39)) + chr(39)}" for k, v in extra.items())
    shell(f"am start -n {CAR}/.CarActivity {args}")
    page = extra.get("page")
    out = lambda: shell("logcat -d -b main -s CARTEST:I -v raw")
    if page and page != "now":
        wait(lambda: f"end {page}" in out(), 25)
        time.sleep(6)               # pictures
    else:
        time.sleep(4)
    return out()


def car_rows(log):
    """[(play or open, group, title, subtitle, id, picture address)]"""
    return [m.groups() for m in re.finditer(r"^row (\w+) \[(.*?)\] (.*?) / (.*?) <(.*?)> (\S*)$", log, re.M)]


def car():
    import hashlib, json, uuid
    print(sh("install", "-r", "-g", sys.argv[4], timeout=120).strip()[-100:])
    shell(f"am force-stop {PKG}")
    made = sorted(f for f in os.listdir(f"{OUT}/songs") if f.endswith(".mp3") and " - " in f and "Broken" not in f and "Empty" not in f)
    ident = lambda n: str(uuid.UUID(bytes=hashlib.md5(n.encode()).digest(), version=3))
    meta, ids, plays = {}, [], {}
    for i, (artist, title, _) in enumerate(MESSY):
        name = f"car{i}.mp3"
        sh("push", f"{OUT}/songs/{made[i]}", f"{MUSIC}/{name}")
        meta[ident(name)] = {"title": title, "artist": artist}
        plays[ident(name)] = 20 - i
        ids.append(ident(name))
    others = [ident(n) for n in made]
    lists = [("سواقة", ids + others[:6]), ("Tamer Hosny", [ids[0], ids[2]]), ("سهرة الخميس", others[4:16]), ("قديم", others[12:15])]
    files = f"/data/data/{PKG}/files"
    json.dump({"songs": meta, "favorites": ids[:3] + others[:3], "plays": plays}, open(f"{OUT}/library.json", "w"), ensure_ascii=False)
    json.dump([{"id": f"list{i}", "name": n, "songIds": s} for i, (n, s) in enumerate(lists)], open(f"{OUT}/playlists.json", "w"), ensure_ascii=False)
    for f in ("library.json", "playlists.json"):
        sh("push", f"{OUT}/{f}", f"{files}/{f}")
    shell(f"chown $(stat -c %u:%g {files}) {files}/library.json {files}/playlists.json; restorecon -R {files}")

    # the car opens Tarab while the app itself is closed, as it does every morning
    log = car_say(page="as_home")
    tabs, home = car_rows(log.split("page as_home")[0]), car_rows(log.split("page as_home")[-1])
    report(len(tabs) == 4, "the car has four tabs, none behind More", str([t[2] for t in tabs]))
    report(all(t[5].startswith("android.resource:") for t in tabs), "tabs have real icons")
    report(len(home) > 15 and all(h[5].startswith("content://") for h in home), "the car's home is full and every tile has a picture", f"{len(home)} tiles")
    latin = [h[2] for h in home + tabs if re.search("[A-Za-z]{2}", h[2])]
    report(not latin, "the car's home is all Arabic", str(latin))
    shot("car home")
    for down in (330, 760, 1200):
        car_say(page="as_home", down=down); shot(f"car home {down}")

    log = car_say(page="as_playlists"); shot("car playlists")
    rows = car_rows(log.split("page as_playlists")[-1])
    report({"سواقة", "تامر حسني"} <= {r[2] for r in rows} and all("أغنية" in r[3] for r in rows), "playlists have covers, names and lengths", str([r[2:4] for r in rows])[:300])
    log = car_say(page="as_pl_list0"); shot("car a playlist")
    rows = car_rows(log.split("page as_pl_list0")[-1])
    got = [r[2] for r in rows[1:1 + len(MESSY)]]
    report(got == [m[2] for m in MESSY], "song names are short in the car", str(got))
    second = rows[3][4] if len(rows) > 3 else ""

    car_say(tap=second)
    report(bool(wait(lambda: media()[0] == 3, 12)), "a tapped song plays with the app closed", str(media()))
    now = car_say(page="now"); shot("car now playing")
    report(f"title={MESSY[2][2]} artist=تامر حسني art=512x512" in now, "the player shows the short name and a square cover", now[-300:])
    report("queue=12" in now, "the whole playlist is queued", now[-300:])
    shell("input keyevent KEYCODE_MEDIA_NEXT"); time.sleep(3)
    report("title=تملي معاك" in car_say(page="now"), "next follows the playlist")
    for name in ("FAVOURITE", "SHUFFLE", "REPEAT", "SIMILAR"):
        car_say(press=name)
    now = car_say(page="now"); shot("car buttons on")
    report("state=3" in now and "title=تملي معاك" in now, "the buttons don't disturb the song", now[-300:])

    log = car_say(page="as_artists"); time.sleep(8); car_say(page="as_artists"); shot("car singers")
    rows = car_rows(log.split("page as_artists")[-1])
    report(bool(rows) and rows[0][2] == "تامر حسني" and len({r[2] for r in rows}) == len(rows), "each singer once, most played first", str([r[2] for r in rows]))
    car_say(page="as_library"); shot("car library")
    note("photos of singers", shell(f"ls /data/data/{PKG}/cache/car | grep -c singer_").strip())

    for tile in ("do:play:as_st_drive", "do:play:as_st_trip20", "do:mix:as_songs"):
        shell("input keyevent KEYCODE_MEDIA_PAUSE"); time.sleep(1.5)
        car_say(tap=tile)
        report(bool(wait(lambda: media()[0] == 3, 12)), f"one tap plays {tile}", str(media()))
    car_say(say="تملي معاك"); time.sleep(6)
    now = car_say(page="now")
    report("title=تملي معاك" in now and "state=3" in now, "a song asked for by voice plays", now[-300:])

    for page in ("as_reciters", "as_rd_egypt"):
        log = car_say(page=page); shot(f"car {page}")
        rows = car_rows(log.split(f"page {page}")[-1])
        note(page, f"{len(rows)} rows: {[r[2] for r in rows[:5]]}")
    log = car_say(page="as_find_x")   # an unknown page is empty, not a crash
    bad = [l for l in log.splitlines() if "FAILED" in l]
    report(not bad, "every picture opens from outside the app", str(bad[:3]))
    start(); shot("the phone after the car")
    report(bool(pid()), "the app opens after the car used it")


def studio_song():
    """A voice (a talking computer) over chords, with both parts kept to compare against."""
    w = f"{OUT}/songs/w"; os.makedirs(w, exist_ok=True)
    text = "Tonight I am singing for you my love, the moon is above the river and the night is long. " * 6
    subprocess.run(["espeak-ng", "-v", "en-us", "-s", "120", "-p", "45", "-w", f"{w}/say.wav", text], check=True)
    chords = "+".join(f"0.07*sin(2*PI*{f}*t)" for f in (110, 220, 277.2, 329.6)) + "+0.35*sin(2*PI*65*t)*exp(-12*mod(t\\,0.5))"
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", f"{w}/say.wav", "-af", "volume=1.0,apad", "-t", "36", "-ar", "44100", "-ac", "2", f"{w}/voice.wav"], check=True)
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", f"aevalsrc={chords}:d=36:s=44100", "-ac", "2", f"{w}/music.wav"], check=True)
    f = f"{OUT}/songs/ليلى - سهرانة.mp3"
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", f"{w}/voice.wav", "-i", f"{w}/music.wav", "-filter_complex", "amix=inputs=2:normalize=0",
                    "-b:a", "192k", "-metadata", "title=سهرانة", "-metadata", "artist=ليلى", f], check=True)
    lrc = f[:-4] + ".lrc"
    lines = ["يا ليل طول شوية", "على ضي القمر سهرانة", "واحكي للنيل حكاية", "عن حبيبي اللي وحشني", "قول له يرجع لي تاني", "والدنيا تبقى أجمل"]
    open(lrc, "w", encoding="utf-8").write("\n".join(f"[00:{i * 6:02d}.50]{l}" for i, l in enumerate(lines)))
    for x in (f, lrc):
        sh("push", x, f"{MUSIC}/{os.path.basename(x)}")


def pcm(path, rate=11025):
    import array
    raw = subprocess.run(["ffmpeg", "-loglevel", "error", "-i", path, "-ac", "1", "-ar", str(rate), "-f", "s16le", "-"], capture_output=True).stdout
    return array.array("h", raw[:len(raw) // 2 * 2])


def alike(a, b):
    """Best correlation over small shifts: encoders add a few hundredths of a second."""
    best = 0
    for lag in range(-700, 701, 1):
        x, y = (a[lag:], b) if lag >= 0 else (a, b[-lag:])
        n = min(len(x), len(y)) // 7
        if n < 100: return 0
        x, y = x[:n * 7:7], y[:n * 7:7]
        xy = sum(p * q for p, q in zip(x, y)); xx = sum(p * p for p in x) or 1; yy = sum(q * q for q in y) or 1
        best = max(best, xy / (xx * yy) ** 0.5)
    return best


def pull(path, name):
    sh("pull", path, f"{OUT}/{name}", timeout=120)
    return f"{OUT}/{name}"


STUDIO = f"/sdcard/Android/data/{PKG}/files/Studio"


def studio():
    shell(f"am force-stop {PKG}"); studio_song(); start()
    home_base("More"); tap("Tarab studio", scroll=True); shot("studio home")
    if not tap("سهرانة", scroll=True):
        return report(False, "the studio lists the songs")
    shot("studio before")
    tap("Separate the voice"); time.sleep(4); shot("studio working")
    t = time.time()
    # the screen goes off half way: the work has to go on
    shell("input keyevent KEYCODE_HOME"); time.sleep(5); shell("cmd statusbar expand-notifications"); time.sleep(2); shot("studio notification"); shell("cmd statusbar collapse")
    done = wait(lambda: "done" in shell(f"ls {STUDIO}/*/ 2>/dev/null"), 420, 3)
    report(bool(done), "a song is separated on the phone, in the background", f"{time.time() - t:.0f} s for 36 s of song")
    if not done:
        return
    d_ = shell(f"dirname {STUDIO}/*/done").strip()
    v, m = pull(f"{d_}/voice.m4a", "voice.m4a"), pull(f"{d_}/music.m4a", "music.m4a")
    tv, tm = pcm(f"{OUT}/songs/w/voice.wav", 4000), pcm(f"{OUT}/songs/w/music.wav", 4000)
    pv, pm = pcm(v, 4000), pcm(m, 4000)
    a, b = alike(pv[:40000], tv[:40000]), alike(pm[:40000], tm[:40000])
    report(a > 0.85 and b > 0.85, "voice and music really are apart", f"voice {a:.2f}, music {b:.2f} (1 = perfect)")

    start(); time.sleep(2); shot("studio mixer")
    tap("Play"); time.sleep(5); shot("studio playing"); tap("Pause")
    report(media()[0] != 3, "the main player is quiet meanwhile", str(media()))
    began = time.time()
    if tap("Sing and record"):
        time.sleep(1); shot("studio countdown"); time.sleep(9); shot("studio singing")
        tap("I'm done"); sang = time.time() - began; time.sleep(5); shot("studio result")
        ok = tap("Save", 6) and find("Share", 60); shot("studio saved")
        n = shell(f"ls /sdcard/Android/data/{PKG}/files/Sung | grep -c m4a").strip()
        f = shell(f"ls /sdcard/Android/data/{PKG}/files/Sung/*.m4a").strip()
        length = len(pcm(pull(f, "sung.m4a"), 4000)) / 4000 if n == "1" else 0
        # as long as the singing took on this machine, less the countdown and the taps
        report(bool(ok) and max(4, sang - 9) < length < sang, "a recording is mixed and saved", f"{length:.1f} s, {sang:.1f} s between the taps")
    else:
        report(False, "the sing button is there")
    d.press("back"); time.sleep(1.5); shot("studio home after")
    d.press("back"); time.sleep(1)


def video():
    home_base("Library"); play("سهرانة"); time.sleep(8); shell("input keyevent KEYCODE_MEDIA_PAUSE")
    shell(f"rm -rf /data/data/{PKG}/cache/share")
    home_base("Library"); tap("Songs", 1)
    e = find("سهرانة", 3)
    if e is None: tap("سهرانة", scroll=True); e = find("سهرانة", 3)
    if e:
        # the three dots of the same row
        y = e.info["bounds"]["top"]
        dots = [m for w in words("More") for m in d(packageName=PKG, description=w)]
        if dots: min(dots, key=lambda m: abs(m.info["bounds"]["top"] - y)).click(); time.sleep(1.5)
    shot("song menu")
    if not tap("Status video", scroll=True):
        return report(False, "the song menu offers the video")
    time.sleep(3); shot("video cover")
    tap("Words"); time.sleep(2); shot("video words")
    tap("15 sec"); time.sleep(1); t = time.time(); tap("Make the video")
    ok = find("Share the video", 240)
    report(bool(ok), "a status video is made", f"{time.time() - t:.0f} s for 15 s")
    shot("video done")
    f = shell(f"ls /data/data/{PKG}/cache/share/*.mp4").strip()
    p = pull(f, "status.mp4")
    probe = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "stream=codec_name,width,height,duration,nb_frames", "-of", "csv", p], capture_output=True).stdout.decode()
    report("h264,720,1280" in probe and "aac" in probe, "the video has picture and sound", probe.replace("\n", " "))
    for s in (1, 5, 9, 13):
        out = f"{OUT}/shots/video-{s}.png"
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-ss", str(s), "-i", p, "-frames:v", "1", out])
        shots.append((f"frame at {s} s", out))
    if tap("Save to gallery"):
        time.sleep(3)
        report("mp4" in shell("ls /sdcard/Movies/Tarab"), "the video is in the gallery")
    d.press("back"); time.sleep(1)


def game():
    home_base("More"); tap("Guess the song", scroll=True); shot("game start")
    tap("Start"); time.sleep(4); shot("game question")
    w, h = d.window_size()
    for i in range(10):
        d.click(w // 2, int(h * (0.62 + 0.09 * (i % 4)))); time.sleep(0.6)
        if i == 0: shot("game answer")
        time.sleep(5.5)
    end = wait(lambda: find("Play again", 1), 90)
    shot("game over")
    report(bool(end), "a game runs to its end")
    d.press("back"); time.sleep(1)


FILES = f"/data/data/{PKG}/files"
PARTY = [("كريم", "رقصة النجوم", 98), ("سلمى", "ليالي الصيف", 104), ("حسن", "على الموج", 109), ("دنيا", "ضحكة القمر", 94)]


def melody(seed, bpm, seconds):
    """Half a second at a time: a made-up tune in one key, as (frequency, length) pairs."""
    r = random.Random(seed); scale = [0, 2, 3, 5, 7, 8, 10, 12, 14, 15]; at = 4; out = []; t = 0
    while t < seconds:
        at = max(0, min(9, at + r.choice([-3, -2, -1, 1, 2, 3]))); n = r.choice([1, 1, 2]) * 60 / bpm
        out.append((262 * 2 ** (scale[at] / 12), n)); t += n
    return out


def tone(notes, rate, harmonics, stretch=1.0, shift=1.0):
    import numpy as np
    f = np.concatenate([np.full(int(n * stretch * rate), q * shift) for q, n in notes])
    # a voice never holds a note perfectly still
    t = np.arange(len(f)) / rate; f = f * (1 + 0.006 * np.sin(2 * np.pi * 5.5 * t)); ph = 2 * np.pi * np.cumsum(f) / rate
    gap = np.concatenate([np.minimum(1, np.minimum(np.arange(int(n * stretch * rate)), np.arange(int(n * stretch * rate))[::-1]) / (0.03 * rate)) for _, n in notes])
    return sum(h * np.sin(k * ph) for k, h in enumerate(harmonics, 1)) * gap


def save_wav(x, path, rate=44100):
    import numpy as np, wave
    with wave.open(path, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(rate); w.writeframes((np.clip(x, -1, 1) * 32767).astype("<i2").tobytes())


def party_songs():
    import numpy as np
    r = 44100; w = f"{OUT}/songs/w"; os.makedirs(w, exist_ok=True)
    for i, (who, name, bpm) in enumerate(PARTY):
        lead = tone(melody(i, bpm, 100), r, [1, .6, .5, .3, .2])[:100 * r]; n = len(lead); t = np.arange(n) / r; b = 60 / bpm
        kick = np.sin(2 * np.pi * 60 * (t % b)) * np.exp(-18 * (t % b)); snare = np.random.default_rng(i).normal(size=n) * np.exp(-30 * ((t + b) % (2 * b)))
        bass = np.sin(2 * np.pi * 65.4 * t) * (((t / b) % 4) < 1)
        save_wav(0.13 * lead + 0.4 * kick + 0.08 * snare + 0.15 * bass, f"{w}/p.wav")
        f = f"{OUT}/songs/{who} - {name}.mp3"
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", f"{w}/p.wav", "-ac", "2", "-b:a", "128k", "-metadata", f"title={name}", "-metadata", f"artist={who}", f], check=True)
        sh("push", f, f"{MUSIC}/{os.path.basename(f)}")
    # what somebody would hum: a piece of the third one, lower, slower, with a softer sound
    m = melody(2, PARTY[2][2], 100); at = 0; piece = []
    for q, n in m:
        if 40 <= at < 53: piece.append((q, n))
        at += n
    save_wav(0.5 * tone(piece, r, [1, .4, .15], 1.06, 2 ** (-3 / 12)), f"{OUT}/songs/hum.wav")
    # a real voice whose words everybody can check
    f = f"{OUT}/songs/قارئ - الفاتحة.mp3"
    subprocess.run(["curl", "-sfL", "-o", f, "https://cdn.islamic.network/quran/audio-surah/128/ar.alafasy/1.mp3"], check=True)
    lines = ["بسم الله الرحمن الرحيم", "الحمد لله رب العالمين", "الرحمن الرحيم", "مالك يوم الدين", "إياك نعبد وإياك نستعين", "اهدنا الصراط المستقيم",
             "صراط الذين أنعمت عليهم", "غير المغضوب عليهم ولا الضالين"]
    open(f[:-4] + ".lrc", "w", encoding="utf-8").write("\n".join(lines))
    for x in (f, f[:-4] + ".lrc"):
        sh("push", x, f"{MUSIC}/{os.path.basename(x)}")


def new_songs():
    shell(f"am force-stop {PKG}"); party_songs(); start()


def sing_into_microphone(path, rate=44100):
    """The emulator takes sound for its microphone over its remote control (gRPC). Returns when all of it was heard."""
    import grpc, wave
    from grpc_tools import protoc
    p = os.environ["ANDROID_HOME"] + "/emulator/lib"; made = f"{OUT}/grpc"; os.makedirs(made, exist_ok=True)
    import grpc_tools
    if protoc.main(["", f"-I{p}", f"-I{os.path.dirname(grpc_tools.__file__)}/_proto", f"--python_out={made}", f"--grpc_python_out={made}", f"{p}/emulator_controller.proto"]) != 0:
        raise RuntimeError("no description of the emulator's remote control")
    sys.path.insert(0, made)
    import emulator_controller_pb2 as pb, emulator_controller_pb2_grpc as rpc
    with wave.open(path) as w: sound = w.readframes(w.getnframes())
    form = pb.AudioFormat(samplingRate=rate, channels=pb.AudioFormat.Mono, format=pb.AudioFormat.AUD_FMT_S16)
    bit = rate // 10 * 2
    rpc.EmulatorControllerStub(grpc.insecure_channel("localhost:8554")).injectAudio((pb.AudioPacket(format=form, audio=sound[i:i + bit]) for i in range(0, len(sound), bit)), timeout=40)


def put(text):
    """Types into the search field, bringing it onto the screen first; back is only pressed for the keyboard."""
    for _ in range(6):
        if d(className="android.widget.EditText").exists: break
        d.swipe(0.5, 0.75, 0.5, 0.45, 0.15); time.sleep(0.6)
    d(className="android.widget.EditText").click(); time.sleep(0.8)
    d(className="android.widget.EditText").set_text(text); time.sleep(1.2)
    if "mInputShown=true" in shell("dumpsys input_method"): d.press("back"); time.sleep(0.8)


def pick(text):
    put(text)
    rows = [x for x in d(packageName=PKG, text=text) if x.info["className"] != "android.widget.EditText"]
    if rows: rows[-1].click(); time.sleep(0.8)
    return bool(rows)


def light_words():
    play("الفاتحة"); home_base("Home")
    if not tap("الفاتحة", 3):
        w, h = d.window_size(); d.click(w * 0.6, h * 0.86); time.sleep(1.5)
    # the recitation lasts 51 s: held still, or a slow phone is on the next song by the time of the tap
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    tap("Lyrics"); time.sleep(2); shot("words before")
    if not tap("Light up every word (72 MB, once)", 8):
        return report(False, "the words can be lit")
    time.sleep(3); shot("words working")
    t = time.time()
    done = wait(lambda: "<" in shell(f"cat {FILES}/lyrics/*.words"), 300, 2)
    report(bool(done), "the words get their times", f"{time.time() - t:.0f} s with the download")
    got = [int(a) * 60 + float(b) for a, b in re.findall(r"<(\d+):([\d.]+)>", shell(f"cat {FILES}/lyrics/*.words"))]
    report(len(got) >= 25 and got == sorted(got) and got[-1] - got[0] > 15, "every word has a time, in order", f"{len(got)} times, {got[:1]} to {got[-1:]}")
    shell("input keyevent KEYCODE_MEDIA_PREVIOUS"); time.sleep(1); shell("input keyevent KEYCODE_MEDIA_PLAY"); time.sleep(5)
    for i in range(3):
        time.sleep(2.2); shot(f"words lit {i}")
    d.press("back"); time.sleep(1); d.press("back"); time.sleep(1)


def humming():
    import threading
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    home_base("More"); tap("Hum it", scroll=True); time.sleep(2); shot("hum page")
    knows = lambda: any(d(packageName=PKG, textContains=x).exists for x in ("حافظ ألحان", "I know the tunes"))
    report(bool(wait(knows, 600, 3)), "the tunes of the library are learned")
    said = []
    def sing():
        try: sing_into_microphone(f"{OUT}/songs/hum.wav")
        except Exception as e: said.append(f"{type(e).__name__}: {e}"[:400])
    if not tap("Start humming"):
        return report(False, "the hum button is there")
    p = threading.Thread(target=sing); p.start()
    time.sleep(8); shot("humming"); p.join(); note("microphone", said or "sung to the end"); tap("I'm done", 2)
    hit = wait(lambda: any(d(packageName=PKG, textContains=x).exists for x in ("اللي دندنته", "where you hummed")), 40)
    shot("hum result")
    # the list is best first: the hummed song must be the highest one on the screen
    tops = {n: d(packageName=PKG, text=n).info["bounds"]["top"] for _, n, _ in PARTY if d(packageName=PKG, text=n).exists}
    report(bool(hit) and tops and min(tops, key=tops.get) == PARTY[2][1], "a hummed tune finds its song", str(tops))
    if hit and tap(PARTY[2][1]):
        ok = wait(lambda: media()[0] == 3, 8)
        report(bool(ok) and 30_000 < media()[1] < 62_000, "it plays from where it was hummed (40 to 53 s)", str(media()))
        shell("input keyevent KEYCODE_MEDIA_PAUSE")
    d.press("back"); time.sleep(1)


def party():
    import numpy as np
    home_base("More"); tap("Party DJ", scroll=True); time.sleep(1.5); shot("party page")
    note("picked", [pick(n) for _, n, _ in PARTY])
    for _ in range(4): d.swipe(0.5, 0.35, 0.5, 0.8, 0.15); time.sleep(0.4)
    shot("party picked")
    if not tap("Make the party", scroll=True):
        return report(False, "the party can be made")
    time.sleep(5); shot("party working"); shell("input keyevent KEYCODE_HOME"); t = time.time()
    look = lambda: [l for l in shell(f"ls {MUSIC}").splitlines() if ("دي جي طرب" in l or "Tarab DJ" in l) and l.endswith(".m4a")]
    f = wait(look, 420, 3)
    report(bool(f), "a party is mixed in the background", f"{time.time() - t:.0f} s for {len(PARTY)} songs")
    if not f: start(); shot("party failed"); return
    x = np.array(pcm(pull(f"{MUSIC}/{f[0]}", "party.m4a"), 11025), dtype=float) / 32768
    note("party length", f"{len(x) / 11025:.0f} s")
    # the drum of every song, whoever plays: one steady row of beats, also where two songs meet
    low = np.convolve(x, np.ones(40) / 40, "same")[::5]; e = np.convolve(low ** 2, np.ones(40) / 40, "same"); fps = 2205
    up = np.maximum(0, e[60:] - e[:-60]); hits = []; i = 0; top = np.percentile(up, 99) * 0.35
    while i < len(up):
        if up[i] > top: j = i + int(np.argmax(up[i:i + 300])); hits.append(j / fps); i = j + 700
        else: i += 1
    gaps = np.diff(hits); good = np.mean([any(abs(g / k - b) < 0.05 for k in (1, 2) for b in np.arange(60 / 111, 60 / 92, 0.01)) for g in gaps])
    report(len(x) / 11025 > 180 and good > 0.93, "the beat goes on through the whole party", f"{len(hits)} beats, {good:.2f} of the gaps right")
    start(); time.sleep(2); shot("party done")
    d.press("back"); time.sleep(1)


def mash():
    """Two sung songs: the voice of one over the music of the other."""
    for i, (who, name, rate, pitch, bpm, root) in enumerate([("نادر", "سلام", 110, 40, 100, 110), ("هالة", "حنين", 125, 70, 106, 123.5)]):
        w = f"{OUT}/songs/w"; b = 60 / bpm
        subprocess.run(["espeak-ng", "-v", "en-us", "-s", str(rate), "-p", str(pitch), "-w", f"{w}/s.wav", "The moon is above the river and the night is long, tonight I am singing for you my love. " * 6], check=True)
        music = "+".join(f"0.07*sin(2*PI*{root * k}*t)" for k in (1, 2, 2.52, 3)) + f"+0.4*sin(2*PI*62*t)*exp(-12*mod(t\\,{b:.5f}))+0.1*(random(0)*2-1)*exp(-40*mod(t+{b:.5f}\\,{2 * b:.5f}))"
        f = f"{OUT}/songs/{who} - {name}.mp3"
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", f"{w}/s.wav", "-f", "lavfi", "-i", f"aevalsrc={music}:d=48:s=44100", "-filter_complex", "[0:a]aresample=44100,apad[a];[a][1:a]amix=inputs=2:normalize=0:duration=shortest",
                        "-ac", "2", "-b:a", "192k", "-metadata", f"title={name}", "-metadata", f"artist={who}", f], check=True)
        sh("push", f, f"{MUSIC}/{os.path.basename(f)}")
    shell(f"am force-stop {PKG}"); start()
    home_base("More"); tap("One singer, another music", scroll=True); time.sleep(1.5); shot("mash page")
    pick("سلام"); pick("حنين")
    shot("mash chosen")
    if not tap("Separate the voice"):
        return report(False, "two songs are chosen")
    t = time.time()
    made = wait(lambda: "voice-" in shell(f"ls /data/data/{PKG}/cache/mash 2>/dev/null") and find("Save it as a song", 1), 900, 5)
    report(bool(made), "one singer is laid over the other music", f"{time.time() - t:.0f} s, with taking both apart")
    time.sleep(3); shot("mash playing")
    if made and tap("Higher"):
        time.sleep(4); wait(lambda: find("Save it as a song", 1), 60); shot("mash higher")
        tap("Save it as a song", scroll=True)
        ok = wait(lambda: "سلام × حنين" in shell(f"ls {MUSIC}") and ".part" not in shell(f"ls {MUSIC}"), 90, 2)
        shot("mash saved")
        f = [l for l in shell(f"ls {MUSIC}").splitlines() if "×" in l and l.endswith(".m4a")]
        n = len(pcm(pull(f"{MUSIC}/{f[0]}", "mash.m4a"), 4000)) / 4000 if f else 0
        report(bool(ok) and 45 < n < 52, "it is saved as a song", f"{n:.0f} s")
    d.press("back"); time.sleep(1)


def eight_songs():
    """Songs whose answers are known: an old recording and its clean twin, four chords on a beat, a long introduction."""
    import numpy as np
    r = 44100; w = f"{OUT}/songs/w"; os.makedirs(w, exist_ok=True); rng = np.random.default_rng(8)
    def song(x, who, name):
        save_wav(x, f"{w}/e.wav"); f = f"{OUT}/songs/{who} - {name}.mp3"
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", f"{w}/e.wav", "-ac", "2", "-b:a", "192k", "-metadata", f"title={name}", "-metadata", f"artist={who}", f], check=True)
        sh("push", f, f"{MUSIC}/{os.path.basename(f)}")
    # an old record: rests in the melody, hiss and 3 scratches a second
    lead = 0.5 * tone(melody(5, 90, 30), r, [1, .5, .3, .2])[:30 * r]; lead *= (np.arange(len(lead)) / r % 4) < 3.2
    old = lead + rng.normal(0, 0.02, len(lead))
    for at in rng.integers(r, len(old) - r, 90): old[at:at + 5] += np.array([.6, -.5, .4, -.3, .2]) * rng.choice([-1, 1])
    save_wav(lead, f"{w}/clean.wav"); song(old, "منيرة", "اسطوانة قديمة")
    # C, A minor, F, G: two seconds each, with a drum on every half second and a bass
    t = np.arange(48 * r) / r; x = 0.3 * np.sin(2 * np.pi * 55 * (t % .5)) * np.exp(-18 * (t % .5)); notes = {"C": (48, 0, 4, 7), "Am": (45, 0, 3, 7), "F": (41, 0, 4, 7), "G": (43, 0, 4, 7)}
    for i, (root, *kind) in enumerate(notes.values()):
        on = (t // 2 % 4) == i; e = np.exp(-1.2 * (t % 2))
        for n in [root] + [root + 12 + k for k in kind] + [root + 24 + k for k in kind]:
            f = 440 * 2 ** ((n - 69) / 12); x += on * e * 0.06 * sum(np.sin(2 * np.pi * f * h * t) / h for h in (1, 2, 3))
    song(x, "سيد", "أربع كوردات")


def nearness(got, want):
    """How far what is left over lies under the song, in dB. Files start a little late, not always by whole samples, and that is no fault."""
    import numpy as np
    n = 1 << 19; a, b = np.array(got[:n], float), np.array(want[:n], float)
    c = np.fft.irfft(np.fft.rfft(a, 2 * n) * np.conj(np.fft.rfft(b, 2 * n))); late = int(np.argmax(c[:8000]))
    m = min(len(a) - late, len(b)) - 10; x = np.stack([a[max(0, late + k):][:m - 4] for k in range(-2, 3)], 1) if late > 2 else np.stack([a[k:][:m - 4] for k in range(5)], 1)
    y = b[:len(x)]; k = np.linalg.lstsq(x, y, rcond=None)[0]
    return 10 * np.log10(np.sum(y ** 2) / np.sum((x @ k - y) ** 2))


def open_player(title):
    """From the mini player to the full one."""
    play(title); home_base("Home")
    if not tap(title, 3):
        w, h = d.window_size(); d.click(w * 0.6, h * 0.885); time.sleep(1.5)


def eight():
    import json
    import numpy as np
    shell(f"am force-stop {PKG}"); studio_song(); eight_songs(); start()
    # ---- an old recording
    home_base("More"); tap("Bring old recordings back", scroll=True); shot("clean page")
    if pick("اسطوانة قديمة") and tap("Clean it", scroll=True):
        t = time.time(); ok = wait(lambda: "about" in shell(f"ls {STUDIO}/clean-*/ 2>/dev/null"), 120, 1); time.sleep(3); shot("clean done")
        report(bool(ok), "an old recording is cleaned", f"{time.time() - t:.0f} s for 30 s of song")
        if ok:
            f = shell(f"ls {STUDIO}/clean-*/clean.m4a").strip(); want = pcm(f"{OUT}/songs/w/clean.wav", 44100)
            gain = nearness(pcm(pull(f, "clean.m4a"), 44100), want) - nearness(pcm(f"{OUT}/songs/منيرة - اسطوانة قديمة.mp3", 44100), want)
            report(gain > 1, "it is nearer to the clean song than before", f"{gain:.1f} dB")
            # the melody rests from 3.2 to 4 s of every 4: there the hiss is heard alone
            def rests(path):
                x = np.array(pcm(path, 44100), float); return 10 * np.log10(np.mean([np.mean(x[int((4 * i + 3.4) * 44100):int((4 * i + 3.9) * 44100)] ** 2) for i in range(1, 7)]))
            less = rests(f"{OUT}/songs/منيرة - اسطوانة قديمة.mp3") - rests(f"{OUT}/clean.m4a"); report(less > 8, "the hiss between the notes is gone", f"{less:.0f} dB quieter")
            tap("Before"); time.sleep(1.5); shot("clean before"); tap("After")
        n = len(shell(f"ls {MUSIC}").splitlines()); tap("Save it as a song", scroll=True); time.sleep(3)
        report(len(shell(f"ls {MUSIC}").splitlines()) == n + 1, "the cleaned song is a new one, the old stays")
    else: report(False, "the page for old recordings works")
    d.press("back"); time.sleep(1)
    # ---- chords
    home_base("More"); tap("Chords and maqam", scroll=True); shot("chords page")
    if pick("أربع كوردات") and tap("Find the chords"):
        t = time.time(); ok = wait(lambda: ".json" in shell(f"ls {FILES}/chords"), 240, 2); time.sleep(2); shot("chords found")
        o = json.loads(shell(f"cat {FILES}/chords/*.json")) if ok else {}
        want = [0, 9, 5, 7]; got = [(a, b, r) for a, b, r, _ in o.get("c", [])]
        right = sum(max(0, min(b, 2000 * i + 2000) - max(a, 2000 * i)) for a, b, r in got for i in range(24) if r == want[i % 4]) / 48000
        report(right > 0.7, "the chords are the ones that are played", f"{right:.2f} of the time, {time.time() - t:.0f} s, bpm {o.get('bpm')}, tuning {o.get('off')}, maqam {o.get('m')}")
        tap("Play the song"); time.sleep(5); shot("chords playing"); tap("Higher", scroll=True); time.sleep(2); shot("chords higher")
        report(media()[0] == 3, "the song plays on in another key", str(media())); shell("input keyevent KEYCODE_MEDIA_PAUSE")
    else: report(False, "the page for players works")
    d.press("back"); time.sleep(1)
    # ---- the band apart
    home_base("More"); tap("Instrument mixer", scroll=True); shot("mixer page")
    if pick("سهرانة") and tap("Take the band apart"):
        t = time.time(); time.sleep(4); shot("mixer working")
        ok = wait(lambda: "done" in shell(f"ls {STUDIO}/band-*/ 2>/dev/null"), 900, 4); time.sleep(4); shot("mixer done")
        report(bool(ok), "the band is taken apart", f"{time.time() - t:.0f} s for 36 s of song")
        if ok:
            dir_ = shell(f"dirname {STUDIO}/band-*/done").strip()
            p = [np.array(pcm(pull(f"{dir_}/{n}.m4a", f"{n}.m4a"), 8000), float) for n in ("drums", "bass", "rest")]; n = min(map(len, p)); total = sum(x[:n] for x in p)
            m = pcm(f"{OUT}/songs/w/music.wav", 8000); a = alike([int(v) for v in total[:40000]], m[:40000])
            report(a > 0.8 and 35 < n / 8000 < 38, "drums, bass and the rest together are the music", f"{a:.2f}, {n / 8000:.1f} s")
            if tap("Only this"): time.sleep(2); shot("mixer only the singer")
    else: report(False, "the mixer page works", )
    shell("cmd statusbar collapse"); d.press("back"); time.sleep(1)


def parts():
    """The parts of a song and the introduction that is skipped."""
    open_player("سهرانة"); shell("input keyevent KEYCODE_MEDIA_PAUSE")
    # by its description: the bottom bar, still there while the player opens, has a text with the same name
    dots = d(packageName=PKG, description=AR.get("More", "More"))
    if dots.wait(timeout=6): time.sleep(0.8); dots.click()
    time.sleep(1.5); shot("player more")
    if not tap("Parts of the song", scroll=True): return report(False, "the player offers the parts")
    ok = wait(lambda: ".json" in shell(f"ls {FILES}/parts"), 120, 2); time.sleep(1.5); shot("parts")
    report(bool(ok), "the song is listened to for its parts", shell(f"cat {FILES}/parts/*.json")[:200])
    d.press("back"); time.sleep(1); shot("player with parts"); d.press("back"); time.sleep(1)


def clip():
    """YouTube often turns away computers in data centres, so only the page itself is judged here."""
    open_player("نور العين")
    if not tap("Clip"): return report(False, "the player offers the clip")
    time.sleep(25); shot("clip")
    top = shell("dumpsys activity activities | grep -m1 topResumedActivity"); report("ClipActivity" in top, "the clip page is open", top.strip()[-120:])
    note("clip", [e.info.get("text") for e in d(packageName=PKG, className="android.widget.TextView")])
    # a video of our own, so that the picture, the small window and the way back can be judged
    f = f"{OUT}/songs/w/clip.mp4"
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=s=640x360:r=25", "-f", "lavfi", "-i", "sine=440", "-t", "60", "-pix_fmt", "yuv420p", "-c:v", "libx264", "-c:a", "aac", f], check=True)
    to = f"/sdcard/Android/data/{PKG}/files/clip.mp4"; sh("push", f, to); d.press("back"); time.sleep(1.5)
    page = f"am start -n {PKG}/com.ahmedsoliman.asmusic.ClipActivity"
    shell(f"{page} -d file://{to}"); time.sleep(5); shot("clip playing")
    d.click(0.5, 0.75); time.sleep(0.8); shot("clip buttons")
    if tap("Small window", 2):
        time.sleep(3); shot("clip small window"); report("mode=pinned" in shell("dumpsys activity activities"), "the clip floats over the app")
        report(media()[0] == 3, "and goes on playing there", str(media()))
        shell(page); time.sleep(2); shot("clip large again")
    else: report(False, "the clip has a button for the small window")
    d.press("back"); time.sleep(2); shot("clip closed")
    report("ClipActivity" not in shell("dumpsys activity activities | grep -m1 topResumedActivity"), "back leads to the song again")
    shell("input keyevent KEYCODE_MEDIA_PAUSE")


def walking():
    """Steps are played into the motion sensor over the emulator's console."""
    import math, socket
    open_player("تملي معاك")
    if not tap("Speed"): return report(False, "the speed sheet opens")
    sw = d(packageName=PKG, className="android.view.View", checkable=True)
    if not sw.exists: shot("walking no switch"); return report(False, "the switch for steps is there")
    sw[-1].click() if len(sw) > 1 else sw.click(); time.sleep(1)
    c = socket.create_connection(("localhost", 5554)); time.sleep(0.5); c.recv(4096)
    c.sendall(("auth " + open(os.path.expanduser("~/.emulator_console_auth_token")).read().strip() + "\n").encode()); time.sleep(0.3)
    t0 = time.time(); seen = None
    while time.time() - t0 < 25:
        t = time.time() - t0; up = 9.8 + 2.6 * math.sin(2 * math.pi * 110 / 60 * t) + 0.8 * math.sin(4 * math.pi * 110 / 60 * t)
        c.sendall(f"sensor set acceleration 0.5:{up:.2f}:1.0\n".encode()); time.sleep(0.02)
        if int(t * 50) % 200 == 199: c.setblocking(False); _ = c.recv(65536) if t > 1 else b""; c.setblocking(True)
    m = re.search(r"(\d+) (?:خطوة|steps)", d.dump_hierarchy()); seen = int(m[1]) if m else None
    shot("walking"); c.close(); shell("input keyevent KEYCODE_MEDIA_PAUSE")
    report(seen is not None and abs(seen - 110) <= 6, "the steps are counted (110 a minute)", str(seen))
    d.press("back"); time.sleep(1); d.press("back"); time.sleep(1)


def story():
    """The page, the encyclopedia and the voice; a phone without an Arabic voice has to say so."""
    home_base("More"); tap("The story of a singer", scroll=True); time.sleep(1.5); shot("story page")
    if not pick("أم كلثوم") or not tap("Make the episode", scroll=True): return report(False, "a singer can be chosen")
    new = lambda: [l for l in shell(f"ls {MUSIC}").splitlines() if "حكاية" in l and l.endswith(".m4a")]
    said = lambda: any(d(packageName=PKG, textContains=x).exists for x in ("الموبايل مفيهوش صوت", "معرفش يقرا"))
    t = time.time(); r = wait(lambda: new() or said(), 240, 3); shot("story result")
    report(bool(r), "an episode is made, or the missing voice is named", f"{new()} {time.time() - t:.0f} s")
    if new():
        n = len(pcm(pull(f"{MUSIC}/{new()[0]}", "story.m4a"), 4000)) / 4000; report(n > 40, "it is as long as a story", f"{n:.0f} s")
    d.press("back"); time.sleep(1)


def app_log():
    print("\n== what the app wrote down itself")
    print(shell(f"tail -c 9000 /data/data/{PKG}/files/crash.log"))
    print("\n== crash buffer")
    print(shell("logcat -b crash -d")[-12000:])
    print("\n== warnings of the app")
    p = shell("logcat -d '*:E'")
    print("\n".join(l for l in p.splitlines() if PKG in l or "AndroidRuntime" in l or "StrictMode" in l)[-5000:])


def sheets():
    from PIL import Image, ImageDraw
    # the car screen is wide: one under the other, large enough to read
    wide = [s for s in shots if s[0].startswith("car ")]
    for i in range(0, len(wide), 3):
        ims = [Image.open(p).convert("RGB") for _, p in wide[i:i + 3]]
        for im in ims:
            im.thumbnail((1000, 1000))
        s = Image.new("RGB", (1000, sum(im.height + 8 for im in ims)), "white")
        y = 0
        for im in ims:
            s.paste(im, (0, y)); y += im.height + 8
        s.save(f"{OUT}/sheets/car{i // 3 + 1:02d}.jpg", quality=72)
    tall = [s for s in shots if not s[0].startswith("car ")]
    for i in range(0, len(tall), 5):
        part = tall[i:i + 5]
        ims = []
        for name, p in part:
            try:
                im = Image.open(p).convert("RGB")
            except Exception:
                continue
            im.thumbnail((360, 800))
            ims.append((name, im))
        if not ims:
            continue
        s = Image.new("RGB", (sum(im.width + 8 for _, im in ims), 824), "white")
        x = 0
        for name, im in ims:
            s.paste(im, (x, 24))
            ImageDraw.Draw(s).text((x + 4, 6), name.encode("ascii", "replace").decode(), fill="black")
            x += im.width + 8
        s.save(f"{OUT}/sheets/{i // 5 + 1:02d}.jpg", quality=62)


sh("root"); time.sleep(3); sh("wait-for-device")
import uiautomator2 as u2
d = u2.connect()
d.settings["wait_timeout"] = 3
shell("settings put global window_animation_scale 0; settings put global transition_animation_scale 0")
shell("logcat -G 8M; logcat -b all -c")

PARTS = {
    "player": [playback, counting, hears_the_songs, phone_call, full_player, broken_songs, killed, tabs, library_views],
    "pages": [more_pages, ask, settings, search_online, rotate, big_text, small_phone, offline],
    "edge": [more_pages, ask, big_text],       # the newer Android draws dialogs under the bars
    "car": [car],
    "studio": [studio, video, game],
    "party": [new_songs, light_words, humming, party, mash],
    "eight": [eight, parts, clip, walking, story],
    "strain": [speed, idle_battery, big_library, random_taps],
}
PART = sys.argv[3] if len(sys.argv) > 3 else ""
if ":" in PART:                                # party:new_songs,humming = only these steps
    PART, only = PART.split(":"); PARTS[PART] = [globals()[f] for f in only.split(",")]
for s in [first_run, load_songs] + (PARTS[PART] if PART else sum((v for k, v in PARTS.items() if k not in ("car", "studio", "party", "eight")), [])):
    step(s.__name__, s)
app_log()
sheets()

print("\n== RESULT")
for ok, n, det in results:
    print(("PASS " if ok else "FAIL ") + n + (f"  [{det[:200]}]" if det and not ok else ""))
sys.exit(0 if all(ok for ok, _, _ in results) else 1)
