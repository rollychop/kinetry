# Media, sound effects and spoken yoga timer: research

Date: 2026-12-22. Scope: three owner ideas: (1) YouTube form videos inside the app, (2) sound effects, (3) a spoken (TTS) yoga timer. Kinetry constraints: offline-first, "nothing leaves the app" (only GitHub-hosted data downloads allowed), sold on Play, public repo, modular to keep download size small.

Short version:
- **YouTube:** possible and allowed (IFrame player in a WebView), but it breaks the "nothing leaves the app" promise for that screen, because Google's player loads ads and tracking. We also cannot fence the WebView down to "YouTube only", because blocking YouTube's ad hosts is itself against YouTube policy. Ship it opt-in, off by default, in its own on-demand module, behind a consent sheet, with "Open in YouTube" as the equal alternative. Start with user-added links only.
- **Sounds:** synthesize our own tones with a script in the repo. That means no licence risk, about 15 OGG Vorbis files and under 80 KB. Play them through SoundPool with transient ducking focus, an in-app volume control, and a "mute on silent" option. Always pair them with haptics and visuals.
- **Spoken yoga timer:** use the existing offline TTS. One cue scheduler should own speech, tones and haptics on a single timeline, and drop low-priority lines that would overlap a fixed-time cue. Hindi phrases are below. If no offline Hindi voice is installed, fall back to English speech or to tones only, and say so in Settings.

---

## 1. YouTube form videos inside the app

### 1.1 Technical options

| Option | Status | Notes |
|---|---|---|
| YouTube IFrame Player API in a `WebView` | Official, current | No API key needed for a plain embed (the IFrame/parameters docs mention none). Must follow Required Minimum Functionality (RMF) and Developer Policies. |
| `android-youtube-player` (PierfrancescoSoffritti), core 13.1.0, **MIT**, minSdk 21 | Maintained | A wrapper around the IFrame API "which runs inside of a WebView". Video ID only, no key. Hosted in Compose with `AndroidView`. Has `privacyEnhancedMode(true)` (youtube-nocookie.com). Its README warns that `enableBackgroundPlayback(true)` violates YouTube ToS and "can't be published on the Play Store". Recommends playing only while visible and saying in the listing that the app isn't affiliated with YouTube. |
| YouTube Android Player API (the old SDK) | **Deprecated**, unsupported (revision history, May 2023) | Do not use. |
| `Intent(ACTION_VIEW, https://www.youtube.com/watch?v=ID)` | Always works | Opens the YouTube app or a browser. Kinetry itself makes no network call. This is the cleanest option for privacy. |

Recommendation: `android-youtube-player` core (MIT, small) inside a **dynamic feature module** (`:feature:video`, on-demand delivery), so users who never turn it on don't download it. The WebView itself is the system's, so it adds no APK weight.

### 1.2 What YouTube's terms require (policy checklist)

From RMF and the Developer Policies:
- **Player size:** the viewport must be at least 200×200 px, and large enough to show the controls. A 16:9 player is recommended at 480×270 or larger. (RMF)
- **No overlays:** "You must not display overlays, frames, or other visual elements in front of any part of a YouTube embedded player." So don't draw our timer, skeleton or rep counter over it. (RMF)
- **Autoplay:** no autoplay until the player is visible, and at most one autoplaying player per screen. Recommendation: no autoplay at all; the user taps play. Developer Policies III.E.4.i notes that autoplay=false limits the data shared before the user interacts. (RMF, DP)
- **Touch events:** no touch or mouseover events on the player that act on the user's behalf. (RMF)
- **App identity:** WebView embeds must identify the app through the HTTP `Referer` header, using the app ID as the domain, and must use the OS WebView. Missing referrer is the known cause of "Error 153" in Android WebViews, so verify that the library version sends it, on a real phone. (RMF; Iframely help)
- **Don't modify or block the player:** don't modify, build upon or block any part of the player (I.6). Don't block or replace YouTube ads (I.5). Don't hide YouTube attribution (F.2.c), and make YouTube clearly the source (F.2.a).
- **No downloading or caching:** don't download, cache or store YouTube audiovisual content, and don't offer offline playback (E.1.a, E.1.b). We store only the video ID.
- **No background play:** nothing may play from a player that isn't on screen (I.9). Pause on `onPause`; the library's lifecycle observer does this.
- **No separating audio and video:** don't separate or isolate the audio or video (I.7). So no "audio only" coaching mode.
- **API keys:** none needed for an embed. If a Data API key is ever used, policy D.1.d forbids embedding API credentials in open-source projects, and our repo is public. So never use the Data API from the app.
- **Privacy policy:** it must say the app uses YouTube API Services, link Google's privacy policy, and be easy to reach (III.A.2, III.A.2.b). The API ToS (section 7) requires a published privacy policy for each API client.
- **Play policy:** Device and Network Abuse bans apps that use a service "in a manner that violates its terms of service" and apps that "block or interfere with another app displaying ads". So no downloader, no background play, no ad blocking. A compliant embed is fine on Play.

