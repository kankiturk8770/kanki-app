package cafe.kankipro.vpn

import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 1.57.5: the bar of the three readings (three rows, one motion for all), and the edges of the pages: what scrolls under the header, the waiting button, the launch colour */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w600dp-h900dp-xhdpi")
class ReadingsTest {
    init { useSoftKeys() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var rtl by mutableStateOf(true)

    @Before fun up() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear(); rule.mainClock.autoAdvance = false }

    @After fun down() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear() }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent { CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) { Box(Modifier.fillMaxSize().background(Color.Black)) { content() } } }
        settle()
    }

    private fun settle(ms: Long = 1_500) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
    private fun change(ms: Long = 1_500, block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle(); settle(ms) }
    private fun tick() { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }

    private fun node(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
    private fun bounds(tag: String): Rect = node(tag).boundsInRoot

    private fun picture(): Bitmap {
        val v = rule.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        return Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { rule.runOnUiThread { v.draw(android.graphics.Canvas(it)) } }
    }

    /** the brightest light in [r] over the glass beside it on the same line: the glass itself is not one colour from its top to its bottom */
    private fun light(p: Bitmap, r: Rect): Float {
        fun at(x: Int, y: Int) = Color(p.getPixel(x, y)).let { maxOf(it.red, it.green, it.blue) }
        return (r.top.toInt() until r.bottom.toInt()).maxOf { y -> (r.left.toInt() until r.right.toInt()).maxOf { x -> at(x, y) } - at(r.left.toInt() - 4, y) }
    }

    private var ping by mutableStateOf<Long?>(null)
    private var rx by mutableStateOf<Long?>(null)
    private var tx by mutableStateOf<Long?>(null)
    private val hist = mutableStateListOf<Long>()
    private val live = LiveUi({ ping }, { hist.toList() }, { rx }, { tx }, { 12 })

    private fun home(state: VState, auto: Boolean = false) = HomeUi(
        vstate = state, hasAccount = true, loading = false, mode = KMode.FILTER, live = live, alert = null, countries = emptyList(), pins = emptyList(), userGeo = null, userIso = "TR",
        sheetOpen = false, server = ServerChipUi("🇸🇪", "سوئد 2", null, "xray", false, "Reality").takeIf { state == VState.ON },
        cardProto = "amneziawg", cardName = "ترکیه 1", cardIso = "TR", cardTunnel = false, auto = auto,
    )

    private val names = listOf("ping", "down", "up")

    /**
     * three equal columns of three rows: the sign and its name, the whole value, the wave under it. Whatever the value is, the wave is below it and in the middle of its
     * column, and no part of the bar moves by one pixel from off to connected and back, on every phone, in both languages, also with bigger letters
     */
    @Test
    fun a_wave_is_under_its_number_and_nothing_moves() {
        var ui by mutableStateOf(home(VState.OFF))
        var wide by mutableStateOf(393)
        var font by mutableStateOf(1f)
        show { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) { Box(Modifier.size(wide.dp, 700.dp)) { HomeContent(ui, HomeActions()) } } }
        for (fa in listOf(true, false)) for (w in listOf(320, 360, 411)) for (f in listOf(1f, 1.3f, 2f)) {
            change { rtl = fa; LangState.lang = if (fa) "fa" else "en"; wide = w; font = f; ui = home(VState.OFF); ping = null; rx = null; tx = null; hist.clear() }
            val bar = Guide.targets.getValue("stats")
            val waves = names.associateWith { bounds("wave_$it") }
            val rows = names.associateWith { bounds("stat_$it").let { r -> r.top to r.bottom } }
            assertEquals("one height", 1, waves.values.map { it.top to it.bottom }.toSet().size)
            assertEquals("one line of numbers", 1, rows.values.toSet().size)
            fun check(at: String) {
                assertEquals("$at: the bar", bar, Guide.targets.getValue("stats"))
                for (n in names) {
                    val value = bounds("stat_$n")
                    val wave = bounds("wave_$n")
                    assertEquals("$at $n: the wave stays", waves[n], wave)
                    assertEquals("$at $n: the number stays on its line", rows[n], value.top to value.bottom)
                    assertTrue("$at $n: $value over $wave", value.bottom <= wave.top + .5f)
                    assertEquals("$at $n: in the middle", wave.center.x, value.center.x, 1f)
                    assertTrue("$at $n: $value $wave inside $bar", value.left >= bar.left && value.right <= bar.right && wave.bottom <= bar.bottom - 4f)
                }
                for (i in 0..1) assertTrue("$at: two numbers apart", names.map { bounds("stat_$it") }.sortedBy { it.left }.let { it[i].right < it[i + 1].left })
            }
            val at = "$fa $w $f"
            change { ui = home(VState.CONNECTING) }; check("$at connecting")
            change { ui = home(VState.ON) }; check("$at on, no number yet")
            for ((p, d, u) in listOf(Triple(9L, 0L, 0L), Triple(191L, 246_000L, 1_800L), Triple(1_999L, 999_000_000L, 87_500_000L))) {
                change { ping = p; hist.add(p); rx = d; tx = u }
                check("$at $p ms")
                assertTrue("$at: $p in one piece", rule.onAllNodes(hasText("$p ms"), useUnmergedTree = true).fetchSemanticsNodes().size == 1)
            }
            change { ui = home(VState.DISCONNECTING) }; check("$at disconnecting")
        }
    }

    /**
     * the moment it is connected all three waves are there, in the same frames, before any number has come: a flat line that begins to move with the first number.
     * They leave together too
     */
    @Test
    fun the_three_waves_come_and_go_together() {
        var ui by mutableStateOf(home(VState.OFF))
        show { Box(Modifier.size(393.dp, 760.dp)) { HomeContent(ui, HomeActions()) } }
        fun waves() = picture().let { p -> names.map { light(p, bounds("wave_$it")) } }
        fun film(ms: Int, act: () -> Unit): List<List<Float>> { rule.runOnUiThread(act); rule.waitForIdle(); return List(ms / 16) { tick(); waves() } }
        val off = waves()
        assertTrue("off: hardly a line: $off", off.max() < .12f)
        change { ui = home(VState.CONNECTING) }
        assertTrue(waves().max() < .12f)
        val on = film(400) { ui = home(VState.ON) }
        val full = on.last()
        assertTrue("there without any number: $full", full.min() > .3f)
        for ((i, w) in on.withIndex()) {
            val part = w.indices.map { (w[it] - off[it]) / (full[it] - off[it]) }
            assertTrue("frame $i: together: $part", part.max() - part.min() < .12f)
            if (i == 4) assertTrue("softly: $part", part.max() in .1f.rangeTo(.9f))
            if (i >= 14) assertTrue("whole after 200 ms, frame $i: $part", part.min() > .9f)
        }
        // the numbers come one after the other, seconds later: no wave is gone or appears for it
        for (act in listOf({ ping = 191; hist.add(191); Unit }, { rx = 246_000; Unit }, { tx = 1_800; Unit })) for (w in film(640, act)) assertTrue("still there: $w", w.min() > full.min() * .7f)
        val end = film(480) { ui = home(VState.DISCONNECTING); ping = null; rx = null; tx = null; hist.clear() }
        for ((i, w) in end.withIndex()) if (i >= 14) assertTrue("gone, frame $i: $w", w.max() < .12f)
        assertTrue("softly: ${end[3]}", end[3].min() > .1f)
    }

    /** once a second a number is another one: at once, on its line and in its place, never on its way over the wave; only the colour of the ping changes softly */
    @Test
    fun a_new_number_does_not_slide() {
        var ui by mutableStateOf(home(VState.ON))
        ping = 193; hist.add(193); rx = 1_800; tx = 1_800
        show { Box(Modifier.size(393.dp, 760.dp)) { HomeContent(ui, HomeActions()) } }
        fun said(tag: String): List<Pair<String, Float>> {
            val r = bounds("stat_$tag")
            return rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
                .filter { it.positionInRoot.x + 1f >= r.left && it.positionInRoot.x < r.right && it.positionInRoot.y in r.top - 60f..r.bottom + 60f }
                .map { it.config[SemanticsProperties.Text].joinToString("") to it.positionInRoot.y }.filter { it.first.endsWith("ms") || it.first.endsWith("B/s") }
        }
        val at = names.associateWith { said(it).single().second }
        for ((p, b) in listOf(191L to 1_700L, 88L to 246_000L, 116L to 7_500_000L)) {
            rule.runOnUiThread { ping = p; hist.add(p); rx = b; tx = b }
            rule.waitForIdle()
            repeat(20) {
                tick()
                for (n in names) {
                    val (text, y) = said(n).single()
                    assertEquals("frame $it", if (n == "ping") "$p ms" else speedText(b), text)
                    assertEquals("frame $it: $text on its line", at.getValue(n), y, 0f)
                }
            }
        }
    }

    private fun speedText(b: Long): String = when (b) { 1_700L -> "1.7 KB/s"; 246_000L -> "246 KB/s"; else -> "7.5 MB/s" }

    // ------------------------------------------------------------------ the server of the card

    /** automatic: the card names no server it may not connect to, and the one it did connect to when it is there; a server picked by hand is the same before, on the way and after */
    @Test
    fun the_card_never_promises_another_server() {
        var ui by mutableStateOf(home(VState.OFF, auto = true))
        show { Box(Modifier.size(393.dp, 760.dp)) { HomeContent(ui, HomeActions()) } }
        fun count(t: String) = rule.onAllNodes(hasText(t), useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals(listOf(1, 0), listOf(count("اتصال خودکار · بهترین مسیر"), count("ترکیه 1 · Amnezia")))
        rule.runOnUiThread { ui = home(VState.CONNECTING, auto = true).copy(searching = true) }
        repeat(40) { rule.waitForIdle(); tick(); assertEquals("frame $it: a server nobody chose", 0, count("ترکیه 1 · Amnezia")) }
        change { ui = home(VState.CONNECTING, auto = true).copy(cardName = "سوئد 2", cardProto = "xray", cardRoute = "Reality") }
        assertEquals(1, count("سوئد 2 · Xray"))
        change { ui = home(VState.ON, auto = true) }
        assertEquals(listOf(1, 0), listOf(count("سوئد 2 · Xray"), count("اتصال خودکار · بهترین مسیر")))
        for (s in listOf(VState.OFF, VState.CONNECTING)) { change { ui = home(s) }; assertEquals("$s", 1, count("ترکیه 1 · Amnezia")) }
        LangState.lang = "en"
        change { ui = home(VState.OFF, auto = true) }
        assertEquals(1, count("Auto Connect · Best Route"))
    }

    /** the card has one height: with the biggest letters of a phone both of its lines still lie inside it, one under the other and clear of its edges */
    @Test
    fun both_lines_of_the_card_fit_with_big_letters() {
        var ui by mutableStateOf(home(VState.OFF))
        var font by mutableStateOf(1f)
        var tall by mutableStateOf(640)
        show { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) { Box(Modifier.size(360.dp, tall.dp)) { HomeContent(ui, HomeActions()) } } }
        for (h in listOf(640, 800)) for (f in listOf(1f, 1.3f, 2f)) for (tunnel in listOf(true, false)) {
            change { font = f; tall = h; ui = home(VState.OFF).copy(cardTunnel = tunnel) }
            val card = Guide.targets.getValue("server_card")
            val (title, tag) = listOf("ترکیه 1 · Amnezia", if (tunnel) "تانل" else "مستقیم").map { t -> rule.onAllNodes(hasText(t), useUnmergedTree = true).fetchSemanticsNodes().map { it.positionInRoot.y to it.positionInRoot.y + it.size.height }.single { it.first >= card.top - 40f } }
            val at = "$h $f: $card, $title, $tag"
            // 3 dp of glass above the name and under the frame of the tag, which is a little higher than its word
            assertTrue(at, title.first >= card.top + 2f && title.second <= tag.first + 4f && tag.second <= card.bottom - 6f)
        }
    }

    // ------------------------------------------------------------------ the edges of a page

    /** the settings and the subscription are scrolled up: nothing of them is drawn over the header with the logo, and what comes near its line fades out before it */
    @Test
    fun a_page_never_scrolls_over_the_logo() {
        var tab by mutableStateOf(KTab.SETTINGS)
        val sub = SubTabUi("tester", true, "active", "52.5", "60", "7.5", .87f, "23", "روز", false, "2026-07-30", "1" to "3")
        show {
            Box(Modifier.size(393.dp, 420.dp).testTag("phone")) {
                MainFrame(tab, {}, onRobot = {}) {
                    when (it) {
                        KTab.SETTINGS -> SettingsContent(SettingsUi("", true, true, "fa", 2, "1.0"), null, SettingsActions(), {})
                        KTab.SUB -> SubscriptionContent(sub, false, SubTabActions())
                        KTab.HOME -> {}
                    }
                }
            }
        }
        fun at(t: String) = rule.onAllNodes(hasText(t), useUnmergedTree = true).fetchSemanticsNodes().minOf { it.positionInRoot.y }
        // both pages begin where the title of the settings does
        val line = at("تنظیمات") - 8f
        // the settings before any scroll: nothing but the background in the first 4 dp under the header
        val blank = picture()
        for ((t, title) in listOf(KTab.SETTINGS to "تنظیمات", KTab.SUB to "اشتراک من")) {
            change { tab = t }
            val still = picture()
            val was = at(title)
            repeat(12) {
                rule.onNodeWithTag("phone").performTouchInput { swipeUp(startY = height * .7f, endY = height * .7f - 24f * density, durationMillis = 60) }
                settle(120)
                val now = picture()
                val gone = (0 until line.toInt() - 1).sumOf { y -> (0 until (393 * 2)).count { x -> still.getPixel(x, y) != now.getPixel(x, y) } }
                assertEquals("$title, swipe $it: the header is as it was", 0, gone)
                // a title or a card on its way out has faded in the first 2 dp of the page, it is not cut in half at the logo. The fade itself grows with the
                // first 14 dp of the way
                if (was - at(title) < 28f) return@repeat
                val bright = (line.toInt() until line.toInt() + 4).maxOf { y -> (0 until (393 * 2)).maxOf { x -> kotlin.math.abs(Color(blank.getPixel(x, y)).green - Color(now.getPixel(x, y)).green) } }
                assertTrue("$title, swipe $it: light at the header's line: $bright", bright < .2f)
            }
            assertTrue("$title was scrolled", at(title) < was - 40f)
        }
    }

    /**
     * the subscription begins like the settings do: its title on the same line, then its parts under each other at one distance. The smallest phone shows all of it without
     * a scroll in both languages; with bigger letters it scrolls, and nothing lies over another part
     */
    @Test
    fun the_subscription_page_reads_from_its_title_down() {
        var tab by mutableStateOf(KTab.SETTINGS)
        var tall by mutableStateOf(640)
        var font by mutableStateOf(1f)
        val sub = SubTabUi("tester", true, "active", "1959", "1960", "0.8", .99f, "23", "روز", false, "2026-07-30", "1" to "3")
        show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                Box(Modifier.size(360.dp, tall.dp)) {
                    MainFrame(tab, {}, onRobot = {}) {
                        when (it) {
                            KTab.SETTINGS -> SettingsContent(SettingsUi("", true, true, LangState.lang, 2, "1.0"), null, SettingsActions(), {})
                            KTab.SUB -> SubscriptionContent(sub, false, SubTabActions())
                            KTab.HOME -> {}
                        }
                    }
                }
            }
        }
        fun top(t: String) = rule.onAllNodes(hasText(tr(t)), useUnmergedTree = true).fetchSemanticsNodes().minBy { it.positionInRoot.y }
        for (lang in listOf("fa", "en")) for (h in listOf(640, 860)) for (f in listOf(1f, 1.3f)) {
            val at = "$lang $h $f"
            change { LangState.lang = lang; rtl = lang == "fa"; tall = h; font = f; tab = KTab.SETTINGS }
            val line = top("تنظیمات").positionInRoot.y
            change { tab = KTab.SUB }
            val title = top("اشتراک من")
            assertEquals("$at: the title of the page, not only of its tab", line, title.positionInRoot.y, .5f)
            val page = title.parent!!
            val scroll = page.config[SemanticsProperties.VerticalScrollAxisRange]
            if (f == 1f) assertEquals("$at: all of it is seen", 0f, scroll.maxValue(), 0f)
            // the lowest edge of everything a part holds, against the first thing of the next one
            val words = listOf("اشتراک من", "KANKI VIP", "زمان باقی‌مانده", "تمدید اشتراک", "پشتیبانی").map { top(it).let { n -> n.positionInRoot.y to n.positionInRoot.y + n.size.height } }
            for ((a, b) in words.zipWithNext()) assertTrue("$at: $words", a.second <= b.first)
        }
    }

    /** more phones than the plan holds: the number turns to the colour of a warning, and only then */
    @Test
    fun too_many_connections_are_shown_as_a_warning() {
        var devices by mutableStateOf<Pair<String, String>?>("1" to "3")
        var counted by mutableStateOf(true)
        val sub = SubTabUi("tester", true, "active", "52.5", "60", "7.5", .87f, "23", "روز", false, "2026-07-30", null)
        show { Box(Modifier.size(393.dp, 760.dp)) { SubscriptionContent(sub.copy(devices = devices, counted = counted), false, SubTabActions()) } }
        fun warned(said: String): Boolean {
            val r = rule.onNode(hasText(said), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val p = picture()
            return (r.top.toInt() until r.bottom.toInt()).any { y -> (r.left.toInt() until r.right.toInt()).any { x -> p.getPixel(x, y) == K.Warn.toArgb() } }
        }
        assertEquals(false, warned("1 از 3"))
        for ((online, max) in listOf("3" to "3", "0" to "1")) { change { devices = online to max }; assertEquals("$online of $max", false, warned("$online از $max")) }
        for ((online, max) in listOf("4" to "3", "12" to "3")) { change { devices = online to max }; assertEquals("$online of $max", true, warned("$online از $max")) }
        change { devices = "6" to "∞" }
        assertEquals("a plan without a limit", false, warned("6"))
    }

    /** the sign of the automatic choice: a globe in the colours of the theme, up to the ring of its disc. The emoji of the phone was blue in every theme and filled half of it */
    @Test
    fun the_automatic_sign_is_a_globe_of_the_theme() {
        var flag by mutableStateOf(NO_FLAG)
        show { Box(Modifier.testTag("sign")) { FlagBadge(flag, 30.dp, K.Frost.copy(alpha = .30f)) } }
        val at = bounds("sign")
        // inside the ring of the disc
        val r = at.width / 2 * .88f
        val dots = (at.top.toInt() until at.bottom.toInt()).flatMap { y -> (at.left.toInt() until at.right.toInt()).map { x -> x to y } }
            .filter { (x, y) -> kotlin.math.hypot(x + .5f - at.center.x, y + .5f - at.center.y) < r }
        fun hsv(c: Int) = FloatArray(3).also { android.graphics.Color.colorToHSV(c, it) }
        for (theme in Themes) {
            change { ThemeState.snap(theme.id); flag = "" }
            val empty = picture()
            change { flag = NO_FLAG }
            val now = picture()
            val full = dots.count { (x, y) -> val a = Color(empty.getPixel(x, y)); val b = Color(now.getPixel(x, y)); kotlin.math.abs(a.red - b.red) + kotlin.math.abs(a.green - b.green) + kotlin.math.abs(a.blue - b.blue) > .05f }
            assertTrue("${theme.id}: $full of ${dots.size} points of the disc", full > dots.size * .9f)
            val own = hsv(theme.gold.toArgb())[0]
            val other = dots.map { (x, y) -> hsv(now.getPixel(x, y)) }.filter { it[1] > .3f && it[2] > .3f }.map { val d = kotlin.math.abs(it[0] - own) % 360f; minOf(d, 360f - d) }.max()
            assertTrue("${theme.id}: a colour $other° from the theme's", other < 35f)
        }
    }

    /** the login button that waits: the turning ring and its words are one group, 8 dp apart, in the very middle of the button both ways */
    @Test
    fun the_waiting_button_is_centred() {
        show { Box(Modifier.size(393.dp, 760.dp)) { LoginContent(TextFieldState("kanki-1-102938475610293847"), null, true, LoginActions()) } }
        val words = rule.onNode(hasText("لطفاً صبر کنید…"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val p = picture()
        // the button's own light surface around the words
        val face = p.getPixel(words.center.x.toInt(), (words.top - 8f).toInt())
        fun near(x: Int, y: Int) = Color(p.getPixel(x, y)).let { c -> val f = Color(face); maxOf(kotlin.math.abs(c.red - f.red), kotlin.math.abs(c.green - f.green), kotlin.math.abs(c.blue - f.blue)) < .3f }
        val y = (words.top - 8f).toInt()
        val left = generateSequence(words.center.x.toInt()) { it - 1 }.takeWhile { it > 0 && near(it, y) }.last()
        val right = generateSequence(words.center.x.toInt()) { it + 1 }.takeWhile { it < p.width && near(it, y) }.last()
        val ring = Rect(words.right + 16f, words.center.y - 18f, words.right + 16f + 36f, words.center.y + 18f) // 8 dp beside the words, 18 dp wide, at 2 px a dp
        assertEquals("the group is in the middle", (left + right) / 2f, (words.left + ring.right) / 2f, 3f)
        val dark = (ring.left.toInt() - 2..ring.right.toInt() + 2).filter { x -> (ring.top.toInt()..ring.bottom.toInt()).any { !near(x, it) } }
        assertTrue("the ring is where it belongs: $dark in $ring", dark.isNotEmpty() && dark.first() >= ring.left - 3 && dark.last() <= ring.right + 3)
        val tall = (ring.top.toInt() - 6..ring.bottom.toInt() + 6).filter { yy -> (ring.left.toInt()..ring.right.toInt()).any { !near(it, yy) } }
        assertTrue("on the line of the words: ${tall.first()}..${tall.last()} in $ring", tall.first() >= ring.top - 3 && tall.last() <= ring.bottom + 3)
    }

    /** the launch screen of Android, the window and the first frame of the app are the dark background of the first theme, in one colour */
    @Test
    fun the_launch_screen_has_the_colour_of_the_app() {
        assertEquals(Themes.first { it.id == "kanki" }.bgMid.toArgb(), rule.activity.getColor(R.color.window_bg))
        for (file in listOf("src/main/res/values/themes.xml", "src/main/res/values-v31/themes.xml")) {
            val colours = Regex("""name="android:(windowBackground|colorBackground|windowSplashScreenBackground)">([^<]+)<""").findAll(java.io.File(file).readText()).map { it.groupValues[2] }.toSet()
            assertEquals(file, setOf("@color/window_bg"), colours)
        }
    }
}
