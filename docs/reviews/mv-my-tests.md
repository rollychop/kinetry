# Tester report: M-V (spoken yoga timer) and M-Y (form videos)

Tester pass on `wip/voice-video` @ e5039a4. Branch **`wip/voice-video-tests`** @ ec9925d (tests only, no app code changed).
CI run 51324705869: **success** (core + diet + app unit tests, debug APK, release bundle). Results are on `ci-output-wip-voice-video-tests`.
Locally, the core suite (`tools/core-test`) passes: 824 tests, 0 failures. CI ran 1,733 tests with 0 failures and 37 skipped (4 of the skips are the new bug tests).

## Added

| File | Tests | What it breaks |
|---|---|---|
| `core/.../cue/HoldVoiceBreakTest.kt` | 23 (1 bug) | Holds of 5–10 s in every detail level, EN and HI. A 5-min Guided hold. One-sided holds at 10/20/30/45 s at 0.63×–0.95×. Skipping the side-switch rest mid-line. Pausing mid-opening line and mid-halfway. Pausing inside the 3-2-1. Skipping a move mid-line. +15 s after halfway. Voice speed 0.7× and 1.3× in EN and HI across 15/20/30/60 s holds. Hindi lines on estimates, with measured lengths (3× longer) arriving mid-session. The voice lost mid-hold. A call mid-hold and mid-line. A hold followed by a strength move. Captions = lines said. The fallback chain (all 16 combinations). Rate bounds. |
| `core/.../cue/SpeechLengthsBreakTest.kt` | 8 (1 bug) | WAV: extensible fmt, streamed size 0xFFFFFFFF, truncated data, zero-length audio, RIFX/AVI, data before fmt, byte rate 0, a cut-off fmt, a chunk past the bytes read, 20k random header mutations. Cache: per-voice and per-rate keys (all 26 EN/HI speed steps distinct), a pre-engine "" key, save/load with hostile text, corrupted cache files, `missing()`. |
| `core/.../video/YouTubeLinkHostileTest.kt` | 11 (1 bug) | intent:, javascript:, vnd.youtube:, file:, content:, data:, redirect wrappers. Look-alike, punycode, IP, IPv6 and user-info hosts. Ports and empty ports. Backslash tricks. Unicode (RTL override, ideographic dot, fullwidth slash, ZWSP, combining marks, NEL, BEL). Overlong and short ids. Playlists and `t=` timestamps. The exact 2,048-character limit. The id always comes from the input and round-trips through `watchUrl`. Stored junk in `FormVideos`. Every exercise id can hold a video. |
| `app/.../ui/VoiceVideoBreakTest.kt` | 20 (1 bug) | Robolectric package manager: no browser, a browser without Custom Tabs, a Custom Tabs browser. SecurityException fallbacks. NEW_TASK on non-Activity contexts. All three ways tried in order with the referrer. A junk id starts nothing. Policy pages. Consent sheet: Don't ask again saved only on Open, not on Cancel; ask=false opens straight away. Link sheet: 7 hostile links refused with error semantics, a good link saves only the id, Remove. Voice notice: TONES/ENGLISH text, the TTS settings intent, hidden once the hold runs. |
| `app/.../data/VoiceVideoSettingsTest.kt` | 7 | Defaults (videos off, ask on). Don't ask again survives a restart and can be turned back on. Other changes keep the videos. Bad ids are never stored. A tampered or restored file is re-validated (ids, rate −999 → 70). The empty map removes the key. Rate clamp. The settings file is in cloud backup, device transfer and legacy backup, as the privacy policy says. |

## Bugs (as `@Ignore("BUG: …")`)

Each core bug test was run un-ignored once and failed as expected. The app bug test (4) can't run here (no Android SDK on this machine), so it wasn't run un-ignored; the code path is deterministic, see below.

1. **A long hold says its length in seconds** (`HoldVoiceBreakTest.longHoldsAreAnnouncedInMinutes`). A 5-min hold opens with "Tree pose. Hold for 300 seconds." (Hindi: "300 सेकंड…"), and the caption shows the same. Failed with `opening: Tree pose. Hold for 300 seconds.` Fix: from 60 s up, say minutes ("Hold for 5 minutes." / "1 minute 30 seconds"), with EN/HI plurals as strings.
2. **`WavLength.ms` crashes on a huge chunk size** (`SpeechLengthsBreakTest.aHugeChunkSizeIsNullNotACrash`). A chunk size near 2³¹ (e.g. a LIST chunk of 0x7FFFFFFF) overflows the Int offset. Failed with `StringIndexOutOfBoundsException: Range [-2147483604, …)`. In the app, `SpeechMeasurer` wraps it in `runCatching`, so it isn't a crash today, but the function's contract is "null when not a PCM WAV". Fix: keep `p` a Long, or stop when `size > head.size - p`.
3. **`youtube.com/live/<id>` links are refused** (`YouTubeLinkHostileTest.liveLinksAreAccepted`). Critique R5 listed `/live/` and `/embed/`, and past live yoga classes are shared as `/live/` links. Failed with `expected:<dQw4w9WgXcQ> but was:<null>`. The existing `YouTubeLinkTest.refusedForms` asserts the opposite, so the owner or implementer must pick one. Recommended: accept `/live/` and `/embed/` (id only).
4. **The Custom Tab sheet gives up on an unexpected exception** (`VoiceVideoBreakTest.anUnexpectedSheetFailureStillFallsBack`, Low). `FormVideoIntents.open` returns false (toast "No browser…") when the Partial Custom Tab throws anything other than ActivityNotFound, Security or IllegalState, for example an IllegalArgumentException from an OEM browser. It doesn't try the full tab or the plain link. By the code, `if (started !is ActivityNotFoundException && …) return false` makes the test fail. Fix: on any exception from a way, try the next one.

## Other findings (no test, or a test that passes and documents it)

- **The measurer's queue stalls after one failed `synthesizeToFile`** (`SpeechMeasurer.next`). When it returns ERROR, `busy = false` but `next()` isn't called again, so the session's other lines stay on estimates until the next `measure()` call. Low; it needs a Robolectric TTS shadow to test.
- `CustomTabsClient.getPackageName(context, null)` checks only the **default** browser. If the default has no Custom Tabs but Chrome is installed, the link opens in the default browser (VIEW). That respects the user's default and is correct, but the copy "Opens in Chrome or YouTube" is then wrong (UI critique #18).
- Everything else held. No line ever overlaps a tone or a countdown at any speed or language. Pause, skip and +15 s never replay a line or a tick. A call silences everything and the hold carries on after it. With the voice lost mid-hold, halfway and breath words become their tones. Hindi lines planned on estimates follow measurements that arrive mid-session. Hostile links and tampered settings never reach `watchUrl`.

## Notes

- Commit authored as Rohit <rollychop@gmail.com> only.
- The screenshot step re-runs `:app:testDebugUnitTest` before CI copies the test XMLs, which overwrites the app results, so `ci-output` holds only the screenshot-run XMLs for `app`. The main step's `BUILD SUCCESSFUL` covers the new app tests. Worth fixing in the workflow (copy the XMLs right after the first test step).
