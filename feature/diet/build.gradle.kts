import java.time.Duration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The diet module (docs/diet-plan.md): food packs (read-only Room databases downloaded on first use), their
// download worker, food search, the food diary (diet.db), the Food tab's screens (D2) and the barcode scan (D4).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

/** The identity hash in schemas/<db>/1.json, or "" before the first build has written it. */
fun roomIdentity(db: String): String {
    val f = file("schemas/app.klabs.kinetry.diet.data.pack.$db/1.json")
    if (!f.exists()) return ""
    return Regex("\"identityHash\"\\s*:\\s*\"([0-9a-f]+)\"").find(f.readText())?.groupValues?.get(1) ?: ""
}

android {
    namespace = "app.klabs.kinetry.diet"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
        // Raised only when the meaning of pack data changes without a Room schema change (§8.3).
        buildConfigField("int", "DIET_DATA_COMPAT", "1")
        // The Room identity hash each pack database class was compiled with, read from its exported schema.
        // A pack is installed only when its room_master_table holds this hash (§8.3). PackSchemaTest checks
        // it against the schema KSP writes in the same build.
        buildConfigField("String", "FOOD_PACK_IDENTITY", "\"${roomIdentity("FoodPackDatabase")}\"")
        buildConfigField("String", "BARCODE_PACK_IDENTITY", "\"${roomIdentity("BarcodePackDatabase")}\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    // The exported Room schemas as debug assets, for MigrationTestHelper (DietDbMigrationTest), as :app does.
    sourceSets.getByName("debug").assets.srcDir("$projectDir/schemas")
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("kinetry.root", rootProject.projectDir.absolutePath)
                // Each test's start in the log, so a test that never ends can be found from the build log.
                it.testLogging { events("started", "failed", "standard_error") }
                // Robolectric Compose tests leave memory behind; with the default 512 MB the last classes crawled in
                // GC. More heap, and a fresh JVM every 12 classes, as :app does for its screenshot classes.
                it.maxHeapSize = "3g"
                it.forkEvery = 12
                // A future leak fails fast as an OutOfMemoryError with a heap dump, instead of crawling in GC (N4).
                it.jvmArgs("-XX:+UseParallelGC", "-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=${layout.buildDirectory.get().asFile}")
                // A stuck test fails the task in 15 minutes instead of running into the job's limit.
                it.timeout.set(Duration.ofMinutes(15))
            }
        }
    }
}

// The pack databases' schemas. The food-data pipeline (tools/diet-data) builds the pack files from these
// JSON files, so the identity hash Room checks at open time is the one this code was compiled with.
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
    implementation(project(":core:net"))
    implementation(project(":core:designsystem"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    // Barcode scan (D4): the camera libraries the app already ships for the coach, and ZXing's 1D readers.
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.zxing.core)
    // Photo suggestions (D4b, Beta): MediaPipe's ImageEmbedder, the same tasks-vision the app ships for the coach.
    implementation(libs.mediapipe.tasks.vision)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.room.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
}
