package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException

/** 1.57.10: the core's question «keep this socket out of the VPN»: who may ask, and that no descriptor is ever left open */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ProtectSocketTest {
    private val me = 10_123

    /** what happened, in order: the answer unblocks the core, so everything that has to be done stands before it */
    private val done = mutableListOf<String>()

    private inner class Sent(val fd: Int, val closes: Boolean = true) : SentSocket {
        override fun protect(use: (Int) -> Boolean): Boolean = use(fd)
        override fun close() { done.add("close $fd"); if (!closes) throw IOException("EIO") }
    }

    private inner class Ask(override val uid: Int, vararg fds: Sent) : ProtectAsk {
        private val sent = fds.toList()
        override fun sockets(): List<SentSocket> { done.add("read"); return sent }
        override fun answer(byte: Int) { done.add("answer $byte") }
    }

    private fun reply(ask: ProtectAsk, protect: (Int) -> Boolean = { done.add("protect $it"); true }): List<String> {
        done.clear()
        ProtectSocket.reply(ask, me, protect)
        return done.toList()
    }

    @Test
    fun a_socket_of_our_own_core_is_protected_then_let_go_then_answered() {
        assertEquals(listOf("read", "protect 7", "close 7", "answer 1"), reply(Ask(me, Sent(7))))
        assertEquals("Android refused", listOf("read", "close 7", "answer 0"), reply(Ask(me, Sent(7))) { false })
        assertEquals("a copy that does not close is no reason to keep the core waiting", listOf("read", "protect 7", "close 7", "answer 1"), reply(Ask(me, Sent(7, closes = false))))
    }

    @Test
    fun another_app_gets_a_no_and_its_sockets_are_not_even_taken() {
        for (uid in listOf(0, 2000, me + 1, me + 100_000, -1)) assertEquals("uid $uid", listOf("answer 0"), reply(Ask(uid, Sent(7))))
    }

    @Test
    fun a_question_without_exactly_one_socket_is_refused_and_leaves_nothing_open() {
        assertEquals(listOf("read", "answer 0"), reply(Ask(me)))
        assertEquals(listOf("read", "close 7", "close 8", "answer 0"), reply(Ask(me, Sent(7), Sent(8))))
    }

    /** the core sees its question closed without an answer, which it takes as a no */
    @Test
    fun a_failure_on_the_way_still_closes_the_socket() {
        assertThrows(IOException::class.java) { reply(Ask(me, Sent(7))) { throw IOException("dup failed") } }
        assertEquals(listOf("read", "close 7"), done)
        assertTrue(done.none { it.startsWith("answer") })
    }
}
