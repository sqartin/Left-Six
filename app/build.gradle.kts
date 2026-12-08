import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

// Google's published AdMob test IDs: they serve labelled test ads that never pay out.
// The same IDs are in ads/AdUnits.kt.
val TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
val TEST_BANNER = "ca-app-pub-3940256099942544/9214589741"
val TEST_INTERSTITIAL = "ca-app-pub-3940256099942544/1033173712"

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

/** A Gradle property (-P or gradle.properties), then local.properties, then the test ID. */
fun prop(key: String): String? =
    ((findProperty(key) as String?) ?: localProperties.getProperty(key))?.trim()?.takeIf { it.isNotEmpty() }

/** -PadmobTestAds=true: a release build (APK or AAB) on Google's test units, interstitials included. */
val testAdsRelease = prop("admobTestAds")?.toBoolean() == true

fun adProperty(key: String, fallback: String): String =
    if (testAdsRelease) fallback else prop(key) ?: fallback

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.pacenote.rally"
    compileSdk = 36

    defaultConfig {
        // The Play Store listing's package name; the code keeps its own namespace.
        applicationId = "com.rapstargaming.leftsix"
        minSdk = 26
        targetSdk = 36
        // Google Play needs a higher versionCode for every upload: -PversionCode=… overrides it.
        versionCode = prop("versionCode")?.toInt() ?: 2
        versionName = prop("versionName") ?: "0.2.0"
        // AdMob IDs are set per build type below: debug always on Google's test IDs, release on the
        // owner's (gradle.properties, -P or local.properties: admobAppId, admobBanner, admobInterstitial).
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        // Play upload key, from local.properties or -P (never committed): uploadStoreFile,
        // uploadStorePassword, uploadKeyAlias, uploadKeyPassword. Without it, release is debug-signed.
        val store = prop("uploadStoreFile")
        if (store != null) create("upload") {
            storeFile = file(store)
            storePassword = prop("uploadStorePassword")
            keyAlias = prop("uploadKeyAlias")
            keyPassword = prop("uploadKeyPassword")
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "TEST_ADS", "false")
            // Debug builds and every test stay on Google's test IDs, whatever the properties say,
            // so testing never requests a real ad.
            manifestPlaceholders["admobAppId"] = TEST_APP_ID
            buildConfigField("String", "AD_BANNER", "\"$TEST_BANNER\"")
            buildConfigField("String", "AD_INTERSTITIAL", "\"$TEST_INTERSTITIAL\"")
        }
        release {
            // The owner's IDs; each falls back to Google's test ID when not given. A release build
            // left on the test interstitial requests no interstitials at all (ads/AdUnits.kt).
            manifestPlaceholders["admobAppId"] = adProperty("admobAppId", TEST_APP_ID)
            buildConfigField("boolean", "TEST_ADS", testAdsRelease.toString())
            buildConfigField("String", "AD_BANNER", "\"${adProperty("admobBanner", TEST_BANNER)}\"")
            buildConfigField("String", "AD_INTERSTITIAL", "\"${adProperty("admobInterstitial", TEST_INTERSTITIAL)}\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // The Play upload key when one is given (see signingConfigs), else the debug key so it
            // installs from a download.
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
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
                // The promo reel's navigator tablet (ReelTabletTest) only renders when asked: -Preel=<dir>.
                if (project.hasProperty("reel")) it.systemProperty("reel.dir", project.property("reel").toString())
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

    implementation(libs.play.services.ads)
    implementation(libs.ump)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
