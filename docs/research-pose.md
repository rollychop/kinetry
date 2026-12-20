# On-device pose estimation for the fitness app

Researched 2026-12-20. Every version, URL and hash below was checked that day unless marked **(estimate)** or **(not verified)**.
Target: Kotlin + Jetpack Compose + CameraX, sold on Google Play (paid unlock), offline, camera frames never leave the device.

---

## 0. TL;DR

- **Use MediaPipe Tasks Pose Landmarker, `pose_landmarker_lite.task`, bundled in `app/src/main/assets`, `RunningMode.LIVE_STREAM`.** Your lean is right. The library and the model are both Apache 2.0, commercial use is fine, there are 33 landmarks including heels and toes, it needs no Play services, and the latest release is `com.google.mediapipe:tasks-vision:1.4.0` (15 Dec 2026).
- **One catch you must handle: telemetry.** Since 0.10.22, MediaPipe Tasks sends usage and performance **metrics** (not images) to Google, and Google won't add an API to turn it off. The MediaPipe ToS makes *you* responsible for getting users' informed consent. For a "nothing leaves your phone" app, remove the `INTERNET` permission in the merged manifest, then check that no traffic goes out (see §2.3).
- **Reject ML Kit Pose.** It is closed source under the ML Kit ToS, has been beta since 2022, hasn't had a release since Aug 2024, and it also sends metrics.
- **Keep MoveNet as the fallback only.** It is Apache 2.0, but it has 17 keypoints with no heels or toes, and you would write all the pre- and post-processing yourself.

---

## 1. Options compared

### 1.1 MediaPipe Tasks: Pose Landmarker (BlazePose GHUM 3D)

