package cafe.kankipro.vpn

import android.net.VpnService
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** 1.51: the races and waits fixed at their root: DNS forwarder, smart scan, the gate's owner cache, the panel race, the gate's fragments */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ConcurrencyHardeningTest {
    private class Vpn : VpnService()

    private fun forwarder(targets: List<KankiDns.Target>, body: (KankiDns.Forwarder) -> Unit) {
        val f = File.createTempFile("tun", ".bin")
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE)
        val fw = KankiDns.Forwarder(Vpn(), pfd, targets)
        try { body(fw) } finally { fw.stop(); pfd.close(); f.delete() }
    }

    /** a DNS query to the fake address, IPv4 + UDP, with [payload] as the DNS message and [ihlWords] header words */
    private fun query(payload: ByteArray, ihlWords: Int = 5): ByteArray {
        val ihl = ihlWords * 4
        val hl = maxOf(ihl, 20)
        val p = ByteArray(hl + 8 + payload.size)
        p[0] = (0x40 or ihlWords).toByte()
        val total = p.size
        p[2] = (total shr 8).toByte(); p[3] = total.toByte()
        p[9] = 17
        byteArrayOf(10, 0, 0, 2).copyInto(p, 12)
        InetAddress.getByName(KankiDns.FAKE).address.copyInto(p, 16)
        p[hl] = 0x9c.toByte(); p[hl + 1] = 0x40
        p[hl + 2] = 0; p[hl + 3] = 53
        payload.copyInto(p, hl + 8)
        return p
    }

    @Test
    fun short_or_oversized_dns_queries_are_dropped_never_asked() = forwarder(listOf(KankiDns.Target(InetAddress.getByName("127.0.0.1"), listOf("-")))) { fw ->
        val before = KankiDns.tx.get()
        // 5 bytes is no DNS message: taken (it was for the fake address) but dropped, nothing asked
        val short = query(ByteArray(5))
        assertTrue(fw.handle(short, short.size))
        val big = query(ByteArray(5000))
        assertTrue(fw.handle(big, big.size))
        assertEquals(before, KankiDns.tx.get())
        // an IP header length below 20 is not a packet to read at all
        val bad = query(ByteArray(20), ihlWords = 2)
        assertEquals(false, fw.handle(bad, bad.size))
        // truncated before the UDP header
        assertEquals(false, fw.handle(short, 24))
    }

    @Test
    fun stray_datagrams_never_extend_the_wait_for_an_answer() = forwarder(emptyList()) { fw ->
        val q = byteArrayOf(0x12, 0x34) + ByteArray(10)
        val t0 = System.nanoTime()
        val reads = AtomicInteger()
        // a flood of answers with another id: the whole wait is still 300 ms
        val r = fw.answerOf(q, 300) { left ->
            assertTrue(left in 1..300)
            reads.incrementAndGet()
            Thread.sleep(20)
            byteArrayOf(0x55, 0x55) + ByteArray(10)
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertNull(r)
        assertTrue("waited $ms ms", ms in 280..800)
        assertTrue(reads.get() > 3)
        // the right id after strays; a short datagram with the right id is not an answer
        var n = 0
        val ok = fw.answerOf(q, 1000) { n++; when (n) { 1 -> byteArrayOf(0x12, 0x34); 2 -> byteArrayOf(1, 2) + ByteArray(10); else -> q } }
        assertTrue(ok.contentEquals(q))
        // the socket's own timeout ends it
        assertNull(fw.answerOf(q, 1000) { throw SocketTimeoutException() })
        // after stop() nothing waits
        fw.stop()
        assertNull(fw.answerOf(q, 1000) { q })
    }

    @Test
    fun a_network_switch_registers_once_not_once_per_thread() {
        val hits = AtomicInteger()
        val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val srv = thread(isDaemon = true) {
            while (!ss.isClosed) {
                val c = try { ss.accept() } catch (e: java.io.IOException) { break }
                c.use { s ->
                    val r = s.getInputStream().bufferedReader()
                    while (r.readLine()?.isNotEmpty() == true) { }
                    hits.incrementAndGet()
                    Thread.sleep(150)
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray())
                }
            }
        }
        try {
            val t = KankiDns.Target(InetAddress.getByName("127.0.0.1"), listOf("http://127.0.0.1:${ss.localPort}/kdns/r/tok"))
            forwarder(listOf(t)) { fw ->
                val go = CountDownLatch(1)
                val ts = (1..8).map { thread { go.await(); fw.reregister() } }
                go.countDown()
                ts.forEach { it.join(10_000) }
                assertEquals("eight REFUSED answers at once: one registration", 1, hits.get())
                assertEquals("127.0.0.1", KankiDns.activeIp)
                // within the cooldown: none
                fw.reregister()
                assertEquals(1, hits.get())
                // stopped: none
                fw.stop()
                fw.reregister()
                assertEquals(1, hits.get())
            }
        } finally {
            ss.close()
            srv.join(2000)
        }
    }

    @Test
    fun a_stuck_probe_never_holds_the_fast_answer() = runBlocking {
        val t0 = System.nanoTime()
        val r = SmartStages.scan(listOf("stuck", "fast", "broken"), timeoutMs = 5000, good = 300) { s ->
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
        val slow = SmartStages.scan(listOf("a", "b", "c"), timeoutMs = 400, good = 10) { s ->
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
