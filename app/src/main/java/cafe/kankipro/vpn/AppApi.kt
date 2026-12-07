package cafe.kankipro.vpn

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * API خود برنامه در پنل (`/api/app/…`): فهرست پلن‌ها، تست رایگان یک‌بار برای هر دستگاه، سفارش TON (Tonkeeper)، وضعیت سفارش
 * (فقط خواندن؛ پرداخت را فقط پنل از روی خود شبکه‌ی TON تأیید می‌کند) و خرید تومانی از راه ربات. همیشه HTTPS با همان
 * اعتماد و پین پنل (PanelTls)، بی کوکی، جواب‌ها کوچک و با سقف.
 */
object AppApi {
    class Reply(val status: Int, val json: JSONObject)

    data class Plan(val id: Long, val name: String, val gb: Double, val days: Int, val users: Int, val toman: Long, val badge: String)

    data class Catalog(val bot: String, val tonEnabled: Boolean, val tomanEnabled: Boolean, val plans: List<Plan>, val apkUrl: String, val trialOn: Boolean)

    /**
     * ۱.۴۷: پیش‌نمایش قیمت مرحله‌ی ۲ فروشگاه (`POST /api/app/quote` پنل ۳.۸۲، فقط خواندنی: سفارشی ساخته نمی‌شود و کد تخفیف
     * مصرف نمی‌شود). همه‌ی اعداد همان‌اند که سفارش همین پلن می‌گیرد؛ هر کدام که نیامد یا بی‌معنی بود null.
     */
    /**
     * ۱.۴۷: تخفیف خرید اول این گوشی بعد از تست رایگان (پنل ۳.۸۲.۳: ۱۵٪ از گرفتن تست تا ۲۴ ساعت بعد از پایانش). قیمت هر پلن
     * با تخفیف را خود پنل می‌دهد؛ برنامه فقط نشان می‌دهد و هیچ‌وقت درصدی به پنل نمی‌فرستد. until به ثانیه.
     */
    data class Offer(val pct: Int, val until: Long, val prices: Map<Long, Long>) {
        fun activeAt(nowMs: Long) = pct > 0 && until * 1000 > nowMs
    }

    data class Quote(val amountToman: Long, val usdAmount: Double?, val usdTomanRate: Long?, val tonUsdRate: Double?, val tonAmount: String?,
                     val tonEnabled: Boolean, val discountPct: Int)

    data class TonOrder(
        val orderId: String, val tonAmount: String, val tonNano: String, val wallet: String, val memo: String, val uri: String,
        /** نرخ‌هایی که پنل همین سفارش را با آن‌ها قیمت داده (فقط برای نمایش؛ هیچ‌وقت در برنامه حساب نمی‌شوند). null = پنل نفرستاد */
        val rates: OrderRates? = null,
    )

    /** amount_toman، usd_amount، usd_toman_rate و ton_usd_rate پاسخ سفارش؛ هر کدام که نیامد یا نامعتبر بود null */
    data class OrderRates(val amountToman: Long?, val usdAmount: Double?, val usdTomanRate: Long?, val tonUsdRate: Double?) {
        /** خط نرخ‌ها فقط وقتی هر دو نرخ آمده‌اند */
        val hasRateLine get() = usdTomanRate != null && tonUsdRate != null
    }

    sealed class Trial {
        data class Ok(val code: String) : Trial()
        object AlreadyClaimed : Trial()
        object Off : Trial()
        data class Failed(val why: String) : Trial()
    }

    /** وضعیت یک سفارش: pending، paid (با کد فعال‌سازی) یا expired */
    data class Status(val status: String, val code: String?)

    private const val MAX_BODY = 256 shl 10

    /** باز کردن اتصال یک آدرس (همیشه PanelTls: فقط HTTPS با اعتماد و پین پنل)؛ تست‌ها یک سرور محلی جایش می‌گذارند */
    @Volatile internal var opener: (String) -> java.net.HttpURLConnection = { PanelTls.open(it) }

    /** میزبان‌ها به ترتیب: میزبان حساب (اگر هست)، بعد میزبان‌های این نسخه */
    fun hosts(base: String?): List<String> =
        (listOfNotNull(base?.let { SubscriptionApi.canon(it) }) + (SubscriptionApi.DEFAULT_HOST?.let { SubscriptionApi.hosts(it) } ?: emptyList()) +
            listOfNotNull(SubscriptionApi.panelSubBase?.let { SubscriptionApi.canon(it) }?.takeIf { it.startsWith("https://") })).distinct()

