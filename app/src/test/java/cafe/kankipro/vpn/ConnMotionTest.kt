package cafe.kankipro.vpn

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 1.57.2: the one display state of the home screen, how it moves between two states, the map's route and pins, and what lies under the splash */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w600dp-h900dp-mdpi")
class ConnMotionTest {
    init { useSoftKeys() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun up() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear(); rule.mainClock.autoAdvance = false }

    @After fun down() { LangState.lang = "fa"; Guide.targets.clear() }

    private fun pass(ms: Long) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    /** changes the state and lets exactly the frame that shows it be drawn */
    private fun frame(block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle(); rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }

    private fun count(t: String) = rule.onAllNodes(hasText(t)).fetchSemanticsNodes().size
    private fun said(t: String, times: Int = 1) = assertEquals(t, times, count(t))

    private val iran = Geo(35.7, 51.4)
    private val de = MapPin(Geo(50.1, 8.7), "DE", true)
    private val tr = MapPin(Geo(41.0, 29.0), "TR", true)

    private fun home(state: VState, pin: MapPin = de) = HomeUi(
        vstate = state, hasAccount = true, loading = false, mode = KMode.FILTER, live = LiveUi(ping = { 74 }, elapsedSec = { 12 }), alert = null, countries = emptyList(),
        pins = listOf(pin), userGeo = iran, userIso = "IR", exitIso = "DE".takeIf { state == VState.ON }, sheetOpen = false,
        server = ServerChipUi("🇩🇪", "آلمان 1", "فرانکفورت", "xray", false, "Reality").takeIf { state == VState.ON },
        cardProto = "xray", cardName = "سوئد 2", cardCity = "استکهلم", cardRoute = "CDN",
    )

    // ------------------------------------------------------------------ the state itself

    /** a start and an end are shown at once; only leaving «connecting» and «disconnecting» waits for their least time, and an end nobody saw still passes through its own state */
    @Test
    fun the_shown_state_never_skips_and_never_waits_longer_than_it_must() {
        val (off, con, on, dis) = listOf(UiConnState.Disconnected, UiConnState.Connecting, UiConnState.Connected, UiConnState.Disconnecting)
        for (s in UiConnState.entries) for (ripe in listOf(false, true)) {
            assertEquals(con, nextConn(s, ripe, VState.CONNECTING))
            assertEquals(dis, nextConn(s, ripe, VState.DISCONNECTING))
            assertEquals("$s $ripe", if (s == con && !ripe) con else on, nextConn(s, ripe, VState.ON))
            assertEquals("$s $ripe", if (s == on || s == dis && !ripe) dis else off, nextConn(s, ripe, VState.OFF))
        }
        assertEquals(listOf(0L, 300L, 0L, 280L), UiConnState.entries.map { it.leastMs })
    }

    @Test
    fun a_quick_connection_still_breathes_and_a_slow_one_is_not_held() {
        var real by mutableStateOf(VState.OFF)
        val seen = mutableListOf<UiConnState>()
        rule.setContent { val now = rememberUiConn(real); if (seen.lastOrNull() != now) seen.add(now) }
        pass(100)
        frame { real = VState.CONNECTING }
        assertEquals(UiConnState.Connecting, seen.last())
        pass(40)
        frame { real = VState.ON }
        assertEquals("40 ms is no breath", UiConnState.Connecting, seen.last())
        pass(200)
        assertEquals(UiConnState.Connecting, seen.last())
        pass(80)
        assertEquals("300 ms, not more", UiConnState.Connected, seen.last())
        // the second time it took longer by itself: nothing is added
        frame { real = VState.CONNECTING }
        pass(400)
        frame { real = VState.ON }
        assertEquals(UiConnState.Connected, seen.last())
        val (off, con, on) = listOf(UiConnState.Disconnected, UiConnState.Connecting, UiConnState.Connected)
        assertEquals(listOf(off, con, on, con, on), seen)
    }

