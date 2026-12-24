# Third-party licences and content sources

Every library, model, font and data source in Kinetry, with its licence. All allow use in a paid app. Update this file whenever a dependency is added.

## Sounds

The cue sounds (`app/src/main/res/raw/cue_*.ogg`) are Kinetry's own, made from nothing but maths by
`tools/sounds/gen_sounds.py` (Python standard library) and encoded with ffmpeg/libvorbis. No third-party
recording, sample or sound pack is used, so no licence or credit applies. If they are ever swapped for
Kenney's *Interface Sounds* (CC0), credit Kenney here and on the Licences screen.

## Software, models and fonts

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

4. CameraX (androidx.camera:camera-core, camera-camera2, camera-lifecycle, camera-view 1.5.x)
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

9. Fonts (bundled in core/designsystem/src/main/res/font, licence text in app/src/main/assets/licenses/)
   - Bricolage Grotesque - Copyright The Bricolage Grotesque Project Authors - SIL Open Font License 1.1
     https://github.com/ateliertriay/bricolage
   - Instrument Sans - Copyright The Instrument Sans Project Authors - SIL Open Font License 1.1
     https://github.com/Instrument/instrument-sans
   - JetBrains Mono - Copyright The JetBrains Mono Project Authors - SIL Open Font License 1.1
     https://github.com/JetBrains/JetBrainsMono
   Source files: https://github.com/google/fonts (ofl/bricolagegrotesque, ofl/instrumentsans, ofl/jetbrainsmono)

10. kotlinx.serialization (org.jetbrains.kotlinx:kotlinx-serialization-json)
    Copyright JetBrains s.r.o. and contributors - Apache License 2.0
    https://github.com/Kotlin/kotlinx.serialization/blob/master/LICENSE.txt

11. OkHttp and Okio (com.squareup.okhttp3:okhttp 4.12.0, com.squareup.okio:okio 3.6.0), used only in :core:net
    Copyright Square, Inc. - Apache License 2.0 - https://github.com/square/okhttp/blob/master/LICENSE.txt

12. WorkManager (androidx.work:work-runtime-ktx 2.10.x)
    Copyright The Android Open Source Project - Apache License 2.0
    https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt

13. AndroidX Browser (androidx.browser:browser 1.9.0): Custom Tabs for the user's own form videos
    Copyright The Android Open Source Project - Apache License 2.0
    https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt
14. Google Play In-App Updates (com.google.android.play:app-update 2.1.0, app-update-ktx 2.1.0, core-common), used only
    in :core:update. NOT open source: Play Core Software Development Kit Terms of Service
    (https://developer.android.com/guide/playcore#license). Free to use; may be copied and distributed only as part of
    the app; may not be modified or reverse engineered. No restriction on commercial use. Kinetry has no LICENSE file,
    so there is no copyleft conflict.
    Its dependencies play-services-basement and play-services-tasks (com.google.android.gms) are under the Android
    Software Development Kit License (https://developer.android.com/studio/terms), also not open source.

14. ZXing core (com.google.zxing:core 3.5.3), used only in :feature:diet for the barcode scan (EAN/UPC readers;
    R8 removes the rest). Copyright ZXing authors - Apache License 2.0 - https://github.com/zxing/zxing/blob/master/LICENSE

Full text of the Apache License 2.0: https://www.apache.org/licenses/LICENSE-2.0.txt
Full text of the SIL Open Font License 1.1: https://openfontlicense.org
```

## Exercise content

- All exercise names, steps, cues, mistakes, modifications, safety lines and plans in `app/src/main/assets/content/` were written for Kinetry in our own words. No text, images or video were copied from any source.
- Facts were checked against these public sources (used as references only): ACSM, NSCA, NHS (exercise and flexibility guidance), gov.uk physical activity guidelines, PubMed/PMC reviews, Yoga International, Cleveland Clinic. The exact URLs are in `docs/research-sources.md`.
- Pose-glyph illustrations are stick figures drawn in code from joint angles. The app contains no photos or third-party illustrations.
- Pose-check thresholds are our own starting values, informed by the ideas (not code) in public projects listed in `docs/research-pose.md` section 5.1. No GPL or unlicensed code was copied.

## Food data (downloaded on request, not in the APK)

The diet module downloads its food data from this repository's GitHub releases `data-vN`, only when the user taps Download. Built by `tools/diet-data/pipeline/` (`.github/workflows/diet-data.yml`); each release carries `ATTRIBUTION.txt`, `BUILD.md` and, for the barcode pack, `LICENSE-ODbL.txt`. The same statements are on the app's Licences screen under "Food data sources".

- **USDA FoodData Central** (Foundation, SR Legacy, FNDDS): public domain, CC0 1.0. "Includes data from USDA FoodData Central (public domain, CC0). U.S. Department of Agriculture, Agricultural Research Service. FoodData Central, 2026." https://fdc.nal.usda.gov
- **UK CoFID 2021** (McCance and Widdowson's Composition of Foods Integrated Dataset): Open Government Licence v3.0. "Contains public sector information licensed under the Open Government Licence v3.0 (UK CoFID, Public Health England 2021)." https://www.nationalarchives.gov.uk/doc/open-government-licence/version/3/
- **Open Food Facts** (India barcode pack, a separate database file): Open Database License 1.0, contents under the Database Contents License 1.0. "Barcode data from Open Food Facts, available under the Open Database License (ODbL 1.0)." The derived database is published openly under the ODbL with the script that builds it. https://openfoodfacts.org, https://opendatacommons.org/licenses/odbl/1-0/
- **Kinetry Indian food recipes** (`tools/diet-data/recipes/`): our own work, © Kitewise, all rights reserved; published for use in Kinetry, licence to be chosen by the owner (see `tools/diet-data/recipes/LICENSE-NOTE.md`). Computed dish values are estimates from the sources above. No values from IFCT 2017 or the Indian Nutrient Databank.

## Food photo model (Beta, downloaded on request, not in the APK)

Photo suggestions is off by default. Only after the user turns it on and taps Download does the app fetch the model and the dish text index from this repository's GitHub release `vision-vN` (built by `tools/diet-data/vision/`, `.github/workflows/food-vision.yml`). Photos are processed on the phone and never saved or sent.

- **TinyCLIP ResNet-19M/Text-19M** (Microsoft, https://github.com/microsoft/Cream/tree/main/TinyCLIP): MIT License, Copyright (c) Microsoft Corporation. Only the image tower ships, converted to TFLite with int8 and float16 weights. The weights were trained by Microsoft on LAION-400M, a research dataset of web images; Kinetry uses only the published weights (LAION withdrew the dataset in December 2023 for safety review and describes its datasets as for research). The same note is on the app's Licences screen.
- **Conversion tools** (CI only, nothing shipped): PyTorch and torchvision (BSD-3-Clause), litert-torch and litert-quantizer (Apache-2.0), TinyCLIP's open_clip fork (MIT), MediaPipe Python (Apache-2.0).
- **Runtime**: MediaPipe Tasks Vision (Apache-2.0), already in the app for the camera coach; no new native code.
- The dish text index (`food-vision-index-vN.bin`) is built from Kinetry's own recipe names (© Kitewise, as above).
