# Tarab (AS Music) – project map

Read this first. It replaces re-reading the codebase. Open a file only when you
are about to change it. Keep this map current when you add/rename a file.

## Repo at a glance
- `main` = everything: the Android app under `android/` (all PRs up to #24 merged
  on 2026-12-06) plus the old iOS app (`TrollMusicApp/`, Swift) + `backend-registry.json`.
- Start new work from `main` on a `claude/` branch and open the PR against `main`
  (no more stacking). A push to `claude/**` builds and tests; only `main` releases.
- `backend-registry.json` (root, read from **main** by the app): mirror lists +
  `extractServers`. Editing it on main changes servers without a new APK.
- `scripts/server_check.py` + workflow "Server check" (manual) tests ~100 servers from CI; its `sources` job (`scripts/source_check.py`, `JoinCheck.kt`) downloads whole songs from the phone lane and SoundCloud, its `candidates` job (`scripts/candidate_check.py`) tries download sites the app may not use yet, with whole songs.
- `scripts/facts_check.py` + workflow "Facts check": what YouTube descriptions, Deezer and Wikipedia really say about 12 Arabic songs and singers (Wikipedia answers 429 after a few quick requests).
- **Virtual phone**: workflow "Phone test" (`.github/workflows/phone-test.yml`, every `claude/**` push that touches `android/**`, or by hand) installs the app on an Android 14 emulator and uses it like a person: `scripts/phone_tour.py` (parts `player`, `pages`, `strain`, `eight` = old recordings, chords, instruments, parts, clip, steps, story, `studio` = voice separation with a known answer, recording, video and game, `car` = the car screen, and `party` = lit words on a real recitation, humming into a pretend microphone, a party mix, one singer over another song; `edge` = Android 15; makes its own songs, prints PASS/FAIL, app log, freeze stack). Screenshots are in the log of the step "Pictures" as base64 JPEG sheets. New screen or player rule → add a step there.
- `.github/workflows/build.yml` = iOS IPA (main/arena only). Ignore for Android.
- Root `*.md` files (UPGRADES, PACK_*, SETUP_ONCE...) are old iOS notes.

## Build / release (important)
- `.github/workflows/android.yml`: on push to `main` or `claude/**` touching `android/**`
  (or the workflow file): unit tests → `assembleRelease` → uploads APK +
  `update.json` to GitHub release **tarab-latest**. versionCode = 100 + run number.
- **Only a push to `main` is a release** (since 2026-12-22; branches just build and upload
  an APK artifact): the app self-updates from tarab-latest (`core/Updater.kt`).
  A failing test or compile publishes nothing. Docs outside `android/` (like this
  file) do not trigger a build.
- Cloud container has **no Android SDK** (dl.google.com blocked): compile errors
  only show in CI. Maven Central works, so pure-Kotlin files can be tested locally
  with a tiny `kotlin("jvm") 2.0.20` gradle project that symlinks them
  (pluginManagement: mavenCentral first; the plugin portal returns 429). The Android files can be type-checked too:
  compile all of `java/` against `org.robolectric:android-all` and `org.jetbrains.compose.*-desktop:1.7.3` (Maven Central, Kotlin daemon with 6 GB) and read past the errors about androidx.
- Signing: repo secrets if set, else committed `android/app/ci-signing.keystore`.
- Release builds use R8 (`app/proguard-rules.pro`, names kept) and `app/src/main/baseline-prof.txt`.
- Stack: Kotlin 2.0.21, Compose BOM 2024.09, media3 1.4.1 (ExoPlayer + session),
  WorkManager, zxing (QR). compileSdk/targetSdk 36, minSdk 24, Java 17.
  `applicationId com.ahmedsoliman.asmusic4`, code namespace `com.ahmedsoliman.asmusic`.
  No DI, no Room, no network lib: plain `HttpURLConnection` via `core/Net.kt`, JSON via org.json.

