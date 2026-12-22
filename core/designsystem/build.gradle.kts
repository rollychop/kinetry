import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Kinetry's design system: theme (colours, type, motion), the UI kit, the pose-glyph renderer, the three
// fonts and the strings these show. Package names stay app.klabs.kinetry.ui.*; only the R class differs
// (app.klabs.kinetry.designsystem.R).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.klabs.kinetry.designsystem"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Kit and glyph signatures use :core types (Discipline, Exercise, GlyphAnimation).
    api(project(":core"))

    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.ui)
    api(libs.androidx.ui.graphics)
    api(libs.androidx.material3)
    api(libs.androidx.material.icons.core)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
}
