# AS Music — Android (Phase 1)

Android port of **TrollMusicApp / AS Music** (`ahcrazy20-tech/ahemdmusic`), which is a
100% native SwiftUI + UIKit iOS app. Swift cannot be compiled into an APK, so the app
is being rewritten in **Kotlin + Jetpack Compose + Media3 (ExoPlayer)**. This is the
first phase: the core app you use every day.

**Built APK:** `../AS-Music-1.1-android.apk` (9 MB, **signed with a real release key**
— APK Signature Scheme v2 + v3, zipaligned — so it installs with one tap and future
versions update this install instead of clashing with it). No Play Store, no developer
account, no expiry.

| | |
|---|---|
| Package id | `com.ahmedsoliman.asmusic` |
| Min / target Android | 7.0 (API 24) → 14 (API 34) |
| Music folder | `Android/data/com.ahmedsoliman.asmusic/files/Music` |

## v3.9 — two anomalies found in the user's real log

The log from a full day of use confirmed the v3.5–3.8 fixes work: *"focus lost to another
app — staying paused (correct)"* appears many times with **no** `AUTO-START` next to it,
and *"another app is playing — not resuming"* fired correctly once. Two real defects were
still visible in it:

**1. Music burst in two seconds into a ringing call.**

```
12:30:40 · playback paused by a call — will resume afterwards
12:30:42 · AUTO-START: resumed after a call      ← only 2 s later
12:30:42 · playback paused by a call — will resume afterwards
```

The audio mode dips back to `MODE_NORMAL` for a moment while a call moves from *ringing*
to *connected*. A single sample of that gap looked like "the call ended". The watcher now
requires **three consecutive clear samples (~4.5 s)** before resuming, and resets the
counter the moment the call state returns.

Also added: an interruption older than **two hours** is abandoned rather than resumed, so
a long call never ends with music starting by itself in a pocket.

**2. Log spam.** `resumption asked for, but nothing was playing — declined` was written
twice on every system probe (the platform asks on each controller connect). It is now
logged at most once a minute, so the log stays readable for real diagnosis.

Everything else in the log was correct behaviour: `playback service created/destroyed`
cycles are the system binding the `MediaLibraryService` to probe for resumption, and
`idle: media session released` is v3.7 deliberately handing the play button back to other
apps.

APK: `AS-Music-3.9-android.apk` — versionCode 30, same release key.

## v3.8 — full player audit: eight bugs found by reading every path

A systematic review of the player and everything around it. Each item below was a real
defect, not a theoretical one.

| # | Bug | Why it happened | Fix |
|---|---|---|---|
| 1 | **An online station looped one song forever and never advanced** | `STATE_ENDED` never fires while `repeatMode != OFF`, and streaming holds a **single** item in ExoPlayer. With Repeat ALL/ONE left on (now a car button!) the station was stuck | repeat is forced OFF on the player while streaming and implemented in `streamNext` instead: ONE replays the track, ALL wraps to the start. Local playback keeps native repeat, restored on leaving stream mode |
| 2 | **Shuffle did nothing while streaming** | `shuffleModeEnabled` shuffles the player's timeline, which holds one item | shuffling now reorders the **online queue**, keeping the current track playing and continuing from it |
| 3 | **Previous did nothing on the first online track** | it fell through to `seekToPreviousMediaItem()` on a one-item timeline | restarts the current track instead |
| 4 | **Endless radio grew the queue and a song map without limit** | both were appended to forever | queue capped at 200 (trimmed from the front with the index adjusted), pseudo-song map at 60 |
| 5 | **The equaliser silently stopped working after some tracks** | effects were bound to the first `audioSessionId` and never rebound when it changed | the session id is tracked; effects are released and recreated when it changes |
| 6 | **A manual retry during the retry countdown could download the same track twice** | nothing prevented two `start()` calls | a `retrying` guard set, cleared on cancel/retry |
| 7 | **An AI playlist was created even when nothing matched** | the playlist was created before checking the picks | returns a clear message instead of leaving an empty playlist |
| 8 | **Tapping a search result could play a different row** | `results.indexOf(r)` returns the *first* equal item, and duplicate results happen | the list now uses `itemsIndexed`, so the real row index is used |

APK: `AS-Music-3.8-android.apk` — versionCode 29, same release key.

## v3.7 — version stamp in the log, and stepping aside when idle

The user sent a log full of `playback paused by audio focus loss (call?)` →
`playback resumed after interruption`, two seconds apart, over and over. Those strings
**no longer exist** in v3.5+ — they were replaced by *"focus lost to another app —
staying paused (correct)"*. So the log itself proved the phone was still running ≤3.4,
i.e. the fix had not been installed yet, and the 2-second pause→resume pattern is exactly
the v2.6 bug.

To stop that ambiguity for good, `CrashLog` now stamps the build into the first line:

```
[2026-09-28 07:02:29] · app started · v3.7 (28)
```

**Stepping aside when idle** (Settings → Sound engine → *Step aside when idle*, on by
default): while a MediaSession is alive it remains a candidate for media buttons, so a
car or headset "play" can land on AS Music instead of the app the user is actually using.
After 3 idle minutes the session and its service are released — and the next real play
rebuilds them instantly. It is skipped while a call interruption is pending, so
resume-after-call still works.

APK: `AS-Music-3.7-android.apk` — versionCode 28, same release key.

## v3.6 — full audit: every automatic playback path

The user asked whether anything in the app *forces* it to keep playing. Rather than
answer from memory, every line that can start audio was audited:

| Location | Trigger | Automatic? |
|---|---|---|
| `play()` | user taps a song/playlist | no |
| `playOnline()` / `startStream()` | user taps a search result | no |
| `toggle()` | user taps play/pause | no |
| `jumpTo()` | user taps a queue entry | no |
| `resumeAfterInterruption()` | after a phone call | **yes — the only one** |
| `onPlaybackResumption()` | system/car asks to restore a session | **yes — hardened here** |

So there was exactly one auto-start path (the v2.6 call-resume, fixed in v3.5) plus one
latent risk: `onPlaybackResumption` used to **invent** a queue from the library when none
existed (`app.player.queue.value.ifEmpty { library.take(25) }`). A head unit or the system
asking to restore a session could therefore start 25 random songs nobody had queued. It
now declines with `immediateFailedFuture` unless the user genuinely had a queue, and
resumes at the correct index rather than track 0.

Every automatic start is also logged as **`AUTO-START:`** in Settings → Diagnostics, so
any future "it started by itself" can be checked instead of guessed.

APK: `AS-Music-3.6-android.apk` — versionCode 27, same release key.

## v3.5 — fixes a bug v2.6 introduced: the app stealing playback from other apps

