# In-app updates: research and recommended design

Date: 2026-12-23. Scope: the owner's ask, "in app update with great ui ux we try user to always use latest version. After 14days of update i want compulsory update or 7 days pass through our pipeline as well". Kinetry constraints: offline-first, the app itself sends nothing out (download-only INTERNET, Network Security Config with a dead CA plus a URL handler guard that allows only GitHub hosts), sold on Play, signed APKs on GitHub Releases, public repo, small download.

## Short version (recommended design)

1. **Play builds:** use the Play In-App Updates library (`com.google.android.play:app-update` and `app-update-ktx` **2.1.0**, the latest). Show a soft **flexible** prompt early. Switch to a forced **immediate** flow after N days, where **N defaults to 14** (a build constant). The pipeline overrides N per release through **`inAppUpdatePriority`**: 0 = default (14 days), 1 = never force, 2 = 14 days, 3 = 7 days, 4 = 3 days, 5 = now.
2. **Day counting:** use the larger of Play's `clientVersionStalenessDays` and a **locally stored "first seen" date**. The local date keeps weekly releases from resetting the clock (see 4.3).
3. **Never interrupt a session.** Don't prompt, restart or force during a workout, camera coach, yoga timer, or diet photo/edit flow. Check only at cold start and when the user returns to Home with nothing in progress. Flush drafts before any flow that restarts the app.
4. **Block only when one tap can fix it.** If the device is offline, Play is missing or can't be reached, or Play says an immediate update isn't allowed right now (low storage, battery), show the forced screen with a **"Continue for now"** option. Never lock users out of their own on-device data.
5. **GitHub and debug builds:** detect the installer at runtime. Hide all Play update UI when the app wasn't installed by `com.android.vending`. GitHub APKs get **no automatic network call**: Settings → About offers a manual **"Check for updates on GitHub"** button, or the check piggybacks on a data-pack manifest download the user already started. Never force. Never download or install APKs. Debug builds show nothing, apart from a dev-only update simulator.
6. **Privacy:** the library talks to the Play Store app over **IPC (AIDL bind)**. The Play Store process does the network work, so Kinetry's process opens no sockets and the NSC is untouched. Google says the Play Store collects device metadata, app version and installed modules to answer an update check. Disclose that in the privacy policy (wording in section 7).
7. **Room migrations:** a forced update with a broken migration would destroy user data at scale. Add `MigrationTestHelper` tests for every schema version to CI before shipping forced updates, and never use destructive fallback.

---

## 1. The library

