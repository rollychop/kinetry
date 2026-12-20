package app.klabs.kinetry.ui

/**
 * The open-source components Kinetry ships, for the Licences screen. Curated by hand: keep it in
 * step with gradle/libs.versions.toml and THIRD_PARTY_LICENSES.md whenever a dependency changes.
 */
object Licences {
    enum class Kind(val label: String) {
        APACHE_2("Apache License 2.0"),
        OFL_1_1("SIL Open Font License 1.1"),
        BSD_3("BSD 3-Clause License"),
    }

    /**
     * One component. [version] is null where it comes along with another component. [source] is
     * where it is published, as text (the app has no internet permission, so nothing is a link).
     */
    data class Component(
        val name: String,
        val version: String?,
        val licence: Kind,
        val source: String,
        /** The licence text bundled in assets (every row opens one: Apache 2.0 §4(a), BSD-3 clause 2). */
        val asset: String = when (licence) {
            Kind.APACHE_2 -> APACHE
            Kind.BSD_3 -> PROTOBUF
            Kind.OFL_1_1 -> error("fonts name their own OFL file")
        },
        /** The copyright notice shown above the licence text; null where the text itself carries it. */
        val notice: String? = null,
    )

    const val APACHE = "licenses/Apache-2.0.txt"
    const val PROTOBUF = "licenses/BSD-3-Clause-protobuf.txt"
    private const val AOSP = "Copyright The Android Open Source Project"

    /** Fonts, with their licence text bundled in assets/licenses. */
    val fonts = listOf(
        Component("Bricolage Grotesque", null, Kind.OFL_1_1, "github.com/ateliertriay/bricolage", "licenses/OFL-BricolageGrotesque.txt"),
        Component("Instrument Sans", null, Kind.OFL_1_1, "github.com/Instrument/instrument-sans", "licenses/OFL-InstrumentSans.txt"),
        Component("JetBrains Mono", null, Kind.OFL_1_1, "github.com/JetBrains/JetBrainsMono", "licenses/OFL-JetBrainsMono.txt"),
    )

    /** Libraries and the pose model. */
    val software = listOf(
        Component("MediaPipe Tasks Vision", "1.4.0", Kind.APACHE_2, "github.com/google-ai-edge/mediapipe", notice = "Copyright Google LLC and The MediaPipe Authors"),
        Component("Pose Landmarker Lite model", "float16 v1", Kind.APACHE_2, "ai.google.dev/edge/mediapipe", notice = "Copyright Google LLC"),
        Component("CameraX", "1.5.3", Kind.APACHE_2, "developer.android.com/jetpack/androidx", notice = AOSP),
        Component("Jetpack Compose", "BOM 2025.09.01", Kind.APACHE_2, "developer.android.com/jetpack/androidx", notice = AOSP),
        Component("AndroidX Core, Activity, Lifecycle", "1.17.0 · 1.11.0 · 2.9.4", Kind.APACHE_2, "developer.android.com/jetpack/androidx", notice = AOSP),
        Component("Navigation Compose", "2.9.5", Kind.APACHE_2, "developer.android.com/jetpack/androidx", notice = AOSP),
        Component("DataStore", "1.1.7", Kind.APACHE_2, "developer.android.com/jetpack/androidx", notice = AOSP),
        Component("Room", "2.7.2", Kind.APACHE_2, "developer.android.com/jetpack/androidx", notice = AOSP),
        Component("Kotlin standard library", "2.2.20", Kind.APACHE_2, "github.com/JetBrains/kotlin", notice = "Copyright JetBrains s.r.o. and Kotlin Programming Language contributors"),
        Component("kotlinx.coroutines", "1.10.2", Kind.APACHE_2, "github.com/Kotlin/kotlinx.coroutines", notice = "Copyright JetBrains s.r.o. and contributors"),
        Component("kotlinx.serialization", "1.9.0", Kind.APACHE_2, "github.com/Kotlin/kotlinx.serialization", notice = "Copyright JetBrains s.r.o. and contributors"),
        Component("Guava", null, Kind.APACHE_2, "github.com/google/guava", notice = "Copyright The Guava Authors"),
        Component("Flogger", null, Kind.APACHE_2, "github.com/google/flogger", notice = "Copyright The Flogger Authors"),
        Component("Protocol Buffers Java Lite", null, Kind.BSD_3, "github.com/protocolbuffers/protobuf"),
        Component("Google Data Transport", null, Kind.APACHE_2, "github.com/firebase/firebase-android-sdk", notice = "Copyright Google LLC"),
    )

    /** Fonts then software: the index the licence reader route takes. */
    val all: List<Component> get() = fonts + software
}