Reported: opening YouTube pauses the video almost immediately and AS Music starts playing
instead — including in the car.

That was **my regression from v2.6**. The call-resume feature flagged *every* audio-focus
loss as an interruption and then watched `AudioManager.mode`. When YouTube took focus the
mode stayed `MODE_NORMAL`, so the watcher concluded "the call is over" and resumed —
stealing focus straight back and pausing the video.

Fixes in `PlayerController`:

1. A focus-loss pause is now only treated as an interruption if the device **really is in
   a call** — `MODE_IN_CALL` / `MODE_IN_COMMUNICATION` / `MODE_RINGTONE`, re-checked for up
   to 2 s because a call can be signalled a moment after the focus loss. Anything else is
   logged as *"focus lost to another app — staying paused (correct)"* and left alone.
2. Before resuming, and again when the call ends, `audioManager.isMusicActive` is
   checked — if another app is playing, AS Music stays quiet.

Net effect: music still comes back by itself after a phone call, but opening YouTube,
a voice note or any other player now behaves exactly as it should.

APK: `AS-Music-3.5-android.apk` — versionCode 26, same release key.

## v3.4 — same recording, different name: detected by listening to the audio

v3.3 matched duplicates by name. The user's point was sharper: **the same song can sit in
the library twice under completely different names**, so nothing name-based will ever
catch it. `core/AudioFingerprint.kt` compares the audio itself, in three layers, cheapest
first:

1. **Audio-only MD5** — hashes the audio payload while **skipping the ID3v2 header and
   ID3v1 trailer**, so the same download re-tagged twice (different title, different
   artwork, different file size) hashes identically. No decoding, just a file read.
2. **Duration filter** — a candidate must be within 2.5% of the same length, which
   discards almost every non-match before the expensive step.
3. **Loudness envelope** — 60 s from the **middle** of the track are decoded to PCM with
   `MediaExtractor` + `MediaCodec` and reduced to 120 normalised RMS buckets. The same
   recording at 128 and 320 kbps still yields nearly the same shape, so cosine similarity
   ≥ 0.93 means "same song". It is retried at ±2 bucket shifts so a longer silent intro
   doesn't break the match.

Fingerprints are cached in `files/fingerprints.json` keyed by file size, so a second scan
only decodes new files.

UI: Settings → Library tools → Duplicate finder → **"Deep scan (compare the audio)"**,
with a live progress bar. Results list each group with **✓ keep / ✕ delete** (biggest file
wins), and offer per-group cleanup or *Delete all repeated audio*. Deletions go to
Recently Deleted.

APK: `AS-Music-3.4-android.apk` — versionCode 25, same release key.

## v3.3 — duplicate detection that actually works, and never download twice

**The old duplicate finder barely worked.** It grouped by `title.lowercase() + fileSize/1024`,
so it only ever caught byte-identical files from the same source — which is almost never
how duplicates happen.

**`core/Dedupe.kt`** replaces it with real matching:

- **Arabic-aware normalisation** — strips harakat and tatweel, unifies `أإآ→ا`, `ى→ي`,
  `ة→ه`, `ؤ→و`, `ئ→ي`, drops punctuation — so "تامر عاشور – حبّك رزق" and
  "تامر عاشور حبك رزق" are the same song.
- Names go through **TitleDoctor** first, so "… (Official Video) 4K" matches the clean copy.
- **Duplicate finder & cleaner** (Settings → Library tools) now shows each group with the
  file names and sizes, marks **✓ keep / ✕ delete** per file, reports how much space the
  extras waste, and offers *Clean this one* or *Clean all*. The copy kept is the **biggest
  file** (best bitrate), then one that already has artwork, then the original download.
  Deletions go to Recently Deleted, not straight to oblivion.

**Never download what you already own** (Settings → Downloads behaviour → *Skip songs I
already have*, on by default):

- `enqueue()` checks the **library** before queueing — by source video id first, then the
  normalised title, then a 75% word-overlap match, so "Tamer Ashour - Habbek Rezk" finds
  "تامر عاشور حبك رزق (Official Video)".
- If the song was requested as part of a **playlist import**, the copy you already own is
  added to that playlist instead of being downloaded again.
- `enqueueAll()` reports honestly: *"12 queued · 30 already in your library"*.
- One more check runs **after** a file lands (real tags are only readable then): if it
  duplicates something you already have and is not larger, it is discarded and your
  original is kept — "Already had it — kept your copy".

APK: `AS-Music-3.3-android.apk` — versionCode 24, same release key.

## v3.2 — song recognition, and an AI that fixes your library's names

**"What song is this?"** (Settings → Recognise music) — two routes, because they solve
different problems:

1. **Another app on this phone — free, instant, no key, no microphone.** YouTube,
   Instagram, TikTok or a browser all publish a media session; `Recognizer`
   reads its title/artist through `MediaSessionManager` once Notification access is
   granted. An empty `NotificationListenerService` exists purely to unlock that
   permission — it never reads a single notification.
2. **Music in the room / car / TV — microphone via AudD.** Records ~7 s and posts it to
   audd.io. Requires a **free token the user pastes in** — with no token the microphone
   is never touched, so nothing is ever uploaded silently.

Either way the result offers **Play it** (streams immediately) or **Download**.

**AI name cleanup** (`core/TitleDoctor.kt`, Settings → Library tools → *Clean up song
names with AI*):

- **Rule pass** (offline, instant): strips "Official Video / Music Video / Lyrics / 4K /
  HD / Exclusive / فيديو كليب / حصريا / بالكلمات …", removes emoji, drops junk bracketed
  segments **but keeps** `(feat. …)`, `(remix)`, `(live)`, splits `Artist - Title`
  correctly, and removes the artist name repeated at the end of a title.
- **AI pass** (optional): the model gets only the already-cleaned names and proposes
  corrections — but each proposal is **rejected unless it still resembles the same
  song**, so the model can never silently rename your library.
- **Artist unification**: variants that normalise to the same letters ("wegz",
  "Wegz ويجز", "ويجز") are collapsed to the most common spelling across the library.
- Everything is shown as a **before → after list** and only written when you tap
  *Apply all*.

APK: `AS-Music-3.2-android.apk` — versionCode 23, same release key.

## v3.1 — queue control, M3U, stop-at-end-of-track

**The local queue was invisible.** Up Next only ever showed the *online* radio; when
playing your own files there was no way to see what was coming or change it. The dialog
now switches on the playback mode and, for local playback, lists the real ExoPlayer queue
with **tap to jump**, **↑ to move a track up** and **✕ to remove** (the playing track is
protected). A queue button sits next to Next in the mini-player.

