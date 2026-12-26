package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** WireGuard / AmneziaWG configs as the panel writes them, all generations: the core's settings and the real ping */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WgConfTest {
    private val userKey = ByteArray(32) { (it + 1).toByte() }
    private val serverKey = ByteArray(32) { (it * 3 + 5).toByte() }
    private val psk = ByteArray(32) { 9 }
    private val head = ByteArray(32) { (200 - it).toByte() }
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)

    private val gen1 = "Jc = 4\nJmin = 40\nJmax = 70\nS1 = 20\nS2 = 80\nH1 = 11\nH2 = 22\nH3 = 33\nH4 = 44\n"
    private val gen2 = "Jc = 3\nJmin = 40\nJmax = 70\nS1 = 20\nS2 = 80\nS3 = 170\nS4 = 14\nH1 = 100-900\nH2 = 5000-5900\nH3 = 10000 - 10900\nH4 = 2147480000-2147483647\n" +
        "I1 = <b 0xc3000001><r 8><t><rd 3><rc 2>\nI2 = \n"
    private val gen3 = gen2 + "HeaderProtectionKey = ${b64(head)}\nRandomTrailers = on\nDisableCookies = off\nContentPaddingAddition = 0-60\nRekeyAfterTime = 100-120\n" +
        "RekeyTimeout = 5\nRejectAfterTime = 180\nKeepaliveTimeout = 9-11\nMaxHandshakeAttempts = 15-20\n"

    private fun conf(awg: String = "", endpoint: String = "de.example.com:51820") =
        "[Interface]\nGameOnly = a.b, c.d\nPrivateKey = ${b64(userKey)}\nAddress = 10.8.0.2/32, fd00::2/128\nDNS = 1.1.1.1, dns.example, 2606:4700:4700::1111\nMTU = 1320\n$awg" +
            "\n[Peer]\nPublicKey = ${b64(KCrypto.publicKey(serverKey))}\nPresharedKey = ${b64(psk)}\nEndpoint = $endpoint\nAllowedIPs = 0.0.0.0/0, ::/0\nPersistentKeepalive = 15\n"

    private fun refused(what: String, text: String) {
        try { WgConf.parse(text); fail("$what was accepted") } catch (e: IllegalStateException) { assertTrue(e.message, e.message.orEmpty().startsWith("wireguard: ")) }
    }

    @Test
    fun the_core_gets_every_parameter_of_every_generation() {
        val c = WgConf.parse(conf(gen3))
        assertEquals("de.example.com" to 51820, c.host to c.port)
        assertEquals(1320, c.mtu)
        assertEquals(listOf("1.1.1.1", "2606:4700:4700::1111"), c.dns)
        assertEquals(listOf(32, 128), c.addresses.map { it.len })
        val peer = "replace_peers=true\npublic_key=${KCrypto.publicKey(serverKey).hex()}\npreshared_key=${psk.hex()}\nendpoint=203.0.113.5:51820\n" +
            "persistent_keepalive_interval=15\nreplace_allowed_ips=true\nallowed_ip=0.0.0.0/0\nallowed_ip=0:0:0:0:0:0:0:0/0\n"
        assertEquals(
            "private_key=${userKey.hex()}\njc=3\njmin=40\njmax=70\ns1=20\ns2=80\ns3=170\ns4=14\nh1=100-900\nh2=5000-5900\nh3=10000-10900\nh4=2147480000-2147483647\n" +
                "i1=<b 0xc3000001><r 8><t><rd 3><rc 2>\nheader_protection_key=${head.hex()}\nrandom_trailers=true\ndisable_cookies=false\ncontent_padding_addition=0-60\n" +
                "rekey_after_time=100-120\nrekey_timeout=5\nreject_after_time=180\nkeepalive_timeout=9-11\nmax_handshake_attempts=15-20\n" + peer,
            c.uapi(InetAddress.getByName("203.0.113.5")),
        )
        // plain WireGuard has none of them; an IPv6 server is bracketed for the core too
        val plain = WgConf.parse(conf(endpoint = "[2001:db8::5]:443"))
        assertEquals("2001:db8::5", plain.host)
        assertEquals("private_key=${userKey.hex()}\n" + peer.replace("203.0.113.5:51820", "[2001:db8:0:0:0:0:0:5]:443"), plain.uapi(InetAddress.getByName("2001:db8::5")))
    }

    @Test
    fun a_broken_or_unknown_value_is_said_and_never_dialled() {
        assertNotNull(WgConf.parse(conf(gen1)))
        for ((what, awg) in listOf("a newer parameter" to "Shape = 5\n", "a negative size" to "S1 = -5\n", "a size past a packet" to "S1 = 99999\n",
            "a reversed range" to "H1 = 9-5\n", "three ends" to "H1 = 1-2-3\n", "a header over 32 bits" to "H1 = 4294967296\n", "text for a number" to "Jc = many\n",
            "a short header key" to "HeaderProtectionKey = AAAA\n", "a switch" to "RandomTrailers = maybe\n", "MTU" to "MTU = big\n"))
            refused(what, conf(awg))
        for (ep in listOf("de.example.com", "de.example.com:70000", ":443", "a b:443", "u@h:443")) refused("server «$ep»", conf(endpoint = ep))
        refused("no private key", conf().replace("PrivateKey", "#PrivateKey"))
        refused("two servers", conf() + "[Peer]\nPublicKey = ${b64(psk)}\n")
        refused("a config inside another", conf().replace("[Peer]", "[Other]"))
        assertNull(WgHello.of(conf("H1 = 9-5\n")))
        assertNull("the header key needs 12 random bytes in front of every message", WgHello.of(conf("HeaderProtectionKey = ${b64(head)}\n")))
    }

    private fun core(awg: String) = WgConf.parse(conf(awg)).uapi(InetAddress.getByName("203.0.113.5")).lines().filter { it.startsWith("i") }
    private fun signs(awg: String, nowMs: Long = 0x01020304L * 1000) = requireNotNull(WgHello.of(conf(awg))).hello(nowMs).junk

    /** hex as people and panels write it. The core takes only one form of it, so that one is what it gets, and the ping sends the same bytes */
    @Test
    fun signature_packets_are_read_in_every_spelling_and_sent_in_one() {
        for (same in listOf("<b 0xc3000001>", "<b 0XC3000001>", "<B 0xC3000001>", "<b c3000001>", "<b 0xc3 00 00 01>", "<b  0xC300 0001 >", "< b 0xc3000001 >")) {
            assertEquals(same, listOf("i1=<b 0xc3000001>"), core("I1 = $same\n"))
            assertEquals(same, "c3000001", signs("I1 = $same\n").single().hex())
        }
        // a zero that got lost in front comes back
        assertEquals(listOf("i2=<b 0x0c30>", "i5=<b 0x01>"), core("I2 = <b 0xc30>\nI5 = <b 1>\n"))
        assertEquals(listOf("0c30", "01"), signs("I2 = <b 0xc30>\nI5 = <b 1>\n").map { it.hex() })
        // the other tags of the core, in their order
        assertEquals(listOf("i3=<t><b 0xff><r 3><rc 2><rd 2><d><ds><dz 2>"), core("I3 = <t><b 0xFF><r 3> <rc 02><rd 2><d><ds><dz 2>\n"))
        val p = signs("I3 = <t><b 0xFF><r 3> <rc 02><rd 2><d><ds><dz 2>\n").single()
        assertEquals("01020304ff", p.copyOf(5).hex())
        val said = String(p.copyOfRange(8, 12), Charsets.US_ASCII)
        assertTrue(said, said.take(2).all { it in 'a'..'z' || it in 'A'..'Z' } && said.drop(2).all { it in '0'..'9' })
        assertEquals("0000", p.copyOfRange(12, 14).hex())
        assertEquals(14, p.size)
        // a line without one tag is no packet, as in the core
        assertEquals(emptyList<String>(), core("I1 = none\n"))
        assertEquals(0, signs("I1 = none\n").size)
    }

    @Test
    fun a_broken_signature_packet_is_said_by_name() {
        for (bad in listOf("<b 0xzz>", "<b 0x>", "<b>", "<b 0x12g4>", "<b 0xc3", "b 0xc3>", "<<b 0xc3>", "<b 0xc3><r 8", "<b -1>", "<r>", "<r x>", "<rc -1>", "<rd 1.5>", "<r 70000>", "<r 60000><r 60000>", "<b \u06f1\u06f2>")) {
            val e = runCatching { WgConf.parse(conf("I4 = $bad\n")) }.exceptionOrNull()
            assertTrue("$bad: ${e?.message}", e is IllegalStateException && e.message.orEmpty().startsWith("wireguard: bad config: I4"))
            assertNull("and it is never pinged", WgHello.of(conf("I4 = $bad\n")))
        }
        for (new in listOf("<c>", "<>", "<bx 0xc3>")) {
            val e = runCatching { WgConf.parse(conf("I1 = $new\n")) }.exceptionOrNull()
            assertTrue("$new: ${e?.message}", "(update the app)" in e?.message.orEmpty())
        }
    }

    /** the server's side of a handshake (WireGuard paper 5.4.2-5.4.3) with the same parameters; null = it stays silent */
    private fun serve(p: ByteArray, c: WgConf, key: ByteArray = serverKey, tail: Int = 0): ByteArray? {
        fun hide(at: ByteArray, m: ByteArray) = c.headerKey?.let { KCrypto.chachaXor(it, 0, at.copyOf(12), m) } ?: m
        val (s1, s2) = c.num("s1") to c.num("s2")
        if (p.size < s1 + 148) return null
        val m = hide(p, p.copyOfRange(s1, s1 + 148))
        val type = (0..3).fold(0L) { a, i -> a or ((m[i].toLong() and 0xFF) shl (8 * i)) }
        if (type !in (c.range("h1") ?: 1L..1L)) return null
        val pub = KCrypto.publicKey(key)
        val eI = m.copyOfRange(8, 40)
        var ck = KCrypto.hash("Noise_IKpsk2_25519_ChaChaPoly_BLAKE2s".toByteArray())
        var h = KCrypto.hash(KCrypto.hash(KCrypto.hash(ck, "WireGuard v1 zx2c4 Jason@zx2c4.com".toByteArray()), pub), eI)
        ck = WgHello.kdf(ck, eI, 1)[0]
        val (ck2, k) = WgHello.kdf(ck, KCrypto.x25519(key, eI), 2)
        val user = KCrypto.open(k, KCrypto.wgNonce(0), m.copyOfRange(40, 88), h) ?: return null
        h = KCrypto.hash(KCrypto.hash(h, m.copyOfRange(40, 88)), m.copyOfRange(88, 116))
        ck = WgHello.kdf(ck2, KCrypto.x25519(key, user), 2)[0]
        val eR = ByteArray(32) { (it + 77).toByte() }
        val r = ByteArray(92)
        val h2 = (c.range("h2") ?: 2L..2L).last
        for (i in 0..3) r[i] = (h2 ushr (8 * i)).toByte()
        m.copyInto(r, 8, 4, 8)
        KCrypto.publicKey(eR).copyInto(r, 12)
        ck = WgHello.kdf(ck, KCrypto.publicKey(eR), 1)[0]
        h = KCrypto.hash(h, KCrypto.publicKey(eR))
        ck = WgHello.kdf(ck, KCrypto.x25519(eR, eI), 1)[0]
        ck = WgHello.kdf(ck, KCrypto.x25519(eR, user), 1)[0]
        val t = WgHello.kdf(ck, psk, 3)
        KCrypto.seal(t[2], KCrypto.wgNonce(0), ByteArray(0), KCrypto.hash(h, t[1])).copyInto(r, 44)
        val pad = ByteArray(s2) { 5 }
        return pad + hide(pad, r) + ByteArray(tail) { 6 }
    }

    /** connect was tapped while a server is measured: not one more handshake with the user's key goes out beside the connection's own */
    @Test
    fun a_measurement_ends_as_soon_as_a_connection_starts() {
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { server ->
            val text = conf(endpoint = "127.0.0.1:${server.localPort}")
            val c = WgConf.parse(text)
            val asked = AtomicInteger()
            thread(isDaemon = true) {
                val p = DatagramPacket(ByteArray(2048), 2048)
                while (!server.isClosed) {
                    try { server.receive(p) } catch (e: java.io.IOException) { break }
                    asked.incrementAndGet()
                    serve(p.data.copyOf(p.length), c)?.let { server.send(DatagramPacket(it, it.size, p.socketAddress)) }
                }
            }
            assertEquals(5, Probe.wgSeries(null, text, 5, 1)?.filterNotNull()?.size)
            asked.set(0)
            assertNull("a part of a series is no measurement", Probe.wgSeries(null, text, 20, 1) { asked.get() >= 2 })
            assertEquals(2, asked.get())
            assertNotNull(Probe.wg(null, text))
            asked.set(0)
            assertNull(Probe.wg(null, text) { true })
            assertEquals(0, asked.get())
        }
    }

    /** 20 answered handshakes are a ping too (the row was left at «no answer»), and 20 lost ones are none (the row stayed green) */
    @Test
    fun a_measured_series_is_the_ping_of_its_row() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val app: android.app.Application = androidx.test.core.app.ApplicationProvider.getApplicationContext()
        val s = AppState.from(app)
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { server ->
            val text = conf(endpoint = "127.0.0.1:${server.localPort}")
            val c = WgConf.parse(text)
            thread(isDaemon = true) {
                val p = DatagramPacket(ByteArray(2048), 2048)
                while (!server.isClosed) {
                    try { server.receive(p) } catch (e: java.io.IOException) { break }
                    serve(p.data.copyOf(p.length), c)?.let { server.send(DatagramPacket(it, it.size, p.socketAddress)) }
                }
            }
            val html = requireNotNull(javaClass.classLoader?.getResource("sub-panel-3.32.html")).readText()
            s.account = augment(SubscriptionApi.parse(html, "https://panel.example.com")).copy(configs = listOf(ConfigLink("wireguard", "a", "a", "https://panel.example.com/a")))
            SecurePrefs.get(app).edit().putString("cfg_a_wireguard", text).commit()
            s.infos["a/wireguard"] = ConfigInfo.parse(text)
            s.pings["a/wireguard"] = -1L
            s.familyMeasured["wireguard"] = android.os.SystemClock.elapsedRealtime()
            s.measureFamily("wireguard", force = true)
            val end = System.nanoTime() + 20_000_000_000L
            while (s.familyJobs["wireguard"]?.isCompleted != true && System.nanoTime() < end) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(50, java.util.concurrent.TimeUnit.MILLISECONDS)
                java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L)
            }
        }
        assertTrue("${s.pings["a/wireguard"]}", (s.pings["a/wireguard"] ?: 0L) > 0L)
        assertEquals(0, s.gameQ["a/wireguard"]?.loss)
        // the next series: every packet lost
        s.keepSeries("a/wireguard", List(20) { null })
        assertEquals(-1L, s.pings["a/wireguard"])
        assertNull("not «stable» any more", s.gameQ["a/wireguard"])
    }

    @Test
    fun the_real_ping_speaks_every_generation() {
        for ((name, awg) in listOf("wireguard" to "", "generation 1" to gen1, "generation 2" to gen2, "generation 3" to gen3)) {
            val c = WgConf.parse(conf(awg))
            val w = WgHello(c)
            val s = w.hello(1_700_000_000_000)
            val a = serve(s.packet, c) ?: return fail("$name: the server did not understand the handshake")
            assertTrue(name, w.answers(a, s))
            assertFalse("$name: cut short", w.answers(a.copyOf(a.size - 1), s))
            assertFalse("$name: an answer to another handshake", w.answers(a, w.hello()))
            assertNull("$name: another server", serve(s.packet, c, key = psk))
            // a tail is only good where both sides agreed on it
            assertEquals(name, name == "generation 3", w.answers(serve(s.packet, c, tail = 33) ?: ByteArray(0), s))
        }
        // before the handshake: the signature packet as its tags say (I2 is empty: nothing), then the junk
        val pre = WgHello(WgConf.parse(conf(gen2))).hello(1_700_000_000_000).junk
        assertEquals(1 + 3, pre.size)
        assertEquals("c3000001", pre[0].copyOf(4).hex())
        assertEquals(4 + 8 + 4 + 3 + 2, pre[0].size)
        assertEquals("6553f100", pre[0].copyOfRange(12, 16).hex())
        assertTrue(String(pre[0].copyOfRange(16, 21), Charsets.US_ASCII).matches(Regex("[0-9]{3}[a-zA-Z]{2}")))
        assertTrue(pre.drop(1).all { it.size in 40..70 })
    }
}
