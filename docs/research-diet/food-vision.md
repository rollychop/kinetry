# Food photo recognition and barcode scanning: on-device research for Kinetry

Date: 22 Dec 2026. Scope: food logging from a photo, done fully on the device. Models may be downloaded on first use. Nothing is ever uploaded.
Legend: **(verified)** means read from source code or an official page in this session. **(unverified)** means my estimate or a third-party claim. Check these before shipping.

---

## TL;DR

- **v1 model: TinyCLIP ResNet-19M/Text-19M (LAION-400M) from Microsoft, MIT licence.** Use it as a zero-shot embedder. Only the **image tower** goes on the phone (int8 TFLite, about 20 MB). Text embeddings for our own dish list (English and Hindi names mapped to English prompts) are computed once in CI and shipped as a small float16 matrix (about 1–2 MB). Run it through the **MediaPipe Image Embedder** the app already has, so no new runtime is needed. The whole download is about 22–25 MB, which fits the 30 MB budget.
- **Accuracy, honestly:** expect about 35–55 % top-1 and 65–85 % top-5 on common Indian home dishes **(unverified estimate)**. That is why the user **always confirms**: show top-5 chips, a search box, and "recent/frequent" items. Then personalise on the device by storing embeddings of confirmed photos locally. Accuracy on repeat meals should improve a lot this way.
- **Plan B (smaller, fixed labels):** the Google AIY `food_V1` classifier (MobileNet V1, 2,023 dishes plus background, about 100 of them Indian). It is said to be Apache-2.0 (licence check pending, see §1.2). It misses dosa, roti/chapati, naan, poha and pav bhaji.
- **Rejected:** MobileCLIP/MobileCLIP2 (Apple licence is research-only), Ultralytics YOLO (AGPL-3.0), SigLIP2-B and OpenCLIP B/32 (licences fine, but too large: 90–185 MB), and anything fine-tuned on Food-101, UEC, ISIA, Khana or Kaggle Indian sets (non-commercial or no licence).
- **Barcode:** zxing-cpp (`io.github.zxing-cpp:android`, Apache-2.0) with CameraX `ImageAnalysis`. Avoid ML Kit: it is closed source and sends diagnostics.
- **Telemetry fix (critical once INTERNET is added):** in the app manifest, add `tools:node="remove"` to the `com.google.android.datatransport.runtime.backends.TransportBackendDiscovery` service. The datatransport backend registry then finds no backend, and the uploader **deletes event batches locally** instead of sending them. I verified this in the datatransport source. Keep the scheduler service and receiver. **Do not** exclude the datatransport jars in Gradle. As a belt-and-braces layer, add a network-security-config with a bogus pin for the logging hosts. CI must assert the merged manifest, and a real-phone traffic check must confirm. Details in §5.

---

## 1. On-device options

### 1.1 MediaPipe Image Classifier / Image Embedder
- Library: `com.google.mediapipe:tasks-vision` (already in app, 1.4.0). Code is Apache-2.0. Both tasks accept **custom TFLite models with metadata**, so we can reuse them and add no new runtime.
- Stock classifier models: EfficientNet-Lite0/Lite2 on ImageNet-1k (1,000 classes, only a few foods). Lite0 int8 is 10 ms CPU on a Pixel 6. These are useless for dish recognition. https://developers.google.com/edge/mediapipe/solutions/vision/image_classifier
- Stock embedder: MobileNetV3 (ImageNet). Its features are generic. It could back a personal "photos I logged before" kNN, but it can't name unseen dishes.
- Telemetry: every task goes through `TaskRunner` → `TasksStatsLogger` (see §5). So the classifier and embedder log exactly like the pose landmarker.