**M3U import/export** (`core/M3u.kt`) — the format every other player speaks:
- export writes `#EXTM3U` / `#PLAYLIST:` / `#EXTINF:-1,Artist - Title` plus **relative file
  names**, so a list survives a reinstall or a move to another phone (↓ icon on any
  playlist row);
- import matches by file name first, then falls back to fuzzy "artist - title" matching
  with a word-overlap threshold, so lists exported from Poweramp or Musicolet land
  correctly and report what was missing.

**Sleep timer → "End of track"** — stops when the current song finishes instead of
cutting it mid-way.

Codebase: **42 Kotlin files**.
APK: `AS-Music-3.1-android.apk` — versionCode 22, same release key.

## v3.0 — station queues fixed, in-app voice, Assistant capabilities

**Bug: picking a station played one song on repeat, and Next did nothing.**
Android Auto sends back **only the item that was tapped**, so the player received a
one-item queue — nothing to advance to, and with repeat on it looped.

Fix: `onGetChildren` now records what it served (`servedChildren`, `itemParent`), and a
new **`onSetMediaItems`** expands a single tapped item back into its whole folder with
`startIndex` pointing at it. Stations, playlists, artists and search results all queue in
full now, so next/previous and auto-advance behave exactly as in the app.

**In-app voice** — a mic button next to the AI box uses the system recogniser (Arabic and
English, no extra permission) and feeds the sentence straight into `AiBrain.route()`, so
*"اعملي قائمة هادية وشغّلها"* is understood and executed.

**Assistant capabilities** — `res/xml/shortcuts.xml` declares `actions.intent.PLAY_MEDIA`
and `actions.intent.GET_MUSIC_PLAYLIST` bound to the existing
`MEDIA_PLAY_FROM_SEARCH` / `ACTION_SEARCH` handlers.

> Honest limit: Gemini answering *"app not supported"* for "create a playlist and play it"
> is **not** something the app can fix. Assistant only exposes a fixed set of media
> intents to third-party apps (essentially "play <query> on <app>"), and richer
> capabilities are matched against **Play-published** apps. A sideloaded build can serve
> `play … on AS Music`, but not arbitrary multi-step requests. The in-app mic covers
> those instead.

APK: `AS-Music-3.0-android.apk` — versionCode 21, same release key.

## v2.9 — a real car experience, not just a player

The car screen can only show what the browse tree and the session expose, so this build
fills both out.

**Browse tree** — root is now: **AI stations · Recently played · Songs · Playlists ·
Favourites · On repeat · Artists** (artists drill down into their tracks).

**AI stations** (Drive · Chill · Hype · Arabic · Favourites · Just added · Rediscover) —
tap one on the car screen and a set is built on the spot. Your own library is matched
against the mood **first**, so a station starts instantly and works with no signal; the
model only refines the order when a key is configured. No network call sits on the car's
critical path.

**Voice understands intent, not only titles** — a spoken query now goes through
`AiBrain.route()` first, so *"something calm for the drive"* becomes a real search instead
of a literal title lookup that finds nothing.

**Save offline from the car** — a fifth custom button queues whatever is streaming as a
normal download, so a track you liked on the road is in your library when you get home.

**Content style hints** — `CONTENT_STYLE_BROWSABLE_HINT=2` (grid, with artwork) and
`CONTENT_STYLE_PLAYABLE_HINT=1` (list), plus `SEARCH_SUPPORTED`, so folders render as an
album-art grid rather than plain rows.

APK: `AS-Music-2.9-android.apk` — versionCode 20, same release key.

## v2.8 — full transport controls in the car

The app now runs on Android Auto, but the car only drew **Pause** and **Previous** — no
Next, no Shuffle, no Repeat.

Cause: Android Auto renders a transport button only when the player *advertises* the
matching command. While streaming, the online queue lives in `PlayerController` and
ExoPlayer holds a **single** MediaItem, so `hasNextMediaItem()` was false and the car
correctly hid Next.

Fixes in `PlaybackService`:

- The session is now built on a **`ForwardingPlayer`** that always advertises
  `COMMAND_SEEK_TO_NEXT(_MEDIA_ITEM)`, `COMMAND_SEEK_TO_PREVIOUS(_MEDIA_ITEM)`,
  `COMMAND_SET_SHUFFLE_MODE` and `COMMAND_SET_REPEAT_MODE`, reports
  `hasNextMediaItem() = true`, and routes `seekToNext/Previous` into
  `PlayerController.next()/previous()` — which already knows about the online queue and
  endless radio.
- A **custom layout** adds four car buttons — Shuffle, Repeat, Next and Favourite — with
  their own vector icons, registered through `onConnect` and handled in
  `onCustomCommand`. Labels update themselves ("Shuffle on", "Repeat one") after each tap.

APK: `AS-Music-2.8-android.apk` — versionCode 19, same release key.

## v2.7 — the "it freezes for a moment" bug (five main-thread stalls)

The user's log contained **no CRASH lines at all**, only `app started` / service
lines — so this was never a crash: it was the UI thread being blocked. Auditing every
path that runs on it found five real offenders, all now fixed:

| # | What ran on the UI thread | Fix |
|---|---|---|
| 1 | `Artwork.cached()` did `BitmapFactory.decodeFile` **inside composition** — every row that scrolled into view decoded a JPEG synchronously | `cached()` is now memory-only; the disk decode moved to `load()` on `Dispatchers.IO`, decoding as RGB_565 (half the memory) |
| 2 | `PlayHistory.persist()` rewrote a JSON array of up to 5 000 entries **on every track change** | serialised on a single-thread executor |
| 3 | `Library.saveMeta()` wrote the whole library JSON on favourite/play/tag changes | same, disk write on a worker |
| 4 | `ReplayGain.volumeFor()` opened the file and scanned up to 512 KB of ID3 **on every track transition** | computed on IO; volume applies when ready |
| 5 | `AsWidget.refresh()` built RemoteViews (touching artwork) and crossed a binder **once per second** from the download ticker, on the main thread | new `refreshAsync()` — worker thread, throttled to ~1/s |

`CrashLog.note()` also wrote to disk on the calling thread; it is now queued too.

**And so the next one is not guesswork:** `CrashLog.startWatchdog()` posts a token to the
main thread every 3 s and, if it takes longer than 1.2 s to run, logs
`UI STALL <ms>ms` **together with the main thread's stack trace**. If anything still
stutters, Settings → Diagnostics will name the exact method.

APK: `AS-Music-2.7-android.apk` — versionCode 18, same release key.

## v2.6 — music resumes by itself after a phone call

Reported: playing in the background, a call comes in, and afterwards nothing resumes
until the phone is unlocked and the app reopened.

