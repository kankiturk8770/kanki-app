package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 1.51: a TON order survives the app being closed while the user pays, only as long as the panel keeps its price */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TonPendingTest {
    private val wallet = "UQCD39VS5jcptHL8vMjEXrzGaRcCVYto7HUn4bpAOg8xqEBI"
    private val order = AppApi.TonOrder("AbCdEfGhIjKlMnOpQrStUvWx", "0.542", "542000000", wallet, "KANKI-APP-ABCDEFGH12",
        AppApi.tonUri(wallet, "542000000", "KANKI-APP-ABCDEFGH12"))
    private val now = 1_900_000_000_000L
    private val code = "kanki-7-123456789012345678901234567890123456789"

    @Test
    fun a_saved_order_reads_back_the_same_until_the_panel_drops_its_price() {
        val p = PendingTon(order, now, code, SubSnapshot(12.5, now + 86_400_000L, true))
        val back = PendingTon.parse(p.toJson(), now + 60_000)
        assertEquals(p, back)
        assertEquals(PendingTon.TTL_MS - 60_000, back!!.left(now + 60_000))
        // a new account (no renew) too
        assertEquals(PendingTon(order, now, null, null), PendingTon.parse(PendingTon(order, now, null, null).toJson(), now))
        // two hours on, the panel has expired it: nothing to resume
        assertNull(PendingTon.parse(p.toJson(), now + PendingTon.TTL_MS))
        // a time from the future (clock moved back, or tampered) is not trusted
        assertNull(PendingTon.parse(p.toJson(), now - 5 * 60_000))
    }

    @Test
    fun a_tampered_saved_order_is_never_resumed() {
        val good = JSONObject(PendingTon(order, now, code, null).toJson())
        fun with(k: String, v: Any) = JSONObject(good.toString()).put(k, v).toString()
        for ((what, s) in listOf(
            "an order id with a path" to with("id", "../../api/app/trial/xxxxx"),
            "a short id" to with("id", "abc"),
            "a wallet with a query" to with("wallet", "$wallet?amount=1"),
            "a memo with spaces" to with("memo", "KANKI APP"),
            "a negative amount" to with("nano", "-1"),
            "an amount with letters" to with("nano", "5e9"),
            "no time" to with("at", 0),
            "garbage" to "{not json",
            "too long" to "x".repeat(5000),
        )) assertNull(what, PendingTon.parse(s, now))
        assertNull(PendingTon.parse(null, now))
        // a renew code that is not a code is dropped (the order still resumes, as a new account)
        assertNull(PendingTon.parse(with("renew", "javascript:alert(1)"), now)!!.renewing)
        // the wallet link is always rebuilt from the checked parts, never read from storage
        assertEquals("ton://transfer/$wallet?amount=542000000&text=KANKI-APP-ABCDEFGH12", PendingTon.parse(with("uri", "https://evil.example"), now)!!.order.uri)
    }

    @Test
    fun only_a_wallet_link_is_opened() {
        assertTrue(AppApi.openableWalletUri(order.uri))
        for (bad in listOf("https://app.tonkeeper.com/transfer/$wallet?amount=1", "ton://transfer/", "ton://other/$wallet", "TON://transfer/$wallet",
            "ton://transfer/$wallet" + "x".repeat(600), "javascript:alert(1)", "intent://x#Intent;scheme=ton;end", "file:///sdcard/x", "http://ton.example",
            "ton://transfer/$wallet?text=a b", "ton://transfer/$wallet\n", "content://x", "", "::"))
            assertFalse(bad, AppApi.openableWalletUri(bad))
    }

    @Test
    fun a_catalog_plan_with_impossible_numbers_is_left_out() {
        val c = AppApi.parseCatalog(JSONObject("""{"bot_username":"KankiBot","plans":[
            {"id":1,"name":"ok","gb":20,"days":30,"toman":100000},
            {"id":2,"name":"negative gb","gb":-5,"days":30,"toman":100000},
            {"id":3,"name":"negative days","gb":5,"days":-1,"toman":100000},
            {"id":4,"name":"no price","gb":5,"days":30,"toman":0},
            {"id":-1,"name":"bad id","gb":5,"days":30,"toman":100000},
            {"id":5,"name":"unlimited","gb":0,"days":30,"toman":200000}
        ]}"""))
        assertEquals(listOf(1L, 5L), c.plans.map { it.id })
        val nan = JSONObject().put("plans", org.json.JSONArray().put(JSONObject().put("id", 6).put("toman", 1).put("days", 1).put("gb", "NaN")))
        assertTrue(AppApi.parseCatalog(nan).plans.isEmpty())
        val inf = JSONObject().put("plans", org.json.JSONArray().put(JSONObject().put("id", 6).put("toman", 1).put("days", 1).put("gb", "Infinity")))
        assertTrue(AppApi.parseCatalog(inf).plans.isEmpty())
    }
}