| Item | Value |
|---|---|
| Library | `com.google.mediapipe:tasks-vision` **1.4.0** (Google Maven, released 2026-12-15). It pulls in `com.google.mediapipe:tasks-core:1.4.0` (33.3 MB AAR with the native libs for all ABIs). Sources: https://mvnrepository.com/artifact/com.google.mediapipe/tasks-vision/1.4.0 and https://mvnrepository.com/artifact/com.google.mediapipe/tasks-core/1.4.0. The official sample's version catalog also pins `mediapipeTasksVision = "1.4.0"`: https://github.com/google-ai-edge/mediapipe-samples/blob/main/examples/pose_landmarker/android/gradle/libs.versions.toml |
| Library licence | **Apache License 2.0**: https://github.com/google-ai-edge/mediapipe/blob/master/LICENSE (no NOTICE file in the repo root) |
| Library terms | **MediaPipe APIs Terms of Service**: https://developers.google.com/edge/mediapipe/legal/tos (last modified 2026-04-07). Privacy notice: https://developers.google.com/edge/mediapipe/solutions/privacy |
| Model licence | **Apache License 2.0**, per the model card "Model Card BlazePose GHUM 3D" (dated 16 Apr 2021): https://storage.googleapis.com/mediapipe-assets/Model%20Card%20BlazePose%20GHUM%203D.pdf. The card lists **"Fitness and repetition counting"** as an intended use. It lists as out of scope: multiple people, a person more than about 4 m (14 ft) away, the head not visible, metric depth, surveillance or identity recognition. |
| Commercial use | **Yes** (Apache 2.0 for code and model). The ToS adds the metrics-consent duty (see §2.3). |
| Models | Lite 5,777,746 B (5.5 MiB), Full 9,398,198 B, Heavy 30,664,242 B (HTTP HEAD on the GCS URLs below). Input: detector 224×224×3, landmarker 256×256×3, float16. |
| Model URLs | Official page now links Hugging Face: `https://huggingface.co/litert-community/MediaPipe-PoseLandmarker-Lite/resolve/main/pose_landmarker_lite.task` (model card https://huggingface.co/litert-community/MediaPipe-PoseLandmarker-Lite). The long-standing GCS URL still serves **byte-identical** files: `https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task`. SHA-256 = `59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a` (I hashed it, and it matches the hash Google's own sample pins for the HF URL). Guide: https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker |
| Output | 33 landmarks per pose: `x, y` normalised [0,1] to image width/height, `z` (relative depth, hip-midpoint origin, "not metric but up to scale"), plus `visibility` and `presence` in [0,1]. Also `worldLandmarks()` in metres, origin at the hip centre. Optional segmentation mask. |
| Play services | **Not needed.** Everything is bundled in the APK. |
| APK impact | Model 5.5 MiB (store uncompressed) + native lib. **(estimate)** About +10–15 MB on an arm64 device after Play's per-ABI split. Measure with APK Analyzer. |
| Speed | Model card, Pixel 3: Lite about 44 FPS CPU (XNNPack) / about 49 FPS GPU. Full about 18 / 40. Heavy about 4 / 19. **(estimate)** End-to-end on a 2023–24 mid-range phone, including RGBA→Bitmap→rotate: about 20–30 FPS with Lite on CPU. |
| minSdk | **28** (Android setup guide: "Android SDK version 28 or higher (`minSdk = 28`)": https://developers.google.com/edge/mediapipe/solutions/setup_android). The official sample also uses minSdk 28 and compile/targetSdk 36. |
| Notes | 16 KB page-size support was added in v0.10.26, so 1.4.0 is fine for Play's 16 KB requirement. In 1.x, `tasks-vision` lists `litertlm-android` as an **optional** dependency, so it is not pulled in. |

### 1.2 ML Kit Pose Detection (base / accurate)

| Item | Value |
|---|---|
| Library | `com.google.mlkit:pose-detection:18.0.0-beta5` and `com.google.mlkit:pose-detection-accurate:18.0.0-beta5`, both last updated **2024-08-07** (https://developers.google.com/ml-kit/release-notes, https://mvnrepository.com/artifact/com.google.mlkit/pose-detection) |
| Library licence | **Proprietary / closed source**, under the **ML Kit Terms of Service** (https://developers.google.com/ml-kit/terms), which incorporate the Google APIs ToS. No reverse engineering, and "machine learning models will be considered related software." Only the docs (CC-BY 4.0) and code samples (Apache 2.0) are open. |
| Model licence | Not separately licensed. The model is part of the SDK under the same ToS. Model card: https://developers.google.com/static/ml-kit/images/vision/pose-detection/pose_model_card.pdf |
| Commercial use | Allowed under the Google APIs ToS, but **beta**: "not subject to any SLA or deprecation policy" and changes "may break backward compatibility." |
| Telemetry | The SDK contacts Google for updates and sends performance/usage metrics. "You are responsible for informing users…" |
| Output | 33 landmarks (same topology as BlazePose), with `inFrameLikelihood` instead of visibility/presence. Experimental z. |
| Play services | **Not needed.** It is a bundled library, statically linked. |
| APK impact | Base about **10.1 MB**, accurate about **13.3 MB** (https://developers.google.com/ml-kit/vision/pose-detection/android) |
| Speed | Base about 30 FPS on Pixel 4 (and on Pixel 3XL). Accurate about 23 FPS CPU / 30 FPS GPU on Pixel 3XL. |
| minSdk | **23** |
| Verdict | ✗ Closed source, stalled beta, and no advantage over MediaPipe, which wraps the same BlazePose family. |

### 1.3 MoveNet SinglePose Lightning / Thunder on LiteRT (TFLite)

| Item | Value |
|---|---|
| Runtime library | `com.google.ai.edge.litert:litert` **2.4.2** (2026-12-10), **Apache 2.0** (https://mvnrepository.com/artifact/com.google.ai.edge.litert/litert). Whether LiteRT itself sends any telemetry was **not verified**. |
| Model licence | **Apache License 2.0**, per the "MoveNet.SinglePose Model Card": https://storage.googleapis.com/movenet/MoveNet.SinglePose%20Model%20Card.pdf. Its intended users include "fitness/physical movement" apps. Best range is 3–6 ft from the camera. |
| Commercial use | Yes |
| Model URLs | Kaggle (the successor to TF Hub): https://www.kaggle.com/models/google/movenet/tfLite/singlepose-lightning-tflite-int8/1 (variants: lightning/thunder × int8/float16). Legacy TF Hub URLs (redirect to Kaggle) are listed at https://www.tensorflow.org/hub/tutorials/movenet, e.g. `https://tfhub.dev/google/lite-model/movenet/singlepose/lightning/tflite/float16/4?lite-format=tflite`. Kaggle could not be reached from this dev box. |
| Sizes / speed (Pixel 5) | Lightning FP16 4.8 MB, 60 ms CPU-4T / 25 ms GPU. Lightning INT8 2.9 MB, 52 / 28 ms. Thunder FP16 12.6 MB, 155 / 45 ms. Thunder INT8 7.1 MB, 100 / 52 ms. Source: https://www.tensorflow.org/lite/examples/pose_estimation/overview |
| Output | **17 COCO keypoints**, `[1,1,17,3]` = (y, x, score). Input 192×192 (Lightning) or 256×256 (Thunder), uint8. **No heels, no foot index, no z, no world coordinates.** |
| Play services | Not needed with standalone LiteRT. (LiteRT in Play services is an option, but it needs GMS.) |
| minSdk | LiteRT minSdk **not verified** (historically 21+). |
| Verdict | Usable fallback, but you would write the cropping/ROI tracking, letterboxing and decoding yourself, and it gives up heel and foot data. Choose it only if you must avoid MediaPipe's telemetry *and* can't strip `INTERNET`. |

### 1.4 Side-by-side

| | MediaPipe PL Lite | ML Kit base | MoveNet Lightning |
|---|---|---|---|
| Code licence | Apache 2.0 | Proprietary ToS | Apache 2.0 (LiteRT) |
| Model licence | Apache 2.0 | ToS | Apache 2.0 |
| Keypoints | 33 + world 3D | 33 | 17 |
| Visibility score | visibility + presence | inFrameLikelihood | score |
| Maintenance | Active (1.4.0, Dec 2026) | Beta, last 2024 | Model frozen 2021; runtime active |
| Sends metrics to Google | Yes (since 0.10.22) | Yes | Not verified |
| minSdk | 28 | 23 | ~21 (not verified) |
| Integration effort | Low | Low | High |

---

## 2. Recommendation

### 2.1 Decision
**Confirmed: MediaPipe Pose Landmarker Lite, bundled `.task`, `LIVE_STREAM`, `numPoses = 1`, CPU delegate by default with an opt-in GPU delegate (fall back to CPU if creation throws).** Reasons:
- Apache 2.0 for both the library and the model, and the model card explicitly lists fitness and rep counting as intended uses.
- Heels (29/30) and foot index (31/32) are needed for heel-lift and plank/bridge foot checks. MoveNet lacks them.
- `worldLandmarks()` gives metric 3D angles that are less sensitive to camera position, which helps when the camera is roughly but not exactly side-on.
- Lite is fast enough. Full (9 MB) is optional later as a "high accuracy" setting on fast phones. Heavy is too slow for live use.
- minSdk 28 covers about 90%+ of active Play devices. **(estimate)** Check the current API distribution in Android Studio's "New Project" chooser.

### 2.2 Bundling the model
Options, best first:

1. **Commit it to the repo** (`app/src/main/assets/pose_landmarker_lite.task`, 5.5 MiB, Apache 2.0). This is the simplest and fully reproducible, and the cloud dev box doesn't need network access to build.
2. **CI download step with a pinned hash** (GitHub Actions). Use the versioned GCS path (`/1/`), not `/latest/`:

```yaml
      - name: Fetch pose model (Apache-2.0, BlazePose GHUM Lite)
        run: |
          mkdir -p app/src/main/assets
          curl -fsSL --retry 3 -o app/src/main/assets/pose_landmarker_lite.task \
            https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task
          echo "59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a  app/src/main/assets/pose_landmarker_lite.task" | sha256sum -c -
```
(Optionally wrap it in `actions/cache` keyed on the hash.)

3. **Gradle task** (our own version, modelled on the Apache-2.0 `download_tasks.gradle.kts` in google-ai-edge/mediapipe-samples). Put this in `app/build.gradle.kts`:

```kotlin
import java.net.URI
import java.security.MessageDigest

val poseModel = layout.projectDirectory.file("src/main/assets/pose_landmarker_lite.task").asFile
val poseModelUrl = "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task"
val poseModelSha256 = "59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a"

fun sha256(f: File): String = MessageDigest.getInstance("SHA-256").let { md ->
    f.inputStream().use { s -> val b = ByteArray(8192); while (true) { val n = s.read(b); if (n <= 0) break; md.update(b, 0, n) } }
    md.digest().joinToString("") { "%02x".format(it) }
}

val downloadPoseModel by tasks.registering {
    outputs.file(poseModel)
    onlyIf { !poseModel.exists() || sha256(poseModel) != poseModelSha256 }
    doLast {
        poseModel.parentFile.mkdirs()
        val tmp = File(poseModel.path + ".tmp")
        URI(poseModelUrl).toURL().openStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        val got = sha256(tmp)
        if (got != poseModelSha256) { tmp.delete(); throw GradleException("pose model sha256 mismatch: $got") }
        tmp.renameTo(poseModel)
    }
}
tasks.named("preBuild") { dependsOn(downloadPoseModel) }

android {
    androidResources { noCompress += listOf("task", "tflite") }   // the official sample does the same
}
```
Note: `storage.googleapis.com` was reachable from this dev box. `huggingface.co`, `dl.google.com` and `kaggle.com` were not.

### 2.3 The telemetry issue (important for "offline / nothing leaves the device")
- GitHub issue "Mediapipe now includes undocumented telemetry" (https://github.com/google-ai-edge/mediapipe/issues/6291): versions 0.10.22–0.10.35 send data to `play.googleapis.com` ("clearcut"). The maintainer says it "will never send any input data" and "We are not adding an official API to disable this data collection." Their suggested workarounds are building from source, blocking the host, or pinning ≤0.10.21.
- The ToS and privacy notice confirm that MediaPipe Solution APIs "send metrics about the performance and utilization of the APIs in your app to Google." These cover engagement, usage and performance, application and input **metadata**, and system environment. "You are responsible for obtaining informed consent from your app users… as required by applicable law."
- `tasks-core:1.4.0` depends on `com.google.android.datatransport:transport-api/-runtime/-backend-cct`, which is Google's Firelog/Clearcut transport.
- **Pinning 0.10.21 is not a good fix.** It predates the 16 KB page-size support (0.10.26) that Play requires for new apps targeting Android 15+.

**What to do:**
1. Don't request network at all. In `AndroidManifest.xml`:
   ```xml
   <uses-permission android:name="android.permission.INTERNET" tools:node="remove"/>
   <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" tools:node="remove"/>
   ```
   Then check `app/build/intermediates/merged_manifests/.../AndroidManifest.xml` for no `INTERNET`. Run once with a proxy or `adb shell dumpsys netstats` and confirm zero traffic for the app UID. **(not verified)** I expect datatransport's manifest to add `INTERNET`. Without it, uploads fail quietly (in 0.10.35, failures were being logged as "Failed to send to clearcut"). Test that 1.4.0 doesn't crash.
2. A paid unlock through Play Billing goes over IPC to the Play Store app, so the app itself should not need `INTERNET`. **(verify)** Check this in the merged manifest when you add `com.android.billingclient:billing`. A paid-upfront app needs nothing at all.
3. Play **Data safety** form: with no network permission, you can truthfully declare that no data is collected or shared. If you ever keep `INTERNET` (ads, sync, crash reporting), you must disclose the MediaPipe metrics and show a consent notice.
4. Privacy policy wording: "Pose detection runs entirely on your device using Google MediaPipe. Camera frames are never stored or transmitted. The app has no internet permission."

---

## 3. Landmarks, visibility and presence

BlazePose 33-point topology (https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker):

| idx | name | idx | name | idx | name |
|---|---|---|---|---|---|
| 0 | nose | 11 | left_shoulder | 23 | left_hip |
| 1 | left_eye_inner | 12 | right_shoulder | 24 | right_hip |
| 2 | left_eye | 13 | left_elbow | 25 | left_knee |
| 3 | left_eye_outer | 14 | right_elbow | 26 | right_knee |
| 4 | right_eye_inner | 15 | left_wrist | 27 | left_ankle |
| 5 | right_eye | 16 | right_wrist | 28 | right_ankle |
| 6 | right_eye_outer | 17 | left_pinky | 29 | left_heel |
| 7 | left_ear | 18 | right_pinky | 30 | right_heel |
| 8 | right_ear | 19 | left_index | 31 | left_foot_index |
| 9 | mouth_left | 20 | right_index | 32 | right_foot_index |
| 10 | mouth_right | 21 | left_thumb | | |
| | | 22 | right_thumb | | |

"Left" and "right" are the **subject's anatomical** sides.

- **visibility** (model card): the probability that the keypoint is *inside the frame and not occluded* by another body part or object.
- **presence** (model card): the probability that the keypoint is *inside the frame*, whether or not it is occluded.
- In the Java API, both are `Optional<Float>`: `NormalizedLandmark.visibility()` and `.presence()` (verified in `NormalizedLandmark.java`). The SDK applies the sigmoid, so values are in [0,1].
- Practical gate: `visibility ≥ 0.5` (or 0.6 for form cues) **and** `0.02 < x,y < 0.98`.
- Low presence means the joint is off-screen, so tell the user to "step back". High presence with low visibility means the joint is occluded, which is normal for the far side in a side view, so switch to the near side.
- Option thresholds (`minPoseDetectionConfidence`, `minPosePresenceConfidence`, `minTrackingConfidence`) default to 0.5 each.

---

## 4. Kotlin skeleton (CameraX + MediaPipe LIVE_STREAM + Compose overlay)

**Versions:** CameraX **1.7.0** stable (2026-11-18), 1.8.0-alpha01 (2026-12-16) (https://developer.android.com/jetpack/androidx/releases/camera). The official MediaPipe sample still uses 1.5.3. The 1.7.0 release notes say Compose-based camera artifacts (`camera-compose`) need **AGP 9.2+** because of compileSdk 37. The skeleton below uses `camera-view`'s `PreviewView` inside `AndroidView`, so it doesn't need `camera-compose`. If your AGP is older, 1.5.x still works.

```kotlin
// app/build.gradle.kts
android { defaultConfig { minSdk = 28 } }
dependencies {
    implementation("com.google.mediapipe:tasks-vision:1.4.0")
    val camerax = "1.7.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
}
```

API names checked against the MediaPipe Java sources and the official sample `PoseLandmarkerHelper.kt`: `BaseOptions.builder().setModelAssetPath().setDelegate(Delegate.CPU|GPU)`, `PoseLandmarker.PoseLandmarkerOptions.builder()`, `setRunningMode(RunningMode.LIVE_STREAM)`, `setNumPoses(Integer)`, `setMinPoseDetectionConfidence(Float)`, `setMinPosePresenceConfidence(Float)`, `setMinTrackingConfidence(Float)`, `setOutputSegmentationMasks(boolean)`, `setResultListener(ResultListener<PoseLandmarkerResult, MPImage>)`, `setErrorListener(ErrorListener)`, `PoseLandmarker.createFromOptions(context, options)`, `detectAsync(MPImage, long timestampMs)` ("timestamps must be monotonically increasing", input must be ARGB_8888 bitmap), `BitmapImageBuilder(bitmap).build()`, `PoseLandmarkerResult.landmarks(): List<List<NormalizedLandmark>>`, `worldLandmarks(): List<List<Landmark>>`.

CameraX checks: `ImageProxy.toBitmap()` was added in 1.3.0 and supports YUV_420_888/JPEG/RGBA_8888. It does **not** rotate. `ImageAnalysis.Builder.setOutputImageFormat(OUTPUT_IMAGE_FORMAT_RGBA_8888)` and `setBackpressureStrategy(STRATEGY_KEEP_ONLY_LATEST)` (that is the default). `AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY`. `PreviewView.ScaleType.FILL_CENTER` = "Scale the preview, maintaining the source aspect ratio, so it fills the entire PreviewView, and center it… may cause the preview to be cropped."

### 4.1 Pose engine

```kotlin
package app.fitness.pose

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.Closeable

data class Lm(val x: Float, val y: Float, val z: Float, val vis: Float, val pres: Float)

/** Landmarks in UPRIGHT, UNMIRRORED image coordinates (normalised 0..1). */
data class PoseFrame(
    val landmarks: List<Lm>,           // 33 entries, or empty if no person
    val world: List<FloatArray>,       // 33 × (x,y,z) metres, hip-centred
    val imageWidth: Int, val imageHeight: Int,
    val timestampMs: Long, val latencyMs: Long,
)

class PoseEngine(context: Context, useGpu: Boolean = false) : ImageAnalysis.Analyzer, Closeable {

    private val _frames = MutableStateFlow<PoseFrame?>(null)
    val frames: StateFlow<PoseFrame?> = _frames
    private val _errors = MutableStateFlow<Throwable?>(null)
    val errors: StateFlow<Throwable?> = _errors

    private var lastTs = -1L
    private val landmarker: PoseLandmarker = create(context, useGpu)

    private fun create(context: Context, gpu: Boolean): PoseLandmarker {
        fun build(delegate: Delegate): PoseLandmarker {
            val base = BaseOptions.builder()
                .setModelAssetPath("pose_landmarker_lite.task")   // in src/main/assets
                .setDelegate(delegate)
                .build()
            val opts = PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(base)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumPoses(1)
                .setMinPoseDetectionConfidence(0.5f)
                .setMinPosePresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setOutputSegmentationMasks(false)
                .setResultListener(this::onResult)
                .setErrorListener { e -> _errors.value = e }
                .build()
            return PoseLandmarker.createFromOptions(context, opts)
        }
        return if (gpu) runCatching { build(Delegate.GPU) }.getOrElse { build(Delegate.CPU) }
        else build(Delegate.CPU)
    }

    /** Runs on the ImageAnalysis executor (single background thread). */
    override fun analyze(image: ImageProxy) {
        val rotation = image.imageInfo.rotationDegrees
        // toBitmap(): RGBA_8888 -> ARGB_8888 Bitmap, NOT rotated. use{} closes the proxy.
        val raw: Bitmap = image.use { it.toBitmap() }
        val upright = if (rotation == 0) raw else
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height,
                Matrix().apply { postRotate(rotation.toFloat()) }, true)
        // We deliberately do NOT mirror the front camera here, so left/right labels stay
        // anatomically correct. Mirroring is applied only when drawing (see overlay).
        val ts = SystemClock.uptimeMillis().let { if (it <= lastTs) lastTs + 1 else it }
        lastTs = ts
        landmarker.detectAsync(BitmapImageBuilder(upright).build(), ts)
        // In LIVE_STREAM mode MediaPipe drops frames itself while busy; KEEP_ONLY_LATEST does the rest.
    }

    private fun onResult(result: PoseLandmarkerResult, input: MPImage) {
        val pose = result.landmarks().firstOrNull()
        val world = result.worldLandmarks().firstOrNull()
        _frames.value = PoseFrame(
            landmarks = pose?.map {
                Lm(it.x(), it.y(), it.z(), it.visibility().orElse(0f), it.presence().orElse(0f))
            } ?: emptyList(),
            world = world?.map { floatArrayOf(it.x(), it.y(), it.z()) } ?: emptyList(),
            imageWidth = input.width, imageHeight = input.height,
            timestampMs = result.timestampMs(),
            latencyMs = SystemClock.uptimeMillis() - result.timestampMs(),
        )
    }

    override fun close() = landmarker.close()
}
```

### 4.2 Camera binding + Compose overlay

```kotlin
package app.fitness.pose

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner   // lifecycle-runtime-compose 2.8+
import java.util.concurrent.Executors

@Composable
fun PoseCameraScreen(engine: PoseEngine, frontCamera: Boolean) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE // TextureView: safe under Compose overlays
        }
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val frame by engine.frames.collectAsState()

    DisposableEffect(frontCamera) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val provider = providerFuture.get()
            // SAME aspect ratio for both use cases, so FILL_CENTER crops the preview and the
            // analysis image identically and the overlay maths in §4.3 holds.
            val ratio = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            val preview = Preview.Builder().setResolutionSelector(ratio).build()
                .also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(ratio)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { it.setAnalyzer(analysisExecutor, engine) }
            val selector = if (frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
        }, ContextCompat.getMainExecutor(context))
        onDispose { runCatching { providerFuture.get().unbindAll() } }
    }
    DisposableEffect(Unit) { onDispose { analysisExecutor.shutdown() } }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            val f = frame ?: return@Canvas
            if (f.landmarks.isEmpty()) return@Canvas
            val map = FillCenterMapper(f.imageWidth, f.imageHeight, size.width, size.height, mirror = frontCamera)
            for ((a, b) in POSE_CONNECTIONS) {
                val la = f.landmarks[a]; val lb = f.landmarks[b]
                if (la.vis < 0.5f || lb.vis < 0.5f) continue
                drawLine(Color.White, map(la.x, la.y), map(lb.x, lb.y), strokeWidth = 6f)
            }
            f.landmarks.forEach { if (it.vis >= 0.5f) drawCircle(Color.Cyan, 8f, map(it.x, it.y)) }
        }
    }
}

val POSE_CONNECTIONS = listOf(
    11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16, 11 to 23, 12 to 24, 23 to 24,
    23 to 25, 25 to 27, 27 to 29, 29 to 31, 27 to 31, 24 to 26, 26 to 28, 28 to 30, 30 to 32, 28 to 32,
)
```

Setting `Preview.surfaceProvider` as a property uses CameraX 1.4+ Kotlin property syntax. On older versions, use `setSurfaceProvider(...)`.

### 4.3 Normalised landmark → view pixel (FILL_CENTER, rotation, mirroring)

```kotlin
/** Maps upright-image normalised coords to view pixels for PreviewView FILL_CENTER. */
class FillCenterMapper(imgW: Int, imgH: Int, private val viewW: Float, private val viewH: Float,
                       private val mirror: Boolean) {
    private val scale = maxOf(viewW / imgW, viewH / imgH)          // FILL = cover, so take the max
    private val dx = (viewW - imgW * scale) / 2f                    // negative = cropped
    private val dy = (viewH - imgH * scale) / 2f
    private val w = imgW * scale; private val h = imgH * scale
    operator fun invoke(nx: Float, ny: Float): Offset {
        val x = if (mirror) 1f - nx else nx                         // PreviewView mirrors the front camera
        return Offset(dx + x * w, dy + ny * h)
    }
}
```

Notes:
- **Rotation:** handled once by rotating the bitmap by `rotationDegrees`, so `input.width/height` in the result are the upright dimensions. An alternative is `ImageAnalysis.Builder.setOutputImageRotationEnabled(true)`, after which `rotationDegrees` is 0, at some extra cost.
- **Front camera:** PreviewView shows a mirrored preview for the front camera, and the analysis buffer is not mirrored. The official sample mirrors the *bitmap* before inference (`postScale(-1f,1f)`). Avoid that: it makes MediaPipe's "left_*" landmarks the user's *right* side, which breaks per-side cues. Mirror only at draw time (`1 - x`), as above.
- **Aspect ratio:** both use cases are at 4:3. If you need exactly the same field of view, bind with a `UseCaseGroup` plus `previewView.viewPort`. You must then apply `imageProxy.cropRect` yourself, because `toBitmap()` ignores it.
- **Angles:** compute angles in **pixel space** (`x*imageWidth`, `y*imageHeight`), not raw normalised coordinates. With a 4:3 or 16:9 frame, normalised coordinates distort angles.
- **Threading:** the result listener runs on a MediaPipe thread. A `StateFlow` is safe to set there. Keep rep logic in a pure class that is fed from the flow.
- **Lifecycle:** `close()` the landmarker in `onDispose` / ViewModel `onCleared`. Handle `CAMERA` runtime permission before binding.
- **GPU:** the sample reports GPU-creation errors separately. Keep CPU as the default. GPU is not faster on every SoC.

---

## 5. Rep counting and form checking

### 5.1 Open-source references (licence checked via the repo's LICENSE file on 2026-12-20)

| Project | Licence | What to learn | Can copy code? |
|---|---|---|---|
| googlesamples/mlkit: `vision-quickstart/.../posedetector/classification/` (`RepetitionCounter.java`, `EMASmoothing.java`, `PoseClassifier.java`): https://github.com/googlesamples/mlkit/tree/master/android/vision-quickstart | **Apache 2.0** | k-NN pose classifier (`MAX_DISTANCE_TOP_K=30`, `MEAN_DISTANCE_TOP_K=10`, axis weights (1,1,0.2)). Rep counter on class confidence out of 10 with hysteresis (**enter 6, exit 4**). EMA over window 10, **α=0.2**, reset after 100 ms gap. | Yes, with attribution |
| google-ai-edge/mediapipe-samples `examples/pose_landmarker/android`: https://github.com/google-ai-edge/mediapipe-samples/tree/main/examples/pose_landmarker/android | **Apache 2.0** | CameraX→MediaPipe wiring, verified Gradle model download | Yes, with attribution |
| MediaPipe pose classification guide/Colab: https://chuoling.github.io/mediapipe/solutions/pose_classification.html | No licence stated on page | k-NN plus EMA plus hysteresis ("exit threshold slightly lower") | Ideas only |
| Shilupa/RepDetect (Android, MediaPipe): https://github.com/Shilupa/RepDetect | **Apache 2.0** | Android k-NN rep detection on 33 landmarks | Yes, with attribution |
| leonardo-carnevalli/pose-rep-counter (web): https://github.com/leonardo-carnevalli/pose-rep-counter | **MIT** | Gates (person / view / joint visibility ≥0.5 / in frame). 3D world-landmark angles with 2D fallback and aspect correction. One Euro per feature. rest/peak state machine. Cues as data. Side switch only when the other side is "clearly more visible". Thresholds: squat 160/115, push-up 150/110, jumping jack arms 45/120. | Yes, with attribution |
| SAMARTHJAISWAL/repcount (web): https://github.com/SAMARTHJAISWAL/repcount | **MIT** | `atan2(|cross|, dot)` interior angle in pixel space. Dead band. Frame-rate-independent EMA (τ=65 ms). Visibility ≥0.5 and in-frame. Bridge gaps ≤15 frames. Minimum dwell frames. Squat ≥160/≤100, push-up ≥155/≤95, jumping jack ≤45/≥120 | Yes, with attribution |
| coach-who-codes/ai-rep-counter (Python): https://github.com/coach-who-codes/ai-rep-counter | **MIT** | Three-threshold state machine (top / started / full depth). Rejects reps <0.4 s. Squat depth ≤100°, push-up ≤95°. Sag/pike from body line. Kinematic simulator for tests. | Yes, with attribution |
| anirudhleetcode-max/formfit: https://github.com/anirudhleetcode-max/formfit | **MIT** | Fatigue detection idea | Yes, with attribution |
| stevenzchen/pose-trainer: https://github.com/stevenzchen/pose-trainer | **GPL-3.0** | Per-exercise heuristics | **No**, ideas only |
| nicknochnack/MediaPipePoseEstimation: https://github.com/nicknochnack/MediaPipePoseEstimation | **No licence file** | Classic curl counter (elbow >160 down, <30 up) | **No** |
| Bibas41/exercise-rep-counter, omar122211/form-coach, spmallick/learnopencv | **No licence file found** | Partial-rep detection. LearnOpenCV squat articles use hip/knee-vs-vertical angle bands. | **No** |
| One Euro filter: jaantollander/OneEuroFilter: https://github.com/jaantollander/OneEuroFilter | **MIT** | Reference implementation (casiez/OneEuroFilter has no LICENSE file in the repo; the author's site lists BSD/MIT for the per-language implementations: https://gery.casiez.net/1euro/) | Yes (MIT); trivial to write ourselves anyway |

Many of the MIT repos are small 2026 projects. Use them for ideas and threshold sanity checks, not as authorities. Write our own implementation.

### 5.2 Core algorithms

**Interior joint angle** (degrees, 0 = folded, 180 = straight). Compute in pixel space:
```kotlin
fun angle(a: Lm, b: Lm, c: Lm, w: Int, h: Int): Float {
    val v1x = (a.x - b.x) * w; val v1y = (a.y - b.y) * h
    val v2x = (c.x - b.x) * w; val v2y = (c.y - b.y) * h
    val cross = v1x * v2y - v1y * v2x
    val dot = v1x * v2x + v1y * v2y
    return Math.toDegrees(kotlin.math.atan2(kotlin.math.abs(cross), dot).toDouble()).toFloat()
}
```
This is numerically better than ML Kit's `atan2(c)-atan2(a)` with a `360-` fix-up, and gives the same result. For 3D, use `worldLandmarks` with `acos(dot/(|v1||v2|))`. That is more robust when the camera isn't perfectly side-on, though the z values are less precise.

**Signed body-line test (sag vs pike):** take the shoulder→ankle line and the hip point. `d = cross(ankle−shoulder, hip−shoulder) / |ankle−shoulder|`, in pixels, normalised by torso length. Whether hip is "below" (sag) or "above" (pike) depends on facing direction. Compare the sign of `d` with the sign that points toward the floor: in image y, +y is down. The interior angle alone (<160°) can't tell sag from pike.

**Smoothing:** One Euro (§6) per angle or feature, not per landmark. That is cheaper and the time base is clearer. A simpler option is a time-constant EMA: `α = 1 − exp(−Δt/τ)`, τ ≈ 60–80 ms.

**Visibility gating:** every landmark in the feature needs `vis ≥ 0.5` (≥0.6 for cues) and `0.02 < x,y < 0.98`. Otherwise mark the frame as a gap.
- Gaps ≤ 0.5 s: hold state.
- Gaps > 0.5 s: abandon the rep in progress and show "Step back so your whole body is visible".
- No pose for >1 s: pause the set.

**Side selection (side-view exercises):** for each side, `score = mean(vis of shoulder, hip, knee, ankle[, elbow, wrist])`. Switch only when the other side's score is ≥0.15 higher for ≥0.5 s. That hysteresis stops flip-flopping.

**View check:** use `shoulder width / torso length`. If it is less than about 0.35, the user is side-on. If it is more than about 0.6, they are facing the camera. Before each exercise, prompt "Turn sideways" or "Face the camera" as required.

**Rep state machine with hysteresis:**
```
IDLE --(gated ok & angle in REST zone for ≥3 frames)--> TOP
TOP --(angle crosses START (between rest and peak))--> DESCENDING   (rep "started")
DESCENDING --(angle reaches PEAK zone, ≥2 frames)--> BOTTOM          (depth achieved)
DESCENDING --(back to REST without PEAK)--> TOP  + cue "Go deeper"  (partial, not counted)
BOTTOM --(angle back in REST zone ≥2 frames)--> TOP, count++        (evaluate per-rep cues here)
any --(gap > 0.5 s)--> IDLE
```
Also reject reps shorter than 0.4 s (glitch) or longer than 10 s.

**Isometric hold timer (plank, yoga):** `inPose = all checks pass`.
- Start the timer after 0.5 s in pose.
- When out of pose, keep the timer running for a 1.0 s grace period, then pause it and cue.
- Resume when back in pose.
- Count only "good-form seconds". Optionally show "total" time separately.

### 5.3 Proposed thresholds and cues

All angles are interior degrees from smoothed 2D pixel-space landmarks unless stated otherwise. "Rest/peak" are the counting thresholds, and the gap between them is the dead band. These are **starting values**: tune them on recorded clips (save landmark CSVs, not video), and expose a per-exercise sensitivity setting.

| Exercise | Camera | Counting feature | Rest (top) | Peak (bottom) | Per-rep / live cues |
|---|---|---|---|---|---|
| **Bodyweight squat** | Side (preferred) or 45° | Knee angle hip–knee–ankle, near side | ≥ 160° | ≤ 100° (start at < 140°) | **Depth:** min knee > 110° → "Go lower: aim for thighs parallel". Side-view parallel check: hip y ≥ knee y. **Chest:** torso lean (shoulder–hip vector vs vertical) > 45° → "Chest up". **Heels:** heel y rises above its standing baseline by > 3% of leg length → "Keep your heels down". **Knees caving (FRONT view only):** at bottom, knee gap \|kneeL.x−kneeR.x\| < 0.8 × ankle gap \|ankleL.x−ankleR.x\| (or < 0.9 × hip width) → "Push your knees out over your toes". **Asymmetry (front):** \|hipL.y − hipR.y\| > 5% torso → "Keep your hips level". |
| **Push-up** | Side, phone at floor level | Elbow angle shoulder–elbow–wrist, near side | ≥ 155° | ≤ 95° | **Depth:** min elbow > 100° → "Lower your chest closer to the floor". **Lockout:** max elbow < 150° → "Straighten your arms at the top". **Hips sagging:** body line shoulder–hip–ankle < 160° and hip on the floor side → "Hips sagging: squeeze your glutes". **Piking:** < 160° and hip on the ceiling side → "Hips too high: lower them in line". **Knee push-up mode:** use knee instead of ankle for the line. **Elbow flare:** not reliable from side 2D (see §5.4). Don't cue it. |
| **Forward lunge** | Side | Front-knee angle (front leg = the knee with the smaller angle as it descends, or the ankle further forward along the facing direction) | ≥ 160° | ≤ 100° | **Back knee:** back-knee angle > 130° at bottom → "Drop your back knee lower". **Torso:** lean > 25° from vertical → "Stay tall through your chest". **Step length:** front shin angle vs vertical > 35° → "Take a longer step". Avoid the old "knee past toes" rule: it isn't a fault by itself. Count left and right separately, either alternating or by sets. |
| **Plank (hold)** | Side, floor level | Hold: body line shoulder–hip–ankle in 165°–195° (signed) **and** shoulder–ankle line within 30° of horizontal **and** elbow 70–110° (forearm plank) or ≥ 150° (high plank) | — | — | **Sag** (line < 165°, hip toward floor) → "Hips sagging: squeeze glutes and brace your abs". **Pike** → "Lower your hips into a straight line". **Shoulders:** for forearm plank, shoulder x more than 15% of upper-arm length ahead of elbow x → "Stack your shoulders over your elbows". Timer counts only in-form time, with a 1 s grace before pausing. |
| **Glute bridge** | Side, floor level | Hip angle shoulder–hip–knee | ≤ 140° (down) | ≥ 165° (up) | **Hyperextension:** signed hip angle past 185° (hip above the shoulder–knee line) → "Don't arch: stop when shoulders, hips and knees line up". **Foot placement** (at top): knee angle < 70° → "Walk your feet a little further out"; > 110° → "Bring your heels closer to your glutes". **Top hold:** optionally require ≥ 1 s at ≥ 165° → "Squeeze and hold at the top". |
| **Jumping jack** | Front, whole body | Arms: mean of both hip–shoulder–wrist angles. Legs: ankle gap / shoulder width | Arms ≤ 45° **and** feet ≤ 1.1 × shoulder width | Arms ≥ 140° **and** feet ≥ 1.5 × shoulder width | Count when both criteria close→open→close. Option: arms only for low-impact "step jacks". **Arms:** max arm angle < 140° → "Hands all the way overhead". **Feet:** max feet spread < 1.3 × shoulder width → "Jump your feet wider". Use shoulder width (not hip) as the scale, because it is more stable when arms are up. This movement is fast: use a higher One Euro β and minimum dwell = 1 frame. |

### 5.4 What a single 2D camera can and can't judge

**Reliable:**
- Sagittal-plane flexion seen side-on: knee, hip and elbow angles; squat/lunge depth; push-up depth and lockout; bridge height; plank and push-up body line (sag/pike).
- Frontal-plane features seen face-on: knee valgus (caving), feet width, arm abduction (jumping jacks), left/right symmetry, hip shift.
- Timing: rep count, tempo, rest between reps, hold duration, partial-rep detection.
- Gross torso lean.

**Unreliable or don't ship as cues:**
- **Push-up elbow flare.** It is transverse-plane abduction, so side-on it is invisible. From the front at floor level the arms are heavily foreshortened. At most an "experimental" front-view check on the upper-arm-to-torso angle in the image (hip–shoulder–elbow > 75°) with a big margin.
- Spinal rounding or flexion: BlazePose has no spine points, only shoulders and hips.
- Knee valgus from a side view, or depth from a front view (foreshortening).
- Anything on the occluded far side in a side view.
- Rotation or twisting, scapular movement, neck position (the head points are noisy), foot pronation.
- Absolute distances or velocity in cm (z is not metric). Use ratios normalised by torso length or shoulder width instead.

Each exercise should declare its required view. Gate cues on the view check, and show a one-line camera placement hint before the set.

---

## 6. One Euro filter (Casiez, Roussel, Vogel, CHI 2012)

Source of formula and tuning advice: https://gery.casiez.net/1euro/. MIT reference implementation: https://github.com/jaantollander/OneEuroFilter.

For each new sample `x_i` at time `t_i`:
```
T_e      = t_i − t_{i−1}                                   (seconds)
α(f_c)   = r / (r + 1),  r = 2π · f_c · T_e                (equivalently 1 / (1 + τ/T_e), τ = 1/(2π f_c))
dx_i     = (x_i − x̂_{i−1}) / T_e
dx̂_i     = α(d_cutoff) · dx_i + (1 − α(d_cutoff)) · dx̂_{i−1}
f_c      = min_cutoff + β · |dx̂_i|
x̂_i      = α(f_c) · x_i + (1 − α(f_c)) · x̂_{i−1}
```
Defaults: **min_cutoff = 1.0 Hz, β = 0.0, d_cutoff = 1.0 Hz** (reference-implementation defaults. The author's tuning advice: start with β = 0 and min_cutoff ≈ 1 Hz).

Tuning:
1. Hold still, then lower min_cutoff until jitter is acceptable.
2. Move fast, then raise β (try orders of magnitude: 0.001, 0.01, 0.1…) until lag is acceptable.

β depends on units. For angles in degrees, expect β ≈ 0.005–0.05. **(estimate)** Starting values: squat/push-up min_cutoff 1.0–1.5 Hz, jumping jack 2–3 Hz.

```kotlin
class OneEuro(private val minCutoff: Double = 1.0, private val beta: Double = 0.0, private val dCutoff: Double = 1.0) {
    private var xPrev = Double.NaN; private var dxPrev = 0.0; private var tPrev = 0L
    private fun alpha(cutoff: Double, te: Double) = (2 * Math.PI * cutoff * te).let { it / (it + 1) }
    fun filter(x: Double, tMs: Long): Double {
        if (xPrev.isNaN() || tMs <= tPrev) { xPrev = x; tPrev = tMs; return x }
        val te = (tMs - tPrev) / 1000.0
        val dx = (x - xPrev) / te
        val dxHat = alpha(dCutoff, te) * dx + (1 - alpha(dCutoff, te)) * dxPrev
        val cutoff = minCutoff + beta * kotlin.math.abs(dxHat)
        val xHat = alpha(cutoff, te) * x + (1 - alpha(cutoff, te)) * xPrev
        xPrev = xHat; dxPrev = dxHat; tPrev = tMs
        return xHat
    }
    fun reset() { xPrev = Double.NaN; dxPrev = 0.0 }
}
```
Reset the filter after a visibility gap longer than 0.5 s.

---

## 7. THIRD_PARTY_LICENSES (draft)

Ship this in-app on an "Open-source licences" screen, plus the full Apache-2.0 text once. To generate it automatically and offline, use **AboutLibraries** (`com.mikepenz.aboutlibraries`, Apache 2.0, https://github.com/mikepenz/AboutLibraries). Avoid `play-services-oss-licenses`, which pulls in GMS.

```
THIRD-PARTY SOFTWARE NOTICES

This app includes the following third-party components.

1. MediaPipe Tasks Vision / Tasks Core (com.google.mediapipe:tasks-vision, tasks-core 1.4.0)
   Copyright Google LLC / The MediaPipe Authors
   License: Apache License 2.0 - https://github.com/google-ai-edge/mediapipe/blob/master/LICENSE
   Use is also subject to the MediaPipe APIs Terms of Service:
   https://developers.google.com/edge/mediapipe/legal/tos

2. MediaPipe Pose Landmarker model "pose_landmarker_lite.task" (BlazePose GHUM 3D, Lite)
   Copyright Google LLC
   License: Apache License 2.0 - per model card
   https://storage.googleapis.com/mediapipe-assets/Model%20Card%20BlazePose%20GHUM%203D.pdf
   Source: https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task
   Citation: Bazarevsky et al., "BlazePose: On-device Real-time Body Pose tracking", CVPR Workshop 2020.

3. Transitive dependencies of MediaPipe Tasks
   - Guava (com.google.guava:guava) - Apache License 2.0 - https://github.com/google/guava/blob/master/LICENSE
   - Flogger (com.google.flogger) - Apache License 2.0 - https://github.com/google/flogger/blob/master/LICENSE
   - Protocol Buffers Java Lite (com.google.protobuf:protobuf-javalite) - BSD 3-Clause License
     https://github.com/protocolbuffers/protobuf/blob/main/LICENSE
   - Google Data Transport (com.google.android.datatransport:*) - Apache License 2.0
     https://github.com/firebase/firebase-android-sdk/blob/main/LICENSE
   - AndroidX Annotation - Apache License 2.0 (see 5)

4. CameraX (androidx.camera:camera-core, camera-camera2, camera-lifecycle, camera-view 1.7.0)
   Copyright The Android Open Source Project
   License: Apache License 2.0 - https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt

5. AndroidX and Jetpack Compose (androidx.*, incl. Activity, Lifecycle, Navigation, Compose UI/Foundation/Material3)
   Copyright The Android Open Source Project
   License: Apache License 2.0 - https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt

6. Room (androidx.room:*) and AndroidX SQLite (androidx.sqlite:*)
   Copyright The Android Open Source Project
   License: Apache License 2.0 - https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt
   (If androidx.sqlite:sqlite-bundled is used, it embeds SQLite, which is in the public domain:
    https://www.sqlite.org/copyright.html)

7. Kotlin Standard Library (org.jetbrains.kotlin:kotlin-stdlib)
   Copyright JetBrains s.r.o. and Kotlin Programming Language contributors
   License: Apache License 2.0 - https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt

8. kotlinx.coroutines (org.jetbrains.kotlinx:kotlinx-coroutines-*)
   Copyright JetBrains s.r.o. and contributors
   License: Apache License 2.0 - https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt

[If any code is adapted from these, add:]
9. ML Kit samples (googlesamples/mlkit) - Copyright 2020 Google LLC - Apache License 2.0
   https://github.com/googlesamples/mlkit/blob/master/LICENSE
10. MediaPipe samples (google-ai-edge/mediapipe-samples) - Copyright The TensorFlow/MediaPipe Authors - Apache License 2.0
   https://github.com/google-ai-edge/mediapipe-samples/blob/main/LICENSE
11. <MIT project name> - Copyright (c) <year> <author> - MIT License (include the full MIT notice text)

Full text of the Apache License 2.0: https://www.apache.org/licenses/LICENSE-2.0.txt
```
Neither MediaPipe nor AndroidX has a NOTICE file in its repo root (checked), so no extra NOTICE content is required. Apache 2.0 §4 still requires shipping the licence text and keeping copyright notices. Mark any file we modify from an Apache-2.0 sample as changed.

---

## 8. Open items and things to verify on a real device
1. Merged manifest has no `INTERNET` after adding MediaPipe 1.4.0 and Play Billing. Capture traffic once to confirm nothing goes out, and confirm there are no crashes or log spam when uploads fail.
2. Measure APK and AAB size per ABI and end-to-end FPS on a mid-range phone (e.g. Pixel 6a / Galaxy A54) for Lite on CPU vs GPU.
3. Record about 20 reps per exercise from 3 people. Store landmarks only, then tune thresholds and One Euro β.
4. Decide 2D-pixel vs `worldLandmarks` angles per exercise. My default: world for squat and lunge, 2D for push-up, plank and bridge, where the camera is at floor level side-on.

## Sources (main)
- MediaPipe Pose Landmarker guide: https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker and Android: https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/android
- MediaPipe Android setup (minSdk 28): https://developers.google.com/edge/mediapipe/solutions/setup_android
- MediaPipe ToS / privacy: https://developers.google.com/edge/mediapipe/legal/tos and https://developers.google.com/edge/mediapipe/solutions/privacy
- Telemetry issue: https://github.com/google-ai-edge/mediapipe/issues/6291
- MediaPipe releases: https://github.com/google-ai-edge/mediapipe/releases
- tasks-vision versions: https://mvnrepository.com/artifact/com.google.mediapipe/tasks-vision
- BlazePose GHUM model card: https://storage.googleapis.com/mediapipe-assets/Model%20Card%20BlazePose%20GHUM%203D.pdf
- Official sample: https://github.com/google-ai-edge/mediapipe-samples/tree/main/examples/pose_landmarker/android
- ML Kit pose: https://developers.google.com/ml-kit/vision/pose-detection, https://developers.google.com/ml-kit/vision/pose-detection/android, terms https://developers.google.com/ml-kit/terms, release notes https://developers.google.com/ml-kit/release-notes, classification https://developers.google.com/ml-kit/vision/pose-detection/classifying-poses
- MoveNet: https://www.tensorflow.org/hub/tutorials/movenet, https://www.tensorflow.org/lite/examples/pose_estimation/overview, model card https://storage.googleapis.com/movenet/MoveNet.SinglePose%20Model%20Card.pdf
- LiteRT: https://mvnrepository.com/artifact/com.google.ai.edge.litert/litert
- CameraX releases: https://developer.android.com/jetpack/androidx/releases/camera, ImageProxy https://developer.android.com/reference/androidx/camera/core/ImageProxy, ImageAnalysis.Builder https://developer.android.com/reference/androidx/camera/core/ImageAnalysis.Builder, PreviewView.ScaleType https://developer.android.com/reference/androidx/camera/view/PreviewView.ScaleType
- One Euro: https://gery.casiez.net/1euro/
