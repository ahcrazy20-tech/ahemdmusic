# Your own download server — the only way nothing can stop you

I probed every public route again before writing this. Short version of what I found:

| Route | Status today | Why |
|---|---|---|
| cnvmp3 | ✅ works, but **rate-limits hard** (403 → 429 on bursts) | shared service, everyone hammers it |
| Internet Archive | ✅ always works | direct files, no conversion |
| SoundCloud | ✅ works from a phone | direct progressive MP3 |
| public cobalt.tools + every public instance | ❌ `error.api.auth.jwt.missing` | now requires a Turnstile token |
| y2jar, savetube, notube, 9convert, y2mate, vevioz, loader.to | ❌ dead / DNS-blocked / 404 | they die constantly |
| yt-dlp on the phone (`youtubedl-android`) | ⚠️ 403s | YouTube now wants a **PO token** for the android client |
| YouTube InnerTube direct | ❌ `LOGIN_REQUIRED` / `UNPLAYABLE` | same PO-token wall |

**The real finding: it is the IP, not the tool.** YouTube classifies datacenter IPs and
challenges them before it even looks at cookies. Your phone has a residential IP, which
is why the app works better than this sandbox does. A server you own solves the rate
limiting; combine it with a PO-token provider and it also survives the bot checks.

AS Music 1.8 speaks the **cobalt v10/v11 API**, so any instance you deploy becomes a
first-class backend — and it is tried **before every public one**.

---

## Option A — Railway, one click, ~5 minutes (easiest)

1. Open <https://railway.com/deploy/cobalt-youtube-downloader> and deploy the template.
2. Set `API_URL` to the public domain Railway gives you (e.g. `https://xyz.up.railway.app`) —
   without it, tunnel links come out malformed.
3. Optional but recommended: `API_AUTH_REQUIRED=1` plus a key file so strangers can't use
   your bill.
4. In AS Music → **Settings → Your own server (unlimited)**, paste the URL (and the key if
   you enabled auth).

Cost is roughly $2–5/month on the Hobby plan. No database, no storage, nothing persistent.

## Option B — any VPS / home box with Docker (free if you already have one)

Save as `docker-compose.yml`, then `docker compose up -d`:

```yaml
services:
  cobalt:
    image: ghcr.io/imputnet/cobalt:11
    init: true
    read_only: true
    restart: unless-stopped
    container_name: cobalt
    ports:
      - 9000:9000/tcp
    environment:
      API_URL: "https://cobalt.your-domain.com/"   # must be the public URL
      API_AUTH_REQUIRED: "1"
      API_KEY_URL: "file:///keys.json"
      # PO-token provider below — this is what keeps YouTube working
      YOUTUBE_SESSION_SERVER: "http://pot:4416/get_pot"
      # optional: your own YouTube cookies for extra reliability
      # COOKIE_PATH: "/cookies.json"
    volumes:
      - ./keys.json:/keys.json:ro
      # - ./cookies.json:/cookies.json:ro
    depends_on:
      - pot

  # generates PO tokens so YouTube does not 403 your datacenter address
  pot:
    image: brainicism/bgutil-ytdlp-pot-provider:latest
    init: true
    restart: unless-stopped
    container_name: pot

  # keeps cobalt updated — YouTube changes break stale builds within days
  watchtower:
    image: ghcr.io/containrrr/watchtower
    restart: unless-stopped
    command: --cleanup --scope cobalt --interval 900 --include-restarting
    volumes:
      - /var/run/docker.sock:/var/run/docker.sock
    labels:
      - com.centurylinklabs.watchtower.scope=cobalt
```

`keys.json` (pick any UUID — this is what you paste into the app):

```json
{ "b1f0e5c2-8a3d-4b7e-9f11-2c6d8e4a7b90": { "name": "phone" } }
```

**Run it at home if you can.** A box on your home internet has a residential IP, which is
the single biggest reliability factor — home NAS, a spare laptop, or a Raspberry Pi all
work, reached through Tailscale or Cloudflare Tunnel.

## Option C — a residential proxy in front of a datacenter server

If the server must live in a datacenter and YouTube starts challenging it, route only
YouTube traffic through a residential proxy:

```yaml
environment:
  API_EXTERNAL_PROXY: "http://user:pass@gate.provider.com:7000"
```

This is the one method that tested clean in every write-up I found: same server, same
cookies, only the exit IP changed.

## Option D — a tiny yt-dlp API (if you prefer yt-dlp over cobalt)

AS Music also speaks a trivial protocol: `GET {server}/extract?v=VIDEOID` returning
`{"url": "...", "ext": "m4a"}`. Set it under **Settings → Download engines → my extractor
server**. Twelve lines of FastAPI:

```python
from fastapi import FastAPI
import yt_dlp

app = FastAPI()

@app.get("/extract")
def extract(v: str):
    opts = {"format": "bestaudio/best", "quiet": True, "skip_download": True}
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(f"https://www.youtube.com/watch?v={v}", download=False)
    return {"url": info["url"], "ext": info.get("ext", "m4a")}
```

Keep `yt-dlp` updated daily (`pip install -U yt-dlp`) — it is the moving part.

---

## What the app does with it

Once a cobalt URL is saved, `Resolver` puts **"My cobalt" at the head of the chain**,
ahead of cnvmp3 and everything else, and the rest of the ladder stays as a safety net:

```
My cobalt → cnvmp3 → Mp3Juice worker → Piped → Invidious → my extractor server
          ↘ SoundCloud and Internet Archive results download directly, no converter
```

Failures still get the automatic 30 s / 90 s / 180 s retry ladder, and `BackendHealth`
keeps scoring each one by measured MB/s, so the fastest working route wins over time.
