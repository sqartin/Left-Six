package com.pacenote.online

import org.junit.Assume
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.TimeUnit

/** The real relay from `server/`, run as a child process for a test. */
class RelayServer private constructor(val port: Int, private val process: Process) {
    val url = "ws://127.0.0.1:$port/ws"

    fun stop() {
        process.destroy()
        if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly().waitFor(3, TimeUnit.SECONDS)
    }

    companion object {
        private val repoRoot: File by lazy {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null && !File(dir, "server/src/relay.js").isFile) dir = dir.parentFile
            checkNotNull(dir) { "server/src/relay.js not found above ${System.getProperty("user.dir")}" }
        }

        private val node: String? by lazy {
            val candidates = listOfNotNull(System.getenv("NODE_BIN"), "/opt/node22/bin/node") +
                (System.getenv("PATH") ?: "").split(File.pathSeparator).map { "$it/node" }
            candidates.firstOrNull { File(it).canExecute() }
        }

        fun freePort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

        /**
         * Starts `server/src/server.js` as shipped, or, when [options] (a JSON object of
         * `createRelay` options) is given, the same relay through the test launcher.
         */
        fun start(port: Int = freePort(), options: String? = null): RelayServer {
            val nodeBin = node
            Assume.assumeTrue("node not found; set NODE_BIN to run the relay tests", nodeBin != null)
            check(File(repoRoot, "server/node_modules/ws").isDirectory) { "run `npm ci` in server/ first" }
            val command = if (options == null) {
                listOf(nodeBin!!, File(repoRoot, "server/src/server.js").path)
            } else {
                val launcher = File(checkNotNull(RelayServer::class.java.getResource("/relay-launcher.mjs")).toURI())
                listOf(nodeBin!!, launcher.path, File(repoRoot, "server/src/relay.js").path)
            }
            val builder = ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            builder.environment()["PORT"] = port.toString()
            if (options != null) builder.environment()["RELAY_OPTS"] = options
            val server = RelayServer(port, builder.start())
            val deadline = System.nanoTime() + 15_000_000_000L
            while (!server.healthy()) {
                if (!server.process.isAlive || System.nanoTime() > deadline) {
                    server.stop()
                    error("relay did not come up on port $port")
                }
                Thread.sleep(25)
            }
            return server
        }
    }

    private fun healthy(): Boolean = try {
        val c = URL("http://127.0.0.1:$port/health").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
        c.connectTimeout = 500
        c.readTimeout = 500
        try {
            c.responseCode == 200
        } finally {
            c.disconnect()
        }
    } catch (_: java.io.IOException) {
        false
    }
}

/** Polls until [condition] holds; fails with [what] and the latest [describe] if it never does. */
fun await(what: String, timeoutMs: Long = 5_000, describe: () -> String = { "" }, condition: () -> Boolean) {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000
    while (!condition()) {
        if (System.nanoTime() > deadline) throw AssertionError("timed out after $timeoutMs ms waiting for: $what ${describe()}")
        Thread.sleep(5)
    }
}
