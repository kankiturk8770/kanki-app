package cafe.kankipro.vpn

import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 1.56: the room between the parts of the home screen, the colours of the themes, the map and the panels, measured on the real composables */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w600dp-h900dp-mdpi")
class HomeLookTest {
    init { useSoftKeys() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var en by mutableStateOf(false)

    @Before fun up() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear(); rule.mainClock.autoAdvance = false }

    @After fun down() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear() }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent { CompositionLocalProvider(LocalLayoutDirection provides if (en) LayoutDirection.Ltr else LayoutDirection.Rtl, content = content) }
        settle()
    }

    private fun settle(ms: Long = 1_500) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    private fun change(ms: Long = 1_500, block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle(); settle(ms) }

    /** the content drawn as it is now; [wide] pixels in a row */
    private val content get() = rule.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
    private val wide get() = content.width
    private fun pixels(): IntArray {
        val b = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { content.draw(android.graphics.Canvas(b)) }
        return IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    }

    private fun home(state: VState, mode: KMode, pins: List<MapPin> = emptyList(), countries: List<Country>? = null) = HomeUi(
        vstate = state, hasAccount = true, loading = false, mode = mode, live = LiveUi(ping = { 74 }, elapsedSec = { 40_088 }),
        alert = null, countries = countries, pins = pins, userGeo = null, userIso = null, sheetOpen = false,
    )

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** the farthest ring of Connect and the two modes beside it: 16 dp or more between them, on every phone, in both languages and in every state */
    @Test
    fun nothing_beside_connect_comes_near_its_rings() {
        var width by mutableStateOf(360)
        var ui by mutableStateOf(home(VState.OFF, KMode.GAME))
        show { Box(Modifier.size(width.dp, 700.dp)) { HomeContent(ui, HomeActions()) } }
        val dp = rule.density.density
        for (w in listOf(320, 360, 393, 411, 600)) for (english in listOf(false, true)) for (mode in KMode.entries) for (state in VState.entries) {
            change(700) { width = w; en = english; LangState.lang = if (english) "en" else "fa"; ui = home(state, mode) }
            val at = "$w $english $mode $state"
            val orb = Guide.targets.getValue("connect")
            val reach = orb.width / 2 * RING_REACH + 0.5f
            for (m in listOf("mode_game", "mode_filter")) {
                val circle = Guide.targets.getValue(m)
                val label = bounds("label_$m")
                for (r in listOf(circle, label)) {
                    val gap = if (r.center.x < orb.center.x) orb.center.x - reach - r.right else r.left - orb.center.x - reach
                    assertTrue("$at: $m is $gap px from the rings", gap >= 16 * dp)
                    assertTrue("$at: $m inside the screen", r.left >= 0f && r.right <= w * dp)
                }
                // the target begins at the circle's own top
                val icon = (orb.width / dp * .3f).coerceIn(48f, 56f) * dp
                assertTrue("$at: the label under the circle", label.top - (circle.top + icon) >= 8 * dp)
            }
        }
    }

    /** the running time and «tap to disconnect» lie inside the dome, clear of its lit edge */
    @Test
    fun the_words_of_a_live_connection_stay_inside_the_dome() {
        var width by mutableStateOf(360)
        show { Box(Modifier.size(width.dp, 700.dp)) { HomeContent(home(VState.ON, KMode.GAME), HomeActions()) } }
        for (w in listOf(320, 360, 411, 600)) for (english in listOf(false, true)) {
            change { width = w; en = english; LangState.lang = if (english) "en" else "fa" }
            val orb = Guide.targets.getValue("connect")
            val dome = orb.width / 2 * DOME
            val words = listOf("11", if (english) "Tap to disconnect" else "لمس برای قطع").map { rule.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
            assertTrue("the time first", words[0].bottom <= words[1].top + 1f)
            assertEquals("centred", orb.center.x, words[1].center.x, 1f)
            // the box of a line is taller than its letters: the middle of the line's side is what the edge of the dome could touch
            for (b in words) for (p in listOf(b.centerLeft, b.centerRight)) assertTrue("$w $english: $p", (p - orb.center).getDistance() <= dome - 4f)
        }
    }

    /** the red and the golden theme hold no blue or green light anywhere: not in the base, the glass, the rings or the grey words */
    @Test
    fun no_cold_colour_reaches_the_warm_themes() {
        for (p in Themes) {
            for (c in listOf(p.ink, p.bgTop, p.bgMid, p.bgBottom)) assertTrue("${p.id} is nearly black: $c", maxOf(c.red, c.green, c.blue) <= .10f)
            assertTrue("${p.id}: white is white: ${p.text}", maxOf(p.text.red, p.text.green, p.text.blue) - minOf(p.text.red, p.text.green, p.text.blue) <= .02f)
            // the small words are no dead grey: they carry a little of their own theme, and stay readable
            val tint = maxOf(p.sub.red, p.sub.green, p.sub.blue) - minOf(p.sub.red, p.sub.green, p.sub.blue)
            assertTrue("${p.id}: ${p.sub}", tint in .03f..(.14f) && (p.id !in listOf("vulcan", "malt") || p.sub.red > p.sub.blue + .03f))
        }
        var ui by mutableStateOf(home(VState.OFF, KMode.FILTER))
        show { KankiBackground { MainFrame(KTab.HOME, {}, {}) { if (it == KTab.HOME) HomeContent(ui, HomeActions()) } } }
        for (theme in listOf("vulcan", "malt")) for (state in listOf(VState.OFF, VState.CONNECTING)) {
            change { ThemeState.snap(theme); ui = home(state, KMode.FILTER) }
            assertEquals("$theme $state: pixels bluer or greener than red", 0, pixels().count(::cold))
        }
        // the live lights of the button and of both modes, on their way and at rest (the rest of a live screen has a flag and a green ping)
        for (theme in listOf("vulcan", "malt")) for (mode in KMode.entries) for (state in listOf(VState.CONNECTING, VState.ON, VState.DISCONNECTING)) for (ms in listOf(200L, 900L)) {
            change(ms) { ThemeState.snap(theme); ui = home(state, mode) }
            val orb = Guide.targets.getValue("connect")
            val row = pixels().copyOfRange(wide * orb.top.toInt(), wide * orb.bottom.toInt())
            assertEquals("$theme $mode $state after $ms ms", 0, row.count(::cold))
        }
    }

    private fun cold(p: Int) = maxOf(p shr 8 and 255, p and 255) > (p shr 16 and 255) + 5

    /** the frames of [ms] in which something asked to be drawn again (a layer asks once until it is drawn, so each frame is drawn here) */
    private fun redraws(ms: Long): Int {
        var n = 0
        val count = android.view.ViewTreeObserver.OnPreDrawListener { n++; true }
        rule.runOnUiThread { content.viewTreeObserver.addOnPreDrawListener(count) }
        repeat((ms / 16).toInt()) {
            rule.mainClock.advanceTimeByFrame()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16))
            pixels()
        }
        rule.runOnUiThread { content.viewTreeObserver.removeOnPreDrawListener(count) }
        return n
    }

    /** the button and the two modes stand still while nothing is connected: a phone that waits on this screen spends nothing on them */
    @Test
    fun nothing_is_drawn_again_while_it_is_off() {
        var ui by mutableStateOf(home(VState.OFF, KMode.GAME))
        val slot = @Composable { m: KMode ->
            ModeSlot(m, ui.mode == m, true, 52.dp, false, "m_$m", {}, {}, live = ui.vstate == VState.ON, connecting = ui.vstate == VState.CONNECTING)
        }
        show { Column(Modifier.background(Color.Black)) { OrbButton(ui, true, 200.dp) {}; KMode.entries.forEach { slot(it) } } }
        fun rest() = settle(1_500)
        rest()
        assertEquals("off", 0, redraws(800))
        for (mode in KMode.entries) {
            for (state in listOf(VState.CONNECTING, VState.ON)) {
                change { ui = home(state, mode) }
                val first = pixels()
                val n = redraws(800)
                assertTrue("$mode $state lives: $n", n > 20)
                assertFalse("$mode $state moves", first.contentEquals(pixels()))
            }
            change { ui = home(VState.OFF, mode) }
            rest()
            assertEquals("off again after $mode", 0, redraws(800))
        }
    }

    /** whatever the state, and halfway between two of them, the button never lights a pixel outside its farthest ring, nor a mode outside its glow */
    @Test
    fun the_lights_stay_inside_their_own_rings() {
        var ui by mutableStateOf(home(VState.OFF, KMode.GAME))
        show {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                Box(Modifier.size(300.dp), contentAlignment = Alignment.Center) { OrbButton(ui, true, 200.dp) {} }
                Box(Modifier.size(100.dp, 112.dp)) { ModeSlot(KMode.GAME, ui.mode == KMode.GAME, true, 52.dp, false, "m", {}, {}, live = ui.vstate == VState.ON, connecting = ui.vstate == VState.CONNECTING) }
            }
        }
        fun outside(at: String) {
            val p = pixels()
            val left = wide - 300 // right to left
            for (y in 0 until 300) for (x in 0 until 300) if (p[y * wide + left + x] != p[299 * wide + left]) {
                assertTrue("$at: $x,$y", Offset(x + .5f - 150f, y + .5f - 150f).getDistance() <= 100 * RING_REACH + 1f)
            }
            val slot = wide - 100
            // the circle's middle is the slot's; its name begins 10 dp under it
            for (y in 300 until 356 + 26 + 10) for (x in 0 until 100) if (p[y * wide + slot + x] != p[300 * wide + slot]) {
                assertTrue("$at: mode $x,$y", Offset(x + .5f - 50f, y + .5f - 356f).getDistance() <= 26 + 6 + 5 + 1f)
            }
        }
        outside("off")
        for (mode in KMode.entries) for (state in listOf(VState.CONNECTING, VState.ON, VState.DISCONNECTING, VState.OFF)) for (ms in listOf(90L, 180L, 900L)) {
            change(ms) { ui = home(state, mode) }
            outside("$mode $state $ms")
        }
    }

    /** a touch presses the button straight in, the same on every side, and lets it out again: it never moves sideways towards a mode */
    @Test
    fun a_touch_presses_the_button_in_and_never_moves_it_aside() {
        var taps = 0
        show { Box(Modifier.size(300.dp).background(Color.Black).testTag("room"), contentAlignment = Alignment.Center) { OrbButton(home(VState.OFF, KMode.GAME), true, 200.dp) { taps++ } } }
        val left = wide - 300
        /** the first and the last lit pixel of the row through its middle */
        fun edges(): Pair<Int, Int> { val p = pixels(); val lit = (0 until 300).filter { p[150 * wide + left + it] != p[299 * wide + left] }; return lit.first() to lit.last() }
        val rest = edges()
        assertEquals("centred", 299, rest.first + rest.second)
        rule.onNodeWithTag("room").performTouchInput { down(center) }
        settle(900)
        val pressed = edges()
        assertTrue("$rest -> $pressed", pressed.first - rest.first in 2..5)
        assertEquals("the same on both sides", 299f, (pressed.first + pressed.second).toFloat(), 1f)
        rule.onNodeWithTag("room").performTouchInput { up() }
        settle(1_500)
        assertEquals(1, taps)
        assertEquals("out again", rest, edges())
        // even a quick tap is seen, and no moment of it is wider or beside the middle
        rule.onNodeWithTag("room").performTouchInput { down(center); up() }
        val seen = (0 until 60).map { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); edges() }
        assertTrue("$seen", seen.any { it.first > rest.first })
        for (e in seen) assertEquals("$e", 299f, (e.first + e.second).toFloat(), 1f)
    }

    /** connecting lights the chosen mode without moving it: its circle and its name keep their places through every state */
    @Test
    fun a_mode_that_comes_alive_keeps_its_place() {
        var ui by mutableStateOf(home(VState.OFF, KMode.GAME))
        show { Box(Modifier.size(360.dp, 700.dp)) { HomeContent(ui, HomeActions()) } }
        fun places() = listOf("mode_game", "mode_filter").flatMap { listOf(Guide.targets.getValue(it), bounds("label_$it")) } + Guide.targets.getValue("connect")
        for (english in listOf(false, true)) {
            change { en = english; LangState.lang = if (english) "en" else "fa"; ui = home(VState.OFF, KMode.GAME) }
            val before = places()
            for (state in listOf(VState.CONNECTING, VState.ON, VState.DISCONNECTING, VState.OFF)) for (ms in listOf(100L, 1_000L)) {
                change(ms) { ui = home(state, KMode.GAME) }
                assertEquals("$english $state $ms", before, places())
            }
        }
    }

    /** the card under the button says which mode the live tunnel has, one name for one protocol and one short second line, connected or not */
    @Test
    fun the_card_names_the_mode_and_the_protocol_of_the_tunnel() {
        fun on(mode: KMode, city: String?, proto: String = "amneziawg", tunnel: Boolean? = true) = home(VState.ON, mode).copy(server = ServerChipUi("🇳🇱", "Netherlands", city, proto, tunnel))
        var ui by mutableStateOf(on(KMode.GAME, "آمستردام"))
        show { Box(Modifier.size(393.dp, 760.dp)) { HomeContent(ui, HomeActions()) } }
        fun said(t: String) = assertEquals(t, 1, rule.onAllNodesWithTextCount(t))
        said("گیمینگ · آمستردام")
        said("Netherlands · Amnezia")
        change { ui = on(KMode.FILTER, "آمستردام") }
        said("آمستردام")
        change { ui = on(KMode.FILTER, null) }
        assertEquals("no city, no way: the mode's own name and the card's", 2, rule.onAllNodesWithTextCount("ضد فیلتر"))
        change { ui = on(KMode.FILTER, "استکهلم", "xray").let { it.copy(server = it.server?.copy(route = "Reality")) } }
        said("استکهلم · Reality")
        change { LangState.lang = "en"; en = true; ui = on(KMode.GAME, "Amsterdam", "amneziawg-direct", null) }
        said("Gaming · Amsterdam")
        said("Netherlands · Amnezia")
        change { ui = on(KMode.GAME, null, "hysteria2", false) }
        assertEquals("the mode's own name and the card's", 2, rule.onAllNodesWithTextCount("Gaming"))
        said("Netherlands · Hysteria2")
        // before the connection the same name
        val pins = listOf(MapPin(Geo(52.4, 4.9), "NL", true))
        for ((proto, name) in listOf("amneziawg-direct" to "Amnezia", "amneziawg" to "Amnezia", "wireguard" to "WireGuard", "hysteria2" to "Hysteria2")) for (side in listOf(null, true, false)) {
            change { ui = home(VState.OFF, KMode.FILTER, pins).copy(cardName = "NL 1", cardProto = proto, cardTunnel = side) }
            said("NL 1 · $name")
        }
        change { ui = home(VState.OFF, KMode.FILTER, pins).copy(cardName = "NL 1", cardProto = "xray", cardCity = "Amsterdam", cardRoute = "CDN") }
        said("Amsterdam · CDN")
        change { ui = home(VState.OFF, KMode.GAME, pins).copy(cardName = "NL 1", cardProto = "wireguard", cardCity = "Amsterdam") }
        said("Gaming · Amsterdam")
    }

    /** the map is back on the whole view well before a second after the tunnel is down, with the button and the card */
    @Test
    fun the_map_zooms_out_as_the_connection_ends() {
        val pins = listOf(MapPin(Geo(50.1, 8.7), "DE", true), MapPin(Geo(35.7, 139.7), "JP", false))
        val land = MapData.load(rule.activity)
        var route by mutableStateOf(RouteMode.LIVE)
        show { Box(Modifier.size(400.dp, 260.dp).background(Color.Black)) { WorldMap(land, pins, null, null, route, Modifier.fillMaxSize()) } }
        settle()
        val near = pixels()
        change(420) { route = RouteMode.NONE }
        val far = pixels()
        settle(2_000)
        assertFalse("it moved", near.contentEquals(far))
        assertTrue("and was there already", far.contentEquals(pixels()))
    }

    /** the sea is the screen itself: where no land is drawn the map leaves every pixel as it was, up to its edges */
    @Test
    fun the_map_lays_no_haze_over_the_screen() {
        val pins = listOf(MapPin(Geo(50.1, 8.7), "DE", true))
        var on by mutableStateOf(false)
        val back = Color(0xFF3A2C1E)
        show { Box(Modifier.fillMaxSize().background(back)) { Box(Modifier.size(400.dp, 260.dp)) { WorldMap(emptyList(), pins, null, null, if (on) RouteMode.LIVE else RouteMode.NONE, Modifier.fillMaxSize()) } } }
        for (live in listOf(false, true)) {
            change(400) { on = live } // connected: in the middle of the zoom
            val p = pixels()
            val w = wide
            val left = w - 400 // right to left: the map begins at the right
            assertEquals("the flag is only there with a connection", live, (0 until 260).any { y -> (0 until 400).any { x -> p[w * y + left + x] != p[w * 500 + 10] } })
            for ((x, y) in listOf(0 to 0, 200 to 2, 399 to 130, 30 to 130, 200 to 258, 399 to 259)) assertEquals("$live $x,$y", p[w * 500 + 10], p[w * y + left + x])
        }
    }

    /** two tabs are never seen together, not even when a third is tapped halfway; both ends are whole, and nothing jumps on the way */
    @Test
    fun two_tabs_are_never_on_the_screen_together() {
        assertEquals(listOf(1f, 0f), listOf(tabAlpha(1f), tabAlpha(0f)))
        var tab by mutableStateOf(KTab.SETTINGS)
        val inks = mapOf(KTab.SETTINGS to Color.Red, KTab.HOME to Color.Green, KTab.SUB to Color.Blue)
        show { Box(Modifier.background(Color.Black)) { MainFrame(tab, {}, {}) { Box(Modifier.fillMaxSize().background(inks.getValue(it))) } } }
        fun seen(): List<Int> {
            val p = pixels()[wide * 300 + wide / 2]
            return listOf(p shr 16 and 255, p shr 8 and 255, p and 255).filter { it > 0 }
        }
        assertEquals(listOf(255), seen())
        val ways = ArrayList<Int>()
        for ((next, frames) in listOf(KTab.HOME to 20, KTab.SUB to 7, KTab.SETTINGS to 20)) {
            tab = next
            repeat(frames) {
                rule.mainClock.advanceTimeByFrame()
                val s = seen()
                assertTrue("$next: $s", s.size <= 1)
                ways += s.firstOrNull() ?: 0
            }
        }
        assertEquals("whole at the end", listOf(255), seen())
        assertTrue("faded, not cut: $ways", ways.count { it in 1..254 } > 10)
    }

    /** the guide's light on the robot: centred on it, whole on the screen, and its wave ends before the shop's button */
    @Test
    fun the_guides_light_on_the_robot_touches_nothing_else() {
        var width by mutableStateOf(360)
        show { Box(Modifier.size(width.dp, 700.dp)) { MainFrame(KTab.HOME, {}, {}) {} } }
        val dp = rule.density.density
        for (w in listOf(320, 360, 411, 600)) for (english in listOf(false, true)) {
            change { width = w; en = english }
            val robot = Guide.targets.getValue("robot")
            val store = Guide.targets.getValue("store")
            val screen = Size(w * dp, 700 * dp)
            for ((lit, other) in listOf(robot to store, store to robot)) {
                val spot = spotOf(lit, screen, dp)
                assertTrue("$w: ${spot.center} on ${lit.center}", (spot.center - lit.center).getDistance() < .1f)
                assertTrue("bigger than the button", spot.width > lit.width)
                val wave = spot.inflate(SMALL_PULSE.value * dp)
                assertTrue("$w $english: $wave on the screen", wave.left >= 0f && wave.top >= 0f && wave.right <= screen.width)
                assertFalse("$w $english: over the other button", wave.overlaps(other))
            }
        }
        // a target at the very edge keeps its light on the screen, still centred
        val edge = spotOf(Rect(Offset(2f, 100f), Size(200f, 80f)), Size(400f, 800f), 1f)
        assertEquals(Rect(Offset(2f, 100f), Size(200f, 80f)), edge)
    }

    /** «allowed games» hides the sheet it opens over, while it loads and after; a tap anywhere on a card switches its game */
    @Test
    fun the_games_panel_is_solid_and_its_cards_switch() {
        var under by mutableStateOf(Color.White)
        var apps by mutableStateOf<List<AppItem>?>(null)
        val taps = mutableListOf<String>()
        show {
            Box(Modifier.fillMaxSize().background(under)) { AppPicker("بازی‌های مجاز", "بازی", apps, setOf("g.one"), listOf("g.one"), { taps.add(it) }, {}, gamesOnly = true) }
        }
        for (list in listOf(null, listOf(AppItem("g.one", "PUBG MOBILE", ImageBitmap(8, 8)), AppItem("x.two", "Mail", ImageBitmap(8, 8))))) {
            change { apps = list; under = Color.White }
            // the spinner turns with the clock: only a screen with the list is compared pixel by pixel
            val w = wide
            val light = pixels()
            change(0) { under = Color.Black }
            val dark = pixels()
            if (list == null) assertEquals(light[w * 5 + 5], dark[w * 5 + 5]) else assertTrue("nothing shines through", light.contentEquals(dark))
        }
        rule.onNodeWithText("PUBG MOBILE").performClick()
        settle()
        assertEquals(listOf("g.one"), taps)
        assertEquals("only games until «add»", 0, rule.onAllNodesWithTextCount("Mail"))
        rule.onNodeWithText("افزودن بازی").performClick()
        settle()
        assertEquals(1, rule.onAllNodesWithTextCount("Mail"))
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(t: String) =
        onAllNodes(androidx.compose.ui.test.hasText(t)).fetchSemanticsNodes().size
}
