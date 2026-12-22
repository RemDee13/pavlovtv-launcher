package io.github.remdee13.pavlovtv.net

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface

/**
 * A name for the TV on the home network, like `pavlovtv-x7k2.local`: phones ask the network for
 * it and this answers with the TV's address of the moment. The router may hand the TV another
 * address any day; the remote saved on a phone's home screen keeps working because it goes by name.
 */
class LanName(private val context: Context, private val name: String) {
    @Volatile private var socket: MulticastSocket? = null
    private var job: Job? = null
    private var lock: WifiManager.MulticastLock? = null

    /** Answers for [address] until [stop]. Quietly does nothing where the TV does not allow it. */
    fun start(scope: CoroutineScope, address: Inet4Address) {
        stop()
        // Without the lock most Wi-Fi chips drop packets sent to everyone.
        lock = runCatching {
            context.applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock("pavlovtv-name")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        job = scope.launch(Dispatchers.IO) {
            val s = runCatching { open(address) }.getOrNull() ?: return@launch
            socket = s
            if (!isActive) s.close()
            val group = InetSocketAddress(GROUP, Mdns.PORT)
            launch {
                repeat(2) {
                    runCatching { Mdns.announcement(name, address.address).let { s.send(DatagramPacket(it, it.size, group)) } }
                    delay(1_000)
                }
            }
            val packet = DatagramPacket(ByteArray(MAX_PACKET), MAX_PACKET)
            while (isActive && !s.isClosed) {
                packet.length = MAX_PACKET
                if (runCatching { s.receive(packet) }.isFailure) {
                    if (s.isClosed) break
                    delay(500)
                    continue
                }
                val direct = packet.port != Mdns.PORT
                val reply = Mdns.reply(packet.data, packet.length, name, address.address, direct) ?: continue
                val to = if (direct) packet.socketAddress else group
                runCatching { s.send(DatagramPacket(reply, reply.size, to)) }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { socket?.close() }
        socket = null
        runCatching { lock?.release() }
        lock = null
    }

    private fun open(address: Inet4Address) = MulticastSocket(null).apply {
        // The TV's own services answer for their names on the same port.
        reuseAddress = true
        bind(InetSocketAddress(Mdns.PORT))
        val network = NetworkInterface.getByInetAddress(address)
        networkInterface = network
        joinGroup(InetSocketAddress(GROUP, Mdns.PORT), network)
        timeToLive = 255
    }

    private companion object {
        val GROUP: InetAddress = InetAddress.getByAddress(byteArrayOf(224.toByte(), 0, 0, 251.toByte()))
        const val MAX_PACKET = 9_000
    }
}

/** The two or three kinds of multicast DNS packets [LanName] needs (RFC 6762). */
internal object Mdns {
    const val PORT = 5353
    private const val A = 1
    private const val NSEC = 47
    private const val AAAA = 28
    private const val ANY = 255
    private const val IN = 1
    /** "This is the only answer, forget older ones." */
    private const val FLUSH = 0x8000
    private const val TTL = 120
    private const val DIRECT_TTL = 10

    /**
     * The answer to a question about [name], or null when the packet asks something else. A phone
     * asking from a port of its own ([direct]) wants a plain DNS answer: its id and question back.
     */
    fun reply(packet: ByteArray, length: Int, name: String, address: ByteArray, direct: Boolean): ByteArray? {
        if (length < 12 || packet[2].toInt() and 0x80 != 0) return null
        val questions = short(packet, 4)
        var at = 12
        repeat(questions.coerceAtMost(32)) {
            val (asked, end) = name(packet, length, at) ?: return null
            if (end + 4 > length) return null
            val type = short(packet, end)
            at = end + 4
            if (asked.equals("$name.local", ignoreCase = true) && (type == A || type == AAAA || type == ANY)) {
                return if (direct) direct(short(packet, 0), name, type, address) else multicast(name, address, addressFirst = type != AAAA)
            }
        }
        return null
    }

    fun announcement(name: String, address: ByteArray) = multicast(name, address, addressFirst = true)

    private fun multicast(name: String, address: ByteArray, addressFirst: Boolean): ByteArray = ByteArrayOutputStream().run {
        header(0, questions = 0, answers = 1, extra = 1)
        // Asked for an IPv6 address: "there is only an IPv4 one", so the phone does not sit waiting.
        if (addressFirst) {
            address(name, address, FLUSH or IN, TTL)
            onlyIpv4(name)
        } else {
            onlyIpv4(name)
            address(name, address, FLUSH or IN, TTL)
        }
        toByteArray()
    }

    private fun direct(id: Int, name: String, type: Int, address: ByteArray): ByteArray = ByteArrayOutputStream().run {
        val known = type != AAAA
        header(id, questions = 1, answers = if (known) 1 else 0, extra = 0)
        host(name)
        short(type)
        short(IN)
        if (known) address(name, address, IN, DIRECT_TTL)
        toByteArray()
    }

    private fun ByteArrayOutputStream.header(id: Int, questions: Int, answers: Int, extra: Int) {
        short(id)
        short(0x8400)
        short(questions)
        short(answers)
        short(0)
        short(extra)
    }

    private fun ByteArrayOutputStream.address(name: String, address: ByteArray, type: Int, ttl: Int) {
        host(name)
        short(A)
        short(type)
        int(ttl)
        short(address.size)
        write(address)
    }

    private fun ByteArrayOutputStream.onlyIpv4(name: String) {
        host(name)
        short(NSEC)
        short(FLUSH or IN)
        int(TTL)
        val data = ByteArrayOutputStream().apply {
            host(name)
            // The kinds of records there are, one bit each: only number 1, A.
            write(byteArrayOf(0, 1, 0x40))
        }.toByteArray()
        short(data.size)
        write(data)
    }

    private fun ByteArrayOutputStream.host(name: String) {
        for (part in listOf(name, "local")) {
            write(part.length)
            write(part.toByteArray(Charsets.US_ASCII))
        }
        write(0)
    }

    private fun ByteArrayOutputStream.short(value: Int) {
        write(value ushr 8)
        write(value)
    }

    private fun ByteArrayOutputStream.int(value: Int) {
        short(value ushr 16)
        short(value)
    }

    private fun short(data: ByteArray, at: Int) = (data[at].toInt() and 0xFF shl 8) or (data[at + 1].toInt() and 0xFF)

    /** The name written at [start], following references to earlier parts, and where it ends. */
    private fun name(data: ByteArray, length: Int, start: Int): Pair<String, Int>? {
        val parts = mutableListOf<String>()
        var at = start
        var end = -1
        var jumps = 0
        while (true) {
            if (at >= length) return null
            val size = data[at].toInt() and 0xFF
            when {
                size == 0 -> return parts.joinToString(".") to (if (end < 0) at + 1 else end)
                size and 0xC0 == 0xC0 -> {
                    if (at + 1 >= length || ++jumps > 8) return null
                    if (end < 0) end = at + 2
                    at = short(data, at) and 0x3FFF
                }
                size > 63 || at + 1 + size > length || parts.size > 16 -> return null
                else -> {
                    parts += String(data, at + 1, size, Charsets.UTF_8)
                    at += 1 + size
                }
            }
        }
    }
}
