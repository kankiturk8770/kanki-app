package cafe.kankipro.vpn

import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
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

/** 1.57.3, 1.57.4: no empty and no doubled frame between two states or two screens, the place of the chip and the notice, the login field and the server rows; measured on the real composables, frame by frame */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w600dp-h900dp-mdpi")
class SmoothUiTest {
    init { useSoftKeys() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var rtl by mutableStateOf(true)

    @Before fun up() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear(); rule.mainClock.autoAdvance = false }

    @After fun down() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear() }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent { CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr, content = content) }
        settle()
    }

    private fun settle(ms: Long = 1_500) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
    private fun change(ms: Long = 1_500, block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle(); settle(ms) }

    /** changes the state, then calls [each] for every frame of [ms] that follows, with its number */
    private fun frames(ms: Long, block: () -> Unit, each: (Int) -> Unit) {
        rule.runOnUiThread(block)
        rule.waitForIdle()
        repeat((ms / 16).toInt()) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); each(it) }
    }

    private val content get() = rule.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
    private fun picture(): Bitmap = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888).also { rule.runOnUiThread { content.draw(android.graphics.Canvas(it)) } }

    /** how much light the words in [r] give: the sum of everything clearly brighter than a glass surface. [hued]: words in a colour of their own, not near white */
    private fun ink(r: Rect, p: Bitmap = picture(), hued: Boolean = false): Float {
        var sum = 0f
        for (y in r.top.toInt() until r.bottom.toInt()) for (x in r.left.toInt() until r.right.toInt()) {
            val c = Color(p.getPixel(x, y))
            sum += (if (hued) maxOf(c.red, c.green, c.blue) - .40f else minOf(c.red, c.green, c.blue) - .28f).coerceAtLeast(0f)
        }
        return sum
    }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private val iran = Geo(35.7, 51.4)
    private fun home(state: VState, mode: KMode = KMode.FILTER) = HomeUi(
        vstate = state, hasAccount = true, loading = false, mode = mode, live = LiveUi(ping = { 74 }, elapsedSec = { 12 }), alert = null, countries = emptyList(),
        pins = listOf(MapPin(Geo(50.1, 8.7), "DE", true)), userGeo = iran, userIso = "IR", exitIso = "DE".takeIf { state == VState.ON }, sheetOpen = false,
        server = ServerChipUi("🇩🇪", "آلمان 1", "فرانکفورت", "xray", false, "Reality").takeIf { state == VState.ON },
        cardProto = "xray", cardName = "آلمان 1", cardCity = "فرانکفورت", cardRoute = "Reality", cardTunnel = false,
    )

    /**
     * the words of the chip on the map and of the state on the server card change one after the other: the old ones are gone before the new ones begin (no two
     * texts on each other), the pause between them is too short to see an empty capsule, and the capsule itself stays
     */
    @Test
    fun the_words_of_the_chip_and_the_state_never_lie_on_each_other() {
        var ui by mutableStateOf(home(VState.OFF))
        show { Box(Modifier.size(393.dp, 760.dp).background(Color.Black)) { HomeContent(ui, HomeActions()) } }
        // the words alone: without the sign of the chip and the light of the state, which stand on the right in Persian
        fun words(tag: String) = bounds(tag).let { it.copy(right = it.right - if (tag == "chip") 30f else 22f) }
        val was = listOf("chip", "pill").associateWith { ink(words(it)) }.toMutableMap()
        assertTrue("$was", was.values.all { it > 15f })
        for ((s, changes) in listOf(VState.CONNECTING to listOf("pill"), VState.ON to listOf("chip", "pill"), VState.DISCONNECTING to listOf("pill"), VState.OFF to listOf("chip", "pill"))) {
            val seen = mapOf("chip" to mutableListOf<Float>(), "pill" to mutableListOf())
            frames(900, { ui = home(s) }) { val p = picture(); for ((tag, all) in seen) { all += ink(words(tag), p); assertTrue("$s $tag", bounds(tag).width > 40f) } }
            for ((tag, all) in seen) {
                val least = minOf(was.getValue(tag), all.last())
                val quiet = all.count { it < least * .10f }
                if (tag in changes) assertTrue("$s $tag: one text leaves, then the other comes: $quiet quiet frames in $all", quiet in 1..7)
                else assertEquals("$s $tag: nothing to change: $all", 0, quiet)
                was[tag] = all.last()
            }
        }
    }

    /**
     * one touch on the button, one frame for everything: its own words, the state on the server card and the three numbers below leave together, are gone
     * together and come together, in both modes. While they leave, the numbers stay what they were, also when their source is emptied at once
     */
    @Test
    fun the_button_the_state_and_the_numbers_change_in_one_frame() {
        var ui by mutableStateOf(home(VState.OFF))
        show { Box(Modifier.size(393.dp, 760.dp).background(Color.Black)) { HomeContent(ui, HomeActions()) } }
        val orb = Guide.targets.getValue("connect")
        val button = Rect(orb.left + orb.width * .27f, orb.top + orb.height * .48f, orb.right - orb.width * .27f, orb.top + orb.height * .72f)
        val places = mapOf(
            "button" to { button }, "pill" to { bounds("pill").let { it.copy(right = it.right - 22f) } },
            "stat_ping" to { bounds("stat_ping") }, "stat_down" to { bounds("stat_down") }, "stat_up" to { bounds("stat_up") },
        )
        for (mode in KMode.entries) {
            change { ui = home(VState.CONNECTING, mode) }
            change { ui = home(VState.ON, mode).copy(live = LiveUi({ 74 }, { listOf(70, 74, 72) }, { 88_000 }, { 88_000 }, { 12 })) }
            val before = picture()
            fun lit(k: String, p: Bitmap) = ink(places.getValue(k)(), p, hued = k == "stat_ping")
            val was = places.keys.associateWith { lit(it, before) }
            assertTrue("$mode: all of them are there: $was", was.values.all { it > 4f })
            // what the engine does on a cut: the state changes and every live number is dropped in the same moment
            val seen = places.keys.associateWith { mutableListOf<Float>() }
            frames(320, { ui = home(VState.DISCONNECTING, mode).copy(live = LiveUi()) }) { val p = picture(); for (k in places.keys) seen.getValue(k) += lit(k, p) }
            val gone = seen.mapValues { (k, all) -> all.indexOfFirst { it < was.getValue(k) * .2f } }
            val steps = mapOf(
                "starts to leave" to seen.mapValues { (k, all) -> all.indexOfFirst { it < was.getValue(k) * .97f } },
                "is gone" to gone,
                "comes" to seen.mapValues { (_, all) -> 6 + all.drop(6).indexOfFirst { it > all.last() * .5f } },
            )
            for ((step, at) in steps) assertTrue("$mode, the frame in which each $step: $at in $seen", at.values.min() >= 0 && at.values.max() - at.values.min() <= 1)
            assertTrue("$mode: gone after 80 ms: $gone", gone.values.all { it in 3..5 })
            assertTrue("$mode: nothing between the two: $seen", seen.values.all { it[6] < it.last() * .1f })
            for ((k, all) in seen) assertTrue("$mode $k: none before the others and none twice: $all", (1..gone.getValue(k)).all { all[it] <= all[it - 1] + .5f })
        }
    }

    /** the account that was accepted: the code stays in its field, whole, in every frame until the login page is gone; the next login starts with an empty one */
    @Test
    fun the_code_stays_in_its_field_while_the_login_page_leaves() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val state = AppState.from(rule.activity.application)
        var login by mutableStateOf(true)
        show { Box(Modifier.size(393.dp, 760.dp)) { StageFade(login) { if (it) LoginScreen(state) else UnlockScreen { } } } }
        val code = "kanki-1-102938475610293847"
        fun field() = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("code"), useUnmergedTree = true).fetchSemanticsNodes()
        fun text() = field().single().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        rule.onNodeWithTag("code", useUnmergedTree = true).performTextInput(code)
        settle(300)
        assertEquals(code, text())
        var frames = 0
        // the way AppState.login ends
        frames(900, { state.unlocking = true; state.loading = false; login = false }) {
            if (field().isEmpty()) return@frames
            frames++
            assertEquals("frame $it", code, text())
            for (hint in listOf("کد اشتراک را وارد کنید", "جای‌گذاری")) assertTrue("frame $it: $hint", rule.onAllNodes(androidx.compose.ui.test.hasText(hint), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            assertEquals("frame $it: the button waits", 1, rule.onAllNodes(androidx.compose.ui.test.hasText("لطفاً صبر کنید…"), useUnmergedTree = true).fetchSemanticsNodes().size)
        }
        assertTrue("the page fades, it does not jump: $frames frames", frames > 12)
        assertTrue(field().isEmpty())
        change { state.unlocking = false; login = true }
        assertEquals("", text())
    }

    /** the chip sits in the corner under the logo, at the page's own margin, on the right in Persian and on the left in English; the middle of the map is free */
    @Test
    fun the_chip_is_in_the_corner_of_the_map() {
        var state by mutableStateOf(VState.OFF)
        var wide by mutableStateOf(320)
        show { Box(Modifier.size(wide.dp, 700.dp)) { HomeContent(home(state), HomeActions()) } }
        for (fa in listOf(true, false)) for (w in listOf(320, 360, 411)) for (s in listOf(VState.OFF, VState.ON)) {
            change { rtl = fa; LangState.lang = if (fa) "fa" else "en"; wide = w; state = s }
            val at = "$fa $w $s"
            val home = rule.onNodeWithTag("chip", useUnmergedTree = true).fetchSemanticsNode().layoutInfo.coordinates
            val chip = bounds("chip")
            val map = Guide.targets.getValue("map")
            assertTrue(at, home.isAttached)
            assertEquals(at, 16f, if (fa) map.right - chip.right else chip.left - map.left, .6f)
            assertTrue("$at: $chip in $map", chip.top - map.top in 0f..8f)
            assertTrue("$at: the middle is free", if (fa) chip.left > map.center.x - w * .08f else chip.right < map.center.x + w * .08f)
        }
    }

    /** in gaming the pad is above the running time from the very first live frame, however fast the tunnel is, and comes and goes softly; in the other mode it never shows */
    @Test
    fun the_gamepad_is_there_from_the_first_frame() {
        var real by mutableStateOf(VState.OFF)
        var mode by mutableStateOf(KMode.GAME)
        lateinit var conn: UiConnState
        var pad = 0f
        show { conn = rememberUiConn(real); pad = padShare(mode, conn).value }
        for (ms in listOf(0L, 16L, 40L, 200L, 900L)) {
            var live = 0
            val seen = mutableListOf<Float>()
            fun watch() { seen += pad; if (conn.live) { live++; assertEquals("$ms ms, live frame $live", 1f, pad, 0f) } }
            if (ms > 0) frames(ms, { real = VState.CONNECTING }) { watch() }
            frames(500, { real = VState.ON }) { watch() }
            assertTrue("$live live frames", live > 10)
            if (ms > 0) assertTrue("it comes softly: $seen", seen.count { it > 0f && it < 1f } > 8)
            frames(300, { real = VState.DISCONNECTING }) { assertEquals("still there while it ends", 1f, pad, 0f) }
            change(700) { real = VState.OFF }
            assertEquals(0f, pad, 0f)
        }
        change { mode = KMode.FILTER; real = VState.ON }
        assertEquals(0f, pad, 0f)
    }

    /** the running time is gone before «disconnecting» appears: between the two there is a frame with nearly nothing, never one with both */
    @Test
    fun the_words_in_the_button_never_lie_on_each_other() {
        var ui by mutableStateOf(home(VState.ON))
        show { Box(Modifier.size(393.dp, 760.dp).background(Color.Black)) { HomeContent(ui, HomeActions()) } }
        val orb = Guide.targets.getValue("connect")
        val words = Rect(orb.left + orb.width * .27f, orb.top + orb.height * .48f, orb.right - orb.width * .27f, orb.top + orb.height * .72f)
        val before = ink(words)
        val seen = mutableListOf<Float>()
        frames(450, { ui = home(VState.DISCONNECTING) }) { seen += ink(words) }
        val low = seen.indexOf(seen.min())
        assertTrue("$before → $seen", seen.min() < minOf(before, seen.last()) * .12f)
        assertTrue("the old words are gone after 80 ms: frame $low", low in 4..6)
        assertTrue("one goes down, the other comes up: $seen", (1..low).all { seen[it] <= seen[it - 1] + .5f } && (low + 1 until 17).all { seen[it] >= seen[it - 1] - .5f })
    }

    /** a short notice stands right above the bottom bar on every tab, never on the map or the button, and it never takes a touch */
    @Test
    fun a_notice_stands_above_the_bottom_bar() {
        var tab by mutableStateOf(KTab.HOME)
        var said by mutableStateOf<String?>(null)
        var taps = 0
        show {
            Box(Modifier.size(360.dp, 740.dp)) {
                MainFrame(tab, {}, onRobot = {}) { if (it == KTab.HOME) HomeContent(home(VState.OFF), HomeActions(openPicker = { taps++ })) }
                GlassToast(said) { said = null }
            }
        }
        for (t in KTab.entries) {
            change { tab = t; said = "انتخاب شد؛ برای وصل شدن دکمه وسط را بزنید" }
            val toast = bounds("toast")
            val nav = Guide.targets.getValue(KTab.HOME.guide)
            assertTrue("$t: $toast above $nav", toast.bottom <= nav.top && nav.top - toast.bottom < 24f)
            assertTrue("$t", toast.top > Guide.targets.getValue("connect").bottom)
            change(5_000) { said = null }
        }
        change(400) { tab = KTab.HOME; said = "انتخاب شد" }
        rule.onNodeWithTag("server_card_touch", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("آلمان 1 · Xray", useUnmergedTree = true).performClick()
        settle(300)
        assertEquals("the card under it still works", 1, taps)
    }

    /** login, activation and home follow each other without one empty frame: what goes away is replaced by exactly as much of what comes, also when the way changes halfway */
    @Test
    fun no_frame_between_two_screens_is_empty() {
        var stage by mutableStateOf("login")
        val built = mutableListOf<String>()
        show { Box(Modifier.fillMaxSize().background(Color.Black)) { StageFade(stage) { s -> androidx.compose.runtime.remember { built += s; s }; Box(Modifier.fillMaxSize().background(Color.White)) } } }
        for ((next, ms) in listOf("unlock" to 480L, "home" to 160L, "login" to 480L, "leaving" to 32L, "home" to 480L)) frames(ms, { stage = next }) {
            val light = Color(picture().getPixel(300, 450)).red
            assertTrue("$next, frame $it: $light", light > .68f) // over black two halves are .75, and three thirds .70
        }
        assertEquals("each is built once, before it is seen, and never again while it leaves", listOf("login", "unlock", "home", "login", "leaving", "home"), built)
        assertEquals(1f, Color(picture().getPixel(300, 450)).red, 0f)
    }

    /** the real login and activation screens: there is something to see in every frame of the way */
    @Test
    fun the_way_from_login_to_the_lock_is_never_dark() {
        var unlock by mutableStateOf(false)
        show { Box(Modifier.size(393.dp, 760.dp).background(Color.Black)) { StageFade(unlock) { if (it) UnlockScreen { } else LoginContent(TextFieldState(""), null, false, LoginActions()) } } }
        fun light(): Int { val p = picture(); var n = 0; for (y in 0 until 760 step 2) for (x in 0 until 393 step 2) if (Color(p.getPixel(x, y)).let { maxOf(it.red, it.green, it.blue) } > .22f) n++; return n }
        val seen = mutableListOf<Int>()
        frames(900, { unlock = true }) { seen += light() }
        assertTrue("$seen", seen.min() > 150)
    }

    /** a code of 26 characters is seen whole in the login field on every phone and at every font size; the card mark is only in the empty field, and only × is beside a code */
    @Test
    fun a_long_code_is_seen_whole() {
        var font by mutableStateOf(1f)
        var wide by mutableStateOf(320)
        val code = TextFieldState("")
        var pasted = 0
        show { CompositionLocalProvider(LocalDensity provides Density(1f, font)) { Box(Modifier.size(wide.dp, 800.dp)) { LoginContent(code, null, false, LoginActions(paste = { pasted++ })) } } }
        val long = "kanki-1-102938475610293847"
        for (f in listOf(1f, 1.15f, 1.3f)) for (w in listOf(320, 360, 393)) for (fa in listOf(true, false)) {
            change(500) { rtl = fa; LangState.lang = if (fa) "fa" else "en"; font = f; wide = w; code.setTextAndPlaceCursorAtEnd("") }
            rule.onNodeWithTag("card", useUnmergedTree = true).assertIsDisplayed()
            rule.onNodeWithContentDescription(tr("پاک کردن")).assertDoesNotExist()
            rule.onNodeWithText(tr("جای‌گذاری")).performClick()
            change(500) { code.setTextAndPlaceCursorAtEnd(long) }
            val at = "$fa ×$f ${w}dp"
            rule.onNodeWithTag("card", useUnmergedTree = true).assertDoesNotExist()
            rule.onNodeWithText(tr("جای‌گذاری")).assertDoesNotExist()
            val got = mutableListOf<TextLayoutResult>()
            val field = rule.onNodeWithTag("code", useUnmergedTree = true).fetchSemanticsNode()
            field.config[SemanticsActions.GetTextLayoutResult].action!!(got)
            assertEquals(long, got[0].layoutInput.text.text)
            val line = got[0].getLineRight(0) - got[0].getLineLeft(0)
            assertTrue("$at: a code of $line in ${field.boundsInRoot}", line <= field.boundsInRoot.width)
            val clear = rule.onNodeWithContentDescription(tr("پاک کردن")).fetchSemanticsNode().boundsInRoot
            assertFalse("$at: under the button", clear.overlaps(field.boundsInRoot))
        }
        assertEquals(18, pasted)
        rule.onNodeWithContentDescription(tr("پاک کردن")).performClick()
        settle(300)
        assertEquals("", code.text.toString())
    }

    private fun layout(text: String): TextLayoutResult {
        val got = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(got)
        return got[0]
    }

    /** «being measured» is always whole, on the narrowest phone and with a large font: the kind beside it gives way */
    @Test
    fun the_state_of_a_server_is_never_cut() {
        var font by mutableStateOf(1f)
        val kinds = listOf("XHTTP · Reality", "Trojan HTTPUpgrade · CDN", "Hysteria2")
        var kind by mutableStateOf(kinds[0])
        var wide by mutableStateOf(272) // a card on a phone of 320 dp
        show { CompositionLocalProvider(LocalDensity provides Density(1f, font)) { Box(Modifier.size(wide.dp, 80.dp)) { ServerCard(SheetServer("a", "xray", "🇩🇪", "آلمان", kind, null, "tunnel", city = "فرانکفورت", no = 2), false, true, false) {} } } }
        for (f in listOf(1f, 1.3f)) for (k in kinds) {
            change(100) { font = f; kind = k }
            assertFalse("$k ×$f", layout("در حال سنجش…").run { hasVisualOverflow || isLineEllipsized(0) })
            // what is left of the kind is whole as well, or not there at all
            for (part in listOf(k, XrayCfg.routeLabel(k))) if (rule.onAllNodes(hasText(part), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
                assertFalse("$k ×$f: $part", layout(part).run { hasVisualOverflow || isLineEllipsized(0) })
        }
        change(100) { font = 1f; kind = kinds[0]; wide = 360 }
        assertFalse("with room for both the kind is whole", layout(kinds[0]).isLineEllipsized(0))
    }

    /** the narrowest phone with the largest usual font, in both languages: no name, number or state of the home, the settings or the server rows ends in «…» */
    @Test
    fun a_large_font_cuts_no_word() {
        var page by mutableStateOf(0)
        var state by mutableStateOf(VState.OFF)
        val row = SheetServer("a", "xray", "🇩🇪", "آلمان", "VLESS", 1318, city = "فرانکفورت", no = 2)
        show {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) {
                when (page) {
                    0 -> Box(Modifier.size(320.dp, 640.dp)) { HomeContent(home(state), HomeActions()) }
                    1 -> Box(Modifier.size(320.dp, 2_000.dp)) { SettingsContent(SettingsUi("", true, true, LangState.lang, 2, "1.57.4"), null, SettingsActions(), {}) }
                    else -> Box(Modifier.size(272.dp, 80.dp)) { ServerCard(row, false, true, false) {} }
                }
            }
        }
        for (fa in listOf(true, false)) for (p in 0..2) for (s in if (p == 0) VState.entries else listOf(VState.OFF)) {
            change { rtl = fa; LangState.lang = if (fa) "fa" else "en"; page = p; state = s }
            val words = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().map { n ->
                mutableListOf<TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action!!(it) }[0]
            }
            assertTrue("$fa $p $s: ${words.size} texts", words.size >= if (p == 2) 4 else 9)
            val cut = words.filter { w -> (0 until w.lineCount).any(w::isLineEllipsized) }.map { it.layoutInput.text.text }
            // only the city and way under the server's name, beside the longest state, may still be too long for their line
            assertEquals("$fa $p $s", emptyList<String>(), if (p == 0) cut - "فرانکفورت · Reality" else cut)
        }
    }

    /** the colour of a ping says how good the ping is and nothing else: the picked, the live and any other server with the same ping look the same, in every theme */
    @Test
    fun picking_a_server_does_not_change_the_colour_of_its_ping() {
        var picked by mutableStateOf(false)
        var sv by mutableStateOf(SheetServer("a", "xray", "🇩🇪", "آلمان", "XHTTP · Reality", 143))
        show { ServerCard(sv, picked, true, false) {} }
        for (theme in Themes) for (ping in listOf(48L, 143L, 390L)) for (sel in listOf(false, true)) for (link in listOf(null, ServerLink.CONNECTED)) {
            change(400) { ThemeState.snap(theme.id); picked = sel; sv = sv.copy(ping = ping, link = link) }
            assertEquals("${theme.id} $ping $sel $link", pingColor(ping), layout("$ping ms").layoutInput.style.color)
        }
        assertEquals("three qualities, three colours", 3, listOf(48L, 143L, 390L).map { pingColor(it) }.distinct().size)
    }
}