Cause: a call takes audio focus, and **Samsung's dialer usually takes it permanently**
(`AUDIOFOCUS_LOSS`) rather than transiently. ExoPlayer correctly pauses on a permanent
loss and, by design, never resumes — the system never hands the focus back.

Fix, in `PlayerController`:

1. `onPlayWhenReadyChanged` detects a pause whose reason is
   `PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS` and flags it as an interruption.
2. A watcher then follows `AudioManager.mode`; when the device leaves
   `MODE_IN_CALL` / `MODE_IN_COMMUNICATION` / `MODE_RINGTONE` it waits 700 ms for the call
   to tear down and calls `play()` itself. The watcher only runs while an interruption is
   outstanding, so it costs nothing the rest of the time.
3. The `MediaController` created for the session is now **kept in a field**. Previously
   the binding could be collected, letting `PlaybackService` be torn down while paused —
   after which there was nothing left to resume. Holding it keeps the session alive.
4. A manual pause clears the flag, so the app never overrides a deliberate pause.

Toggle: Settings → Sound engine → **Resume after a call** (on by default).

APK: `AS-Music-2.6-android.apk` — versionCode 17, same release key.

## v2.5 — Discover keeps its results

Leaving the Discover tab wiped the search. Cause: the tab host swaps screens with a
`when (tab)`, which **disposes** the previous screen, so everything held in `remember`
(query, results, AI note) was destroyed as soon as another tab was shown.

The search state now lives in a `DiscoverStore` object using snapshot state, which
survives screen disposal. Results, the query and the AI note are kept until you decide
otherwise:

- **Clear** button next to the search field — wipes query, results and notes for a fresh
  start (only shown when there is something to clear).
- **✕** inside the text field — empties just the text box, keeping the results on screen.

APK: `AS-Music-2.5-android.apk` — versionCode 16, same release key.

## v2.4 — Android Auto: verified from the APK, plus in-app self-check

The app was not appearing in the car. I dumped the **built APK's** manifest rather than
trusting the source, and every Google requirement is present: the
`com.google.android.gms.car.application` meta-data, `automotive_app_desc.xml` with
`<uses name="media"/>`, and an exported service carrying the
`android.media.browse.MediaBrowserService` action, plus the browse tree and voice search.

So the block is on the phone: **Android Auto hides any media app that did not come from
Google Play** until *Unknown sources* is enabled in its developer settings — confirmed
across Google's own docs and current 2026 write-ups.

Added in this build:

- **`core/AutoCheck.kt`** + **Settings → Android Auto**: a real self-diagnosis, not a
  claim. It queries `PackageManager` for services answering
  `android.media.browse.MediaBrowserService` and confirms ours is among them, verifies the
  car meta-data is actually in the installed manifest, reads the installed Android Auto
  version, and detects **where this APK was installed from** — if it is not
  `com.android.vending` it spells out the Unknown-sources steps. A button opens Android
  Auto's settings page directly.
- `android:appCategory="audio"` and `android.intent.category.APP_MUSIC`, so the system and
  Assistant classify AS Music as a music app.
- `android:enabled="true"` made explicit on the playback service.

Full bilingual walkthrough: `ANDROID-AUTO-SETUP.md`.
APK: `AS-Music-2.4-android.apk` — versionCode 15, same release key.

## v2.3 — the AI tier: an assistant that acts

**`core/AiBrain.kt`** + **`core/PlayHistory.kt`** (40 Kotlin files now).

- **Command router** — the Discover assistant no longer only suggests, it *does*. One
  sentence is classified into `play_library | play_online | download | playlist | radio |
  stats` and executed, in Arabic or English ("شغّل حاجة هادية", "download El Ayam",
  "اعملي ليستة جيم"). Without an AI key a keyword router (Arabic + English verbs) still
  handles it, so the box is never dead.
- **Natural-language library search** — the ✨ button next to the library search box.
  The model is shown `index|artist - title|genre|added month|play count` and replies with
  indices only, so it can never invent a song you don't own. Falls back to a mood/keyword
  matcher (favourites, most played, recently added, Arabic keywords included).
- **AI radio** — `extendRadio()` now asks the model for what should come next based on the
  seed track *and* your listening habits, then runs each suggestion through the search
  race; hallucinated titles simply find nothing and are dropped. Plain search remains the
  fallback.
- **Play history** — a timestamped log (capped at 5 000 entries) behind `notePlayed`,
  which the old counters could not provide: this week, day streak, peak listening hour,
  top artists/songs, minutes estimate. Streams are excluded so statistics stay honest.
- **Taste summary** — Settings → Listening → *"What does my taste say?"* writes 2-3
  sentences about how you actually listen, from the digest rather than raw data.

APK: `AS-Music-2.3-android.apk` — versionCode 14, same release key.

## v2.2 — stream cache, endless radio, Up Next, full Android Auto + voice

**Streaming cache** (`CacheDataSource` + a 1.5 GB LRU `SimpleCache`). Converter links
change on every resolve, so caching by URL would never hit — each stream item carries
`customCacheKey = "stream:<videoId>"`, which ExoPlayer passes down as the DataSpec key.
Replaying something you heard earlier is therefore **instant and offline**, while the
music library stays untouched: listening and downloading remain separate.

**Endless radio** — when the online queue gets within two tracks of the end it extends
itself from the current artist/title through the normal multi-source search, so playback
never stops. Toggle in *Up next*.

**Up Next** — tap "UP NEXT" on the streaming banner: the whole online queue, current
track marked, tap to jump, ✕ to remove, radio switch on top.

**Android Auto / Gemini voice**
- `onAddMediaItems` now handles `requestMetadata.searchQuery`, which is how *"play Amr
  Diab on AS Music"* arrives from Gemini/Assistant and the car mic. Library first, then an
  online search **with the URL resolved up front**, so voice works for songs that were
  never downloaded.
- `onSearch` + `onGetSearchResult` implemented for the car's own search button.
- `onPlaybackResumption` restores the last queue for Android 13+/car resume.
- `MEDIA_PLAY_FROM_SEARCH` and `ACTION_SEARCH` intent filters on MainActivity, handled in
  `handleVoiceIntent` (library → online → play).
- Browse tree, `automotive_app_desc.xml`, `MediaBrowserService` filter and the car
  notification icon are all in place, verified present in the built APK.

> Sideloaded apps are hidden in the car until you enable **Android Auto → Settings →
> (tap Version 10×) → Developer settings → Unknown sources**.

APK: `AS-Music-2.2-android.apk` — versionCode 13, same release key.

## v2.1 — streaming latency fixed (the real bug was backend ordering)