### 1.3 Privacy: what the player sends

- Loading the player contacts Google (youtube.com or youtube-nocookie.com, ytimg.com for images, googlevideo.com for the stream, plus Google ad and measurement hosts). III.E.4.i says the client "collects and shares some basic user data with YouTube via the YouTube embedded player" on load.
- **youtube-nocookie.com (Privacy Enhanced Mode)** makes views not affect the user's YouTube recommendations, and ads become non-personalized. It is not a no-tracking mode. The library itself says it "isn't a way to avoid cookies". YouTube's help page even says the mode is "available only for embedded players on websites". Use it anyway (it's the better default), but don't claim it makes the feature private.
- WebView data (cookies, local storage, cache) persists in the app's data directory unless we clear it.
- **Play Data safety:** declare that, when the optional video feature is used, data such as app interactions and device identifiers may be collected by Google/YouTube. Also update `docs/privacy-policy` and the Data safety draft. This is the honest consequence of "in the app".

### 1.4 Network design: can we allow YouTube only on the player screen?

Facts:
- `URL.setURLStreamHandlerFactory` affects only `java.net.URL` (the Java stack). **WebView uses Chromium's own network stack**, so our URL handler guard does not see or block WebView traffic.
- **Network Security Config** controls trust and cleartext, not hostnames, so it never blocks a host by name. Chromium's WebView security guide says WebView "inherits certain security policies from the Android OS and the application, particularly regarding network-security-config.xml". Cleartext blocking applies to WebView when targeting API 26 and up (AppSec Labs tests), and user-installed CAs are ignored. Whether WebView honours a `pin-set` "deny-everything" trick isn't documented consistently, so **test it on a phone**. Don't rely on it either way.
- `WebViewClient.shouldInterceptRequest`: Chromium's guide says "Relying on shouldInterceptRequest to implement security controls is discouraged", because there are many edge cases where it doesn't fire. Service-worker requests go through a separate `ServiceWorkerClient`.
- **INTERNET is app-wide.** A permission declared in a feature module merges into the base manifest. The app already has it, for GitHub data.
- **Even a perfect allowlist would be a policy problem:** dropping Google's ad or measurement hosts is "blocking advertisements" (I.5) and interfering with ads (Play).

So the honest design is **containment plus consent, not filtering**:
1. The feature is **off by default** (Settings → Videos → "Allow YouTube videos").
2. **No YouTube code runs and no WebView is created** until the user turns it on and taps play on a specific video. Before that, show no thumbnail either: `i.ytimg.com` is a Google request too. Use our own placeholder with the video title the user typed (or ours).
3. **Consent sheet** the first time, and again from Settings:
   > "This plays a YouTube video inside Kinetry. To play it, your phone connects to YouTube (Google), and Google will see that you watched it and may show ads. Kinetry itself still sends nothing. [Play in app] [Open in YouTube] [Cancel]"
   Add "Don't ask again" for "Play in app" only.
4. The player lives in its **own Activity**, optionally in a separate process (`android:process=":video"`) with `WebView.setDataDirectorySuffix("video")`, so its cookies and storage are isolated. On exit, `destroy()` the WebView. Offer **"Clear YouTube data"** (`CookieManager.removeAllCookies`, `WebStorage.deleteAllData`), and auto-clear on exit by default.
5. **Harden the WebView:** `allowFileAccess=false`, `allowContentAccess=false`, `setSupportMultipleWindows(false)`, deny `onPermissionRequest` and geolocation, never allow mixed content, no JavaScript interfaces of our own. In `shouldOverrideUrlLoading`, cancel any top-level navigation away from the embed (YouTube logo, end-screen video, channel link) and instead offer "Open in YouTube" via an explicit Intent, user-initiated.
6. The rest of the app is unchanged. The Java-stack guard still blocks everything except GitHub. Document the honest scope in README and privacy policy: "Kinetry sends nothing. The optional YouTube player, if you turn it on, connects to YouTube."
7. **"Open in YouTube"** is always shown as an equal choice. It keeps Kinetry itself at zero network traffic.

