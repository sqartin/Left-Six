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
    // Stage art checks write PNGs here when -Ppreview is passed.
    systemProperty("preview.dir", layout.buildDirectory.dir("preview").get().asFile.path)
    systemProperty("java.awt.headless", "true")
    // The full bot playthrough (PlaythroughTest) only runs when asked: -Pplaytest[=report dir].
    if (project.hasProperty("playtest")) {
        systemProperty("playtest", "on")
        val dir = project.property("playtest").toString().ifBlank { layout.buildDirectory.get().asFile.path }
        systemProperty("playtest.report.dir", if (dir == "true") layout.buildDirectory.get().asFile.path else dir)
        outputs.upToDateWhen { false }
        maxHeapSize = "2g"
    }
}
