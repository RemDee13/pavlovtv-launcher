package io.github.remdee13.pavlovtv.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Buttons from the phone in other apps, through the TV's own debugging (adb). Entirely optional:
 * PavlovTV installs and works without it, and never turns it on. Where the user has debugging on,
 * PavlovTV connects to it from inside the TV, over the loopback address; the TV asks once whether
 * to allow it. The link then runs one thing, [KeyHelper], which presses keys.
 *
 * The phone can only name one of the page's buttons: nothing it sends ever reaches a command line.
 */
class AdbLink(
    private val dir: File,
    private val scope: CoroutineScope,
    /** Where PavlovTV's APK is: the TV takes [KeyHelper] from it. */
    private val apk: String,
    private val port: Int = 5555,
    private val log: (String) -> Unit = {},
) {
    /** OFF: debugging is off. ASK: on, not allowed yet. ASKING: the question is on the TV. */
    enum class State { OFF, ASK, ASKING, READY }

    private class Packet(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private val key by lazy { AdbKey.loadOrCreate(File(dir, "key.der")) }
    private val allowedFile = File(dir, "allowed")

    /** The user said yes on the TV, and the TV has not forgotten it since. */
    @Volatile private var allowed = allowedFile.exists()
    @Volatile private var session: Session? = null
    @Volatile private var question: Job? = null
    @Volatile private var probed: Pair<Long, Boolean>? = null
    @Volatile private var triedAt: Long? = null
    /** Links in a row that did not come up although debugging is on: try less often. */
    @Volatile private var failures = 0
    /** Waiting for the TV's answer to our introduction. */
    @Volatile private var greeting: Socket? = null
    private val lock = Mutex()

    suspend fun state(): State = when {
        session?.open == true -> State.READY
        question?.isActive == true -> State.ASKING
        !listening() -> State.OFF
        allowed -> State.READY
        else -> State.ASK
    }

    /** Puts the TV's "Allow debugging?" question on the screen and waits for the answer. */
    fun ask() {
        if (question?.isActive == true) return
        question = scope.launch(Dispatchers.IO) {
            val made = open(ask = true) ?: return@launch
            lock.withLock {
                session?.close()
                session = made
            }
        }
    }

    /** Gets the link ready ahead of the first press: starting the helper takes a second or two. */
    suspend fun warmUp() {
        val tried = triedAt
        val pause = if (failures < 2) RETRY_NS else TIRED_NS
        if (!allowed || (tried != null && System.nanoTime() - tried < pause) || !listening()) return
        lock.withLock { session() }
    }

    /** False when the TV did not take it. */
    suspend fun press(code: Int, press: Press): Boolean {
        if (!allowed) return false
        return lock.withLock {
            // The TV may have closed a link that was idle: that shows on the first try only.
            repeat(2) {
                val session = session() ?: return false
                session.press(code, press)?.let { return it }
            }
            false
        }
    }

    /** Ends the helper too. Not on the main thread. */
    fun close() {
        question?.cancel()
        // Cancelling does not interrupt a read; this does.
        runCatching { greeting?.close() }
        session?.close()
        session = null
    }

    private suspend fun session(): Session? {
        session?.takeIf { it.open }?.let { return it }
        triedAt = System.nanoTime()
        return withContext(Dispatchers.IO) { open(ask = false) }.also { session = it }
    }

    private suspend fun listening(): Boolean {
        val now = System.nanoTime()
        probed?.takeIf { now - it.first < PROBE_KEEP_NS }?.let { return it.second }
        val there = withContext(Dispatchers.IO) {
            runCatching { Socket().use { it.connect(InetSocketAddress(HOST, port), CONNECT_MS) } }.isSuccess
        }
        probed = now to there
        return there
    }

    private suspend fun open(ask: Boolean): Session? {
        val socket = Socket()
        greeting = socket
        try {
            socket.connect(InetSocketAddress(HOST, port), CONNECT_MS)
            socket.tcpNoDelay = true
            val made = Session(socket)
            if (made.greet(ask) && made.start()) {
                failures = 0
                return made
            }
            made.close()
        } catch (e: IOException) {
            log("link: $e")
            runCatching { socket.close() }
        } finally {
            greeting = null
        }
        failures++
        return null
    }

    private inner class Session(private val socket: Socket) {
        private val input = DataInputStream(socket.getInputStream().buffered())
        private val lines = Channel<String>(Channel.UNLIMITED)
        @Volatile private var remote = 0
        val open: Boolean get() = !socket.isClosed

        /** Introduces us. Without [ask], a TV that does not know us is left alone. */
        fun greet(ask: Boolean): Boolean {
            socket.soTimeout = ANSWER_MS
            send(CNXN, VERSION, MAX_DATA, "host::\u0000".toByteArray())
            var signed = false
            var introduced = false
            while (true) {
                val packet = read()
                when {
                    packet.command == CNXN -> {
                        remember(true)
                        return true
                    }
                    packet.command != AUTH || packet.arg0 != AUTH_TOKEN -> {
                        log("link: unexpected ${packet.command.toString(16)}")
                        return false
                    }
                    !signed -> {
                        signed = true
                        send(AUTH, AUTH_SIGNATURE, 0, key.sign(packet.data))
                    }
                    ask && !introduced -> {
                        introduced = true
                        socket.soTimeout = QUESTION_MS
                        send(AUTH, AUTH_PUBLIC_KEY, 0, key.introduction)
                    }
                    else -> {
                        remember(false)
                        return false
                    }
                }
            }
        }

        /** Starts the helper on the TV and waits until it can press keys. */
        suspend fun start(): Boolean {
            socket.soTimeout = 0
            send(OPEN, LOCAL, 0, "exec:export CLASSPATH='$apk'; exec app_process /system/bin ${KeyHelper::class.java.name} 2>&1\u0000".toByteArray())
            scope.launch(Dispatchers.IO) { listen() }
            val ready = withTimeoutOrNull(START_MS) { sayReady() } == true
            if (!ready) log("helper did not start")
            return ready
        }

        private suspend fun sayReady(): Boolean {
            for (line in lines) {
                if (line == KeyHelper.READY) return true
                log("helper: $line")
            }
            return false
        }

        /** Null when the link turned out to be dead. */
        suspend fun press(code: Int, press: Press): Boolean? {
            // An answer that came too late belongs to an earlier press.
            while (lines.tryReceive().isSuccess) Unit
            val sent = withContext(Dispatchers.IO) { runCatching { send(WRTE, LOCAL, remote, KeyHelper.line(code, press).toByteArray()) }.isSuccess }
            val answer = if (sent) withTimeoutOrNull(PRESS_MS) { lines.receiveCatching().getOrNull() } else null
            if (answer == null) {
                close()
                return null
            }
            if (answer != KeyHelper.DONE) log("helper: $answer")
            return answer == KeyHelper.DONE
        }

        private fun listen() {
            val text = StringBuilder()
            try {
                while (true) {
                    val packet = read()
                    when (packet.command) {
                        OKAY -> remote = packet.arg0
                        WRTE -> {
                            remote = packet.arg0
                            send(OKAY, LOCAL, packet.arg0)
                            text.append(packet.data.toString(Charsets.UTF_8))
                            while (true) {
                                val end = text.indexOf('\n')
                                if (end < 0) break
                                lines.trySend(text.substring(0, end).trim())
                                text.delete(0, end + 1)
                            }
                        }
                        CLSE -> break
                    }
                }
            } catch (_: IOException) {
                // The end of the link; the next press makes a new one.
            } finally {
                close()
            }
        }

        fun close() {
            runCatching { socket.close() }
            lines.close()
        }

        private fun send(command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
            val packet = ByteBuffer.allocate(HEADER + data.size).order(ByteOrder.LITTLE_ENDIAN)
            packet.putInt(command).putInt(arg0).putInt(arg1).putInt(data.size)
            packet.putInt(data.sumOf { it.toInt() and 0xFF }).putInt(command.inv()).put(data)
            synchronized(this) {
                socket.getOutputStream().run {
                    write(packet.array())
                    flush()
                }
            }
        }

        private fun read(): Packet {
            val header = ByteArray(HEADER).also(input::readFully).let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }
            val command = header.getInt()
            val arg0 = header.getInt()
            val arg1 = header.getInt()
            val size = header.getInt()
            header.getInt()
            if (header.getInt() != command.inv() || size !in 0..MAX_DATA) throw IOException("not adb")
            return Packet(command, arg0, arg1, ByteArray(size).also(input::readFully))
        }
    }

    private fun remember(yes: Boolean) {
        if (allowed == yes) return
        allowed = yes
        runCatching { if (yes) allowedFile.apply { parentFile?.mkdirs() }.createNewFile() else allowedFile.delete() }
    }

    internal companion object {
        private const val HOST = "127.0.0.1"
        const val HEADER = 24
        const val VERSION = 0x01000000
        const val MAX_DATA = 4096
        const val LOCAL = 1

        // Four letters each, read as a little-endian number.
        const val CNXN = 0x4E584E43
        const val AUTH = 0x48545541
        const val OPEN = 0x4E45504F
        const val OKAY = 0x59414B4F
        const val WRTE = 0x45545257
        const val CLSE = 0x45534C43
        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_PUBLIC_KEY = 3

        private const val CONNECT_MS = 500
        private const val ANSWER_MS = 5_000
        /** As long as the question may wait for the user on the TV. */
        private const val QUESTION_MS = 90_000
        /** A TV with 1 GB of memory needs up to two seconds; more when it is busy. */
        private const val START_MS = 10_000L
        private const val PRESS_MS = 2_000L
        private const val PROBE_KEEP_NS = 10_000_000_000L
        private const val RETRY_NS = 5_000_000_000L
        private const val TIRED_NS = 60_000_000_000L
    }
}
