import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The only network code in Kinetry (docs/diet-plan.md §7): the URL guard, the host allow-list, the GET-only
// download client and the pack downloader. Plain Kotlin/JVM, so all of it is tested on the JVM.
// The only module allowed to depend on OkHttp (tools/net/check_net_usage.py).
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

dependencies {
    api(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
}

// URL.setURLStreamHandlerFactory works once per JVM, so the test that installs the real guard runs alone in
// its own JVM; the ordinary test task leaves it out.
val netGuardTest by tasks.registering(Test::class) {
    description = "Runs NetGuardOkHttpTest in its own JVM (the URL handler factory is once per JVM)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    filter { includeTestsMatching("*NetGuardOkHttpTest") }
    setForkEvery(1)
    systemProperty("kinetry.root", rootProject.projectDir.absolutePath)
}
tasks.test {
    filter { excludeTestsMatching("*NetGuardOkHttpTest") }
    systemProperty("kinetry.root", rootProject.projectDir.absolutePath)
    dependsOn(netGuardTest)
}
