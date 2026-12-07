package com.pacenote.online

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** Timings of a [RelayCheck]. The defaults are for a free Render server; tests shorten them. */
data class CheckOptions(
    /** How long to keep trying in all. A sleeping free server takes about 50 seconds to wake. */
    val totalMs: Long = 90_000,
    /** After this long without an answer the server is taken to be waking up. */
    val slowMs: Long = 3_000,
    /** The longest one request may take; a waking server holds the first one until it is up. */
    val attemptMs: Long = 60_000,
    /** The wait before asking again after the host said it is not ready (502, 503, 504). */
    val retryMs: Long = 2_000,
)

/**
 * Asks a room server whether it is there, on its `/health` page, without making a room. Runs on
 * its own thread; the screen reads [state] each frame, so nothing here calls back.
 *
 * A free Render server that has slept answers its first request only once it has woken, which can
 * take most of a minute: the check says [State.WAKING] meanwhile and keeps trying for
 * [CheckOptions.totalMs].
 */
class RelayCheck private constructor(
    private val input: String,
    private val options: CheckOptions,
) {
    enum class State {
        CHECKING,
        /** No answer yet after [CheckOptions.slowMs], or the host said it is starting the server. */
        WAKING,
        /** The room server answered: rooms can be made and joined on it. */
        UP,
        /** Nothing typed. */
        EMPTY,
        /** What was typed cannot be an address. */
        MALFORMED,
        /** No such name on the internet: a mistyped address, or no internet on this phone. */
        NO_SUCH_HOST,
        /** The host exists but nothing listens there (connection refused, no route). */
        REFUSED,
        /** The host answered, but has no server at that address (Render's "not found"). */
        NOT_FOUND,
        /** Something answered, but it is not a Pacenote room server. */
        NOT_A_RELAY,
        /** The secure connection failed: the address may be wrong, or the network interferes. */
        SECURE_FAILED,
        /** No answer in all of [CheckOptions.totalMs]. */
        TIMED_OUT,
        CANCELLED,
    }

    @Volatile
    var state = State.CHECKING
        private set

    /** The address as a person reads it ([RelayUrl.display]); null if it is not one. */
    val display: String? = RelayUrl.display(input)

    /** Where the check asks. */
    val url: String? = RelayUrl.health(input)

    /** The HTTP status of the last answer, or the exception's message, for the curious. */
    @Volatile
    var detail: String? = null
        private set

    /** How long the answer took, once [State.UP]. */
    @Volatile
    var tookMs: Long? = null
        private set

    private val started = System.nanoTime()
    @Volatile
    private var call: Call? = null
    @Volatile
    private var cancelled = false

    val elapsedMs: Long get() = (System.nanoTime() - started) / 1_000_000

    val finished: Boolean get() = state != State.CHECKING && state != State.WAKING

    fun cancel() {
        cancelled = true
        call?.cancel()
    }

    private fun run() {
        val target = url
        if (target == null) {
            state = if (input.isBlank()) State.EMPTY else State.MALFORMED
            return
        }
        val deadline = started + options.totalMs * 1_000_000
        val watcher = Thread {
            // Marks a slow first answer as a server waking up, while the request waits on.
            try {
                Thread.sleep(options.slowMs)
                if (state == State.CHECKING) state = State.WAKING
            } catch (_: InterruptedException) {
            }
        }.apply { isDaemon = true; start() }
        try {
            while (!cancelled) {
                val left = (deadline - System.nanoTime()) / 1_000_000
                if (left <= 0) {
                    state = State.TIMED_OUT
                    return
                }
                val limit = minOf(left, options.attemptMs)
                val c = http.newBuilder()
                    .callTimeout(limit, TimeUnit.MILLISECONDS)
                    .readTimeout(limit, TimeUnit.MILLISECONDS)
                    .build()
                    .newCall(Request.Builder().url(target).header("Cache-Control", "no-cache").header("Accept", "text/plain").build())
                call = c
                val outcome = attempt(c)
                if (cancelled) break
                if (outcome != null) {
                    state = outcome
                    if (outcome == State.UP) tookMs = elapsedMs
                    return
                }
                // Not ready yet: the host is starting the server.
                state = State.WAKING
                Thread.sleep(minOf(options.retryMs, maxOf(0, (deadline - System.nanoTime()) / 1_000_000)))
            }
            state = State.CANCELLED
        } catch (_: InterruptedException) {
            state = State.CANCELLED
        } finally {
            watcher.interrupt()
        }
    }

    /** One request: the final state, or null to try again. */
    private fun attempt(c: Call): State? = try {
        c.execute().use { response ->
            detail = "HTTP ${response.code}"
            val body = response.body?.string()?.take(200)?.trim() ?: ""
            when {
                response.code == 200 && body == "ok" -> State.UP
                // A host's own "starting your service" page, rather than the server: ask again.
                WAKING_WORDS.any { body.contains(it, ignoreCase = true) } -> null
                response.code == 200 -> State.NOT_A_RELAY
                response.code in RETRY_CODES -> null
                // Render answers for every name under onrender.com, and says when it has no such service.
                response.code == 404 && response.header("x-render-routing")?.startsWith("no-") == true -> State.NOT_FOUND
                else -> State.NOT_A_RELAY
            }
        }
    } catch (e: UnknownHostException) {
        detail = e.message
        State.NO_SUCH_HOST
    } catch (e: ConnectException) {
        detail = e.message
        State.REFUSED
    } catch (e: NoRouteToHostException) {
        detail = e.message
        State.REFUSED
    } catch (e: SSLException) {
        detail = e.message
        State.SECURE_FAILED
    } catch (e: InterruptedIOException) {
        // Timed out: one attempt's limit, or the whole window.
        detail = e.message
        if (cancelled) State.CANCELLED else if (System.nanoTime() - started >= options.totalMs * 1_000_000) State.TIMED_OUT else null
    } catch (e: IOException) {
        // Reset or closed while the host was starting the server: ask again.
        detail = e.message
        if (cancelled) State.CANCELLED else null
    }

    companion object {
        private val RETRY_CODES = setOf(502, 503, 504)
        private val WAKING_WORDS = listOf("waking", "starting", "spinning up", "service unavailable")

        private val http: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
        }

        /** Starts checking the server typed as [input] on a thread of its own. */
        @JvmStatic
        @JvmOverloads
        fun start(input: String, options: CheckOptions = CheckOptions()): RelayCheck =
            RelayCheck(input, options).also { check ->
                Thread({ check.run() }, "relay-check").apply { isDaemon = true }.start()
            }
    }
}
