package cafe.kankipro.vpn

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * What the user picked, on the real AppState with the panel's own page: it follows an inbound the admin changed, the home
 * card shows it, signing out forgets it, and Always-On brings the last connection back by itself.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PickFlowTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()

    private fun vless(host: String) = "vless://11111111-2222-3333-4444-555555555555@$host:443?security=tls&type=tcp#x"
    private fun link(name: String, host: String, via: String, group: String) = """{"name":"$name","link":"${vless(host)}","via":"$via","group":"$group"}"""

    /** the panel's page with these Xray links, as the app keeps it */
    private fun account(vararg xray: String): Account =
        augment(SubscriptionApi.parse(html.replace("\"xray\":null", "\"xray\":[${xray.joinToString(",")}]"), "https://panel.example.com"))

    private fun id(a: Account, host: String) = a.xrayById.entries.single { host in it.value.link }.key

    private lateinit var s: AppState

    @Before fun up() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        s = AppState.from(app)
    }

    @After fun down() { HyEngine.down(app) }

    /** the main looper runs until [done], at most ten seconds */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            assertTrue("waited too long: $what", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L)
        }
    }

    /** runs [block] in the app's own way (a coroutine on the main thread) to its end */
    private fun onMain(block: suspend () -> Unit) {
        val job = CoroutineScope(Dispatchers.Main).launch { block() }
        until("the action ends") { job.isCompleted }
    }

    @Test
    fun a_link_through_a_cdn_is_direct_whatever_its_name_says() {
        val a = account(
            link("🇩🇪 Germany → Fast · VLESS · CDN", "cdn.example.com", "cdn", "de:1"),
            link("🇩🇪 Germany → Fast · VLESS", "de.example.com", "direct", "de:1"),
            link("🇮🇷→🇩🇪 Germany → Fast · VLESS", "ir.example.com", "tunnel", "de:1"),
        )
        assertEquals(listOf("cdn", "direct", "tunnel"), a.xray.map { it.via })
        s.account = a
        assertEquals("direct", s.cfgSide(id(a, "cdn.example.com"), "xray"))
        assertEquals("direct", s.cfgSide(id(a, "de.example.com"), "xray"))
        assertEquals("tunnel", s.cfgSide(id(a, "ir.example.com"), "xray"))
        // a word of a newer panel is not guessed from the name's arrow either way: the name decides only when the panel is silent
        assertEquals("tunnel", xraySide(XrayLink("🇮🇷→🇩🇪 Germany", "x")))
        assertEquals("VLESS · CDN", xrayKindOf("🇩🇪 Germany → Fast · VLESS · CDN"))
        assertEquals("Trojan", xrayKindOf("🇩🇪 Germany · Trojan"))
        assertEquals("Trojan", xrayKindOf("🇩🇪 Germany · Trojan (تانل)"))
        assertNull(xrayKindOf("آلمان"))
    }

    @Test
    fun a_manual_pick_follows_the_inbound_the_admin_changed() {
        val old = account(
            link("Germany · VLESS", "de.example.com", "direct", "de:1"),
            link("🇮🇷→Germany · VLESS", "ir.example.com", "tunnel", "de:1"),
            link("Germany · Trojan", "tr.example.com", "direct", "de:2"),
        )
        s.account = old
        s.node = id(old, "ir.example.com")
        s.proto = "xray"
        s.setFilter(false, id(old, "ir.example.com"), null)
        // the inbound moved to another address: every link of it has a new id
        val new = account(
            link("Germany · Trojan", "tr.example.com", "direct", "de:2"),
            link("Germany · VLESS", "de9.example.com", "direct", "de:1"),
            link("🇮🇷→Germany · VLESS", "ir9.example.com", "tunnel", "de:1"),
        )
        s.adopt(new)
        val moved = id(new, "ir9.example.com")
        assertEquals("the same inbound through the same way", moved, s.filterProto)
        assertFalse(s.filterAuto)
        assertEquals(moved, s.node)
        assertEquals("kept for the next start of the app", moved, SecurePrefs.get(app).getString("filterProto", null))
        // an unchanged link stays, a removed inbound has no heir, an old panel (no group) goes by the exact name
        assertEquals(id(old, "tr.example.com"), movedXray(old.xrayById, new.xrayById, id(old, "tr.example.com")))
        val gone = account(link("Germany · Trojan", "tr.example.com", "direct", "de:2"))
        assertNull(movedXray(old.xrayById, gone.xrayById, id(old, "ir.example.com")))
        val was = mapOf("xray-1" to XrayLink("A · VLESS", "a"), "xray-2" to XrayLink("B · VLESS", "b"))
        assertEquals("xray-8", movedXray(was, mapOf("xray-7" to XrayLink("B · VLESS", "c"), "xray-8" to XrayLink("A · VLESS", "d")), "xray-1"))
        assertNull(movedXray(was, mapOf("xray-7" to XrayLink("C · VLESS", "c")), "xray-1"))
    }

    @Test
    fun the_home_card_shows_the_pick_of_the_mode() {
        val a = account(link("Germany · VLESS", "de.example.com", "direct", "de:1"))
        val x = id(a, "de.example.com")
        s.account = a
        a.configs.forEach { c -> assertTrue("${c.node}/${c.protocol}", s.hasCfg(c.node, c.protocol)) }
        s.node = "de"; s.proto = "hysteria2"
        // gaming with its own server and protocol: never the last anti-filter protocol
        s.changeMode(KMode.GAME)
        s.setGame(false, "wireguard", "de@tunnel")
        assertEquals("de@tunnel" to "wireguard", s.shownPick())
        // automatic gaming: a gaming config, the fastest one measured
        s.setGame(true, "amneziawg", null)
        val games = s.gameConfigs("amnezia")
        assertTrue("$games", games.size > 1)
        s.pings["${games[1].first}/${games[1].second}"] = 40L
        assertEquals(games[1], s.shownPick())
        // anti-filter by hand: an Xray inbound, then a server's Hysteria2
        s.changeMode(KMode.FILTER)
        s.setFilter(false, x, null)
        assertEquals(x to "xray", s.shownPick())
        s.setFilter(false, "hysteria2", "de@tunnel")
        assertEquals("de@tunnel" to "hysteria2", s.shownPick())
        // automatic: the last one while it belongs to this mode
        s.setFilter(true, "", null)
        assertEquals("de" to "hysteria2", s.shownPick())
        // connected: always what is connected
        s.setFilter(false, x, null)
        s.vstate = VState.ON
        assertEquals("de" to "hysteria2", s.shownPick())
    }

    @Test
    fun a_server_tapped_while_connecting_says_why_nothing_happens() {
        val a = account()
        s.account = a
        s.vstate = VState.CONNECTING
        s.pickFromServers("de", "hysteria2")
        assertNotNull(s.toast)
        assertTrue("the pick did not change", s.filterAuto)
        assertEquals(VState.CONNECTING, s.vstate)
    }

    @Test
    fun signing_out_forgets_the_picks_and_measurements_of_the_account() {
        val a = account(link("Germany · VLESS", "de.example.com", "direct", "de:1"))
        s.account = a
        s.setFilter(false, id(a, "de.example.com"), null)
        s.setGame(false, "wireguard", "de@tunnel")
        s.gameSeries["de/wireguard"] = listOf(40L)
        s.gameQ["de/wireguard"] = Modes.GameQ(0, 1, 40.0, 10)
        s.familyMeasured["amnezia"] = 5L
        val prefs = SecurePrefs.get(app)
        prefs.edit().putString("ngeo_de", "1,2").putString("cfg_de_wireguard", "x").commit()
        onMain { s.logout() }
        assertTrue(s.filterAuto)
        assertEquals("", s.filterProto)
        assertTrue(s.gameAuto)
        assertFalse(s.gameSet)
        assertNull(s.gameNode)
        assertTrue(s.gameSeries.isEmpty() && s.gameQ.isEmpty() && s.familyMeasured.isEmpty())
        val left = prefs.all.keys.filter { it.startsWith("ngeo_") || it.startsWith("cfg_") || it.startsWith("game") && it != "gameApps" && it != "gamesSeen" }
        assertTrue("$left", left.isEmpty())
    }

    @Test
    fun always_on_waits_for_a_network_and_asks_again_when_the_server_is_silent() {
        val starts = { generateSequence { shadowOf(app).nextStartedService }.count { it.action == KankiHyService.START } }
        // nothing was ever connected: Android's start has nothing to bring up
        assertFalse(s.alwaysOnStart())
        LastConfig.save(app, HyUri.wrap("hysteria2://secret@203.0.113.7:443/?sni=a.example#x"), "x")
        val cm = app.getSystemService(ConnectivityManager::class.java)
        assertTrue(s.alwaysOnStart())
        shadowOf(Looper.getMainLooper()).idleFor(30, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals("no network yet (just after boot): nothing is tried", 0, starts())
        assertEquals(VState.OFF, s.vstate)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(cm).networkCallbacks.toList().forEach { it.onCapabilitiesChanged(ShadowNetwork.newInstance(7), caps) }
        repeat(2) { k ->
            until("start number ${k + 1}") { HyEngine.state == HyEngine.STARTING && starts() == 1 }
            HyEngine.lastError = "the core exited"
            HyEngine.state = HyEngine.FAILED
            until("the failed try ends") { HyEngine.state == HyEngine.IDLE }
            assertNull("a try that will be repeated shows no error", s.error)
        }
        // the user's own Disconnect (while it waits for the next try) ends it for good
        onMain { s.userDisconnect().join() }
        shadowOf(Looper.getMainLooper()).idleFor(3, java.util.concurrent.TimeUnit.MINUTES)
        assertEquals(0, starts())
        assertEquals(VState.OFF, s.vstate)
    }

    @Test
    fun an_app_installed_later_is_in_the_list_at_once() {
        val pm = shadowOf(app.packageManager)
        fun install(pkg: String) {
            val c = android.content.ComponentName(pkg, "$pkg.Main")
            pm.addActivityIfNotPresent(c)
            pm.setApplicationIcon(pkg, android.graphics.drawable.ColorDrawable(0xFF00FF00.toInt()))   // Android always has one
            pm.addIntentFilterForActivity(c, android.content.IntentFilter(android.content.Intent.ACTION_MAIN).apply { addCategory(android.content.Intent.CATEGORY_LAUNCHER) })
        }
        install("com.example.one")
        assertEquals(listOf("com.example.one"), AppsRepo.load(app).map { it.pkg })
        install("com.example.two")
        assertEquals(setOf("com.example.one", "com.example.two"), AppsRepo.load(app).map { it.pkg }.toSet())
    }
}