### 1.5 Content: who picks the videos?

- We can't vouch for third-party videos: quality, safety cues, medical claims, ads. Videos also get removed, made private or have embedding switched off, which shows up as player errors 100, 101 or 150.
- **Linking and embedding:** playing a video through YouTube's own player, with embedding allowed by the uploader, is the licensed path. We copy nothing. Re-hosting or downloading is not allowed.
- **Recommendation, phase 1: user-added links only.** Exercise detail → "Add a YouTube link". Parse the ID locally from `youtube.com/watch?v=`, `youtu.be/`, `/shorts/` and `/embed/` URLs, store only the 11-character ID plus a label the user types, and allow backup and export. Wording: "Videos are from YouTube and not checked by Kinetry."
- **Phase 2 (optional, later): a small curated list.** A JSON of `exerciseId → videoId` from a few reputable channels (for example national health services, certified-coach channels), shipped through the same GitHub data channel as the diet data. Each pick is reviewed by the critic (correct form, no unsafe cues, no medical claims). A **weekly CI job** checks each ID with YouTube's public oEmbed endpoint, which needs no key, runs from CI and not the app, and opens an issue for dead links. Label them "Suggested video (YouTube)", not "Kinetry approved". Keep our own skeleton or animation demos as the primary form guide.

---

## 2. Sound effects

### 2.1 Sound list (fitness and yoga timer)

| Cue | Use | Suggested synthesis (sine plus envelope) | Length |
|---|---|---|---|
| `tick` | 3-2-1 countdown, last seconds of rest or hold | 880 Hz, 5 ms attack, exponential decay | 90 ms |
| `go` | start of a set, interval or hold | 1320 Hz, or a 880→1320 two-note | 220 ms |
| `rest_start` | rest begins | descending 660→440 Hz, two notes | 300 ms |
| `rest_end` | "get ready", rest over | ascending 440→660→880 Hz | 350 ms |
| `set_done` | set complete | bell: C5+E5 with partials, 400 ms decay | 500 ms |
| `side_switch` | unilateral moves, yoga sides | two quick 740 Hz blips | 250 ms |
| `rep` (optional, off by default) | camera rep counted | soft 2 kHz click, −18 dB | 20 ms |
| `pr` | personal record | arpeggio C5-E5-G5-C6 | 700 ms |
| `finish` | session complete | C-major bell chord | 1.2 s |
| `inhale` | yoga breath guide | soft singing-bowl tone, partials 1/2.76/5.4, about 528 Hz base | 1.5 s |
| `exhale` | yoga breath guide | same bowl, lower (about 396 Hz) | 1.5 s |
| `halfway` (optional) | long holds | single soft bell | 400 ms |

### 2.2 Source: synthesize them ourselves (recommended)

- A script in the repo (`tools/sounds/gen_sounds.py`, Python standard library: `wave`, `math`, `struct`) writes WAVs deterministically. They are then encoded to **OGG Vorbis**, mono, 44.1 kHz, quality around 3, with `ffmpeg`/`oggenc` in CI or once locally, peaks normalised to about −3 dBFS and similar loudness. Commit both the script and the outputs, and add a unit test that checks file count, size budget and duration.
- About 15 files at 2–8 KB each comes to **well under 80 KB**, which fits the 150 KB budget. There is no attribution or licence risk, and the sounds are reviewable and tweakable.
- Alternative with zero APK bytes: synthesize the PCM at first run and write WAVs to `cacheDir` for SoundPool. That's fine too, but the build-time approach is simpler to test and listen to.
- Third-party options, if a designer later wants richer sounds:
  - **Kenney "Interface Sounds"**: CC0, 100 files. The safest third-party pack.
  - **Freesound**: filter by licence and pick **CC0 only**. CC BY needs attribution; never CC BY-NC (the app is sold).
  - **OpenGameArt**: check each item's licence, CC0 only.
  - **Material Design sound resources**: the licence isn't shown on the page we could read (reportedly CC BY 4.0). Avoid, or verify and attribute.

### 2.3 Format and playback

