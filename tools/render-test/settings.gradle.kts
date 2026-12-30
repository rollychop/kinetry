// Golden images of the 3D human renderer on Mesa llvmpipe (R11b): the app's own renderer and GLSL, driven through
// LWJGL's EGL + GLES bindings (BSD-3; test tool only, never in the APK). CI: .github/workflows/render3d.yml.
pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories { mavenCentral() }
    versionCatalogs { create("libs") { from(files("../../gradle/libs.versions.toml")) } }
}
rootProject.name = "render-test"
