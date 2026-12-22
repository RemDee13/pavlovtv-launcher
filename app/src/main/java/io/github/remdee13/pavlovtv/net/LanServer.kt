package io.github.remdee13.pavlovtv.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tiny web server for the local network, used to send things from a phone to the TV
 * (photos, news links). Typing on a TV remote is slow; a phone keyboard is not.
 *
 * The phone opens http://<tv-ip>:<port>/<token>. The random token keeps other people on the
 * same Wi-Fi out. A server only runs while the matching TV screen is open, listens on the
 * home network's IPv4 address only (not on a public IPv6 one), and serves a few phones at a time.
 *
 * The phone remote is the exception: with [permanent] the port and the (much longer) token stay
 * the same and the server runs for as long as the TV does, so a phone can keep the address. It
 * then listens whatever address the TV gets, and turns away everyone outside the home network.
 *
 * [handle] receives the path after the token: "" for the page itself, "upload" for
 * "/<token>/upload", and so on.
 */
class LanServer(
    private val maxBody: Int,
    private val permanent: Permanent? = null,
    private val handle: suspend (Request) -> Response,
) {
    class Permanent(val token: String, val port: Int)

    class Request(val method: String, val path: String, val body: ByteArray)

    /** [keepSeconds]: how long the phone may use its copy without asking again; 0 is not at all. */
    class Response(val code: Int, val type: String, val body: ByteArray, val fileName: String? = null, val keepSeconds: Int = 0) {
        companion object {
            fun html(html: String, keepSeconds: Int = 0) = Response(200, "text/html; charset=utf-8", html.toByteArray(), keepSeconds = keepSeconds)
            fun json(json: String) = Response(200, "application/json; charset=utf-8", json.toByteArray())
            fun text(code: Int, text: String) = Response(code, "text/plain; charset=utf-8", text.toByteArray())
        }
    }

    val token: String = permanent?.token ?: randomToken(6)
    private var socket: ServerSocket? = null
    private var job: Job? = null
    private val clients = AtomicInteger()
    /** Phones connected to a [permanent] server. */
    private val kept: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val misses = AtomicInteger()
    /** Bodies are held in memory: only a couple at once, whatever a phone or a stranger sends. */
    private val bodies = Semaphore(MAX_BODIES)

    /** Starts listening and returns the address to show as a QR code, or null without a network. */
    fun start(scope: CoroutineScope): String? {
        val address = localAddress() ?: return null
        val server = ServerSocket().apply {
            reuseAddress = true
            runCatching { bind(InetSocketAddress(address, PREFERRED_PORT)) }.onFailure { bind(InetSocketAddress(address, 0)) }
        }
        accept(scope, server)
        return "http://${address.hostAddress}:${server.localPort}/$token"
    }

    /** Starts a [permanent] server, on IPv4 only, with or without a network. False while its port is taken. */
    fun listen(scope: CoroutineScope): Boolean {
        val port = checkNotNull(permanent).port
        val server = ServerSocket().apply { reuseAddress = true }
        if (runCatching { server.bind(InetSocketAddress(InetAddress.getByAddress(ByteArray(4)), port)) }.isFailure) {
            runCatching { server.close() }
            return false
        }
        accept(scope, server)
        return true
    }

    private fun accept(scope: CoroutineScope, server: ServerSocket) {
        socket = server
        job = scope.launch(Dispatchers.IO) {
            while (isActive && !server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                // Each client holds a thread: a flood must not starve the rest of the app.
                if (clients.incrementAndGet() > (if (permanent == null) MAX_CLIENTS else MAX_KEPT_CLIENTS) || (permanent != null && !atHome(client))) {
                    clients.decrementAndGet()
                    runCatching { client.close() }
                    continue
                }
                launch {
                    if (permanent != null) kept += client
                    try {
                        runCatching {
                            client.use {
                                if (server.isClosed) return@use
                                it.tcpNoDelay = true
                                it.soTimeout = 30_000
                                val input = BufferedInputStream(it.getInputStream())
                                // A new connection for every press would make the arrows lag.
                                while (serve(input, it.getOutputStream()) && permanent != null && !server.isClosed) it.soTimeout = KEEP_ALIVE_MS
                            }
                        }
                    } finally {
                        kept -= client
                        clients.decrementAndGet()
                    }
                }
            }
        }
    }

    /** From the same home network (or this TV), not from the internet through a router's open port. */
    private fun atHome(client: Socket): Boolean {
        val from = client.inetAddress
        return from is Inet4Address && (from.isSiteLocalAddress || from.isLinkLocalAddress || from.isLoopbackAddress)
    }

    fun stop() {
        runCatching { socket?.close() }
        job?.cancel()
        socket = null
        // A phone that is still connected must not get one more press in after "New link".
        kept.forEach { runCatching { it.close() } }
    }

    /** Answers one request. True when the connection can take another. */
    private suspend fun serve(input: InputStream, out: OutputStream): Boolean {
        val requestLine = readLine(input) ?: return false
        var length = 0
        while (true) {
            val line = readLine(input) ?: return false
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0 && line.substring(0, colon).trim().equals("content-length", ignoreCase = true)) {
                length = line.substring(colon + 1).trim().toIntOrNull() ?: 0
            }
        }
        val parts = requestLine.split(' ')
        if (parts.size < 2) return false
        val fullPath = parts[1].substringBefore('?')
        val path = when {
            fullPath == "/$token" -> ""
            fullPath.startsWith("/$token/") -> fullPath.removePrefix("/$token/")
            else -> {
                // Someone on the Wi-Fi trying tokens: after a few dozen misses the page closes for good
                // (the screen on the TV shows a new token next time it opens). A permanent token is
                // too long to guess, and closing its page would only help whoever wants it closed.
                if (permanent == null && misses.incrementAndGet() >= MAX_MISSES) stop()
                respond(out, Response.text(404, "not found"))
                return false
            }
        }
        if (length < 0 || length > maxBody) {
            respond(out, Response.text(413, "too large"))
            return false
        }
        bodies.withPermit {
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n < 0) break
                read += n
            }
            if (read < length) {
                respond(out, Response.text(400, "incomplete"))
                return false
            }
            respond(out, handle(Request(parts[0], path, body)))
        }
        return true
    }

    private fun readLine(input: InputStream): String? {
        val buffer = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buffer.isEmpty()) null else buffer.toString()
            if (b == '\n'.code) return buffer.toString().trimEnd('\r')
            buffer.append(b.toChar())
            if (buffer.length > 8192) return null
        }
    }

    private fun respond(out: OutputStream, response: Response) {
        val status = when (response.code) {
            200 -> "OK"; 400 -> "Bad Request"; 404 -> "Not Found"; 413 -> "Payload Too Large"; else -> "Error"
        }
        out.write(
            ("HTTP/1.1 ${response.code} $status\r\nContent-Type: ${response.type}\r\n" +
                // A file to keep: the phone saves it instead of showing it.
                (response.fileName?.let { "Content-Disposition: attachment; filename=\"$it\"\r\n" } ?: "") +
                "Content-Length: ${response.body.size}\r\n" +
                (if (permanent != null && response.code < 404) "Connection: keep-alive\r\nKeep-Alive: timeout=${KEEP_ALIVE_MS / 1000}\r\n" else "Connection: close\r\n") +
                (if (response.keepSeconds > 0) "Cache-Control: private, max-age=${response.keepSeconds}\r\n\r\n" else "Cache-Control: no-store\r\n\r\n")).toByteArray(),
        )
        out.write(response.body)
        out.flush()
    }

    companion object {
        private const val PREFERRED_PORT = 8765
        private const val MAX_CLIENTS = 16
        /** Phones keep a few connections open between presses. */
        private const val MAX_KEPT_CLIENTS = 32
        private const val KEEP_ALIVE_MS = 20_000
        private const val MAX_BODIES = 2
        /** A phone opening the QR code never misses; a browser may ask for /favicon.ico once or twice. */
        private const val MAX_MISSES = 30

        fun randomToken(length: Int): String = buildString {
            val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
            val random = SecureRandom()
            repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
        }

        /** Escapes text for HTML. */
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        /** Escapes text for a single-quoted JavaScript string inside a script tag. */
        fun js(s: String) = s.replace("\\", "\\\\").replace("'", "\\'").replace("<", "\\u003c").replace("\n", " ")

        /** Shared look of the phone pages: the launcher's glass card on its aurora colors. */
        const val PAGE_STYLE = """
body{margin:0;min-height:100vh;font-family:system-ui,-apple-system,sans-serif;color:#fff;background:linear-gradient(135deg,#0b1f3a,#3b2a7a 60%,#7c4dff);display:flex;align-items:center;justify-content:center}
.card{box-sizing:border-box;width:calc(100% - 48px);margin:24px;padding:28px;max-width:440px;border-radius:28px;background:rgba(255,255,255,.12);border:1px solid rgba(255,255,255,.3);backdrop-filter:blur(24px);-webkit-backdrop-filter:blur(24px);box-shadow:0 20px 60px rgba(0,0,0,.35)}
h1{margin:0 0 8px;font-size:24px}p{opacity:.8;line-height:1.4}
label,button{box-sizing:border-box;display:block;width:100%;cursor:pointer;margin-top:16px;padding:16px;border:0;border-radius:999px;text-align:center;font:600 16px system-ui,-apple-system,sans-serif;background:rgba(255,255,255,.9);color:#1b1b3a}
input[type=text]{box-sizing:border-box;width:100%;margin-top:16px;padding:15px 18px;border-radius:16px;border:1px solid rgba(255,255,255,.4);background:rgba(0,0,0,.25);color:#fff;font-size:16px;outline:none}
#s{margin-top:16px;min-height:1.4em;opacity:.9}
ul{padding-left:20px;margin:12px 0 0;opacity:.9}li{margin:4px 0}
"""

        /** The TV's address on the home network, or null without one. */
        fun localAddress(): Inet4Address? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress } as Inet4Address?
        }.getOrNull()
    }
}