- **OGG Vorbis** is safest. Opus in an Ogg container is only reliably decoded on newer Android versions, and Vorbis is universal.
- **SoundPool**: `setMaxStreams(4)`, preload when the player screen opens, `release()` on close. It has low latency for short cues.
- **AudioAttributes**: `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` (the same class as driving prompts; follows media volume), with `CONTENT_TYPE_SONIFICATION` for tones and `CONTENT_TYPE_SPEECH` for TTS. Verify the stream mapping on a real phone.
- **Audio focus**: request `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` just before a cue or a burst of cues, and abandon it after the last one ends plus about 300–500 ms of debounce, so music doesn't "pump" during a 3-2-1. On Android 8+ the system ducks the music automatically. Per the audio-focus doc, apps playing **speech content** (for example podcasts) are not auto-ducked and get a focus-loss callback instead; that is their app's business, but expect podcasts to pause rather than duck.
- **Silent mode, DND and volume:**
  - An in-app **Cue volume** slider (0–100%, applied as the SoundPool and TTS volume), plus **Sounds: On / Haptics only / Off**.
  - Add a **"Mute when phone is on silent/vibrate"** option, default on. Check `AudioManager.ringerMode`; while it is on, use haptics and visuals only. Exception: if wired or Bluetooth headphones are connected, play anyway (a clear sign the user wants audio). Make that exception a toggle.
  - DND: check `NotificationManager.currentInterruptionFilter`. Treat anything other than `INTERRUPTION_FILTER_ALL` like silent mode, unless the user opted out.
- **Haptics pairing**: tick → `EFFECT_TICK`, go → `EFFECT_HEAVY_CLICK`, set done / finish → short waveform, side switch → double click. Haptics fire even when sounds are muted.
- **Accessibility**: sound is never the only signal; every cue also has a visual (and haptic) state. Offer an optional screen flash for deaf or hard-of-hearing users. Keep the tones in the 400–1400 Hz range, audible for most people. When TalkBack is on (`AccessibilityManager.isTouchExplorationEnabled`), keep cues short and don't repeat text TalkBack already reads.

---

## 3. Spoken yoga timer (offline TTS, English + Hindi)

### 3.1 What to say and when (default "Standard" verbosity)

| Moment | English | Hindi (natural, Devanagari) |
|---|---|---|
| Pose start | "Tree pose." (or "Next: Tree pose.") | "अगला: वृक्षासन।" (use the Sanskrit pose name in Devanagari; Hindi voices read it well) |
| Duration | "Hold for 30 seconds." | "30 सेकंड तक रुकें।" |
| Halfway (holds of 30 s or more only) | "Halfway." | "आधा समय हो गया।" |
| 10 s left (holds of 20 s or more only) | "10 seconds left." | "बस 10 सेकंड और।" |
| Countdown | tones only (default), or "3, 2, 1" | "तीन, दो, एक" |
| Release | "And release." | "अब छोड़ें।" |
| Switch sides | "Switch sides." | "अब दूसरी तरफ़।" |
| Breath in / out | "Breathe in…" / "Breathe out…" | "साँस लें…" / "साँस छोड़ें…" |
| Rest | "Rest. Next up: Cobra pose." | "आराम करें। अगला: भुजंगासन।" |
| Session end | "Well done. Session complete." | "बहुत बढ़िया। सत्र पूरा हुआ।" |

Verbosity setting: **Minimal** (pose name plus tones), **Standard** (the table above), **Guided** (adds breath words). Default is Standard. Breath words are spoken for the **first 3 breath cycles** of a hold, then the breathing guide switches to the `inhale`/`exhale` tones only. Speech on every breath gets tiring and can lag the pace.

### 3.2 Avoiding overlap: one cue scheduler

- Add a single `CueScheduler` (the existing camera-cue TTS wrapper can grow into it). It owns speech, tones and haptics on **one timeline** driven by the timer clock.
- **Fixed-time cues** (countdown ticks, `go`, breath-phase tones) have priority. They play from SoundPool exactly on time.
- **Speech** is queued with `QUEUE_ADD`. Before speaking, estimate the duration: about 14 characters/s for English and about 11 for Hindi at rate 1.0, divided by the rate, or measured once by `UtteranceProgressListener` and cached per phrase. If the line wouldn't finish at least 300 ms before the next fixed-time cue, **drop it** if it's low priority (halfway, encouragement), or **shorten** it (for example "Switch sides" becomes the `side_switch` tone). Never speak during the final 3-2-1.
- Use `UtteranceProgressListener.onStart/onDone` to track the "speaking" state. Camera form cues (already in the app) count as low priority during yoga holds.
- `QUEUE_FLUSH` only on pause, skip or stop, so stale lines don't play late.
- Optional: `tts.addEarcon()`/`playEarcon()` can put a tone in the same TTS queue when strict ordering matters more than exact timing (for example a tone straight after "Switch sides").
- Breath pacing: start "Breathe in…" at the start of the inhale phase. With a 4 s inhale, the about 0.8 s phrase fits. If inhale or exhale is under 2.5 s, use tones only.