    /** ten milliseconds from connected to off: the first frame already says «disconnecting», on the chip over the map too, with the server still in its place */
    @Test
    fun a_connection_cut_at_once_ends_gently() {
        var ui by mutableStateOf(home(VState.ON))
        rule.setContent { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Box(Modifier.size(393.dp, 760.dp)) { HomeContent(ui, HomeActions()) } } }
        pass(1_000)
        said("آلمان 1 · Xray"); said("فرانکفورت · Reality"); said("IP شما"); said("لمس برای قطع")
        frame { ui = home(VState.OFF, MapPin(Geo(59.3, 18.1), "SE", true)) }
        assertEquals("the button and the card", 2, count("در حال قطع"))
        said("آلمان 1 · Xray"); said("موقعیت شما"); said("سوئد 2 · Xray", 0); said("آماده", 0)
        pass(200)
        said("آلمان 1 · Xray"); said("موقعیت شما"); said("IP شما", 0); said("آماده", 0)
        pass(100)
        said("آماده")
        pass(350)
        said("سوئد 2 · Xray"); said("استکهلم · CDN"); said("موقعیت شما"); said("آلمان 1 · Xray", 0); said("IP شما", 0); said("در حال قطع", 0)
    }

    /** the leaving and the coming words of a capsule begin at one edge: in neither language does the old one jump aside because the new one is wider */
    @Test
    fun the_words_of_a_capsule_change_where_they_are() {
        var real by mutableStateOf(VState.ON)
        var rtl by mutableStateOf(true)
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) { Box(Modifier.size(360.dp, 700.dp)) { HomeContent(home(real), HomeActions()) } }
        }
        for (fa in listOf(true, false)) {
            rule.runOnUiThread { rtl = fa; LangState.lang = if (fa) "fa" else "en"; real = VState.ON }
            pass(1_500)
            // the button says the state too, higher up: the card's own words are the lowest
            fun edge(t: String) = rule.onAllNodes(hasText(tr(t)), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.maxBy { it.top }.let { if (fa) it.right else it.left }
            frame { real = VState.OFF }
            pass(20)
            assertEquals("$fa: the card", edge(UiConnState.Connected.pill), edge(UiConnState.Disconnecting.pill), 1f)
            pass(1_500)
            frame { real = VState.CONNECTING }
            pass(400)
            frame { real = VState.ON }
            pass(20)
            assertEquals("$fa: the chip", edge("موقعیت شما"), edge("IP شما"), 1f)
            pass(1_500)
        }
    }

    /** the biggest font on the narrowest phone: the running time gets smaller as one, no digit of it is cut */
    @Test
    fun the_running_time_is_whole_in_a_big_font() {
        var font by mutableStateOf(1f)
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalDensity provides Density(LocalDensity.current.density, font)) {
                Box(Modifier.size(320.dp, 600.dp)) { HomeContent(home(VState.ON).copy(live = LiveUi(elapsedSec = { 45_296 })), HomeActions()) }
            }
        }
        for (f in listOf(1f, 1.3f, 2f)) {
            rule.runOnUiThread { font = f }
            pass(1_500)
            val orb = Guide.targets.getValue("connect")
            val parts = listOf("12", "34", "56").map { rule.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
            for (p in parts) assertEquals("$f: every pair of digits has the same room", parts[0].width, p.width, 1f)
            assertEquals("$f: centred", orb.center.x, parts[1].center.x, 1f)
            assertTrue("$f: inside the dome", parts.all { (it.centerRight - orb.center).getDistance() < orb.width / 2 * DOME && (it.centerLeft - orb.center).getDistance() < orb.width / 2 * DOME })
        }
    }

    /** the tunnel is up before the breath ends: no server, no exit IP and no live number shows up a frame before the button says connected */
    @Test
    fun nothing_is_lit_before_the_connection_is_shown() {
        var ui by mutableStateOf(home(VState.OFF))
        rule.setContent { Box(Modifier.size(393.dp, 760.dp)) { HomeContent(ui, HomeActions()) } }
        pass(1_000)
        said("--- ms"); said("-- KB/s", 2)
        frame { ui = home(VState.CONNECTING) }
        pass(30)
        frame { ui = home(VState.ON) }
        said("آلمان 1 · Xray", 0); said("IP شما", 0); said("74 ms", 0)
        pass(400)
        said("74 ms")
        assertEquals("no sample yet: nothing, not 0.0 KB/s", 2, count("-- KB/s"))
        said("0.0 KB/s", 0)
        frame { ui = home(VState.ON).copy(live = LiveUi(ping = { 74 }, rx = { 0 }, tx = { 7_500_000 })) }
        pass(200)
        said("0.0 KB/s"); said("7.5 MB/s"); said("-- KB/s", 0)
    }

    /** automatic, still looking: the card names no server and keeps its height, then the one that was found */
    @Test
    fun the_card_waits_for_the_fastest_server() {
        var ui by mutableStateOf(home(VState.OFF))
        rule.setContent { Box(Modifier.size(393.dp, 760.dp)) { HomeContent(ui, HomeActions()) } }
        pass(1_000)
        val card = Guide.targets.getValue("server_card")
        change { ui = home(VState.CONNECTING, tr).copy(searching = true) }
        said("یافتن سریع‌ترین سرور…"); said("سوئد 2 · Xray", 0)
        assertEquals(card, Guide.targets.getValue("server_card"))
        change { ui = home(VState.CONNECTING, tr).copy(cardName = "ترکیه 1") }
        said("ترکیه 1 · Xray"); said("یافتن سریع‌ترین سرور…", 0)
        assertEquals(card, Guide.targets.getValue("server_card"))
        // no flag hops from candidate to candidate meanwhile: none is there until the server is known
        val searching = home(VState.CONNECTING, tr).copy(searching = true)
        assertEquals(listOf(tr.copy(selected = false)), searching.shownAs(UiConnState.Connecting, home(VState.OFF)).pins)
        assertEquals(listOf(tr), searching.copy(searching = false).shownAs(UiConnState.Connecting, home(VState.OFF)).pins)
    }

    private fun change(block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle(); pass(600) }

    /** the rings slow down from 210 to 9 degrees a second and stop, and no frame turns them further than the fastest speed would: no jump of the angle */
    @Test
    fun the_rings_change_speed_without_a_jump() {
        val s = OrbSpin()
        val dt = 1 / 60f
        fun turned(on: Float, connecting: Float, game: Float): Float {
            val was = s.ring
            s.step(dt, on, connecting, game)
            return (s.ring - was + 360f) % 360f
        }
        repeat(1_000) { assertEquals(210f * dt, turned(0f, 1f, 0f), .01f) }
        var last = 210f * dt
        for (i in 0..27) {
            val k = i / 27f
            val step = turned(k, 1f - k, 0f)
            assertTrue("frame $i: $step after $last", step <= last + .01f && step > 0f)
            last = step
        }
        assertEquals(9f * dt, last, .01f)
        assertEquals(70f * dt, turned(1f, 0f, 1f), .01f)
        assertEquals("off: nothing turns", 0f, turned(0f, 0f, 0f), 0f)
    }

    @Test
    fun the_way_of_a_link_has_one_short_name() {
        val short = mapOf("XHTTP · Reality" to "Reality", "XHTTP" to "XHTTP", "VLESS WS · CDN" to "CDN", "VLESS gRPC" to "gRPC", "Trojan XHTTP" to "XHTTP", "VLESS WS" to "WS", "VLESS" to "VLESS", "Trojan · CDN" to "CDN")
        for ((kind, label) in short) assertEquals(kind, label, XrayCfg.routeLabel(kind))
    }

    // ------------------------------------------------------------------ splash, header, sheets, subscription, login

    /** the screen under the splash is there from the first frame, holds its heavy work and its animations, and is never missing for a frame */
    @Test
    fun the_screen_is_ready_under_the_splash() {
        var splash by mutableStateOf(true)
        var built = 0
        lateinit var settled: () -> Boolean
        var shown = true
        rule.setContent {
            Curtain(splash, cover = { T("splash") }) { StageFade("home") { LaunchedEffect(Unit) { built++ }; settled = LocalSettled.current; shown = LocalShown.current; T("home") } }
        }
        pass(500)
        assertEquals(1, built)
        assertEquals(listOf(false, false), listOf(settled(), shown))
        said("splash"); said("home", 0) // not read out from behind the splash
        frame { splash = false }
        assertTrue("alive as it appears", shown)
        assertFalse("but still in motion", settled())
        said("home"); said("splash")
        pass(300)
        assertTrue(settled())
        said("home"); said("splash", 0)
        assertEquals("built once", 1, built)
    }

    /** the app left the screen (another app, the screen off): not one frame is asked for, and back again everything goes on from where it stood */
    @Test
    fun nothing_moves_while_the_app_is_out_of_sight() {
        lateinit var clock: State<Float>
        var shown = false
        rule.setContent { Curtain(false, cover = {}) { shown = LocalShown.current; clock = motionTime() } }
        fun moved(): Boolean { val at = clock.value; pass(500); return clock.value != at }
        pass(300)
        assertTrue(shown && moved())
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        pass(100)
        assertTrue("behind a dialog of the system it is still seen", shown && moved())
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        pass(100)
        assertFalse(shown || moved())
        val stood = clock.value
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        pass(100)
        assertTrue(shown && moved())
        assertTrue("from where it stood", clock.value in stood..stood + 1f)
    }

    /** the two header buttons belong to the home tab; elsewhere they are gone for the finger and for the screen reader */
    @Test
    fun the_header_buttons_are_only_at_home() {
        var tab by mutableStateOf(KTab.HOME)
        var hits = 0
        rule.setContent { MainFrame(tab, {}, onRobot = { hits++ }, onStore = { hits++ }) { } }
        pass(400)
        for (t in listOf("تمدید و خرید", "راهنمای برنامه")) rule.onNodeWithContentDescription(t).performClick()
        pass(300)
        assertEquals(2, hits)
        val places = listOf("store", "robot").map { Guide.targets.getValue(it) }
        for (t in listOf(KTab.SUB, KTab.SETTINGS)) {
            change { tab = t }
            for (d in listOf("تمدید و خرید", "راهنمای برنامه")) rule.onNodeWithContentDescription(d).assertDoesNotExist()
        }
        change { tab = KTab.HOME }
        assertEquals("where they were", places, listOf("store", "robot").map { Guide.targets.getValue(it) })
    }

    /** the automatic row says whose ping it shows, and names the protocol when it is not the list below it */
    @Test
    fun the_automatic_row_names_its_server() {
        val x = SheetServer("a", "xray", "🇹🇷", "ترکیه", "VLESS", 90, no = 2)
        val w = SheetServer("b", "amneziawg", "🇹🇷", "ترکیه", "Amnezia", 41, "tunnel", no = 1)
        val dead = SheetServer("c", "xray", "🇩🇪", "آلمان", "VLESS", -1, no = 1)
        val fams = listOf(GameFamilyUi("xray", "Xray", listOf(x, dead)), GameFamilyUi("amnezia", "Amnezia", listOf(w)))
        val pool = fams.flatMap { it.servers }
        assertEquals(listOf(w, x, w), listOf("all", "direct", "tunnel").map { bestServer(pool, it) })
        assertNull(bestServer(listOf(dead), "all"))
        assertEquals("بهترین مسیر کل: ترکیه 1 · Amnezia", bestLine(w, fams))
        assertEquals("انتخاب خودکار بهترین راه", bestLine(null, fams))
        LangState.lang = "en"
        assertEquals("Best route overall: ترکیه 2 · Xray", bestLine(x, fams))
    }

    /** a healthy server says nothing but its kind; only the live one, the one being tried, the dead one and the one not measured yet have a word */
    @Test
    fun a_server_row_speaks_only_when_there_is_something_to_say() {
        val words = listOf("متصل", "در حال اتصال", "آفلاین", "در حال سنجش…", "پایدار", "آماده اتصال")
        val base = SheetServer("a", "xray", "🇩🇪", "آلمان", "VLESS · Reality", 60)
        val q = Modes.GameQ(0, 5, 60.0, 5)
        val rows = listOf(
            base to null, base.copy(link = ServerLink.CONNECTED) to "متصل", base.copy(link = ServerLink.CONNECTED, ping = -1) to "متصل", base.copy(link = ServerLink.CONNECTING, ping = null) to "در حال اتصال",
            base.copy(ping = -1) to "آفلاین", base.copy(ping = null) to "در حال سنجش…", base.copy(q = q) to null,
        )
        var row by mutableStateOf(base)
        var gaming by mutableStateOf(false)
        rule.setContent { ServerCard(row, false, true, gaming) {} }
        for ((sv, word) in rows) {
            change { row = sv }
            said("VLESS · Reality")
            assertEquals("$sv", listOfNotNull(word), words.filter { count(it) > 0 })
        }
        change { row = base.copy(q = q); gaming = true }
        assertEquals("gaming keeps its real quality", listOf("پایدار"), words.filter { count(it) > 0 })
    }

    /** a copied code is ticked for about a second, a code that is not there is not */
    @Test
    fun a_copied_code_is_ticked() {
        var there = false
        rule.setContent { SubscriptionContent(null, false, SubTabActions(copyCode = { there })) }
        pass(300)
        fun ticked() = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("copied"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        rule.onNodeWithText("کپی کد اشتراک").performClick()
        pass(300)
        assertFalse(ticked())
        there = true
        rule.onNodeWithText("کپی کد اشتراک").performClick()
        pass(400)
        assertTrue(ticked())
        pass(1_400)
        assertFalse(ticked())
        said("اتصال‌های فعال")
    }
}
