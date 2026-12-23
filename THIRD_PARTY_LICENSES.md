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

Full text of the Apache License 2.0: https://www.apache.org/licenses/LICENSE-2.0.txt
Full text of the SIL Open Font License 1.1: https://openfontlicense.org
```

## Exercise content

- All exercise names, steps, cues, mistakes, modifications, safety lines and plans in `app/src/main/assets/content/` were written for Kinetry in our own words. No text, images or video were copied from any source.
- Facts were checked against these public sources (used as references only): ACSM, NSCA, NHS (exercise and flexibility guidance), gov.uk physical activity guidelines, PubMed/PMC reviews, Yoga International, Cleveland Clinic. The exact URLs are in `docs/research-sources.md`.
- Pose-glyph illustrations are stick figures drawn in code from joint angles. The app contains no photos or third-party illustrations.
- Pose-check thresholds are our own starting values, informed by the ideas (not code) in public projects listed in `docs/research-pose.md` section 5.1. No GPL or unlicensed code was copied.
