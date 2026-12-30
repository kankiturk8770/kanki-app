package cafe.kankipro.vpn

import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.media.ImageReader
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import java.io.File
import kotlin.math.abs

/**
 * 1.57.5: one rule for everything that moves in the app. Every transition lives in Transitions.kt, and whatever comes or goes does it softly both ways: the
 * frames of each of them, and of the real screens that use them, are drawn and compared, and no single frame may make most of the way
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h760dp-mdpi")
class TransitionsTest {
    init { useSoftKeys() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun up() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear(); rule.mainClock.autoAdvance = false }

    @After fun down() { LangState.lang = "fa"; LangState.next = null; ThemeState.snap("kanki"); Guide.stop(); Guide.targets.clear() }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (LangState.en) LayoutDirection.Ltr else LayoutDirection.Rtl) { Box(Modifier.fillMaxSize().background(K.BgMid)) { content() } }
        }
        settle()
    }

    private fun settle(ms: Long = 1_500) { rule.waitForIdle(); rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    /** the screen as light in cells of 6 × 6 pixels, so a letter that moves by one pixel is not a new picture */
    private fun cells(): FloatArray {
        val v = rule.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        lateinit var b: Bitmap
        rule.runOnUiThread { b = drawn(v) }
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val w = b.width / CELL
        val sum = FloatArray(w * (b.height / CELL) * 3)
        for (y in 0 until b.height / CELL * CELL) for (x in 0 until w * CELL) {
            val c = px[y * b.width + x]
            val at = (y / CELL * w + x / CELL) * 3
            for (i in 0..2) sum[at + i] += (c shr (16 - 8 * i) and 255) / 255f / (CELL * CELL)
        }
        return sum
    }

    /** [v] as the phone draws it: through a hardware canvas, which the moving rows of a list need */
    private fun drawn(v: View): Bitmap = ImageReader.newInstance(v.width, v.height, PixelFormat.RGBA_8888, 1).use { reader ->
        val node = RenderNode("film").apply { setPosition(0, 0, v.width, v.height) }
        v.draw(node.beginRecording())
        node.endRecording()
        val renderer = HardwareRenderer().apply { setSurface(reader.surface); setContentRoot(node) }
        try {
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            reader.acquireNextImage().use { image ->
                val plane = image.planes[0]
                Bitmap.createBitmap(plane.rowStride / plane.pixelStride, v.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
            }
        } finally { renderer.destroy() }
    }

    private fun apart(a: FloatArray, b: FloatArray): Float { var d = 0f; for (i in a.indices) d += abs(a[i] - b[i]); return d }

    /**
     * [act], then every frame of [ms]: how much of the whole change each of them makes (percent of the farthest two pictures of it are apart). Nothing may be there in
     * one frame ([most]), and the change is spread over several of them. Everything that breaks the rule is told at the end, not only the first
     */
    private fun soft(what: String, ms: Int = 640, most: Int = 42, act: () -> Unit) {
        val film = mutableListOf(cells())
        act()
        rule.waitForIdle()
        repeat(ms / 16) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); film += cells() }
        val whole = film.maxOf { maxOf(apart(it, film.first()), apart(it, film.last())) }
        val share = film.zipWithNext { a, b -> (apart(a, b) * 100 / whole).toInt() }
        if (whole < 1.2f) hard += "$what changes nothing: $whole"
        else if (share.max() > most || share.count { it > 2 } < 4) hard += "$what: $share"
    }

    private val hard = mutableListOf<String>()

    private fun allSoft() = assertEquals("in one frame", emptyList<String>(), hard)

    private fun set(block: () -> Unit) = rule.runOnUiThread(block)

    // ------------------------------------------------------------------ the rule itself

    /** no file but Transitions.kt builds a transition of its own, and nothing in the app cuts what comes or goes in a frame that changes its size */
    @Test
    fun every_transition_lives_in_one_file() {
        val own = Regex("""\b(AnimatedVisibility|AnimatedContent|Crossfade|SizeTransform|ContentTransform|animateContentSize|animateEnterExit|(fade|slide|scale)(In|Out)\w*|expand\w*(In|Vertically|Horizontally)|shrink\w*(Out|Vertically|Horizontally))\b""")
        val files = File("src/main/java/cafe/kankipro/vpn").listFiles { f -> f.extension == "kt" }.orEmpty()
        assertTrue("${files.size} files", files.size > 30)
        val bad = files.filter { it.name != "Transitions.kt" }.flatMap { f -> f.readLines().withIndex().filter { (_, l) -> own.containsMatchIn(l.substringBefore("//")) }.map { (i, l) -> "${f.name}:${i + 1} ${l.trim()}" } }
        assertEquals(emptyList<String>(), bad)
        val shared = files.single { it.name == "Transitions.kt" }.readText()
        assertTrue("nothing is cut while it changes", !Regex("""SizeTransform\((?!clip = false)""").containsMatchIn(shared))
        assertEquals("what comes with a transition goes with one", Regex("""\benter = """).findAll(shared).count(), Regex("""\bexit = """).findAll(shared).count())
    }

    /** every shared transition, alone: it comes softly and it goes softly */
    @Test
    fun whatever_comes_or_goes_does_it_softly() {
        var on by mutableStateOf(false)
        var which by mutableStateOf("")
        val white = @Composable { w: Int, h: Int -> Box(Modifier.padding(8.dp).size(w.dp, h.dp).background(Color.White)) }
        // a frame that is empty on one side and white on the other
        val half = @Composable { it: Boolean -> Column { white(if (it) 200 else 40, 60) } }
        val all: Map<String, @Composable () -> Unit> = mapOf(
            "Appear" to { Appear(on) { white(200, 60) } },
            "Unfold" to { Unfold(on) { white(200, 90) } },
            "TextFade" to { TextFade(on, label = "t") { T(if (it) "در حال اتصال" else "آماده", size = 34.sp, maxLines = 1) } },
            "PickText" to { val lit = picked(on); PickText({ lit.value }) { T("ترکیه ترکیه", size = 40.sp, color = if (it) K.Gold else K.Sub) } },
            "Swap" to { Swap(on, Modifier.size(260.dp, 90.dp), "s") { half(it) } },
            "PageTurn" to { PageTurn(if (on) 1 else 0, Modifier.size(260.dp, 90.dp)) { half(it == 1) } },
            "Overlay" to { Overlay(on) { white(300, 300) } },
            "cardPop" to { Overlay(on) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Box(Modifier.cardPop(this@Overlay)) { white(300, 300) } } } },
            "Hover" to { Box(Modifier.padding(60.dp)) { Hover(on) { white(200, 60) } } },
            "Banner" to { Banner(if (on) "a" else null, { it }, Modifier.fillMaxWidth().height(200.dp)) { white(300, 60) } },
            "StageFade" to { StageFade(on) { if (it) white(300, 300) else white(60, 60) } },
            "Curtain" to { Curtain(!on, cover = { Box(Modifier.fillMaxSize().background(Color.Black)) }) { white(300, 300) } },
            "Segmented" to { Box(Modifier.padding(20.dp)) { Segmented(listOf(SegItem("a", "یک"), SegItem("b", "دو")), if (on) "b" else "a") { } } },
        )
        show { key(which) { all[which]?.invoke() } }
        for (name in all.keys) {
            set { on = false; which = name }
            settle()
            soft("$name comes") { set { on = true } }
            settle()
            soft("$name goes") { set { on = false } }
        }
        allSoft()
    }

    // ------------------------------------------------------------------ the real screens

    private fun tap(t: String) = rule.onAllNodes(hasText(tr(t)), useUnmergedTree = true)[0].performClick()

    /** login: a code that is written, taken away or comes from the clipboard, the button that waits, and the other language */
    @Test
    fun the_login_page_changes_softly() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val state = AppState.from(rule.activity.application)
        show { Box(Modifier.fillMaxSize().turnover(LangState.next, state::setLang)) { LoginScreen(state) } }
        rule.onNodeWithTag("code", useUnmergedTree = true).performClick()
        settle()
        // the letters themselves are there as they are written; the card, the hint and the two buttons are not
        soft("the first letter", most = 60) { rule.onNodeWithTag("code", useUnmergedTree = true).performTextInput("1") }
        soft("the button waits") { set { state.loading = true } }
        soft("the button is back") { set { state.loading = false } }
        settle()
        soft("the field is empty again", most = 60) { rule.onNodeWithContentDescription(tr("پاک کردن")).performClick() }
        settle()
        soft("English") { tap("EN") }
        settle()
        assertEquals("en", LangState.lang)
        assertEquals(null, LangState.next)
        allSoft()
    }

    private fun server(node: String, side: String, ping: Long, proto: String) = SheetServer(node, proto, "🇩🇪", "آلمان", protoLabel(proto), ping, side)

    /** the server list: a protocol, a side, another server and the settings behind it */
    @Test
    fun the_server_sheet_changes_softly() {
        val fams = listOf(
            GameFamilyUi("amnezia", "Amnezia", List(5) { server("a$it", if (it > 2) "tunnel" else "direct", 60L + 40 * it, if (it > 2) "amneziawg" else "amneziawg-direct") }),
            GameFamilyUi("wireguard", "WireGuard", listOf(server("w", "tunnel", 81, "wireguard"))),
        )
        var pick by mutableStateOf<String?>(null)
        val open = MutableTransitionState(false)
        show { Lingering(true) { GameSheet(open, fams, "amnezia", pick, currentAuto = pick == null, busy = false, gameCount = 1, onPickGames = {}, onFamilyShown = {}, onPick = { _, _ -> }, onFastest = {}, onClose = {}) } }
        soft("the sheet comes", most = 70) { set { open.targetState = true } }
        settle()
        soft("another server") { set { pick = "a1|amneziawg-direct" } }
        soft("automatic again") { set { pick = null } }
        // a list is another one at once, nothing of the old one is left behind it (that is what was asked for); the new one lights up softly from a third
        soft("a side", most = 100) { rule.onNodeWithTag("side_tunnel").performClick() }
        settle()
        soft("another protocol", most = 100) { tap("WireGuard") }
        settle()
        soft("the sheet goes", most = 70) { set { open.targetState = false } }
        allSoft()
    }

    /** the page of the apps: the list that is ready, one that is chosen, and the others behind the games */
    @Test
    fun the_list_of_the_apps_changes_softly() {
        val icon = androidx.compose.ui.graphics.ImageBitmap(48, 48)
        var apps by mutableStateOf<List<AppItem>?>(null)
        var picked by mutableStateOf(listOf<String>())
        show { AppPicker("بازی‌ها", "کدام بازی‌ها از کانکی رد شوند", apps, setOf("g.one"), picked, { }, {}, gamesOnly = true) }
        soft("the list is ready") { set { apps = listOf(AppItem("g.one", "بازی یک", icon), AppItem("b.two", "برنامه دو", icon), AppItem("c.three", "برنامه سه", icon)) } }
        soft("one is chosen") { set { picked = listOf("g.one") } }
        soft("all of them") { tap("افزودن بازی") }
        settle()
        soft("a search") { rule.onNode(hasSetTextAction()).performTextInput("دو") }
        allSoft()
    }

    /** the subscription page: its numbers come into the places that wait for them, and a new number takes the place of the old one softly */
    @Test
    fun the_subscription_page_fills_softly() {
        var ui by mutableStateOf<SubTabUi?>(null)
        show { SubscriptionContent(ui, refreshing = false, SubTabActions()) }
        val full = SubTabUi(
            name = "tester", active = true, status = "active", gbLeft = "52.5", gbLimit = "60", gbUsed = "7.5", gbFrac = .87f, timeLeft = "23", timeUnit = "روز", timeLow = false,
            expiry = "2026-07-30", devices = "1" to "3",
        )
        soft("the numbers come") { set { ui = full } }
        settle()
        soft("almost empty") { set { ui = full.copy(gbLeft = "0.4", gbUsed = "59.6", gbFrac = .01f) } }
        allSoft()
    }

    /** the settings: another theme, the list of the DNS servers and the hint under an address that is wrong */
    @Test
    fun the_settings_change_softly() {
        show { ThemeState.Animate(); SettingsContent(SettingsUi("", true, true, "fa", 2, "1.0"), null, SettingsActions(setTheme = { ThemeState.set(it) }), {}) }
        soft("another theme") { tap("Gold Matte") }
        soft("the first theme") { tap("Kanki Default") }
        settle()
        // every row below it glides down, so many letters are somewhere else in each frame: here it only counts that it is spread over many
        soft("DNS opens", most = 90) { tap("DNS") }
        settle()
        soft("DNS closes", most = 90) { tap("DNS") }
        allSoft()
    }

    /** the whole app over its own state: the three tabs, the two modes, a short notice here and there, both panels, the card of a purchase and the question of the robot */
    @Test
    fun the_main_screen_changes_softly() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()
        val s = AppState.from(rule.activity.application)
        s.guideDone = true
        s.account = augment(SubscriptionApi.parse(html, "https://panel.example.com"))
        show { MainScreen(s) {} }
        settle()
        soft("the notice in the place of the readings") { set { s.toast = "انتخاب شد" } }
        soft("the readings again") { set { s.toast = null } }
        soft("the other mode") { set { s.changeMode(if (s.mode == KMode.GAME) KMode.FILTER else KMode.GAME) } }
        settle(4_000)
        for (t in listOf(KTab.SETTINGS, KTab.SUB)) {
            soft("$t") { set { s.tab = t } }
            settle()
        }
        soft("a notice over a tab") { set { s.toast = "کد اشتراک کپی شد" } }
        settle(4_000)
        soft("home") { set { s.tab = KTab.HOME } }
        settle()
        for ((name, panel) in listOf<Pair<String, (Boolean) -> Unit>>("the servers" to { s.filterSheet = it }, "the games" to { s.gameSheet = it })) {
            soft("$name come", most = 70) { set { panel(true) } }
            settle()
            soft("$name go", most = 70) { set { panel(false) } }
            settle()
        }
        soft("a purchase") { set { s.purchaseDone = PurchaseDone(PurchaseChange.entries.first(), "60", "2026-07-30") } }
        settle()
        soft("the purchase is closed") { set { s.purchaseDone = null } }
        settle()
        soft("the robot asks") { set { Guide.asking = true } }
        settle()
        soft("the robot is answered") { set { Guide.asking = false } }
        HyEngine.down(rule.activity)
        allSoft()
    }

    private companion object { const val CELL = 6 }
}
