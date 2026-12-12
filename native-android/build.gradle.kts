// Top-level build file. Plugins are declared here and applied in :app.
buildscript {
    repositories { google() }
    dependencies {
        // LiteRT-LM 0.20 ships Java 25 class files, newer than the dex compiler (R8)
        // bundled with this Android Gradle plugin reads. A newer R8 put first on the
        // build classpath replaces it.
        classpath("com.android.tools:r8:8.13.25")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
