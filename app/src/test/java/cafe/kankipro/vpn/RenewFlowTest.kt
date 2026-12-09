package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 1.53: the app sells nothing by itself; its API path against two local hosts shaped like production: the subscription
 * domain (its Caddy answers 404 for any path it does not forward) and the panel's app API (`/api/app/…`). Every call
 * skips the 404 host and reaches the panel; the panel's own answers are final. «Renew» gets a one-time bot link for
 * the signed-in account (panel 3.89 `POST /api/app/renew`) and nothing but such a link is ever opened.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RenewFlowTest {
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

    private lateinit var subDomain: Mini
    private lateinit var panel: Mini
    private val seen = CopyOnWriteArrayList<String>()
    private val bodies = CopyOnWriteArrayList<String>()
    private val code = "kanki-7-123456789012345678901234567890123456789"
    private val DEVICE = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    private val LINK = "https://t.me/kanki_test_bot?start=rn_AbCdEfGhIjKlMnOpQrStUv"
    /** what the panel answers `/api/app/renew` with in a test */
    @Volatile private var renewAnswer: Pair<Int, String> = 200 to """{"bot_deep_link":"$LINK","expires_at":1}"""

    @Before fun up() {
        subDomain = Mini { _, path, _ -> seen.add("sub $path"); 404 to "" }
        panel = Mini { method, path, body ->
            seen.add("panel $method $path")
            when {
                path == "/api/app/catalog" && method == "GET" -> 200 to """{"brand":"KANKI VPN","bot_username":"kanki_test_bot","ton_enabled":false,"toman_enabled":false,"apk_url":"",
                    "plans":[{"id":11,"name":"VIP","gb":20,"days":30,"users":1,"toman":125000,"badge":""}],"trial":{"on":true}}"""
                path == "/api/app/trial" -> if (JSONObject(body).getString("device_id") == "used-device-000000000000") 409 to """{"error":"already_claimed"}"""
                    else 200 to """{"activation_code":"$code","expires_at":1,"quota_mb":300}"""
                path == "/api/app/renew" && method == "POST" -> { bodies.add(body); renewAnswer }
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
     * 1.47: the device's first-purchase offer (panel 3.82.3 `POST /api/app/offer`): its percent and end read as sent,
     * nothing for 0 % or nonsense; the robot shows it only when the trial is ending
     * (half the volume used, under a day left, or over) and only while it lasts, with its hours left.
     */
    @Test
    fun the_offer_and_the_robots_card() {
        val o = AppApi.parseOffer(JSONObject("""{"pct":15,"until":2000000000,"plans":[{"id":1,"toman":190000,"offer_toman":161500}]}"""))!!
        assertEquals(AppApi.Offer(15, 2000000000L), o)
        for (bad in listOf("""{"pct":0}""", """{"pct":90,"until":2000000000}""", """{"pct":15}""", """{"pct":"x","until":5}"""))
            assertEquals(bad, null, AppApi.parseOffer(JSONObject(bad)))
        val now = 1_900_000_000_000L
        val offer = AppApi.Offer(15, now / 1000 + 20 * 3600)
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

    @Test
    fun the_catalog_and_the_trial_reach_the_panel_past_the_subscription_domain() {
        val cat = AppApi.catalog(hosts())
        assertEquals(AppApi.Catalog("kanki_test_bot", "", true), cat)
        assertTrue("the 404 host was tried first, then the panel", seen.take(2) == listOf("sub /api/app/catalog", "panel GET /api/app/catalog"))
        assertEquals(AppApi.Trial.Ok(code), AppApi.trial(hosts(), "a-fresh-device-0000000000"))
        assertEquals(AppApi.Trial.AlreadyClaimed, AppApi.trial(hosts(), "used-device-000000000000"))
        // a panel with the trial off hides the login's trial button; a bot name that is not one is dropped
        assertEquals(false, AppApi.parseCatalog(JSONObject("""{"trial":{"on":false}}""")).trialOn)
        assertEquals("", AppApi.parseCatalog(JSONObject("""{"bot_username":"x/../evil"}""")).bot)
        assertEquals("", AppApi.parseCatalog(JSONObject("""{"apk_url":"http://x"}""")).apkUrl)
    }

    /** «Renew»: the signed-in code and the device go to the panel in the body; only its bot renewal link comes back */
    @Test
    fun renew_gets_the_panels_one_time_bot_link_for_the_signed_in_code() {
        assertEquals(LINK, AppApi.renew(hosts(), code, DEVICE))
        val b = JSONObject(bodies.single())
        assertEquals(code to DEVICE, b.getString("activation_code") to b.getString("device_id"))
        assertTrue(seen.contains("sub /api/app/renew") && seen.contains("panel POST /api/app/renew"))
        // no device id (none could be read): the body has only the code
        AppApi.renew(hosts(), code, null)
        assertFalse(JSONObject(bodies.last()).has("device_id"))
    }

    /** the panel's refusals are told apart; an old panel (no such API) is «HTTP 404»; any other link is never opened */
    @Test
    fun renew_errors_and_foreign_links_never_open_anything() {
        fun err(): String = (runCatching { AppApi.renew(hosts(), code, DEVICE) }.exceptionOrNull() as AppApi.RenewError).code
        renewAnswer = 403 to """{"error":"sales_closed"}"""
        assertEquals("sales_closed", err())
        renewAnswer = 404 to """{"error":"unknown_activation_code"}"""
        assertEquals("unknown_activation_code", err())
        renewAnswer = 503 to """{"error":"bot_unavailable"}"""
        assertEquals("bot_unavailable", err())
        renewAnswer = 404 to "{}"
        assertEquals("HTTP 404", err())
        renewAnswer = 400 to """{"error":"<script>alert(1)</script>"}"""
        assertEquals("HTTP 400", err())
        for (bad in listOf(
            "https://evil.example/?start=rn_AbCdEfGhIjKlMnOpQrStUv",
            "https://t.me/kanki_test_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv",
            "https://t.me/kanki_test_bot?start=rn_short",
            "javascript:alert(1)",
            "http://t.me/kanki_test_bot?start=rn_AbCdEfGhIjKlMnOpQrStUv",
            "https://t.me/kanki_test_bot?start=rn_AbCdEfGhIjKlMnOpQrStUv&x=1",
            "https://t.me/a/b?start=rn_AbCdEfGhIjKlMnOpQrStUv",
            "",
        )) {
            renewAnswer = 200 to JSONObject().put("bot_deep_link", bad).toString()
            assertEquals(bad, "bad answer", err())
            assertFalse(bad, AppApi.validRenewLink(bad))
        }
        assertTrue(AppApi.validRenewLink(LINK))
    }

    /** «Buy» with no account: the shop of the panel's bot, or of the app's own bot when the panel's is unknown */
    @Test
    fun buy_opens_the_bots_shop() {
        assertEquals("https://t.me/kanki_test_bot?start=buy", AppApi.buyLink("kanki_test_bot"))
        for (bad in listOf(null, "", "x/../evil", "a b", "ab"))
            assertEquals(bad.toString(), BOT_URL + "?start=buy", AppApi.buyLink(bad))
        assertTrue(isWebUrl(AppApi.buyLink(null)))
    }

    @Test
    fun only_the_404_host_left_gives_its_answer_not_a_crash() {
        val r = AppApi.call(listOf("https://127.0.0.1:${subDomain.port}"), "GET", "/api/app/catalog")
        assertEquals(404, r.status)
        val e = runCatching { AppApi.catalog(listOf("https://127.0.0.1:${subDomain.port}")) }.exceptionOrNull()
        assertTrue(e is PanelError)
    }
}
