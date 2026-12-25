package io.github.remdee13.pavlovtv.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** [AdbLink] against a stand-in for the TV's debugging that is as strict as adb's description. */
class AdbLinkTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var tv: FakeDebugging

    @Before fun start() { tv = FakeDebugging() }

    @After fun stop() {
        scope.cancel()
        tv.close()
    }

    private fun link() = AdbLink(folder.root, scope, "/data/app/~~x==/base.apk", tv.port)

    private suspend fun AdbLink.waitFor(state: AdbLink.State) = withTimeout(5_000) { while (state() != state) delay(10) }

    /** The left side was written by Google's own adb ("adb keygen"), not by us. */
    @Test
    fun publicKeyIsWhatAdbWrites() {
        val reference = REFERENCE
        val bytes = Base64.getDecoder().decode(reference)
        val modulus = BigInteger(1, bytes.copyOfRange(8, 8 + 256).reversedArray())
        assertEquals(reference, AdbKey.encode(modulus))
    }

    @Test
    fun keyIsKept() {
        val file = File(folder.root, "new/key.der")
        assertArrayEquals(AdbKey.loadOrCreate(file).introduction, AdbKey.loadOrCreate(file).introduction)
    }

    @Test
    fun asksOnceThenPresses() = runBlocking {
        val link = link()
        assertEquals(AdbLink.State.ASK, link.state())
        assertFalse("nothing goes to a TV that was not asked", link.press(19, Press.SHORT))
        assertEquals(0, tv.questions)
        link.ask()
        link.waitFor(AdbLink.State.ASKING)
        assertFalse(link.press(19, Press.SHORT))
        tv.answer(always = true)
        link.waitFor(AdbLink.State.READY)
        assertTrue(link.press(19, Press.SHORT))
        assertTrue(link.press(23, Press.DOWN))
        assertTrue(link.press(23, Press.UP))
        assertEquals(listOf("19 SHORT", "23 DOWN", "23 UP"), List(3) { tv.key() })
        assertEquals(
            "exec:export CLASSPATH='/data/app/~~x==/base.apk'; exec app_process /system/bin io.github.remdee13.pavlovtv.net.KeyHelper 2>&1",
            tv.commands.single(),
        )

        // The TV was off in between: no second question.
        link.close()
        val later = link()
        assertEquals(AdbLink.State.READY, later.state())
        later.warmUp()
        assertTrue(later.press(20, Press.SHORT))
        assertEquals("20 SHORT", tv.key())
        assertEquals(1, tv.questions)
    }

    @Test
    fun anIdleLinkClosedByTheTvComesBack() = runBlocking {
        val link = allowed()
        repeat(20) {
            tv.hangUp()
            assertTrue(link.press(21, Press.SHORT))
            assertEquals("21 SHORT", tv.key())
        }
    }

    @Test
    fun forgottenByTheTv() = runBlocking {
        allowed().close()
        tv.forget()
        val link = link()
        assertFalse(link.press(19, Press.SHORT))
        assertEquals("offers to ask again, does not ask by itself", AdbLink.State.ASK, link.state())
        assertEquals(1, tv.questions)
    }

    @Test
    fun debuggingIsOff() = runBlocking {
        tv.close()
        assertEquals(AdbLink.State.OFF, link().state())
        assertFalse(link().press(19, Press.SHORT))
    }

    @Test
    fun helperThatCannotPressIsNotReady() = runBlocking {
        allowed().close()
        tv.helperWorks = false
        assertFalse(link().press(19, Press.SHORT))
    }

    @Test
    fun helperLines() {
        assertEquals(19 to Press.DOWN, KeyHelper.parse(KeyHelper.line(19, Press.DOWN).trimEnd()))
        for (bad in listOf("", "19", "x SHORT", "19 HOLD", "rm -rf")) assertNull(KeyHelper.parse(bad))
    }

    private suspend fun allowed(): AdbLink = link().also {
        it.ask()
        it.waitFor(AdbLink.State.ASKING)
        tv.answer(always = true)
        it.waitFor(AdbLink.State.READY)
    }

    private class FakeDebugging {
        private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val commands = LinkedBlockingQueue<String>()
        @Volatile var questions = 0
        @Volatile var helperWorks = true
        @Volatile private var known: String? = null
        @Volatile private var pending: CountDownLatch? = null
        @Volatile private var always = false
        @Volatile private var client: Socket? = null
        private val keys = LinkedBlockingQueue<String>()

        init {
            thread(isDaemon = true) {
                while (true) {
                    val next = runCatching { server.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { next.use { runCatching { serve(it) } } }
                }
            }
        }

        fun key(): String? = keys.poll(5, TimeUnit.SECONDS)
        fun close() = server.close()
        fun forget() { known = null }
        fun hangUp() { client?.close() }
        fun answer(always: Boolean) {
            this.always = always
            val end = System.currentTimeMillis() + 5_000
            while (pending == null && System.currentTimeMillis() < end) Thread.sleep(5)
            pending!!.countDown()
            pending = null
        }

        private class Packet(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

        private fun read(input: DataInputStream): Packet {
            val header = ByteBuffer.wrap(ByteArray(24).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
            val (command, arg0, arg1, size) = List(4) { header.getInt() }
            val sum = header.getInt()
            if (header.getInt() != command.inv() || size > 4096) throw IOException("bad header")
            val data = ByteArray(size).also(input::readFully)
            if (data.sumOf { it.toInt() and 0xFF } != sum) throw IOException("bad checksum")
            return Packet(command, arg0, arg1, data)
        }

        private fun Socket.say(command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
            val out = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(command).putInt(arg0).putInt(arg1).putInt(data.size).putInt(0).putInt(command.inv()).put(data)
            getOutputStream().write(out.array())
        }

        /** Checked the way adb does it, with the key it was given, not with ours. */
        private fun signed(key: String, token: ByteArray, signature: ByteArray): Boolean {
            val bytes = Base64.getDecoder().decode(key)
            val modulus = BigInteger(1, bytes.copyOfRange(8, 264).reversedArray())
            val exponent = ByteBuffer.wrap(bytes, 520, 4).order(ByteOrder.LITTLE_ENDIAN).getInt()
            val public = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent.toBigInteger()))
            val opened = BigInteger(1, signature).modPow(public.let { exponent.toBigInteger() }, modulus).toByteArray()
            // 01 FF … FF 00, "a SHA-1 hash follows", the token.
            val prefix = "3021300906052b0e03021a05000414".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val expected = byteArrayOf(1) + ByteArray(256 - 3 - prefix.size - token.size) { -1 } + byteArrayOf(0) + prefix + token
            return opened.contentEquals(expected)
        }

        private fun serve(socket: Socket) {
            val input = DataInputStream(socket.getInputStream())
            if (read(input).command != AdbLink.CNXN) return
            val token = ByteArray(20).also { java.util.Random().nextBytes(it) }
            var trusted = false
            while (!trusted) {
                socket.say(AdbLink.AUTH, AdbLink.AUTH_TOKEN, 0, token)
                val packet = read(input)
                if (packet.command != AdbLink.AUTH) return
                when (packet.arg0) {
                    AdbLink.AUTH_SIGNATURE -> trusted = known?.let { signed(it, token, packet.data) } == true
                    AdbLink.AUTH_PUBLIC_KEY -> {
                        val text = packet.data.toString(Charsets.UTF_8)
                        if (!text.endsWith("\u0000")) return
                        questions++
                        CountDownLatch(1).also { pending = it }.await()
                        if (always) known = text.substringBefore(' ')
                        trusted = true
                    }
                }
            }
            client = socket
            socket.say(AdbLink.CNXN, AdbLink.VERSION, 4096, "device::ro.product.name=tv;".toByteArray())
            val open = read(input)
            if (open.command != AdbLink.OPEN) return
            commands += open.data.toString(Charsets.UTF_8).trimEnd('\u0000')
            val ours = 77
            socket.say(AdbLink.OKAY, ours, open.arg0)
            // The stream comes in pieces of any size.
            if (!helperWorks) {
                socket.say(AdbLink.WRTE, ours, open.arg0, "Aborted\n".toByteArray())
                socket.say(AdbLink.CLSE, ours, open.arg0)
                return
            }
            socket.say(AdbLink.WRTE, ours, open.arg0, "WARNING: linker\npavlov".toByteArray())
            if (read(input).command != AdbLink.OKAY) return
            socket.say(AdbLink.WRTE, ours, open.arg0, "tv-keys\n".toByteArray())
            if (read(input).command != AdbLink.OKAY) return
            while (true) {
                val packet = read(input)
                if (packet.command != AdbLink.WRTE || packet.arg0 != open.arg0 || packet.arg1 != ours) return
                keys += packet.data.toString(Charsets.UTF_8).trimEnd('\n')
                socket.say(AdbLink.OKAY, ours, open.arg0)
                socket.say(AdbLink.WRTE, ours, open.arg0, "ok\n".toByteArray())
                if (read(input).command != AdbLink.OKAY) return
            }
        }
    }

    private companion object {
        const val REFERENCE = "QAAAANmCH4SXIrF6rvm8CHqXIiJDhcn9fdjdV8Np7EO2f+7DaRo8kicUNtDpL6iu78hudMCcRtqzDDUPf/n9OQe/RHBjrBwz3yKHMR57BJim0AmeIk8N49C/" +
            "nc1KJmrvM7Ez4mozOum1VAk5ywD/E1M8Z6vf6LwF3SdXro3m3v2jRIebPlT966khZWEMYc0bQ96tuOfFqBiSz2nadP+Q2tPmI64A4Tlu8nnTuBVNcJ5fQB0N" +
            "mX+WO7zjaSnnFiAH/WOyiUzQIaqYFMUPBFi/FHNIY2iSMkP3p6sA3ljM1GB4ni8K+sAf2IYz9YumZ5SO/19R4Jet+P2nrV1yPYlXSa5YjUC74E2Utld/insO" +
            "0WaSgo8SEathzoTIFb9BstV26mkzWicJm1vVc0U9EomrnIskwIodJ0jIjwz/pJb7+R7bAxSfGOyNC7o3In+OeUBBVBA24/QMADCgIVO4tLfTsCnCxrjX42lV" +
            "gAnTibKAyErrUii7yzTy6IVYyqkbTZcPS8Hawl5GXpPaCQH/ooSjh82HNq+TUHEMPD7oTta2q8POqZGYTJoOcGEMye+27MsraQ49yxPNgstYvfHfUJa8F3ND" +
            "CCbxCjHbieblt/EnTrUoP0wxUU66gPbxx/7j69gvweVJyGwEGewMlTEv3jv5O6kCnPRYdScpi1GAYaAFllFPdxSNdRDXDwEAAQA="
    }
}
