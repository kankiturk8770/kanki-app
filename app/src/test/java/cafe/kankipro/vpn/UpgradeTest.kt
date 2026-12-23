package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 1.46: the map frames the real origin and the server inside the safe area for any pair of countries; rapid taps pass the
 * gate once; automatic anti-filter races each stage and cancels the losers; the two modes and the picker.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class UpgradeTest {
    @After fun lang() { LangState.lang = "fa" }

    private val tehran = Geo(35.7, 51.4)
    private val istanbul = Geo(41.0, 29.0)
    private val stockholm = Geo(59.3, 18.1)
    private val frankfurt = Geo(50.1, 8.7)
    private val washington = Geo(39.0, -77.0)

    @Test
    fun any_origin_and_server_sit_inside_the_safe_area() {
        val pairs = listOf(tehran to stockholm, tehran to istanbul, istanbul to tehran, frankfurt to washington, tehran to tehran, Geo(-33.9, 151.2) to Geo(1.35, 103.8))
        for ((w, h) in listOf(320f to 140f, 360f to 210f, 400f to 120f)) for ((you, srv) in pairs) {
            val v = frameView(listOf(you, srv), (w / h).toDouble(), 16.0)
            for (g in listOf(you, srv)) {
                val o = v.project(g, w, h)
                assertTrue("$you→$srv x=${o.x} in $w", o.x >= w * SAFE_SIDE.toFloat() - .5f && o.x <= w * (1 - SAFE_SIDE).toFloat() + .5f)
                assertTrue("$you→$srv y=${o.y} in $h", o.y >= h * SAFE_TOP.toFloat() - .5f && o.y <= h * (1 - SAFE_BOTTOM).toFloat() + .5f)
            }
            // moderate zoom: never tighter than the minimum span, and the view follows the points (no fixed region)
            assertTrue(v.lon1 - v.lon0 >= 16.0 / (1 - 2 * SAFE_SIDE) - 1e-6)
            val cx = (v.lon0 + v.lon1) / 2
            assertEquals((you.lon + srv.lon) / 2, cx, 1e-6)
        }
        // an origin in Iran is not framed like one in Germany
        assertNotEquals(frameView(listOf(tehran, stockholm), 2.0, 16.0), frameView(listOf(frankfurt, stockholm), 2.0, 16.0))
    }

    @Test
    fun every_country_has_a_place_and_iran_is_tehran() {
        assertEquals(Geo(35.7, 51.4), geoOfIso("IR"))
        assertEquals(Geo(41.0, 29.0), geoOfIso("TR"))
        assertEquals(Geo(25.2, 55.3), geoOfIso("AE"))
        LangState.lang = "en"
        assertEquals("Bhutan", countryName("BT"))
        assertNull(countryName("ZZ"))
    }

    @Test
    fun rapid_taps_pass_the_gate_once_per_250_ms() {
        val last = AtomicLong(Long.MIN_VALUE / 2)
        var passed = 0
        for (i in 0 until 25) if (TapGate.pass(last, 10_000L + i * 10L)) passed++
        assertEquals(1, passed)
        assertTrue(TapGate.pass(last, 10_000L + 250L))
        // eight threads tapping at the same instant: exactly one wins
        val gate = AtomicLong(Long.MIN_VALUE / 2)
        val won = AtomicInteger()
        val go = CountDownLatch(1)
        val ts = (0 until 8).map { Thread { go.await(); if (TapGate.pass(gate, 50_000L)) won.incrementAndGet() } }
        ts.forEach { it.start() }
        go.countDown()
        ts.forEach { it.join() }
        assertEquals(1, won.get())
    }

    @Test
    fun automatic_anti_filter_tries_xray_amnezia_hysteria2_and_nothing_else() {
        val c = listOf("n1" to "wireguard", "n2" to "openvpn", "n3" to "hysteria2", "n4" to "amneziawg-direct", "n5" to "xray", "n6" to "amneziawg")
        val g = AutoStages.group(c) { it.second }
        assertEquals(listOf("xray", "amnezia", "hysteria2"), g.map { it.first })
        assertEquals(listOf("n4", "n6"), g[1].second.map { it.first })
        assertTrue("plain WireGuard is only in gaming", g.none { st -> st.second.any { it.second in setOf("openvpn", "wireguard") } })
    }

    /** 1.54: two modes; what an older version saved (smart, dns, …) is «anti-filter», gaming stays gaming */
    @Test
    fun every_saved_mode_is_one_of_the_two() {
        assertEquals(listOf(KMode.FILTER, KMode.GAME), KMode.entries.toList())
        for (old in listOf(null, "", "smart", "dns", "filter", "x")) assertEquals(old, KMode.FILTER, KMode.of(old))
        assertEquals(KMode.GAME, KMode.of("game"))
        // the last config of the removed DNS mode is never started again (Always-On, the tile)
        assertTrue(LastConfig.retired("[Interface]\n[KankiDNS]\nServer = 198.51.100.1 - -\n"))
        assertFalse(LastConfig.retired("[Interface]\n[Xray]\nURI = vless://x\n"))
        assertFalse(LastConfig.retired(null))
    }

    /** the picker lists a server's direct copy beside its tunnel, and never the same server and route twice */
    @Test
    fun the_picker_keeps_both_routes_of_one_server() {
        val all = listOf("de" to "amneziawg", "de" to "amneziawg-direct", "nl" to "amneziawg-direct", "nl" to "amneziawg")
        val side = { c: Pair<String, String> -> if (c.second == "amneziawg-direct" || c.first == "nl") "direct" else "tunnel" }
        assertEquals(listOf("de" to "amneziawg", "de" to "amneziawg-direct", "nl" to "amneziawg-direct"), pickerPairs(all, side))
    }

    @Test
    fun a_stage_connects_the_first_good_server_at_once_and_cancels_the_rest() = runBlocking {
        val slowCancelled = AtomicBoolean(false)
        val t0 = System.currentTimeMillis()
        val res = AutoStages.scan(listOf("slow", "fast", "dead", "far")) { s ->
            when (s) {
                "fast" -> { delay(40); 90L }
                "dead" -> { delay(20); null }
                "far" -> { delay(10); 450L }
                else -> try { delay(900); 60L } catch (e: CancellationException) { slowCancelled.set(true); throw e }
            }
        }
        // the first good answer (≤ 300 ms) wins at once; what came before it stays behind it; the rest is cancelled
        assertEquals(listOf("fast" to 90L, "far" to 450L), res)
        assertTrue("no waiting for the slow probe", System.currentTimeMillis() - t0 < 600)
        // the probes are detached (a stuck one never holds the answer): the slow one gets its cancel right after, long
        // before its 900 ms would have ended
        kotlinx.coroutines.withTimeout(300) { while (!slowCancelled.get()) kotlinx.coroutines.yield() }
        // only bad pings: every answer, fastest first, after the window
        assertEquals(listOf("b" to 400L, "a" to 500L), AutoStages.scan(listOf("a", "b")) { s -> if (s == "a") 500L else 400L })
        // nobody within the 1 s handshake window: nothing
        assertTrue(AutoStages.scan(listOf("a", "b"), timeoutMs = 100) { delay(500); 1L }.isEmpty())
        assertTrue(AutoStages.scan(listOf("a")) { -1L }.isEmpty())
    }

    /** 1.55: the scan signs in nowhere; the real connections that follow are one by one, a few per protocol, best first */
    @Test
    fun the_real_tries_are_few_and_start_with_the_best_measured() {
        val items = listOf("far", "near", "mute", "blind1", "blind2")
        val blind = { s: String -> s.startsWith("blind") }
        assertEquals(listOf("near", "blind1"), AutoStages.plan(items, listOf("near" to 60L, "far" to 900L), blind))
        assertEquals("two good answers fill the stage", listOf("near", "far"), AutoStages.plan(items, listOf("near" to 60L, "far" to 200L), blind))
        assertEquals("a server that had to answer and did not is never tried", listOf("blind1", "blind2"), AutoStages.plan(items, emptyList(), blind))
        assertTrue(AutoStages.plan(listOf("mute"), emptyList(), blind).isEmpty())
        // gaming: measured steadiness, then ping, then the unknown in the list's own order, and the ones silent just now last
        val q = mapOf("steady" to 70.0, "shaky" to 210.0)
        assertEquals(
            listOf("steady", "shaky", "p40", "p90", "unknown", "dead"),
            AutoStages.rankGames(listOf("dead", "p90", "unknown", "shaky", "p40", "steady"), mapOf("p90" to 90L, "p40" to 40L), { q[it] }, { it == "dead" }),
        )
    }

    @Test
    fun english_dates_and_times_have_no_persian() {
        LangState.lang = "en"
        val at = java.time.ZonedDateTime.of(2026, 11, 30, 14, 5, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("30 Nov 2026 · 14:05", PanelTime.dateShown(at))
        assertFalse(Regex("[\\u0600-\\u06FF]").containsMatchIn(tr("اشتراک من") + tr("تمدید و خرید") + tr("دریافت تست رایگان در ربات")))
        LangState.lang = "fa"
        // شمسی با رقم لاتین و بی ویرگول فارسی (دیگر «18:31 ,1405 ۹ دی» در متن راست‌به‌چپ نمی‌شود)
        assertEquals("1405/09/09 · 14:05", PanelTime.dateShown(at))
        val dey = java.time.ZonedDateTime.of(2026, 12, 30, 18, 31, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("1405/10/09 · 18:31", PanelTime.dateShown(dey))
        // برچسب پروتکل کنار برچسب راه: بی پسوند مستقیم / تانل
        assertEquals(listOf("Amnezia", "Amnezia", "WireGuard", "Xray", "Hysteria2"),
            listOf("amneziawg", "amneziawg-direct", "wireguard", "xray", "hysteria2").map { protoLabel(it) })
        assertEquals("Trojan", protoLabel("Trojan (تانل)"))
        assertEquals("VLESS", protoLabel("VLESS · Direct"))
    }
}
