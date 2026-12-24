"""Which free, keyless music catalogue knows Arab singers best? Asks Deezer, iTunes (Egyptian
and Saudi stores) and MusicBrainz for each singer's newest songs and prints them side by side.
Run by the "Catalogue check" workflow: the cloud containers can't reach these hosts."""
import json, time, urllib.parse as up, urllib.request as ur

SINGERS = [("Tamer Ashour", "تامر عاشور"), ("Amr Diab", "عمرو دياب"), ("Sherine", "شيرين"), ("Tamer Hosny", "تامر حسني"),
           ("Mohamed Hamaki", "محمد حماقي"), ("Angham", "أنغام"), ("Elissa", "إليسا"), ("Nancy Ajram", "نانسي عجرم"),
           ("Kadim Al Sahir", "كاظم الساهر"), ("Majid Al Mohandis", "ماجد المهندس"), ("Ahlam", "أحلام"), ("Rabeh Saqer", "رابح صقر"),
           ("Wegz", "ويجز"), ("Hassan Shakosh", "حسن شاكوش"), ("Saad Lamjarred", "سعد لمجرد"), ("Ramy Sabry", "رامي صبري")]


def get(url):
    for wait in (0, 4, 10):
        time.sleep(wait)
        try:
            with ur.urlopen(ur.Request(url, headers={"User-Agent": "catalogue-check/1.0"}), timeout=20) as r:
                return json.load(r)
        except Exception as e:
            err = e
    return {"error": str(err)[:80]}


q = up.quote


def deezer(name):
    a = (get(f"https://api.deezer.com/search/artist?q={q(name)}&limit=3").get("data") or [None])[0]
    if not a: return None
    rel = get(f"https://api.deezer.com/artist/{a['id']}/albums?limit=100").get("data") or []
    rel.sort(key=lambda x: x.get("release_date", ""), reverse=True)
    return a["name"], len(rel), [(x["release_date"], x["record_type"], x["title"]) for x in rel[:4]]


def itunes(name, country):
    a = (get(f"https://itunes.apple.com/search?term={q(name)}&entity=musicArtist&limit=3&country={country}").get("results") or [None])[0]
    time.sleep(3.2)     # about 20 calls a minute are allowed
    if not a: return None
    got = get(f"https://itunes.apple.com/lookup?id={a['artistId']}&entity=song&sort=recent&limit=50&country={country}").get("results") or []
    time.sleep(3.2)
    songs = sorted((x for x in got if x.get("wrapperType") == "track"), key=lambda x: x.get("releaseDate", ""), reverse=True)
    return a["artistName"], len(songs), [(x["releaseDate"][:10], x["artistName"], x["trackName"]) for x in songs[:4]]


def brainz(name):
    a = (get(f"https://musicbrainz.org/ws/2/artist?query={q(name)}&fmt=json&limit=1").get("artists") or [None])[0]
    time.sleep(1.1)
    if not a: return None
    rel = get(f"https://musicbrainz.org/ws/2/release-group?artist={a['id']}&fmt=json&limit=100").get("release-groups") or []
    time.sleep(1.1)
    rel.sort(key=lambda x: x.get("first-release-date", ""), reverse=True)
    return a["name"], len(rel), [(x.get("first-release-date"), x.get("primary-type"), x["title"]) for x in rel[:2]]


for en, ar in SINGERS:
    print(f"\n=== {en} / {ar}")
    for label, f in [("deezer en", lambda: deezer(en)), ("deezer ar", lambda: deezer(ar)), ("itunes eg en", lambda: itunes(en, "eg")),
                     ("itunes eg ar", lambda: itunes(ar, "eg")), ("itunes sa ar", lambda: itunes(ar, "sa")), ("musicbrainz", lambda: brainz(en))]:
        try:
            print(f"  {label:13}", json.dumps(f(), ensure_ascii=False), flush=True)
        except Exception as e:
            print(f"  {label:13} FAILED {e}", flush=True)
