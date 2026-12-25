package io.github.remdee13.pavlovtv.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LanNameTest {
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
}
