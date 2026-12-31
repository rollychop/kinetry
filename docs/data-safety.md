# Kinetry: Play Data safety, content rating and Health apps (drafts)

> **DRAFT — not published.** Answers for the current build (v0.1.0). Check them against Play Console's live questions when you fill the forms in; the wording there changes.

## 1. Data safety form

### Status from diet milestone D1: INTERNET is back, download only

Since D1 the app declares `INTERNET` (and `ACCESS_NETWORK_STATE` for WorkManager's Wi-Fi wait) to download food data packs from GitHub after the user taps Download ([diet-plan.md](diet-plan.md) §7). Downloads are plain HTTPS GETs with no identifiers; nothing is uploaded. Five layers keep everything else off the network: a network security config that trusts only a dead CA except for the GitHub download hosts, the datatransport upload backend removed from the manifest, one GET-only allow-listed client (`:core:net`), a process-wide `java.net.URL` guard (MediaPipe's own uploader goes through it), and CI checks of the merged manifest and of where network code appears (`tools/net/`).

**Until real-phone check 26 has passed and is logged**, fill the form as if MediaPipe's statistics may leave the phone:

| Question | Draft answer until check 26 |
|---|---|
| Does your app collect or share any of the required user data types? | **Yes** |
| Data types | App info and performance → **Diagnostics** (collected by the MediaPipe SDK, Google; not shared by the developer; not linked to identity; not used for tracking) |
| Purpose | Analytics (SDK performance), as MediaPipe's terms describe |
| Encrypted in transit | Yes (the SDK uses HTTPS) |
| Optional for users | No (until check 26 shows the block works) |
| Deletion | Not applicable to developer-held data (the developer receives none) |

MediaPipe's terms make the developer responsible for users' informed consent: keep the privacy policy's MediaPipe paragraph and add a consent line before the camera coach first runs if the block can't be confirmed. Once check 26 passes and is logged, the answer becomes **"No data collected or shared"** again and the reasons below apply. Data in transit for our own downloads: HTTPS only, downloads only.

### Why the answer can be "no data collected or shared" (after check 26)

Play counts data as **collected** when it is sent off the device by the app, and **shared** when it goes to a third party:

