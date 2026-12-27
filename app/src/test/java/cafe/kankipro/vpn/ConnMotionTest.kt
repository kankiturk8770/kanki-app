package cafe.kankipro.vpn

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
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

    /** ten milliseconds from connected to off: the first frame already says «disconnecting», with the server and the exit's IP still in their places */
    @Test
    fun a_connection_cut_at_once_ends_gently() {
        var ui by mutableStateOf(home(VState.ON))
        rule.setContent { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Box(Modifier.size(393.dp, 760.dp)) { HomeContent(ui, HomeActions()) } } }
        pass(1_000)
        said("آلمان 1 · Xray"); said("فرانکفورت · Reality"); said("IP شما"); said("لمس برای قطع")
        frame { ui = home(VState.OFF, MapPin(Geo(59.3, 18.1), "SE", true)) }
        assertEquals("the button and the card", 2, count("در حال قطع"))
        said("آلمان 1 · Xray"); said("IP شما"); said("سوئد 2 · Xray", 0); said("آماده", 0)
        pass(200)
        said("آلمان 1 · Xray"); said("IP شما"); said("آماده", 0)
        pass(100)
        said("آماده")
        pass(350)
        said("سوئد 2 · Xray"); said("استکهلم · CDN"); said("موقعیت شما"); said("آلمان 1 · Xray", 0); said("IP شما", 0); said("در حال قطع", 0)
    }

    /** the leaving and the coming words of a capsule begin at one edge: in neither language does the old one jump aside because the new one is wider */
    @Test
    fun the_words_of_a_capsule_fade_where_they_are() {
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
        assertEquals("ping, download and upload", 3, count("--"))
        frame { ui = home(VState.CONNECTING) }
        pass(30)
        frame { ui = home(VState.ON) }
        said("آلمان 1 · Xray", 0); said("IP شما", 0); said("74", 0)
        pass(270)
        said("74")
        assertEquals("no sample yet: nothing, not 0.0 KB/s", 2, count("--"))
        said("0.0", 0)
        frame { ui = home(VState.ON).copy(live = LiveUi(ping = { 74 }, rx = { 0 }, tx = { 7_500_000 })) }
        said("0.0"); said("7.5"); said("--", 0)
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
        // the pin does not hop from candidate to candidate meanwhile
        val searching = home(VState.CONNECTING, tr).copy(searching = true)
        assertEquals(listOf(de), searching.shownAs(UiConnState.Connecting, home(VState.OFF)).pins)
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
        val short = mapOf("VLESS XHTTP · Reality" to "Reality", "VLESS WS · CDN" to "CDN", "VLESS gRPC" to "gRPC", "Trojan XHTTP" to "XHTTP", "VLESS WS" to "WS", "VLESS" to "VLESS", "Trojan · CDN" to "CDN")
        for ((kind, label) in short) assertEquals(kind, label, XrayCfg.routeLabel(kind))
    }

    // ------------------------------------------------------------------ the map

    private val phone = Density(2.75f)

    private fun scene(size: IntSize, pins: List<MapPin>, user: Geo?, iso: String?, route: RouteMode, cover: Float = 0f, label: IntSize = IntSize(58, 44)) =
        mapScene(size, phone, cover, pins, user, iso, route, label)

    private fun placed(s: MapScene, size: IntSize, label: IntSize = IntSize(58, 44)): Pair<Offset, Rect> {
        val at = s.view.project(s.you!!, size.width.toFloat(), size.height.toFloat())
        return at to Rect(at + s.tag, Size(label.width.toFloat(), label.height.toFloat()))
    }

    /** «شما» never lies under the line, the dot's waves or outside the frame: near servers on every side, in Iran and in Turkey itself, on wide and on short maps */
    @Test
    fun the_users_name_stays_clear_of_the_route() {
        val around = listOf(Geo(41.0, 29.0), Geo(39.9, 32.9), Geo(25.2, 55.3), Geo(33.3, 44.4), Geo(38.4, 27.1), Geo(41.7, 44.8), Geo(50.1, 8.7), Geo(1.3, 103.8), Geo(40.7, -74.0))
        for (size in listOf(IntSize(990, 560), IntSize(1080, 700), IntSize(880, 420), IntSize(1100, 1000))) for ((user, iso) in listOf(iran to "IR", Geo(41.0, 28.9) to "TR", Geo(38.4, 27.2) to "TR", Geo(25.3, 60.6) to "IR"))
            for (geo in around) for (route in listOf(RouteMode.LIVE, RouteMode.PENDING)) {
                val at = "$size $user $geo $route"
                val s = scene(size, listOf(MapPin(geo, "XX", true)), user, iso, route)
                val (you, tag) = placed(s, size)
                assertTrue("$at inside: $tag", tag.left >= 0f && tag.top >= 0f && tag.right <= size.width && tag.bottom <= size.height)
                val near = Offset(you.x.coerceIn(tag.left, tag.right), you.y.coerceIn(tag.top, tag.bottom))
                assertTrue("$at clear of the waves", (near - you).getDistance() >= YOU_WAVE * phone.density)
                val end = s.view.project(geo, size.width.toFloat(), size.height.toFloat())
                val c = arcControl(you, end, 40 * phone.density, size.height * .08f)
                for (i in 0..100) {
                    val t = i / 100f
                    val p = you * ((1 - t) * (1 - t)) + c * (2 * t * (1 - t)) + end * (t * t)
                    assertFalse("$at: the line at $t runs over the name", tag.contains(p))
                }
            }
    }

    /** a user anywhere in Iran, known by place or only by country, has the dot and the name well inside the map, connected or not */
    @Test
    fun a_user_in_iran_is_never_at_the_edge() {
        val corners = listOf(Geo(39.7, 44.5), Geo(25.1, 61.4), Geo(36.5, 61.1), Geo(30.3, 48.3), Geo(27.2, 56.3), Geo(38.1, 46.3), iran, null)
        for (size in listOf(IntSize(990, 560), IntSize(1080, 420), IntSize(720, 900), IntSize(1700, 500))) for (user in corners) for (iso in listOf("IR", null)) for (pin in listOf(de, tr, null)) for (route in RouteMode.entries) {
            if (user == null && iso == null) continue
            val at = "$size $user $iso ${pin?.iso} $route"
            val s = scene(size, listOfNotNull(pin), user, iso, route)
            val (you, tag) = placed(s, size)
            assertTrue("$at: $you", you.x in size.width * .08f..size.width * .92f && you.y in size.height * .08f..size.height * .92f)
            assertTrue("$at: $tag", tag.left >= 0f && tag.top >= 0f && tag.right <= size.width && tag.bottom <= size.height)
        }
        assertTrue("others are framed as before", safePoints(Geo(41.0, 28.9), "TR").isEmpty() && safePoints(null, null).isEmpty())
    }

    /** the exit's exact place comes about a second after the tunnel: the line goes with the pin and is not drawn again; every light of a new line starts from zero */
    @Test
    fun the_lights_start_at_the_user_every_time() {
        var live by mutableStateOf(true)
        var pin by mutableStateOf(de)
        lateinit var m: RouteMotion
        var sec: () -> Float? = { null }
        rule.setContent { m = rememberRoute(live, pin); sec = m.seconds() }
        rule.waitForIdle()
        pass(200)
        assertTrue("on its way: ${m.trace}", m.trace > 0f && m.trace < 1f)
        assertNull("no light before the line is whole", sec())
        pass(300)
        assertEquals(1f, m.trace, 0f)
        assertTrue("from the user, not from halfway: ${sec()}", sec()!! < .1f)
        pass(800)
        val gen = m.gen
        val before = sec()!!
        frame { pin = de.copy(geo = Geo(52.5, 13.4)) }
        assertEquals("the same line", gen, m.gen)
        assertEquals(Geo(52.5, 13.4), m.to!!.geo)
        assertEquals("drawn whole, its lights go on", 1f, m.trace, 0f)
        assertTrue(sec()!! >= before)
        // down, and up again before the old line is gone: nothing of its lights is left
        frame { live = false }
        pass(100)
        assertTrue("fading: ${m.alpha}", m.alpha > 0f && m.alpha < 1f)
        assertEquals("line and lights together", 1f, m.trace, 0f)
        frame { live = true }
        var shown = 0
        repeat(80) {
            rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
            val s = sec()
            if (m.gen == gen) assertTrue("the old one only fades", m.alpha < 1f && m.trace == 1f)
            else if (s != null) { shown++; assertEquals(1f, m.trace, 0f); assertTrue("light $s after $shown frames", s <= shown * .017f + .001f) }
        }
        assertTrue(shown > 10)
        frame { live = false }
        pass(270)
        assertEquals(listOf(0f, 0f), listOf(m.alpha, m.trace))
        assertNull(sec())
    }

    /** another country: the old pin fades where it stood and the new one appears where it belongs, never anywhere between; leaving a connection moves the camera even when the pin and the notice change with it */
    @Test
    fun a_pin_never_travels_between_two_countries() {
        val size = IntSize(990, 560)
        var next by mutableStateOf(scene(size, listOf(de), iran, "IR", RouteMode.LIVE))
        lateinit var stage: MapStage
        rule.setContent {
            stage = remember { MapStage(next, size) }
            LaunchedEffect(next) { stage.go(next, size, settled = false) }
        }
        rule.waitForIdle()
        val near = stage.view
        frame { next = scene(size, listOf(tr), iran, "IR", RouteMode.NONE, cover = 120f) }
        var middle = 0
        repeat(30) {
            assertEquals(tr.geo, stage.pinGeo)
            if (stage.goneSeen > 0f) assertEquals(de.geo, stage.gone!!.geo)
            assertEquals("one goes as the other comes", 1f, stage.goneSeen + stage.pinSeen, .001f)
            if (stage.t > 0f && stage.t < 1f) middle++
            if (it == 0) assertTrue("no jump in the first frame", stage.t < .2f && stage.view.lerp(near, 0f) != next.view)
            if (it == 14) assertEquals("the pin is there after 200 ms", 1f, stage.pinSeen, 0f)
            rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
        }
        assertTrue("the whole way is drawn: $middle frames", middle >= 18)
        assertEquals("back within 350 ms", next.view, stage.view)
        // the same country, a better place: that one glides
        val moved = tr.copy(geo = Geo(39.9, 32.9))
        frame { next = scene(size, listOf(moved), iran, "IR", RouteMode.NONE) }
        pass(150)
        assertTrue("between the two: ${stage.pinGeo}", stage.pinGeo!!.lon > tr.geo.lon && stage.pinGeo!!.lon < moved.geo.lon)
        assertEquals(1f, stage.pinSeen, 0f)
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
        assertEquals("بهترین مسیر کل · ترکیه 1 · Amnezia", bestLine(w, fams, "xray"))
        assertEquals("بهترین مسیر کل · ترکیه 1", bestLine(w, fams, "amnezia"))
        assertEquals("انتخاب خودکار بهترین راه", bestLine(null, fams, "xray"))
        LangState.lang = "en"
        assertEquals("Best route overall · ترکیه 2", bestLine(x, fams, "xray"))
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

    /** a long code keeps out of the card mark and the clear button at every font size */
    @Test
    fun a_long_code_stays_between_its_two_icons() {
        var font by mutableStateOf(1f)
        var wide by mutableStateOf(320)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, font), LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.size(wide.dp, 800.dp)) { LoginContent(TextFieldState("kanki-1-102938475610293847"), null, false, LoginActions()) }
            }
        }
        for (f in listOf(1f, 1.3f, 2f)) for (w in listOf(320, 393)) {
            change { font = f; wide = w }
            val code = rule.onNodeWithTag("code", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val clear = rule.onNodeWithContentDescription("پاک کردن").fetchSemanticsNode().boundsInRoot
            assertTrue("$f $w: $code $clear", code.left - clear.right >= 8f)
            // the mark's column is as wide as the button's: the text is as far from it
            assertEquals("$f $w", w / 2f, code.center.x, 1f)
        }
    }
}
