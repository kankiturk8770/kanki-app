package cafe.kankipro.vpn

import android.net.Uri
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
 * gate once; Smart races each stage and cancels the losers; the device id is stable and opaque; the store only follows
 * the panel's links and the return link carries only a well-formed code.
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
    fun smart_runs_xray_amnezia_hysteria2_wireguard_and_never_kanki_mix() {
        val c = listOf("n1" to "wireguard", "n2" to "kankimix", "n3" to "hysteria2", "n4" to "amneziawg-direct", "n5" to "xray", "n6" to "amneziawg")
        val g = SmartStages.group(c) { it.second }
        assertEquals(listOf("xray", "amnezia", "hysteria2", "wireguard"), g.map { it.first })
        assertEquals(listOf("n4", "n6"), g[1].second.map { it.first })
        assertTrue(g.none { st -> st.second.any { it.second == "kankimix" } })
    }

    @Test
    fun a_stage_connects_the_first_good_server_at_once_and_cancels_the_rest() = runBlocking {
        val slowCancelled = AtomicBoolean(false)
        val t0 = System.currentTimeMillis()
        val res = SmartStages.scan(listOf("slow", "fast", "dead", "far")) { s ->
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
        assertTrue(slowCancelled.get())
        // only bad pings: every answer, fastest first, after the window
        assertEquals(listOf("b" to 400L, "a" to 500L), SmartStages.scan(listOf("a", "b")) { s -> if (s == "a") 500L else 400L })
        // nobody within the 1 s handshake window: nothing
        assertTrue(SmartStages.scan(listOf("a", "b"), timeoutMs = 100) { delay(500); 1L }.isEmpty())
        assertTrue(SmartStages.scan(listOf("a")) { -1L }.isEmpty())
    }

    @Test
    fun the_device_id_is_stable_opaque_and_separates_its_parts() {
        val a = DeviceId.compute("8f3a1b2c4d5e6f70", byteArrayOf(1, 2, 3))
        assertEquals(a, DeviceId.compute("8f3a1b2c4d5e6f70", byteArrayOf(1, 2, 3)))
        assertTrue(Regex("^[0-9a-f]{64}$").matches(a))
        assertFalse(a.contains("8f3a1b2c"))
        assertNotEquals(a, DeviceId.compute("8f3a1b2c4d5e6f70", null))
        assertNotEquals(DeviceId.compute("ab", "c".toByteArray()), DeviceId.compute("a", "bc".toByteArray()))
    }

    @Test
    fun the_store_follows_only_the_panels_own_links() {
        val cat = AppApi.parseCatalog(JSONObject("""{"bot_username":"kanki_bot","ton_enabled":true,"toman_enabled":true,"apk_url":"http://x",
            "plans":[{"id":1,"name":"a","gb":20,"days":30,"users":1,"toman":125000},{"id":0,"toman":5},{"id":2,"gb":50,"days":30,"users":1,"toman":185000,"badge":"🔥"},
            {"id":3,"gb":50,"days":30,"users":2,"toman":230000},{"id":4,"gb":100,"days":30,"users":2,"toman":320000},{"id":5,"gb":1,"days":1,"users":1,"toman":1}]}"""))
        assertEquals(listOf(1L, 2L, 3L, 4L), cat.plans.map { it.id })
        assertEquals("kanki_bot", cat.bot)
        assertEquals("", cat.apkUrl)
        assertEquals("", AppApi.parseCatalog(JSONObject("""{"bot_username":"x/../evil"}""")).bot)
        assertTrue(AppApi.validBotLink("https://t.me/kanki_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv"))
        for (bad in listOf("https://t.me/kanki_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv&x=1", "http://t.me/kanki_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv",
            "https://evil.example/kanki_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv", "https://t.me/kanki_bot?start=ref_1", "tg://resolve?domain=x")) {
            assertFalse(bad, AppApi.validBotLink(bad))
        }
    }

    @Test
    fun the_return_link_carries_only_a_real_code() {
        val code = "kanki-12-1234567890123456789"
        assertEquals(code, ReturnLink.codeOf(Uri.parse("kankivpn://activated?code=$code")))
        assertNull(ReturnLink.codeOf(Uri.parse("kankivpn://other?code=$code")))
        assertNull(ReturnLink.codeOf(Uri.parse("https://activated?code=$code")))
        assertNull(ReturnLink.codeOf(Uri.parse("kankivpn://activated?code=javascript:alert(1)")))
        assertNull(ReturnLink.codeOf(Uri.parse("kankivpn://activated")))
    }

    @Test
    fun english_dates_and_times_have_no_persian() {
        LangState.lang = "en"
        val at = java.time.ZonedDateTime.of(2026, 11, 30, 14, 5, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("30 Nov 2026 · 14:05", PanelTime.dateShown(at))
        val left = PanelTime.remainingShown(System.currentTimeMillis() + 3 * 86_400_000L + 4 * 3_600_000L + 60_000L)
        assertEquals("3 days 4 h", left)
        assertFalse(Regex("[\\u0600-\\u06FF]").containsMatchIn(tr("پروتکل‌های کانکی") + tr("خرید تومانی از طریق ربات تلگرام") + tr("دریافت تست رایگان")))
        LangState.lang = "fa"
        // شمسی با رقم لاتین و بی ویرگول فارسی (دیگر «18:31 ,1405 ۹ دی» در متن راست‌به‌چپ نمی‌شود)
        assertEquals("1405/09/09 · 14:05", PanelTime.dateShown(at))
        val dey = java.time.ZonedDateTime.of(2026, 12, 30, 18, 31, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("1405/10/09 · 18:31", PanelTime.dateShown(dey))
        // برچسب پروتکل کنار برچسب راه: بی پسوند مستقیم / تانل
        assertEquals(listOf("Amnezia", "Amnezia", "WireGuard", "Xray", "Hysteria2", "KANKI MIX"),
            listOf("amneziawg", "amneziawg-direct", "wireguard", "xray", "hysteria2", "kankimix").map { protoLabel(it) })
        assertEquals("Trojan", protoLabel("Trojan (تانل)"))
        assertEquals("VLESS", protoLabel("VLESS · Direct"))
    }

    /** ۱.۴۶: سروری که گوشی نمی‌تواند رویش ثبت شود (سرور هر آدرس ناشناس را رد می‌کند) هیچ‌وقت به موتور داده نمی‌شود */
    @Test
    fun dns_mode_only_uses_servers_the_phone_can_register_on() {
        fun srv(ip: String, https: String, http: String) = DnsServer(ip, ip, "", "exit", ip, "", "", "", https, http)
        val text = KankiDns.wrap(listOf(
            srv("198.51.100.1", "https://a.dns.example/r/t", "-"),
            srv("198.51.100.2", "", "http://198.51.100.2/kdns/r/t"),
            srv("198.51.100.3", "", ""),
            srv("", "https://b.dns.example/r/t", ""),
        ))
        val servers = text.lines().filter { it.startsWith("Server") }
        assertEquals(listOf("Server = 198.51.100.1 https://a.dns.example/r/t -", "Server = 198.51.100.2 - http://198.51.100.2/kdns/r/t"), servers)
        // the DNS-only engine reads no custom DNS line: the VPN modes' DNS choice never reaches Kanki DNS
        assertFalse(text.lines().any { it.trim().startsWith("DNS", ignoreCase = true) && it.contains("=") })
    }

    @Test
    fun a_private_dns_on_the_phone_is_the_users_to_change_not_support() {
        val a = robotAlertFor(null, 0, "x", "dns-private: dns.google")
        assertEquals(1, a?.level)
        assertEquals(2, robotAlertFor(null, 0, "x", "dns: timeout")?.level)
    }
}
