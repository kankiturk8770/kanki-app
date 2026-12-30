package cafe.kankipro.vpn

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 1.55: the English screens hold no Persian (texts, countries, cities) and the app has exactly its four themes */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LocaleThemeTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val persian = Regex("[\\u0600-\\u06FF]")

    private fun newState(): AppState {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        return AppState.from(app)
    }

    @After fun down() { LangState.lang = "fa"; ThemeState.set("kanki") }

    /** every Persian literal of the app's own code has an English entry; a text added without one fails here */
    @Test
    fun every_persian_text_has_an_english_one() {
        // these files carry their own English next to the Persian (guide steps, country and city names)
        val own = setOf("I18n.kt", "Guide.kt", "Names.kt")
        // the language's own name and marks read from the panel
        val data = setOf("فارسی", "(تانل)", "\$p (تانل)", "∞ / نامحدود")
        val token = Regex("\"\"\"[\\s\\S]*?\"\"\"+|\"[^\"\\\\\\n]*(?:\\\\.[^\"\\\\\\n]*)*\"|//[^\\n]*|/\\*[\\s\\S]*?\\*/|'(?:\\\\.[^']*|[^'\\\\])'")
        val files = File("src/main/java/cafe/kankipro/vpn").listFiles { f -> f.name.endsWith(".kt") && f.name !in own }!!
        assertTrue("the sources are found", files.size > 40)
        LangState.lang = "en"
        val missing = files.flatMap { f ->
            token.findAll(f.readText()).map { it.value }
                .filter { it.startsWith("\"") && !it.startsWith("\"\"\"") }
                .map { it.drop(1).dropLast(1) }
                .filter { persian.containsMatchIn(it) && it !in data && tr(it) == it }
                .map { "${f.name}: $it" }.toList()
        }
        assertEquals(emptyList<String>(), missing.distinct())
    }

    /** the user has a code and servers, nothing else: no text, in either language, names the panel, the core, a status code or a certificate */
    @Test
    fun no_text_speaks_of_what_lies_behind_the_app() {
        val inside = Regex("پنل|هسته|واسط|سرآیند|رمزشده|گواهی|کانفیگ سرور|\\b(panel|core|relay|certificate|JSON|HTML|HTTP|TLS|KANKI_\\w+|[45]0\\d)\\b", RegexOption.IGNORE_CASE)
        val comment = Regex("(?m)^\\s*(//|\\*|/\\*).*$|\\s//\\s.*$")
        val literal = Regex("\"([^\"\\\\\\n]*(?:\\\\.[^\"\\\\\\n]*)*)\"")
        val files = File("src/main/java/cafe/kankipro/vpn").listFiles { f -> f.name.endsWith(".kt") }!!
        val both = setOf("I18n.kt", "Guide.kt") // here the English is written beside the Persian
        val texts = files.flatMap { f -> literal.findAll(comment.replace(f.readText(), "")).map { it.groupValues[1] }.filter { f.name in both || persian.containsMatchIn(it) } }
        assertTrue("${texts.size} texts", texts.size > 500)
        assertEquals(emptyList<String>(), texts.filter(inside::containsMatchIn))
        for (kind in PanelError.Kind.entries) assertTrue("$kind", !inside.containsMatchIn(PanelError(kind).persian))
        // why a connection failed, in the engine's own words, stays out of the robot's message
        val said = robotAlertFor(null, 0, CONNECT_FAILED, "xray: dial tcp 192.0.2.1:443: i/o timeout")!!
        assertEquals(CONNECT_FAILED to "auto", said.text to said.actionId)
    }

    /** Android 8 and 9 have no gate for the games: the list never says there that other apps are closed */
    @Test
    fun the_games_list_says_what_the_phone_can_do() {
        val old = listOf(gameAppsSub(false), gameAppsHint(false))
        assertTrue(old[0], "اندروید 8 و 9 همه‌ی برنامه‌ها از VPN رد می‌شوند" in old[0] && "فقط از اندروید 10" in old[0])
        assertTrue(old[1], "هیچ برنامه‌ای بسته نمی‌شود" in old[1])
        for (text in old) assertTrue(text, "مسدود" !in text && "بسته‌اند" !in text)
        assertTrue("مسدود می‌شود" in gameAppsSub(true) && "همیشه بسته‌اند" in gameAppsHint(true))
        LangState.lang = "en"
        for (text in old + gameAppsSub(true) + gameAppsHint(true)) assertTrue(tr(text), !persian.containsMatchIn(tr(text)))
        assertTrue(tr(old[0]), "every app goes through the VPN" in tr(old[0]) && "only on Android 10" in tr(old[0]))
    }

    @Test
    fun an_english_screen_names_every_place_in_english() {
        LangState.lang = "en"
        assertEquals(listOf("Germany", "France", "Turkey", "United Arab Emirates"), listOf("DE", "FR", "TR", "AE").map { countryName(it) })
        assertEquals(listOf("Frankfurt", "Paris", "Istanbul"), listOf("DE", "FR", "TR").map { cityName(it) })
        for (iso in java.util.Locale.getISOCountries()) for (n in listOfNotNull(countryName(iso), cityName(iso), exitCityName(iso, "یک شهر")))
            assertTrue("$iso: $n", !persian.containsMatchIn(n))
        // a city the panel's admin wrote in Persian
        assertEquals("Berlin", exitCityName("DE", "برلین"))
        assertEquals("Frankfurt", exitCityName("DE", "شهری دیگر"))
        assertEquals("Nuremberg", exitCityName("DE", "Nuremberg"))
        LangState.lang = "fa"
        assertEquals("نورنبرگ", exitCityName("DE", "Nuremberg"))
    }

    /** the servers are named when they are shown, so a language switch reaches them at once (no reload of the account) */
    @Test
    fun switching_the_language_renames_the_servers_at_once() {
        val s = newState()
        s.account = SubscriptionApi.parse(javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText(), "https://panel.example.com")
        s.nodeIso["de"] = "DE"
        s.nodeCity["de"] = "Frankfurt am Main"
        fun shown() = s.placeName("de") to s.placeCity("de")
        assertEquals("آلمان" to "فرانکفورت", shown())
        s.setLang("en")
        assertEquals("Germany" to "Frankfurt am Main", shown())
        s.nodeCity["de"] = "فرانکفورت"
        assertEquals("Germany" to "Frankfurt", shown())
        s.setLang("fa")
        assertEquals("آلمان" to "فرانکفورت", shown())
    }

    /** an alert keeps the Persian order only in Persian: the same marks on an English sentence turned its words and full stops around */
    @Test
    fun an_english_alert_is_plain_left_to_right_text() {
        val said = robotAlertFor(null, 0, CONNECT_FAILED, null)?.text.orEmpty()
        LangState.lang = "en"
        assertEquals(tr(said), alertWords(said))
        assertTrue(alertWords(said), alertWords(said).none { it in "\u200F\u2066\u2069" || it in '\u0600'..'\u06FF' })
        LangState.lang = "fa"
        assertEquals("\u200Fپروتکل \u2066WireGuard\u2069 بسته است", alertWords("پروتکل WireGuard بسته است"))
    }

    /** a colour is written in one place, the themes (Ui.kt); everything drawn takes it from there, so no screen keeps the green or the grey of another theme */
    @Test
    fun no_colour_is_fixed_outside_the_themes() {
        val fixed = Regex("Color\\((0x|\\d|red)|Color\\.(Gray|LightGray|DarkGray|Red|Green|Blue|Cyan|Magenta|Yellow)\\b|parseColor|Color\\.rgb")
        val files = File("src/main/java/cafe/kankipro/vpn").listFiles { f -> f.name.endsWith(".kt") && f.name != "Ui.kt" }!!
        assertEquals(emptyList<String>(), files.flatMap { f -> f.readLines().filter(fixed::containsMatchIn).map { "${f.name}: ${it.trim()}" } })
        // the shade behind a sheet, a dialog or the guide is the page's own edge: opening one changes nothing behind the phone's bars
        for (t in Themes) { ThemeState.snap(t.id); assertEquals(t.id, t.bgBottom, K.Veil) }
    }

    @Test
    fun there_are_four_themes_and_a_retired_one_becomes_the_default() {
        assertEquals(listOf("kanki", "vulcan", "malt", "tiffany"), Themes.map { it.id })
        assertEquals(listOf("Kanki Default", "Vulcanico", "Gold Matte", "Tiffany Pro"), Themes.map { ThemeNames[it.id] })
        assertEquals("every accent is its own", 4, Themes.map { it.gold }.distinct().size)
        val prefs = SecurePrefs.get(app)
        for (old in listOf("cyber", "cyprus")) {
            prefs.edit().putString("theme", old).commit()
            newState()
            assertEquals(old, "kanki", ThemeState.targetId)
            assertEquals(old, "kanki", prefs.getString("theme", null))
        }
        prefs.edit().putString("theme", "malt").commit()
        newState()
        assertEquals("malt", ThemeState.targetId)
        assertNotNull(ThemeNames[ThemeState.targetId])
    }
}
