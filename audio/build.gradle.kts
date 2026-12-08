import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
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
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
    // The promo reel's engine sound (ReelSoundTest) only renders when asked: -Preel=<dir>.
    if (project.hasProperty("reel")) {
        systemProperty("reel.dir", project.property("reel").toString())
        outputs.upToDateWhen { false }
    }
}
