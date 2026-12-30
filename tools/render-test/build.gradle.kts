import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

// :core's sources (the renderer, the body runtime, the clips) compiled here as they are for the app.
sourceSets { main { kotlin.srcDir("../../core/src/main/kotlin"); resources.srcDir("../../core/src/main/resources") } }

val lwjgl = "3.3.6"
dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation("org.lwjgl:lwjgl:$lwjgl")
    implementation("org.lwjgl:lwjgl-egl:$lwjgl")
    implementation("org.lwjgl:lwjgl-opengles:$lwjgl")
    runtimeOnly("org.lwjgl:lwjgl:$lwjgl:natives-linux")
    // the GLES binding's own JNI glue (it still calls the system libGLESv2: Mesa)
    runtimeOnly("org.lwjgl:lwjgl-opengles:$lwjgl:natives-linux")
}

application { mainClass.set("app.klabs.kinetry.rendertest.MainKt") }

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir.parentFile.parentFile
    maxHeapSize = "2g"
}
