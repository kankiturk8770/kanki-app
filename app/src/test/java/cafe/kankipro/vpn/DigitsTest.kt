package cafe.kankipro.vpn

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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

/** 1.56: every number the app shows is written 0-9 with a dot, in Persian as in English; what is typed on a Persian keyboard still works */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-mdpi")
class DigitsTest {
    init { useSoftKeys() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val local = Regex("[۰-۹٠-٩٫٬٪]")

    @Before fun up() { LangState.lang = "fa"; rule.mainClock.autoAdvance = false }

    @After fun down() { LangState.lang = "fa"; Guide.stop() }

    @Test
    fun numbers_become_latin_and_words_stay() {
        assertEquals("1959.2 گیگ، 5%", latinDigits("۱۹۵۹٫۲ گیگ، ۵٪"))
        assertEquals("12,345 · 678", latinDigits("١٢٬٣٤٥ · 678"))
        val was = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("fa-IR"))
            assertEquals("a phone in Persian", "افت 5%", trf("افت %d%%", 5))
            assertEquals("مقدار پنل (1280) کمترین اندازه است؛ این خانه را خالی بگذارید.", mtuError("1200", 1280))
            assertEquals("7.5" to "MB/s", rateParts(7_500_000))
            assertEquals(listOf("00", "00", "02"), clockParts(2))
        } finally { java.util.Locale.setDefault(was) }
    }

    /** no text of the app holds a local digit, whichever screen shows it */
    @Test
    fun no_text_in_the_code_holds_a_local_digit() {
        val token = Regex("\"[^\"\\\\\\n]*(?:\\\\.[^\"\\\\\\n]*)*\"|//[^\\n]*|/\\*[\\s\\S]*?\\*/|'(?:\\\\.[^']*|[^'\\\\])'")
        val files = File("src/main/java/cafe/kankipro/vpn").listFiles { f -> f.name.endsWith(".kt") }!!
        assertTrue(files.size > 40)
        val found = files.flatMap { f -> token.findAll(f.readText()).map { it.value }.filter { it.startsWith("\"") && local.containsMatchIn(it) }.map { "${f.name}: $it" } }
        assertEquals(emptyList<String>(), found)
    }

    /** the real screens, in both languages, with a panel that sends its dates and counts in Persian digits */
    @Test
    fun no_screen_shows_a_local_digit() {
        val now = System.currentTimeMillis()
        val a = Account(
            "u", "Active", "۱۹۵۹٫۲", "۱ / ۳", "۱۴۰۵/۰۸/۲۴ · ۱۸:۲۰", emptyList(), expiresAt = now + 648L * 86_400_000 + 5_000, limitGb = 1960.0, usedGb = .8,
        )
        val servers = listOf(SheetServer("de", "wireguard", "🇩🇪", "آلمان ۲", "WireGuard", 61, "direct", Modes.GameQ(5, 2, 167.0, 20)))
        var page by mutableStateOf(0)
        rule.setContent {
            when (page) {
                0 -> HomeContent(
                    HomeUi(
                        VState.ON, true, false, KMode.GAME, LiveUi({ 74 }, { listOf(74, 75) }, { 1_350_000 }, { 124_000 }, { 754 }), subUi(a, now), null, null, listOf(MapPin(Geo(50.1, 8.7), "DE", true)), null, null,
                        "DE", true, false, server = ServerChipUi("🇩🇪", "آلمان ۲", "فرانکفورت", "wireguard", false),
                    ), HomeActions(),
                )
                1 -> SubscriptionContent(subTabUi(a, now), false, SubTabActions())
                2 -> SettingsContent(SettingsUi("", true, true, LangState.lang, 12, "1.56.0"), null, SettingsActions(), {})
                3 -> GameSheet(MutableTransitionState(true), listOf(GameFamilyUi("wireguard", "WireGuard", servers)), "wireguard", null, true, false, 12, {}, {}, { _, _ -> }, {}, {})
                4 -> GameSheet(MutableTransitionState(true), listOf(GameFamilyUi("wireguard", "WireGuard", servers)), "wireguard", null, true, false, 12, {}, {}, { _, _ -> }, {}, {}, startInSettings = true)
                5 -> GuideOverlay {}
                else -> Column { T("سرور ۱۲ از ۱۷ · ۵٪"); NumT("۷٫۵", 12.sp, K.Text) }
            }
        }
        for (lang in listOf("fa", "en")) for (p in 0..6) {
            rule.runOnUiThread { LangState.lang = lang; page = p; if (p == 5) Guide.start(from = 1) else Guide.stop() }
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(1_500)
            rule.waitForIdle()
            val texts = rule.onAllNodes(SemanticsMatcher("text") { true }, useUnmergedTree = true).fetchSemanticsNodes()
                .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            assertTrue("$lang $p shows numbers: $texts", texts.any { t -> t.any { it in '0'..'9' } })
            assertEquals("$lang $p", emptyList<String>(), texts.filter { local.containsMatchIn(it) })
        }
    }

    @Test
    fun a_persian_keyboard_still_works() {
        assertEquals("1280", mtuDigits("۱۲۸۰"))
        assertEquals("1420", mtuDigits("١٤٢٠"))
        val digits = "48219300123456789012"
        assertEquals(PanelLink.parse(digits), PanelLink.parse(digits.map { '۰' + (it - '0') }.joinToString("")))
    }
}
