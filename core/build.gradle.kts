import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Test helpers shared with the 3D move generator's tests (tools/motion): the published packs, pose keys, a fake GL.
sourceSets { test { kotlin.srcDir("src/testShared/kotlin") } }

dependencies {
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}

// The tests read the app's real content files.
tasks.test {
    systemProperty("kinetry.content", rootProject.file("app/src/main/assets/content").absolutePath)
    // The cue sounds (res/raw) and the golden cue timelines, for the cue tests.
    systemProperty("kinetry.raw", rootProject.file("app/src/main/res/raw").absolutePath)
    // The shipped Real breath takes (assets/breath), checked against BreathPins.
    systemProperty("kinetry.breath", rootProject.file("app/src/main/assets/breath").absolutePath)
    systemProperty("kinetry.cueGolden", rootProject.file("core/src/test/resources/cue-golden").absolutePath)
    // The app's strings, for the spoken yoga timer's EN/HI parity test.
    systemProperty("kinetry.res", rootProject.file("app/src/main/res").absolutePath)
    // The published 3D human packs and the reference runtime's output (tools/human3d/fetch_test_packs.sh).
    systemProperty("kinetry.h3d", rootProject.file("build/h3d-test").absolutePath)
    systemProperty("kinetry.h3dFrames", rootProject.file("core/src/test/resources/human3d").absolutePath)
    // The repository (3D content index: tools/content payload, signing script, public keys).
    systemProperty("kinetry.root", rootProject.projectDir.absolutePath)
    System.getenv("KINETRY_H3D_REQUIRED")?.let { environment("KINETRY_H3D_REQUIRED", it) }
}
