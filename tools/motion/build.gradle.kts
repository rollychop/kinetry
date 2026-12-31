import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

// :core's sources (the app's player, deformer and renderer) compiled with the generator, so the gates play the baked
// files through exactly the app's code. The generator itself (src/main) is never part of :core or the APK.
sourceSets {
    main {
        kotlin.srcDir("../../core/src/main/kotlin")
        resources.srcDir("../../core/src/main/resources")
    }
    test {
        kotlin.srcDir("../../core/src/testShared/kotlin")
        resources.srcDir("../../core/src/test/resources")
    }
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}

application { mainClass.set("app.klabs.kinetry.motion.BakeKt") }

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir.parentFile.parentFile
    maxHeapSize = "2g"
}

tasks.test {
    maxHeapSize = "2g"
    systemProperty("kinetry.content", file("../../app/src/main/assets/content").absolutePath)
    systemProperty("kinetry.res", file("../../app/src/main/res").absolutePath)
    systemProperty("kinetry.h3d", file("../../build/h3d-test").absolutePath)
    systemProperty("kinetry.h3dFrames", file("../../core/src/test/resources/human3d").absolutePath)
    systemProperty("kinetry.root", file("../..").absolutePath)
    System.getenv("KINETRY_H3D_REQUIRED")?.let { environment("KINETRY_H3D_REQUIRED", it) }
    // the old-reader gate's candidate (content-index.yml hands in the payload it is about to sign)
    for (v in listOf("KINETRY_CANDIDATE_INDEX", "KINETRY_CANDIDATE_FILES")) System.getenv(v)?.let { environment(v, it) }
    inputs.files(fileTree("../../tools/content/readers"))
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
