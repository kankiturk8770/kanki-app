package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

/** 1.54: the one VPN service's parts: ending a core for certain, the network under the VPN, the Hysteria2 ping */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EngineTest {
    @Test
    fun a_core_that_ignores_the_polite_stop_is_killed_and_the_next_one_waits_for_it() {
        val polite = ProcessBuilder("sleep", "30").start()
        assertTrue(Cores.end(polite))
        assertFalse(polite.isAlive)
        // a shell that ignores SIGTERM, like a core stuck in a syscall loop
        val stuck = ProcessBuilder("sh", "-c", "trap '' TERM; echo up; while :; do sleep 0.1; done").start()
        assertEquals("up", stuck.inputStream.bufferedReader().readLine())
        val t0 = System.nanoTime()
        Cores.stop(stuck)
        assertTrue("stop never holds the caller (the main thread)", (System.nanoTime() - t0) / 1_000_000 < 200)
        Cores.awaitGone()
        assertFalse("no core is left holding the port or the VPN card", stuck.isAlive)
        assertTrue((System.nanoTime() - t0) / 1_000_000 < Cores.GRACE_MS * 3)
    }

    /** two cores stopped one after the other: the wait covers both, not only the last one told to go */
    @Test
    fun every_core_told_to_stop_is_gone_before_the_next_starts() {
        val stuck = (1..2).map { ProcessBuilder("sh", "-c", "trap '' TERM; echo up; while :; do sleep 0.1; done").start() }
        stuck.forEach { assertEquals("up", it.inputStream.bufferedReader().readLine()) }
        stuck.forEach { Cores.stop(it) }
        Cores.awaitGone()
        assertTrue(stuck.none { it.isAlive })
        Cores.awaitGone()   // nothing left to wait for
    }

    /** a process no signal can end (stuck in the kernel) is never passed over: no second core on the same port and card */
    @Test
    fun a_core_that_cannot_be_killed_stops_the_next_one() {
        val gone = java.util.concurrent.CountDownLatch(1)
        val zombie = object : Process() {
            override fun getOutputStream() = java.io.ByteArrayOutputStream()
            override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int { gone.await(); return 0 }
            override fun waitFor(t: Long, u: java.util.concurrent.TimeUnit) = gone.await(t, u)
            override fun exitValue(): Int = if (gone.count == 0L) 0 else throw IllegalThreadStateException()
            override fun destroy() {}
            override fun destroyForcibly(): Process = this
            override fun isAlive() = gone.count > 0L
        }
        Cores.stop(zombie)
        try {
            Cores.awaitGone()
            org.junit.Assert.fail("a second core would have started")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("still running"))
        }
        gone.countDown()
        Cores.awaitGone()
    }

    @Test
    fun the_vpn_sits_on_the_network_that_really_has_internet() {
        val wifi = NetFacts(true, 1)
        val data = NetFacts(true, 2)
        assertNull(bestNet(emptyMap<String, NetFacts>()))
        assertEquals("data", bestNet(linkedMapOf("data" to data)))
        assertEquals("wifi", bestNet(linkedMapOf("wifi" to wifi, "data" to data)))
        assertEquals("wifi", bestNet(linkedMapOf("data" to data, "wifi" to wifi)))
        // a Wi-Fi with no internet (a login page, a router with no line) never takes the VPN from mobile data
        assertEquals("data", bestNet(linkedMapOf("data" to data, "wifi" to wifi.copy(validated = false))))
        assertEquals("lan", bestNet(linkedMapOf("wifi" to wifi, "lan" to NetFacts(true, 0))))
        // two Wi-Fis: the newer one (Android is moving to it)
        assertEquals("new", bestNet(linkedMapOf("old" to wifi, "new" to wifi)))
    }

    /** a core that dies is brought back behind the same VPN card, but never in an endless loop */
    @Test
    fun a_dying_core_is_restarted_only_a_few_times() {
        val b = RestartBudget(max = 3, calmMs = 60_000)
        assertEquals(listOf(true, true, true, false), (0 until 4).map { b.allow(1_000L * it) })
        assertFalse("still falling", b.allow(30_000))
        // it ran for a minute without falling: a new budget
        assertTrue(b.allow(2_000 + 60_000))
        // the user's own connect starts clean
        repeat(5) { b.allow(70_000) }
        assertFalse(b.allow(70_000))
        b.reset()
        assertTrue(b.allow(70_000))
    }

    @Test
    fun waits_between_tries_grow_and_stay_bounded() {
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L), (0..6).map { Backoff.ms(it, .5) })
        assertEquals(60_000L, Backoff.ms(1_000, .5))
        assertEquals(1_500L, Backoff.ms(0, .0))
        assertEquals(2_500L, Backoff.ms(0, 1.0))
        assertTrue((0..40).all { Backoff.ms(it) in 1_500L..75_000L })
    }

    /** the words of the cores (Xray 26.12.22's own message is quoted from its output) and what the user reads */
    @Test
    fun a_config_that_can_never_work_says_so() {
        val plain = "xray: Failed to start: main: failed to load config files: [stdin:] > infra/conf: failed to build outbound config with tag proxy > " +
            "VLESS without encryption is prohibited unless the server address is a private IP or domain"
        assertTrue("رمزنگاری ندارد" in connectError(plain))
        assertTrue("به‌روز کنید" in connectError("hysteria2: obfs=new is not supported (update the app)"))
        assertTrue("بازی" in connectError(GAME_NONE))
        for (w in listOf(null, "timeout (server did not answer)", "the core failed", "tls: first record does not look like a TLS handshake")) assertEquals(CONNECT_FAILED, connectError(w))
        // the server's certificate, or a phone whose clock is years off: in the words of Go's TLS and of Xray itself
        for (w in listOf(
            "tls: failed to verify certificate: x509: certificate has expired or is not yet valid: current time 2019-01-01T00:00:00Z is before 2026-01-01T00:00:00Z",
            "x509: certificate signed by unknown authority", "peer cert is unrecognized (against pinnedPeerCertSha256)", "remote error: tls: bad certificate",
        )) assertEquals(CERT_FAILED, connectError(w))
        try {
            LangState.lang = "en"
            for (w in listOf(null, plain, "(update the app)", GAME_NONE, "x509: x")) assertFalse(w, tr(connectError(w)).any { it in '\u0600'..'\u06FF' })
        } finally {
            LangState.lang = "fa"
        }
    }

    @Test
    fun only_wireguard_configs_go_to_the_wireguard_core() {
        assertTrue(HyEngine.isWg("[Interface]\nPrivateKey = k\n[Peer]\nEndpoint = 203.0.113.5:51820\n"))
        assertFalse(HyEngine.isWg(HyUri.wrap("hy2://k@203.0.113.5:443/")))
        assertFalse(HyEngine.isWg(XrayCfg.wrap("trojan://p@203.0.113.5:443")))
    }

    /** RFC 7693 appendix A style vectors, checked with Python's hashlib (digest_size=32) */
    @Test
    fun blake2b_256_matches_its_vectors() {
        assertEquals("0e5751c026e543b2e8ab2eb06099daa1d1e5df47778f7787faab45cdf12fe3a8", KCrypto.blake2b256(ByteArray(0)).hex())
        assertEquals("bddd813c634239723171ef3fee98579b94964e3bb1cb3e427262c8c068d52319", KCrypto.blake2b256("abc".toByteArray()).hex())
        // one full block, and one byte more
        assertEquals(B128, KCrypto.blake2b256(ByteArray(128) { it.toByte() }).hex())
        assertEquals(B129, KCrypto.blake2b256(ByteArray(129) { it.toByte() }).hex())
    }

    /** a server that answers a QUIC packet of an unknown version as RFC 9000 says: version 0 and the two ids swapped */
    private fun versionList(p: ByteArray): ByteArray {
        val dl = p[5].toInt()
        val dcid = p.copyOfRange(6, 6 + dl)
        val scid = p.copyOfRange(7 + dl, 7 + dl + p[6 + dl])
        return byteArrayOf(0x80.toByte(), 0, 0, 0, 0, scid.size.toByte()) + scid + dcid.size.toByte() + dcid + byteArrayOf(0, 0, 0, 1)
    }

    private fun xor(password: String, salt: ByteArray, data: ByteArray): ByteArray {
        val k = KCrypto.blake2b256(password.toByteArray() + salt)
        return ByteArray(data.size) { (data[it].toInt() xor k[it % 32].toInt()).toByte() }
    }

    @Test
    fun the_hysteria2_ping_takes_only_the_servers_own_answer() {
        val q = QuicPing(null)
        assertEquals("a server ignores a first packet under 1200 bytes", 1200, q.packets.single().size)
        val ok = versionList(q.packets.single())
        assertTrue(q.answers(ok))
        assertFalse("an answer to another packet", QuicPing(null).answers(ok))
        for (n in listOf(0, 5, 22)) assertFalse("cut at $n", q.answers(ok.copyOf(n)))
        assertFalse("a real version is no version list", q.answers(ok.copyOf().also { it[4] = 1 }))
        // salamander: masked with the config's password, both ways
        val s = QuicPing(HyUri.Obfs("pw"))
        val sent = s.packets.single()
        val salt = sent.copyOf(8)
        val plain = xor("pw", salt, sent.copyOfRange(8, sent.size))
        assertEquals(1200, plain.size)
        val back = ByteArray(8) { 9 }
        assertTrue(s.answers(back + xor("pw", back, versionList(plain))))
        assertFalse("another password", s.answers(back + xor("px", back, versionList(plain))))
        assertFalse("an unmasked answer", s.answers(versionList(plain)))
        assertFalse("the ids are fresh each time", QuicPing(null).packets.single().contentEquals(QuicPing(null).packets.single()))
    }

    /** gecko: each side cuts its QUIC handshake into 2 to 8 padded pieces: [0x80][message][piece:4|pieces:4][padding:16], then salamander */
    @Test
    fun the_hysteria2_ping_goes_through_gecko_in_pieces() {
        val q = QuicPing(HyUri.Obfs("pw", gecko = true))
        assertTrue(q.packets.size in 2..8)
        assertTrue("pieces look like ordinary packets", q.packets.all { it.size in 512..1200 })
        val frames = q.packets.map { xor("pw", it.copyOf(8), it.copyOfRange(8, it.size)) }
        fun pad(f: ByteArray) = 5 + ((f[3].toInt() and 0xFF) shl 8 or (f[4].toInt() and 0xFF))
        assertEquals(frames.indices.map { it shl 4 or frames.size }, frames.map { it[2].toInt() and 0xFF })
        assertEquals(1, frames.map { it[1] }.toSet().size)
        val whole = frames.fold(ByteArray(0)) { a, f -> a + f.copyOfRange(pad(f), f.size) }
        assertEquals(1200, whole.size)
        val list = versionList(whole)
        val salt = ByteArray(8) { 4 }
        fun piece(i: Int, n: Int, part: ByteArray, id: Byte = 9) =
            salt + xor("pw", salt, byteArrayOf(0x80.toByte(), id, (i shl 4 or n).toByte(), 0, 3, 1, 2, 3) + part)
        // the pieces come in any order; only the last one makes an answer
        assertFalse(q.answers(piece(1, 2, list.copyOfRange(10, list.size))))
        assertFalse("a piece of another message", q.answers(piece(0, 2, list.copyOf(10), id = 8)))
        assertTrue(q.answers(piece(0, 2, list.copyOf(10))))
        for (bad in listOf(piece(2, 2, list), piece(0, 1, list), piece(0, 9, list), salt, ByteArray(9), list)) assertFalse(q.answers(bad))
    }

    @Test
    fun the_hysteria2_ping_measures_a_config_on_the_network() {
        val sock = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val srv = thread(isDaemon = true) {
            val buf = ByteArray(2048)
            while (!sock.isClosed) try {
                val p = DatagramPacket(buf, buf.size)
                sock.receive(p)
                val raw = buf.copyOf(p.length)
                val salt = ByteArray(8) { 3 }
                val a = salt + xor("ob fs", salt, versionList(xor("ob fs", raw.copyOf(8), raw.copyOfRange(8, raw.size))))
                sock.send(DatagramPacket(a, a.size, p.socketAddress))
            } catch (e: java.net.SocketException) {
                break   // closed: the test is over
            }
        }
        try {
            val link = "hysteria2://k@127.0.0.1:${sock.localPort}/?sni=x.example&obfs=salamander&obfs-password="
            assertNotNull(Probe.hysteria(null, HyUri.wrap(link + "ob%20fs")))
            assertNull("the wrong obfs password gets no answer", Probe.hysteria(null, HyUri.wrap(link + "other")))
        } finally {
            sock.close()
            srv.join(2000)
        }
        assertNull("not a link", Probe.hysteria(null, "[Hysteria2]\nURI = nonsense\n"))
    }

    private companion object {
        const val B128 = "c3582f71ebb2be66fa5dd750f80baae97554f3b015663c8be377cfcb2488c1d1"
        const val B129 = "f7f3c46ba2564ff4c4c162da1f5b605f9f1c4aa6a20652a9f9a337c1a2f5b9c9"
    }
}
