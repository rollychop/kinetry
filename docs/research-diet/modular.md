# Diet module: modular delivery and download-only network

Research for Kinetry's diet module, Dec 22, 2026. Repo state read from `/home/claude/rc2` (main): single `:app` + `:core`, MediaPipe `tasks-vision` 1.4.0, `INTERNET` and `ACCESS_NETWORK_STATE` stripped with `tools:node="remove"`, CI step "No INTERNET permission in the merged manifest".

Evidence I gathered myself is marked **[measured]**; things I could not test are marked **(verify)**.

## TL;DR recommendation

1. **No dynamic feature module.** Put the diet code in a plain Android library module, `:feature:diet`, that ships inside the base APK. Download only the **data and model** at first use. The code costs well under 1 MB. The bulk is the model (20 to 30 MB) and the food DB (about 2 to 5 MB). Both download at runtime in every design, so a dynamic feature would save about 1 MB, roughly 5% of the Play download, at a high cost. That cost includes SplitCompat, reflection-based navigation, a broken GitHub sideload unless the module is fused, and a bundletool step in CI. Revisit only if the diet module gains its own native runtime (for example LiteRT GPU, +3 to 6 MB per ABI). Run the food-vision model on MediaPipe Tasks `ImageClassifier`, which `tasks-vision` already ships, so it adds no native libraries.
2. **Size on Play today [measured from the release-6 AAB]:** per-device download is about **17 MB** on arm64. The 128 MB debug and 89 MB universal APKs are big only because they carry 4 ABIs. x86 and x86_64 alone are about 45 MB uncompressed.
3. **Download-only network.** Add `INTERNET` back, and put five layers in place so nothing goes out:
   - (a) A Network Security Config whose base config trusts only a dead self-signed CA, with system CAs trusted only for the allow-listed download hosts.
   - (b) Remove datatransport's `TransportBackendDiscovery` service from the manifest.
   - (c) One OkHttp client, GET only, host allow-list checked on every redirect hop, no cookies.
   - (d) A process-wide `URLStreamHandlerFactory` that refuses `http`/`https` through `java.net.URL`. **MediaPipe's native code sends its own Clearcut uploads through `java.net.URL`/`HttpURLConnection`, not through datatransport [measured]**, so (b) alone is not enough.
   - (e) A CI check and a real-phone traffic check.
