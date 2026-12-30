package cafe.kankipro.vpn

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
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

/** 1.55.1: the interface faults reported on 1.55.0, each on the real composables at the smallest phone's size */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class PolishTest {
    init { useSoftKeys() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun up() { LangState.lang = "fa"; ThemeState.set("kanki"); rule.mainClock.autoAdvance = false }

    @After fun down() { LangState.lang = "fa"; Guide.stop(); Guide.targets.clear() }

    private fun show(en: Boolean = false, content: @Composable () -> Unit) {
        LangState.lang = if (en) "en" else "fa"
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (en) LayoutDirection.Ltr else LayoutDirection.Rtl, content = content)
        }
        settle()
    }

    private fun settle(ms: Long = 1_000) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    /** a state change from the test, then the frames that show it */
    private fun change(ms: Long = 400, block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle(); settle(ms) }

    private fun count(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size

    /** 3 seconds in Persian is 00:00:03 from left to right, and no second makes it wider or narrower */
    @Test
    fun the_timer_reads_left_to_right_and_never_moves() {
        var sec by mutableStateOf(3L)
        show { Box(Modifier.fillMaxSize()) { Box(Modifier.testTag("clock")) { ClockT(sec, 15.sp, K.Text) } } }
        val zeros = rule.onAllNodesWithText("00", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot.left }
        val seconds = rule.onNodeWithText("03", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left
        assertEquals("hours and minutes", 2, zeros.size)
        assertTrue("the seconds are on the right: $zeros $seconds", zeros.all { it < seconds })
        val width = rule.onNodeWithTag("clock").getBoundsInRoot().width
        for (s in listOf(11L, 48L, 71L, 4_000L, 40_088L)) {
            change(50) { sec = s }
            assertEquals("$s", width.value, rule.onNodeWithTag("clock").getBoundsInRoot().width.value, .01f)
        }
        assertEquals(listOf("11", "08", "08"), clockParts(40_088L))
    }

    /**
     * the code of an error is small and under its words, on the smallest phone and at the largest letters: never over the words, the button or the ×, and the
     * message is still wholly on the map, above Connect
     */
    @Test
    fun a_support_code_crowds_nothing() {
        var said by mutableStateOf<RobotAlert?>(null)
        var font by mutableStateOf(1f)
        var en by mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (en) LayoutDirection.Ltr else LayoutDirection.Rtl, LocalDensity provides Density(LocalDensity.current.density, font)) {
                MainFrame(KTab.HOME, onTab = {}, onRobot = {}) {
                    if (it == KTab.HOME) HomeContent(HomeUi(
                        vstate = VState.OFF, hasAccount = true, loading = false, mode = KMode.FILTER, live = LiveUi(), alert = said, countries = emptyList(), pins = emptyList(),
                        userGeo = null, userIso = "IR", sheetOpen = false,
                    ), HomeActions())
                }
            }
        }
        settle()
        fun box(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun words(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot
        for (english in listOf(false, true)) for (f in listOf(1f, 1.3f, 2f)) for (text in listOf(CONNECT_FAILED, CERT_FAILED)) {
            change(1_000) { said = null }
            change(1_500) { en = english; LangState.lang = if (english) "en" else "fa"; font = f; said = robotAlertFor(null, 0, text, "x", "K-103") }
            val at = "$english ×$f $text"
            val code = box("code_mark")
            val line = words(alertWords(text))
            val button = words(tr("اتصال خودکار"))
            val close = words("✕")
            assertTrue("$at: under its words $line $code", code.top >= line.bottom - 1f)
            for (r in listOf(button, close)) assertTrue("$at: $code beside $r", !code.overlaps(r) && !line.overlaps(r))
            assertTrue("$at: one small line", code.height <= 20 * rule.density.density * f)
            assertTrue("$at: on the screen", code.left >= 0f && code.right <= screen.right && code.width > 20 * rule.density.density)
            assertTrue("$at: above Connect", code.bottom <= Guide.targets.getValue("connect").top)
            assertEquals("the whole code", 1, count(trf("کد: %s", ltr("K-103"))))
        }
        // news that is no error has none
        change(1_500) { said = RobotAlert("low", 1, "حجم اشتراک شما رو به اتمام است", action = "تمدید", actionId = "buy") }
        assertEquals(0, rule.onAllNodesWithTag("code_mark", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    private fun server(node: String, side: String, ping: Long, name: String = "آلمان · فرانکفورت", proto: String = "wireguard") =
        SheetServer(node, proto, "🇩🇪", name, protoLabel(proto), ping, side)

    @Composable
    private fun GameOf(families: List<GameFamilyUi>, init: String, settings: Boolean = false, mtu: MtuStore = MtuStore(), onClose: () -> Unit = {}) = GameSheet(
        remember { MutableTransitionState(true) }, families, init, null, currentAuto = true, busy = false, gameCount = 1, onPickGames = {}, onFamilyShown = {},
        onPick = { _, _ -> }, onFastest = {}, onClose = onClose, startInSettings = settings, mtu = mtu,
    )

    /** the row of the automatic pick shows the best ping of the servers below it, not of the ones the filter hides */
    @Test
    fun the_automatic_rows_ping_is_the_best_of_the_shown_side() {
        val servers = listOf(server("a", "direct", 70), server("b@tunnel", "tunnel", 224), server("c@tunnel", "tunnel", 251))
        var filter by mutableStateOf(false)
        val open = MutableTransitionState(true)
        show {
            if (filter) FilterSheet(open, listOf(GameFamilyUi("amnezia", "Amnezia", servers)), "amnezia", true, true, true, null, false, { _, _ -> }, {}, {}, { _, _ -> }, {})
            else GameSheet(open, listOf(GameFamilyUi("wireguard", "WireGuard", servers)), "wireguard", null, true, false, 1, {}, {}, { _, _ -> }, {}, {})
        }
        for (sheet in listOf(false, true)) {
            change(1_000) { filter = sheet }
            assertEquals("the best of all, and its own card", 2, count("70 ms"))
            rule.onAllNodesWithText("تانل")[0].performClick()
            settle()
            assertEquals("no direct ping above the tunnels", 0, count("70 ms"))
            assertEquals(2, count("224 ms"))
        }
    }

    /**
     * WireGuard has no direct config: that side is there, pale, and a tap on it does nothing, also for the finger that chose it in another protocol; the sheet never
     * changes its height
     */
    @Test
    fun a_side_without_servers_cannot_be_chosen() {
        show { GameOf(listOf(GameFamilyUi("amnezia", "Amnezia", List(6) { server("a$it", "direct", 60L + it, proto = "amneziawg-direct") }), GameFamilyUi("wireguard", "WireGuard", listOf(server("w", "tunnel", 81)))), "wireguard") }
        val top = rule.onNodeWithText("گیمینگ").getBoundsInRoot().top
        assertEquals(1, count("بهترین سرور برای بازی"))
        rule.onNodeWithTag("side_direct").assertIsNotEnabled().performClick()
        settle()
        rule.onNodeWithTag("side_all").assertIsSelected()
        assertEquals("the list is as it was", listOf(1, 2), listOf(count("بهترین سرور برای بازی"), count("81 ms")))
        rule.onNodeWithText("Amnezia").performClick()
        settle()
        rule.onNodeWithTag("side_tunnel").assertIsNotEnabled()
        rule.onNodeWithTag("side_direct").assertIsEnabled().performClick()
        settle()
        rule.onNodeWithTag("side_direct").assertIsSelected()
        rule.onNodeWithText("WireGuard").performClick()
        settle()
        rule.onNodeWithTag("side_all").assertIsSelected()
        assertEquals("not an empty list", 1, count("بهترین سرور برای بازی"))
        rule.onNodeWithText("Amnezia").performClick()
        settle()
        rule.onNodeWithTag("side_direct").assertIsSelected()
        assertEquals("six servers or one: the same height", top.value, rule.onNodeWithText("گیمینگ").getBoundsInRoot().top.value, .01f)
    }

    /** a long English name stays on one line in its card */
    @Test
    fun a_server_name_is_one_line_in_english() {
        val long = "United Arab Emirates · Frankfurt am Main · VLESS"
        show(en = true) { GameOf(listOf(GameFamilyUi("amnezia", "Amnezia", listOf(server("a", "tunnel", 61, long, "amneziawg"), server("b", "tunnel", 70, "Turkey", "amneziawg")))), "amnezia") }
        val one = rule.onNodeWithText("Turkey").getBoundsInRoot().height
        assertTrue(rule.onNodeWithText(long).getBoundsInRoot().height <= one + 1.dp)
    }

    /** MTU: the keyboard neither closes nor covers the sheet, a wrong number is never saved, and the right one only by «save» */
    @Test
    fun the_mtu_fields_live_with_the_keyboard() {
        val set = mutableListOf<Pair<String, String>>()
        var closed = 0
        lateinit var view: android.view.View
        val fams = listOf(GameFamilyUi("amnezia", "Amnezia", listOf(server("a", "direct", 60, proto = "amneziawg-direct"))), GameFamilyUi("wireguard", "WireGuard", listOf(server("w", "tunnel", 81))))
        show {
            view = LocalView.current
            GameOf(fams, "amnezia", settings = true, MtuStore(get = { "" }, set = { p, v -> set.add(p to v) }, panel = { 1420 })) { closed++ }
        }
        val save = "ذخیره تغییرات"
        assertEquals("an empty box says that nothing is needed", 2, count("پیش‌فرض"))
        rule.onNodeWithTag("mtu_wireguard").performClick()
        settle()
        // the keyboard: the lower 280 dp of the 640
        val kb = 280
        val px = (kb * view.resources.displayMetrics.density).toInt()
        fun keyboard(h: Int) = rule.runOnUiThread {
            androidx.core.view.ViewCompat.dispatchApplyWindowInsets(view, androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.of(0, 0, 0, h)).build())
        }
        keyboard(px)
        settle()
        assertEquals("the sheet is still open", 0, closed)
        val field = rule.onNodeWithTag("mtu_wireguard").getBoundsInRoot()
        assertTrue("the field is above the keyboard: $field", field.bottom.value <= 640 - kb && field.top.value >= 0f)

        rule.onNodeWithTag("mtu_wireguard").performTextInput("۹۹۹۹")
        settle()
        assertEquals(1, count("عددی بین 1280 تا 1419 بنویسید، یا خالی بگذارید."))
        rule.onNodeWithText(save).assertIsNotEnabled().performClick()
        settle()
        assertTrue("a wrong number is not saved", set.isEmpty())
        // a tap outside while typing only puts the keyboard away; without it, the sheet closes as always
        fun outside() { rule.onRoot().performTouchInput { click(Offset(20f, 20f)) }; settle() }
        outside()
        assertEquals(0, closed)
        keyboard(0)
        settle()
        outside()
        assertEquals(1, closed)
        assertEquals("the engine's own least, and the panel's value the most", listOf(null, null, true, true, true),
            listOf(mtuError("", 1420), mtuError("1280", 1420), mtuError("1420", 1420) != null, mtuError("1279", null) != null, mtuError("1501", null) != null))
        // the panel is at the least already: one clear answer for every number, and empty is right
        assertEquals(List(3) { "این اندازه کمتر نمی‌شود؛ این خانه را خالی بگذارید." }, listOf("1200", "1280", "1400").map { mtuError(it, 1280) })
        assertEquals(null, mtuError("", 1280))
        assertEquals("1280", mtuDigits("۱۲۸۰ x"))
    }

    @Test
    fun a_right_mtu_is_saved_for_the_whole_family_only_on_save() {
        val set = mutableListOf<Pair<String, String>>()
        show {
            GameOf(listOf(GameFamilyUi("amnezia", "Amnezia", listOf(server("a", "direct", 60, proto = "amneziawg-direct")))), "amnezia", settings = true,
                mtu = MtuStore(get = { "" }, set = { p, v -> set.add(p to v) }, panel = { 1420 }))
        }
        val save = rule.onNodeWithText("ذخیره تغییرات")
        save.assertIsNotEnabled()
        rule.onNodeWithTag("mtu_amnezia").performTextInput("1280")
        settle()
        assertTrue("typing alone saves nothing", set.isEmpty())
        save.assertIsEnabled()
        save.performClick()
        settle()
        assertEquals(setOf("amneziawg" to "1280", "amneziawg-direct" to "1280"), set.toSet())
        assertEquals(1, count("ذخیره شد؛ از اتصال بعدی اعمال می‌شود."))
        save.assertIsNotEnabled()
    }

    /** Settings and back: the home screen is the same one, at the same place, and neither hidden tab takes a touch */
    @Test
    fun tabs_stay_alive_and_come_back_in_place() {
        var tab by mutableStateOf(KTab.HOME)
        val made = mutableMapOf<KTab, Int>()
        val taps = mutableListOf<KTab>()
        val live = mutableMapOf<KTab, Boolean>()
        show {
            MainFrame(tab, onTab = { tab = it }, onRobot = {}) { t ->
                remember { made[t] = (made[t] ?: 0) + 1; t }
                live[t] = LocalShown.current
                Column(Modifier.fillMaxSize().guideTarget("page_$t")) { Box(Modifier.size(200.dp).pressable { taps.add(t) }.testTag("$t")) }
            }
        }
        assertEquals("all three are ready before the first switch", KTab.entries.associateWith { 1 }, made)
        val at: Rect = Guide.targets.getValue("page_HOME")
        fun press() { rule.onNodeWithTag("$tab").performClick(); settle(400) }
        press()
        for (to in listOf(KTab.SETTINGS, KTab.HOME, KTab.SUB, KTab.HOME)) {
            rule.onNodeWithText(to.title).performClick()
            settle(400)
            assertEquals(to, tab)
            assertEquals("only the page in front runs its animations", KTab.entries.associateWith { it == to }, live)
            press()
        }
        assertEquals(listOf(KTab.HOME, KTab.SETTINGS, KTab.HOME, KTab.SUB, KTab.HOME), taps)
        assertEquals("nothing was built again", KTab.entries.associateWith { 1 }, made)
        assertEquals("the guide's light still finds it", at, Guide.targets.getValue("page_HOME"))
    }

    /** the content of every tab ends above the raised Home button */
    @Test
    fun no_page_reaches_behind_the_home_button() {
        var tab by mutableStateOf(KTab.SETTINGS)
        show { MainFrame(tab, onTab = { tab = it }, onRobot = {}) { t -> Box(Modifier.fillMaxSize().testTag("$t")) } }
        for (t in KTab.entries) {
            change { tab = t }
            val orb = Guide.targets.getValue(KTab.HOME.guide).top / rule.density.density
            assertTrue("$t", rule.onNodeWithTag("$t").getBoundsInRoot().bottom.value <= orb + .5f)
        }
    }

    @Test
    fun the_guides_first_step_has_no_way_back() {
        Guide.start()
        show { Box(Modifier.fillMaxSize()) { GuideOverlay {} } }
        assertEquals(0, count("قبلی"))
        rule.onNodeWithText("بعدی").performClick()
        settle()
        assertEquals(1, Guide.step)
        assertEquals(1, count("قبلی"))
        rule.onNodeWithText("قبلی").performClick()
        settle()
        assertEquals(0, count("قبلی"))
    }

    /** the app's real state behind the real screen: the button, the card and the quick sheet say one thing, and the sheet's gear opens the mode's settings */
    @Test
    fun the_whole_home_screen_follows_the_connection() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()
        fun link(name: String, host: String, via: String, group: String) =
            """{"name":"$name","link":"vless://11111111-2222-3333-4444-555555555555@$host:443?security=tls&type=tcp#x","via":"$via","group":"$group"}"""
        val s = AppState.from(rule.activity.application)
        s.guideDone = true
        s.account = augment(SubscriptionApi.parse(html.replace("\"xray\":null",
            "\"xray\":[${link("🇩🇪 Germany · VLESS", "de.example.com", "direct", "de:1")},${link("🇹🇷 Turkey · VLESS", "tr.example.com", "direct", "tr:1")}]"), "https://panel.example.com"))
        val de = s.account!!.xrayById.entries.single { "de.example.com" in it.value.link }.key
        s.node = de
        s.proto = "xray"
        s.setFilter(false, de, null)
        show { MainScreen(s) {} }
        assertEquals("ready, and only there", 1, count("آماده"))
        val words = listOf("آماده", "در حال اتصال", "اتصال پایدار", "در حال قطع")
        for ((state, word) in listOf(VState.CONNECTING to "در حال اتصال", VState.ON to "اتصال پایدار", VState.DISCONNECTING to "در حال قطع", VState.OFF to "آماده")) {
            change { s.vstate = state }
            assertTrue("$state", count(word) >= 1)
            for (other in words - word) assertEquals("$state never shows «$other»", 0, count(other))
        }
        // «selected; tap the middle button» goes with the tap itself, and with any sheet that opens
        change(100) { s.toast = "hint" }
        rule.onNodeWithText("اتصال").performClick()
        assertEquals(null, s.toast)
        change(100) { s.toast = "hint"; s.pickerOpen = true }
        assertEquals(null, s.toast)
        change { s.pickerOpen = false }
        // the time starts at zero as the screen says «connected», though the engine was up 3 s earlier for its checks; a tunnel the tile started keeps its age
        val since = VpnEngine::class.java.getDeclaredField("connectedAt").apply { isAccessible = true }
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(10))
        since.setLong(VpnEngine, android.os.SystemClock.elapsedRealtime() - 3_000)
        val seen = mutableListOf<Long?>()
        // in one go: the watch over the engine would see that none really runs here
        rule.runOnUiThread { for (v in listOf(VState.CONNECTING, VState.ON, VState.OFF, VState.ON, VState.OFF)) { s.vstate = v; seen.add(s.shownSec()) } }
        assertEquals(listOf(null, 0L, null, 3L, null), seen)
        since.setLong(VpnEngine, 0L)
        // the card's own sheet: the same shell as the mode's, and its gear opens the mode's settings
        change(800) { s.pickerProto = "xray"; s.pickerOpen = true }
        assertEquals(1, count("سرورهای Xray"))
        assertEquals(1, rule.onAllNodesWithContentDescription("پینگ دوباره").fetchSemanticsNodes().size)
        rule.onNodeWithContentDescription("تنظیمات").performClick()
        settle()
        assertEquals(0, count("سرورهای Xray"))
        assertEquals(1, count("اتصال خودکار از بین این‌ها می‌گردد"))
        rule.onNodeWithContentDescription("بستن").performClick()
        settle()
        assertTrue(!s.filterSheet && !s.sheetSettings)
        // a short notice of the home page stands in the place of the readings; on another tab and over a sheet it floats
        fun there(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
        change(400) { s.toast = "hint" }
        assertEquals("in the readings' own frame", listOf(1, 0, 0), listOf(there("notice"), there("toast"), count("دانلود")))
        settle(2_000)
        assertEquals("gone after two seconds, the readings are back", listOf(0, 0, 1), listOf(there("notice"), there("toast"), count("دانلود")))
        change(400) { s.filterSheet = true }
        change(400) { s.toast = "hint" }
        assertEquals("over a sheet", listOf(0, 1), listOf(there("notice"), there("toast")))
        change { s.filterSheet = false; s.toast = null }
        // how many are connected: a number of an hour ago or of another state is not shown and then swapped before one's eyes; until the panel answers it is on its way
        s.account = s.account!!.copy(connections = "3 / 3")
        s.usageRead = null
        change(100) { s.tab = KTab.SUB }
        repeat(20) { settle(32); assertEquals("frame $it", listOf(0, 1), listOf(count("3 از 3"), there("counting"))) }
        change(400) { s.account = s.account!!.copy(connections = "1 / 3"); s.usageRead = s.vstate to android.os.SystemClock.elapsedRealtime() }
        assertEquals(listOf(1, 0), listOf(count("1 از 3"), there("counting")))
        change(400) { s.toast = "copied" }
        assertEquals("on the other tabs above the bottom bar", listOf(0, 1), listOf(there("notice"), there("toast")))
        // the subscription page's numbers are the panel's own
        assertEquals(1, count("7.5"))
        HyEngine.down(rule.activity)
    }

    /**
     * not connected, automatic: while the pings of the Xray servers come in again the best one is now this server, now that one. The card promises none of them, it says
     * «automatic» in every frame; one that was picked by hand is named, and it is the very one the button connects to. «Ready» stays in every frame
     */
    @Test
    fun the_ready_state_never_leaves_while_servers_are_measured() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()
        fun link(name: String, host: String) = """{"name":"$name","link":"vless://11111111-2222-3333-4444-555555555555@$host:443?security=tls&type=tcp#x","via":"direct","group":"$host"}"""
        val s = AppState.from(rule.activity.application)
        s.guideDone = true
        s.account = augment(SubscriptionApi.parse(html.replace("\"xray\":null", "\"xray\":[${link("🇹🇷 Turkey · 1", "tr.example.com")},${link("HEL9 · 7", "new.example.com")}]"), "https://panel.example.com"))
        fun id(host: String) = s.account!!.xrayById.entries.single { host in it.value.link }.key
        val (turkey, unknown) = listOf("tr.example.com", "new.example.com").map { id(it) }
        s.node = turkey; s.proto = "xray"
        s.changeMode(KMode.FILTER)
        s.setFilter(true, "", null)
        s.locateNodes()
        show { MainScreen(s) {} }
        fun steady(what: String, name: String, act: () -> Unit) {
            rule.runOnUiThread(act); rule.waitForIdle()
            repeat(75) {
                rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
                assertTrue("$what, frame $it: ready", count("آماده") >= 1)
                if (s.filterAuto) assertEquals("$what, frame $it: no server is promised", listOf(0, 0), listOf(count("ترکیه 1 · Xray"), count("HEL9 1 · Xray")))
                val pill = rule.onNodeWithTag("pill", useUnmergedTree = true).fetchSemanticsNode()
                assertTrue("$what, frame $it: ${pill.boundsInRoot}", pill.boundsInRoot.width > 40f && pill.boundsInRoot.height > 14f)
            }
            assertEquals("$what: ${s.shownPick()}", 1, count(name))
        }
        val auto = "اتصال خودکار · بهترین مسیر"
        s.pings["$unknown/xray"] = 40
        steady("the last server does not answer at first, one without a country does", auto) { s.keepPing("$turkey/xray", -1) }
        steady("then it answers", auto) { s.keepPing("$turkey/xray", 30) }
        steady("picked by hand", "HEL9 1 · Xray") { s.lockPick(unknown, "xray") }
        // a connection to it and its end, then the pings again
        change { s.vstate = VState.ON }
        change(300) { s.vstate = VState.OFF }
        steady("after the end of a connection", "HEL9 1 · Xray") { s.keepPing("$unknown/xray", 70) }
        steady("the pick has left the subscription", "انتخاب سرور · Xray") { s.account = s.account!!.copy(configs = s.account!!.configs.filter { it.node != unknown }) }
        HyEngine.down(rule.activity)
    }
}
