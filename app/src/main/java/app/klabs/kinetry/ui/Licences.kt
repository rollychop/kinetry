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
        CC0("CC0 1.0 (public domain)"),
        OGL_UK_3("Open Government Licence v3.0"),
        ODBL("Open Database License 1.0"),
        MIT("MIT License"),
        CC_BY_4("CC BY 4.0"),
        CC_BY_SA_4("CC BY-SA 4.0"),
        ALL_RIGHTS("© Kitewise, all rights reserved"),
        PLAY_CORE("Play Core SDK Terms of Service (not open source)"),
        ANDROID_SDK("Android SDK License (not open source)"),
    }

    /**
     * One component. [version] is null where it comes along with another component. [source] is
     * where it is published, as text (nothing is a link: Kinetry's network is download-only).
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
            else -> error("fonts and data sources name their own file")
        },
        /** The copyright notice shown above the licence text; null where the text itself carries it. */
        val notice: String? = null,
    )

    const val APACHE = "licenses/Apache-2.0.txt"
    const val PROTOBUF = "licenses/BSD-3-Clause-protobuf.txt"
    const val PLAY_CORE_TERMS = "licenses/Google-Play-Core-terms.txt"
    const val ANDROID_SDK_TERMS = "licenses/Android-SDK-License.txt"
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
        Component("OkHttp and Okio", "4.12.0 · 3.6.0", Kind.APACHE_2, "github.com/square/okhttp", notice = "Copyright Square, Inc."),
        Component("WorkManager", "2.10.1", Kind.APACHE_2, "developer.android.com/jetpack/androidx", notice = AOSP),
        Component("AndroidX Browser (Custom Tabs)", "1.9.0", Kind.APACHE_2, "developer.android.com/jetpack/androidx", notice = AOSP),
        // Barcode scan (diet D4): the 1D readers of ZXing's Java core.
        Component("ZXing core", "3.5.3", Kind.APACHE_2, "github.com/zxing/zxing", notice = "Copyright ZXing authors"),
        // Play installs only: asks the Play Store app for updates over IPC (docs/release-checklist.md "In-app updates").
        Component("Google Play In-App Updates", "2.1.0", Kind.PLAY_CORE, "developer.android.com/guide/playcore", PLAY_CORE_TERMS, notice = "Copyright Google LLC"),
        Component("Google Play services Basement and Tasks", null, Kind.ANDROID_SDK, "developer.android.com/studio/terms", ANDROID_SDK_TERMS, notice = "Copyright Google LLC"),
    )

    /**
     * Where the downloadable food data comes from (docs/diet-plan.md §8.2). The packs are downloaded only
     * when asked; each row's text is the attribution its licence asks for.
     */
    val data = listOf(
        Component("USDA FoodData Central", "Foundation · SR Legacy · FNDDS", Kind.CC0, "fdc.nal.usda.gov", "licenses/data-USDA-FDC.txt"),
        Component("UK CoFID (McCance and Widdowson's)", "2021", Kind.OGL_UK_3, "gov.uk: Composition of foods integrated dataset", "licenses/data-UK-CoFID-OGL3.txt"),
        Component("Open Food Facts (India barcode pack)", null, Kind.ODBL, "openfoodfacts.org", "licenses/data-OpenFoodFacts-ODbL.txt"),
        Component("Kinetry Indian food recipes", null, Kind.ALL_RIGHTS, "github.com/rollychop/kinetry (tools/diet-data)", "licenses/data-Kinetry-recipes.txt"),
        // Photo suggestions (Beta, D4b): downloaded only after its own Download tap. The text carries the
        // training-data note (LAION-400M) as docs/diet-plan.md §10 asks.
        Component("TinyCLIP ResNet-19M (food photo model)", "vision-v1", Kind.MIT, "github.com/microsoft/Cream (TinyCLIP)", "licenses/model-TinyCLIP-MIT.txt"),
    )

    /**
     * Recorded sounds: Real breath's takes, cut from CC0 recordings (tools/sounds/breath/NOTICE.md lists every take
     * and its source page). CC0 asks for no credit; this is provenance.
     */
    val sounds = listOf(
        Component("Breath recordings by Joseph Sardin (BigSoundBank)", null, Kind.CC0, "bigsoundbank.com", "licenses/sounds-BigSoundBank-CC0.txt"),
    )

    /**
     * The 3D view's downloaded body and studio light (reviews/3d-human-critique.md G7): fetched only after the 3D
     * view's own Download tap; the body is GNM (Apache 2.0, modified, NOTICE as its licence asks).
     */
    val models3d = listOf(
        Component(
            "GNM Body v4 by Google (3D person)", app.klabs.kinetry.BuildConfig.H3D_RELEASE, Kind.APACHE_2, "github.com/google/GNM",
            notice = "Copyright Google LLC. Modified by Kinetry: body shape sampled, skin only, decimated, weights re-rigged, corrective shapes baked.",
        ),
        Component("MakeHuman system assets (skin detail, eyes, brows, hair)", null, Kind.CC0, "static.makehumancommunity.org", "licenses/3d-MakeHuman-CC0.txt"),
        Component("Poly Haven studio_small_09 (studio light)", null, Kind.CC0, "polyhaven.com", "licenses/3d-PolyHaven-CC0.txt"),
        // the walk and easy jog (bundled, not downloaded: ~16 KB); the 3D view shows this credit while they play
        Component(
            "Carter J, et al. (2024). University of Bath research data 1341 (3D walk and jog)", null, Kind.CC_BY_4,
            "researchdata.bath.ac.uk/1341", "licenses/3d-Bath-gait-CC-BY-4.0.txt",
        ),
        // M4: the muscles pack (downloaded on its own tap, never in the app); R16's exact credit strings
        Component(
            "Écorché muscles and bones (3D view, Muscles)", app.klabs.kinetry.BuildConfig.H3D_MUSCLES_RELEASE.ifEmpty { null }, Kind.CC_BY_SA_4,
            "github.com/Charleeh/ecorche", MUSCLES_LICENCE, notice = MUSCLES_NOTICE,
        ),
    )

    const val MUSCLES_LICENCE = "licenses/3d-muscles-CC-BY-SA-4.0.txt"

    /**
     * The muscles pack's credit (R16, exact strings): Écorché's own credit line, BodyParts3D's required wording, what
     * we changed, where our adapted files are, and that the data stays under CC BY-SA whatever the app's terms say.
     */
    val MUSCLES_NOTICE: String get() = musclesNotice(app.klabs.kinetry.BuildConfig.H3D_MUSCLES_RELEASE)

    /** Écorché's own suggested credit line (its LICENSE.md, verbatim). */
    const val ECORCHE_CREDIT =
        "Écorché (github.com/Charleeh/ecorche), CC BY-SA 4.0. Based on BodyParts3D, © The Database Center for Life " +
            "Science, CC BY 4.0, and Z-Anatomy by Gauthier Kervyn, CC BY-SA 4.0."

    /** BodyParts3D's credit as its licence page words it (verbatim). */
    const val BP3D_CREDIT = "BodyParts3D, © The Database Center for Life Science licensed under CC Attribution 4.0 International"

    /** The notice for the muscles pack published as [release] (its public page as text: S5). */
    fun musclesNotice(release: String): String =
        "$ECORCHE_CREDIT\n$BP3D_CREDIT.\n" +
            "Modified by Kitewise for Kinetry: reduced, regrouped, fitted to the Kinetry body and rigged. Our adapted " +
            "files are shared under CC BY-SA 4.0 at " +
            (if (release.isNotEmpty()) "https://github.com/rollychop/kinetry/releases/tag/$release" else "https://github.com/rollychop/kinetry/releases") +
            ", with the scripts that made them in the same repository (tools/human3d).\n" +
            "The muscle data stays under CC BY-SA 4.0 whatever the app's own terms say. Illustrative, not measured."

    /** Fonts, software, data sources, sounds, then the 3D view: the index the licence reader route takes. */
    val all: List<Component> get() = fonts + software + data + sounds + models3d
}