    /**
     * یک درخواست روی اولین میزبانی که جواب HTTP داد (خطای شبکه = میزبان بعدی؛ هر جواب HTTP، حتی ۴۰۹، همان جواب است)
     */
    fun call(hosts: List<String>, method: String, path: String, body: JSONObject? = null): Reply {
        if (hosts.isEmpty()) throw PanelError(PanelError.Kind.NO_HOSTS)
        var last: Exception? = null
        var lastReply: Reply? = null
        for (h in hosts) {
            try {
                val c = opener(h.trimEnd('/') + path)
                try {
                    c.requestMethod = method
                    c.connectTimeout = 10_000
                    c.readTimeout = 15_000
                    c.useCaches = false
                    c.setRequestProperty("User-Agent", "KankiVPN-Android")
                    c.setRequestProperty("Accept", "application/json")
                    if (body != null) {
                        val bytes = body.toString().toByteArray(Charsets.UTF_8)
                        c.doOutput = true
                        c.setRequestProperty("Content-Type", "application/json")
                        c.setFixedLengthStreamingMode(bytes.size)
                        c.outputStream.use { it.write(bytes) }
                    }
                    val st = c.responseCode
                    val stream = if (st in 200..299) c.inputStream else c.errorStream
                    val text = stream?.use { read(it) } ?: ""
                    val json = runCatching { JSONObject(text) }.getOrNull()
                    // میزبانی که این API را ندارد (دامنه‌ی اشتراک یا واسط ایران با پنل قدیمی: ۴۰۴، صفحه‌ی غیر JSON، ۵۰۲…)
                    // جواب نهایی نیست: میزبان بعدی امتحان می‌شود
                    if (json == null || st in NOT_HERE) { lastReply = Reply(st, json ?: JSONObject()); continue }
                    return Reply(st, json)
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                last = e
            }
        }
        lastReply?.let { return it }
        throw PanelError.of(last ?: IOException("no host answered"))
    }

    /** جواب‌هایی که یعنی «این API روی این میزبان نیست / واسط جواب نداد» (۴۰۹ و ۴۰۳ و ۴۰۰ جواب واقعی پنل‌اند) */
    private val NOT_HERE = setOf(404, 405, 421, 502, 503, 504, 520, 521, 522, 523, 524, 525, 526)

    private fun read(input: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BODY) throw PanelError(PanelError.Kind.PARSE)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun catalog(hosts: List<String>): Catalog {
        val r = call(hosts, "GET", "/api/app/catalog")
        if (r.status != 200) throw PanelError(PanelError.Kind.HTTP)
        return parseCatalog(r.json)
    }

    fun parseCatalog(j: JSONObject): Catalog {
        val list = j.optJSONArray("plans") ?: JSONArray()
        val plans = (0 until list.length()).mapNotNull { i ->
            val p = list.optJSONObject(i) ?: return@mapNotNull null
            val id = p.optLong("id", 0)
            val toman = p.optLong("toman", 0)
            if (id <= 0 || toman <= 0) return@mapNotNull null
            // a negative, NaN or infinite size, or negative days, is not a plan the store can show
            val gb = p.optDouble("gb", 0.0)
            val days = p.optInt("days", 0)
            if (!gb.isFinite() || gb < 0.0 || days < 0) return@mapNotNull null
            Plan(id, p.optString("name").take(80), gb, days, p.optInt("users", 1).coerceAtLeast(1), toman, p.optString("badge").take(24))
        }.take(4)
        val bot = j.optString("bot_username").takeIf { b -> b.length in 5..32 && b.all { it.isLetterOrDigit() || it == '_' } } ?: ""
        return Catalog(bot, j.optBoolean("ton_enabled"), j.optBoolean("toman_enabled"), plans, j.optString("apk_url").takeIf { it.startsWith("https://") } ?: "",
            j.optJSONObject("trial")?.optBoolean("on", true) ?: true)
    }

    fun trial(hosts: List<String>, deviceId: String): Trial {
        val r = call(hosts, "POST", "/api/app/trial", JSONObject().put("device_id", deviceId))
        return when (r.status) {
            200 -> r.json.optString("activation_code").takeIf { PanelLink.parse(it) is PanelLink.Input.Code }?.let { Trial.Ok(it) } ?: Trial.Failed("bad answer")
            409 -> Trial.AlreadyClaimed
            403 -> Trial.Off
            else -> Trial.Failed("HTTP ${r.status}")
        }
    }

    /** سفارش TON: code = تمدید همین اشتراک، null = اشتراک تازه */
    fun tonOrder(hosts: List<String>, planId: Long, code: String?, discount: String?, deviceId: String? = null): TonOrder {
        val b = JSONObject().put("plan_id", planId)
        deviceId?.let { b.put("device_id", it) }
        if (code != null) b.put("activation_code", code) else b.put("new_account", true)
        discount?.trim()?.takeIf { it.isNotEmpty() }?.let { b.put("discount_code", it) }
        val r = call(hosts, "POST", "/api/app/orders", b)
        if (r.status != 200) throw OrderError(r.json.optString("error").ifBlank { "HTTP ${r.status}" })
        val j = r.json
        val id = j.optString("order_id").takeIf { s -> s.length == 24 && s.all { it.isLetterOrDigit() } } ?: throw OrderError("bad answer")
        val wallet = j.optString("wallet_address").takeIf { s -> s.length in 48..80 && s.all { it.isLetterOrDigit() || it in "-_:" } } ?: throw OrderError("bad answer")
        val nano = j.optString("ton_nano").takeIf { s -> s.isNotEmpty() && s.length <= 24 && s.all { it.isDigit() } } ?: throw OrderError("bad answer")
        val memo = j.optString("memo").takeIf { s -> s.length in 6..40 && s.all { it.isLetterOrDigit() || it == '-' } } ?: throw OrderError("bad answer")
        val uri = tonUri(wallet, nano, memo)
        return TonOrder(id, j.optString("ton_amount").takeIf { s -> s.all { it.isDigit() || it == '.' } && s.isNotEmpty() } ?: nano, nano, wallet, memo, uri, orderRates(j))
    }

    /** the wallet link of an order, built only from the order's checked parts */
    fun tonUri(wallet: String, nano: String, memo: String) = "ton://transfer/$wallet?amount=$nano&text=$memo"

    /** only a wallet link the app itself built is ever opened: ton://transfer/… (or an https wallet page) */
    fun openableWalletUri(uri: String): Boolean {
        val u = runCatching { java.net.URI(uri) }.getOrNull() ?: return false
        return u.scheme?.lowercase() in setOf("ton", "https") && uri.none { it.isWhitespace() || it.isISOControl() }
    }

    /** نرخ‌های سفارش از پاسخ پنل: فقط عدد مثبت و در بازه‌ی معقول؛ رشته، منفی، NaN یا عدد بزرگ = null (آن بخش پنهان می‌شود) */
    fun orderRates(j: JSONObject): OrderRates? {
        fun num(k: String, max: Double): Double? {
            val v = j.opt(k) as? Number ?: return null
            return v.toDouble().takeIf { it.isFinite() && it > 0.0 && it <= max }
        }
        fun whole(k: String, max: Double): Long? = num(k, max)?.takeIf { it % 1.0 == 0.0 }?.toLong()
        val r = OrderRates(whole("amount_toman", 1e12), num("usd_amount", 1e7), whole("usd_toman_rate", 1e8), num("ton_usd_rate", 1e5))
        return r.takeIf { it.amountToman != null || it.usdAmount != null || it.usdTomanRate != null || it.tonUsdRate != null }
    }

    class OrderError(val code: String) : IOException(code)

    /** قیمت لحظه‌ای یک پلن پیش از انتخاب روش پرداخت؛ کد تخفیف نامعتبر → OrderError("invalid_discount_code") */
    fun quote(hosts: List<String>, planId: Long, discount: String?, deviceId: String? = null): Quote {
        val b = JSONObject().put("plan_id", planId)
        deviceId?.let { b.put("device_id", it) }
        discount?.trim()?.takeIf { it.isNotEmpty() }?.let { b.put("discount_code", it) }
        val r = call(hosts, "POST", "/api/app/quote", b)
        // پنل پلن نامعلوم را با «unknown_plan» رد می‌کند؛ ۴۰۴ بی‌متن = پنل قدیمی‌تر از ۳.۸۲.۱ که quote ندارد (پرداخت TON
        // همچنان کار می‌کند و نرخ‌ها را با خود سفارش نشان می‌دهد)
        if (r.status == 404) throw OrderError(r.json.optString("error").takeIf { it == "unknown_plan" } ?: "quote_unavailable")
        if (r.status != 200) throw OrderError(r.json.optString("error").ifBlank { "HTTP ${r.status}" })
        return parseQuote(r.json) ?: throw OrderError("bad answer")
    }

    /** تخفیف خرید اول این گوشی؛ null وقتی ندارد (یا پنل قدیمی‌تر است) */
    fun offer(hosts: List<String>, deviceId: String): Offer? {
        val r = call(hosts, "POST", "/api/app/offer", JSONObject().put("device_id", deviceId))
        if (r.status != 200) return null
        return parseOffer(r.json)
    }

    /** پاسخ offer؛ درصد ۱ تا ۵۰ و قیمت‌های مثبت، وگرنه null (یا آن قیمت نادیده گرفته می‌شود) */
    fun parseOffer(j: JSONObject): Offer? {
        val pct = j.optInt("pct", 0).takeIf { it in 1..50 } ?: return null
        val until = j.optLong("until", 0).takeIf { it > 0 } ?: return null
        val list = j.optJSONArray("plans")
        val prices = buildMap {
            if (list != null) for (i in 0 until list.length()) {
                val p = list.optJSONObject(i) ?: continue
                val id = p.optLong("id", 0)
                val t = p.optLong("offer_toman", 0)
                val full = p.optLong("toman", 0)
                if (id > 0 && t in 1..<full) put(id, t)
            }
        }
        return Offer(pct, until, prices)
    }

    /** پاسخ quote؛ null وقتی مبلغ تومانی نیامده (بقیه‌ی نرخ‌ها هر کدام نیامد فقط پنهان می‌شود) */
    fun parseQuote(j: JSONObject): Quote? {
        val r = orderRates(j) ?: return null
        val amount = r.amountToman ?: return null
        val ton = j.optString("ton_amount").takeIf { s -> s.length in 1..24 && s.all { it.isDigit() || it == '.' } && s.count { it == '.' } <= 1 && s.first() != '.' }
        val pct = j.optInt("discount_pct", 0).takeIf { it in 0..90 } ?: 0
        return Quote(amount, r.usdAmount, r.usdTomanRate, r.tonUsdRate, ton, j.optBoolean("ton_enabled", true), pct)
    }

    /**
     * وضعیت یک سفارش TON (پنل ۳.۸۵، فقط‌خواندنی): `POST /api/app/orders/{id}/status {device_id}`. پنل فقط به همان دستگاهی
     * جواب می‌دهد که سفارش را ساخت؛ ۴۰۴ (سفارش نیست، یا مال این دستگاه نیست) = expired. «paid» بی کد معتبر هنوز pending است
     * (کد جعلی هرگز «پرداخت شد» نیست)؛ هر وضعیت ناشناخته‌ی دیگر pending.
     */
    fun status(hosts: List<String>, orderId: String, deviceId: String): Status {
        if (!PendingTon.validOrderId(orderId)) return Status("expired", null)
        val r = call(hosts, "POST", "/api/app/orders/$orderId/status", JSONObject().put("device_id", deviceId))
        if (r.status == 404) return Status("expired", null)
        if (r.status != 200) throw OrderError("HTTP ${r.status}")
        val st = r.json.optString("status").takeIf { it in setOf("pending", "paid", "expired") } ?: "pending"
        val code = r.json.optString("activation_code").takeIf { it.length <= 120 && PanelLink.parse(it) is PanelLink.Input.Code }
        return Status(if (st == "paid" && code == null) "pending" else st, code)
    }

    /** خرید تومانی از راه ربات: لینک t.me/<bot>?start=pay_<توکن> و خود توکن (برنامه با آن وضعیت خرید را می‌خواند) */
    data class TomanIntent(val link: String, val token: String)

    fun tomanIntent(hosts: List<String>, planId: Long, code: String?, deviceId: String? = null): TomanIntent {
        val b = JSONObject().put("plan_id", planId)
        deviceId?.let { b.put("device_id", it) }
        if (code != null) b.put("activation_code", code)
        val r = call(hosts, "POST", "/api/app/toman-intent", b)
        if (r.status != 200) throw OrderError(r.json.optString("error").ifBlank { "HTTP ${r.status}" })
        val link = r.json.optString("bot_deep_link").takeIf { validBotLink(it) } ?: throw OrderError("bad answer")
        return TomanIntent(link, link.substringAfter("start=pay_"))
    }

    /**
     * وضعیت یک خرید تومانی (پنل ۳.۸۴.۱، فقط‌خواندنی): pending، paid (با کد حساب)، rejected، expired. پنل فقط به همان
     * دستگاهی جواب می‌دهد که خرید را ساخت (شناسه‌ی دستگاه در بدنه، نه در آدرس)؛ توکن تنها، که در لینک تلگرام هست، هیچ
     * جوابی نمی‌گیرد. ۴۰۴ یعنی پنل این توکن را برای این دستگاه ندارد: expired. هر وضعیت دیگری pending خوانده می‌شود.
     */
    fun tomanStatus(hosts: List<String>, token: String, deviceId: String): Status {
        if (!PendingToman.validToken(token)) return Status("expired", null)
        val r = call(hosts, "POST", "/api/app/toman-intent/status", JSONObject().put("token", token).put("device_id", deviceId))
        if (r.status == 404) return Status("expired", null)
        if (r.status != 200) throw OrderError("HTTP ${r.status}")
        val st = r.json.optString("status").takeIf { it in setOf("pending", "paid", "rejected", "expired") } ?: "pending"
        val code = r.json.optString("activation_code").takeIf { it.length <= 120 && PanelLink.parse(it) is PanelLink.Input.Code }
        return Status(if (st == "paid" && code == null) "pending" else st, code)
    }

    /** فقط t.me با شروع pay_ و توکن کوتاه (هیچ لینک دیگری باز نمی‌شود) */
    fun validBotLink(l: String): Boolean = Regex("^https://t\\.me/[A-Za-z0-9_]{5,32}\\?start=pay_[A-Za-z0-9]{22}$").matches(l)
}

