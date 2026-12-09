package cafe.kankipro.vpn

import org.json.JSONObject
import java.io.IOException

/**
 * API خود برنامه در پنل (`/api/app/…`): کاتالوگ (ربات و روشن بودن تست)، تست رایگان یک‌بار برای هر دستگاه، تخفیف خرید اول
 * بعد از تست، و ۱.۵۳ (پنل ۳.۸۹): لینک یک‌بارمصرف «تمدید در ربات». برنامه خودش هیچ چیزی نمی‌فروشد و هیچ پرداختی را
 * نمی‌بیند: خرید و تمدید فقط در ربات تلگرام است. همیشه HTTPS با همان اعتماد و پین پنل (PanelTls)، بی کوکی، جواب‌ها کوچک
 * و با سقف.
 */
object AppApi {
    class Reply(val status: Int, val json: JSONObject)

    data class Catalog(val bot: String, val apkUrl: String, val trialOn: Boolean)

    /**
     * ۱.۴۷: تخفیف خرید اول این گوشی بعد از تست رایگان (پنل: ۱۵٪ از گرفتن تست تا ۲۴ ساعت بعد از پایانش). برنامه فقط
     * کارت ربات را نشان می‌دهد؛ درصد را خود پنل به لینک تمدید می‌بندد و ربات با آن قیمت می‌دهد. until به ثانیه.
     */
    data class Offer(val pct: Int, val until: Long) {
        fun activeAt(nowMs: Long) = pct > 0 && until * 1000 > nowMs
    }

    sealed class Trial {
        data class Ok(val code: String) : Trial()
        object AlreadyClaimed : Trial()
        object Off : Trial()
        data class Failed(val why: String) : Trial()
    }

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
        val bot = j.optString("bot_username").takeIf { validBot(it) } ?: ""
        return Catalog(bot, j.optString("apk_url").takeIf { it.startsWith("https://") } ?: "", j.optJSONObject("trial")?.optBoolean("on", true) ?: true)
    }

    /** نام کاربری ربات تلگرام: ۵ تا ۳۲ حرف و رقم و _ (همان قاعده‌ی تلگرام) */
    fun validBot(b: String): Boolean = b.length in 5..32 && b.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }

    fun trial(hosts: List<String>, deviceId: String): Trial {
        val r = call(hosts, "POST", "/api/app/trial", JSONObject().put("device_id", deviceId))
        return when (r.status) {
            200 -> r.json.optString("activation_code").takeIf { PanelLink.parse(it) is PanelLink.Input.Code }?.let { Trial.Ok(it) } ?: Trial.Failed("bad answer")
            409 -> Trial.AlreadyClaimed
            403 -> Trial.Off
            else -> Trial.Failed("HTTP ${r.status}")
        }
    }

    /** تخفیف خرید اول این گوشی؛ null وقتی ندارد (یا پنل قدیمی‌تر است) */
    fun offer(hosts: List<String>, deviceId: String): Offer? {
        val r = call(hosts, "POST", "/api/app/offer", JSONObject().put("device_id", deviceId))
        if (r.status != 200) return null
        return parseOffer(r.json)
    }

    /** پاسخ offer؛ درصد ۱ تا ۵۰ و زمان پایان مثبت، وگرنه null */
    fun parseOffer(j: JSONObject): Offer? {
        val pct = j.optInt("pct", 0).takeIf { it in 1..50 } ?: return null
        val until = j.optLong("until", 0).takeIf { it > 0 } ?: return null
        return Offer(pct, until)
    }

    /** چرا پنل لینک تمدید نداد (کد خطای پنل: sales_closed، unknown_activation_code، bot_unavailable، …) */
    class RenewError(val code: String) : IOException(code)

    /**
     * ۱.۵۳: «تمدید اشتراک»: پنل یک توکن یک‌بارمصرف ۳۰ دقیقه‌ای برای حساب همین کد می‌سازد و لینک ربات را می‌دهد
     * (`t.me/<bot>?start=rn_<توکن>`): ربات مستقیم پلن‌های تمدید همین حساب را با همه‌ی روش‌های پرداختش نشان می‌دهد.
     * نه کد و نه قیمت هیچ‌وقت در لینک نیست. deviceId: تخفیف تست همین گوشی (اگر دارد) با توکن به ربات می‌رود.
     */
    fun renew(hosts: List<String>, code: String, deviceId: String?): String {
        val b = JSONObject().put("activation_code", code)
        deviceId?.let { b.put("device_id", it) }
        val r = call(hosts, "POST", "/api/app/renew", b)
        if (r.status != 200) throw RenewError(r.json.optString("error").takeIf { e -> e.length in 1..40 && e.all { it in 'a'..'z' || it == '_' } } ?: "HTTP ${r.status}")
        return r.json.optString("bot_deep_link").takeIf { validRenewLink(it) } ?: throw RenewError("bad answer")
    }

    /** فقط t.me با شروع rn_ و توکن ۲۲ حرفی (هیچ لینک دیگری از جواب پنل باز نمی‌شود) */
    fun validRenewLink(l: String): Boolean = RENEW_LINK.matches(l)

    private val RENEW_LINK = Regex("^https://t\\.me/[A-Za-z0-9_]{5,32}\\?start=rn_[A-Za-z0-9]{22}$")

    /** «خرید اشتراک» بی حساب: فروشگاه همان ربات (`?start=buy`)؛ ربات ناشناخته = ربات خود برنامه */
    fun buyLink(bot: String?): String = "https://t.me/" + (bot?.takeIf { validBot(it) } ?: BOT_URL.removePrefix("https://t.me/")) + "?start=buy"
}
