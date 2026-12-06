package com.pacenote.rally

import org.junit.Assume
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.TimeUnit

/** The real room server from `server/`, run as a child process for a test. */
class RelayServer private constructor(val port: Int, private val process: Process) {
    /** What a player would type into the app. */
    val address = "127.0.0.1:$port"

    fun stop() {
        process.destroy()
        if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly().waitFor(3, TimeUnit.SECONDS)
    }

    private fun healthy(): Boolean = try {
        val c = URL("http://127.0.0.1:$port/health").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        c.connectTimeout = 500
        c.readTimeout = 500
        try {
            c.responseCode == 200
        } finally {
            c.disconnect()
        }
    } catch (_: IOException) {
        false
    }

    companion object {
        fun start(): RelayServer {
            var root: File? = File(System.getProperty("user.dir")).absoluteFile
            while (root != null && !File(root, "server/src/server.js").isFile) root = root.parentFile
            val node = (listOfNotNull(System.getenv("NODE_BIN"), "/opt/node22/bin/node") +
                (System.getenv("PATH") ?: "").split(File.pathSeparator).map { "$it/node" }).firstOrNull { File(it).canExecute() }
            Assume.assumeTrue("needs node and server/node_modules (run npm ci in server/)", root != null && node != null && File(root, "server/node_modules/ws").isDirectory)
            val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val builder = ProcessBuilder(node, File(root, "server/src/server.js").path)
                .redirectErrorStream(true).redirectOutput(File("/dev/null"))
            builder.environment()["PORT"] = port.toString()
            val server = RelayServer(port, builder.start())
            val deadline = System.nanoTime() + 15_000_000_000L
            while (!server.healthy()) {
                if (!server.process.isAlive || System.nanoTime() > deadline) {
                    server.stop()
                    error("the room server did not come up on port $port")
                }
                Thread.sleep(25)
            }
            return server
        }
    }
}
