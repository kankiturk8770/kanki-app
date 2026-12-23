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
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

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

    @Test
    fun only_wireguard_configs_go_to_the_wireguard_core() {
        assertTrue(HyEngine.isWg("[Interface]\nPrivateKey = k\n[Peer]\nEndpoint = 203.0.113.5:51820\n"))
        assertFalse(HyEngine.isWg(HyUri.wrap("hy2://k@203.0.113.5:443/")))
        assertFalse(HyEngine.isWg(XrayCfg.wrap("trojan://p@203.0.113.5:443")))
    }

    /** RFC 7693 appendix A style vectors, checked with Python's hashlib (digest_size=32) */
    @Test
    fun blake2b_256_matches_its_vectors() {
        assertEquals("0e5751c026e543b2e8ab2eb06099daa1d1e5df47778f7787faab45cdf12fe3a8", hex(KCrypto.blake2b256(ByteArray(0))))
        assertEquals("bddd813c634239723171ef3fee98579b94964e3bb1cb3e427262c8c068d52319", hex(KCrypto.blake2b256("abc".toByteArray())))
        // one full block, and one byte more
        assertEquals(B128, hex(KCrypto.blake2b256(ByteArray(128) { it.toByte() })))
        assertEquals(B129, hex(KCrypto.blake2b256(ByteArray(129) { it.toByte() })))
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
        assertEquals("a server ignores a first packet under 1200 bytes", 1200, q.packet.size)
        val ok = versionList(q.packet)
        assertTrue(q.answers(ok))
        assertFalse("an answer to another packet", QuicPing(null).answers(ok))
        for (n in listOf(0, 5, 22)) assertFalse("cut at $n", q.answers(ok.copyOf(n)))
        assertFalse("a real version is no version list", q.answers(ok.copyOf().also { it[4] = 1 }))
        // salamander: masked with the config's password, both ways
        val s = QuicPing("pw")
        val salt = s.packet.copyOf(8)
        val plain = xor("pw", salt, s.packet.copyOfRange(8, s.packet.size))
        assertEquals(1200, plain.size)
        val back = ByteArray(8) { 9 }
        assertTrue(s.answers(back + xor("pw", back, versionList(plain))))
        assertFalse("another password", s.answers(back + xor("px", back, versionList(plain))))
        assertFalse("an unmasked answer", s.answers(versionList(plain)))
        assertArrayEquals("the ids are fresh each time", booleanArrayOf(false), booleanArrayOf(QuicPing(null).packet.contentEquals(QuicPing(null).packet)))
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
