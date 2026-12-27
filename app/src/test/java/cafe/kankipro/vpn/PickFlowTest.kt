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
        // a dash in the name the subscription gives is the same dot as everywhere in the app
        assertEquals(listOf("Reality", "Reality", "VLESS WS · CDN"), listOf("VLESS - Reality", "XHTTP – Reality", "VLESS WS - CDN").map { xrayKindOf("🇸🇪 Sweden · $it") })
        // panel 4.5 and later write a number and a note, never a kind; a note may hold anything
        for (n in listOf("🇸🇪 Sweden · 1", "🇸🇪 Sweden · 2 (CDN)", "🇸🇪 Sweden · 3 (🇮🇷 Tunnel)", "🇸🇪 Sweden · 12 (fast)", "🇸🇪 Sweden · 4(x)", "🇸🇪 Sweden · 1 (MCI · VLESS)",
            "🇸🇪 Sweden · 1 (a (b))", "🇸🇪 Sweden · 1 · CDN", "🇸🇪 Sweden · 2 (تانل)", "Sweden · VLESS · 2")) assertNull(n, xrayKindOf(n))
    }

    /** the kind on a card is the link's own: with the numbered names of panel 4.5 every VLESS looked the same */
    @Test
    fun the_kind_of_a_config_comes_from_its_link() {
        fun raw(name: String, host: String, q: String, via: String) = """{"name":"$name","link":"vless://11111111-2222-3333-4444-555555555555@$host:443?$q","via":"$via","group":"$host"}"""
        val a = account(
            raw("🇸🇪 Sweden · 1", "s1.example.com", "security=reality&type=tcp&pbk=k", "direct"),
            raw("🇸🇪 Sweden · 2 (CDN)", "s2.example.com", "security=tls&type=ws", "cdn"),
            raw("🇸🇪 Sweden · 3 (🇮🇷 Tunnel)", "s3.example.com", "security=reality&type=xhttp", "tunnel"),
            raw("🇸🇪 Sweden · 1 (note)", "s4.example.com", "type=grpc&security=tls", "direct"),
            // before 4.5: the way was only in the name, and a name may tell more than the link
            raw("🇩🇪 Germany → Fast · VLESS · CDN", "o1.example.com", "security=tls&type=ws", ""),
            raw("🇩🇪 Germany · VLESS Vision", "o2.example.com", "security=tls&type=tcp", ""),
            raw("🇩🇪 Germany · Trojan", "o3.example.com", "security=tls&type=xhttp", ""),
            raw("🇩🇪 Germany · VLESS", "o4.example.com", "security=tls&type=xhttp", ""),
        )
        s.account = a
        assertEquals(
            listOf("VLESS · Reality", "VLESS WS · CDN", "XHTTP · Reality", "VLESS gRPC", "VLESS WS · CDN", "VLESS Vision", "XHTTP", "XHTTP"),
            listOf("s1", "s2", "s3", "s4", "o1", "o2", "o3", "o4").map { s.xrayKind(id(a, "$it.example.com"), "xray") },
        )
        assertNull("other protocols have one name", s.xrayKind("de", "wireguard"))
    }

    /** the names of panel 4.5 («Germany · 2 (🇮🇷 Tunnel)») say no protocol: each config has its own number in the app, one name everywhere, and its kind comes from the link itself */
    @Test
    fun configs_are_numbered_by_country_in_every_list() {
        fun of(name: String, host: String, via: String, cc: String) = link(name, host, via, host).replace("}", ",\"exit_cc\":\"$cc\"}")
        val a = account(
            of("🇩🇪 Germany · 5 (🇮🇷 Tunnel)", "ir.example.com", "tunnel", "DE"),
            of("🇩🇪 Germany · 1", "de1.example.com", "direct", "DE"),
            of("🇩🇪 Germany · 4 (CDN)", "cdn.example.com", "cdn", "DE"),
            of("🇩🇪 Germany · 2", "de2.example.com", "direct", "DE"),
            of("🇹🇷 Turkey · 1", "tr.example.com", "direct", "TR"),
            link("HEL9 · 7 (🇮🇷 Tunnel)", "new.example.com", "tunnel", "n"),
        )
        s.account = a
        s.locateNodes()
        fun name(host: String) = s.configName(id(a, host), "xray")
        fun kind(host: String) = s.xrayKind(id(a, host), "xray")
        assertEquals(listOf("آلمان 1", "آلمان 2", "آلمان 3", "آلمان 4", "ترکیه 1"), listOf("de1", "de2", "cdn", "ir", "tr").map { name("$it.example.com") })
        assertEquals("a server whose country is not known yet: its own name, one number", "HEL9 1", name("new.example.com"))
        assertEquals(listOf("VLESS", "VLESS · CDN", "VLESS"), listOf("de1", "cdn", "ir").map { kind("$it.example.com") })
        assertNull(s.xrayKind("de", "amneziawg"))
        LangState.lang = "en"
        assertEquals("Germany 4", name("ir.example.com"))
        LangState.lang = "fa"
        // a tunnel that is gone takes no straight one's number
        s.account = a.copy(configs = a.configs.filter { it.node != id(a, "ir.example.com") })
        assertEquals("آلمان 2", name("de2.example.com"))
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
    fun a_server_tapped_while_connecting_changes_nothing() {
        s.account = account()
        for (v in listOf(VState.CONNECTING, VState.DISCONNECTING)) {
            s.vstate = v
            s.pickServer("de", "hysteria2")
            s.connectTo("de", "hysteria2")
            assertTrue("the pick did not change", s.filterAuto)
            assertEquals(v, s.vstate)
        }
    }

    /** the two mode buttons only choose: nothing but the main button starts a connection */
    @Test
    fun a_mode_button_selects_then_opens_its_sheet_and_never_connects() {
        s.account = account(link("Germany · VLESS", "de.example.com", "direct", "de:1"))
        val idle = { what: String ->
            shadowOf(Looper.getMainLooper()).idleFor(3, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(what, VState.OFF, s.vstate)
            assertNull(what, s.connectJob)
            assertNull(what, shadowOf(app).nextStartedService)
        }
        assertEquals("the app's own mode", KMode.FILTER, s.mode)
        s.tapMode(KMode.GAME)
        assertEquals(KMode.GAME, s.mode)
        assertFalse("the first tap only selects", s.gameSheet || s.filterSheet)
        idle("the other mode")
        s.tapMode(KMode.GAME)
        assertTrue("the second tap opens its own sheet", s.gameSheet && !s.filterSheet)
        idle("the same mode")
        s.gameSheet = false
        s.tapMode(KMode.FILTER)
        s.tapMode(KMode.FILTER)
        assertEquals(KMode.FILTER, s.mode)
        assertTrue(s.filterSheet && !s.gameSheet)
        idle("back to anti-filter")
        // a long press goes straight to the sheet of either one
        s.filterSheet = false
        s.holdMode(KMode.GAME)
        assertTrue(s.mode == KMode.GAME && s.gameSheet)
        idle("a long press")
        // choosing a server while off is only a choice
        s.gameSheet = false
        s.setGame(false, "wireguard", "de@tunnel")
        s.pickChanged()
        assertEquals(PICK_KEPT, s.toast)
        idle("a pick")
    }

    /** the tunnel of one mode never runs under the other one's name (gaming goes through the games' gate, anti-filter does not) */
    @Test
    fun the_mode_is_fixed_while_a_tunnel_is_up_or_moving() {
        s.account = account()
        for (v in listOf(VState.CONNECTING, VState.DISCONNECTING)) for (from in KMode.entries) {
            s.changeMode(from)
            s.vstate = v
            for (m in KMode.entries) { s.tapMode(m); s.holdMode(m) }
            assertEquals("$v", from, s.mode)
            assertFalse("$v", s.gameSheet || s.filterSheet)
        }
        s.changeMode(KMode.FILTER)
        s.vstate = VState.ON
        s.toast = null
        s.tapMode(KMode.GAME)
        assertEquals(KMode.FILTER, s.mode)
        assertEquals(MODE_LOCKED, s.toast)
        s.tapMode(KMode.FILTER)
        assertTrue("its own settings stay reachable", s.filterSheet)
    }

    /** the panel lets one device in: a ping that shakes hands with the user's key never runs beside a connection being made */
    @Test
    fun no_keyed_ping_beside_a_connection_attempt() {
        s.account = account()
        s.keepPing("de/wireguard", 40L)
        val at = s.measuredAt["de/wireguard"]
        for (v in listOf(VState.CONNECTING, VState.DISCONNECTING)) {
            s.vstate = v
            onMain { assertEquals(40L, s.probe("de", "wireguard")) }
            assertTrue("the last ping stays, nothing new was measured", at === s.measuredAt["de/wireguard"])
            onMain { s.gameScores(listOf("de" to "wireguard")) }
            assertNull(s.gameSeries["de/wireguard"])
        }
    }

    /** Disconnect while the live server's ping is being taken: the ping failed because the tunnel left, not because the server is dead */
    @Test
    fun a_ping_cut_short_never_marks_the_server_silent() {
        val a = account(link("Germany · VLESS", "de.example.com", "direct", "de:1"))
        val de = id(a, "de.example.com")
        s.account = a
        s.activeKey = "$de|xray"
        s.vstate = VState.ON
        java.net.ServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1")).use { silent ->
            HyEngine.socks = LocalSocks(SocksAuth("u", "p"), silent.localPort)
            val job = CoroutineScope(Dispatchers.Main).launch { s.probe(de, "xray") }
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("still waiting for the proxy", job.isCompleted)
            s.userDisconnect()
            silent.close()
            until("the ping ends") { job.isCompleted }
        }
        assertNull("nothing is said about the server", s.pings["$de/xray"])
        HyEngine.socks = null
    }

    /** a very slow line: the servers are healthy, but none can answer within a stage's time. They are tried before «no server answered» */
    @Test
    fun a_slow_line_is_not_reported_as_no_server() {
        val all = account(link("Germany · VLESS", "203.0.113.5", "direct", "de:1"))
        val amnezia = all.configs.first { it.protocol == "amneziawg" }
        val a = all.copy(configs = all.configs.filter { it.protocol == "xray" } + amnezia)
        s.account = a
        SecurePrefs.get(app).edit().putString("cfg_${amnezia.node}_amneziawg", "[Interface]\nPrivateKey = x\n[Peer]\nEndpoint = 203.0.113.9:51820\n").commit()
        val main = shadowOf(Looper.getMainLooper())
        // the clock of the app moves only where the test says so
        fun waitFor(what: String, done: () -> Boolean) {
            val end = System.nanoTime() + 10_000_000_000L
            while (!done()) {
                assertTrue("waited too long: $what", System.nanoTime() < end)
                main.idle()
                java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L)
            }
        }
        lateinit var core: FakeCore
        core = FakeCore(app) { if (core.configs.size < 2) Page.SILENT else Page.ANSWERS }
        core.use {
            s.launchConnect { s.connectMode() }
            waitFor("the stage's measurement") { core.asked > 0 }
            main.idleFor(3_500, java.util.concurrent.TimeUnit.MILLISECONDS)
            waitFor("Amnezia is tried") { HyEngine.state == HyEngine.STARTING }
            assertEquals(amnezia.node + "|amneziawg", s.activeKey)
            HyEngine.state = HyEngine.FAILED
            until("the engine is free again") { HyEngine.state == HyEngine.IDLE }
            waitFor("the slow server is tried, or given up") { HyEngine.state == HyEngine.STARTING || s.vstate == VState.OFF }
            assertNull(s.error)
            assertEquals(id(a, "203.0.113.5") + "|xray", s.activeKey)
            onMain { s.userDisconnect().join() }
        }
    }

    /** the core died for good: nothing of the connection that is gone stays on the screen */
    @Test
    fun a_crash_leaves_no_old_ping_or_exit_country() {
        s.vstate = VState.ON
        s.ping = 40; s.pingHist.addAll(listOf(40L, 41L)); s.exitIso = "DE"
        until("the app sees it") { s.vstate == VState.OFF }
        assertNull(s.ping)
        assertTrue(s.pingHist.isEmpty())
        assertNull(s.exitIso)
    }

    /** the tile without an account brings the saved config back: a failed pick of before must not be what a later reconnect goes to */
    @Test
    fun the_last_config_is_never_taken_for_an_older_pick() {
        s.activeKey = "de|xray"
        s.tileToggle(false, HyUri.wrap("hysteria2://secret@203.0.113.7:443/?sni=a.example#x"))
        until("the engine starts") { HyEngine.state == HyEngine.STARTING }
        assertNull(s.activeKey)
        onMain { s.userDisconnect().join() }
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
        s.pickerOpen = true; s.sheetSettings = true; s.gameAppsOpen = true
        val prefs = SecurePrefs.get(app)
        prefs.edit().putString("ngeo_de", "1,2").putString("cfg_de_wireguard", "x").commit()
        onMain { s.logout() }
        assertTrue(s.filterAuto)
        assertEquals("", s.filterProto)
        assertTrue(s.gameAuto)
        assertNull(s.gameNode)
        assertTrue(s.gameSeries.isEmpty() && s.gameQ.isEmpty() && s.familyMeasured.isEmpty())
        assertFalse("no sheet of the old account waits for the next one", s.pickerOpen || s.sheetSettings || s.gameAppsOpen)
        val left = prefs.all.keys.filter { it.startsWith("ngeo_") || it.startsWith("cfg_") || it.startsWith("game") && it != "gameApps" && it != "gamesSeen" }
        assertTrue("$left", left.isEmpty())
    }

    @Test
    fun always_on_waits_for_a_network_and_asks_again_when_the_server_is_silent() {
        val starts = { generateSequence { shadowOf(app).nextStartedService }.count { it.action == KankiHyService.START } }
        // nothing was ever connected: Android's start has nothing to bring up
        assertFalse(s.alwaysOnStart())
        LastConfig.save(app, HyUri.wrap("hysteria2://secret@203.0.113.7:443/?sni=a.example#x"), "x", KMode.FILTER)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        assertTrue(s.alwaysOnStart())
        shadowOf(Looper.getMainLooper()).idleFor(30, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals("no network yet (just after boot): nothing is tried", 0, starts())
        assertEquals(VState.OFF, s.vstate)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        repeat(2) { k ->
            // a phone names its networks to each new listener at once, the shadow only when told
            until("try ${k + 1} listens for a network") { shadowOf(cm).networkCallbacks.isNotEmpty() }
            shadowOf(cm).networkCallbacks.toList().forEach { it.onCapabilitiesChanged(ShadowNetwork.newInstance(7), caps) }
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

    /** the phone lost its network (a lift, the metro) while a dead tunnel was being brought back: no try is spent before the network is there again */
    @Test
    fun a_dropped_connection_waits_for_the_phones_network() {
        val starts = { generateSequence { shadowOf(app).nextStartedService }.count { it.action == KankiHyService.START } }
        LastConfig.save(app, HyUri.wrap("hysteria2://secret@203.0.113.7:443/?sni=a.example#x"), "x", KMode.FILTER)
        onMain { s.vstate = VState.ON; s.revive() }
        until("the dead tunnel is closed") { s.vstate == VState.OFF }
        shadowOf(Looper.getMainLooper()).idleFor(5, java.util.concurrent.TimeUnit.MINUTES)
        assertEquals("no network: nothing is tried", 0, starts())
        assertNull(s.error)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(cm).networkCallbacks.toList().forEach { it.onCapabilitiesChanged(ShadowNetwork.newInstance(7), caps) }
        until("the network is back: connecting again") { HyEngine.state == HyEngine.STARTING && starts() == 1 }
        onMain { s.userDisconnect().join() }
        assertEquals(VState.OFF, s.vstate)
    }

    /** «connect again» (tile, Always-on) names the mode of the tunnel it brings up, never the one the screen happened to show */
    @Test
    fun the_last_connection_brings_its_own_mode_back() {
        LastConfig.save(app, "[Interface]\nGameOnly = a.b\n", "x", KMode.GAME)
        assertEquals(KMode.GAME, LastConfig.mode(app))
        s.changeMode(KMode.FILTER)
        onMain { s.userDisconnect().join() }
        assertTrue(s.alwaysOnStart())
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        until("the start listens for a network") { shadowOf(cm).networkCallbacks.isNotEmpty() }
        shadowOf(cm).networkCallbacks.toList().forEach { it.onCapabilitiesChanged(ShadowNetwork.newInstance(7), caps) }
        until("the mode follows") { s.mode == KMode.GAME }
        onMain { s.userDisconnect().join() }
        // a config saved before 1.55 carries no mode: its gate tells
        SecurePrefs.get(app).edit().remove("lastmode").commit()
        assertEquals(KMode.GAME, LastConfig.mode(app))
        LastConfig.save(app, HyUri.wrap("hysteria2://secret@203.0.113.7:443/?sni=a.example#x"), "x", KMode.FILTER)
        assertEquals(KMode.FILTER, LastConfig.mode(app))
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
