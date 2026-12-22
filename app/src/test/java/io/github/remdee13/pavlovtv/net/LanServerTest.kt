package io.github.remdee13.pavlovtv.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.net.ServerSocket
import java.net.Socket

/** The phone remote's server: the same address for good, and quick from one press to the next. */
class LanServerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val port = ServerSocket(0).use { it.localPort }
    private val server = server()

    private fun server() = LanServer(100, LanServer.Permanent(TOKEN, port)) { request ->
        if (request.path == "") LanServer.Response.html("page", keepSeconds = 60)
        else LanServer.Response.text(200, request.method + " " + request.path + " " + request.body.toString(Charsets.UTF_8))
    }

    @After fun stop() {
        server.stop()
        scope.cancel()
    }

    private class Phone(port: Int) : AutoCloseable {
        private val socket = Socket("127.0.0.1", port).apply { soTimeout = 5_000 }
        private val reader: BufferedReader = socket.getInputStream().bufferedReader()

        /** Status line, headers and body, or null once the TV has hung up. */
        fun ask(method: String, path: String, body: String = ""): Triple<String, String, String>? {
            socket.getOutputStream().write("$method $path HTTP/1.1\r\nHost: tv\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray())
            val status = reader.readLine() ?: return null
            val headers = generateSequence { reader.readLine().takeIf { it.isNotEmpty() } }.joinToString("\n")
            val length = Regex("Content-Length: (\\d+)").find(headers)!!.groupValues[1].toInt()
            return Triple(status, headers, String(CharArray(length) { reader.read().toChar() }))
        }

        override fun close() = socket.close()
    }

    @Test
    fun manyPressesOverOneConnection() {
        assertTrue(server.listen(scope))
        Phone(port).use { phone ->
            repeat(20) { assertEquals("POST key down", phone.ask("POST", "/$TOKEN/key", "down")!!.third) }
            val page = phone.ask("GET", "/$TOKEN")!!
            assertEquals("page", page.third)
            assertTrue(page.second, "max-age=60" in page.second)
            assertTrue("no-store" in phone.ask("GET", "/$TOKEN/state")!!.second)
        }
    }

    @Test
    fun strangersNeverCloseIt() {
        assertTrue(server.listen(scope))
        repeat(40) {
            Phone(port).use { phone ->
                assertTrue(" 404 " in phone.ask("GET", "/guess$it/state")!!.first)
                assertNull("no second try on the same connection", runCatching { phone.ask("GET", "/$TOKEN") }.getOrNull())
            }
        }
        Phone(port).use { assertEquals("page", it.ask("GET", "/$TOKEN")!!.third) }
    }

    @Test
    fun sameAddressAfterARestart() {
        assertTrue(server.listen(scope))
        val second = server()
        assertFalse("the port is still taken", second.listen(scope))
        Phone(port).use { phone ->
            phone.ask("GET", "/$TOKEN")
            server.stop()
            assertTrue(second.listen(scope))
            assertNull("the old one lets go of its phones", runCatching { phone.ask("GET", "/$TOKEN") }.getOrNull())
        }
        Phone(port).use { assertEquals("page", it.ask("GET", "/$TOKEN")!!.third) }
        second.stop()
    }

    @Test
    fun tooMuchIsRefused() {
        assertTrue(server.listen(scope))
        Phone(port).use { assertTrue(" 413 " in it.ask("POST", "/$TOKEN/key", "x".repeat(101))!!.first) }
    }

    private companion object {
        const val TOKEN = "abcdefgh23456789"
    }
}