The screenshot showed *"Trying cnvmp3…"* while streaming, i.e. the ~12 s engine was being
used even though cnv.cx answers in ~1.1 s. Cause found in `BackendHealth.order()`:

```kotlin
.thenByDescending { scores[it] ?: 1.0 }   // an untried backend scored 1.0
```

cnvmp3 had a real measured score (bytes/sec, ~1.5e6), so the newly added and much faster
cnv.cx — never measured, therefore 1.0 — always sorted **last** and was effectively never
used. Fixes:

1. An unmeasured backend now inherits **`best + 1`**, so a new engine gets tried first,
   not last; and **cnv.cx is pinned ahead of the scored list** outright.
2. **`Resolver.resolveForStream()`** — streaming no longer walks the chain in sequence.
   Every fast engine (your cobalt, cnv.cx, worker, cnvmp3) is fired **in parallel** with a
   30 s budget and the first answer wins.
3. **Prefetch** — the top three search results are resolved in the background as soon as
   results land, and the next track in the online queue is warmed while the current one
   plays, so both the first tap and skipping are instant.
4. **`onPlayerError`** — a dead or expired link no longer hangs on a spinner: the cached
   link is invalidated, another source is tried automatically, and if that fails the queue
   advances with a clear message.

Downloading and streaming stay **completely separate**, as requested.

Roadmap for what to build next: `AS-Music-التحديثات-القادمة.md`.
APK: `AS-Music-2.1-android.apk` — versionCode 12, same release key.

## v2.0 — online playback (stream without downloading)

Because cnv.cx resolves a track in ~1.1 s, a search result can simply be **played**
instead of downloaded. Discover is now a streaming search engine as well as a download
queue:

- **Tap any result to listen instantly**, or *Play all online* to turn the whole result
  list into a radio queue that advances by itself (`PlayerController.playOnline`,
  `streamNext`).
- Nothing touches storage. A banner over the mini-player reads **"Streaming · not saved —
  TAP TO KEEP IT"**, which queues the same track as a normal download.
- Streaming reuses the whole player: lock screen, Now Bar, Bluetooth, Android Auto,
  the widget, EQ, crossfade and the sleep timer all work on streams.

The technical catch worth recording: a cnv.cx tunnel returns **403 without
`Referer: https://mp3youtube.cc/`**, and ExoPlayer's `DefaultHttpDataSource` can't set a
header per URI. The player is now built on a **`ResolvingDataSource`** that attaches the
right Referer once the URI is known (`yt-dl.click`/`cnv.cx` → mp3youtube.cc, `cnvmp3` →
cnvmp3.com, `sndcdn` → soundcloud.com), which is also what lets SoundCloud and Archive
results stream directly.

Play counts are only recorded for real library songs — streams (`stream:` ids) don't
pollute the smart playlists.

APK: `AS-Music-2.0-android.apk` — versionCode 11, same release key.

## v1.9 — a public route that beats everything (no server needed)