- Kinetry's only traffic is downloading its own public files from GitHub: food data on a tap, and the 3D view's files automatically (P1: at most one small signed index fetch a day on app open, then only changed files; D2: on a new install the preselected body, its moves and its muscle view download after the first app open with no tap; off in Settings → 3D view; Wi-Fi only or Data Saver make it wait for Wi-Fi, a low battery makes it wait). The requests carry no user data (plain `Kinetry` User-Agent, no app version; Play doesn't treat an IP address as a data type unless the app uses it).
- No account, no ads SDK, no analytics, no crash reporting, no billing.
- MediaPipe's usage metrics (Google's Clearcut/datatransport, see [research-pose.md](research-pose.md) §2.3) are refused by the URL guard, the removed datatransport backend and the network security config. Zero traffic apart from downloads must be checked on a real phone: [real-phone-tests.md](real-phone-tests.md) check 26.
- Processing on the phone (camera frames, pose landmarks, the training log) is not collection under Play's definition, because it never leaves the device.
- **Motion replays (optional, off by default):** with Settings → Camera coach → Save motion replays on, each camera set keeps its body points and angles (never a picture) in `no_backup/recordings/` on the phone. They are excluded from Auto Backup and device transfer and from the exported log. Saving one to a file (Save tuning data) goes through Android's file picker to where the user chooses: the user's own action, not developer collection. No change to the form answers.
- **Health Connect (optional, off by default):** with Settings → Health Connect on, finished workouts are written to Health Connect as exercise sessions (`WRITE_EXERCISE` only; no read permission). Health Connect is an on-device store, so this is not "collection" by the developer: nothing reaches us. Other apps the user allows in Health Connect can read those sessions; that is the user's choice in Health Connect, not sharing by the app. **To confirm** against Play's current Data safety help on Health Connect writes.
- **Food tab (diet D2):** the food diary, profile (birth year, sex for the estimate, height, activity, goal), weigh-ins, water, custom foods, favourites and saved plates sit in `diet.db` and the `diet_settings` DataStore file on the phone. Both are excluded from Google cloud backup (`<cloud-backup>` excludes and the legacy `backup_rules.xml`) and kept in phone-to-phone transfer; `BackupRulesTest` checks the rules. The optional health question is stored only as its outcome in `no_backup/diet/safety.json` (never backed up or transferred). Nothing is sent anywhere, so the form answers don't change. If Play asks about health or fitness data processed on device, the answer is that it never leaves the phone.
- **Form videos (M-Y, optional, off by default):** a YouTube link the user adds is stored as its 11-character video ID only (settings DataStore, backed up like other settings). A tap opens `https://www.youtube.com/watch?v=<id>` in a Custom Tab (the user's browser, Chrome's partial sheet) or by `ACTION_VIEW` in the YouTube app or browser. The networking is done by that browser or app in its own process and under its own UID; Kinetry has no WebView, hosts no embed page and controls no code that YouTube runs, so this is the user navigating the open web ("You do not need to declare data collection from a webview in which users are navigating the open web"), user-initiated, after an explicit tap and a notice of what YouTube can see. **No change to the answers.** The notice links YouTube's Terms of Service and Google's Privacy Policy, and the privacy policy says that third parties may serve ads and collect data on YouTube. Real-phone check 47 confirms zero Kinetry-UID packets while a video plays. If the owner ever chooses an in-app player (critique R2), these answers change: redo this section first.
- **Spoken cues and line lengths (M-V):** the phone's offline text-to-speech engine speaks the cues; the spoken yoga timer renders each fixed line once to a temporary WAV in the app's cache to measure it and deletes it at once. On-device only; no change.
- **Guided mode G-A:** the hands-free guide, the breath sound (made on the phone), earphone buttons (a media session, active only during a workout on screen) and the hands-free screen use no new permission, store only settings and a `guided` mark on sets, and send nothing. No change to the form.
- Export files are made on the phone and saved through Android's file picker where the user chooses; that is the user's own action, not the app sending data.
- Android Auto Backup copies the log and settings to the user's own Google account backup when they have backup on (`backup_rules.xml`, `data_extraction_rules.xml`; the workout in progress in `no_backup/` is excluded). This is Android's service under the user's control, not data the developer receives. **To confirm:** Play's help on whether Auto Backup must be declared; the privacy policy discloses it either way.

### In-app updates (To confirm, owner)

Play installs use Play In-App Updates: the library asks the Play Store app over IPC, and the **Play Store app** sends device metadata, the app version and installed modules to Google to answer. Kinetry's process opens no connection for it and never sees that data. Play defines "collect" as transmitting data off the device *from your app*; here Google's own app transmits for Google's update service, which is close to the Play Billing case ("if the app never accesses that data"), but no Play page states an exemption for Play Core. **To confirm (owner):** keep "No data collected" with this reason, or declare "App info and performance → Other" as collected for app functionality. Google adds "You are solely responsible for how you answer". The privacy policy says it either way (Updates section).

GitHub builds' manual "Check for updates on GitHub" sends a GET for one file (`version.json`), with the app version in the User-Agent, only when the user taps. GitHub builds aren't distributed by Play, so it isn't in the Play form; it is in the privacy policy.

