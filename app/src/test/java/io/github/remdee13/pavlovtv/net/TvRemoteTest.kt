package io.github.remdee13.pavlovtv.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** [TvRemote] against a stand-in for the TV's remote service, over real encrypted sockets. */
class TvRemoteTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var tv: FakeService

    @Before fun start() { tv = FakeService() }

    @After fun stop() {
        scope.cancel()
        tv.close()
    }

    private fun remote() = TvRemote(folder.root, scope, "127.0.0.1", tv.remote.localPort, tv.pairing.localPort)

    @Test
    fun pairsOnceThenPressesButtons() = runBlocking {
        val remote = remote()
        assertEquals(TvRemote.Link.UNPAIRED, remote.link())
        assertFalse(remote.press(19))
        assertTrue(remote.beginPairing())
        val code = tv.code()
        val wrong = code.replaceRange(0, 1, if (code[0] == '0') "1" else "0")
        assertEquals(TvRemote.Pairing.WRONG_CODE, remote.finishPairing(wrong))
        // A typo does not cost the user a new code, and small letters are as good as big ones.
        assertEquals(TvRemote.Pairing.DONE, remote.finishPairing(code.lowercase()))
        assertEquals(TvRemote.Link.PAIRED, remote.link())
        assertTrue(remote.press(19))
        assertEquals(19 to 3, tv.key())
        assertTrue(remote.press(23, TvRemote.Press.DOWN))
        assertTrue(remote.press(23, TvRemote.Press.UP))
        assertEquals(23 to 1, tv.key())
        assertEquals(23 to 2, tv.key())
        assertEquals("answers the service's ping", 7, tv.pongs.poll(5, TimeUnit.SECONDS))

        // The TV was off in between: a new process, the same pairing.
        val later = remote()
        assertEquals(TvRemote.Link.PAIRED, later.link())
        assertTrue(later.press(4))
        assertEquals(4 to 3, tv.key())
    }

    @Test
    fun asksToPairAgainWhenTheServiceForgot() = runBlocking {
        remote().run {
            beginPairing()
            finishPairing(tv.code())
        }
        val ours = tv.known
        // Many times over: the refusal can arrive as a reason or as a bare end of the connection.
        repeat(25) {
            val remote = remote()
            tv.known = null
            repeat(2) { assertFalse(remote.press(19)) }
            assertEquals(TvRemote.Link.UNPAIRED, remote.link())
        }
        // The service was only busy starting: a phone page that is open finds it again.
        tv.known = ours
        val back = remote()
        assertTrue(back.press(19))
        assertEquals(TvRemote.Link.PAIRED, back.link())
    }

    @Test
    fun noServiceOnThisTv() = runBlocking {
        val remote = remote()
        tv.close()
        assertEquals(TvRemote.Link.NONE, remote.link())
        assertFalse(remote.beginPairing())
    }

    @Test
    fun certificateIsSoundAndKept() {
        val made = TvRemoteIdentity.loadOrCreate(folder.root)
        made.certificate.verify(made.certificate.publicKey)
        made.certificate.checkValidity()
        assertArrayEquals(made.certificate.encoded, TvRemoteIdentity.loadOrCreate(folder.root).certificate.encoded)
    }

    @Test
    fun protoNumbersAndLengths() {
        val message = ProtoMessage.parse(ProtoWriter().int(1, 200).message(40) { bytes(1, ByteArray(300) { 5 }) }.toByteArray())
        assertEquals(200, message.int(1))
        assertEquals(300, message.message(40).bytes(1).size)
        // The bytes other remotes send to start a pairing.
        assertArrayEquals(
            byteArrayOf(8, 2, 16, 200.toByte(), 1, 162.toByte(), 1, 8, 10, 4, 8, 3, 16, 6, 24, 1),
            ProtoWriter().int(1, 2).int(2, 200).message(20) { message(1) { int(1, 3).int(2, 6) }.int(3, 1) }.toByteArray(),
        )
    }

    @Test
    fun tvNameOnTheNetwork() {
        fun question(name: String, type: Int) = byteArrayOf(0x12, 0x34, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0) +
            name.split('.').fold(ByteArray(0)) { all, part -> all + part.length.toByte() + part.toByteArray() } + byteArrayOf(0, 0, type.toByte(), 0, 1)
        val address = byteArrayOf(192.toByte(), 168.toByte(), 0, 7)
        val ask = question("PavlovTV-x7k2.local", 1)
        val direct = Mdns.reply(ask, ask.size, "pavlovtv-x7k2", address, direct = true)
        assertNotNull(direct)
        assertEquals("the phone's own number comes back", 0x34, direct!![1].toInt())
        assertArrayEquals(address, direct.copyOfRange(direct.size - 4, direct.size))
        val shared = Mdns.reply(ask, ask.size, "pavlovtv-x7k2", address, direct = false)!!
        assertEquals(0, shared[1].toInt())
        assertNull(Mdns.reply(question("other.local", 1), 28, "pavlovtv-x7k2", address, direct = true))
        assertNull("an answer is not a question", Mdns.reply(shared, shared.size, "pavlovtv-x7k2", address, direct = false))
        // Cut short anywhere, it is ignored, never a crash.
        for (cut in ask.indices) assertNull(Mdns.reply(ask, cut, "pavlovtv-x7k2", address, direct = true))
    }

    /** Pairs and takes keys the way the real service does, as far as [TvRemote] can tell. */
    private class FakeService {
        private val identity = TvRemoteIdentity.create("atvremote")
        @Volatile var known: X509Certificate? = null
        private val codes = LinkedBlockingQueue<String>()
        private val keys = LinkedBlockingQueue<Pair<Int, Int>>()
        val pongs = LinkedBlockingQueue<Int>()
        val pairing = listen(anyone = true) { pair(it) }
        val remote = listen(anyone = false) { control(it) }

        fun code(): String = codes.poll(5, TimeUnit.SECONDS)!!
        fun key(): Pair<Int, Int> = keys.poll(5, TimeUnit.SECONDS)!!
        fun close() {
            pairing.close()
            remote.close()
        }

        private fun listen(anyone: Boolean, serve: (SSLSocket) -> Unit): SSLServerSocket {
            val trust = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                    if (!anyone && chain[0] != known) throw java.security.cert.CertificateException("not paired")
                }
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setKeyEntry("tv", identity.key, CharArray(0), arrayOf(identity.certificate))
            }
            val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
            val context = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, arrayOf(trust), null) }
            val server = (context.serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply { needClientAuth = true }
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val client = runCatching { server.accept() as SSLSocket }.getOrNull() ?: break
                    thread(isDaemon = true) {
                        try {
                            client.use(serve)
                        } catch (_: SSLException) {
                        } catch (_: java.io.IOException) {
                        }
                    }
                }
            }
            return server
        }

        private fun SSLSocket.say(fill: ProtoWriter.() -> Unit) {
            outputStream.write(ProtoWriter().apply(fill).delimited())
            outputStream.flush()
        }

        private fun pair(client: SSLSocket) {
            client.startHandshake()
            val theirs = client.session.peerCertificates[0] as X509Certificate
            var code = ""
            while (true) {
                val message = ProtoMessage.read(client.inputStream) ?: return
                fun answer(fill: ProtoWriter.() -> Unit) = client.say { int(1, 2).int(2, 200).fill() }
                when {
                    TvRemote.PAIRING_REQUEST in message -> answer { message(TvRemote.PAIRING_ACK) { text(1, "tv") } }
                    TvRemote.OPTIONS in message -> answer { message(TvRemote.OPTIONS) { int(3, 1) } }
                    TvRemote.CONFIGURATION in message -> {
                        val end = "7B3F"
                        code = "%02X".format(TvRemote.hash(theirs, identity.certificate, "00$end")[0]) + end
                        answer { bytes(TvRemote.CONFIGURATION_ACK, ByteArray(0)) }
                        codes += code
                    }
                    TvRemote.SECRET in message -> {
                        val right = message.message(TvRemote.SECRET).bytes(1).contentEquals(TvRemote.hash(theirs, identity.certificate, code))
                        if (!right) return client.say { int(1, 2).int(2, 402) }
                        known = theirs
                        answer { message(TvRemote.SECRET_ACK) { bytes(1, ByteArray(32)) } }
                    }
                }
            }
        }

        private fun control(client: SSLSocket) {
            client.startHandshake()
            client.say { message(TvRemote.CONFIGURE) { int(1, 622) } }
            while (true) {
                val message = ProtoMessage.read(client.inputStream) ?: return
                when {
                    TvRemote.CONFIGURE in message -> {
                        client.say { message(TvRemote.SET_ACTIVE) { } }
                        client.say { message(TvRemote.PING) { int(1, 7) } }
                    }
                    TvRemote.PONG in message -> pongs += message.message(TvRemote.PONG).int(1)
                    TvRemote.KEY_INJECT in message -> message.message(TvRemote.KEY_INJECT).let { keys += it.int(1) to it.int(2) }
                }
            }
        }
    }
}
