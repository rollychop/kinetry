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
    data class Component(val name: String, val version: String?, val licence: Kind, val source: String, val asset: String? = null)

    /** Fonts, with their licence text bundled in assets/licenses. */
    val fonts = listOf(
        Component("Bricolage Grotesque", null, Kind.OFL_1_1, "github.com/ateliertriay/bricolage", "licenses/OFL-BricolageGrotesque.txt"),
        Component("Instrument Sans", null, Kind.OFL_1_1, "github.com/Instrument/instrument-sans", "licenses/OFL-InstrumentSans.txt"),
        Component("JetBrains Mono", null, Kind.OFL_1_1, "github.com/JetBrains/JetBrainsMono", "licenses/OFL-JetBrainsMono.txt"),
    )

    /** Libraries and the pose model. */
    val software = listOf(
        Component("MediaPipe Tasks Vision", "1.4.0", Kind.APACHE_2, "github.com/google-ai-edge/mediapipe"),
        Component("Pose Landmarker Lite model", "float16 v1", Kind.APACHE_2, "ai.google.dev/edge/mediapipe"),
        Component("CameraX", "1.5.3", Kind.APACHE_2, "developer.android.com/jetpack/androidx"),
        Component("Jetpack Compose", "BOM 2025.09.01", Kind.APACHE_2, "developer.android.com/jetpack/androidx"),
        Component("AndroidX Core, Activity, Lifecycle", "1.17.0 · 1.11.0 · 2.9.4", Kind.APACHE_2, "developer.android.com/jetpack/androidx"),
        Component("Navigation Compose", "2.9.5", Kind.APACHE_2, "developer.android.com/jetpack/androidx"),
        Component("DataStore", "1.1.7", Kind.APACHE_2, "developer.android.com/jetpack/androidx"),
        Component("Room", "2.7.2", Kind.APACHE_2, "developer.android.com/jetpack/androidx"),
        Component("Kotlin standard library", "2.2.20", Kind.APACHE_2, "github.com/JetBrains/kotlin"),
        Component("kotlinx.coroutines", "1.10.2", Kind.APACHE_2, "github.com/Kotlin/kotlinx.coroutines"),
        Component("kotlinx.serialization", "1.9.0", Kind.APACHE_2, "github.com/Kotlin/kotlinx.serialization"),
        Component("Guava", null, Kind.APACHE_2, "github.com/google/guava"),
        Component("Flogger", null, Kind.APACHE_2, "github.com/google/flogger"),
        Component("Protocol Buffers Java Lite", null, Kind.BSD_3, "github.com/protocolbuffers/protobuf"),
        Component("Google Data Transport", null, Kind.APACHE_2, "github.com/firebase/firebase-android-sdk"),
    )
}
