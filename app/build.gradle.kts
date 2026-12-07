import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.pacenote.rally"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.pacenote.rally"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Signed with the debug key so it installs from a download; a store build would use its own key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // Robolectric draws with real Skia so the screen tests can save what they render.
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("screens.dir", layout.buildDirectory.dir("screens").get().asFile.path)
            }
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":online"))
    implementation(project(":audio"))
    implementation(project(":render"))

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
