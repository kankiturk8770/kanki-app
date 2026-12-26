package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** the gaming gate's decision for real IPv4 packets: only the games pass, and a game never waits for the system's answer about another app */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GateRulesTest {
    private val game = 10_101
    private val other = 10_202
    private val dnsServer = "1.1.1.1"
    private val now = AtomicLong(1_000)
    private val sent = CopyOnWriteArrayList<ByteArray>()
    private val told = CopyOnWriteArrayList<ByteArray>()
    private val asked = CopyOnWriteArrayList<Int>()
    /** what the system says about a local port; blocks as long as the test wants */
    @Volatile private var owner: (Int) -> Int = { if (it < 2_000) game else other }
    private val rules = GateRules(
        setOf(game), setOf(ip(dnsServer)), { _, local, _ -> asked.add(local.port); owner(local.port) },
        { p, n -> sent.add(p.copyOf(n)) }, { told.add(it) }, { now.get() },
    )

    @After fun down() = rules.close()

    private fun ip(s: String) = s.split(".").fold(0L) { n, x -> (n shl 8) or x.toLong() }
    private fun u16(p: ByteArray, i: Int) = ((p[i].toInt() and 0xff) shl 8) or (p[i + 1].toInt() and 0xff)

    private fun packet(proto: Int, sport: Int, to: String = "203.0.113.9", dport: Int = 7_777, flags: Int = 0x10, id: Int = 1, offset: Int = 0, more: Boolean = false): ByteArray {
        val p = ByteArray(60)
        p[0] = 0x45; p[3] = 60; p[4] = (id shr 8).toByte(); p[5] = id.toByte()
        p[6] = ((if (more) 0x20 else 0) or (offset shr 8)).toByte(); p[7] = offset.toByte()
        p[8] = 64; p[9] = proto.toByte()
        val src = ip("10.8.0.2"); val dst = ip(to)
        for (i in 0..3) { p[12 + i] = (src shr (24 - 8 * i)).toByte(); p[16 + i] = (dst shr (24 - 8 * i)).toByte() }
        if (offset == 0) {
            p[20] = (sport shr 8).toByte(); p[21] = sport.toByte(); p[22] = (dport shr 8).toByte(); p[23] = dport.toByte()
            if (proto == 6) { p[32] = 0x50; p[33] = flags.toByte() }
        }
        return p
    }

    private fun give(vararg p: ByteArray) = p.forEach { rules.packet(it, it.size) }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done()) { assertTrue("waited too long: $what", System.nanoTime() < end); Thread.sleep(2) }
    }

    /** everything given so far has been decided: a question asked after it is answered */
    private fun settled() {
        val port = 1_900 + asked.size
        give(packet(17, port, to = "198.51.100.1"))
        until("the gate settles") { sent.any { u16(it, 20) == port } }
        sent.removeIf { u16(it, 20) == port }
        asked.remove(port)
    }

    @Test
    fun a_game_never_waits_for_the_answer_about_another_app() {
        give(packet(17, 1_001))
        until("the game's first packet") { sent.size == 1 }
        // the system is busy: another app's new connections are not answered yet
        val busy = CountDownLatch(1)
        owner = { if (it < 2_000) game else { busy.await(10, TimeUnit.SECONDS); other } }
        for (port in 3_000 until 3_020) give(packet(6, port, flags = 0x02))
        until("the system is asked") { 3_000 in asked }
        repeat(50) { give(packet(17, 1_001)) }
        assertEquals("the game's packets went on at once", 51, sent.size)
        assertEquals("and nothing of the other app before its owner is known", 0, told.size)
        busy.countDown()
        until("each of its connections is told there is no internet") { told.size == 20 }
        assertEquals(51, sent.size)
        assertEquals("one question for each connection", 21, asked.size)
    }

    /**
     * the core's end of the socket pair: non-blocking, whole packets only, and room for [room] of them. A write that meets another one
     * half way mixes both, as two threads on one descriptor's buffer would.
     */
    private class Peer(private val room: Int) {
        val got = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        val full = java.util.concurrent.atomic.AtomicInteger()
        private val wire = ByteArray(1_500)

        fun write(p: ByteArray, n: Int) {
            if (got.size >= room) { full.incrementAndGet(); throw android.system.ErrnoException("write", android.system.OsConstants.EAGAIN) }
            for (i in 0 until n) { wire[i] = p[i]; if (i % 16 == 0) Thread.yield() }
            got.add(wire.copyOf(n))
        }
    }

    /** every byte of the payload says the connection's port and the packet's number: a mixed packet gives itself away */
    private fun marked(port: Int, id: Int) = packet(17, port, id = id).also { p -> for (i in 28 until p.size) p[i] = (port * 31 + id * 7 + i).toByte() }

    private fun intact(p: ByteArray) = p.contentEquals(marked(u16(p, 20), u16(p, 4)))

    /** the packets of running games and those of new connections (whose owner was just asked) go to the core from two threads at once */
    @Test
    fun a_core_that_does_not_read_costs_packets_and_never_the_gate() {
        val peer = Peer(room = 64)
        val lost = CopyOnWriteArrayList<Exception>()
        val pipe = CorePipe(peer::write, lost::add)
        GateRules(setOf(game), emptySet(), { _, _, _ -> game }, pipe::send, { error("a game was refused") }).use { gate ->
            fun give(p: ByteArray) = gate.packet(p, p.size)
            val read = CopyOnWriteArrayList<ByteArray>()
            fun drain() { while (true) read.add(peer.got.poll() ?: break) }
            give(marked(1_001, 0))
            until("the running game") { peer.got.size == 1 }
            // both threads at work, and a core that reads
            val reading = java.util.concurrent.atomic.AtomicBoolean(true)
            val reader = kotlin.concurrent.thread { while (reading.get()) { drain(); Thread.yield() }; drain() }
            for (n in 1..4_000) { give(marked(1_001, n)); if (n % 8 == 0) give(marked(10_000 + n, n)) }
            until("the new connections") { read.count { u16(it, 20) != 1_001 } > 50 }
            reading.set(false); reader.join()
            assertTrue("a packet arrived broken", read.all { intact(it) })
            // now it reads nothing: the queue fills, only what does not fit is lost, and no thread waits
            lost.clear()
            val t0 = System.nanoTime()
            for (n in 1..2_000) { give(marked(1_001, n)); if (n % 8 == 0) give(marked(20_000 + n, n)) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertTrue("the gate waited for the core: $ms", ms < 5_000)
            assertTrue(peer.full.get() > 1_000 && lost.isNotEmpty())
            assertEquals("what fits stays", 64, peer.got.size)
            assertTrue("a full queue broke a packet", peer.got.all { intact(it) })
            // and it goes on by itself when the core reads again
            read.clear(); drain()
            until("both threads still send") {
                give(marked(1_001, 5_000)); give(marked(30_000 + read.size, 5_000)); drain()
                read.any { u16(it, 20) == 1_001 && u16(it, 4) == 5_000 } && read.any { u16(it, 20) >= 30_000 }
            }
            assertTrue(read.all { intact(it) })
        }
    }

    /** a closed socket (EPIPE, EBADF) is reported, not thrown: the thread that asks owners would take the app down with it */
    @Test
    fun a_closed_core_never_ends_the_gates_threads() {
        val lost = CopyOnWriteArrayList<Exception>()
        CorePipe({ _, _ -> throw android.system.ErrnoException("write", android.system.OsConstants.EPIPE) }, lost::add).send(ByteArray(20), 20)
        CorePipe({ _, _ -> throw java.io.InterruptedIOException() }, lost::add).send(ByteArray(20), 20)
        assertEquals(2, lost.size)
    }

    /** past its time the owner of a running game is asked again beside its packets; a port that went to another app is closed by that answer */
    @Test
    fun a_running_game_is_asked_about_beside_its_packets() {
        give(packet(17, 1_001)); until("the first") { sent.size == 1 }
        now.addAndGet(GateRules.UDP_TTL_MS)
        val slow = CountDownLatch(1)
        owner = { slow.await(10, TimeUnit.SECONDS); game }
        repeat(5) { give(packet(17, 1_001)) }
        assertEquals("not one packet waited", 6, sent.size)
        until("asked once more") { asked.size == 2 }
        slow.countDown(); owner = { game }; settled()
        now.addAndGet(GateRules.UDP_TTL_MS - 1)
        give(packet(17, 1_001))
        assertEquals("the new answer counts from its own time", listOf(1_001, 1_001), asked.toList())
        assertEquals(7, sent.size)
        // the port belongs to another app now
        now.addAndGet(1)
        owner = { if (it == 1_001) other else game }
        give(packet(17, 1_001)); until("asked again") { asked.count { it == 1_001 } == 3 }; settled()
        val before = sent.size
        give(packet(17, 1_001))
        assertEquals("closed from the answer on", before, sent.size)
        assertEquals(1, told.size)
        // a flow that was silent for long is a new one: nothing passes before the answer
        owner = { if (it == 1_002) other else game }
        give(packet(17, 1_003)); until("another game") { sent.size == before + 1 }
        now.addAndGet(GateRules.UDP_TTL_MS + OwnerCache.GRACE_MS)
        owner = { other }
        give(packet(17, 1_003)); until("refused") { told.size == 2 }
        assertEquals(before + 1, sent.size)
    }

    @Test
    fun only_the_games_and_the_vpns_own_dns_pass() {
        // the VPN's DNS: nobody is asked. DNS to another server follows its owner
        give(packet(17, 3_001, to = dnsServer, dport = 53))
        assertEquals(1, sent.size); assertTrue(asked.isEmpty())
        give(packet(17, 3_002, to = "9.9.9.9", dport = 53)); until("refused") { told.size == 1 }
        // an ICMP «port unreachable» with the packet it answers, both sums right
        val icmp = told.single()
        assertEquals(listOf(1, 3, 3), listOf(icmp[9].toInt(), icmp[20].toInt(), icmp[21].toInt()))
        assertEquals(3_002, u16(icmp, 48))
        assertEquals(0xffff, icmp.sum(0, 20)); assertEquals(0xffff, icmp.sum(20, icmp.size - 20))
        // a SYN of a closed app gets a reset that ends exactly it; a reset is never answered
        give(packet(6, 3_003, flags = 0x02)); until("reset") { told.size == 2 }
        val rst = told[1]
        assertEquals(listOf(7_777, 3_003), listOf(u16(rst, 20), u16(rst, 22)))
        assertEquals(0x14, rst[33].toInt())
        assertEquals("acknowledges the SYN and its 20 bytes", 21, u16(rst, 30))
        give(packet(6, 3_003, flags = 0x04)); settled()
        assertEquals(2, told.size)
        // an owner the system cannot name: dropped without a word, asked again after a while, and then it passes
        owner = { if (it == 1_500) -1 else game }
        give(packet(17, 1_500)); until("asked") { 1_500 in asked }; settled()
        give(packet(17, 1_500)); settled()
        assertEquals("not asked for every packet", 1, asked.count { it == 1_500 })
        assertEquals(1, sent.size); assertEquals(2, told.size)
        owner = { game }
        now.addAndGet(GateRules.ASK_AGAIN_MS)
        give(packet(17, 1_500)); until("known now") { sent.size == 2 }
        // not IPv4, not TCP or UDP, cut short: nothing passes, nothing breaks
        val bad = listOf(ByteArray(0), ByteArray(19), packet(17, 1_500).also { it[0] = 0x65 }, packet(1, 1_500), packet(17, 1_500).also { it[0] = 0x4f }.copyOf(22), packet(17, 1_500).copyOf(23))
        give(*bad.toTypedArray()); settled()
        assertEquals(2, sent.size)
    }

    /** the end of a TCP connection forgets its owner: the next one on the same port is asked about, also while a question is on its way */
    @Test
    fun a_closed_connections_port_is_asked_about_again() {
        give(packet(6, 1_001, flags = 0x02)); until("open") { sent.size == 1 }
        now.addAndGet(GateRules.TCP_TTL_MS)
        val slow = CountDownLatch(1)
        owner = { slow.await(10, TimeUnit.SECONDS); game }
        give(packet(6, 1_001)); until("asked beside it") { asked.size == 2 }
        give(packet(6, 1_001, flags = 0x11))
        assertEquals(3, sent.size)
        owner = { if (it == 1_001) other else game }
        slow.countDown(); settled()
        give(packet(6, 1_001, flags = 0x02)); until("the port's new owner is refused") { told.size == 1 }
        assertEquals(3, sent.size)
    }

    /** a datagram in fragments whose owner is not known yet: all of it passes in order after the answer, or none of it */
    @Test
    fun fragments_wait_with_their_first_one() {
        for ((port, passes) in listOf(1_001 to true, 3_001 to false)) {
            sent.clear()
            val slow = CountDownLatch(1)
            owner = { slow.await(10, TimeUnit.SECONDS); if (it < 2_000) game else other }
            val whole = arrayOf(packet(17, port, id = port, more = true), packet(17, port, id = port, offset = 5, more = true), packet(17, port, id = port, offset = 10))
            give(*whole)
            assertTrue("nothing before the answer", sent.isEmpty())
            slow.countDown(); owner = { if (it < 2_000) game else other }; settled()
            assertEquals(if (passes) whole.map { it.toList() } else emptyList(), sent.map { it.toList() })
        }
    }

    /** more waiting packets than the gate holds are lost, never let through */
    @Test
    fun a_flood_of_unknown_connections_is_dropped_not_passed() {
        val slow = CountDownLatch(1)
        owner = { slow.await(10, TimeUnit.SECONDS); if (it < 2_000) game else other }
        for (port in 3_000 until 3_000 + GateRules.WAITING * 2) give(packet(6, port, flags = 0x02))
        assertTrue(sent.isEmpty())
        slow.countDown()
        until("the held ones are answered") { told.size >= GateRules.WAITING }
        assertTrue("${told.size}", told.size <= GateRules.WAITING + 1)
        assertTrue(sent.isEmpty())
    }

    private fun ByteArray.sum(from: Int, len: Int): Int {
        var s = 0
        for (i in from until from + len step 2) s += u16(this, i)
        while (s shr 16 != 0) s = (s and 0xffff) + (s shr 16)
        return s
    }
}
