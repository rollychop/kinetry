// Runs :core:net's tests on a machine without the Android SDK: `gradle -p tools/net-test test`.
pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    // repo1 first: the same Maven Central, a second host when the first one throttles.
    repositories { maven("https://repo1.maven.org/maven2"); mavenCentral() }
    versionCatalogs { create("libs") { from(files("../../gradle/libs.versions.toml")) } }
}
rootProject.name = "net-test"
