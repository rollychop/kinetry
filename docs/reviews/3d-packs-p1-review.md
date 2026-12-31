# 3D packs P1 (automatic downloads): code review + UI/UX critique + tests

Branch `wip/3d-auto` at 6286512f (base main 3c77f625, release-21). Reviewer: independent agent, 2026-12-31.
Rohit's asks: "Make auto download this files. 3d and exercises. Maybe one hash file if hash changes download the
asset." / "Make wifi only off by default" (Data Saver waits for Wi-Fi).
Tests branch: `wip/3d-auto-tests` (914b50ca, Rohit/Rohit): `ContentSyncReviewTest` 7 tests, 5 bugs as @Ignore.

## Verdict: **FAIL** (3 must-fix, 6 should-fix). The core design is right; the fixes are small.

What holds (checked in the code and existing tests):
- One signed index is the hash file; `peek` writes nothing; only files whose SHA-256 changed and whose pack is on the
  phone are fetched (`hasAnyVersion` + `installedFile(fresh)`); each one is checked (size + SHA + zip/inner pins against
  the *new* pins) before install; `offer` commits only after all are in; any failure keeps the old index and files.
- One install lock from first download to commit; `gc` takes the same lock, so it never sees uncommitted files. A
  process death between install and commit leaves orphans that the next `gc` deletes (they are re-fetched next check:
  harmless waste).
- `gc` keeps the current light + chosen body + its muscles; keeps the other body until the chosen one is in; deletes
  nothing with no body chosen. Versioned ids (`-<sha12>`) let new and old sit side by side; pre-P1 plain ids found.
- No index is fetched while K1 is empty (`canUpdate` false, checked in `shouldCheck` and again in the worker).
- Once-a-day gate, backoff 1/2/4/8/16/24 h, interrupted check = 1 h, clock back = due, Check now 30 s gap
  (`ContentSyncStateTest` 8). KEEP unique work stops two opens racing.
- No data sent: index and 3D files use `SafeHttp.noVersion()`: User-Agent `Kinetry`, `Accept-Encoding: identity`
  (no gzip bomb), no cookies, no cache, Range only on resume; GET only, GitHub hosts only, index ≤ 512 KB, 200 only.
- Cancellation re-thrown; a stopped check is retried by WorkManager and the throttle treats it as interrupted.
- Battery: no periodic job; one cheap pass per ON_START (settings read, WorkInfo query, installed.json, dir list);
  automatic runs need battery-not-low and storage-not-low.
- Wi-Fi only default **off**; Data Saver (`restrictBackgroundStatus == ENABLED`) → UNMETERED; "Use mobile data this
  time" → CONNECTED. Settings writes the switches only when they change.