4. **Hosts.** Primary: GitHub Releases of a separate public `kinetry-data` repo. Assets can be up to 2 GiB, with no bandwidth limit and no API key. Fallback: jsDelivr `/gh/` on an immutable tag. jsDelivr allows 20 MB per file for GitHub sources, so split the model into parts of 19 MB or less. Both are free, need no keys, and have no rate limit for plain downloads.
5. **Food DB.** A separate read-only Room database file, downloaded prebuilt, opened in place and swapped atomically. Use **FTS4 with the `simple` tokenizer** (Room's default). `unicode61` and FTS5's default both split Hindi words at vowel signs **[measured]**.

---

## 1. Play Feature Delivery vs data-only download

### 1.1 What Feature Delivery offers
- Delivery types are install-time, conditional (by device feature, locale or API level), on-demand, and instant. Each module can have only one custom delivery type. Non-removable install-time modules are fused into the base. Installing 50 or more modules on one device may hurt performance. Feature modules must not declare exported activities. Source: https://developer.android.com/guide/playcore/feature-delivery
- Setup: the `com.android.dynamic-feature` plugin, `android { dynamicFeatures = [":diet"] }` in `:app`, the feature depending on `project(":app")`, and `<dist:module><dist:delivery><dist:on-demand/></dist:delivery></dist:module>` in the module's manifest. Source: same page.
- Library: `com.google.android.play:feature-delivery` (plus `-ktx`). The latest is **2.1.0 (May 2023)**, and apps targeting Android 14+ **must** use 2.1.0. Source: https://developer.android.com/reference/com/google/android/play/core/release-notes-feature_delivery
- **Licence:** the Play Core SDK Terms of Service, which are proprietary and not open source. The library collects device metadata and the app version, "encrypted, not shared with third parties". Source: https://developer.android.com/guide/playcore/feature-delivery and https://developer.android.com/guide/playcore/license
- **Network:** the library asks the Play Store app over IPC to download splits. I could not fetch the AAR (dl.google.com is blocked here) to confirm that its manifest adds no `INTERNET`. **(verify)** If it is ever added, grep the merged manifest in CI.
- **SplitCompat:** use `SplitCompatApplication`, or call `SplitCompat.install(this)` in `attachBaseContext()`, and call `SplitCompat.installActivity(this)` in each feature activity. Without it, sessions stall at `DOWNLOADED`. `startInstall()` needs the app in the foreground (otherwise `ACCESS_DENIED`). `deferredInstall()` is best-effort. Source: https://developer.android.com/guide/playcore/feature-delivery/on-demand
- **Compose and navigation:** the official guide covers only `startActivity(setClassName(...))`. With a single-activity Compose app, the base cannot reference feature classes at compile time, so you need reflection or `ServiceLoader` to fetch a `NavGraphBuilder.() -> Unit` registrar from the feature. Room entities and KSP must also live in the feature, with a separate database. All of this is extra code and test surface.

### 1.2 Sideloading from GitHub (the debug and release APKs on GitHub Releases)
- An app **not installed by Google Play** gets `REQUIRES_USER_CONFIRMATION` for on-demand installs. Deferred installs fail with `APP_NOT_OWNED`, and phones without the Play Store get `PLAY_STORE_NOT_FOUND`. Source: https://developer.android.com/guide/playcore/feature-delivery/on-demand
- `assembleDebug` on a base with `dynamicFeatures` builds the base APK only, so the debug APK on GitHub would **lack the feature**. You would need `bundleDebug`, then `bundletool build-apks --mode=universal`. **A universal APK includes only feature modules with `<dist:fusing dist:include="true"/>`.** Source: https://developer.android.com/tools/bundletool
- Testing in CI: `bundletool build-apks --local-testing` plus `install-apks` emulates Play downloads on a device or emulator. Local testing does not support deferred installs or uninstalls; internal app sharing is needed for those. For unit tests, use `FakeSplitInstallManagerFactory.create(context)` with `setShouldNetworkError(true)`. Source: https://developer.android.com/guide/playcore/feature-delivery/on-demand and https://developer.android.com/guide/app-bundle/test
- `bundletool get-size total --apks=... [--modules=...]` gives the per-device download size and is useful as a CI size gate. Source: https://developer.android.com/tools/bundletool

### 1.3 Play Asset Delivery (noted, not recommended)
PAD on-demand asset packs would let Play deliver the model and DB with **no `INTERNET` permission** at all. They are served by Play and expanded into internal storage. Source: https://developer.android.com/guide/playcore/asset-delivery. Against it:
- GitHub sideloads would need the packs fused in, which brings back a big APK.
- Data updates are tied to app releases.
- You asked for a public-repo download with a cache.

Keep it as a Plan B if a strict "no internet permission" promise matters more than data updates.

### 1.4 Size numbers [measured, release-6 AAB, deflate sizes]
| Part | Uncompressed | Compressed |
|---|---|---|
| lib/arm64-v8a (libmediapipe_tasks_jni.so 17.0 MB, plus small CameraX and androidx libraries) | 17.1 MB | 7.9 MB |
| lib/armeabi-v7a | 12.2 MB | 6.7 MB |
| lib/x86 + x86_64 | 45.6 MB | 18.7 MB |
| dex (R8) | 7.0 MB | 3.0 MB |
| assets (pose model 5.8 MB, which compresses only 14%, plus content JSON) | 6.4 MB | 5.1 MB |
| res + resources.pb | 1.5 MB | 0.75 MB |

- **Play per-device download (arm64):** about 3.0 + 5.1 + 0.75 + 7.9 + 0.1 ≈ **17 MB**, and somewhat less with Play's own compression. On 32-bit ARM it is about 16 MB.
- **Installed size:** about 32 MB, because native libraries are stored uncompressed and page-aligned.
- Universal release APK: 89 MB. Debug APK: 132 MB, without R8 and with all ABIs.
- To make the GitHub downloads smaller, add `splits { abi { enable; include("arm64-v8a","armeabi-v7a"); isUniversalApk = false } }`. An arm64 release APK would then be about 32 MB. Drop x86 and x86_64 unless you need emulators or Chromebooks.

**Diet module cost in the base:** Compose screens plus WorkManager plus OkHttp/Okio come to about 0.5 to 1 MB of dex after R8 (estimate). No native code is added if you reuse MediaPipe `ImageClassifier`. So the base grows from about 17 MB to about 18 MB. The model and DB (about 22 to 35 MB) download only when the user opens Diet.

---

## 2. Download-only network design

### 2.1 What actually phones home [measured]
- The merged manifest of release-6 contains these datatransport components:
  - `com.google.android.datatransport.runtime.backends.TransportBackendDiscovery` (service), with meta-data `backend:com.google.android.datatransport.cct.CctBackendFactory` = `cct`
  - `...runtime.scheduling.jobscheduling.JobInfoSchedulerService` (service, `BIND_JOB_SERVICE`)
  - `...runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver` (receiver)
  - dex string `datatransport/3.1.0`
- Their sources, firebase-android-sdk @ d2f4914 (Dec 21, 2026), at `transport/transport-runtime/src/main/AndroidManifest.xml` and `transport/transport-backend-cct/src/main/AndroidManifest.xml`. The `transport-backend-cct` manifest is what adds `INTERNET` and `ACCESS_NETWORK_STATE`.
- **`libmediapipe_tasks_jni.so` (arm64) has its own Clearcut uploader.** Strings include:
  - `mediapipe::tasks::core::logging::google_internal::ClearcutLoggingClient`
  - `wireless_android_play_playlog::PortableClearcutUploader::SendToClearcutAsync`
  - `IonHttpClient::SendPostHttpRequestAsync`
  - `https://play.googleapis.com/log`
  - JNI names `java/net/URL`, `openConnection`, `java/net/HttpURLConnection`, `setRequestMethod`, `getOutputStream`
  
  So the native code POSTs through Java's `URL.openConnection()`, **bypassing datatransport**. This matches the issue reported at https://github.com/google-ai-edge/mediapipe/issues/6291 (connections to play.googleapis.com, "clearcut" logs). In that thread the maintainer says: "We are not adding an official API to disable this data collection". The suggested options are "build the SDK from source… or block access to the host". They also say: "We will not and will never send any input data."

### 2.2 Layers (do all; each is cheap)
**(a) Network Security Config allow-list with a dead trust anchor.** NSC cannot block HTTPS by host on its own, because its `base-config` can't hold a `pin-set`. But `base-config` can set `trust-anchors`. Point it at a self-signed CA whose private key you throw away. Every TLS connection to a host that is not allow-listed then fails, because no public server chains to that CA. Allow-listed `domain-config`s trust `system`.
```xml
<network-security-config>
  <base-config cleartextTrafficPermitted="false">
    <trust-anchors><certificates src="@raw/kt_dead_ca"/></trust-anchors>
  </base-config>
  <domain-config cleartextTrafficPermitted="false">
    <domain includeSubdomains="false">github.com</domain>
    <domain includeSubdomains="false">objects.githubusercontent.com</domain>
    <domain includeSubdomains="false">release-assets.githubusercontent.com</domain>
    <domain includeSubdomains="false">cdn.jsdelivr.net</domain>
    <domain includeSubdomains="false">fastly.jsdelivr.net</domain>
    <trust-anchors><certificates src="system"/></trust-anchors>
  </domain-config>
</network-security-config>
```
- Syntax: https://developer.android.com/privacy-and-security/security-config. That page does not say which libraries honour it. The platform TLS stack (HttpsURLConnection, and OkHttp's default platform TrustManager) uses NSC. MediaPipe goes through HttpURLConnection, so this should block it. **(verify on a phone)**
- Cleartext is already off by default for targetSdk 28+.
- **Verified today:** `github.com/.../releases/download/...` returns 302 to `objects.githubusercontent.com`. GitHub has also used `release-assets.githubusercontent.com`, so allow both.

**(b) Remove the datatransport backend, not the scheduler.**
```xml
<service android:name="com.google.android.datatransport.runtime.backends.TransportBackendDiscovery"
         tools:node="remove"/>
```
- In the source, `MetadataBackendRegistry` reads the backends from that service's meta-data. With the service gone, `getServiceInfo` finds nothing and returns an empty map. `DefaultScheduler` then logs "Transport backend 'cct' is not registered" and drops the event, and `Uploader` deletes batches for unknown backends.
- **Do not remove `JobInfoSchedulerService`.** `JobInfoScheduler.schedule()` builds a `ComponentName` for it and calls `jobScheduler.schedule()`, which throws if the service isn't declared. That is a crash risk.
- **No Gradle `exclude`:** MediaPipe's Java code references datatransport and CCT classes, so excluding them risks `NoClassDefFoundError`. **(verify)** Run the pose tests after the change. MediaPipe keeps working, because sending is fire-and-forget.

**(c) One HTTP client.** OkHttp (Apache 2.0):
- Use a single `OkHttpClient` with no `CookieJar` and no cache headers sent.
- A network interceptor that rejects any request whose method ≠ GET/HEAD, or whose host (on **every redirect hop**) is not in the allow-list, or whose scheme ≠ https.
- A generic `User-Agent: Kinetry/<version>`, no query parameters, no device IDs.
- Request bodies are impossible by construction.
- Nothing else in the app gets network access.

**(d) Block `java.net.URL` HTTP for everyone else.** In `Application.attachBaseContext`, before any library runs, call `URL.setURLStreamHandlerFactory { p -> if (p == "http" || p == "https") BlockingHandler else null }`, where `openConnection` throws `IOException`.
- This kills MediaPipe's native Clearcut path and datatransport's CCT (which also uses `HttpURLConnection`), whatever the host. OkHttp does not use `URL` handlers, so the downloader is unaffected.
- It can be set only once per process. Add a test that it is installed.
- **(verify)** Make sure no other library in the app needs `URL`-based HTTP. Health Connect, CameraX, TTS and Play Core use IPC, not HTTP.

**(e) Checks.**
- CI: replace the "No INTERNET permission" step with a check that the merged manifest still lacks `TransportBackendDiscovery`, that `networkSecurityConfig` is set, and that the NSC's base anchor is the dead CA.
- Add a unit test that the OkHttp interceptor refuses POST and off-list hosts.
- Real phone: PCAPdroid (no root), or `adb shell dumpsys netstats detail` for the app UID, during 10 minutes of camera coaching. Expect **zero** connections to `play.googleapis.com`. Add this to `docs/real-phone-tests.md`.
- **Stop removing `ACCESS_NETWORK_STATE`.** WorkManager declares it and needs it for network constraints. It is a normal permission, not a data path.

### 2.3 Data safety, stated honestly
Play's definitions:
- "Collect" means transmitting data off the device.
- Libraries' transmissions count and are your responsibility.
- IP addresses are not a separate category unless you use them, for example for location.

Source: https://support.google.com/googleplay/android-developer/answer/10787469

- If layer (e) shows zero MediaPipe traffic, you can declare **"No data collected, no data shared."** Suggested privacy-policy wording: *"Kinetry downloads food data and an image model from GitHub and jsDelivr when you open Diet. These requests contain only the file name and standard web request details, such as your IP address, which Kinetry does not use or store. Kinetry never uploads anything: photos, meals, workouts and camera frames stay on your phone. The Google MediaPipe library tries to send usage statistics; Kinetry blocks these connections."*
- If you can't verify the block, you must disclose "App info and performance / Diagnostics" collected by MediaPipe (Google). MediaPipe's terms also make you get users' consent (see `docs/research-pose.md` §2.3).
- If Play Core libraries are ever added, they send device metadata and the app version to Google Play (guide above). Note this in the form notes.

---

## 3. Downloader

**Manifest (versioned JSON)**, kept as an asset of each data release:
```json
{ "schema": 1, "dataVersion": "2026.12.1", "minApp": 7,
  "packs": [
    { "id": "food-in", "version": 3, "file": "food-in-v3.db.gz", "size": 1660000,
      "sha256": "…(compressed)", "unpackedSha256": "…", "unpackedSize": 2980000,
      "urls": ["https://github.com/rollychop/kinetry-data/releases/download/data-2026.12.1/food-in-v3.db.gz",
               "https://cdn.jsdelivr.net/gh/rollychop/kinetry-data@data-2026.12.1/packs/food-in-v3.db.gz"] },
    { "id": "food-vision", "version": 1, "parts": [ {"file":"food-vision-v1.tflite.part1","size":19000000,"sha256":"…"},
                                                   {"file":"food-vision-v1.tflite.part2","size":7000000,"sha256":"…"} ],
      "sha256": "…(joined)", "size": 26000000 } ] }
```
- The latest manifest comes from `https://github.com/<o>/kinetry-data/releases/latest/download/manifest.json`, which GitHub redirects to the newest release. Fallback: `cdn.jsdelivr.net/gh/<o>/kinetry-data@<tag>/manifest.json`, with the last-known tag cached.
- Ship the manifest that was current at build time in assets, so the app knows the hashes even when the latest fetch fails.
- Optional later: an Ed25519 signature on the manifest, with the public key in the app.

**Worker:**
- `CoroutineWorker`, unique work `diet-pack-<id>`, `ExistingWorkPolicy.KEEP`.
- Constraints: `NetworkType.CONNECTED` by default, or `UNMETERED` when the user picks "Wi-Fi only" in settings, plus `setRequiresStorageNotLow(true)`. Exponential backoff.
- Start it only from a user tap that shows the size ("Download food data · 28 MB").
- Avoid foreground-service workers. On targetSdk 34+ every long-running worker needs a declared FGS type (dataSync), which means a Play Console declaration. On Android 16, long workers eat job quota. A 30 MB download fits fine in normal execution windows, and Range resume covers retries. Source: https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running

**Transfer:**
- Write to `noBackupFilesDir/diet/tmp/<file>.part`. The manifest has `allowBackup="true"`, and packs must not go into Auto Backup. Don't use `cacheDir`, because the system can purge it and the model would vanish.
- To resume, send `Range: bytes=<partLen>-`. Accept `206` and append. On `200`, restart from zero. Always re-request the `github.com` URL first, because the `objects.githubusercontent.com` redirect URL is signed and expires quickly.
- Hash the whole file with `MessageDigest("SHA-256")` after completion.
- Reject the download if the bytes exceed the manifest size, or if `Content-Length` disagrees. Use a hard cap of 64 MB per file. Before starting, require `StatFs` free space of at least 2× (size + unpacked size).
- For `.gz` packs, gunzip to `.tmp`, then verify `unpackedSha256`.
- Use an **atomic rename** within the same directory (`Files.move(..., ATOMIC_MOVE)`) to `diet/packs/<id>-v<ver>.<ext>`. Then record the installed version in DataStore, and delete the old file after the DB is reopened.

**Updates:**
- Check only when the user opens Diet (at most once every 24 hours) or taps "Check for updates". No periodic work and no background polling.
- If the manifest has a higher pack `version` and `minApp` is no higher than the app's versionCode, show "Update food data (1.7 MB)".

**Offline-first:**
- Search, log and history work entirely from local files.
- Log rows store a **copy** of name, kcal and macros at log time, so updating or deleting a pack never changes history.
- With no pack, manual entry (name + kcal + macros) still works.

**Hosts compared:**
| Host | Limits | Notes |
|---|---|---|
| GitHub Releases (primary) | Each file < 2 GiB, 1,000 assets per release, "no limit on the total size of a release, nor bandwidth usage" (https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases) | No API key. Use the `/releases/download/` URLs, not api.github.com (which has a 60/hour unauthenticated limit). Redirects to `objects.githubusercontent.com` (verified). |
| jsDelivr `/gh/` (fallback) | "Packages larger than 50 MB or single files larger than 20 MB" not supported by default (jsDelivr README, mirror https://github.com/ashitakaze/jsdelivr). API: "no rate limits" (https://raw.githubusercontent.com/jsdelivr/data.jsdelivr.com/HEAD/README.md). | Serves files from the git repo at a **tag**, so the packs must also be committed to `kinetry-data` (Git LFS files aren't served; keep each file ≤ 19 MB). Tag URLs are cached permanently. jsDelivr suggests custom hosting for large binaries. |
| Cloudflare Pages | 25 MiB per file, 20,000 files (https://developers.cloudflare.com/pages/platform/limits/) | Free, but needs his Cloudflare account and a deploy step. Optional third host. |
| GitHub Pages | 1 GB per site, soft 100 GB/month (https://docs.github.com/en/pages/getting-started-with-github-pages/github-pages-limits) | Not recommended for binaries; GitHub itself suggests Releases. |

Use a **separate public repo `kinetry-data`** so data releases don't mix with the app's debug and release prereleases, and so the jsDelivr git copy doesn't bloat the app repo. The 20 MB jsDelivr limit is why the model is split into parts of 19 MB or less. GitHub can serve it whole, but keep one format for both hosts.

---

## 4. Food DB storage and search

**A separate Room database for packs.**
- `FoodPackDb` (read-mostly) lives next to the existing `KinetryDb`, which holds user logs. Downloaded pack files sit at `getDatabasePath("food-in-v3.db")`, or open them by absolute path in `noBackupFilesDir`.
- Open the file **in place**. `createFromFile` would copy it, doubling storage, and Room uses the prepackaged file only on first create or destructive fallback (https://developer.android.com/training/data-storage/room/prepopulate).
- To swap a pack: close the DB, atomically rename the new file, and reopen.
- CI builds the pack from Room's exported schema JSON. It writes `room_master_table` with the identity hash and sets `PRAGMA user_version`. That way Room's open-time validation passes without writing to the file. A Robolectric test opens the built file through Room.
- Use `journalMode(TRUNCATE)` to avoid `-wal`/`-shm` files beside the pack.
- **Not ATTACH:** Room can't verify DAO queries against attached schemas at compile time, so you'd be stuck with `@RawQuery` everywhere.

**Search: FTS4 with the `simple` tokenizer.** Tested on SQLite 3.45 with Hindi food names **[measured]**:
- FTS4 `simple` keeps whole words (`चावल, पनीर, टिक्का, मसाला`). `चा*` matched only `चावल`.
- FTS4 `unicode61` and **FTS5's default** split words at matras and viramas (tokens like `च`, `वल`, `पन`). `चा*` wrongly matched `चिकन करी`, and FTS5's default also matched `चना मसाला`. FTS5's `unicode61` defaults to token categories `"L* N* Co"`, so the `Mc`/`Mn` vowel signs act as separators (https://sqlite.org/fts5.html).
- FTS5 with `tokenize="unicode61 categories 'L* N* Co M*'"` works. But Android's framework SQLite has no FTS5 ("no such module: FTS5"), so it needs `BundledSQLiteDriver` (https://slack-chats.kotlinlang.org/t/34195444/room-3-with-fts5), which adds about 1 MB per ABI of native code. **Not worth it.**
- So use Room `@Fts4(contentEntity = Food::class)`. The default tokenizer is `simple`, and external content saves space.
- Columns: `name_en`, `name_hi`, `name_hi_latn` (transliteration such as "paneer tikka"), and `aliases` ("aloo alu potato batata").
- Query with `term*` on each word, and rank by match plus a `popularity` column.
- `simple` folds ASCII case only, which is fine for English and Hindi.
- **(verify)** Run the same Hindi test under Robolectric and on a phone, because Android's SQLite build may differ.

**Size [measured, synthetic 20k foods, English + Hindi names, 7 nutrient columns]:** 2.0 MB table, 3.0 MB with external-content FTS4, **1.7 MB gzipped** for download. A realistic India-focused pack (IFCT plus about 10 to 20k common or branded items) should be 1 to 3 MB to download and 2 to 6 MB on disk.

---

## Sources
- https://developer.android.com/guide/playcore/feature-delivery
- https://developer.android.com/guide/playcore/feature-delivery/on-demand
- https://developer.android.com/reference/com/google/android/play/core/release-notes-feature_delivery
- https://developer.android.com/guide/playcore/license
- https://developer.android.com/guide/app-bundle/test
- https://developer.android.com/tools/bundletool
- https://developer.android.com/guide/playcore/asset-delivery
- https://github.com/google-ai-edge/mediapipe/issues/6291
- firebase-android-sdk `transport/` sources (git clone of github.com/firebase/firebase-android-sdk, commit d2f49144, files named above)
- https://developer.android.com/privacy-and-security/security-config
- https://support.google.com/googleplay/android-developer/answer/10787469
- https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running
- https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases
- https://github.com/ashitakaze/jsdelivr (mirror of the jsDelivr README, limits section)
- https://raw.githubusercontent.com/jsdelivr/data.jsdelivr.com/HEAD/README.md
- https://developers.cloudflare.com/pages/platform/limits/
- https://docs.github.com/en/pages/getting-started-with-github-pages/github-pages-limits
- https://developer.android.com/training/data-storage/room/prepopulate
- https://sqlite.org/fts5.html
- https://slack-chats.kotlinlang.org/t/34195444/room-3-with-fts5
- Measurements: release-6 AAB (`kinetry-0.1.0-release-6.aab`, asset 921751460): zip entry sizes, manifest strings, `strings` on `libmediapipe_tasks_jni.so`; local Python sqlite3 3.45.1 FTS tests.
