package cafe.kankipro.vpn

import android.app.Application
import android.net.VpnService
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import java.net.InetAddress

/** the JVM has no InetAddress.parseNumericAddress, which the text forms call; everything after the parsing is Android's own Builder */
@Implements(VpnService.Builder::class)
class TextAddresses {
    @RealObject lateinit var real: VpnService.Builder
    @Implementation fun addRoute(address: String, length: Int): VpnService.Builder = real.addRoute(InetAddress.getByName(address), length)
    @Implementation fun addDnsServer(address: String): VpnService.Builder = real.addDnsServer(InetAddress.getByName(address))
}

/** the DNS chosen in the settings, from the choice to the servers Android's own VPN card gets, for every kind of config */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], shadows = [TextAddresses::class])
class DnsFlowTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var s: AppState

    private val key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() })
    private val awg = "[Interface]\nPrivateKey = $key\nAddress = 10.8.0.2/32\nDNS = 10.8.0.1\nDNS = 1.0.0.1\nMTU = 1320\n\n" +
        "[Peer]\nPublicKey = $key\nEndpoint = 203.0.113.5:51820\nAllowedIPs = 0.0.0.0/0\n"
    private val xray = XrayCfg.wrap("trojan://pw@203.0.113.9:443?security=tls#x")
    private val hy2 = HyUri.wrap("hysteria2://secret@203.0.113.7:443/?sni=a.example#x")

    @Before fun up() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        s = AppState.from(app)
    }

    @After fun down() { HyEngine.socks = null; HyEngine.down(app) }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (!done()) {
            assertTrue("waited too long: $what", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idleFor(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L)
        }
    }

    private fun onMain(block: suspend () -> Unit) {
        val job = CoroutineScope(Dispatchers.Main).launch { block() }
        until("the action ends") { job.isCompleted }
    }

    private val server = InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 5))

    private fun built(ips: List<InetAddress>, dns: List<String>): VpnService.Builder =
        Robolectric.buildService(KankiHyService::class.java).create().get().card("Kanki", 1400, ips, dns)

    private fun kept(b: VpnService.Builder, field: String): Any? = VpnService.Builder::class.java.getDeclaredField(field).apply { isAccessible = true }.get(b)

    /** the servers in the card the service builds from this text, as Android keeps them */
    private fun card(text: String): List<String> {
        val conf = kept(built(listOf(server), if (HyEngine.isWg(text)) WgConf.parse(text).dns else DnsOptions.of(text.lines())), "mConfig")!!
        @Suppress("UNCHECKED_CAST")
        return (conf.javaClass.getField("dnsServers").get(conf) as List<String>?).orEmpty()
    }

    /** a split XHTTP link: the core's own connections to both servers stay outside its VPN, everything else goes in */
    @Test
    fun the_card_leaves_out_every_server_of_the_connection() {
        val second = InetAddress.getByAddress(byteArrayOf(198.toByte(), 51, 100, 7))
        for (servers in listOf(listOf(server), listOf(server, second))) {
            val routes = (kept(built(servers, listOf("1.1.1.1")), "mRoutes") as List<*>).map { it as android.net.RouteInfo }
            for (s in servers) assertTrue("$s of ${servers.size}", routes.none { it.matches(s) })
            for (other in listOf("1.1.1.1", "203.0.113.4", "198.51.100.6", "2606:4700::1111")) assertEquals(other, 1, routes.count { it.matches(InetAddress.getByName(other)) })
        }
    }

    @Test
    fun every_choice_is_what_the_vpn_card_asks_in_every_protocol() {
        for ((v, title) in DnsOptions.list.drop(1) + ("185.228.168.9, 76.76.2.0" to "custom"))
            for (cfg in listOf(awg, xray, hy2)) assertEquals(title, v.split(", "), card(DnsOptions.apply(cfg, v)))
        // the server's own: what its config names (its own resolver too), and never a card without any
        assertEquals(listOf("10.8.0.1", "1.0.0.1"), card(DnsOptions.apply(awg, "")))
        for (cfg in listOf(xray, hy2, awg.replace("DNS = 10.8.0.1\nDNS = 1.0.0.1", "DNS = 0.0.0.0, 127.0.0.1"))) assertEquals(DnsOptions.FALLBACK, card(cfg))
    }

    /** an address no server lets through was taken as good and left every name without an answer, or was silently dropped by Android */
    @Test
    fun an_address_that_can_never_answer_is_refused() {
        for (bad in listOf("127.0.0.1", "0.0.0.0", "192.168.1.1", "10.0.0.1", "172.20.0.1", "100.100.1.1", "169.254.169.254", "224.0.0.1", "255.255.255.255")) {
            assertNull(bad, DnsOptions.normalize(bad))
            assertNull(bad, DnsOptions.normalize("1.1.1.1, $bad"))
            assertTrue(bad, DnsOptions.looksLocal("1.1.1.1, $bad"))
            assertEquals("saved by an older version", "1.1.1.1", DnsOptions.saved("1.1.1.1, $bad"))
        }
        assertNull("a leading zero is octal to some", DnsOptions.normalize("010.1.1.1"))
        for (ok in listOf("172.32.0.1", "100.128.0.1", "192.169.0.1", "178.22.122.100")) {
            assertEquals(ok, DnsOptions.normalize(ok))
            assertFalse(ok, DnsOptions.looksLocal(ok))
        }
    }

    /** Always-on and the tile brought the last connection back with the DNS of that day, whatever was chosen in the settings since */
    @Test
    fun the_last_connection_comes_back_with_the_dns_chosen_now() {
        LastConfig.save(app, xray, "x", KMode.FILTER)
        for (v in listOf("9.9.9.9, 149.112.112.112", "8.8.8.8, 8.8.4.4", "")) {
            s.dns = v
            s.save()
            s.tileToggle(false, LastConfig.cfg(app))
            until("the engine starts") { HyEngine.state == HyEngine.STARTING }
            assertEquals(v, DnsOptions.of(HyEngine.pending.orEmpty().lines()).joinToString(", "))
            onMain { s.userDisconnect().join() }
            until("it is off") { s.vstate == VState.OFF }
        }
    }

    /** a connection of the account gets the DNS of the settings, and is kept with the server's own, so going back to the default is possible */
    @Test
    fun a_connection_runs_with_the_chosen_dns_and_is_kept_with_the_servers_own() {
        val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()
        val link = """{"name":"S","link":"trojan://pw@203.0.113.9:443?security=tls#x","via":"direct","group":"g"}"""
        val a = augment(SubscriptionApi.parse(html.replace("\"xray\":null", "\"xray\":[$link]"), "https://panel.example.com"))
        s.account = a
        s.node = a.xrayById.keys.single()
        s.proto = "xray"
        s.dns = "9.9.9.9, 149.112.112.112"
        FakeSocks(SocksAuth("u", "p", "127.4.5.8"), delayMs = 5).use { p ->
            val job = CoroutineScope(Dispatchers.Main).launch { s.connect() }
            until("the engine starts") { HyEngine.state == HyEngine.STARTING }
            assertEquals(listOf("9.9.9.9", "149.112.112.112"), DnsOptions.of(HyEngine.pending.orEmpty().lines()))
            HyEngine.socks = p.socks
            HyEngine.state = HyEngine.UP
            until("it is on") { s.vstate == VState.ON && job.isCompleted }
            val kept = LastConfig.cfg(app).orEmpty()
            assertTrue("203.0.113.9" in kept)
            assertEquals(emptyList<String>(), DnsOptions.of(kept.lines()))
            onMain { s.userDisconnect().join() }
        }
    }
}
