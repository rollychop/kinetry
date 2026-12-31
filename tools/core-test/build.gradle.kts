import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

sourceSets {
    main { kotlin.srcDir("../../core/src/main/kotlin"); resources.srcDir("../../core/src/main/resources") }
    test { kotlin.srcDir("../../core/src/test/kotlin"); kotlin.srcDir("../../core/src/testShared/kotlin"); resources.srcDir("../../core/src/test/resources") }
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}

tasks.test {
    systemProperty("kinetry.content", file("../../app/src/main/assets/content").absolutePath)
    systemProperty("kinetry.raw", file("../../app/src/main/res/raw").absolutePath)
    // The shipped Real breath takes (assets/breath), checked against BreathPins.
    systemProperty("kinetry.breath", file("../../app/src/main/assets/breath").absolutePath)
    systemProperty("kinetry.cueGolden", file("../../core/src/test/resources/cue-golden").absolutePath)
    // The app's strings, for the spoken yoga timer's EN/HI parity test.
    systemProperty("kinetry.res", file("../../app/src/main/res").absolutePath)
    systemProperty("kinetry.h3d", file("../../build/h3d-test").absolutePath)
    systemProperty("kinetry.h3dFrames", file("../../core/src/test/resources/human3d").absolutePath)
    systemProperty("kinetry.root", file("../..").absolutePath)
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
