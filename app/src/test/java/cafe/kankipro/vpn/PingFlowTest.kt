package cafe.kankipro.vpn

import android.app.Application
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

/** 1.56: the pings the user sees and the automatic connection goes by, on the real AppState with the panel's own page */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PingFlowTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()
    private lateinit var s: AppState
    private var core: FakeCore? = null

    @Before fun up() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        s = AppState.from(app)
    }

    @After fun down() { HyEngine.socks = null; HyEngine.down(app); core?.close() }

    private fun core(page: (String) -> Page) = FakeCore(app, page).also { core = it }

    /** the account with an Xray server at each 203.0.113.N; returns their ids in order */
    private fun servers(vararg n: Int): List<String> {
        val links = n.joinToString(",") { """{"name":"S$it · Trojan","link":"trojan://pw@203.0.113.$it:443?security=tls#x","via":"direct","group":"g:$it"}""" }
        val a = augment(SubscriptionApi.parse(html.replace("\"xray\":null", "\"xray\":[$links]"), "https://panel.example.com"))
        s.account = a
        // only these have a known server: nothing in the test asks a real one
        s.infos.clear()
        return n.map { k ->
            a.xrayById.entries.single { "@203.0.113.$k:" in it.value.link }.key.also { s.infos["$it/xray"] = ConfigInfo("203.0.113.$k:443", "خودکار") }
        }
    }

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

    @Test
    fun a_dead_server_behind_a_living_port_is_silent_and_the_rest_show_at_once() {
        val (good, dead) = servers(1, 2)
        core { if (it.endsWith(".1")) Page.ANSWERS else Page.SILENT }
        val job = CoroutineScope(Dispatchers.Main).launch { s.pingAll() }
        until("the good one's ping, while the other is still asked") { s.pings["$good/xray"] != null }
        assertTrue(s.pingingAll)
        assertNull(s.pings["$dead/xray"])
        assertTrue((s.pings["$good/xray"] ?: 0) >= 20)
        // the user taps Disconnect (or Connect): the measurement ends, and an unfinished server is not called dead
        s.userDisconnect()
        until("the ping ends") { job.isCompleted }
        assertFalse(s.pingingAll)
        assertFalse("$dead/xray" in s.pings)
        until("no core stays") { core?.pids.orEmpty().none { FakeCore.alive(it) } }
    }

    /** connected: only the connected server is measured, freshly; the others keep their last real ping and the user is told why */
    @Test
    fun a_refresh_while_connected_measures_the_connected_server_and_touches_no_other() {
        val (mine, other) = servers(1, 2)
        val c = core { Page.ANSWERS }
        val hy = s.account!!.configs.first { it.protocol == "hysteria2" }.node
        s.infos["$hy/hysteria2"] = ConfigInfo("203.0.113.7:443", "خودکار")
        s.keepPing("$other/xray", 77L)
        s.keepPing("$hy/hysteria2", 88L)
        val at = listOf("$other/xray", "$hy/hysteria2").map { s.measuredAt[it] }
        FakeSocks(SocksAuth("u", "p", "127.4.5.6"), delayMs = 25).use { p ->
            HyEngine.state = HyEngine.UP
            HyEngine.socks = p.socks
            s.activeKey = "$mine|xray"; s.node = mine; s.proto = "xray"
            s.vstate = VState.ON
            s.ping = 5L
            // the sheet opened by itself: the number of the home screen is good enough, and nothing is said
            onMain { s.pingAll() }
            assertEquals(5L, s.pings["$mine/xray"])
            assertNull(s.toast)
            onMain { s.pingAll(force = true) }
            assertTrue("fresh: ${s.pings["$mine/xray"]}", (s.pings["$mine/xray"] ?: 0) >= 25)
            assertEquals(s.pings["$mine/xray"], s.ping)
            assertTrue(p.names.isNotEmpty())
        }
        assertEquals(77L, s.pings["$other/xray"])
        assertEquals(88L, s.pings["$hy/hysteria2"])
        assertEquals(at, listOf("$other/xray", "$hy/hysteria2").map { s.measuredAt[it] })
        assertTrue("no core of a measurement inside the VPN", c.starts.isEmpty())
        assertEquals("برای تست پینگ واقعی بقیه سرورها ابتدا اتصال را قطع کنید", s.toast)
    }

    /** a relay that opens its port while the server behind it is dead was tried first; now only a server that really answers is */
    @Test
    fun automatic_anti_filter_goes_to_the_server_that_really_answers() {
        val (dead, good) = servers(1, 2)
        core { if (it.endsWith(".2")) Page.ANSWERS else Page.SILENT }
        s.setFilter(true, "", null)
        s.changeMode(KMode.FILTER)
        s.toggleMain()
        until("a connection is tried") { HyEngine.state == HyEngine.STARTING }
        assertEquals(good to "xray", s.node to s.proto)
        assertTrue("203.0.113.2" in HyEngine.pending.orEmpty())
        assertTrue((s.pings["$good/xray"] ?: 0) > 0)
        assertFalse("its measurement was cut short", "$dead/xray" in s.pings)
        onMain { s.userDisconnect().join() }
    }

    /** the row of a server follows its full series both ways: not stuck on «no answer» after answers, not green after a full loss */
    @Test
    fun a_full_series_is_the_ping_and_a_lost_one_is_no_answer() {
        s.pings["de/amneziawg"] = -1L
        onMain { s.keepSeries("de/amneziawg", listOf(40L, null, 900L, 41L) + List(16) { 41L }) }
        assertEquals(41L, s.pings["de/amneziawg"])
        assertNotNull(s.gameQ["de/amneziawg"])
        onMain { s.keepSeries("de/amneziawg", List(20) { null }) }
        assertEquals(-1L, s.pings["de/amneziawg"])
        assertNull("no old label on a dead server", s.gameQ["de/amneziawg"])
    }

    /** back on through the saved config (no server of the account): its ping and its exit country are still found */
    @Test
    fun the_last_config_brings_its_ping_and_exit_country() {
        FakeSocks(SocksAuth("u", "p", "127.4.5.7"), delayMs = 15).use { p ->
            LastConfig.save(app, XrayCfg.wrap("trojan://pw@203.0.113.9:443?security=tls#x"), "x", KMode.FILTER)
            s.node = null
            s.tileToggle(false, LastConfig.cfg(app))
            until("the engine starts") { HyEngine.state == HyEngine.STARTING }
            HyEngine.socks = p.socks
            HyEngine.state = HyEngine.UP
            until("it is on, with its own ping") { s.vstate == VState.ON && s.ping != null }
            assertNull(s.activeKey)
            onMain { s.locateExit { GeoHit(Geo(52.0, 13.0), "DE", "Berlin") } }
            assertEquals("DE", s.exitIso)
            // a pick left from before is not what is connected: nothing is stored for it
            s.node = "de"; s.nodeIso.remove("de"); s.nodeGeo.remove("de")
            onMain { s.locateExit { GeoHit(Geo(60.0, 24.0), "FI", "Helsinki") } }
            assertEquals("FI", s.exitIso)
            assertTrue("de" !in s.nodeIso && "de" !in s.nodeGeo)
            onMain { s.userDisconnect().join() }
        }
    }

    /** Amnezia is in both modes: the last gaming server is not the anti-filter one, and the other way round */
    @Test
    fun each_mode_shows_its_own_server_while_off() {
        servers(1)
        s.setGame(true, "amneziawg", null)
        s.setFilter(true, "", null)
        val games = s.gameConfigs("amnezia")
        val best = s.account!!.configs.first { it.protocol == "xray" }.let { it.node to it.protocol }
        s.pings["${best.first}/${best.second}"] = 30L
        s.pings["${games[1].first}/${games[1].second}"] = 60L
        // the last connection was gaming, through Amnezia
        s.node = games[0].first; s.proto = games[0].second
        s.changeMode(KMode.GAME)
        assertEquals("the fastest gaming one", games[1], s.shownPick())
        s.changeMode(KMode.FILTER)
        assertEquals("not the gaming Amnezia", best, s.shownPick())
        // what each mode connected with on this network comes first
        val net = Modes.networkKey(app)
        SecurePrefs.get(app).edit().putString("op_${net}_${KMode.GAME.key}", games[0].first + "|" + games[0].second)
            .putString("op_${net}_${KMode.FILTER.key}", "de|hysteria2").commit()
        assertEquals("de" to "hysteria2", s.shownPick())
        s.changeMode(KMode.GAME)
        assertEquals(games[0], s.shownPick())
        // but never one that has just been found silent while another answers: the automatic connection leaves it out too
        s.pings["${games[0].first}/${games[0].second}"] = -1L
        assertEquals("an old silence proves nothing", games[0], s.shownPick())
        s.measuredAt["${games[0].first}/${games[0].second}"] = MeasuredAt(android.os.SystemClock.elapsedRealtime(), net)
        assertEquals(games[1], s.shownPick())
    }

    /** the refresh button measures again however short ago the sheet did, and never twice at the same time */
    @Test
    fun a_forced_family_measurement_ignores_the_minute() {
        servers(1)
        s.account = s.account?.copy(configs = emptyList())
        s.measureFamily("amnezia")
        until("the first one ends") { s.familyJobs["amnezia"]?.isCompleted == true }
        val first = s.familyJobs["amnezia"]
        s.measureFamily("amnezia")
        assertTrue("less than a minute ago", s.familyJobs["amnezia"] === first)
        s.measureFamily("amnezia", force = true)
        val second = s.familyJobs["amnezia"]
        assertTrue("asked for by hand", second !== first)
        s.measureFamily("amnezia", force = true)
        assertTrue("one at a time", s.familyJobs["amnezia"] === second)
        assertNotNull(second)
    }
}
