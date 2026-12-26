"""What do the free sources really say about an Arabic song? Prints the YouTube description
(where the lyricist, composer and arranger are named), Deezer's record and the singer's
Wikipedia summary. Run by the "Facts check" workflow: the cloud containers can't reach these hosts."""
import json, re, urllib.parse as up, urllib.request as ur

SONGS = [("تامر عاشور", "هيجيلي موجوع"), ("Amr Diab", "تملي معاك"), ("شيرين", "صبري قليل"), ("محمد حماقي", "ما بلاش"),
         ("أنغام", "سيدي وصالك"), ("إليسا", "عبالي حبيبي"), ("كاظم الساهر", "زيديني عشقا"), ("ماجد المهندس", "تنادي"),
         ("Wegz", "البخت"), ("رامي صبري", "حياتي مش تمام"), ("أم كلثوم", "انت عمري"), ("حسن شاكوش", "بنت الجيران")]
SINGERS = ["تامر عاشور", "عمرو دياب", "شيرين", "شيرين عبد الوهاب", "محمد حماقي", "أنغام", "إليسا", "ويجز", "رامي صبري", "أحلام", "بهاء سلطان", "Adele"]
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"


def get(url, body=None, headers=None):
    h = {"User-Agent": UA, **(headers or {})}
    if body is not None: h["Content-Type"] = "application/json"
    try:
        with ur.urlopen(ur.Request(url, json.dumps(body).encode() if body is not None else None, h), timeout=20) as r:
            return json.load(r)
    except Exception as e:
        return {"error": str(e)[:100]}


WEB = {"client": {"clientName": "WEB", "clientVersion": "2.20250101.00.00", "hl": "ar", "gl": "EG"}}
MUSIC = {"client": {"clientName": "WEB_REMIX", "clientVersion": "1.20250101.01.00", "hl": "en", "gl": "EG"}}


def vids(q, host, ctx, params=None):
    b = {"context": ctx, "query": q}
    if params: b["params"] = params
    raw = json.dumps(get(f"https://{host}/youtubei/v1/search?prettyPrint=false", b))
    return list(dict.fromkeys(re.findall(r'"videoId": "([\w-]{11})"', raw)))


def about(vid):
    d = get("https://www.youtube.com/youtubei/v1/next?prettyPrint=false", {"context": WEB, "videoId": vid})
    m = re.search(r'"attributedDescription": \{"content": ("(?:[^"\\]|\\.)*")', json.dumps(d))
    t = re.search(r'"videoPrimaryInfoRenderer": \{"title": \{"runs": \[\{"text": ("(?:[^"\\]|\\.)*")', json.dumps(d))
    return json.loads(t.group(1)) if t else None, json.loads(m.group(1)) if m else d.get("error")


for who, song in SONGS:
    q = f"{who} {song}"
    print(f"\n######## {q}")
    for label, ids in (("video", vids(q, "www.youtube.com", WEB)[:2]), ("music", vids(q, "music.youtube.com", MUSIC, "EgWKAQIIAWoKEAkQBRAKEAMQBA==")[:1])):
        for v in ids:
            title, text = about(v)
            print(f"--- {label} {v} | {title}\n{(text or '')[:1300]}", flush=True)
    t = (get(f"https://api.deezer.com/search?q={up.quote(q)}&limit=1").get("data") or [None])[0]
    if t:
        d = get(f"https://api.deezer.com/track/{t['id']}")
        a = get(f"https://api.deezer.com/album/{d.get('album', {}).get('id')}")
        print("--- deezer", d.get("title"), d.get("release_date"), d.get("bpm"), [c["name"] for c in d.get("contributors", [])], a.get("title"), a.get("label"), a.get("nb_tracks"),
              [g["name"] for g in a.get("genres", {}).get("data", [])])

for s in SINGERS:
    print(f"\n######## singer {s}")
    for lang in ("ar", "en"):
        r = get(f"https://{lang}.wikipedia.org/w/api.php?action=query&format=json&redirects=1&generator=search&gsrsearch={up.quote(s)}&gsrlimit=4&prop=extracts%7Cdescription%7Cpageprops&exintro=1&explaintext=1&exchars=500&exlimit=max",
                headers={"User-Agent": "facts-check/1.0"})
        if "error" in r: print(lang, r["error"]); continue
        for p in sorted(r.get("query", {}).get("pages", {}).values(), key=lambda p: p.get("index", 9)):
            print(lang, p.get("index"), p["title"], "|", p.get("description"), "|", "disambiguation" in p.get("pageprops", {}), "|", (p.get("extract") or "")[:260].replace("\n", " "), flush=True)
