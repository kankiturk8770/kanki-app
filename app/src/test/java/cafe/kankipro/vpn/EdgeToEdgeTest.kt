package cafe.kankipro.vpn

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** 1.57.4: behind the clock and the three buttons of the phone is the app's own background, in the colour of its theme, never a black bar */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h800dp-mdpi")
class EdgeToEdgeTest {
    init { useSoftKeys() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun up() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear(); rule.mainClock.autoAdvance = false }

    @After fun down() { LangState.lang = "fa"; ThemeState.snap("kanki"); Guide.targets.clear(); Guide.asking = false }

    /** both the theme (the system draws from it before the app does) and the real window leave the bars to the app */
    @Test
    @Suppress("DEPRECATION")
    fun the_window_leaves_the_bars_to_the_app() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val theme = activity.resources.newTheme().apply { applyStyle(R.style.Theme_Kanki, true) }
        val names = intArrayOf(android.R.attr.enforceStatusBarContrast, android.R.attr.enforceNavigationBarContrast).sortedArray()
        val a = theme.obtainStyledAttributes(names)
        assertEquals("no scrim of the system's own", listOf(false, false), names.indices.map { a.getBoolean(it, true) })
        a.recycle()
        for (bar in listOf(android.R.attr.statusBarColor, android.R.attr.navigationBarColor)) {
            val c = theme.obtainStyledAttributes(intArrayOf(bar))
            assertEquals(Color.TRANSPARENT, c.getColor(0, Color.RED))
            c.recycle()
        }
        val cut = theme.obtainStyledAttributes(intArrayOf(android.R.attr.windowLayoutInDisplayCutoutMode))
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS, cut.getInt(0, -1))
        cut.recycle()

        val w = activity.window
        assertEquals(Color.TRANSPARENT to Color.TRANSPARENT, w.statusBarColor to w.navigationBarColor)
        assertFalse(w.isStatusBarContrastEnforced || w.isNavigationBarContrastEnforced)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS, w.attributes.layoutInDisplayCutoutMode)
    }

    /** the last four are drawn over the home page in the same window: a sheet or a dialog brings no bar of its own */
    private enum class Page { SPLASH, LOGIN, UNLOCK, HOME, SETTINGS, SUB, GAMES, SHEET, LOGOUT, RENEWED, GUIDE }

    private val families = listOf(GameFamilyUi("amnezia", "Amnezia", (1..9).map { SheetServer("s$it", "amneziawg", "🇹🇷", "ترکیه", "Amnezia", 50L + it, "direct", no = it) }))

    private fun home() = HomeUi(
        vstate = VState.OFF, hasAccount = true, loading = false, mode = KMode.FILTER, live = LiveUi(), alert = null, countries = emptyList(), pins = emptyList(),
        userGeo = Geo(39.9, 32.8), userIso = "TR", exitIso = null, sheetOpen = false, server = null, cardProto = "xray", cardName = "آلمان 1", cardCity = "فرانکفورت",
        cardRoute = "Reality", cardTunnel = false,
    )

    @Composable
    private fun Show(page: Page): Unit = when (page) {
        Page.SPLASH -> SplashVisual { 1f }
        Page.LOGIN -> KankiBackground(calm = true) { Box(Modifier.safeDrawingPadding()) { LoginContent(TextFieldState(""), null, false, LoginActions()) } }
        Page.UNLOCK -> UnlockVisual { 1f }
        Page.HOME -> KankiBackground { MainFrame(KTab.HOME, {}, {}) { if (it == KTab.HOME) HomeContent(home(), HomeActions()) } }
        Page.SETTINGS -> KankiBackground { MainFrame(KTab.SETTINGS, {}, {}) { } }
        Page.SUB -> KankiBackground { MainFrame(KTab.SUB, {}, {}) { } }
        Page.SHEET -> { Show(Page.HOME); FilterSheet(remember { MutableTransitionState(true) }, families, "amnezia", true, true, true, null, false, { _, _ -> }, {}, {}, { _, _ -> }, {}) }
        Page.LOGOUT -> { Show(Page.SETTINGS); LogoutDialog({}, {}) }
        Page.RENEWED -> { Show(Page.SUB); PurchaseDoneCard(PurchaseDone(PurchaseChange.RENEWED, "142", "1405/11/04")) {} }
        Page.GUIDE -> { Show(Page.HOME); GuideOverlay {} }
        Page.GAMES -> AppPicker("بازی‌ها", "", emptyList(), emptySet(), emptyList(), {}, {}, gamesOnly = true)
    }

    /** on a phone with three buttons: no black behind the bars of any page in any theme, the theme's own hue there, and no line where a bar begins */
    @Test
    fun the_background_reaches_both_edges_of_every_page() {
        var page by mutableStateOf(Page.HOME)
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Box(Modifier.fillMaxSize()) { Show(page) } }
        }
        val top = 40
        val bottom = 48
        // a page that begins to read the bars asks the window for them again, and this window has none: they are given to every page
        fun bars() = rule.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                view,
                WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, top, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bottom)).build(),
            )
        }
        val content = rule.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        for (theme in Themes) for (p in Page.entries) {
            rule.runOnUiThread { ThemeState.snap(theme.id); page = p; Guide.asking = p == Page.GUIDE }
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            bars()
            rule.mainClock.advanceTimeBy(1_200)
            rule.waitForIdle()
            val b = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888).also { rule.runOnUiThread { content.draw(android.graphics.Canvas(it)) } }
            val h = b.height
            if (p in listOf(Page.HOME, Page.SETTINGS, Page.SUB)) Guide.targets.getValue(KTab.HOME.guide).let { assertTrue("$p: the tabs stand above the phone's buttons: $it", it.bottom <= h - bottom) }
            if (p == Page.SHEET) {
                // the sheet's own surface goes on to the very edge of the display, also under the phone's buttons; only what is in it stops above them
                assertEquals("${theme.id}: the sheet ends at the display's edge", h.toFloat(), rule.onNodeWithTag("sheet", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom, .5f)
                val list = rule.onAllNodes(hasScrollAction(), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.height > 60f }
                assertTrue("${theme.id}: the list stands above the phone's buttons: $list of $h", list.isNotEmpty() && list.all { it.bottom <= h - bottom })
            }
            // a column no content reaches: the page's own margin
            fun at(y: Int) = b.getPixel(3, y).let { listOf(Color.red(it), Color.green(it), Color.blue(it)) }
            val hue = listOf(theme.gold.red, theme.gold.green, theme.gold.blue)
            for (y in (0 until top) + (h - bottom until h)) {
                val c = at(y)
                assertTrue("${theme.id} $p: black at $y of $h: $c", c.max() >= 14)
                assertTrue("${theme.id} $p: the theme's hue at $y: $c", c[hue.indexOf(hue.max())] >= c[hue.indexOf(hue.min())] + 4)
                assertTrue("${theme.id} $p: still a dark page at $y: $c", c.max() <= 32)
                // the soft shadow of the bar or the sheet above falls on it, and is a shadow, no black
                val row = (0 until b.width step 3).minOf { x -> b.getPixel(x, y).let { maxOf(Color.red(it), Color.green(it), Color.blue(it)) } }
                assertTrue("${theme.id} $p: black in row $y of $h: $row", row >= 8)
            }
            for (edge in listOf(top, h - bottom)) for (i in 0..2) assertTrue("${theme.id} $p: a line at $edge", abs(at(edge - 2)[i] - at(edge + 2)[i]) <= 2)
        }
    }
}