### Answers

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |
| Is all of the user data collected by your app encrypted in transit? | Not asked once "No" is chosen (no data leaves the app). |
| Do you provide a way for users to request that their data is deleted? | Not asked once "No" is chosen. In the app: Settings → Data → Delete all data removes every session, set and custom plan; settings stay until the app's storage is cleared or it is uninstalled. |
| Committed to Play Families Policy | No (not a children's app). |
| Independent security review | No. |

### Security practices (for the policy and listing, not a form claim)

- Network use is downloads only, over HTTPS to allow-listed GitHub hosts; nothing is uploaded.
- Data sits in the app's private storage (Room database, DataStore), readable only by the app on a normal, non-rooted phone. The database is not separately encrypted; don't claim "encrypted at rest".
- Exported files are plain JSON/CSV; anyone with the file can read it.

### What adding INTERNET changes (done for the download-only network in diet D1; redo for anything else)

Adding ads, a billing server, cloud sync, crash reporting or anything else that puts `INTERNET` back in the merged manifest means:

1. MediaPipe's metrics can then reach Google. The MediaPipe ToS make the developer responsible for users' informed consent: add a consent notice before the camera coach first runs, or build MediaPipe without the metrics transport.
2. Redo this form: declare MediaPipe's app performance / diagnostics and app info data as collected (and whatever the new SDK collects), whether it's shared, encryption in transit, and deletion.
3. Update [privacy-policy.md](privacy-policy.md), the in-app privacy line (`privacy_line` and `camera_setup_privacy` in strings, English and Hindi), the store listing's "Private by design" section and the README.
4. Remove the CI check only on purpose, and replace it with a check of what is allowed.

Play Billing alone runs through the Play Store app over IPC and is expected not to need `INTERNET` (not verified, research-pose.md §2.3); check the merged manifest after adding it.

## 2. Content rating questionnaire (IARC)

| Item | Answer |
|---|---|
| Email for rating notices | hello@klabs.in |
| Category | All other app types (a utility/fitness app, not a game). If offered, "Reference, News, or Educational" is not a better fit. |
| Violence, blood, fear | No |
| Sexuality, nudity | No (stick-figure diagrams only, no photos) |
| Language (profanity, crude humour) | No |
| Controlled substances (drugs, alcohol, tobacco) | No |
| Gambling, simulated gambling | No |
| Users can interact or exchange content | No |
| Shares the user's location with others | No |
| Allows purchases of digital goods | No for v1 (update if a paid unlock is added) |
| Unrestricted web access | No |
| Hate speech, crime | No |

Expected result: the lowest rating in each region (e.g. Everyone / PEGI 3 / 3+). Not guaranteed; the rating is whatever IARC returns.

## 3. Target audience and content

- Target age groups: **18 and over** suggested (the safety note tells people to check with a doctor; aiming at under-13s would bring in the Families policy). Choosing 13+ is possible but means a closer review for teens.
- Ads: **No ads.**
- App access: **All functionality is available without special access** (no login).
- News app: No. Government app: No. Financial features: None.

## 4. Health apps declaration

Play Console asks every app (App content → Health apps) whether it has health features.

- Select the fitness / activity-tracking type of feature only (workout logging, exercise guidance). Wording in Console: pick the option closest to "Activity and fitness".
- **Not** a medical device; no diagnosis, treatment, monitoring of a condition, medication, or clinical claims. The listing and app carry the safety note and make no medical claims.
- **Health Connect (optional, off by default):** the app declares `android.permission.health.WRITE_EXERCISE` and nothing else from Health Connect. Fill in the Health Connect section of the declaration:
  - Permission: Exercise (write). Use: "When the user turns on Settings → Health Connect, each workout they finish in Kinetry is written as an exercise session (type, start and end time, title), so their other fitness apps can see it."
  - No read permissions; no data leaves the phone through Kinetry.
  - The privacy rationale screen (`HealthPrivacyActivity`, opened by Health Connect's permission screen) and [privacy-policy.md](privacy-policy.md) describe this. The hosted privacy policy must include the Health Connect section before the build goes to Play.
- The camera is used for form checking on the phone only; no images are stored or sent. No body measurements, heart rate or other sensor data are read.

## 5. Other permissions checks

- No `SCHEDULE_EXACT_ALARM` or `USE_EXACT_ALARM` is declared: the rest alarm uses an exact alarm only when the system already allows it, otherwise an inexact one. No exact-alarm declaration needed.
- No foreground service, so no foreground service type declaration.
- `POST_NOTIFICATIONS`: asked for when the first rest starts; no declaration needed.
- `CAMERA`: normal runtime permission; no declaration needed. The camera feature is marked not required, so phones without a camera can still install.