| Item | Value | Source |
|---|---|---|
| Artifacts | `com.google.android.play:app-update:2.1.0`, `com.google.android.play:app-update-ktx:2.1.0` (Google Maven) | developer.android.com/guide/playcore, /in-app-updates/kotlin-java |
| Latest version | 2.1.0 (May 2023). Required for apps targeting Android 14+. Adds the Activity Result API `startUpdateFlowForResult`. 2.0.1 added `getFailedUpdatePreconditions()`. | release notes |
| Transitive deps | `play-services-basement:18.1.0`, `play-services-tasks:18.0.2`, `com.google.android.play:core-common:2.0.3` | mvnrepository |
| Size | The app-update AAR is 196 KB as an archive. After R8 the added dex should be small (est. a few hundred KB at most, including basement/tasks if Kinetry doesn't already pull them in). **Measure** with APK Analyzer or `bundletool get-size total` before and after. | mvnrepository; estimate |
| Device support | Android 5.0+ phones, tablets, ChromeOS. Not with `.obb` expansion files. Kinetry's minSdk 28 is fine. | /in-app-updates |
| Licence | **Play Core Software Development Kit Terms of Service** (last modified 24 Sep 2020), plus the Google APIs ToS. Proprietary, free to use: you may copy and distribute the "Redistributable Code" **solely as part of your API client** (your app), and you may not modify or create derivative works. Nothing restricts commercial use. ScanCode classifies it as "Proprietary Free" (`LicenseRef-scancode-google-playcore-sdk-tos-2020`). It is **not open source**, so list it as such in the in-app licences screen. | /guide/playcore (ToS text); scancode-licensedb |

Kotlin API (ktx): `suspend AppUpdateManager.requestAppUpdateInfo()`, `requestUpdateFlow(): Flow<AppUpdateResult>`, `suspend requestCompleteUpdate()`, plus properties `AppUpdateInfo.clientVersionStalenessDays: Int?`, `updatePriority`, `isFlexibleUpdateAllowed`, `isImmediateUpdateAllowed`, `bytesDownloaded`, `totalBytesToDownload`, and `InstallState.installErrorCode`.

## 2. Flexible vs immediate

| | Flexible | Immediate |
|---|---|---|
| UI | Play shows a small consent dialog. The download runs in the background while the user keeps using the app. | Full-screen Play UI. Play installs and restarts the app. |
| Progress | `InstallStateUpdatedListener` reports DOWNLOADING with `bytesDownloaded`/`totalBytesToDownload`, then DOWNLOADED | Play shows it |
| Finish | The app must call `completeUpdate()`. In the foreground, Play shows a full-screen restart UI. **In the background, it installs silently.** | Automatic |
| Resume | On `onResume`, if `installStatus == DOWNLOADED`, show "Restart to finish" again, so the stored download isn't left taking up space | On `onResume`, if `updateAvailability == DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS`, call `startUpdateFlowForResult(IMMEDIATE)` again |
| Results | `RESULT_OK`, `RESULT_CANCELED`, `ActivityResult.RESULT_IN_APP_UPDATE_FAILED` | Same. The user can still back out of Play's screen (RESULT_CANCELED), so a truly "compulsory" flow needs our own blocking screen around it. |

Other rules:
- Each `AppUpdateInfo` can start a flow only **once**. To retry, request a fresh info.
- `AppUpdateOptions.newBuilder(type).setAllowAssetPackDeletion(false)` is the default. Keep it false: Kinetry downloads its model and food DB itself, not as Play asset packs.
- Google's own advice is to request updates "sparingly", and immediate ones for changes critical to core functionality (kotlin-java guide).

## 3. Signals Play gives us

- **`clientVersionStalenessDays(): Int?`**: days since **the Play Store app on this device learned about the update**. It is device-relative: with a staged rollout, each device's clock starts when it becomes eligible, which is fair. It is `null` when no update exists or Play has no info. Treat null as 0.
- **`updatePriority(): Int`** (0–5, default 0): set **only via the Play Developer API**, field `inAppUpdatePriority` in `Edits.tracks.releases`. It is set **only when the release is created and can't be changed later**. The docs mention only the API for setting it. We found no Play Console UI field, but that's unconfirmed, so treat manual uploads as priority 0. It isn't supported on internal app sharing. The returned priority "takes into account the `inAppUpdatePriority` for all app version codes between the installed version and latest available version, irrespective of the release track". Google's example: v2 on the internal track with priority 5 gives production users updating from v1 to v3 priority 5. So **never put a high priority on test-track releases by accident.**
- **`getFailedUpdatePreconditions(options): Set<Int>`**: why a flow can't start. Values: `CANNOT_DISPLAY` (1, e.g. app in background), `NEED_STORE_TO_PROCEED` (2, update only possible inside the Play Store), `INSUFFICIENT_STORAGE` (3), `DEVICE_STATUS` (4, e.g. low battery), `APP_VERSION_FRESH` (5, recently updated).
- **`InstallErrorCode`**: `ERROR_API_NOT_AVAILABLE` (-3), `ERROR_INSTALL_UNAVAILABLE` (-5), `ERROR_INSTALL_NOT_ALLOWED` (-6, "low battery, low disk space"), `ERROR_DOWNLOAD_NOT_PRESENT` (-7), `ERROR_INSTALL_IN_PROGRESS` (-8), `ERROR_PLAY_STORE_NOT_FOUND` (-9), `ERROR_APP_NOT_OWNED` (-10, not acquired from Play), `ERROR_INTERNAL_ERROR` (-100).

## 4. "Soft early, forced after N days": the policy

### 4.1 Staleness vs priority: use both

- **Staleness alone** can't be configured per release, because the N days is compiled into the *old* app the user already has.
- **Priority alone** has no notion of time, and it's sticky and immutable.
- **Recommended:** priority picks the *policy* (how many days), and staleness plus the local first-seen date measures *time*. The mapping lives in the installed app, in a pure Kotlin `UpdatePolicy`, so it's unit-testable.

| `inAppUpdatePriority` | Meaning | Soft card from | Countdown from | Forced at |
|---|---|---|---|---|
| 0 (default, also any manual Play Console upload) | Default policy | day 3 | day N−3 | **N = `BuildConfig.UPDATE_FORCE_AFTER_DAYS` (14)** |
| 1 | Cosmetic release, never force | day 3 | none | never |
| 2 | Force after 14 days | day 3 | day 11 | day 14 |
| 3 | Force after 7 days | day 2 | day 4 | day 7 |
| 4 | Force after 3 days | day 0 | day 1 | day 3 |
| 5 | Critical/security, force now | n/a | n/a | next safe moment (still never mid-session) |

Useful property: a release uploaded by hand in Play Console gets priority 0, so it automatically uses the 14-day default. The owner needs the API path only for 7 days, never, or now.

Keep the mapping stable across versions, because old installs keep the old mapping. Document it in `docs/release-checklist.md`.

### 4.2 Pipeline: how the day count gets set

Kinetry's CI today publishes only to GitHub Releases. Play publishing is the owner's step. When Play upload is automated:

- **GitHub Actions:** `r0adkll/upload-google-play@v1` with input `inAppUpdatePriority: ${{ steps.policy.outputs.priority }}` ("All newly added APKs in the release will be considered at this priority", default 0).
- **Gradle Play Publisher:** `play { updatePriority.set(3) }` or CLI `--update-priority=3`. GPP docs: "sets the update priority for a new release". Its `promoteArtifact` docs don't mention priority, so verify before relying on promotion.
- **fastlane supply:** `in_app_update_priority` (0–5), env `SUPPLY_IN_APP_UPDATE_PRIORITY`.
- **Raw API:** `edits.tracks.update` with `{"releases":[{"versionCodes":["88"],"inAppUpdatePriority":3,"status":"completed"}]}`.
- **Make it reviewable:** keep a one-line file in the repo, e.g. `release/update-policy.properties` with `forceAfterDays=14` (allowed: 14 | 7 | 3 | never | now). The release workflow maps it to the priority. Also add a `workflow_dispatch` choice input that overrides it. Print the chosen policy in the release notes. Set the priority only on the release that goes to production, never on internal or closed tracks unless meant (it's sticky across tracks).
- **Default N:** set it from the Gradle property `kinetry.update.forceAfterDays=14` into `BuildConfig.UPDATE_FORCE_AFTER_DAYS`.

### 4.3 Why also a local "first seen" date

The docs define staleness as days since Play on the device "learned about an update". They don't say whether shipping a newer version resets the count. With weekly releases, it might never reach 14. **Unverified, so test it on the internal testing track.** To be safe:
- When the app first sees `UPDATE_AVAILABLE` (any version > installed), store `firstSeenAtEpochDay` and `firstSeenVersionCode` in DataStore. Clear them after a successful update (installed versionCode ≥ that code).
- Use `effectiveDays = max(stalenessDays ?: 0, today − firstSeenAtEpochDay)`.
- If the user changes the clock, the worst case is they delay their own update. Clamp negative values to 0.

### 4.4 Optional backstop with no code

Play Console's **"Prompt users to update"** recovery tool targets old version codes (by country or Android version) with a full-screen, **dismissible** prompt shown on every cold start. It needs App Bundle and Play App Signing, and is also available as the `apprecovery` API. Keep it for emergencies, such as a broken version that predates in-app updates. It isn't a substitute for the in-app flow.

## 5. Which builds get what

| Build | Detection | Behaviour |
|---|---|---|
| Play install | `installingPackageName == "com.android.vending"` (API 30+: `packageManager.getInstallSourceInfo(pkg).installingPackageName`; API 28–29: deprecated `getInstallerPackageName(pkg)`) **and** Play returns a usable info | Full flow from section 4 |
| Play-signed but sideloaded / not owned | Installer isn't Play, or `ERROR_APP_NOT_OWNED` / `ERROR_PLAY_STORE_NOT_FOUND` / `ERROR_API_NOT_AVAILABLE` / `UPDATE_NOT_AVAILABLE` | Hide everything, silently. Log locally only. |
| GitHub release APK (own signing key; can never update a Play install or vice versa) | Installer isn't Play | No automatic checks. Manual GitHub check (below). Never forced. |
| Debug (`BuildConfig.DEBUG`) | Build flag | Nothing, except Settings → Developer → "Update simulator" backed by `FakeAppUpdateManager`. It's also used for README screenshots in CI. |

Code shape: one `AppUpdater` interface with three implementations, `PlayAppUpdater` (real `AppUpdateManager`), `FakeAppUpdater` (debug/tests), and `NoOpAppUpdater`, picked at startup. A `distribution` product flavour (`play` with the library, `github` without it) is a cleaner alternative, since the GitHub APK would then carry no Google SDK at all. But it doubles CI variants and renames tasks. Start with the runtime choice and revisit if size or purity matters.

### GitHub "new version" check: privacy trade-off

- An automatic check would be a new outbound call from Kinetry's own process. GitHub would see the IP address, User-Agent and timing. The 60/hour unauthenticated REST limit per IP is fine, but the call still erodes "the app itself sends nothing out".
- **Recommendation:** no automatic call.
  - (a) Settings → About → **"Check for updates on GitHub"**, a manual tap with a one-line note that it contacts github.com.
  - (b) If the user is *already* downloading a data pack from GitHub, add `latestReleaseTag`/`latestVersionCode` to that manifest JSON, so the check costs no extra request.
- Endpoint: have CI attach a tiny `version.json` asset to every `release-N` and fetch `https://github.com/rollychop/kinetry/releases/latest/download/version.json`. `latest` means "the most recent non-prerelease, non-draft release", so the debug prereleases are skipped automatically. This avoids the API rate limit. The download redirects to GitHub's asset CDN host, so confirm that host is already in the NSC/URL allowlist used for data packs.
- On a hit, show a Settings row: "A newer version is on GitHub", with "Open release page" opening the browser via `ACTION_VIEW` (a GitHub host, which the URL guard already allows).
- **Never** download or install the APK in-app. That would need `REQUEST_INSTALL_PACKAGES`, and Play policy says a Play app "may not modify, replace, or update itself using any method other than Google Play's update mechanism" and "may not download executable code ... from a source other than Google Play". The Play-installed path never shows this row anyway.

## 6. Network, NSC and permissions

- **How it talks:** Play Core binds to the Play Store's update service over **AIDL IPC**. microG's reimplementation shows the protocol: the intent action `com.google.android.play.core.install.BIND_UPDATE_SERVICE` and the interface `com.google.android.play.core.appupdate.protocol.IAppUpdateService`. The Play Store process does the checking and downloading. Kinetry's process opens **no sockets**, so INTERNET isn't needed for this, and the NSC (which governs only our own process's TLS) isn't involved.
- **To verify in the implementation PR:**
  1. Read the merged manifest (`app/build/intermediates/merged_manifests/...`) and record every element the library adds: an activity from core-common, any `<queries>` for the Play Store package, metadata. **Expect no new permissions.** Extend the existing CI manifest/permission check to fail on unexpected ones.
  2. On a real phone, watch Kinetry's UID with a per-app traffic monitor (e.g. PCAPdroid in its no-root VPN mode) during a check. It should show zero connections from Kinetry.
- **Opening the Play listing** (fallback for `NEED_STORE_TO_PROCEED`): `Intent(ACTION_VIEW, "market://details?id=$pkg").setPackage("com.android.vending")`. This is an app intent, not a web fetch. The URL handler guard (GitHub-only) needs a narrow, explicit exception for this one intent.
- **Metered networks:** to avoid starting the soft download on mobile data, use `ConnectivityManager.isActiveNetworkMetered()`, which needs `ACCESS_NETWORK_STATE`, a normal install-time permission with no prompt. If Kinetry lacks it and we don't want it, skip the metered logic: Play's own dialog and settings still apply.

## 7. Data safety and privacy policy

- Google's in-app updates page says that to determine whether an update is available and its expected size, the library's flow collects **device metadata, application version, and the list of installed modules and asset packs**. That data is encrypted, not transferred to third parties, and deleted after a fixed retention period. Google adds: "You are solely responsible for how you answer Google Play's data safety form."
- Play's definition: "'Collect' means transmitting data from your app off a user's device." Here the Play Store app transmits, for Play's own update service, and Kinetry never accesses the data. That is arguably like the billing exemption ("Google Play's billing system ... if the app never accesses that data"), but no Play page states an exemption for Play Core. **This is the owner's call.** Recommended either way: add a line to the privacy policy and the in-app privacy screen.
  - EN: "If you installed Kinetry from Google Play, the app asks the Google Play Store app on your phone whether a newer version exists. To answer, Google Play may use your app version and basic device info under Google's privacy policy. Kinetry itself sends nothing."
  - HI: "अगर आपने Kinetry Google Play से इंस्टॉल किया है, तो ऐप आपके फ़ोन के Google Play Store ऐप से पूछता है कि कोई नया वर्ज़न है या नहीं। जवाब देने के लिए Google Play, Google की प्राइवेसी पॉलिसी के तहत आपके ऐप का वर्ज़न और फ़ोन की बुनियादी जानकारी इस्तेमाल कर सकता है। Kinetry ख़ुद कुछ नहीं भेजता।"
- The GitHub manual check sends nothing to Kinetry's developer, but the GitHub host sees an IP address. Mention it next to the button (copy in section 10).

## 8. Edge cases

| Case | Handling |
|---|---|
| **User mid-session** (workout player, camera coach, yoga timer, rest timer in a foreground service, diet camera or unsaved edit) | A single `ActiveSessionGuard: StateFlow<Boolean>` set by those features. While true: no card, no snackbar, no `completeUpdate()`, no forced screen. A flexible download already running may continue. The forced check reruns when the session ends and the user lands on Home, **not** on the post-workout summary. |
| **Data loss on restart** | Both immediate and `completeUpdate()` restart the process. Before starting either: persist the diet draft or in-progress forms (save drafts on change), commit Room writes, cancel nothing mid-write. Silent background install (`completeUpdate()` while backgrounded) only when the guard is false **and** no foreground service is running. |
| **Schema change in the update** | Room `MigrationTestHelper` test per version in CI. No `fallbackToDestructiveMigration`. A forced update amplifies any migration bug to every user within N days. |
| **Offline / Play unreachable / Play disabled** | `requestAppUpdateInfo()` fails or times out (use about 5 s; some ROMs never call back). Don't block. Show nothing, or, if past N days, a non-blocking banner "Update when you're back online". Re-check at the next online cold start. |
| **Immediate not allowed** (`INSUFFICIENT_STORAGE`, `DEVICE_STATUS`, `APP_VERSION_FRESH`, `CANNOT_DISPLAY`) | Forced screen in "can't update right now" mode with the reason and "Continue for now". For storage: "Free up about X". For `NEED_STORE_TO_PROCEED`: an "Open Play Store" button. |
| **User cancels Play's immediate UI** (RESULT_CANCELED) | Return to our forced screen (don't `finish()` the app). "Update now" requests a fresh `AppUpdateInfo` and retries. |
| **Flexible download failed or cancelled** (`InstallStatus.FAILED`/`CANCELED`, `downloadFails`) | Card returns to "Update" with "Didn't finish. Try again". Don't auto-retry more than once a day. |
| **Downloaded but not installed** | "Restart to finish" on Home (persistent row, not a timed snackbar under TalkBack). Silent install when backgrounded and safe. |
| **Metered network** | Soft card says "Update on Wi-Fi", with "Update anyway" as a secondary action. Forced flow is allowed on mobile data, with the size noted if known. |
| **Low-end phones** | Check once per cold start plus on returning to Home, at most every 6 hours. No polling, no WorkManager job. |
| **Process death mid-immediate** | `onResume` → `DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS` → resume the immediate flow. |
| **Clock tampering** | Only delays the user's own update; clamp. |
| **Priority set by mistake on a test track** | It's sticky for all versions after it. Pipeline guard: set priority only for `track == production`. |

## 9. UX: great and non-nagging

Principles: let Play's auto-update do its job first. Ask at calm moments. One surface at a time. Always show the user's benefit. Never lock anyone out of their own data.

- **Days 0–2: silent.** Only a small dot on Settings and an "Update available" row in Settings → About.
- **Soft card (Home, top of feed, dismissible):** one line on what's new (from a short bundled "what's new" string we ship in the *next* version, so this card stays generic), an [Update] button that starts the flexible flow, and [Later] (snooze 3 days). At most once a day. Never on the first launch after install or onboarding. Never stacked on another dialog.
- **Download progress:** inline in the same card: a linear progress bar with "Downloading… 42%" (`bytesDownloaded/totalBytesToDownload`). The user keeps training.
- **Ready:** "Update downloaded. Restart to finish." [Restart]. Shown on Home only. Under TalkBack, use a persistent card row, not an auto-dismissing snackbar.
- **Countdown (last 3 days before N):** the card turns amber: "Update needed in 3 days". It can be dismissed for the day, but not snoozed.
- **Forced screen (day ≥ N, safe moment, online, Play can update):** full screen with a friendly illustration in Kinetry's style, not an error look. Title, one reassuring line that their data is safe on the phone, a primary [Update now] button, and a secondary [Back up my data] using the existing export, if present. Back button goes to the launcher (system back), not past the screen. If Play can't do it right now, the same screen shows the reason and [Continue for now].
- **After the update:** a one-time "What's new" sheet (local strings), dismissible.
- **Settings → About:** current version, update status, and "Check now". For GitHub builds, "Check for updates on GitHub" with the privacy note.

**Accessibility:**
- Progress uses `semantics { progressBarRangeInfo }` and a polite live region, announcing at 25/50/75/100% only.
- No timed-only actions (WCAG 2.2.1): the "Restart" action persists as a row.
- Forced screen: the title is a `heading()`, focus moves to it, targets are ≥48 dp, and it works at 200% font scale and in RTL-safe layouts.
- Don't use colour alone for the countdown (add an icon and text). Respect reduced motion (no looping animation).
- All copy in `strings.xml` with plurals.

## 10. Copy (English and Hindi)

| Key | English | Hindi |
|---|---|---|
| card_title | A new version is ready | नया वर्ज़न तैयार है |
| card_body | It downloads in the background, so you can keep training. | यह बैकग्राउंड में डाउनलोड होगा, आप ट्रेनिंग जारी रखें। |
| btn_update / btn_later | Update / Later | अपडेट करें / बाद में |
| card_wifi | Update on Wi-Fi | Wi-Fi पर अपडेट करें |
| btn_update_anyway | Update anyway | फिर भी अपडेट करें |
| downloading | Downloading update… %1$d%% | अपडेट डाउनलोड हो रहा है… %1$d%% |
| downloaded | Update downloaded. Restart to finish. | अपडेट डाउनलोड हो गया। पूरा करने के लिए रीस्टार्ट करें। |
| btn_restart | Restart | रीस्टार्ट करें |
| countdown (plurals) | Update needed in %d day / days | %d दिन में अपडेट ज़रूरी होगा |
| forced_title | Time to update | अपडेट करने का समय |
| forced_body | This version of Kinetry is out of date. Update to keep training. Your workouts, plans and history stay safe on this phone. | Kinetry का यह वर्ज़न पुराना हो गया है। ट्रेनिंग जारी रखने के लिए अपडेट करें। आपके वर्कआउट, प्लान और हिस्ट्री इसी फ़ोन पर सुरक्षित रहेंगे। |
| btn_update_now | Update now | अभी अपडेट करें |
| btn_backup | Back up my data | मेरा डेटा बैकअप करें |
| forced_offline | You're offline. Keep using Kinetry and update when you're back online. | आप ऑफ़लाइन हैं। Kinetry इस्तेमाल करते रहें और ऑनलाइन होने पर अपडेट करें। |
| forced_play_unreachable | Couldn't reach Google Play. Open the Play Store to update, or continue for now. | Google Play से कनेक्ट नहीं हो पाया। अपडेट के लिए Play Store खोलें, या अभी के लिए जारी रखें। |
| btn_open_play / btn_continue | Open Play Store / Continue for now | Play Store खोलें / अभी जारी रखें |
| low_storage | Not enough space to update. Free up about %s and try again. | अपडेट के लिए जगह कम है। लगभग %s खाली करके फिर कोशिश करें। |
| low_battery | Your battery is low. Charge your phone, then update. | बैटरी कम है। फ़ोन चार्ज करें, फिर अपडेट करें। |
| failed | The update didn't finish. Try again? | अपडेट पूरा नहीं हुआ। फिर कोशिश करें? |
| online_banner | Update when you're back online | ऑनलाइन होने पर अपडेट करें |
| github_check | Check for updates on GitHub | GitHub पर अपडेट देखें |
| github_check_note | Connects to github.com only when you tap. GitHub can see your IP address. | सिर्फ़ टैप करने पर github.com से जुड़ता है। GitHub आपका IP पता देख सकता है। |
| github_found | A newer version is on GitHub | GitHub पर नया वर्ज़न उपलब्ध है |
| github_open | Open release page | रिलीज़ पेज खोलें |
| up_to_date | You're on the latest version | आप लेटेस्ट वर्ज़न पर हैं |

Get a native Hindi speaker to read these through. That's already an open item for the app's Hindi strings.

## 11. Play policy on forcing updates

- No Play policy forbids requiring an update. Google's guidance is to use immediate updates for changes critical to core functionality, and to request updates sparingly.
- Device and Network Abuse policy: updates must go through Google Play's mechanism, and no executable code may come from outside Play. The design complies: Play builds update only via Play, and GitHub builds only link to a web page.
- The forced screen must not misrepresent anything. Say plainly that it's an app update, don't imitate system UI, and don't ask for permissions or data.
- The policy for apps that also cover health topics doesn't affect updates. The usual "no medical claims" rule applies to "what's new" copy.

## 12. Testing

- **Unit (JVM):** table-driven tests of the pure `UpdatePolicy.decide(priority, stalenessDays, firstSeenDays, sessionActive, online, allowedTypes, failedPreconditions, snoozedUntil, today)` → `None | SettingsDot | SoftCard | Countdown(n) | Forced | ForcedUnavailable(reason)`. Cover null staleness, every priority, N = 14/7/3, the local-date max, snooze, and mid-session suppression.
- **`FakeAppUpdateManager(context)`** (Robolectric or instrumented):
  - Setup: `setUpdateAvailable(code[, type])`, `setUpdateNotAvailable()`, `setClientVersionStalenessDays()`, `setUpdatePriority()`, `setTotalBytesToDownload()`, `setInstallErrorCode()`.
  - Flow: `userAcceptsUpdate()` / `userRejectsUpdate()`, `downloadStarts()`, `setBytesDownloaded()`, `downloadCompletes()`, `downloadFails()`, `userCancelsDownload()`, `completeUpdate()`, `installCompletes()`, `installFails()`.
  - Asserts: `isConfirmationDialogVisible()`, `isImmediateFlowVisible()`, `isInstallSplashScreenVisible()`.
  - It runs locally, with no UI and nothing installed.
- **Compose UI tests and screenshots:** drive the debug "Update simulator" in CI to render the card, progress, ready, countdown, forced, offline and storage states, in EN and HI, at 200% font. Add them to the README screenshots.
- **Real flow (owner, needs Play Console):**
  - Internal app sharing: same app ID and signing key, higher versionCode, and the tester account must have installed from Play at least once. Install the older build from its link, open the newer build's link but don't install, then launch the app. Priority isn't supported there.
  - Test priority and staleness on the **internal testing track** (it can take a while to appear).
  - Add these to `docs/real-phone-tests.md`.
- **Network proof:** the merged-manifest check in CI, plus a one-time PCAPdroid run on a phone (section 6).

## 13. Implementation checklist (for the implementer)

1. Add `app-update` and `app-update-ktx` 2.1.0. Add the licence entry (Play Core SDK ToS, proprietary).
2. Add the `AppUpdater` interface with Play, Fake and NoOp implementations. Add the installer check and `BuildConfig.DEBUG` gating.
3. Add `UpdatePolicy` (pure) with the priority mapping table. Add `BuildConfig.UPDATE_FORCE_AFTER_DAYS` from a Gradle property (default 14). Store the DataStore first-seen date and snooze state.
4. Add `ActiveSessionGuard`, wired from the workout player, camera coach, yoga timer, rest-timer service and diet capture/edit. Add draft persistence before restart.
5. UI: Settings dot and row, Home card (progress, ready), countdown, forced screen, "What's new" sheet. Strings in EN and HI.
6. Lifecycle: check at cold start and on Home resume (6 h throttle, 5 s timeout). Handle `onResume` DOWNLOADED and IN_PROGRESS.
7. Play listing intent exception in the URL guard. Merged-manifest permission check.
8. GitHub: CI attaches `version.json` to `release-N`. Add a manual check button. Optionally add fields to the data-pack manifest.
9. Room migration tests in CI.
10. Tests from section 12. Update `docs/release-checklist.md` (priority table, `release/update-policy.properties`, "never set priority on test tracks"), `docs/real-phone-tests.md`, and the privacy policy draft.

## Sources

- In-app updates overview (requirements, flows, data safety note, ToS pointer): https://developer.android.com/guide/playcore/in-app-updates
- Kotlin/Java guide (dependency versions, staleness, priority semantics, flexible/immediate code, onResume handling, `setAllowAssetPackDeletion`, result codes): https://developer.android.com/guide/playcore/in-app-updates/kotlin-java
- Testing with internal app sharing: https://developer.android.com/guide/playcore/in-app-updates/test
- `FakeAppUpdateManager`: https://developer.android.com/reference/com/google/android/play/core/appupdate/testing/FakeAppUpdateManager
- `AppUpdateInfo`: https://developer.android.com/reference/com/google/android/play/core/appupdate/AppUpdateInfo
- `UpdatePrecondition`: https://developer.android.com/reference/com/google/android/play/core/install/model/UpdatePrecondition
- `InstallErrorCode`: https://developer.android.com/reference/com/google/android/play/core/install/model/InstallErrorCode
- `UpdateAvailability`: https://developer.android.com/reference/com/google/android/play/core/install/model/UpdateAvailability
- ktx extensions: https://developer.android.com/reference/com/google/android/play/core/ktx/package-summary
- Release notes (2.1.0 latest): https://developer.android.com/reference/com/google/android/play/core/release-notes-in_app_updates
- Play Core overview and SDK Terms of Service: https://developer.android.com/guide/playcore
- ScanCode licence entry: https://scancode-licensedb.aboutcode.org/google-playcore-sdk-tos-2020.html
- Artifact size and dependencies: https://mvnrepository.com/artifact/com.google.android.play/app-update/2.1.0
- Play Developer API `edits.tracks` (`inAppUpdatePriority` 0–5): https://developers.google.com/android-publisher/api-ref/rest/v3/edits.tracks
- fastlane supply `in_app_update_priority`: https://docs.fastlane.tools/actions/supply/
- Gradle Play Publisher `updatePriority`: https://github.com/Triple-T/gradle-play-publisher
- upload-google-play action `inAppUpdatePriority`: https://github.com/r0adkll/upload-google-play
- Play Console "Prompt users to update": https://support.google.com/googleplay/android-developer/answer/13812041 and https://android-developers.googleblog.com/2024/01/prompt-users-to-update-to-your-latest-app-version-google-play.html
- Device and Network Abuse policy (self-update, executable code): https://support.google.com/googleplay/android-developer/answer/9888379
- Data safety form guidance ("collect" definition, exemptions): https://support.google.com/googleplay/android-developer/answer/10787469
- Play services SDK data disclosure (basement/tasks collect no end-user data): https://developers.google.com/android/guides/play-data-disclosure
- IPC protocol evidence (microG stub of the update service, `BIND_UPDATE_SERVICE`, `IAppUpdateService`): https://gitlab.e.foundation/e/os/GmsCore/-/commit/358bd5312429a6baaedb3690bd342738b3d36ce8
- Play Core AIDL and rollout notes (secondary): https://xckevin.github.io/en/blog/android-google-play-in-app-update/
- GitHub "latest" release definition: https://docs.github.com/en/rest/releases/releases ; linking to latest assets: https://docs.github.com/en/repositories/releasing-projects-on-github/linking-to-releases
- GitHub REST unauthenticated limit (60/h per IP): https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api
