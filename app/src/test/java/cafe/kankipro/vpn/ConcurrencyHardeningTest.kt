package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 1.51: the races and waits fixed at their root: the staged scan, the gate's owner cache, the panel race, the gate's fragments */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ConcurrencyHardeningTest {
    @Test
    fun a_stuck_probe_never_holds_the_fast_answer() = runBlocking {
        val t0 = System.nanoTime()
        val r = AutoStages.scan(listOf("stuck", "fast", "broken"), timeoutMs = 5000, good = 300) { s ->
            when (s) {
                // blocking socket I/O: cancellation cannot interrupt it
                "stuck" -> withContext(Dispatchers.IO) { Thread.sleep(3000); 20L }
                "fast" -> 50L
                else -> error("probe crashed")
            }
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(listOf("fast" to 50L), r)
        assertTrue("returned after $ms ms", ms < 1500)
        // a crashing probe is a server with no answer; slow answers come back sorted after the stage's deadline
        val slow = AutoStages.scan(listOf("a", "b", "c"), timeoutMs = 400, good = 10) { s ->
            when (s) { "a" -> 700L; "b" -> 500L; else -> throw java.io.IOException("x") }
        }
        assertEquals(listOf("b" to 500L, "a" to 700L), slow)
    }

    @Test
    fun the_gates_owner_cache_forgets_on_time_and_stays_bounded() {
        val c = OwnerCache(ttlMs = 1000, cap = 4)
        c.put(1, 10100, now = 0)
        assertEquals(10100, c.get(1, now = 999))
        // traffic never refreshes it: at the TTL the system is asked again
        assertNull(c.get(1, now = 1000))
        assertEquals(0, c.size)
        // a clock that went back (the entry is from the future) is not trusted
        c.put(2, 10200, now = 5000)
        assertNull(c.get(2, now = 4000))
        // a closed connection (FIN/RST) is removed at once: a new flow on the same ports may be another app
        c.put(3, 10300, now = 0)
        c.remove(3)
        assertNull(c.get(3, now = 1))
        // at the cap the expired go first, then everything: never more than cap
        for (k in 10L..13L) c.put(k, k.toInt(), now = 0)
        c.put(20, 1, now = 2000)
        assertEquals(1, c.size)
        for (k in 30L..40L) c.put(k, k.toInt(), now = 2000)
        assertTrue(c.size <= 4)
    }

    /** an IPv4 fragment header: [id], fragment [offset] in 8-byte units, more-fragments flag [mf] */
    private fun frag(id: Int, offset: Int, mf: Boolean, dst: Int = 0x01020304, src: Int = 0x0a000002, proto: Int = 17): ByteArray {
        val p = ByteArray(40)
        p[0] = 0x45
        p[4] = (id shr 8).toByte(); p[5] = id.toByte()
        p[6] = ((if (mf) 0x20 else 0) or ((offset shr 8) and 0x1f)).toByte(); p[7] = offset.toByte()
        p[8] = 64; p[9] = proto.toByte()
        for (i in 0..3) { p[12 + i] = (src shr (24 - 8 * i)).toByte(); p[16 + i] = (dst shr (24 - 8 * i)).toByte() }
        return p
    }

    @Test
    fun a_games_fragmented_datagram_passes_whole_and_nothing_else_rides_on_it() {
        // 1.53 gaming bug: every fragment after the first was dropped, so a game datagram bigger than the tunnel MTU never arrived
        val f = Fragments(ttlMs = 5000, cap = 4)
        val first = frag(id = 7, offset = 0, mf = true)
        assertEquals(0, Fragments.offset(first)); assertTrue(Fragments.more(first))
        f.first(first, now = 0)
        val middle = frag(id = 7, offset = 185, mf = true)
        assertEquals(185, Fragments.offset(middle))
        assertTrue(f.later(middle, now = 10))
        assertTrue(f.later(frag(id = 7, offset = 370, mf = false), now = 20))
        // the last fragment closed the datagram: a replayed tail is dropped
        assertFalse(f.later(frag(id = 7, offset = 370, mf = false), now = 21))
        assertEquals(0, f.size)
        // fail-closed: a fragment whose first fragment was never passed (a blocked app's), another destination, protocol or id
        f.first(frag(id = 9, offset = 0, mf = true), now = 0)
        assertFalse(f.later(frag(id = 8, offset = 185, mf = false), now = 1))
        assertFalse(f.later(frag(id = 9, offset = 185, mf = false, dst = 0x05060708), now = 1))
        assertFalse(f.later(frag(id = 9, offset = 185, mf = false, proto = 6), now = 1))
        assertFalse(f.later(frag(id = 9, offset = 185, mf = false, src = 0x0a000003), now = 1))
        // a stale entry (past the TTL, or from a clock that went back) lets nothing through
        assertFalse(f.later(frag(id = 9, offset = 185, mf = true), now = 5000))
        f.first(frag(id = 10, offset = 0, mf = true), now = 9000)
        assertFalse(f.later(frag(id = 10, offset = 185, mf = true), now = 8000))
        // bounded: never more than cap entries
        for (id in 100..120) f.first(frag(id = id, offset = 0, mf = true), now = 20_000)
        assertTrue(f.size <= 4)
    }

    @Test
    fun the_panel_race_has_one_deadline_for_all_hosts() {
        val t0 = System.nanoTime()
        val e = runCatching {
            SubscriptionApi.raceWith(listOf("https://a.example", "https://b.example", "https://c.example"), deadlineMs = 600) {
                Thread.sleep(5000); "late"
            }
        }.exceptionOrNull()
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(e is PanelError)
        assertTrue("the whole race took $ms ms", ms < 1500)
        // the first answer wins
        assertEquals("https://b.example" to "ok", SubscriptionApi.raceWith(listOf("https://a.example", "https://b.example"), deadlineMs = 5000) {
            if (it.contains("a.")) throw java.io.IOException("down") else "ok"
        })
    }
}
