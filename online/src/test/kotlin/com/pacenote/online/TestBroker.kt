package com.pacenote.online

import org.junit.Assume
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * A local MQTT broker (aedes, `online/src/test/broker/`) run as a child process, standing in for
 * the public brokers, which tests cannot reach. Its dependencies are installed on first use.
 */
class TestBroker private constructor(val port: Int, private val process: Process) {
    /** As a public broker's address: MQTT over WebSocket on /mqtt. */
    val url = "ws://127.0.0.1:$port/mqtt"

    /** Cuts every client's connection without a goodbye, the way a broker shedding load does. */
    fun dropAll(): Int = get("/drop")?.toIntOrNull() ?: -1

    fun stop() {
        process.destroy()
        if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly().waitFor(3, TimeUnit.SECONDS)
    }

    private fun get(path: String): String? = try {
        val c = URL("http://127.0.0.1:$port$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        c.connectTimeout = 1000
        c.readTimeout = 1000
        try {
            if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null
        } finally {
            c.disconnect()
        }
    } catch (_: java.io.IOException) {
        null
    }

    companion object {
        private val dir: File by lazy {
            var root: File? = File(System.getProperty("user.dir")).absoluteFile
            while (root != null && !File(root, "online/src/test/broker/broker.mjs").isFile) root = root.parentFile
            File(checkNotNull(root) { "online/src/test/broker not found" }, "online/src/test/broker")
        }

        private val node: String? by lazy {
            (listOfNotNull(System.getenv("NODE_BIN"), "/opt/node22/bin/node") +
                (System.getenv("PATH") ?: "").split(File.pathSeparator).map { "$it/node" }).firstOrNull { File(it).canExecute() }
        }

        /** `npm ci` once, if the broker's node_modules are missing. */
        @Synchronized
        private fun install(nodeBin: String) {
            if (File(dir, "node_modules/aedes").isDirectory) return
            val npm = File(File(nodeBin).parentFile, "npm").takeIf { it.canExecute() }?.path ?: "npm"
            val p = ProcessBuilder(npm, "ci", "--no-audit", "--no-fund").directory(dir).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor(180, TimeUnit.SECONDS) && p.exitValue() == 0) { "npm ci in $dir failed:\n$out" }
        }

        fun start(): TestBroker {
            val nodeBin = node
            Assume.assumeTrue("node not found; set NODE_BIN to run the broker tests", nodeBin != null)
            install(nodeBin!!)
            val process = ProcessBuilder(nodeBin, File(dir, "broker.mjs").path).directory(dir).redirectErrorStream(true).start()
            val lines = BufferedReader(InputStreamReader(process.inputStream))
            var port = -1
            val reader = Thread {
                try {
                    while (true) {
                        val line = lines.readLine() ?: break
                        if (port < 0 && line.startsWith("listening ")) synchronized(lines) { port = line.substringAfter(' ').trim().toInt() }
                    }
                } catch (_: java.io.IOException) {
                }
            }.apply { isDaemon = true; start() }
            val deadline = System.nanoTime() + 15_000_000_000L
            while (synchronized(lines) { port } < 0) {
                if (!process.isAlive || System.nanoTime() > deadline) {
                    process.destroyForcibly()
                    error("the test broker did not start")
                }
                Thread.sleep(20)
            }
            check(reader.isAlive || port > 0)
            return TestBroker(port, process)
        }
    }
}
