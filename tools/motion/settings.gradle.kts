// The 3D move generator and baker (packs P2, reviews/3d-packs-plan.md §5): the solvers that used to ship in the app,
// run here only. `gradle -p tools/motion test` (the generator's own checks and the baked files' gates) and
// `gradle -p tools/motion run --args="<packs dir> <out dir>"` (bakes every move for both bodies). Never in the APK.
pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories { mavenCentral() }
    versionCatalogs { create("libs") { from(files("../../gradle/libs.versions.toml")) } }
}
rootProject.name = "motion"
