import java.time.Duration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The 3D human viewer (M2, reviews/3d-human-critique.md): GLES 3 surface hosts, the GL thread, the body pack
// download (tap only, GitHub release assets pinned by SHA in the content index, tools/content), and its screens.
// The renderer itself is pure Kotlin in :core (render3d), shared with the llvmpipe goldens (tools/render-test).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/**
 * Copies the bundled content index payload (tools/content/index-payload.json, written by tools/content/build_index.py
 * from the pinned body and muscles manifests; CI fails if it is stale) into the module's assets as packs/index.json.
 * Copied byte for byte: the app reads exactly what the generator wrote (only pins, plain names and our credit text;
 * no URL, no CC BY-SA data: R16, tools/release/check_no_bysa.py).
 */
abstract class CopyContentIndex : DefaultTask() {
    @get:InputFile abstract val source: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun copy() {
        val dir = outputDir.get().asFile.resolve("packs")
        dir.mkdirs()
        source.get().asFile.copyTo(dir.resolve("index.json"), overwrite = true)
    }
}

val copyContentIndex = tasks.register<CopyContentIndex>("copyContentIndex") {
    source.set(rootProject.layout.projectDirectory.file("tools/content/index-payload.json"))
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
        v.sources.assets?.addGeneratedSourceDirectory(copyContentIndex, CopyContentIndex::outputDir)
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
    // the content index tests bend payloads as JSON (no APK cost: test only)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.work.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
}
