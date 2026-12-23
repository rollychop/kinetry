import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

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
        versionCode = 1
        versionName = "0.1.0"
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
                }
                it.systemProperty("roborazzi.test.record", "true")
            }
        }
    }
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
    implementation(project(":feature:diet"))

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