### 3.3 Voice settings

- Speech rate default **0.95** for English, **0.9** for Hindi (yoga should sound calm). Offer a slider from 0.7 to 1.3. Pitch 1.0.
- Use the existing best-installed-offline-voice selection: skip voices where `isNetworkConnectionRequired()` is true or whose features contain `KEY_FEATURE_NOT_INSTALLED`, so nothing is sent to a cloud TTS.
- **Hindi availability**: check `isLanguageAvailable(Locale("hi","IN"))` and the voices list. If the result is `LANG_MISSING_DATA` or there's no offline Hindi voice, show in Settings: "Hindi voice not installed on this phone. Using English voice." Add a button that opens the system TTS settings (`Intent("com.android.settings.TTS_SETTINGS")`, or `TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA`). Fallback order: Hindi offline voice → English offline voice → tones only. Never mix languages inside one session.
- **Phones differ**: Google's "Speech Recognition & Synthesis" engine (`com.google.android.tts`) got new voice models for all 64-bit devices in 2022 (67 languages, hi-IN samples included). Samsung phones often default to Samsung TTS, which has separate Hindi voice packs, and some budget or Chinese phones ship other engines or no Hindi. Test on at least one Samsung and one Pixel or Android One phone; add this to `docs/real-phone-tests.md`.
- A more natural voice later: **ML Kit GenAI Text-to-Speech** (alpha, hi-IN supported) works only on recent Pixel and Galaxy flagships, needs Android 11+ and the latest Google TTS app, and its docs recommend falling back to `TextToSpeech`. Watch it, but don't depend on it. Its offline behaviour after the voice download isn't documented.
- **Pre-recorded voice**: out of scope. We found no licence-clean, natural English and Hindi yoga cue set. Recording our own (owner's voice or a hired voice with a work-for-hire release) would be the only clean route, and it adds about 300–600 KB per language as an on-demand asset pack.

### 3.4 Audio routing for TTS

Use the same `AudioAttributes` and focus approach as the sounds (`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` + `CONTENT_TYPE_SPEECH`, transient may-duck). Apply the cue volume through `Engine.KEY_PARAM_VOLUME`. Silent mode, DND and headphones rules are the same as in 2.3.

---

## Sources

- YouTube RMF: https://developers.google.com/youtube/terms/required-minimum-functionality
- YouTube Developer Policies: https://developers.google.com/youtube/terms/developer-policies
- Developer Policies guide: https://developers.google.com/youtube/terms/developer-policies-guide
- YouTube API Services ToS: https://developers.google.com/youtube/terms/api-services-terms-of-service
- Player parameters: https://developers.google.com/youtube/player_parameters
- Android Player API deprecation: https://developers.google.cn/youtube/android/player/revision_history?hl=en
- android-youtube-player (MIT): https://github.com/PierfrancescoSoffritti/android-youtube-player
- Privacy Enhanced Mode: https://support.google.com/youtube/answer/171780?hl=en
- Error 153 / referrer: https://iframely.com/help/501993-you-tube-error-153-in-android-web-view
- Play Device and Network Abuse: https://support.google.com/googleplay/android-developer/answer/16559646?hl=en
- Network Security Config: https://developer.android.com/training/articles/security-config
- WebView security guide (NSC inheritance, shouldInterceptRequest caveat): https://chromium.googlesource.com/chromium/src.git/+/main/android_webview/SECURITY.md
- Cleartext flag and WebView tests: https://appsec-labs.com/understanding-the-android-cleartexttrafficpermitted-flag/
- Audio focus: https://developer.android.com/media/optimize/audio-focus
- Kenney Interface Sounds (CC0): https://kenney.nl/assets/interface-sounds
- Freesound licences: https://www.freesound.org/help/faq
- Material sound resources: https://m2.material.io/design/sound/sound-resources.html
- Android TTS reference: https://developer.android.com/reference/android/speech/tts/TextToSpeech
- Google TTS 64-bit voice upgrade: https://android-developers.googleblog.com/2022/09/listen-to-our-major-text-to-speech-upgrades-for-64-bit-devices.html
- ML Kit GenAI TTS (alpha): https://developers.google.com/ml-kit/genai/text-to-speech/android