The user asked for a way without self-hosting. Rather than guess, I resolved every
candidate domain over **DoH** (to prove whether a failure was the service dying or just
this sandbox's DNS), then reverse-engineered the frontends that were actually alive.

Genuinely dead (confirmed by DoH — no A record anywhere): `p.oceansaver.in`,
`media.savetube.me`, `api.notube.lol`, `www.y2mate.com`, `api.9convert.com`,
`api.cobalt.best`, `co.wuk.sh`, `cobalt-api.kwiatekmiki.com`.
Alive but useless: ssvid.net (404 on its old ajax paths), tomp3.cc / yt1s.com (404),
9xbuddy (404), vevioz (`Your request was blocked`), ytmp3.as (no API).

**The find: `cnv.cx`, the engine behind mp3youtube.cc.** Pulled the protocol out of their
`app.js`:

1. `GET  https://cnv.cx/v2/sanity/key?id=<videoId>` → `{"key":"…"}`
2. `POST https://cnv.cx/v2/converter` — `key` **header**, form body
   `link=…&format=mp3&audioBitrate=320&videoQuality=1080&vCodec=h264`
   → `{"status":"tunnel","url":"https://dlNN.yt-dl.click/tunnel?…","filename":"…"}`
3. `GET` that tunnel with `Referer: https://mp3youtube.cc/` (403 without it).

Measured against cnvmp3 on the same track:

| | cnv.cx | cnvmp3 |
|---|---|---|
| convert time | **1.1 s** | 11.7 s |
| bitrate | **320 kbps** (verified from the MPEG frame header) | 128 kbps |
| 4 conversions back to back | **all 200** | 403 → 429 |
| file | 6 170 015 B, valid `ID3`/`fffb` MP3 | ok |

So **cnv.cx is now the first backend in the chain** (after your own instance, if set), and
its `/v2/search?q=` endpoint was added as a **fourth search engine** — handy because it is
the same service that converts, so every result is guaranteed downloadable, and it keeps
working on networks where InnerTube and Piped are blocked.

APK: `AS-Music-1.9-android.apk` — versionCode 10, same release key.

## v1.8 — bring your own server

Re-probed every public route first (full table in `SELF-HOSTED-SERVER.md`). The finding
that matters: **YouTube blocks on IP reputation before it even looks at cookies**, so
datacenter-hosted tools get challenged while a phone's residential IP does not. Public
cobalt now needs a Turnstile JWT, y2jar/savetube/notube/9convert/y2mate are dead or
DNS-blocked, and yt-dlp on Android 403s without a PO token.

So v1.8 adds the one thing that cannot be rate-limited: **your own instance**.
`Resolver.cobalt()` speaks the cobalt v10/v11 API (`POST /` with
`{url, downloadMode:"audio", audioFormat:"mp3"}`, optional `Authorization: Api-Key`,
handling `tunnel` / `redirect` / `picker` / `local-processing` responses). Set it in
**Settings → Your own server (unlimited)** and it is tried **before every public backend**,
with the existing ladder left underneath as a safety net.

`SELF-HOSTED-SERVER.md` has four ready paths: Railway one-click (~$2–5/mo), a
docker-compose for any VPS or home box **including the bgutil PO-token provider** that
keeps YouTube working, a residential-proxy variant for datacenter hosts, and a 12-line
yt-dlp FastAPI alternative for the app's simpler `/extract?v=` protocol.

APK: `AS-Music-1.8-android.apk` — versionCode 9, same release key.

## v1.7 — Tier 2: more sources, bulk import, unattended downloading

**Backends re-probed live before writing code** (results, this network):

| Candidate | Result |
|---|---|
| cnvmp3 | ✅ alive (`{"success":true,"title":"…"}`) |
| **Internet Archive** | ✅ verified end-to-end: `advancedsearch.php` → `metadata/<id>` → direct MP3 URL |
| **SoundCloud v2 API** | endpoint reachable; `client_id` scrape blocked from this datacentre IP, works from a phone (same path the iOS `ExtractorKit` uses) |
| cobalt (4 instances) | ❌ `error.api.auth.jwt.missing` — no longer keyless |
| y2jar `/i/`, `capi/st/a/` | ❌ 404, endpoints retired |
| savetube, notube, 9convert, y2mate | ❌ DNS blocked here (kept out rather than shipped unverified) |
| ytmp3.mobi, savefrom worker | ❌ HTML / stub responses |
| YouTube playlist listing | ❌ bot-checked from this IP — so the importer has **three** readers and uses whichever works on your phone |

**New sources** (`core/Sources.kt`) — these hand back a plain audio URL, so no converter
can rate-limit them: **Internet Archive** (search + biggest-audio-file pick) and
**SoundCloud** (client_id scrape → v2 search → `progressive` transcoding → media URL).
Both are searched in parallel with the YouTube backends, and results are labelled
"*direct download*" in Discover.

**Bulk import** (`core/Bulk.kt`, Magic DL → *Import a whole playlist*): paste a YouTube
playlist/mix, a SoundCloud track or set, an archive.org item, or any direct audio link.
YouTube playlists are read through Piped → InnerTube `browse` → an `ytInitialData` scrape,
in that order, because different networks block different ones.

**Follow artists** — add names in Settings, then *Check followed artists* in Magic DL
searches every source, drops anything you already own or have seen, and queues the rest.

**Wi-Fi-only downloads** — tasks hold with "Waiting for Wi-Fi" instead of spending mobile
data, and resume by themselves.

**Auto-tagging** (`core/AutoTag.kt`) — after a file lands, iTunes fills in album, year and
genre, but only when the title words actually overlap (a wrong tag is worse than none).

APK: `AS-Music-1.7-android.apk` — versionCode 8, same release key.

## v1.6 — Tier-1 feature pack (all five)

| # | Feature | How it works |
|---|---|---|
| 1 | **Real artwork + tag editor** | `core/Artwork.kt` tries three sources, cheapest first: the picture embedded in the file (ID3 APIC via `MediaMetadataRetriever`), the thumbnail captured at download time, then the **iTunes Search API** (keyless) upscaled to 600 px. Cached as JPEG in `files/art/<songId>.jpg` plus a 12 MB in-memory LRU, loaded lazily as rows scroll into view. Covers now appear in the library, mini-player, full player **and the home-screen widget**. Long-press a song → *Edit info & artwork*: title, artist, genre, "Find cover online", or pick an image from the gallery. |
| 2 | **Synced lyrics** | `core/Lyrics.kt` — a `.lrc` sitting next to the audio file wins, otherwise **LRCLIB** (free, no key, exact match on artist+title+duration, then a fuzzy search). The LRC parser handles `[mm:ss.xx]` with multiple stamps per line. Tap the artwork in the full player to flip to lyrics: the current line is highlighted and auto-scrolled, and **tapping any line seeks to it**. Misses are cached too, so it never re-asks. |
| 3 | **Gapless · crossfade · ReplayGain** | Settings → *Sound engine*. ReplayGain reads `TXXX replaygain_track_gain` straight out of the ID3v2 tag with a small hand-written parser (no tag library), clamped to −12…+6 dB, so a loud track never blasts after a quiet one. Crossfade (2/4/6/10 s) fades each track in and out through the position ticker, which now runs at 250 ms. "Gapless · trim silence" enables ExoPlayer's silence skipping, which is what makes converted MP3s run together. |
| 4 | **Android Auto** | `PlaybackService` was promoted from `MediaSessionService` to **`MediaLibraryService`** with a real browse tree — Songs · Playlists (and their tracks) · Favourites · On repeat — plus `automotive_app_desc.xml` and the `MediaBrowserService` intent filter. The car, Wear OS and Assistant browse the same library and drive the same ExoPlayer instance. |
| 5 | **Backup & restore** | `core/Backup.kt` writes one JSON through the system file picker (Drive, Samsung Cloud, local): hand-fixed tags, playlists (stored by **file name as well as id**, so they survive a reinstall), favourites, play counts and every setting. Restore merges instead of overwriting and reports exactly what came back. Audio is deliberately excluded — a backup stays a few KB. |

Codebase: **34 Kotlin files, ~6 460 lines**.
APK: `AS-Music-1.6-android.apk` — versionCode 7, same release key.

## v1.5 — bug fixes from the first real-device session

| Report | Cause found | Fix |
|---|---|---|
| Light theme looked dark with black text (screenshot) | the light-mode background gradient used `primary.copy(alpha = 0.10f)`, painted over the **dark window background** — a translucent "light" wash over black | gradient is now fully opaque (`White.blend(primary, 0.12f)` → `#FBF9FC` → white), and the status/navigation bar icons flip with the theme via `WindowCompat` |
| "Every backend refused this track" on a big queue | cnvmp3 answers 403 then 429 to bursts; two parallel conversions with 1.2 s spacing still tripped it, and one failure was terminal | conversions are now **single-file with 2.5 s spacing**, and every failure gets **3 automatic retries at 30 s / 90 s / 180 s** with a visible countdown ("Backend busy · retrying in 24s (try 2/4)") instead of a dead end |
| "App suddenly stops" | not reproducible without data | added a black box: `CrashLog` writes every uncaught exception plus breadcrumbs (app start, download service created/destroyed) to `files/crash.log`; Settings → Diagnostics shows and copies it. Also a one-tap deep link to battery settings, because One UI's "sleeping apps" kills background downloads |
| "does the off-timer enable itself?" | it does not — it is only set by tapping a chip | while a sleep timer runs there is now a permanent banner above the mini-player: *"Sleep timer on · music stops in N min — TAP TO CANCEL"* |

Feature roadmap: `AS-Music-feature-ideas.md`.
APK: `AS-Music-1.5-android.apk` — versionCode 6, same release key.

## v1.4 — widget fixed, lock-screen controls fixed, Now Bar, AI playlists

**Two bugs found and fixed (v1.3 was broken here):**
1. *Widget never appeared.* The widget layout used theme attributes
   (`?android:attr/selectableItemBackground`, `?android:attr/progressBarStyleHorizontal`).
   RemoteViews are inflated inside the **launcher's** process, where those attributes do
   not resolve, so One UI silently dropped the widget from the picker. Replaced with
   literal drawables/styles, added `android:label`, `android:description`, a
   `previewImage`, and removed the deprecated `keyguard` category.
2. *No lock-screen / Bluetooth controls.* `PlaybackService` (a media3 `MediaSessionService`)
   was declared but **never started** — the UI drives the ExoPlayer directly, so no
   controller ever connected and media3 never posted the media notification.
   `PlayerController.ensureMediaSession()` now starts the service and connects a
   `MediaController` on first play, which publishes the session to the lock screen,
   AOD, Bluetooth, Android Auto and the Now Bar media card.

**Now Bar Live Update (Galaxy S26 / One UI 8.5)** — the toolchain was upgraded for this:
AGP 8.5.2 → **8.9.1**, Gradle 8.9 → **8.11.1**, compileSdk/targetSdk 34 → **36**,
androidx.core → **1.17.0**. The download notification is now built with
`NotificationCompat.ProgressStyle` + `setRequestPromotedOngoing(true)` +
`setShortCriticalText("42%")`, which is exactly what Android 16 promotes to a Live Update
and what Samsung routes into the **Now Bar** — lock screen, always-on display and a
status-bar chip while downloading. Below API 36 the same builder degrades to the classic
progress notification. Predictive back (`enableOnBackInvokedCallback`) came with the
targetSdk bump.

**Create a playlist with AI** (`AiPlaylist.build`, Playlists tab): describe what you want
→ the model picks and orders tracks **from your library**, names the playlist, saves it,
and — if "hunt songs I don't have" is ticked — asks for up to 6 missing tracks, runs them
through the normal multi-backend search race and queues them for download **tagged with
the playlist id**, so each one files itself into the playlist the moment it lands
(`DownloadTask.playlistId`).

APK: `AS-Music-1.4-android.apk` — versionCode 5, same release key.

## v1.3 — widgets, theme engine, smart layer

**Home-screen widget** (`widget/AsWidget.kt`, resizable 4×2, also allowed on the lock screen):
title/artist, previous · play/pause · next · shuffle-all, and a live download line —
queue size, aggregate MB/s and a progress bar — so background work is visible without
opening the app. It is refreshed by the player on every state change and by the download
foreground service once per second, which is exactly when the app is in the background.

**Theme engine** (`ui/Theme.kt`): 12 full palettes (each with accent, secondary and a
two-stop background wash) instead of a single accent dot — Ocean, Violet, Sunset, Mint,
Ruby, Gold, Jeddah Sea, Rose Gold, Nebula, Matrix, Mono Ink, Desert Sand. Plus four modes
(Follow system / Dark / Light / **AMOLED true-black**, which genuinely saves power on the
S26's LTPO panel) and **Material You** wallpaper colours on Android 12+. The gradient is
published through `LocalAppGradient` and painted behind the whole app, with translucent
nav bar and mini-player over it.

**Smart layer** (`core/Smart.kt`):
- Auto playlists rebuilt from your own habits every time you open the tab — Just added,
  On repeat, Loved, Never played, Rediscover, Long plays — as gradient cards.
- **AI DJ**: type a mood, and the model orders a set *from your own library*; song numbers
  are mapped back to real files, so it can never queue something you don't have. With no AI
  key configured it falls back to a habit-based heuristic (play counts, favourites, keyword
  match), so it always returns a queue.
- **Sleep timer** with a 20-second fade-out (15 / 30 / 45 / 60 / 120 min) in Settings.

APK: `AS-Music-1.3-android.apk` — versionCode 4, same release key.

## v1.2 — speed pass + Galaxy S26 features

Measured from the sandbox before writing a line of code:

| Finding | Evidence | What v1.2 does |
|---|---|---|
| Conversion is the bottleneck, not the transfer | convert = **11.7 s**, transfer of the 4.6 MB result = **1.0 s** | resolve and transfer run in **separate pools**, so up to 3 tracks convert while others download |
| Some cnvmp3 CDN hosts DO support byte ranges (206 + `Accept-Ranges`), others ignore them (`apio11/12dlp.cnvmp3.online` → 200, chunked, no length) | live `Range:` tests | `ChunkedDownloader` sends `Range: bytes=0-` **as the real download**; 206 → fan out to 4–8 sockets, 200 → keep that single stream. No wasted probe request |
| cnvmp3 bans bursts: >2 rapid calls → 403 then 429 on everything | quality sweep | max **2 concurrent** conversions, **1.2 s** minimum spacing, and a 429 **parks** the backend for 2 min |
| Converter links expire in minutes (4.5 MB link shrank to 7.8 KB) | re-fetch of an old link | links are never queued — download starts immediately, cache TTL 90 s |
| Cobalt is no longer keyless (`error.api.auth.jwt.missing` on every instance), loader.to/vevioz/oceansaver unreachable | live probes | chain unchanged: cnvmp3 → worker → Piped → Invidious → your server, but now ordered by measured speed |

**`BackendHealth`** keeps an EWMA of bytes/sec per backend in prefs, so the engine that
was fastest on *your* network is tried first next time; Settings shows the table.

**Galaxy S26 / One UI 8.5:**
- **Foreground download service** (`dataSync`) — One UI suspends background network for
  "sleeping" apps, so this is what keeps the queue at full speed with the screen off;
  its ongoing progress notification also surfaces on the lock screen / Now Bar area.
- **Network-adaptive fan-out** — 6 sockets on unmetered Wi-Fi (Wi-Fi 7), 4 on other Wi-Fi,
  3 on mobile data. Override in Settings → Download speed (Auto/2/4/6/8).
- **Edge-to-edge** drawing (Android 16 default) and a **navigation rail** above 720 dp,
  i.e. Samsung **DeX**, landscape and external monitors; `resizeableActivity=true`.
- **Home-screen shortcuts** — long-press the icon for *Magic DL* and *Shuffle all*.
- Live **MB/s, MB done and ETA** per track plus an aggregate speed in the Magic DL header.
- Audio quality switch (Standard 128k for speed, or Best available).

APK: `AS-Music-1.2-android.apk` — versionCode 3, same release key, installs over v1.1.

## Installing

1. Copy the APK to the phone (USB, Drive, Telegram — anything).
2. Tap it. Android asks to allow installs from that app → allow → Install.
3. First launch asks for notification permission (that's the playback notification).

## v1.1 — engines rebuilt after live-testing every backend (2026-09-26)

v1.0 leaned on Piped/Invidious the way `ExtractorKit.swift` does. Measured from a
real network that day:

| Backend | Search | Audio |
|---|---|---|
| mp3juice.sc (`/api/v1/search`) | **dead** — empty body | dead |
| Piped `/search` | works on 2 of 15 mirrors | — |
| Piped `/streams` | — | **blocked**: "Sign in to confirm you're not a bot" |
| Invidious `/api/v1/search` | works on ~2 instances | — |
| Invidious `latest_version` | — | returns an HTML error page |
| **YouTube InnerTube** (`youtubei/v1/search`) | **instant, 19 results in 0.7 s** | — |
| **cnvmp3** (`get_video_data` → `download_video_ucep`) | — | **works: real 160 kbps MP3 with ID3 tags** |

So the engines were rewritten:

- **Search** now races **InnerTube + Piped + Invidious + mp3juice in parallel**
  (`SearchEngine.kt`), merges and de-duplicates, 12 s hard budget. Before, one dead
  mirror could hang the screen — that's the "racing mirrors, no data" you saw.
- **Downloads** now race **cnvmp3 + the Cloudflare worker** first, then fall back to
  Piped → Invidious → your own yt-dlp server (`Resolver.kt`), mirroring
  `startFastRace` in SmartDownloader.swift. Every candidate must pass an audio probe.
- Non-ASCII download links (cnvmp3 returns `…/البخت_62290.mp3`) are percent-encoded —
  Java's HTTP stack rejects them raw.
- **AI is in** (`AiCore.kt`): APInex + Gemini + on-device, the full never-stop chain
  from `SmartKit.swift` — free models first, key rejection skips the provider, the
  model that answers becomes the stored one. Discover has an "Ask AI" box that turns
  a request into searches.
- **In-app browser** (`BrowserScreen.kt`): port of WebBrowser.swift — sniffs every
  request the page makes, plus a "grab audio" DOM scan, and offers to save it.

## What's in this phase

| iOS file | Android equivalent | Status |
|---|---|---|
| `MusicManager.swift` (library half) | `core/Library.kt` | songs, sorting (Title / Artist / Recent / Most played), search, favourites, play counts, rename & fix-artist, Recently Deleted with restore, duplicate finder |
| `MusicManager.swift` (playback half) | `core/PlayerController.kt` | ExoPlayer queue, shuffle, repeat off/all/one, seek, speed cycle 1.0→1.25→1.5→2.0→0.75, 6 EQ presets incl. Arabic/Maqaam, loudness boost, spatial widener |
| `UIBackgroundModes: audio`, MPNowPlayingInfo | `core/PlaybackService.kt` | background playback, notification + lock-screen controls, headphone-unplug pause |
| `SmartDownloader.swift` / `DownloadCenter` | `core/Downloads.kt` | 2-at-a-time queue, live progress, cancel / retry / clear, auto-add to library |
| `ExtractorKit.swift` (Piped, Invidious) | `core/Extractor.kt` | keyless resolve chain Piped → Invidious, per-session blacklisting of dead mirrors, m4a/AAC preferred |
| `RegistryStore` + `backend-registry.json` | `core/Registry.kt` | reads **the same** `backend-registry.json` from your GitHub repo once per 24 h, so mirror fixes need no new APK |
| `TitleCleaner` | `core/TitleCleaner.kt` | same junk-suffix list (English + Arabic), "Artist - Title" splitting, safe file names |
| `SmartPlaylists.swift` (manual half) | `ui/PlaylistsScreen.kt` | create / rename / delete, add & remove songs, built-in Favourites collection |
| `Views.swift` tab shell | `ui/App.kt` | 6 tabs (Library, Discover, Lists, Magic, Browser, Settings), mini player, full player sheet |
| `AICore.swift` + `GeminiAI` chain | `core/AiCore.kt` | APInex (OpenAI-compatible) + Gemini + on-device, 8-attempt failover, live model list with FREE badges, "Test key now", self-healing model choice |
| `WebBrowser.swift` | `ui/BrowserScreen.kt` | in-app browser, request sniffing, DOM audio grab, save-as prompt |
| `CustomExtractor.swift` | Settings → Download engines | BYO yt-dlp server: `GET {base}/extract?v=ID` |
| `SettingsTabView` | `ui/SettingsScreen.kt` | audio, accent colours, library tools, about |

## Not in this phase (deliberately)

These are the iOS features that need their own work — mostly because they lean on
Apple-only frameworks, so they are ports in spirit rather than translations:

- **Vocal Studio** (`AVAudioEngine` recording over a track), **Spectrum analyser** /
  `Accelerate` FFT visualiser, **Voice remote** (`Speech` + `AppIntents`/Siri) — need
  Android equivalents (`AudioRecord`, `Visualizer`, `SpeechRecognizer`, App Actions).
- **Synced lyrics, iTunes enrichment, backup & restore, library health report.**
- **Artwork images** — the port draws gradient letter tiles; adding Coil for real
  thumbnails is a two-line change plus one dependency.

## Rebuilding the APK

Everything needed is scripted:

```bash
./build-apk.sh          # installs JDK 17 + Android SDK if missing, then builds
```

Or, if the toolchain is already there:

```bash
export JAVA_HOME=/opt/tools/jdk17 ANDROID_SDK_ROOT=/opt/tools/android-sdk
./gradlew :app:assembleRelease
# -> app/build/outputs/apk/release/app-release.apk
```

On a small machine (2 GB RAM) the build needs swap; `gradle.properties` is already
tuned for one JVM (`-Xmx1280m`, in-process Kotlin compile, no parallel workers).

## Building it on GitHub instead

`.github/workflows/android.yml` in this folder builds the APK on every push and
uploads it as an artifact. Copy this whole folder into the repo (e.g. as
`android/`), move that workflow to `.github/workflows/android.yml` at the repo root,
and every push gives you a downloadable APK — the Android twin of the existing
`Build IPA` workflow. Note the same trap called out in `READ_ME_FIRST_CI_FIX.md`:
the file only counts if it sits in **`.github/workflows/`**.

## Signing

The APK is signed with a self-signed **release** key that lives in this project:

| | |
|---|---|
| Keystore | `keystore/asmusic-release.jks` (PKCS12) |
| Alias / passwords | `asmusic` / `asmusic2026` (in `keystore.properties`) |
| Certificate | `CN=Ahmed Soliman, OU=AS Music, O=AS Music, L=Jeddah, C=SA` |
| Validity | 10 950 days (~30 years) |
| SHA-256 | `2c34a0ad24a3629494f0c411888c5d1ca08ae8466abca5e235e284af8048196a` |
| Schemes | v2 + v3 (v2 is what Android 7.0+ verifies), 4-byte zipaligned |

**Keep this .jks file.** Every future APK must be signed with the same key, otherwise
Android refuses to install it over the existing app ("App not installed" / signature
mismatch) and the user has to uninstall first. `keystore.properties` is read
automatically by `app/build.gradle.kts`; if the file or the keystore is missing, the
build silently falls back to the debug key so CI still works.

Change the passwords whenever you like:

```bash
keytool -storepasswd -keystore keystore/asmusic-release.jks   # then edit keystore.properties
```
