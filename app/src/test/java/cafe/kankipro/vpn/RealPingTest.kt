package cafe.kankipro.vpn

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** 1.56: what counts as an answer of a page, and which time is the ping */
@RunWith(androidx.test.ext.junit.runners.AndroidJUnit4::class)
@Config(sdk = [34])
class RealPingTest {
    private val auth = SocksAuth("u", "p", "127.9.8.7")

    @After fun down() { HyEngine.socks = null }

    /** the page answered 204 and closed: the server works, it only keeps no connection open */
    @Test
    fun a_server_without_keep_alive_still_has_a_ping() {
        FakeSocks(auth, page = Page.CLOSES_AFTER_ONE, delayMs = 30).use { p ->
            val ms = RealPing.proxied("http://a.example/generate_204", 3_000, p.socks)
            assertTrue("the time of the only answer: $ms", ms != null && ms in 30..2_000)
        }
        // no answer at all is still no ping
        FakeSocks(auth, page = Page.SILENT).use { p -> assertNull(RealPing.proxied("http://a.example/generate_204", 300, p.socks)) }
    }

    /** the last request of a ping closes the connection behind it: nothing stays open to the server that looks like a phone in use */
    @Test
    fun the_last_request_of_a_ping_says_that_it_is_the_last() {
        FakeSocks(auth).use { p ->
            assertNotNull(RealPing.proxied("http://a.example/generate_204", 3_000, p.socks))
            assertEquals("the ping: open for the second one, then closed", listOf("keep-alive", "close"), p.connection)
        }
        FakeSocks(auth).use { p ->
            assertNotNull(RealPing.proxied("http://a.example/generate_204", 3_000, p.socks, single = true))
            assertEquals("only «is it alive»: one request", listOf("close"), p.connection)
        }
    }

    /** WireGuard and AmneziaWG: a port that opens (a captive portal, a relay) is not the internet; only the page's own answer is */
    @Test
    fun the_live_ping_of_wireguard_needs_the_page_itself() {
        HyEngine.socks = null
        fun page(answer: String, check: (String) -> Unit) = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1")).use { srv ->
            thread(isDaemon = true) {
                while (!srv.isClosed) {
                    val s = try { srv.accept() } catch (e: java.io.IOException) { break }
                    s.use { c ->
                        val lines = c.getInputStream().bufferedReader()
                        while (lines.readLine().orEmpty().isNotEmpty()) Unit
                        c.getOutputStream().write(answer.toByteArray())
                    }
                }
            }
            check("http://127.0.0.1:${srv.localPort}/generate_204")
        }
        page("HTTP/1.1 302 Found\r\nLocation: http://login.example/\r\n\r\n") { assertNull("a login page", RealPing.live(listOf(it))) }
        page("") { assertNull("an open port", RealPing.live(listOf(it))) }
        page("HTTP/1.1 204 No Content\r\n\r\n") { good ->
            assertNotNull(RealPing.live(listOf(good)))
            page("") { bad -> assertNotNull("the other page answers", RealPing.live(listOf(bad, good))) }
        }
    }
}