### 1.2 Google AIY `food_V1` (TF Hub, now Kaggle)
- URLs: https://tfhub.dev/google/aiy/vision/classifier/food_V1/1 (redirects to https://www.kaggle.com/models/google/aiy/tensorFlow1/vision-classifier-food-v1/1), with a TFLite variant at https://tfhub.dev/google/lite-model/aiy/vision/classifier/food_V1/1. Labelmap: https://www.gstatic.com/aihub/tfhub/labelmaps/aiy_food_V1_labelmap.csv
- **Labels (verified from labelmap):** 2,024 rows (IDs 0–2023, with 0 = `__background__`). About 100 are Indian: Hyderabadi biryani, dal makhani, rajma, chana masala, kadhi, sambar, khichdi, chole bhature, palak/shahi paneer, paneer tikka, butter chicken, aloo paratha, samosa, pakora, kachori, dhokla, idli, dahi vada, upma, misal, gulab jamun, jalebi, kheer, rasgulla and others. **Missing:** dosa, uttapam, naan, roti/chapati, poha, pav bhaji, plain vada, korma, plain dal/rice.
- Architecture: MobileNet V1, 224×224 (https://github.com/thecodemancer/Food-Classification-Model). Size about 5 MB if uint8-quantised **(unverified)**.
- **Licence: Apache-2.0 per a third-party mirror that says the licence is embedded in the TFLite metadata (https://github.com/iCanOzcan/Disiplin-ai-models/releases/tag/aiy-food-v1). The Kaggle page text could not be read, and tfhub.dev/gstatic were blocked from this box. Before use, check this in CI by reading the TFLite metadata licence field.** Google's AIY Vision Kit classifiers were generally released under Apache-2.0. The training data is unknown (Google internal).
- Accuracy is not published. Community reports are mixed **(unverified)**.

### 1.3 MobileNetV3 / EfficientNet-Lite fine-tuned on Food-101
- The architectures and ImageNet weights are Apache-2.0, but **Food-101 is not cleared for commercial use** (§2). A Food-101 fine-tune gets about 80–88 % on Food-101's 101 Western classes and does nothing for Indian dishes. **Not recommended.**

### 1.4 CLIP-style open-vocabulary models

| Model | Licence (weights) | Image tower | Verdict |
|---|---|---|---|
| **TinyCLIP** (Microsoft) ResNet-19M/Text-19M, LAION-400M | **MIT** (verified: https://github.com/microsoft/Cream/blob/main/TinyCLIP/LICENSE, model card https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M) | 19M params, about 20 MB int8 | **Pick.** IN-1k zero-shot 56.4 %. Checkpoints are on GitHub releases (https://github.com/wkcn/TinyCLIP-model-zoo/releases/tag/checkpoints) |
| TinyCLIP ViT-22M/32 (auto), LAION-400M | MIT | 22M, about 22 MB int8 | Alternative, 53.7 % IN-1k. Benchmark it against ResNet-19M |
| TinyCLIP ViT-40M/32, ViT-45M/32 (LAION+YFCC) | MIT | 40–45M, about 40–45 MB int8 | Better (59.8–62.7 %) but over budget |
| TinyCLIP ViT-8M/16 | MIT | 8M, about 8 MB | Too weak (41.1 %) |
| MobileCLIP / MobileCLIP2 (Apple) | **Apple ML Research Model licence: "exclusively for Research Purposes… does not include… use in any commercial product"** (verified: https://github.com/apple/ml-mobileclip, LICENSE_MODELS) | 11–86M | **Not allowed** for a paid Play app |
| SigLIP2 base patch16-224 (Google) | Apache-2.0 (https://huggingface.co/google/siglip2-base-patch16-224) | about 93M; LiteRT fp16 file is 185 MB (https://huggingface.co/litert-community/SigLIP2-base-patch16-224) | Too big. Could serve as a CI-side "teacher" to distil a small student later (v2) |
| OpenCLIP ViT-B/32 (LAION-2B) | MIT | about 88M, about 88 MB int8 | Too big |
| OpenAI CLIP RN50 / B/32 | MIT (code and weights) | 38M / 88M | Over budget. Its trained data isn't public |

Note on training data: TinyCLIP weights are MIT, but they were distilled on LAION-400M / YFCC-15M (web-scraped). Shipping MIT weights is the usual commercial practice. Still, list them in THIRD_PARTY_LICENSES and the privacy page.

### 1.5 YOLO food detectors
- Ultralytics YOLOv5/v8/11 and their "food" fine-tunes on Roboflow are **AGPL-3.0**. A closed Play app would need the paid Ultralytics licence. **Avoid.** Most Roboflow food datasets also reuse scraped images. Multi-item plates (thali) are a v2 problem. Handle them with "add another item" after the first confirm.

---

## 2. Dataset licences (for training or fine-tuning)

| Dataset | Licence / terms | Commercial training? |
|---|---|---|
| Food-101 (ETH, 101k images from Foodspotting) | HF card: licence "unknown". "Any use beyond scientific fair use must be negociated with the respective picture owners" (https://huggingface.co/datasets/ethz/food101) | **No** |
| UECFOOD-100/256, UECFoodPix | UEC: "can be used only for non-commercial research purpose" (stated for UECFoodPix, https://mm.cs.uec.ac.jp/uecfoodpix/). UEC-256's own page is the same family **(UEC-256 terms not read directly; treat as research-only)** | **No** |
| ISIA Food-500 (ICT/CAS, 2020, https://arxiv.org/abs/2008.05655) | Released for research. No commercial licence found **(unclear, treat as no)** | **No** |
| Khana (2025, 80 Indian dishes, about 131k images, https://arxiv.org/abs/2509.06006) | Images crawled from search engines and Swiggy/Zomato listings. **No dataset licence stated** (the CC BY-NC-ND on arXiv covers the paper only) | **No** (no rights from photo owners) |
| Kaggle "Indian Food Classification" (20 classes, l33tc0d3r; mirror https://huggingface.co/datasets/rajistics/indian_food_images) | No licence. "All the images are extracted from google" | **No** |
| Other Kaggle IndianFood10/80/101 and Roboflow Indian sets | Usually scraped. The licence field is often "CC0" or "unknown", set by the uploader, who doesn't own the photos | **No** (unclear title) |

Bottom line: there is **no permissively licensed Indian food image dataset** that can safely train a commercial model. Whether a model trained on non-commercial data may be used commercially is legally unsettled, so avoid it in a paid app. That is the main reason to choose **zero-shot with our own text index** and **on-device personalisation** from the user's own confirmed photos, which never leave the phone. For evaluation only, build a small test set from **Wikimedia Commons CC0/CC-BY** photos plus our own photos, kept in CI and not shipped.

---

## 3. Recommended v1 approach (commercially safe)

**Zero-shot embedding plus our dish index plus local personalisation, run in MediaPipe Image Embedder.**

1. **Model build (CI, Python, once per release):**
   - Get the TinyCLIP ResNet-19M-Text-19M-LAION400M checkpoint (GitHub release). Export the **image tower only** to TFLite with `ai-edge-torch` (Apache-2.0). Quantise weights to int8 (dynamic range), with a fp16 variant for GPU. Add TFLite metadata (input 224×224 RGB, CLIP mean/std normalisation, embedding output) with the tflite-support metadata writer, so MediaPipe `ImageEmbedder` can load it. Verify that the `ImageEmbedder` output matches PyTorch (cosine > 0.99 on 50 images).
   - Compute text embeddings with the text tower for every dish in our food DB. Use 3–5 prompt templates averaged ("a photo of {dish}", "a plate of {dish}, Indian food", "{dish} served in a bowl"...). Hindi or regional names map to English or transliterated prompts in the data file (for example "rajma chawal" becomes "kidney bean curry with rice (rajma chawal)"). L2-normalise and store as float16 `[N × D]` plus `ids` in the diet data pack. 1,500 dishes × 512 × 2 B ≈ 1.5 MB **(D is unverified; read it from the model config)**.
2. **On the device:** CameraX capture → MediaPipe `ImageEmbedder` (image mode, CPU XNNPACK; GPU delegate optional, as we do for pose) → cosine similarity against the dish matrix → softmax with temperature → **top-5 chips**. Also show: search box (the offline food DB, English and Hindi), "Recent" and "Frequent", and "Not here? Search". Never auto-log. The user must tap.
3. **Personalisation (local only):** when the user confirms dish X for a photo, store that 512-d embedding (not the photo, unless they choose to keep it) in Room. At inference, blend the zero-shot score with kNN over the user's own confirmed embeddings. This learns "my mom's dal" quickly. A "Forget my food photos" button deletes it.
4. **Size:** about 20 MB (int8 image tower) + about 1.5 MB (text matrix) ≈ **22 MB**, compressed a little in the download. Ship as an **on-demand download** from a GitHub release asset (or a Play Feature Delivery / Play Asset Delivery on-demand pack, which needs no INTERNET permission). Check SHA-256 before loading, keep it in `noBackupFilesDir`, and show size and Wi-Fi status before the download.
5. **Latency (estimates, unverified):** about 4.4 GMACs per image. A mid-range phone (Snapdragon 6/7-gen, Dimensity 7xxx) should take about 100–250 ms on CPU int8 (4 threads) and about 40–100 ms on GPU fp16. One shot per photo, so this is fine. Measure on the real-phone list.
6. **Accuracy (be honest in the UI):** published TinyCLIP results cover ImageNet/COCO/Flickr only, with **no food benchmark**. Big CLIPs reach about 80–85 % on Food-101 zero-shot. A 19M student will be lower, and fine-grained Indian dishes (dal vs sambar vs kadhi, roti vs paratha) are harder. Guess: 35–55 % top-1 and 65–85 % top-5 **(unverified)**. Gate the release on an eval: build a ≥ 30-dish × 20-photo CC/own test set and require top-5 ≥ 70 %. If ResNet-19M misses that, try ViT-22M/32, or use AIY `food_V1` as a second signal for dishes it knows (union of top-k).
7. **Portion (no fake precision):**
   - Default: the user picks **household units** (1 katori/bowl, 1 roti, 1 cup, 1 piece, 1 plate) and **S / M / L** with grams shown as an *estimate* ("≈ 150 g"), adjustable with a slider or typed grams.
   - Optional v2: a plate-size reference (the user sets their usual plate or katori diameter once) plus segmentation area. This is still a rough estimate, so label it "approximate". Never claim exact grams or calories from a photo.
   - Copy: "Calories are estimates. Check labels when you have them." No medical claims, and no shaming. Respect the diet module's disordered-eating safeguards.

**Plan B (if the size or eval gate fails):** AIY `food_V1` in MediaPipe `ImageClassifier` (about 5 MB, unverified), with a labelmap → food-DB id mapping and search for anything missing. Fixed labels, no Hindi, weaker for daily Indian staples.

---

## 4. Barcode scanning (offline)

| | zxing-cpp Android | ZXing (Java core) | ML Kit Barcode (bundled) |
|---|---|---|---|
| Licence | Apache-2.0 | Apache-2.0 | Closed, ML Kit ToS |
| Maven | `io.github.zxing-cpp:android` (3.x on Maven Central, https://central.sonatype.com/artifact/io.github.zxing-cpp/android) | `com.google.zxing:core` (maintenance mode) | `com.google.mlkit:barcode-scanning` |
| Speed / robustness | Native, fast, good on damaged or angled EAN/UPC | Slower, weaker on poor images | Very good |
| Network / telemetry | None (pure library) | None | **Sends diagnostics:** "Performance metrics (such as latency)", device info, package name, per-installation id, API config, error codes, over HTTPS. No opt-out documented (https://developers.google.com/ml-kit/android-data-disclosure) |
| Size | about 1–1.5 MB per ABI (split by App Bundle) **(unverified)** | about 0.6 MB | about 2.4 MB bundled |

**Pick zxing-cpp.** CameraX: `ImageAnalysis` with `STRATEGY_KEEP_ONLY_LATEST`, `OUTPUT_IMAGE_FORMAT_YUV_420_888` → `BarcodeReader().read(imageProxy)` (the wrapper accepts `ImageProxy` directly: https://github.com/nu-book/zxing-cpp/blob/HEAD/wrappers/android). Restrict formats to EAN-13, EAN-8, UPC-A and UPC-E for speed. Reuse the camera module already used by the pose coach. Barcode → product lookup must hit the **local cached DB** (for example an Open Food Facts India dump, ODbL; licence covered by the data-source worker). Never query an API with the barcode.

---

## 5. Telemetry: stop MediaPipe metrics once INTERNET is added (critical)

### 5.1 What sends data
- Since 0.10.22 the published MediaPipe binaries contain usage logging. The maintainer: telemetry is "being rolled out on all platforms", covered by the ToS, "will never send any input data", and Google won't add an API to disable it. Suggested workarounds: build from source, block the host, or pin an old version (https://github.com/google-ai-edge/mediapipe/issues/6291).
- Android: the published AAR is built with `--define ENABLE_TASKS_USAGE_LOGGING=1`, which adds `transport-api`, `transport-backend-cct` and `transport-runtime` (verified: `mediapipe/tasks/java/com/google/mediapipe/tasks/mediapipe_tasks_aar.bzl` lines 256–259). The open-source build uses `TasksStatsDummyLogger`, and the real logger is internal (verified: `mediapipe/tasks/java/com/google/mediapipe/tasks/core/BUILD`). All tasks (pose, classifier, embedder) log through `TaskRunner`.
- datatransport CCT endpoints (verified, decoded from `CCTDestination.java`): `https://firebaselogging.googleapis.com/v0cc/log/batch?format=json_proto3` and legacy `https://firebaselogging-pa.googleapis.com/v1/firelog/legacy/batchlog`. Python builds were seen calling `play.googleapis.com` (clearcut).
- Today Kinetry is safe only because `INTERNET` and `ACCESS_NETWORK_STATE` are stripped with `tools:node="remove"` (app/src/main/AndroidManifest.xml). **Adding INTERNET for downloads re-enables uploads.**

### 5.2 Manifest components (transport-runtime / backend-cct, Firebase repo `transport/`, v5.0.x; verified from source)
- `com.google.android.datatransport.runtime.backends.TransportBackendDiscovery` (service, exported=false). backend-cct adds `<meta-data android:name="backend:com.google.android.datatransport.cct.CctBackendFactory" android:value="cct"/>` to it, plus INTERNET and ACCESS_NETWORK_STATE.
- `com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService` (service, `BIND_JOB_SERVICE`)
- `com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver` (receiver)

### 5.3 The fix (layer 1, primary): remove the backend discovery service
```xml
<!-- app/src/main/AndroidManifest.xml, inside <application> -->
<service
    android:name="com.google.android.datatransport.runtime.backends.TransportBackendDiscovery"
    tools:node="remove" />
```
Why it works (verified in `MetadataBackendRegistry.java` and `Uploader.java`): the registry reads backends from that service's meta-data. With the service gone, `getServiceInfo` throws `NameNotFoundException`, which is caught → "returning empty list of transport backends". In `Uploader.logAndUpdateState`, `backend == null` → `"Unknown backend for %s, deleting event batch for it..."` → events are marked sent and deleted locally. **No HTTP request is ever built.** Nothing throws, so MediaPipe keeps working. (The alternative is removing only the `backend:…CctBackendFactory` meta-data with `tools:node="remove"`, which has the same effect.)

**Do not remove** `JobInfoSchedulerService` or `AlarmManagerSchedulerBroadcastReceiver`. `JobInfoScheduler.schedule()` calls `JobScheduler.schedule()` for that component, and Android throws `IllegalArgumentException` for an undeclared job service, a crash risk **(inferred from source)**. They are harmless: when they run, they only delete batches.

### 5.4 Layer 2 (belt and braces): network security config with a bogus pin
```xml
<!-- res/xml/network_security_config.xml; android:networkSecurityConfig on <application> -->
<network-security-config>
  <base-config cleartextTrafficPermitted="false" />
  <domain-config cleartextTrafficPermitted="false">
    <domain includeSubdomains="true">firebaselogging.googleapis.com</domain>
    <domain includeSubdomains="true">firebaselogging-pa.googleapis.com</domain>
    <domain includeSubdomains="true">play.googleapis.com</domain>
    <domain includeSubdomains="true">firebase-settings.crashlytics.com</domain>
    <pin-set>
      <!-- deliberately wrong pin: every TLS handshake to these hosts fails -->
      <pin digest="SHA-256">AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=</pin>
    </pin-set>
  </domain-config>
</network-security-config>
```
datatransport uses `HttpURLConnection`, which honours NSC pins. Network security config can't *block* a host, but a pin mismatch fails the handshake **(should work, verify on a phone)**. Note that `play.googleapis.com` is not used by Play Billing or Play Asset Delivery inside our process (those use IPC to the Play Store app), so pinning it is safe **(verify)**.

### 5.5 Layer 3: our own downloader
Put all downloads in one `:core:download` class with a **host allowlist** (`github.com`, `objects.githubusercontent.com`, `release-assets.githubusercontent.com`, and the data CDN we choose), a SHA-256 check per file, GET only, no cookies, a fixed generic User-Agent, and no query parameters carrying device or user info. A lint/detekt rule should ban other `URL.openConnection` or OkHttp use in the app. Better still: deliver the model as a **Play Asset Delivery on-demand pack**, which needs no INTERNET permission at all. Keep INTERNET only for the public food-data cache.

### 5.6 What NOT to do
- **Don't exclude datatransport in Gradle** (`exclude group: "com.google.android.datatransport"`). MediaPipe's internal logger is compiled against it, so this risks `NoClassDefFoundError` when a task is created **(unverified, likely)**. Check with `unzip -p tasks-core-1.4.0.aar classes.jar > c.jar && javap -c -classpath c.jar com.google.mediapipe.tasks.core.logging.*` and look for `datatransport` / `CCTDestination` references. Only if the logger catches `Throwable` could exclusion be safe, and that is not worth the risk.
- Don't pin MediaPipe ≤ 0.10.21. It lacks 16 KB page-size support, which Play requires.
- Don't rely on R8 `-assumenosideeffects` on `com.google.android.datatransport.Transport.send/schedule` alone. It may work but is fragile across versions. An optional layer 4 is fine only if tests pass.
- Avoid ML Kit (same diagnostics, closed source).

### 5.7 Verification (must be in CI and the real-phone checklist)
1. **CI unit test:** parse `app/build/intermediates/merged_manifests/release/.../AndroidManifest.xml` and assert that **no** `TransportBackendDiscovery` service and **no** `backend:com.google.android.datatransport.cct.CctBackendFactory` meta-data are present. Fail the build otherwise. Also assert that `android:networkSecurityConfig` is set.
2. **Instrumented test:** `packageManager.getServiceInfo(ComponentName(ctx, "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery"), GET_META_DATA)` must throw `NameNotFoundException`. Run a PoseLandmarker plus ImageEmbedder on a test image and assert results (MediaPipe still works).
3. **Real phone:** run PCAPdroid (no root) or a mitmproxy Wi-Fi capture during a 10-minute coach session plus 5 food photos. Expect zero connections except allowlisted download hosts during a deliberate download. Then `adb shell dumpsys netstats detail | grep <uid>` before and after. `adb logcat -s TransportRuntime Uploader BackendRegistry` should show "Unknown backend … deleting event batch".
4. Play **Data safety**: if all of the above holds, "no data collected or shared" stays truthful. Downloads from GitHub expose only IP and User-Agent to GitHub as normal HTTP, which is not data the app collects. Say so in the privacy policy.
5. **Open point for the owner:** MediaPipe's ToS says the SDK sends metrics. Neutralising it follows the maintainer's own "block the host" suggestion, but I couldn't confirm that the ToS allows disabling it. Note this in docs/release-checklist.md.

---

## Sources
- MediaPipe telemetry issue: https://github.com/google-ai-edge/mediapipe/issues/6291
- MediaPipe AAR build rule and logging config: https://github.com/google-ai-edge/mediapipe/blob/master/mediapipe/tasks/java/com/google/mediapipe/tasks/mediapipe_tasks_aar.bzl and .../tasks/core/BUILD
- Firebase datatransport source (manifests, MetadataBackendRegistry, Uploader, CCTDestination): https://github.com/firebase/firebase-android-sdk/tree/main/transport
- MediaPipe Image Classifier models: https://developers.google.com/edge/mediapipe/solutions/vision/image_classifier
- TinyCLIP: https://github.com/microsoft/Cream/tree/main/TinyCLIP, https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M, paper https://arxiv.org/abs/2309.12314
- MobileCLIP licence: https://github.com/apple/ml-mobileclip (LICENSE_MODELS)
- SigLIP2: https://huggingface.co/google/siglip2-base-patch16-224, https://huggingface.co/litert-community/SigLIP2-base-patch16-224
- AIY food_V1: https://tfhub.dev/google/aiy/vision/classifier/food_V1/1, labelmap https://www.gstatic.com/aihub/tfhub/labelmaps/aiy_food_V1_labelmap.csv, licence claim https://github.com/iCanOzcan/Disiplin-ai-models/releases/tag/aiy-food-v1
- Food-101: https://huggingface.co/datasets/ethz/food101
- UEC: https://mm.cs.uec.ac.jp/uecfoodpix/
- ISIA Food-500: https://arxiv.org/abs/2008.05655
- Khana: https://arxiv.org/abs/2509.06006
- Kaggle Indian food (mirror): https://huggingface.co/datasets/rajistics/indian_food_images
- ML Kit data disclosure: https://developers.google.com/ml-kit/android-data-disclosure
- zxing-cpp Android: https://github.com/nu-book/zxing-cpp/blob/HEAD/wrappers/android, https://central.sonatype.com/artifact/io.github.zxing-cpp/android

Not reached from this box: Kaggle model pages (no licence text in the fetch), tfhub.dev, gstatic and dl.google.com (blocked), and Maven Central (rate-limited, so the tasks-core 1.4.0 AAR itself was not inspected). One GitHub PR comparing food models (https://github.com/ericxu1070/workout-tracker/pull/104) could not be read because of the fetch service's rate limit.
