package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The whole store path of the app against two local hosts shaped like production: the subscription domain (its Caddy
 * answers 404 for any path it does not forward, which broke 1.46.0's store) and the panel's app API (`/api/app/…`). Every call must
 * skip the 404 host and reach the panel; the panel's own 409 / 400 answers are final.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StoreFlowTest {
    /** One request a connection, enough for HttpURLConnection: (method, path, body) → (status, JSON) */
    private class Mini(val handle: (String, String, String) -> Pair<Int, String>) {
        val sock = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val port get() = sock.localPort
        private val t = Thread {
            while (!sock.isClosed) {
                val c = runCatching { sock.accept() }.getOrNull() ?: break
                c.use { s ->
                    val inp = s.getInputStream().buffered()
                    fun line(): String { val b = StringBuilder(); while (true) { val ch = inp.read(); if (ch < 0 || ch == '\n'.code) break; if (ch != '\r'.code) b.append(ch.toChar()) }; return b.toString() }
                    val first = line().split(" ")
                    var len = 0
                    while (true) { val h = line(); if (h.isEmpty()) break; if (h.lowercase().startsWith("content-length:")) len = h.substringAfter(':').trim().toInt() }
                    val body = String(ByteArray(len).also { var o = 0; while (o < len) { val n = inp.read(it, o, len - o); if (n < 0) break; o += n } })
                    val (st, out) = handle(first[0], first.getOrElse(1) { "/" }.substringBefore('?'), body)
                    val b = out.toByteArray()
                    s.getOutputStream().write(("HTTP/1.1 $st X\r\nContent-Type: application/json\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n").toByteArray() + b)
                    s.getOutputStream().flush()
                }
            }
        }.apply { isDaemon = true; start() }
        fun stop() = sock.close()
    }

    /**
     * kanki-panel's exact `POST /api/app/orders` answer (appapi.rs `order_create`) for 185,000 toman at its cached
     * 98,765.4 toman/USD and 3.45678 USD/TON: ceil(185000 / 341410.6, 0.001 TON) = 0.542 TON; the rates rounded for showing
     */
    private val ORDER = """{"order_id":"AbCdEfGhIjKlMnOpQrStUvWx","ton_amount":"0.542","ton_nano":"542000000","wallet_address":"UQCD39VS5jcptHL8vMjEXrzGaRcCVYto7HUn4bpAOg8xqEBI",""" +
        """"memo":"KANKI-APP-ABCDEFGH12","tonkeeper_uri":"ton://x","toman":185000,"expires_at":1,"amount_toman":185000,"usd_amount":1.87,"usd_toman_rate":98765,"ton_usd_rate":3.457}"""

    private lateinit var subDomain: Mini
    private lateinit var panel: Mini
    private val seen = CopyOnWriteArrayList<String>()
    @Volatile private var paid = false
    private val code = "kanki-7-123456789012345678901234567890123456789"

    @Before fun up() {
        subDomain = Mini { _, path, _ -> seen.add("sub $path"); 404 to "" }
        panel = Mini { method, path, body ->
            seen.add("panel $method $path")
            when {
                path == "/api/app/catalog" && method == "GET" -> 200 to """{"brand":"KANKI VPN","bot_username":"kanki_test_bot","ton_enabled":true,"toman_enabled":true,"apk_url":"",
                    "plans":[{"id":11,"name":"VIP","gb":20,"days":30,"users":1,"toman":125000,"badge":""},{"id":12,"name":"VIP","gb":50,"days":30,"users":1,"toman":185000,"badge":"🔥"}],"trial":{"on":true}}"""
                path == "/api/app/trial" -> if (JSONObject(body).getString("device_id") == "used-device-000000000000") 409 to """{"error":"already_claimed"}"""
                    else 200 to """{"activation_code":"$code","expires_at":1,"quota_mb":300}"""
                path == "/api/app/orders" -> {
                    val j = JSONObject(body)
                    if (j.optString("discount_code") == "bad") 400 to """{"error":"invalid_discount_code"}"""
                    else if (j.getLong("plan_id") != 12L || !(j.optBoolean("new_account") xor j.has("activation_code"))) 400 to """{"error":"invalid_body"}"""
                    else 200 to """$ORDER"""
                }
                path.startsWith("/api/app/orders/") && path.endsWith("/status") ->
                    200 to (if (paid) """{"status":"paid","activation_code":"$code"}""" else """{"status":"pending"}""")
                path == "/api/app/toman-intent" -> 200 to """{"intent_token":"AbCdEfGhIjKlMnOpQrStUv","bot_deep_link":"https://t.me/kanki_test_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv","expires_at":1}"""
                else -> 404 to "{}"
            }
        }
        // the local servers speak plain HTTP; the real opener (PanelTls) refuses anything but HTTPS
        AppApi.opener = { u -> java.net.URL(u.replaceFirst("https://", "http://")).openConnection() as java.net.HttpURLConnection }
    }

    @After fun down() {
        subDomain.stop(); panel.stop()
        AppApi.opener = { PanelTls.open(it) }
    }

    private fun hosts() = listOf("https://127.0.0.1:${subDomain.port}", "https://127.0.0.1:${panel.port}")

    /**
     * 1.47: the VIP trial's size comes from the panel's catalog (`trial.quota_mb`, `trial.hours`, panel 3.82: 2048 MB ·
     * 48 h) and is shown on the button with English digits; nonsense values are dropped (the button keeps its plain
     * label), and a trial the panel switched off hides the button
     */
    @Test
    fun the_trial_size_on_the_button_is_the_panels_own() {
        val base = """{"bot_username":"KankiBot","ton_enabled":true,"toman_enabled":true,"plans":[],"""
        val c = AppApi.parseCatalog(JSONObject(base + """"trial":{"on":true,"quota_mb":2048,"hours":48}}"""))
        assertEquals(Triple(true, 2048, 48), Triple(c.trialOn, c.trialMb, c.trialHours))
        assertEquals("2 گیگ · 2 روزه", AppApi.trialSize(c.trialMb, c.trialHours))
        assertEquals("500 مگ · 6 ساعته", AppApi.trialSize(500, 6))
        assertEquals("1.5 گیگ · 36 ساعته", AppApi.trialSize(1536, 36))
        for (bad in listOf(""""quota_mb":-5,"hours":48""", """"quota_mb":"lots","hours":48""", """"quota_mb":999999,"hours":48""", """"quota_mb":2048,"hours":0""")) {
            val x = AppApi.parseCatalog(JSONObject(base + """"trial":{"on":true,$bad}}"""))
            assertEquals(bad, null, AppApi.trialSize(x.trialMb, x.trialHours))
        }
        // an older panel sends no size: the plain label; a panel with the trial off: no button
        val old = AppApi.parseCatalog(JSONObject(base + """"trial":{"on":true}}"""))
        assertEquals(null, AppApi.trialSize(old.trialMb, old.trialHours))
        assertEquals(false, AppApi.parseCatalog(JSONObject(base + """"trial":{"on":false,"quota_mb":2048,"hours":48}}""")).trialOn)
    }

    @Test
    fun the_store_reaches_the_panel_past_the_subscription_domain() {
        val cat = AppApi.catalog(hosts())
        assertEquals(listOf(11L, 12L), cat.plans.map { it.id })
        assertTrue(cat.tonEnabled && cat.tomanEnabled && cat.bot == "kanki_test_bot")
        assertTrue("the 404 host was tried first, then the panel", seen.take(2) == listOf("sub /api/app/catalog", "panel GET /api/app/catalog"))

        assertEquals(AppApi.Trial.Ok(code), AppApi.trial(hosts(), "a-fresh-device-0000000000"))
        assertEquals(AppApi.Trial.AlreadyClaimed, AppApi.trial(hosts(), "used-device-000000000000"))

        val o = AppApi.tonOrder(hosts(), 12, null, "")
        assertEquals("ton://transfer/UQCD39VS5jcptHL8vMjEXrzGaRcCVYto7HUn4bpAOg8xqEBI?amount=542000000&text=KANKI-APP-ABCDEFGH12", o.uri)
        // the panel's own rates, shown as sent (nothing computed here) and consistent with the nanoTON it asked for
        assertEquals(AppApi.OrderRates(185_000, 1.87, 98_765, 3.457), o.rates)
        val r = o.rates!!
        assertEquals(542_000_000L, o.tonNano.toLong())
        assertTrue(kotlin.math.abs(o.tonAmount.toDouble() - r.usdAmount!! / r.tonUsdRate!!) < 0.002)
        LangState.lang = "en"
        assertEquals("USD 98,765 T · TON $3.457", rateLine(r))
        assertEquals("1.87", usdText(r.usdAmount))
        LangState.lang = "fa"
        assertEquals("دلار \u206698,765\u2069 ت · تون‌کوین \u2066$3.457\u2069", rateLine(r))
        assertTrue("ASCII digits only, in Persian too", rateLine(r)!!.none { it in '۰'..'۹' })
        assertEquals(AppApi.Status("pending", null), AppApi.status(hosts(), o.orderId))
        paid = true
        assertEquals(AppApi.Status("paid", code), AppApi.status(hosts(), o.orderId))
        val renew = AppApi.tonOrder(hosts(), 12, code, "")
        assertEquals(o.memo, renew.memo)
        val err = runCatching { AppApi.tonOrder(hosts(), 12, null, "bad") }.exceptionOrNull()
        assertEquals("invalid_discount_code", (err as AppApi.OrderError).code)

        assertEquals("https://t.me/kanki_test_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv", AppApi.tomanIntent(hosts(), 12, code))
        assertTrue(seen.none { it.startsWith("panel") && it.contains("/sub/") })
    }

    @Test
    fun only_the_404_host_left_gives_its_answer_not_a_crash() {
        val r = AppApi.call(listOf("https://127.0.0.1:${subDomain.port}"), "GET", "/api/app/catalog")
        assertEquals(404, r.status)
        val e = runCatching { AppApi.catalog(listOf("https://127.0.0.1:${subDomain.port}")) }.exceptionOrNull()
        assertTrue(e is PanelError)
    }

    @Test
    fun order_rates_are_only_what_the_panel_sent_and_a_bad_field_hides_its_part() {
        // an older panel: no rate fields at all → no summary pill and no rate line
        val none = AppApi.orderRates(JSONObject("""{"ton_amount":"0.5"}"""))
        assertEquals(null, none)
        assertEquals(null, rateLine(none))
        // one rate missing → the line is hidden, the dollar pill stays
        val half = AppApi.orderRates(JSONObject("""{"usd_amount":1.5,"usd_toman_rate":100000}"""))!!
        assertEquals(1.5, half.usdAmount!!, 0.0)
        assertEquals(null, rateLine(half))
        // strings, negatives, zero, fractions where a whole number belongs, absurd sizes: each dropped on its own
        val bad = AppApi.orderRates(JSONObject("""{"amount_toman":"185000","usd_amount":-1,"usd_toman_rate":98765.5,"ton_usd_rate":1e9}"""))
        assertEquals(null, bad)
        val mixed = AppApi.orderRates(JSONObject("""{"amount_toman":0,"usd_amount":2,"usd_toman_rate":100000,"ton_usd_rate":2}"""))!!
        assertEquals(AppApi.OrderRates(null, 2.0, 100_000, 2.0), mixed)
        LangState.lang = "en"
        assertEquals("USD 100,000 T · TON $2", rateLine(mixed))
        LangState.lang = "fa"
    }

    @Test
    fun rate_numbers_are_ascii_and_shaped_as_the_store_shows_them() {
        LangState.lang = "fa"
        // usd_amount: always two decimals; JSON 1.5 is 1.50
        assertEquals("1.50", usdText(AppApi.orderRates(JSONObject("""{"usd_amount":1.5}"""))!!.usdAmount!!))
        assertEquals(listOf("1.50", "2.00", "1.27", "0.01"), listOf(1.5, 2.0, 1.2656, 0.005).map { usdText(it) })
        // usd_toman_rate: thousands commas
        assertEquals(listOf("98,765", "1,234,567", "950"), listOf(98_765L, 1_234_567L, 950L).map { tomanRateText(it) })
        // ton_usd_rate: up to 3 decimals, trailing zeros trimmed, a fraction keeps at least 2
        assertEquals(listOf("2", "3.457", "1.50", "3.40", "5.12"), listOf(2.0, 3.457, 1.5, 3.4, 5.12).map { tonUsdText(it) })
        // a device set to Persian digits still gets ASCII
        val def = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("fa-IR"))
            assertEquals("98,765 1.50 3.457", tomanRateText(98_765) + " " + usdText(1.5) + " " + tonUsdText(3.457))
        } finally {
            java.util.Locale.setDefault(def)
        }
    }
}