- 30 MB/day budget: sane (body + light + muscles ≈ 2.4–2.6 MB; ~10 full sets). Taps aren't counted.
- Size gate (implementer's CI numbers): APK +40,544 / AAB −111 vs release-21: PASS. AAB is ~84 KB under the 3 MB cap
  over release-6, so the next app step must shrink something first.
- Core 1424/0 (56 skipped, no local packs) on 6286512f, run here.

## Flagged calls (judged)
- **Old Wi-Fi choice not carried over: agree.** Release-17..21 wrote `wifi_only=true` on every save, so a stored true
  isn't a choice (plan §6.3); only test phones ran those builds. Tell Rohit in the release line: "Wi-Fi only is now off;
  turn it on in Settings → 3D view."
- **Delete resets the chosen body: agree.** Without it the next app open re-downloads ~2.4 MB and Delete means nothing.
  The next 3D open asks again (one tap). Nit: say it on the "3D files deleted." line ("…they download again when you
  next open 3D").
- **D2 (first body only after the first 3D open + Get 3D): agree as the safer default for Rohit to confirm.** Plan §6.5
  said picking starts the download with no separate tap; here the body is preselected and the one tap is Get 3D with
  the size, so it is still one tap. Note: a pre-P1 test phone that chose a body and later deleted its files (old Delete
  didn't clear the body) will auto-download on the first P1 open. Test phones only: acceptable, mention it.

## Code: must-fix
- **C-B1 Turning Automatic 3D downloads off doesn't stop what it queued.** `Human3dWorker` never reads
  `autoDownload`, and the switch cancels nothing, so a body/muscles job that waits for Wi-Fi or battery runs later
  (plan §6.3: "no automatic connection at all"). `ContentSyncWorker` does check it. Fix: in `Human3dWorker`, return
  success without a request when `KEY_AUTO` and auto is off; and cancel pending `auto` work when the switch goes off.
  Test: `anAutomaticDownloadQueuedBeforeAutoWasTurnedOffMakesNoRequest` (@Ignore).

## Code: should-fix
- **C-S1 Changed Wi-Fi only doesn't reach queued work.** `ensureAuto` uses KEEP and returns while pending, so a job
  queued UNMETERED keeps waiting (card keeps saying "waits for Wi-Fi") after the user turns Wi-Fi only off, on every
  later open too. Fix: in `ensureAuto`, if the pending job's network type differs from what `constraints(...)` gives
  now, re-enqueue with REPLACE (also call it from the Settings switch). Test:
  `turningWifiOnlyOffLetsAQueuedAutomaticDownloadUseAnyNetwork` (@Ignore).
- **C-S2 Wrong wait reason when the battery holds an automatic job.** `progressOf` knows only storage/network: a
  muscles (or auto body) job held by battery-not-low reads "waits for a connection" on a working connection, or "waits
  for Wi-Fi" while on Wi-Fi. Fix: add a battery-low check like `storageLow` (a `BATTERY` wait with its own line, EN+HI),
  or drop battery-not-low for the muscles that follow a Get 3D tap.
- **C-S3 Delete doesn't cancel `content-sync`, and `check` ignores `removals`.** `remove()` cancels only the body and
  muscles work. Mutex FIFO makes the window tiny (Delete must finish between `changed` and the lock), but if hit, files
  come back after Delete and `gc` (body null) never removes them. Fix: `cancelUniqueWork(ContentSync.WORK)` in
  `remove()` and a `removals` check inside the lock in `check`. (Not reachable today: K1 empty.)
- **C-S4 A view loading during gc.** `load()` resolves the file under the old pins without the lock; if `gc` deletes it
  between resolve and open, the FileNotFound is treated as a bad pack and `discard` removes every version (the new one
  too). Narrow (sync runs on ON_START while a restored detail screen loads). Fix: on a missing file, re-read pins and
  retry once before `onPackFailed`; or take the lock while opening.

## Code: nits
- `Peek.Refused` "seq" is matched by string prefix, so a signed index that fails parse with `seq 0` counts as Same
  (no backoff). Use a typed refusal.
- Auto `Human3dWorker` spends the full size on every retry attempt and retries ignore the budget (up to 10 × 1.4 MB);
  the cap is soft. Fine as an upper bound; check the budget per attempt if it matters.
- `src.dataSaverOn()` is a binder call on every recomposition of the header; read it once per state change.
- Body switched twice quickly in Settings: the first download isn't cancelled (wasted ~1.3 MB, then gc'd).
- Check now with auto on also calls `ensureAuto(manual = true)`: fine, but say so in its KDoc.

## UI/UX: must-fix
- **U-B1 "Checking…" never goes away.** `checking` is set on the tap and never reset; `lastChecked()` is re-read only
  when the body download's progress changes. After any Check now, Settings shows "Checking…" until you leave. Fix:
  observe the `content-sync` WorkInfo (or a flow on `BodyPackSource`) and clear it on finish/fail, showing "Last
  checked …" or "Couldn't check. Try again later." Test: `checkNowShowsCheckingOnlyUntilTheCheckEnds` (@Ignore).
- **U-B2 Check now shows while this build can't check.** K1 is empty, so no index is ever fetched, yet Settings shows
  Check now (a dead button that then shows "Checking…" forever) and "Kinetry checks GitHub … once a day". Fix: add
  `canUpdate` to `BodyPackSource`; hide Check now and the once-a-day line while false (keep the privacy line, which only
  over-states). Test: `noCheckNowWhileThisBuildCannotCheck` (@Ignore; assumes no key).

## UI/UX: should-fix
- **U-S1 Cancel on an automatic wait is undone silently** at the next app open (`ensureAuto` re-queues a CANCELLED
  job). Either treat a user Cancel like a failed check (wait for Get 3D / Try again) or rename it "Not now" and say it
  will try again later. Test: `cancelOnTheCardHoldsUntilATap` (@Ignore; written for the first option).
- **U-S2 "The body you have stays until the new one is in"** (Settings body switch) is true for files only: the 3D card
  then shows the waiting/progress card for the new body, not the old body. Either keep showing the old body until the
  new one is in, or reword: "This body downloads by itself. Your other body's files are deleted once it's in."
- **U-S3 Sizes disagree.** First open says Get 3D (2.4 MB) (body + light + muscles); the waiting card right after says
  "Female body, 1.4 MB, waits for Wi-Fi…". Show the same total, or "1.4 MB, then 1 MB for muscles".

## UI/UX: nits
- First-open text still says "One download, then it works offline." next to "…update by themselves". Suggest: "Works
  offline once it's downloaded."
- Muscles card in auto mode still shows "Download (size)" while nothing is fetching (known; fine as retry, but label
  it "Try again" after a failure).
- Screens checked (screens/3d-auto): EN/HI/big text/dark all fit; switches read correctly (auto on, Wi-Fi only off);
  Data Saver line clear in big text; Hindi strings read naturally (196/196 keys).

## Privacy / Data safety text
Accurate: GitHub hosts only, IP + file name, plain `Kinetry` UA with no version, nothing uploaded, auto off = no
automatic connection (true once C-B1 is fixed; today a queued job can still run), Wi-Fi only / Data Saver wait. Two
small points: "Nothing large downloads until you first open a 3D view and pick a body" → "…and tap Get 3D"; the
once-a-day check doesn't run until the key is added (over-statement only, fine for a policy). Food downloads still
send `Kinetry/<version>`; the policy's food section doesn't claim otherwise.

## Tests
- `wip/3d-auto-tests` 914b50ca (from 6286512f), file
  `feature/human3d/src/test/kotlin/app/klabs/kinetry/human3d/ContentSyncReviewTest.kt`:
  - @Ignore (real bugs): C-B1, C-S1, U-S1, U-B1, U-B2.
  - Guards (pass): a tap under Data Saver waits for Wi-Fi with no battery hold and "mobile data once" runs on any
    network; no body chosen → nothing queued, gc no-op, no request.
- Proof: probe commit 98023a3a (same tests without @Ignore), CI Debug build 52886776280: 97 tests, exactly these 5
  failed, each at its asserted line; the 2 guards passed. 914b50ca adds the @Ignore: CI Debug build 52887619771 green (attempt 2; attempt 1 hit the Robolectric jar download flake in HealthConnectRc2Test).
- Not covered (plan's P1 test list): race of two app opens through WorkManager, process kill mid-install, cancel during
  install at the WorkManager level, real-phone checks 85–90 (90 waits for the key).

## Fix round 1 (2026-12-31, `wip/3d-auto` head 81a195ca + docs; merged origin/wip/3d-auto-tests 914b50ca as 74c8736d)

All 7 review tests un-ignored and passing; 13 new tests (ContentSyncFixRound1Test) + 2 added to ContentSyncTest / Human3dPacksTest. CI Debug build 52892733847 green on 81a195ca (first attempt): ContentSyncReviewTest 7/0, ContentSyncFixRound1Test 13/0, ContentSyncTest 18/0 (0 skipped, packs present), Human3dPacksTest 7/0, AutoDownloadSettingsTest 4/0. Size gate: APK +44,400 / AAB +10,218 B over release-21 (AAB +2,926,077 over release-6: ~74 KB left of the 3 MB cap).

### Must-fix
| # | Fix | Test |
|---|---|---|
| C-B1 | Automatic work carries tag `h3d-auto`. `Human3dPacks.applyToQueued` (run by every `ensureAuto`, and by the new `applySwitches` that Settings calls after saving either switch) cancels queued or running automatic body/muscles work when Automatic 3D downloads is off; `applySwitches(off)` also cancels `content-sync`. `Human3dWorker` with `KEY_AUTO` returns failure `"off"` (card shows IDLE) with no request when auto is off or the user cancelled it. Taps are untouched. | review `anAutomaticDownloadQueuedBeforeAutoWasTurnedOffMakesNoRequest`; `turningAutomaticDownloadsOffCancelsQueuedAutomaticWorkButNotATap`, `aCancelledAutomaticDownloadThatStillRunsMakesNoRequestButATapDoes` |
| U-B1 | `BodyPackSource.checkNow()` is now `suspend` and returns `CheckResult` (OK / FAILED / WAITING / NOT_RUN): `ContentSync.checkNowAndWait` queues the manual check and waits for its WorkInfo (≤ 30 s, then WAITING). Settings shows "Checking…" only while it runs, then "Last checked …", "Couldn't check. Try again later." or "The check runs when you're online / on Wi-Fi." | review `checkNowShowsCheckingOnlyUntilTheCheckEnds`; `aFailedCheckSaysSoAndCheckingEnds`, `aCheckThatWaitsForWifiSaysSo` |
| U-B2 | `BodyPackSource.canCheck()` (= `ContentIndexStore.canUpdate`; false today, K1 empty). Check now and the once-a-day line show only when auto is on and `canCheck()`; the privacy line stays. Screens 88c (with key) and 88d (today, no key). | review `noCheckNowWhileThisBuildCannotCheck`; `automaticDownloadsOffHideCheckNow` |

### Should-fix
| # | Fix | Test |
|---|---|---|
| C-S1 | `applyToQueued`: an ENQUEUED download whose network type differs from what Wi-Fi only / Data Saver ask for now is queued again with REPLACE (same body, kind, auto flag). Automatic work follows both ways; a tapped download is only let go sooner (its "Use mobile data this time" stays). Reached on every app open and at once from the Settings switch. | review `turningWifiOnlyOffLetsAQueuedAutomaticDownloadUseAnyNetwork`; `wifiOnlyTurnedOnMakesAQueuedAutomaticDownloadWaitForWifi`, `aTappedDownloadIsOnlyEverLetGoSooner` |
| C-S2 | New `H3dWait.BATTERY`: a queued job with battery-not-low while the battery is low (WorkManager's rule: ≤ 15 %, status known; `Human3dPacks.batteryLow`, replaceable in tests) reads "…waits until your battery isn't low." on the 3D card, Settings and the muscles card (EN+HI). Order: space, battery, Wi-Fi, connection. Screen 82d. | `anAutomaticDownloadHeldByALowBatterySaysSo`, `theCardsSayTheBatteryWait` |
| C-S3 | `remove()` cancels body, muscles and `content-sync`; `ContentSync.check` records `removals()` at its start and returns `Failed("removed")` under the install lock (before the first file and before each one) if a Delete came in between: nothing installed, nothing committed. | `ContentSyncTest.aDeleteDuringACheckInstallsNothing`, `deleteAlsoCancelsTheIndexCheck` |
| C-S4 | `load`/`loadMuscles`: an IOException after a resolved file vanished is `Gone`, and the load resolves again once (new pins, new file) instead of reaching `onPackFailed`/discard. Test hook `beforeOpen`. | `Human3dPacksTest.aLoadWhoseFileIsReplacedMeanwhileLoadsTheNewOne` |
| U-S1 | Card Cancel (body or muscles) writes a hold to `noBackupFilesDir/human3d/held`; `ensureAuto(manual = false)` and the auto worker leave held kinds alone across app opens. Any tap clears it (Get 3D / Try again / Download / muscles Download / Check now = `ensureAuto(manual = true)`); Delete clears all holds (and its own cancel sets none). | review `cancelOnTheCardHoldsUntilATap`; `cancelledMusclesWaitForATapAndDeleteClearsEveryHold` |
| U-S2 | Settings body switch line: "This body downloads by itself. Your other body's files are deleted once it's in." (EN+HI); real-phone 89 reworded. | `theBodySwitchDoesNotPromiseTheOldBodyStays` |
| U-S3 | Setup card note names both sizes: "The body (1.4 MB), then its muscle view (0.98 MB), download now and update by themselves…"; Get 3D keeps the total (2.4 MB); the waiting card's 1.4 MB now matches the note. | `theSetupCardNamesTheBodySizeTheWaitingCardThenShows` |

### Nits done
- "Works offline once it's downloaded." (setup text, EN+HI); "3D files deleted. They download again when you next open 3D."; privacy policy "…pick a body and tap Get 3D", plus battery wait, auto off cancels queued work, Cancel holds; real-phone 89b (switches reach queued work, Cancel holds, battery line, no Check now without a key).

### Not done (nits, in TODO)
- Typed `Peek.Refused` for seq; per-attempt budget check on auto retries; `dataSaverOn()` read once per state change; cancel the first download on a quick double body switch; muscles card label "Try again" after a failure.

### Screens (screens/3d-auto, from CI ci-screens-wip-3d-auto, each looked at)
81 light/big/hindi (sizes note), 81b, 82d light/big/hindi (battery), 84, 88 light/dark/big/hindi, 88c with key, 88d no key, 89. All fit; big text and Hindi wrap cleanly.

## Recheck 1 (2026-12-31, independent; `wip/3d-auto` head faa2219c, diff 6286512f..faa2219c): **PASS**
- **Review tests fail on the old code:** probe run 52886776280 (98023a3a = 6286512f + review tests without @Ignore): 97 tests, exactly the 5 bug tests failed (C-B1, C-S1, U-S1, U-B1, U-B2), guards passed. On the branch the review file differs from the probe only by the fake's new API (`canCheck() = true`, `suspend checkNow(): CheckResult`); no assertion changed. The 13 ContentSyncFixRound1Test tests call APIs the old code doesn't have (`applySwitches`, `CheckResult`, `H3dWait.BATTERY`, `held`, `TAG_AUTO`), so they can't pass there.
- **C-B1:** `applyToQueued` cancels any unfinished `h3d-auto` body/muscles work when auto is off, and runs from every `ensureAuto` and from Settings `applySwitches` (saved first, then applied); `applySwitches(off)` also cancels `content-sync`. The auto worker reads the setting and the hold before any request (`off` → IDLE on the card). Taps untouched. OK.
- **C-S1:** ENQUEUED job with a different network type is re-queued (REPLACE, same body/kind/auto); taps only move to CONNECTED, so "Use mobile data this time" is never undone. OK.
- **C-S2:** `batteryLow` matches WorkManager's rule (≤ 15 %, status known); BATTERY only for an ENQUEUED job with battery-not-low; order space > battery > Wi-Fi > connection; EN+HI lines on the 3D card, Settings and muscles card. OK.
- **C-S3:** `remove()` cancels body, muscles and `content-sync`; `check` compares `removals()` under the install lock before the first and each file: nothing installed or committed after a Delete. OK.
- **C-S4:** `opening` turns an IOException after a resolved file vanished into `Gone`; `load`/`loadMuscles` resolve once more; a real bad pack still reaches `onPackFailed`. OK.
- **U-B1:** Check now is `suspend` → `CheckResult`; waits ≤ 30 s on the work id; "Checking…" clears to Last checked / Couldn't check / waits line; no double tap while running. OK.
- **U-B2:** Check now + once-a-day line only when auto is on and `canCheck()` (false while K1 is empty). OK.
- **U-S1/U-S2/U-S3:** hold file (noBackup) set by Cancel, cleared by any tap and by Delete; body-switch text no longer promises the old body stays; setup note names 1.4 MB body + 0.98 MB muscles, Get 3D keeps 2.4 MB. OK.
- **Screens looked at:** 81 (light, Hindi), 82d battery, 88c big text (Check now with key), 88d (no key: no Check now, privacy line stays). Fit, read well; Hindi natural.
- **CI:** Debug 52892733847 green on 81a195ca (faa2219c is docs only). Core 1424/0 (56 skipped, no local packs) on the integration merge.
- **Commits:** all Rohit/Rohit, no attribution lines.
- **New nits (TODO):** the `storageLow` KDoc now sits above `batteryLow` (orphaned doc; move it back); `applyToQueued` KDoc ends "Running work keeps going" but auto-off also cancels running automatic work (the fix table says so; reword the KDoc).
