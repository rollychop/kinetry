import java.time.Duration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The 3D human viewer (M2, reviews/3d-human-critique.md): GLES 3 surface hosts, the GL thread, the body pack
// download (tap only, GitHub release assets pinned by SHA in tools/human3d/human3d-manifest.json), and its screens.
// The renderer itself is pure Kotlin in :core (render3d), shared with the llvmpipe goldens (tools/render-test).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/**
 * Copies the pipeline's pinned manifest into the module's assets at build time, so pins are never copied by hand.
 * Only the keys the app reads (Human3dManifest) go in: the build record (drivers, identity, fit, inputs, LOD stats)
 * stays in the repo, about 19 KB less in the APK. Values are copied as they are, never rewritten.
 */
abstract class CopyHuman3dManifest : DefaultTask() {
    @get:InputFile abstract val source: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun copy() {
        val dir = outputDir.get().asFile.resolve("human3d")
        dir.mkdirs()
        @Suppress("UNCHECKED_CAST")
        val m = groovy.json.JsonSlurper().parse(source.get().asFile) as Map<String, Any?>
        fun pick(x: Any?, keys: List<String>): Any? =
            (x as? Map<*, *>)?.let { o -> keys.filter { o.containsKey(it) }.associateWith { o[it] } }
        val file = listOf("file", "sha256", "bytes", "urls")
        val bodies = (m["bodies"] as Map<*, *>).mapValues { (_, v) ->
            val b = v as Map<*, *>
            linkedMapOf(
                "sex" to b["sex"], "height_m" to b["height_m"], "zip" to pick(b["zip"], file),
                "lods" to (b["lods"] as List<*>).map { pick(it, listOf("file", "sha256", "bytes", "tris", "bones")) },
                "parts" to (b["parts"] as? Map<*, *>).orEmpty().filterKeys { it != "fit" }
                    .mapValues { (_, p) -> pick(p, listOf("file", "sha256", "bytes", "texture")) },
                "textures" to (b["textures"] as? List<*>).orEmpty().map { pick(it, file) },
                "skin" to pick(b["skin"], listOf("albedo_skin_srgb")),
            ).filterValues { it != null }
        }
        val out = linkedMapOf(
            "human3dVersion" to m["human3dVersion"], "pinned" to m["pinned"], "release" to m["release"],
            "bodies" to bodies, "probe" to pick(m["probe"], file), "licence" to pick(m["licence"], listOf("credits")),
        )
        dir.resolve("human3d-manifest.json").writeText(groovy.json.JsonOutput.toJson(out))
    }
}

val copyManifest = tasks.register<CopyHuman3dManifest>("copyHuman3dManifest") {
    source.set(rootProject.layout.projectDirectory.file("tools/human3d/human3d-manifest.json"))
}

/**
 * M4: the muscles pack's pins (tools/human3d/muscles3d-manifest.json, committed by the muscles3d publish job), trimmed
 * to what MusclesManifest reads. Only pins and our own group keys: no CC BY-SA data goes into the APK (R16, checked
 * by tools/release/check_no_bysa.py). Before the first publish the file doesn't exist and nothing is copied.
 */
abstract class CopyMusclesManifest : DefaultTask() {
    @get:Optional @get:InputFile abstract val source: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun copy() {
        val dir = outputDir.get().asFile.resolve("human3d")
        dir.mkdirs()
        val src = source.orNull?.asFile
        val out = dir.resolve("muscles3d-manifest.json")
        if (src == null || !src.isFile) { out.delete(); return }
        @Suppress("UNCHECKED_CAST")
        val m = groovy.json.JsonSlurper().parse(src) as Map<String, Any?>
        fun pick(x: Any?, keys: List<String>): Any? =
            (x as? Map<*, *>)?.let { o -> keys.filter { o.containsKey(it) }.associateWith { o[it] } }
        val bodies = (m["bodies"] as Map<*, *>).mapValues { (_, v) ->
            val b = v as Map<*, *>
            linkedMapOf(
                "zip" to pick(b["zip"], listOf("file", "sha256", "bytes", "urls")),
                "lods" to (b["lods"] as List<*>).map { pick(it, listOf("file", "sha256", "bytes", "skin_sha256")) },
            )
        }
        out.writeText(groovy.json.JsonOutput.toJson(linkedMapOf("release" to m["release"], "gate_ok" to m["gate_ok"], "bodies" to bodies)))
    }
}

val copyMusclesManifest = tasks.register<CopyMusclesManifest>("copyMusclesManifest") {
    val f = rootProject.layout.projectDirectory.file("tools/human3d/muscles3d-manifest.json")
    if (f.asFile.isFile) source.set(f)
}

android {
    namespace = "app.klabs.kinetry.human3d"
    compileSdk = 36
    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("kinetry.root", rootProject.projectDir.absolutePath)
                it.testLogging { events("started", "failed", "standard_error") }
                it.maxHeapSize = "2g"
                it.timeout.set(Duration.ofMinutes(15))
            }
        }
    }
}

androidComponents {
    onVariants { v ->
        v.sources.assets?.addGeneratedSourceDirectory(copyManifest, CopyHuman3dManifest::outputDir)
        v.sources.assets?.addGeneratedSourceDirectory(copyMusclesManifest, CopyMusclesManifest::outputDir)
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(project(":core:net"))
    implementation(project(":core:designsystem"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.material3)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.work.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
}
