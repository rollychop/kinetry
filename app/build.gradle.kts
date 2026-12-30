import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// versionCode keeps going up: CI passes KT_VERSION_CODE (1000 + N, where release-N is the release workflow's run
// number) and KT_VERSION_NAME (<versionBase>.<N>, release/version.properties); the debug workflow uses the latest
// release's N. Local builds get versionCode 1 and "<versionBase>.0-local"; a local release build (a Play AAB) must
// pass KT_VERSION_CODE too, or -PktLocalVersion=true for a throwaway one (preReleaseBuild below).
val ktVersionCode = System.getenv("KT_VERSION_CODE")?.toIntOrNull() ?: 1
val ktVersionBase = Properties().apply { rootProject.file("release/version.properties").inputStream().use { load(it) } }
    .getProperty("versionBase")?.trim()?.takeIf { it.matches(Regex("^[0-9]+\\.[0-9]+$")) }
    ?: throw GradleException("release/version.properties: versionBase must be major.minor, like 0.1")
val ktVersionName = System.getenv("KT_VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() } ?: "$ktVersionBase.0-local"
// The day this build was made (UTC epoch day), for the GitHub build-age reminder in Settings → About.
val ktBuildEpochDay = System.getenv("KT_BUILD_EPOCH_DAY")?.toLongOrNull()
    ?: LocalDate.now(ZoneOffset.UTC).toEpochDay()
// N, the days before a Play update becomes compulsory when the release asked for nothing stricter.
val ktForceAfterDays = (findProperty("kinetry.update.forceAfterDays") as String?)?.toIntOrNull() ?: 14
// The 3D body packs' release the pinned manifest names (Licences shows it; never typed by hand).
val ktH3dRelease = Regex("\"release\"\\s*:\\s*\"([A-Za-z0-9._-]+)\"")
    .find(rootProject.file("tools/human3d/human3d-manifest.json").readText())?.groupValues?.get(1)
    ?: throw GradleException("tools/human3d/human3d-manifest.json: no release")
// M4: the muscles pack's release (CC BY-SA 4.0, downloaded on a tap), "" before the first publish.
val ktMusclesRelease = rootProject.file("tools/human3d/muscles3d-manifest.json").takeIf { it.isFile }?.let { f ->
    Regex("\"release\"\\s*:\\s*\"(muscles3d-v[0-9]+)\"").find(f.readText())?.groupValues?.get(1)
} ?: ""

android {
    // Code namespace avoids "in", which is a reserved word in Kotlin.
    namespace = "app.klabs.kinetry"
    compileSdk = 36

    defaultConfig {
        // Play package id. This can never change once the app is published.
        applicationId = "in.klabs.kinetry"
        // MediaPipe Tasks needs API 28.
        minSdk = 28
        targetSdk = 36
        versionCode = ktVersionCode
        versionName = ktVersionName
        buildConfigField("long", "BUILD_EPOCH_DAY", "${ktBuildEpochDay}L")
        buildConfigField("int", "UPDATE_FORCE_AFTER_DAYS", "$ktForceAfterDays")
        buildConfigField("String", "H3D_RELEASE", "\"$ktH3dRelease\"")
        buildConfigField("String", "H3D_MUSCLES_RELEASE", "\"$ktMusclesRelease\"")
    }

    signingConfigs {
        // Shared debug key in the repo, so each new debug APK installs over the last one.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Play upload key. GitHub's release build passes it in from repository secrets;
        // it is never kept in the repo. Without it, release builds come out unsigned.
        val uploadStore = System.getenv("KT_UPLOAD_KEYSTORE")
        if (!uploadStore.isNullOrBlank()) {
            create("release") {
                storeFile = file(uploadStore)
                storePassword = System.getenv("KT_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KT_KEY_ALIAS")
                keyPassword = System.getenv("KT_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Its own package id, so a debug build installs beside the Play build.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            // Without the upload key, CI's shrink check can ask for the debug key with -PktDebugSignedRelease=true.
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug").takeIf { project.findProperty("ktDebugSignedRelease") == "true" }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Room's schema files, so DbMigrationTest can build each old version under Robolectric, which
    // reads the app's own assets. Debug builds only; release builds don't carry them.
    sourceSets.getByName("debug").assets.srcDir("$projectDir/schemas")
    // core's synthetic pose frames (built from the pose glyphs), shared with the camera coach's tests.
    sourceSets.getByName("test").java.srcDir("$rootDir/core/src/test/kotlin/app/klabs/kinetry/core/testing")
    // The pose model is read straight from the APK.
    androidResources { noCompress += listOf("task", "tflite") }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // Robolectric screenshots of many screens need more than the default heap.
                it.maxHeapSize = "3g"
                // Screenshots of each screen, taken only when asked for with -PktScreens=true.
                val screens = project.findProperty("ktScreens") == "true"
                it.systemProperty("kt.screens", screens.toString())
                // The screenshot tests need the debug test activity, so skip them otherwise.
                if (!screens) it.exclude("**/ScreenshotsTest*")
                // Each Robolectric test leaves some memory behind; a fresh JVM per screenshot class keeps
                // the heap from filling (it ran out, then crawled in GC), and two classes run side by side.
                if (screens) {
                    it.setForkEvery(1)
                    it.maxParallelForks = 2
                    // Each picture's name in the log, and a stuck one fails the step instead of the job's time limit.
                    it.testLogging { events("started", "failed") }
                    it.timeout.set(Duration.ofMinutes(20))
                }
                it.systemProperty("roborazzi.test.record", "true")
            }
        }
    }
}

// A release build must carry a real versionCode (Play and the GitHub version.json compare it): CI passes one; a
// local Play AAB needs KT_VERSION_CODE=1000+N (docs/release-checklist.md), or -PktLocalVersion=true for a throwaway.
tasks.configureEach {
    if (name == "preReleaseBuild") {
        doFirst {
            val local = project.findProperty("ktLocalVersion") == "true"
            if (ktVersionCode <= 1 && !local) {
                throw GradleException(
                    "versionCode is $ktVersionCode: set KT_VERSION_CODE (1000 + the release number) and KT_VERSION_NAME, " +
                        "or pass -PktLocalVersion=true for a build that never goes to Play",
                )
            }
        }
    }
}

// R16 (M4): no CC BY-SA anatomy data in a release APK or AAB, also on a local build for Play (code review B6). The
// scan (tools/release/check_no_bysa.py) runs after assembleRelease and bundleRelease; a hit fails the build.
val checkNoBySa = listOf(
    "assembleRelease" to "outputs/apk/release/app-release.apk",
    "bundleRelease" to "outputs/bundle/release/app-release.aab",
).map { (after, out) ->
    val t = tasks.register<Exec>("checkNoBySa" + after.replaceFirstChar { it.uppercase() }) {
        group = "verification"
        description = "Fails if the $after output holds CC BY-SA anatomy data (R16)"
        val file = layout.buildDirectory.file(out)
        workingDir = rootProject.projectDir
        commandLine("python3", "-I", "tools/release/check_no_bysa.py", file.get().asFile.absolutePath)
        onlyIf { file.get().asFile.isFile }
    }
    after to t
}
tasks.configureEach {
    for ((after, t) in checkNoBySa) if (name == after) finalizedBy(t)
}

// Room writes each database version's schema here, for checking migrations. Keep these files in git.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:net"))
    implementation(project(":core:update"))
    implementation(project(":feature:diet"))
    implementation(project(":feature:human3d"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.androidx.health.connect)
    // Form videos open in a Custom Tab (the user's browser): no WebView, no network code in the app.
    implementation(libs.androidx.browser)
    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.ui.test.manifest)
}
