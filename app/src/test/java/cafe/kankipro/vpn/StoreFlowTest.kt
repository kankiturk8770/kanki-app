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
                    else 200 to """{"order_id":"AbCdEfGhIjKlMnOpQrStUvWx","ton_amount":"0.925","ton_nano":"925000000","wallet_address":"UQCD39VS5jcptHL8vMjEXrzGaRcCVYto7HUn4bpAOg8xqEBI","memo":"KANKI-APP-ABCDEFGH12","tonkeeper_uri":"ton://x"}"""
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

    @Test
    fun the_store_reaches_the_panel_past_the_subscription_domain() {
        val cat = AppApi.catalog(hosts())
        assertEquals(listOf(11L, 12L), cat.plans.map { it.id })
        assertTrue(cat.tonEnabled && cat.tomanEnabled && cat.bot == "kanki_test_bot")
        assertTrue("the 404 host was tried first, then the panel", seen.take(2) == listOf("sub /api/app/catalog", "panel GET /api/app/catalog"))

        assertEquals(AppApi.Trial.Ok(code), AppApi.trial(hosts(), "a-fresh-device-0000000000"))
        assertEquals(AppApi.Trial.AlreadyClaimed, AppApi.trial(hosts(), "used-device-000000000000"))

        val o = AppApi.tonOrder(hosts(), 12, null, "")
        assertEquals("ton://transfer/UQCD39VS5jcptHL8vMjEXrzGaRcCVYto7HUn4bpAOg8xqEBI?amount=925000000&text=KANKI-APP-ABCDEFGH12", o.uri)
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
}
