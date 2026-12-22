package io.github.remdee13.pavlovtv.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Real remote buttons, arrows and OK included, in any app: through "Android TV Remote", the
 * service Google puts on Android TV for its own phone remote. PavlovTV runs on the same TV and
 * talks to it over the loopback address only, so nothing leaves the TV.
 *
 * Android itself gives apps arrow keys from version 13 on; this works on the older TVs too.
 * The service obeys only remotes the user has paired: it shows a code on the TV, once, and the
 * phone page sends it back ([beginPairing], [finishPairing]). Both sides then know each other by
 * certificate: ours is [TvRemoteIdentity], theirs is kept in [pin].
 */
class TvRemote(
    private val dir: File,
    private val scope: CoroutineScope,
    private val host: String = "127.0.0.1",
    private val remotePort: Int = 6466,
    private val pairingPort: Int = 6467,
) {
    /** NONE: this TV has no such service (Fire TV, some boxes). */
    enum class Link { NONE, UNPAIRED, PAIRED }

    /** A held button is DOWN, then UP. */
    enum class Press(internal val wire: Int) { DOWN(1), UP(2), SHORT(3) }

    enum class Pairing { DONE, WRONG_CODE, FAILED }

    private val identity by lazy { TvRemoteIdentity.loadOrCreate(dir) }
    private val pinFile = File(dir, "tv.der")

    /** The service's certificate from the pairing; another one means it is not the same service. */
    @Volatile private var pin: ByteArray? = runCatching { pinFile.readBytes() }.getOrNull()

    /** Times in a row the service turned us away: it was reset, or the user removed the pairing. */
    @Volatile private var refusals = 0
    @Volatile private var triedAt = 0L
    @Volatile private var found: Pair<Long, Boolean>? = null
    private val sessionLock = Mutex()
    private var session: Session? = null
    private val pairingLock = Mutex()
    private var pairing: SSLSocket? = null
    private var pairingEnd: Job? = null

    suspend fun link(): Link {
        if (pin != null && refusals < MAX_REFUSALS) return Link.PAIRED
        val now = System.nanoTime()
        val known = found?.takeIf { now - it.first < RECHECK_NS }?.second
        val there = known ?: withContext(Dispatchers.IO) {
            runCatching { Socket().use { it.connect(InetSocketAddress(host, pairingPort), PROBE_MS) } }.isSuccess
        }.also { found = now to it }
        return if (there) Link.UNPAIRED else Link.NONE
    }

    /**
     * Opens the link ahead of the first press, so that one is as quick as the rest. Turned away, it
     * still tries now and then: the service may only have been starting.
     */
    suspend fun warmUp() {
        if (pin != null && (refusals < MAX_REFUSALS || System.nanoTime() - triedAt > RECHECK_NS)) session()
    }

    /** Presses a button, a KeyEvent.KEYCODE_* number. False when the service did not take it. */
    suspend fun press(key: Int, press: Press = Press.SHORT): Boolean {
        if (link() != Link.PAIRED) return false
        val message = ProtoWriter().message(KEY_INJECT) { int(1, key).int(2, press.wire) }
        // The service closes idle links: a dead one shows on the first try only.
        repeat(2) {
            val session = session() ?: return false
            if (withContext(Dispatchers.IO) { session.send(message) }) return true
        }
        return false
    }

    fun close() {
        session?.close()
        session = null
    }

    /** Makes the TV show its code. */
    suspend fun beginPairing(): Boolean = pairingLock.withLock {
        withContext(Dispatchers.IO) {
            endPairing()
            try {
                val socket = connect(pairingPort, null)
                pairing = socket
                pairingEnd = scope.launch {
                    delay(PAIRING_MS)
                    cancelPairing()
                }
                val shown = exchange(socket, PAIRING_ACK) { message(PAIRING_REQUEST) { text(1, SERVICE_NAME).text(2, CLIENT_NAME) } } &&
                    exchange(socket, OPTIONS) {
                        message(OPTIONS) {
                            message(1) { int(1, HEXADECIMAL).int(2, CODE_LENGTH) }
                            int(3, ROLE_INPUT)
                        }
                    } &&
                    exchange(socket, CONFIGURATION_ACK) {
                        message(CONFIGURATION) {
                            message(1) { int(1, HEXADECIMAL).int(2, CODE_LENGTH) }
                            int(2, ROLE_INPUT)
                        }
                    }
                if (!shown) endPairing()
                shown
            } catch (_: IOException) {
                endPairing()
                false
            } catch (_: IllegalArgumentException) {
                endPairing()
                false
            }
        }
    }

    /** The code the user read off the TV. After a wrong one the TV keeps showing the same code. */
    suspend fun finishPairing(code: String): Pairing = pairingLock.withLock {
        val socket = pairing ?: return Pairing.FAILED
        withContext(Dispatchers.IO) {
            try {
                val theirs = socket.session.peerCertificates.first() as X509Certificate
                val secret = secret(identity.certificate, theirs, code) ?: return@withContext Pairing.WRONG_CODE
                val done = exchange(socket, SECRET_ACK) { message(SECRET) { bytes(1, secret) } }
                endPairing()
                if (!done) return@withContext Pairing.FAILED
                pinFile.writeBytes(theirs.encoded)
                pin = theirs.encoded
                refusals = 0
                close()
                Pairing.DONE
            } catch (_: IOException) {
                endPairing()
                Pairing.FAILED
            } catch (_: IllegalArgumentException) {
                endPairing()
                Pairing.FAILED
            }
        }
    }

    /** Takes the code off the TV. */
    suspend fun cancelPairing() = pairingLock.withLock { withContext(Dispatchers.IO) { endPairing() } }

    private fun endPairing() {
        runCatching { pairing?.close() }
        pairing = null
        pairingEnd?.cancel()
        pairingEnd = null
    }

    private fun exchange(socket: SSLSocket, answer: Int, fill: ProtoWriter.() -> Unit): Boolean {
        val message = ProtoWriter().int(1, PAIRING_VERSION).int(2, STATUS_OK).apply(fill)
        socket.outputStream.run {
            write(message.delimited())
            flush()
        }
        val reply = ProtoMessage.read(socket.inputStream) ?: return false
        return reply.int(2) == STATUS_OK && answer in reply
    }

    private suspend fun session(): Session? = sessionLock.withLock {
        session?.takeIf { it.open }?.let { return it }
        val pin = pin ?: return null
        triedAt = System.nanoTime()
        val made = withContext(Dispatchers.IO) {
            try {
                Session(connect(remotePort, pin))
            } catch (_: TurnedAway) {
                refusals++
                null
            } catch (_: IOException) {
                null
            }
        } ?: return null
        session = made
        scope.launch(Dispatchers.IO) { made.listen() }
        if (withTimeoutOrNull(READY_MS) { made.ready.await() } != true) {
            made.close()
            return null
        }
        refusals = 0
        made
    }

    /**
     * The service was there and hung up before its greeting. That is how "don't know you" looks from
     * here: its reason does not always arrive before the end of the connection.
     */
    private class TurnedAway(cause: IOException) : IOException(cause)

    /** An open link: answers the service's greetings and pings for as long as it lasts. */
    private inner class Session(private val socket: SSLSocket) {
        val ready = CompletableDeferred<Boolean>()
        val open: Boolean get() = !socket.isClosed
        private var features = FEATURES
        private var greeted = false
        /** We hung up, not the service. The socket cannot tell: it also closes itself on a refusal. */
        @Volatile private var ours = false

        fun send(message: ProtoWriter): Boolean = try {
            synchronized(this) {
                socket.outputStream.write(message.delimited())
                socket.outputStream.flush()
            }
            true
        } catch (_: IOException) {
            close()
            false
        }

        fun listen() {
            try {
                socket.soTimeout = SILENCE_MS
                val input = BufferedInputStream(socket.inputStream)
                while (true) {
                    val message = ProtoMessage.read(input) ?: break
                    greeted = true
                    when {
                        CONFIGURE in message -> {
                            features = features and message.message(CONFIGURE).int(1)
                            send(
                                ProtoWriter().message(CONFIGURE) {
                                    int(1, features)
                                    message(2) { text(1, CLIENT_NAME).text(2, CLIENT_NAME).int(3, 1).text(4, "1").text(5, SERVICE_NAME).text(6, "1.0.0") }
                                },
                            )
                        }
                        SET_ACTIVE in message -> {
                            send(ProtoWriter().message(SET_ACTIVE) { int(1, features) })
                            ready.complete(true)
                        }
                        PING in message -> send(ProtoWriter().message(PONG) { int(1, message.message(PING).int(1)) })
                    }
                }
            } catch (_: SocketTimeoutException) {
                // Silence is not a refusal.
                close()
            } catch (_: IOException) {
                // The end of the link: what it means is decided below.
            } catch (_: IllegalArgumentException) {
                // Not a message we can read: start over with a new link.
            } finally {
                if (!greeted && !ours) refusals++
                close()
            }
        }

        fun close() {
            ours = true
            runCatching { socket.close() }
            ready.complete(false)
        }
    }

    /**
     * An encrypted link to the service, showing our certificate. With [expected] only the service
     * we paired with will do. Without it, during pairing, any certificate is taken: the code the
     * user copies is made from both certificates, so a stranger in between would not pass.
     */
    private fun connect(port: Int, expected: ByteArray?): SSLSocket {
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("client only")

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                if (chain.isEmpty() || (expected != null && !chain[0].encoded.contentEquals(expected))) throw CertificateException("another service")
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        // Lives in memory only, but Java wants a password on every key.
        val password = "memory".toCharArray()
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("remote", identity.key, password, arrayOf(identity.certificate))
        }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, password) }
        val context = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, arrayOf(trust), null) }
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress(host, port), CONNECT_MS)
            plain.tcpNoDelay = true
            plain.soTimeout = ANSWER_MS
        } catch (e: IOException) {
            runCatching { plain.close() }
            throw e
        }
        try {
            val socket = context.socketFactory.createSocket(plain, host, port, true) as SSLSocket
            socket.startHandshake()
            return socket
        } catch (e: IOException) {
            runCatching { plain.close() }
            throw if (e is SocketTimeoutException) e else TurnedAway(e)
        }
    }

    internal companion object {
        /**
         * Proof that the user read the code: a hash of both public keys and the code's last four
         * digits. Its first byte has to match the code's first two; null means a mistyped code.
         */
        fun secret(ours: X509Certificate, theirs: X509Certificate, code: String): ByteArray? {
            val digits = code.filterNot { it.isWhitespace() }
            if (digits.length != CODE_LENGTH || digits.any { it.digitToIntOrNull(16) == null }) return null
            val hash = hash(ours, theirs, digits)
            return hash.takeIf { it[0] == digits.take(2).toInt(16).toByte() }
        }

        fun hash(ours: X509Certificate, theirs: X509Certificate, digits: String): ByteArray = MessageDigest.getInstance("SHA-256").run {
            for (key in listOf(ours.publicKey as RSAPublicKey, theirs.publicKey as RSAPublicKey)) {
                update(unsigned(key.modulus))
                update(unsigned(key.publicExponent))
            }
            update(digits.drop(2).chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            digest()
        }

        private fun unsigned(value: BigInteger) = value.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }

        const val CODE_LENGTH = 6
        private const val CLIENT_NAME = "PavlovTV"
        private const val SERVICE_NAME = "atvremote"

        // Pairing messages.
        const val PAIRING_VERSION = 2
        const val STATUS_OK = 200
        const val PAIRING_REQUEST = 10
        const val PAIRING_ACK = 11
        const val OPTIONS = 20
        const val CONFIGURATION = 30
        const val CONFIGURATION_ACK = 31
        const val SECRET = 40
        const val SECRET_ACK = 41
        private const val HEXADECIMAL = 3
        private const val ROLE_INPUT = 1

        // Remote messages.
        const val CONFIGURE = 1
        const val SET_ACTIVE = 2
        const val PING = 8
        const val PONG = 9
        const val KEY_INJECT = 10

        /** What we use of the service: pings, keys, power, volume. */
        private const val FEATURES = 1 or 2 or 32 or 64

        private const val MAX_REFUSALS = 2
        private const val PROBE_MS = 400
        private const val RECHECK_NS = 15_000_000_000L
        private const val CONNECT_MS = 1_500
        private const val ANSWER_MS = 10_000
        private const val READY_MS = 4_000L
        /** The service pings every five seconds. */
        private const val SILENCE_MS = 20_000
        private const val PAIRING_MS = 3 * 60_000L
    }
}
