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

    private val words get() = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") to it }

    /** every text that can be seen inside [r], with the part of its place that is inside its own frame */
    private fun texts(r: Rect): List<Pair<String, Rect>> = words.map { (t, n) -> t to n.boundsInRoot }.filter { (_, at) -> !at.isEmpty && at.overlaps(r) }

    /** the part of its own height that the letters of each text really take: from the first to the last row with ink, measured where it stands still */
    private val letters = mutableMapOf<String, Pair<Float, Float>>()

    private fun measureLetters(r: Rect, p: Bitmap = picture()) {
        for ((t, n) in words) {
            val at = n.boundsInRoot
            if (at.isEmpty || !at.overlaps(r)) continue
            val rows = (at.top.toInt() until at.bottom.toInt()).filter { y -> (at.left.toInt() until at.right.toInt()).any { x -> Color(p.getPixel(x, y)).let { maxOf(it.red, it.green, it.blue) } > .42f } }
            if (rows.isNotEmpty()) letters[t] = rows.first() - at.top to rows.last() + 1 - at.top
        }
    }

    /** no letters of two texts inside [r] stand on each other (two pixels of soft edges may touch) */
    private fun apart(what: String, r: Rect) {
        val all = words.filter { (_, n) -> n.boundsInRoot.let { !it.isEmpty && it.overlaps(r) } }.map { (t, n) ->
            val (from, to) = letters.getValue(t)
            val seen = n.boundsInRoot
            Triple(t, seen, maxOf(n.positionInRoot.y + from, seen.top) to minOf(n.positionInRoot.y + to, seen.bottom))
        }
        for (i in all.indices) for (j in 0 until i) {
            val (t1, a, y1) = all[i]
            val (t2, b, y2) = all[j]
            if (minOf(a.right, b.right) - maxOf(a.left, b.left) <= 1f) continue
            val both = minOf(y1.second, y2.second) - maxOf(y1.first, y2.first)
            assertTrue("$what: «$t1» $y1 on «$t2» $y2", both <= 2f)
        }
    }

    /** how clearly the brightest letter in [r] stands out from the surface around it (0..1) */
    private fun contrast(r: Rect, p: Bitmap): Float {
        val all = (r.top.toInt() until r.bottom.toInt()).flatMap { y -> (r.left.toInt() until r.right.toInt()).map { x -> Color(p.getPixel(x, y)).let { maxOf(it.red, it.green, it.blue) } } }.sorted()
        return all.last() - all[all.size / 2]
    }

    private fun button(): Rect = Guide.targets.getValue("connect").let { Rect(it.left + it.width * .27f, it.top + it.height * .48f, it.right - it.width * .27f, it.top + it.height * .72f) }

    /**
     * a connection and its end, one state after the other: in every single frame the chip, the state on the card, the words in the button and the three readings
     * hold something to read. The old ones fade as the new ones appear, at the same place: no pause between them, and after [TEXT_MS] nothing of the old is left
     */
    @Test
    fun no_place_is_ever_empty_and_no_text_lies_on_another() {
        var ui by mutableStateOf(home(VState.OFF).copy(live = LiveUi()))
        show { Box(Modifier.size(393.dp, 760.dp).background(Color.Black)) { HomeContent(ui, HomeActions()) } }
        // the words alone: without the sign of the chip and the light of the state, which stand on the right in Persian
        fun words(tag: String) = when (tag) {
            "button" -> button()
            "chip" -> bounds(tag).let { it.copy(right = it.right - 30f) }
            "pill" -> bounds(tag).let { it.copy(right = it.right - 22f) }
            else -> bounds(tag)
        }
        val tags = listOf("chip", "pill", "button", "stat_ping", "stat_down", "stat_up")
        fun light(p: Bitmap) = tags.associateWith { contrast(words(it), p) }
        val busy = LiveUi({ 74 }, { listOf(70, 74, 72) }, { 88_000 }, { 7_500_000 }, { 12 })
        val way = listOf(VState.CONNECTING to LiveUi(), VState.ON to LiveUi(), VState.ON to busy, VState.DISCONNECTING to LiveUi(), VState.OFF to LiveUi())
        for ((s, live) in way) { change { ui = home(s).copy(live = live) }; for (tag in tags) measureLetters(words(tag)) }
        var was = light(picture())
        assertTrue("$was", was.values.all { it > .3f })
        for ((s, live) in way) {
            val seen = tags.associateWith { mutableListOf<Float>() }
            frames(640, { ui = home(s).copy(live = live) }) { n ->
                for ((tag, l) in light(picture())) seen.getValue(tag) += l
                if (n > TEXT_FRAMES) for (tag in tags) apart("$s frame $n $tag", words(tag))
                // a number, or its dashes, and its unit are one text
                for ((t, _) in texts(words("stat_ping"))) assertTrue("$s frame $n: «$t»", Regex("""(---|\d+) ms""").matches(t))
                for (tag in listOf("stat_down", "stat_up")) for ((t, _) in texts(words(tag))) assertTrue("$s frame $n: «$t»", Regex("""(--|\d+(\.\d)?) [KM]B/s""").matches(t))
            }
            for ((tag, all) in seen) assertTrue("$s $tag: ${was.getValue(tag)} → $all", all.min() > minOf(was.getValue(tag), all.last()) * .2f)
            was = seen.mapValues { it.value.last() }
        }
    }

    /**
     * one touch on the button, one frame for everything: its own words, the chip over the map, the state on the server card and the three numbers below begin to
     * change together and are changed together, in both modes. While they leave, the numbers stay what they were, also when their source is emptied at once
     */
    @Test
    fun the_button_the_state_and_the_numbers_change_in_one_frame() {
        var ui by mutableStateOf(home(VState.OFF))
        show { Box(Modifier.size(393.dp, 760.dp).background(Color.Black)) { HomeContent(ui, HomeActions()) } }
        val places = mapOf("button" to { button() }, "chip" to { bounds("chip") }, "pill" to { bounds("pill") }, "stat_ping" to { bounds("stat_ping") }, "stat_down" to { bounds("stat_down") }, "stat_up" to { bounds("stat_up") })
        for (mode in KMode.entries) {
            change { ui = home(VState.CONNECTING, mode) }
            change { ui = home(VState.ON, mode).copy(live = LiveUi({ 74 }, { listOf(70, 74, 72) }, { 88_000 }, { 88_000 }, { 12 })) }
            val new = mapOf("button" to "در حال قطع", "chip" to "موقعیت شما", "pill" to "در حال قطع", "stat_ping" to "--- ms", "stat_down" to "-- KB/s", "stat_up" to "-- KB/s")
            val old = mapOf("button" to "لمس برای قطع", "chip" to "IP شما", "pill" to "اتصال پایدار", "stat_ping" to "74 ms", "stat_down" to "88 KB/s", "stat_up" to "88 KB/s")
            val comes = new.mapValues { mutableListOf<Boolean>() }
            val goes = old.mapValues { mutableListOf<Boolean>() }
            // what the engine does on a cut: the state changes and every live number is dropped in the same moment
            frames(320, { ui = home(VState.DISCONNECTING, mode).copy(live = LiveUi()) }) { n ->
                for ((k, t) in new) comes.getValue(k) += texts(places.getValue(k)()).any { it.first == t }
                for ((k, t) in old) goes.getValue(k) += texts(places.getValue(k)()).none { it.first == t }
                if (n < 3) for ((k, t) in old) assertTrue("$mode frame $n: $k still says $t: ${texts(places.getValue(k)())}", texts(places.getValue(k)()).any { it.first == t })
            }
            assertEquals("$mode: every new word is there from the very first frame: $comes", emptyList<String>(), comes.filter { (_, all) -> !all.all { it } }.keys.toList())
            val gone = goes.mapValues { (_, all) -> all.indexOf(true) }
            assertTrue("$mode, the frame in which each old one is gone: $gone", gone.values.min() in 7..TEXT_FRAMES && gone.values.max() - gone.values.min() <= 1)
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

    /**
     * a short notice of the home page takes the very frame of the three readings and gives it back: no word of theirs is left beside or behind it, in no frame
     * does one text stand on another, nothing else moves and the card above still works. On the two other tabs it floats right above the bottom bar
     */
    @Test
    fun a_notice_takes_the_place_of_the_readings() {
        var tab by mutableStateOf(KTab.HOME)
        var said by mutableStateOf<String?>(null)
        var wide by mutableStateOf(393)
        var taps = 0
        show {
            Box(Modifier.size(wide.dp, 740.dp)) {
                MainFrame(tab, {}, onRobot = {}) { if (it == KTab.HOME) HomeContent(home(VState.OFF).copy(live = LiveUi(), notice = said.takeIf { tab == KTab.HOME }), HomeActions(openPicker = { taps++ })) }
                GlassToast(said.takeIf { tab != KTab.HOME })
            }
        }
        val long = tr("انتخاب شد؛ برای وصل شدن دکمه‌ی وسط را بزنید")
        val names = listOf("پینگ", "دانلود", "آپلود")
        for (w in listOf(393, 320)) {
            change { wide = w }
            val frame = Guide.targets.getValue("stats")
            measureLetters(frame)
            change { said = long }
            measureLetters(frame)
            change { said = null }
            assertEquals("$w: as wide as the server card", Guide.targets.getValue("server_card").let { it.left to it.right }, frame.left to frame.right)
            for (words in listOf(long, null)) frames(400, { said = words }) { n ->
                if (n > TEXT_FRAMES) apart("$w frame $n", frame)
                assertEquals("$w frame $n: the frame stays", frame, Guide.targets.getValue("stats"))
                assertTrue("$w frame $n: something is there", texts(frame).isNotEmpty())
                val inside = texts(frame).map { it.first }
                if (n > 12) assertEquals("$w $words", if (words != null) listOf(long) else names, inside.filter { it in names + long })
                texts(frame).filter { it.first == long && n > 12 }.forEach { (_, at) -> assertTrue("$w: whole inside: $at in $frame", at.top >= frame.top && at.bottom <= frame.bottom && at.left >= frame.left && at.right <= frame.right) }
            }
        }
        change(400) { said = long }
        rule.onNodeWithText("آلمان 1 · Xray", useUnmergedTree = true).performClick()
        settle(300)
        assertEquals("the card above it still works", 1, taps)
        for (t in listOf(KTab.SUB, KTab.SETTINGS)) {
            change { tab = t }
            val toast = bounds("toast")
            val nav = Guide.targets.getValue(KTab.HOME.guide)
            assertTrue("$t: $toast above $nav", toast.bottom <= nav.top && nav.top - toast.bottom < 24f)
        }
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

    /** a refused login says why and, small below it, the code for the support: both in the card, above the button, also at the largest letters */
    @Test
    fun a_refused_login_shows_its_code_under_the_words() {
        var font by mutableStateOf(1f)
        var why by mutableStateOf<PanelError?>(null)
        show { CompositionLocalProvider(LocalDensity provides Density(1f, font)) { Box(Modifier.size(360.dp, 640.dp)) { LoginContent(TextFieldState("kanki-1-10293847"), why?.persian, false, LoginActions(), why?.code) } } }
        rule.onNodeWithTag("code_mark", useUnmergedTree = true).assertDoesNotExist()
        for (fa in listOf(true, false)) for (f in listOf(1f, 1.3f)) for (kind in PanelError.Kind.entries) {
            change(700) { rtl = fa; LangState.lang = if (fa) "fa" else "en"; font = f; why = PanelError(kind) }
            val at = "$fa ×$f $kind"
            fun box(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val code = box(trf("کد: %s", ltr(kind.code)))
            val words = box(tr(PanelError(kind).persian))
            assertTrue("$at: $words $code", code.top >= words.bottom - 1f && code.height > 0f && code.height <= 20 * f)
            assertTrue("$at: on the page", code.left >= 0f && code.right <= 360f && code.bottom < 640f)
        }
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
            assertEquals("${theme.id} $ping $sel $link", semanticPingColor(ping), layout("$ping ms").layoutInput.style.color)
        }
        for (theme in Themes) {
            ThemeState.snap(theme.id)
            assertEquals(theme.id, listOf(0xFF22C55E, 0xFFF59E0B, 0xFFEF4444).map { Color(it) }, listOf(99L, 199L, 200L).map { semanticPingColor(it) })
            for (none in listOf(null, 0L, -1L)) assertEquals("${theme.id} $none", K.Sub, semanticPingColor(none))
        }
    }

    /** a good ping on the home page has nothing of the theme's colour, not even in the red theme: its sign, its pulse and its number are all the colour of the ping itself */
    @Test
    fun a_ping_on_the_home_page_is_never_the_colour_of_the_theme() {
        var ping by mutableStateOf(63L)
        show { Box(Modifier.size(393.dp, 760.dp).background(Color.Black)) { HomeContent(home(VState.ON).copy(live = LiveUi({ ping }, { listOf(ping, ping + 3) }, elapsedSec = { 12 })), HomeActions()) } }
        fun hue(c: Color) = FloatArray(3).also { android.graphics.Color.colorToHSV(android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), it) }
        for (theme in Themes) for (ms in listOf(63L, 143L, 390L)) {
            change { ThemeState.snap(theme.id); ping = ms }
            // the first of the three places: on the right in Persian
            val r = Guide.targets.getValue("stats").let { it.copy(left = it.right - it.width * .32f, top = it.top + 2f, right = it.right - 3f, bottom = it.bottom - 2f) }
            val p = picture()
            val want = hue(semanticPingColor(ms))[0]
            var seen = 0
            for (y in r.top.toInt() until r.bottom.toInt()) for (x in r.left.toInt() until r.right.toInt()) {
                val (h, sat, v) = hue(Color(p.getPixel(x, y))).let { Triple(it[0], it[1], it[2]) }
                if (sat < .45f || v < .45f) continue
                seen++
                val off = kotlin.math.abs(h - want).let { minOf(it, 360f - it) }
                assertTrue("${theme.id} $ms ms: hue $h at $x,$y, not $want", off < 14f)
            }
            assertTrue("${theme.id} $ms ms: $seen coloured pixels", seen > 60)
        }
    }

    private companion object {
        /** the frames a text needs to give its place to the next one ([TEXT_MS]), and one more */
        const val TEXT_FRAMES = 11
    }
}
