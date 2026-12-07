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
    private val DEVICE = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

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
                // like panel 3.85: POST with the device id in the body; another device, or an order it does not
                // have, gets 404 unknown_order (the order id alone, which is in the wallet memo's reach, reads nothing)
                path.startsWith("/api/app/orders/") && path.endsWith("/status") && method == "POST" -> {
                    val id = path.removePrefix("/api/app/orders/").removeSuffix("/status")
                    if (JSONObject(body).optString("device_id") != DEVICE) 404 to """{"error":"unknown_order"}"""
                    else when (id) {
                        "AbCdEfGhIjKlMnOpQrStUvWx" -> 200 to (if (paid) """{"status":"paid","activation_code":"$code"}""" else """{"status":"pending"}""")
                        "FfOoRrGgEeDdCcOoDdEeXxYy" -> 200 to """{"status":"paid","activation_code":"javascript:alert(1)"}"""
                        "EeXxPpIiRrEeDdXxXxXxXxXx" -> 200 to """{"status":"expired"}"""
                        else -> 404 to """{"error":"unknown_order"}"""
                    }
                }
                path == "/api/app/toman-intent/status" && method == "POST" -> {
                    // like panel 3.84.1: only the device that made the purchase gets an answer
                    val j = JSONObject(body)
                    if (j.optString("device_id") != DEVICE) 404 to """{"error":"unknown_intent"}"""
                    else when (j.optString("token")) {
                        "AbCdEfGhIjKlMnOpQrStUv" -> 200 to (if (paid) """{"status":"paid","renewal":true,"activation_code":"$code"}""" else """{"status":"pending","renewal":true}""")
                        "RrEeJjEeCcTtEeDdXxXxXx" -> 200 to """{"status":"rejected","renewal":false}"""
                        "PpAaIiDdNnOoCcOoDdEeXx" -> 200 to """{"status":"paid","activation_code":"javascript:alert(1)"}"""
                        else -> 404 to """{"error":"unknown_intent"}"""
                    }
                }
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
     * 1.47: the device's first-purchase offer (panel 3.82.3 `POST /api/app/offer`): read as sent (a plan's offer price only
     * when it is below its full price), nothing for 0 % or nonsense; the robot shows it only when the trial is ending
     * (half the volume used, under a day left, or over) and only while it lasts, with its hours left.
     */
    @Test
    fun the_offer_and_the_robots_card() {
        val o = AppApi.parseOffer(JSONObject("""{"pct":15,"until":2000000000,"plans":[{"id":1,"toman":190000,"offer_toman":161500},{"id":2,"toman":270000,"offer_toman":229500},{"id":3,"toman":100,"offer_toman":900},{"id":-1,"toman":5,"offer_toman":1}]}"""))!!
        assertEquals(AppApi.Offer(15, 2000000000L, mapOf(1L to 161500L, 2L to 229500L)), o)
        for (bad in listOf("""{"pct":0}""", """{"pct":90,"until":2000000000}""", """{"pct":15}""", """{"pct":"x","until":5}"""))
            assertEquals(bad, null, AppApi.parseOffer(JSONObject(bad)))
        val now = 1_900_000_000_000L
        val offer = AppApi.Offer(15, now / 1000 + 20 * 3600, emptyMap())
        fun acc(used: Double, leftH: Long, status: String = "active") =
            Account("u", status, "", "", "", "", "", emptyList(), expiresAt = now + leftH * 3_600_000L, limitGb = 2.0, usedGb = used)
        // a fresh trial: no offer yet (only the usual «days left» reminder of a two-day trial)
        assertEquals("fewdays", robotAlertFor(acc(0.2, 40), now, null, null, offer = offer)?.id)
        // half the volume used, or under a day left: the offer, with its hours
        for (a in listOf(acc(1.0, 40), acc(0.1, 10), acc(2.0, 1, "limited"))) {
            val al = robotAlertFor(a, now, null, null, offer = offer)!!
            assertEquals("offer" to "offer", al.id to al.actionId)
            assertTrue(al.text, al.text.contains("15٪") && al.text.contains("20 ساعت"))
        }
        // an offer that ended, or none: the usual renew reminders
        assertEquals("fewdays", robotAlertFor(acc(0.1, 10), now, null, null, offer = offer.copy(until = now / 1000 - 1))?.id)
        assertEquals("fewdays", robotAlertFor(acc(0.1, 10), now, null, null)?.id)
        // a connection error still comes first
        assertEquals("err:x", robotAlertFor(acc(1.0, 10), now, "x", null, offer = offer)?.id)
    }

    /**
     * 1.47: step 2 reads the panel's read-only quote (`POST /api/app/quote`, panel 3.82): the toman price after the
     * discount, the live rates and the TON amount exactly as sent; nonsense numbers are dropped; no toman price = no
     * quote. A dead discount code is the panel's own 400 → «کد تخفیف معتبر نیست.»; a panel with the trial off hides
     * the login's trial button.
     */
    @Test
    fun the_quote_is_read_as_the_panel_sent_it() {
        val q = AppApi.parseQuote(JSONObject("""{"plan_id":12,"amount_toman":243000,"discount_pct":10,"usd_amount":2.43,"usd_toman_rate":100000,"ton_usd_rate":2.0,"ton_amount":"1.215","ton_enabled":true}"""))!!
        assertEquals(AppApi.Quote(243000, 2.43, 100000, 2.0, "1.215", true, 10), q)
        val bad = AppApi.parseQuote(JSONObject("""{"amount_toman":243000,"usd_toman_rate":-5,"ton_usd_rate":"x","ton_amount":"1.2.3","discount_pct":500,"ton_enabled":false}"""))!!
        assertEquals(AppApi.Quote(243000, null, null, null, null, false, 0), bad)
        assertEquals(null, AppApi.parseQuote(JSONObject("""{"usd_toman_rate":100000,"ton_amount":"1.2"}""")))
        val base = """{"bot_username":"KankiBot","ton_enabled":true,"toman_enabled":true,"plans":[],"""
        assertEquals(false, AppApi.parseCatalog(JSONObject(base + """"trial":{"on":false,"quota_mb":2048,"hours":48}}""")).trialOn)
        assertEquals(true, AppApi.parseCatalog(JSONObject(base + """"trial":{"on":true}}""")).trialOn)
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
        assertEquals(AppApi.Status("pending", null), AppApi.status(hosts(), o.orderId, DEVICE))
        paid = true
        assertEquals(AppApi.Status("paid", code), AppApi.status(hosts(), o.orderId, DEVICE))
        // panel 3.85: the status is a POST carrying this device's id; another device learns nothing of the order
        assertTrue(seen.contains("panel POST /api/app/orders/${o.orderId}/status"))
        assertTrue(seen.none { it.startsWith("panel GET /api/app/orders/") })
        assertEquals(AppApi.Status("expired", null), AppApi.status(hosts(), o.orderId, "ffffffffffffffff-other"))
        // a forged code is never paid; the panel's own expired is final; an order it does not know is expired
        assertEquals(AppApi.Status("pending", null), AppApi.status(hosts(), "FfOoRrGgEeDdCcOoDdEeXxYy", DEVICE))
        assertEquals(AppApi.Status("expired", null), AppApi.status(hosts(), "EeXxPpIiRrEeDdXxXxXxXxXx", DEVICE))
        assertEquals(AppApi.Status("expired", null), AppApi.status(hosts(), "UuNnKkNnOoWwNnOoRrDdEeRr", DEVICE))
        // a malformed order id never leaves the phone
        val sent = seen.size
        for (bad in listOf("../../api/app/trial", "", "a".repeat(200), "AbCd EfGh"))
            assertEquals(bad, AppApi.Status("expired", null), AppApi.status(hosts(), bad, DEVICE))
        assertEquals(sent, seen.size)
        val renew = AppApi.tonOrder(hosts(), 12, code, "")
        assertEquals(o.memo, renew.memo)
        val err = runCatching { AppApi.tonOrder(hosts(), 12, null, "bad") }.exceptionOrNull()
        assertEquals("invalid_discount_code", (err as AppApi.OrderError).code)

        assertEquals(AppApi.TomanIntent("https://t.me/kanki_test_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv", "AbCdEfGhIjKlMnOpQrStUv"), AppApi.tomanIntent(hosts(), 12, code))
        // 1.50: the app reads its toman purchase by that token: pending, then paid with the code; rejected; a forged
        // code is never taken as paid; a token the panel no longer has (404) or a malformed one is expired
        paid = false
        assertEquals(AppApi.Status("pending", null), AppApi.tomanStatus(hosts(), "AbCdEfGhIjKlMnOpQrStUv", DEVICE))
        paid = true
        assertEquals(AppApi.Status("paid", code), AppApi.tomanStatus(hosts(), "AbCdEfGhIjKlMnOpQrStUv", DEVICE))
        // another device with the same token (it was in the Telegram link): nothing
        assertEquals(AppApi.Status("expired", null), AppApi.tomanStatus(hosts(), "AbCdEfGhIjKlMnOpQrStUv", "ffffffffffffffff-other"))
        assertEquals(AppApi.Status("rejected", null), AppApi.tomanStatus(hosts(), "RrEeJjEeCcTtEeDdXxXxXx", DEVICE))
        assertEquals(AppApi.Status("pending", null), AppApi.tomanStatus(hosts(), "PpAaIiDdNnOoCcOoDdEeXx", DEVICE))
        assertEquals(AppApi.Status("expired", null), AppApi.tomanStatus(hosts(), "UuNnKkNnOoWwNnTtOoKkEe", DEVICE))
        assertTrue("the device id goes in the body, never the address", seen.none { it.contains(DEVICE) })
        val before = seen.size
        assertEquals(AppApi.Status("expired", null), AppApi.tomanStatus(hosts(), "../../etc/passwd", DEVICE))
        assertEquals(before, seen.size)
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