## Tests (`android/app/src/test/.../`, JUnit4, CI runs `:app:testReleaseUnitTest`)
Pure-Kotlin logic only: Converters (reading their answers), WordsTest (WordSheet, WordMatch), HumTest, BigEightTest (TagEar/SongMap, StepBeat, Surround, StageMix, OldSound, Chords, Maqam, ClipPick, StoryPlan), PartyTest (BeatEar, PartyPlan, PartyDesk, KeyFit, MashPlan, Stretch), CarText, SoundSense, OnlineQueue, PlaybackRules, Acts, Agent, AiUse, BetterRules, BioPick, Credits, QueueStore, ListPick, Newest, AiModels, Skills (also scans the sources: every action, look, setting and page must be handled), Decide, HearRules, NameGuess, SpeechGate, ArtistRanker, AskRules, CommandWords, LibraryFind, AutoKeep, CenterCut, MixPlan, RoomRules, Tr (also checks ar.txt), DownloadPolicy, DupMatch, FreshPick, Hls, M4aWriter,
OutputEq, Race, StudioTest (StemMath, Melody, VoiceMix, GuessRules), TitleCleaner, widget/RefreshGate. Put new decision logic in a pure
object (no Android types) and test it here.

## Architecture in one paragraph
`AsMusicApp` (Application) owns singletons: `library: Library`, `prefs: Prefs`,
`player: PlayerController`, `downloads: DownloadCenter`, `follow: Follow`, `ai: AiCore`.
UI gets `app: AsMusicApp` and collects their `StateFlow`s. Most features are Kotlin
`object`s in `core/` taking `Context`/`app`. Data is JSON files in `filesDir`
(written with `AtomicFile`) + SharedPreferences. Songs are files in
`getExternalFilesDir(MUSIC)` (deleted on uninstall; see SongBackup).
`AsMusicApp` also: crash handler + **safe mode** (2 crashes in 10 min → skip
optional startup work until "Exit safe mode"), startup timing log, per-output EQ
switching, network watcher, release worker scheduling.

## Main flows
- **Download**: UI → `DownloadCenter.enqueue(SearchResult)` (core/Downloads.kt) →
  `DownloadPolicy.decide` + `DupMatch` (already owned/queued?) → `Resolver.resolve(vid)`
  (converter ladder: `Converters.kt` = yttowav, ytdl-neww, api-cloud; servers from `Servers.ranked`) → `ChunkedDownloader` →
  `Library` import → `AutoTag` / `Artwork`. `DownloadService` = foreground service.
- **Stream**: `PlayerController.playOnline(results, i)` → `Resolver.resolveForStream`
  → `Race` (every server lane at once, first wins; losers closed via `Net.open` token).
  Log lines "stream: X won in Nms". `AutoKeep` may download after N real listens.
- **Search**: `SearchEngine.search/searchProgressive/rank`, `searchFast` (stops at enough hits; use it when someone waits for music) (+ `Sources`, `Catalog`).
- **Playback**: `PlayerController` (ExoPlayer, queue, shuffle/repeat, crossfade,
  ReplayGain, sleep timer, EQ/loudness/spatial, radio mode, session restore in
  prefs `asmusic_session`) ↔ `PlaybackService` (MediaLibraryService: notification,
  lock screen, **Android Auto** browse tree, Bluetooth/car).
- **Widgets** refresh from PlayerController flows (`combine` of current/isPlaying/
  shuffle/repeat/streaming) via `AsWidget.refreshAsync` + `RefreshGate`.

## Files: `android/app/src/main/java/com/ahmedsoliman/asmusic/`
Root: `AsMusicApp.kt` (above) · `MainActivity.kt` (Compose host, intents: shares,
`tarab://` links, voice MEDIA_PLAY_FROM_SEARCH, first-frame timing).

