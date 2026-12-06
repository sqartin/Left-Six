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

// The renderer itself has no GL dependency: it talks to the `Gl` interface. Tests drive it with
// LWJGL's GLES bindings on a real OpenGL ES 3 context that GLFW creates through GLX. On a machine
// with no GPU that is Mesa's llvmpipe on a virtual X server (Xvfb), which the test task starts
// itself when there is no DISPLAY, so shots can be rendered anywhere.
val lwjglVersion = "3.3.4"
val glLibrary = (findProperty("gl.lib") as String?) ?: "libGL.so.1"

dependencies {
    implementation(project(":core"))
    testImplementation(libs.junit)
    testImplementation("org.lwjgl:lwjgl:$lwjglVersion")
    testImplementation("org.lwjgl:lwjgl-glfw:$lwjglVersion")
    testImplementation("org.lwjgl:lwjgl-opengles:$lwjglVersion")
    testRuntimeOnly("org.lwjgl:lwjgl:$lwjglVersion:natives-linux")
    testRuntimeOnly("org.lwjgl:lwjgl-glfw:$lwjglVersion:natives-linux")
    testRuntimeOnly("org.lwjgl:lwjgl-opengles:$lwjglVersion:natives-linux")
}

tasks.test {
    useJUnit()
    maxHeapSize = "1g"
    systemProperty("shots.dir", layout.buildDirectory.dir("shots").get().asFile.path)
    // GLX exports the GLES entry points too; the context GLFW makes current decides the API.
    systemProperty("gl.lib", glLibrary)
    systemProperty("org.lwjgl.opengles.explicitInit", "true")
    // -Pshots=night,fork renders only the shots whose name contains one of these.
    systemProperty("shots.only", (findProperty("shots") as String?) ?: "")
    outputs.upToDateWhen { false }
    testLogging { showStandardStreams = true }

    // Start a virtual display if there is none; stop it again whatever the tests did.
    val display = ":" + (90 + (System.nanoTime() % 400).toInt())
    val needsDisplay = System.getenv("DISPLAY").isNullOrEmpty()
    if (needsDisplay) {
        environment("DISPLAY", display)
        environment("LIBGL_ALWAYS_SOFTWARE", "1")
        doFirst {
            ProcessBuilder("Xvfb", display, "-screen", "0", "1280x720x24", "-nolisten", "tcp")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            Thread.sleep(1200)
        }
        finalizedBy("stopXvfb")
    }
}

tasks.register<Exec>("stopXvfb") {
    val display = tasks.test.get().environment["DISPLAY"]?.toString() ?: ""
    onlyIf { display.isNotEmpty() && System.getenv("DISPLAY").isNullOrEmpty() }
    commandLine("pkill", "-f", "Xvfb $display -screen")
    isIgnoreExitValue = true
}