### core/ – playback, library, network
- `PlayerController.kt` (1.1k lines) playback brain, see above. Many UIs depend on it.
- (PR #20 branch `y3a3ke`, parallel to #18) `PlaybackRules.kt` pure player decisions (crossfade, sleep timer, queue/repeat/radio, ticker) and `ReportText.kt` crash-report redaction, both tested.
- **Blend** (`PlayerController` "blend" section + pure `MixPlan.kt`): local songs really overlap. A second ExoPlayer (`tail`) takes over the ending of the current song and the main player (which owns the session) moves on. Prefs `crossfade` (fixed) / `smart_mix` (start point read from the last 30 s, `AudioEdit.levels`). Online songs overlap too when the next link is ready (`nextOnline`, `Resolver.hasLink`; the tail carries the old song until the new one is heard); never Quran/radio/podcasts, otherwise they fade.
- **Repeat a part**: `PlayerController.partStart/partEnd/partOff` + `PlaybackRules.part`; no blend while it is on. **Night sound**: `DynamicsProcessing` in `attachEffects` (Android 9+).
- **SongSense** (`SoundSense.kt` pure + tested: speed in bpm, energy, brightness, `moods/like/runs/flow`; `SongSense.kt`: listens to 24 s of every song after opening, `song_sense.json`). Used by `Smart.soundLists/soundsLike`, the AI DJ, `play_sound` in Ask Tarab, "Sounds like this" in the song menu, `SongInfoPage`.
- **What counts as a play**: 30 s or half the song really heard (`PlaybackRules.countsAsPlay`); `PlayHistory` keeps the heard milliseconds and online songs too. `OnlineQueue.kt` (pure, tested) = the online queue saved across restarts.
- Endless animations (`rememberInfiniteTransition`) only while something plays. Regexes that run per song are fields, never built inside the function. "Do I own it?" in a page = `rememberOwned` (off the main thread).
- `PlaybackService.kt` media session (car, lock screen, Bluetooth). **Car screen**: `CarMenu.kt` = every page of the car (exactly 4 tabs, a fifth hides behind "More") and what a tap plays (`plan` off the main thread, `run` through `PlayerController`, never ExoPlayer directly); `CarArt.kt` = exported read-only picture provider `content://….carart/{song|singer|list|sign|web}/id` drawn on demand by `CarTiles.kt`; `CarText.kt` (pure, tested) = short song names and Arabic singer names for the car, notification and Bluetooth (the library keeps its own titles) + `CarIds` (a tapped row carries its folder). Tab icons must be white shapes without a ground (`ic_car_*`), the car paints them. Tested by `android/cartest` (a pretend car screen, never shipped) in the phone test part `car`. `AutoCheck` (why app hidden in car), `CarBluetooth` (autoplay on car BT).
- `Library.kt` songs/playlists/favourites/play counts/trash; files `library.json`, `playlists.json`, `Trash/`.
- `Models.kt` `Song`, `Playlist`, `SearchResult` (ids derived from file name).
- `Prefs.kt` main settings (prefs `asmusic`), each a StateFlow + setter.
- `Downloads.kt` `DownloadCenter` + `DownloadTask` queue; `DownloadPolicy` (pure verdicts/retry); `DupMatch` (the only "do I have it?" matcher, pure); `FreshPick` (next N not owned); `DownloadService`; `ChunkedDownloader` (multi-connection). The queue survives a restart: `QueueStore.kt` (pure) ↔ `downloads.json`, `DownloadCenter.restore` at start (paused in safe mode). Every start of a task has a run number (`gone(task, run)`), so an old attempt never writes beside a new one. `first()` = "Download this first".
- `Better.kt` + `BetterRules.kt` (pure) replace weak files with a better copy (`Library.replaceFile` moves everything kept by id when the extension changes); UI in `HealthDialog`.
- `Resolver.kt` vid → audio URL (download ladder + `streamLanes`); `Race.kt` lane runner; `BackendHealth` learned server order; `Servers.kt` single editable server list (prefs `asmusic_servers`, test/remove/add); `Registry.kt` remote `backend-registry.json` overlay (≤1/24h); `Sources.kt` non-YouTube sources.
- `DeviceExtractor.kt` NewPipe Extractor: the phone resolves YouTube audio itself (lane "This phone", first in both ladders, rests 20 min when YouTube blocks it) + YouTube Music song search. `Hls.kt` + `M4aWriter.kt` (pure, tested) + `HlsDownload.kt` = songs that come in pieces (all of SoundCloud since 2026; YouTube when it refuses the plain file after 1 MiB), saved as one normal .m4a; `Resolved.hls` marks them, every user of `Resolved.url` must handle it. `StreamPick.kt` (pure, tested) format choice, `SoundCloudPick`, play-cache key, `ServerRest` (6 straight failures → server skipped 3 days).
- `SearchEngine.kt` search + suggestions; `Net.kt` HTTP helper (UA, cancel tokens).
- `Catalog.kt` Deezer/iTunes keyless catalogue (tags, top songs, releases). `Catalog.newest(singer)` = newest songs by date: iTunes first (best for Arab singers, see `scripts/catalog_check.py` + workflow "Catalogue check"), Deezer second; `Newest.kt` (pure, tested) drops remixes, concerts and namesakes. Facts only: audio always comes from our servers via `toPlayable`.
- `TitleCleaner` (pure, YouTube title → title/artist), `TitleDoctor` (junk + artist spelling unify), `TitleParse` (feat./& split), `TagFixer` ("Fix all tags", undo `tag_undo.json`), `AutoTag` (post-download iTunes tags), `Intel` (multi-source artist identity, `intel_artists.json`), `Verify` (verified badge), `Albums` (tag-read albums, `albums.json`).
- `Artwork.kt` covers (disk+memory cache; `onLoaded` redraws widget).
- `SongFacts.kt` who wrote/composed/arranged a song, album, date, words (from the text under its official videos, read by the pure `Credits.kt`; iTunes fills the gaps), `meaning` (AI, from the lyrics), `by(person)`, `learnAll` (whole library, 2.5 s apart), singer `bio` from Wikipedia (choice of page = pure `BioPick.kt`). Files `song_facts.json`, `bios.json`. UI `ui/SongInfoPage.kt` (open via `SongInfoStore.open`; `BioCard` also on the artist page).
- `Lyrics.kt` LRCLIB + `.lrc` sidecar, then the words under the official video (`SongFacts.words`; `deep = false` = one request only); `Karaoke.kt` vocal remover on `CenterCut.kt` (pure FFT centre removal, tested).
- **Tarab studio** (UI opens via `StudioStore.open`, hosted by `StudioHost` in `App.kt`): `Studio.kt` = queue + files (`Studio/<hash>/music.m4a, voice.m4a, melody.bin, done`, recordings in `Sung/` + `sung.json`); the network is a 30 MB ONNX file fetched once and checked by SHA-256, run with onnxruntime-android; `StudioService` = foreground service. Pure and tested: `StemMath.kt` (FFT 6144, `StemCutter` = STFT pieces in and out, `Resampler`), `Melody.kt` (`PitchEar` = YIN in cents, `SingScore`), `VoiceMix.kt` (microphone polish, hall echo, mix), `GuessRules.kt`. Android: `Pcm.kt` (`PcmReader` any file → 44.1 kHz stereo, `AacEncoder`, `M4aFile`), `MixDeck.kt` (own player with live voice/music levels + recording lined up by device timestamps), `StoryVideo.kt` (720x1280 mp4 through EGL). UI: `StudioScreen`, `SingScreen`, `StoryScreen` (status video), `GuessScreen`. Measured on 5 MUSDB clips: voice 11.5 dB / music 16.8 dB SDR (Spleeter 8.1 / 13.0). The APK carries arm code only; the emulator build sets `TARAB_ABI=x86_64`.
- **Lit words**: `WordSync.kt` (queue, fetches the Arabic speech network of 72 MB from its author's page once, when asked; the author states no licence, so it is never bundled) → `WordNet.kt` (onnxruntime) → pure `WordEar.kt` (hears the song and lays the written words on it) + `WordSheet.kt` (sheet ↔ times, refuses a sheet that isn't the song's, chorus written once, `lit` = how many words are lit now). Saved as `lyrics/<id>.words` beside the sheet, tied to it by a hash; `Lyrics.Line.words` holds the times. Every screen draws them with `ui/LitWords.kt` (`LitText`, `rememberSmooth`, `WordTimesLine`), the status video in `StoryVideo.sung`. Checked against LRCLIB times by the workflow "Words check" (`scripts/words_check.py`, `WordsCheck.kt`; prints numbers only).
- **Hum it**: `HumEar.kt` (pure: `TuneEar` = the tune of a full mix, `HumMatch` = search in any key and speed) + `HumBook.kt` (`tunes.bin`, learns the library quietly once the page was opened; microphone), UI `ui/HumScreen.kt`. Measured: 12 s sung over 110 real mixes → right song first 76 %, in the first ten 85 %.
- **Party DJ**: `Party.kt` (beat network "Beat This!" 10 MB, MIT, fetched once; `beats/<id>.bin`, `parties.json`, one job at a time, shown by `StudioService`) on pure `BeatEar.kt` (beats and bars), `PartyPlan.kt` (`PartyPlan` which part, order, handover; `PartyDesk` mixes; `KeyFit` = key change from the notes of the whole sound, `MashPlan` = one singer over another song's music), `Stretch.kt` (speed without pitch). `Party.late` = how late the phone's AAC encoder writes. UI `ui/PartyScreen.kt` (`PartyScreen`, `MashScreen`). `NetFile.kt` = fetch once + SHA-256, `PcmLoad.kt` = whole song as low-rate mono.
- **Bench** (`Bench.kt` = one job at a time for whole songs, shown by `StudioService`; `Desk` = stop, progress, networks fetched once): `SongParts.kt` (parts of a song in `parts/`, on pure `TagEar.kt` + `SongMap.kt`; long songs by themselves once used; pref `skip_intro`), `Revive.kt` (old recordings, on pure `OldSound.kt`, `Studio/clean-*`), `Band.kt` (drums, bass, rest after the studio's voice cut: `CutNet.kt`, `StemCutter.Cut`, `Studio/band-*`; `BandDeck` = player of several files through pure `StageMix.kt`), `PlayAlong.kt` (chords, beat, tuning, maqam in `chords/`, on pure `Chords.kt`), `Story.kt` (spoken episode about a singer: Wikipedia → AI or the page's sentences → phone's voice → mixed with their songs; pure `StoryPlan.kt` throws out numbers the page doesn't have; `stories.json`). UI `ui/BenchPages.kt`, `ui/PartsSheet.kt`. Measured: singing found with AUC 0.965; drums 6.9, bass 7.2, rest 9.2 dB SDR; chord roots 55 % on jazz guitar.
- **Surround**: `Stage.kt` = audio processor of both players on pure `Surround.kt` (pref `spatial`, headphones only). **Steps**: `StepPace.kt` (motion sensor → speed) on pure `StepBeat.kt`. **Key**: `PlayerController.setKey` (back to 0 with the next song).
- **Clip**: `Clip.kt` finds the video (pure `ClipPick.kt`, `DeviceExtractor.searchVideos/video`), root `ClipActivity.kt` + `ui/ClipScreen.kt` show it with a player of its own, also as a small window (picture-in-picture). YouTube refuses data centres, so it can't be judged in CI.
- `ReplayGain`, `OutputEq` (pure; car>BT>wired>speaker preset), `AudioEdit` (non-destructive trim/volume, prefs `asmusic_edits`), `Ringtone`, `Preview` (25 s preview player).
- `Dedupe`, `LibraryHealth`, `AudioFingerprint` (`fingerprints.json`) – duplicates/broken files.
- `Backup.kt` metadata/settings JSON via file picker; `SongBackup.kt` copies audio + `tarab-library.json` to a user folder, restore after reinstall (prefs `asmusic_song_backup`); `Sync.kt` playlists/favs via one cloud file `tarab-sync.json`; `M3u.kt` import/export; `Bulk.kt` paste link → queue all.
- `CrashLog.kt` `files/crash.log`, `last_crash.txt`, `CrashLog.note()` = app log, watchdog, `handler(where)` for coroutines.
- `Updater.kt` reads tarab-latest `update.json` (prefs `asmusic_update`). `AppIcons` launcher aliases.
- `ShareKit` share sheet; `ShareLinks` `tarab://list?...` playlist/party links + QR.
- **Listen together**: `RoomRules.kt` (pure, tested: AES-GCM messages, relay clock, guest/host decisions) + `Room.kt` (host/guest loops over the public ntfy.sh relay, prefs `asmusic_room`, links `tarab://room?c=CODE`), UI `ui/RoomScreen.kt`. Host sends only on change (relay allows ~250 notes/day).
- `Content.kt` radio, Quran, podcasts. `Recognizer.kt` + `NotificationAccess` "what song is this" (AudD token pref).
### core/ – discovery & smart
- `Follow.kt` followed artists, new releases (prefs `asmusic_follow`); `ReleaseWorker` WorkManager 2×/day.
- `ForYou.kt` taste model + suggestions (`foryou.json`); `WeeklyPicks` (`weekly.json`); `PlayHistory` (`history.json`); `LiveStats`; `Wrapped`.
- `ArtistDiscovery` (Deezer/Last.fm/map/AI, `artist_graph.json` 7 days, `discover_artists.json`); `ArtistRanker` (pure); `ArabArtists` (built-in EN/AR names + region/style: **extend here to add singers**); `ArtistPlaylists` (one synced playlist per singer).
- `Dismissed.kt` deleted/"not interested" songs and artists, never suggested again.
- `AiCore.kt` LLM provider/model failover (Groq = fast and free, Gemini, APInex; `quick()` = 10 s limit for commands; prefs `asmusic_ai`; asks each key for its live model list; Google's free models often hang, so `Race.stagger` asks the next one after a few silent seconds); `AiModels.kt` (pure, tested) order of free Gemini and Groq models, overridable by `geminiModels` / `groqModels` in `backend-registry.json`; `AiBrain` NL search/actions; `Smart.kt` auto playlists + AI DJ; `ContextRadio`, `TripMix` (trip-length queue), `DjVoice` (spoken intros, prefs `asmusic_dj`), `VoiceAssistant` (AR/EN play commands). **`AskTarab.kt`** = the one chat (state + actions); `AskRules.kt` (pure, tested) spots timer/download/playlist/question, the rest goes to `CommandWords` (pure, tested: words only) then `VoiceAssistant` (AI). **App control**: `Acts.kt` (pure, tested) = every action Ask Tarab knows, word rules, splitting several requests, JSON plan, yes/no; `AppControl.kt` carries them out and returns an undo (deletions always wait for a yes, in `AskTarab.perform`); `AppNav.kt` opens pages from code; `Talk.kt` = spoken conversation (phone TTS). **Hearing**: `Ears.kt` records (end of speech = `SpeechGate`, pure) and sends the sound to `gemini-transcribe-1` (Gemini key, with the library's names from `HearRules`, pure), then Groq Whisper; without a key/connection or with pref `cloud_ears` off, the phone's SpeechRecognizer. **Order of understanding** in `AskTarab`: word rules → owned song / known singer → `Decide.kt` (pure; Google's decision model picks one of our no-name actions, 10,000/day free) → the agent. **Agent** (`Agent.kt`, pure, tested: prompt, JSON reply `meant/sure/actions/say`, guards such as "no deletion unless this message asks", what needs the conversation): `AskTarab.agent` loops up to 5 rounds of `AiCore.reason`, 28 s at most; `LOOKS` (read-only tools) are answered by `AgentTools.look`, then actions run. `AskMemory.kt` = saved chat (`ask_chat.json`), remembered facts (`ask_notes.json`), last playlist, short names P1/S1/O1 for exact playlists/songs. `ListPick.kt` (pure, tested) = singers named, taking turns, merging same-named playlists. New look → `Agent.LOOKS` + `AgentTools.look`. **Spoken requests with a name in them** (`AskTarab.Voice`) go to the agent first, which puts the words right and then acts; plain orders ("next") stay instant. Measured with a real key on 2026-12-26: `gemini-transcribe-1` got every Egyptian sentence right in 0.6 s, flash-lite answers the agent in about 1 s but hears badly (it wrote the singer of the song before), so never send it the recording; the strong models hang 10 to 40 s, so a flash-lite is always second in line. `Agent.mixedUp` = the AI may not swap the singer they named. An action that found nothing (`Agent.failed`) goes back to the AI for another try. `Skills.kt` (pure, tested) = recipes for bigger wishes (party, trip, discover…), read with the look `skill`. Google Search grounding is not in the free plan, so the look `wiki` uses Wikipedia. Strong Gemini models (~20/day) only with `chat(strong = true)` = questions. In doubt it asks: `AskTarab.options` + `NameGuess.kt` (pure: misheard singers, reading the answer); the answer is kept as a note (`NameGuess.lesson` / `learned`, `AskMemory.learn`) and not asked again. `AiUse.kt` (pure) = requests per model today, shown in Settings > AI. New action → `Acts.KNOWN` + `AppControl.run`. `LibraryFind.kt` (pure, tested) finds an owned song from spoken words in either alphabet. UI `ui/AskScreen.kt`; `ui/TastePage.kt` = Your taste.
- `AutoKeep` (pure rule) + `AutoKeepStore` (prefs `asmusic_autokeep`).

### ui/ – Compose screens
- **Language**: code keeps English strings; `Tx.kt` shadows material3 `Text`/`Icon` in this package (never import those two here) and draws them through `core/Tr.kt` (pure, tested) with `res/raw/ar.txt` (`English|Arabic`, `{}` = changing part). New string → add a line there. Names from the music use `RawText`. Outside Text (toast, notification, widget) call `tr(...)`. `Ltr {}` keeps player controls left to right. Pref `lang` (ar default / en).
- `App.kt` `AppRoot`: tabs 7 Home (`HomeScreen.kt`, opens first), 0 Library, 1 Discover, 2 Lists, 3 Downloads, 4 Browser, 5 Settings, 6 More (4/5 reached from More; numbers are used by widgets, don't renumber); mini player, glass nav bar, crash prompt, safe-mode banner.
- `LibraryScreen` (Songs/Artists/Genres/Albums views, song menu `MenuRow`), `DiscoverScreen` (+ `ForYouPanel`, state in `DiscoverStore`), `PlaylistsScreen` (+ AI DJ card), `DownloadsScreen`, `BrowserScreen` (in-app web audio grabber), `MoreScreen`.
- `PlayerScreen.kt` `NowPlaying` full player (double tap a cover side = 10 s, `NextUpLine`, `SpeedSheet`, equalizer in the ⋮ sheet), lyrics editor, cover accent.
- `SettingsScreen.kt` (1.3k lines) one composable, sections by `page ==` "sound", "look", "downloads", "library", "servers", "advanced", "stats", "car", "ai", "about". `SettingsKit.kt` = row widgets + settings **search index** (map of label → page; add new settings there too). Pages sound/downloads/library show the main options, the rest is folded under `MoreOptions` (`more`; a search result opens it unfolded). `QuickSettings` = "Most used" card on the Settings home. `ServersPage`, `SizeSettings`, `ThemePresets`, `AccuracyKeys` sub-sections.
- `AlbumPage.kt` album page (open via `AlbumPageStore.open`; `listen` streams the album) + `AlbumRow`/`ArtistRow`, also used above the songs in search results.
- Full-screen dialogs use `FullDialog` (`FullDialog.kt`; a plain `Dialog` is cut off at the bottom on Android 15+).
- Dialogs: `AlbumsDialog`, `ArtistPage` / `ArtistExplorer` (open via `ArtistPageStore.open` / `ArtistExplorerStore.open` flows), `AudioEditDialog`, `CarModeDialog`, `ContentDialogs` (`FullSheet`, radio, Quran), `DismissedDialog`, `IdentifyDialog`, `KaraokeDialog`, `LiveStatsDialog`, `RingtoneDialog`, `ShareDialogs` (share/QR), `SmartDialogs` (voice, weekly picks, now radio), `SyncDialog`, `TagFixerDialog`, `ToolDialogs` (import Spotify/text list, health, taste), `UpdateDialog`, `VerifyDialog`, `WrappedDialog`.
- Look: `Theme.kt` (`AsTheme` palettes), `Design.kt` (`Tk` tokens, `glass()`), `Icons.kt` (`AsIcons`, hand-rolled, no icons-extended), `Common.kt` (`SongArt` etc.), `Aurora.kt`, `Splash.kt`.
- Long jobs keep state in `*Store` objects so closing a dialog doesn't stop them.

### widget/
`AsWidget` (+`AsWidgetCompact`) player + download line; `LyricsWidget`; `QuickWidgets` (Favorites/Stats/Playlists); `PlayTile` Quick Settings tile; `TalkButton.kt` = `TalkWidget` (home-screen mic) + `TalkTile`, both open root `TalkActivity.kt` (floating conversation card, `TalkCard` in `AskScreen.kt`); `RefreshGate` (pure, tested). Layouts/infos in `res/layout`, `res/xml/widget_*_info.xml`.

## Prefs keys (SharedPreferences `asmusic`, in `Prefs.kt`)
Language: `lang` (ar|en). Look: `accent`, `theme_mode` (DARK…), `dynamic_color`, `cover_colors`, `ui_scale` (0.85), `text_scale` (0.92), `night_only`, `saver`, `anim_bg`, `sort`.
Sound: `eq`, `bt_eq`, `car_eq`, `wired_eq`, `eq_before`, `loudness` (0–10 dB), `spatial`, `crossfade` (s), `smart_mix` (off), `skip_intro` (off), `gapless` (on), `replay_gain` (on), `night_sound` (off), `resume_after_call` (on).
Downloads: `quality` (4; 0 = best), `chunks` (0 = auto), `wifi_only`, `auto_tag` (on), `skip_existing` (on; off switch for dup guard), `auto_keep` (OFF; user wants stream/download separate), `auto_keep_plays` (3).
Service: `release_idle` (on), `stop_on_swipe` (off). Servers: `custom_server`, `cobalt_url`, `cobalt_key`. AI: `cloud_ears` (on). Other: `audd_token`, `search_history`.
Other pref files: `asmusic_boot` (crash_times/safe mode), `asmusic_session`, `asmusic_servers`, `asmusic_follow`, `asmusic_ai`, `asmusic_discover`, `asmusic_intel`, `asmusic_dismissed`, `asmusic_edits`, `asmusic_dj`, `asmusic_car`, `asmusic_sync`, `asmusic_backup`, `asmusic_song_backup`, `asmusic_verify`, `asmusic_update`, `asmusic_icon`, `asmusic_artist_pl`, `asmusic_autokeep`, `asmusic_durs`, `asmusic_clips`.

## Where to change common things
| Want to… | Edit |
|---|---|
| Add/fix Arabic wording | `res/raw/ar.txt` |
| Add a setting | `Prefs.kt` (flow+setter) → section in `SettingsScreen.kt` → label in `SettingsKit.kt` search map |
| Add/fix a stream or download server | `Servers.kt` defaults, `Resolver.streamLanes`, or `extractServers` in root `backend-registry.json` on main |
| Duplicate/"already have it" rules | `DupMatch.kt` / `DownloadPolicy.kt` + their tests |
| Title/artist cleanup | `TitleCleaner` (tested), `TitleDoctor`, `TitleParse` |
| Add Arab singers to discovery | `ArabArtists.kt` |
| Recommendations | `ForYou.kt`, `ArtistDiscovery.kt`, `ArtistRanker.kt`, `Smart.kt` |
| Credits read wrongly from a video's text | `Credits.kt` + `CreditsTest` |
| Player behaviour | `PlayerController.kt`; lock screen: `PlaybackService.kt` |
| Car screen pages, stations, taps | `CarMenu.kt` (pictures `CarArt.kt`, names `CarText.kt`) |
| New tab/screen | `ui/App.kt` `when (shown)`; extra tools go in `MoreScreen.kt` |
| Widget look/refresh | `widget/*`, `res/layout`, `res/xml/widget_*` |
| Permissions/components | `android/app/src/main/AndroidManifest.xml` |
| Crash/debug info | ask user for Settings → Diagnostics (crash.log, app log with "startup N ms", "stream: X won") |

## Conventions
- Comments explain *why* in plain words; keep that style.
- Long work off the main thread (`Dispatchers.IO`), guarded with `CrashLog.handler(...)`.
- Write JSON with `AtomicFile`. Never block startup: optional work goes in `startExtras` (skipped in safe mode).
- Commit messages are user-facing release notes (shown in the in-app update prompt): write them as a short sentence a listener understands.
