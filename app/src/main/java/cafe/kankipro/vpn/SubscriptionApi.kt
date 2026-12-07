package cafe.kankipro.vpn

import java.io.IOException

/** یک کانفیگ قابل دانلود از صفحه‌ی اشتراک */
data class ConfigLink(
    val protocol: String,   // مثل amneziawg ، wireguard ، hysteria2
    val node: String,       // مثل local
    val nodeName: String,   // مثل GERMANY-GAMING
    val url: String,
)

/** اطلاعات حساب کاربر که از صفحه‌ی اشتراک خوانده می‌شود */
data class Account(
    val username: String,
    val status: String,
    val dataRemaining: String,
    val used: String,
    val connections: String,
    val timeRemaining: String,
    val expiry: String,
    val configs: List<ConfigLink>,
    /** زمان انقضا (میلی‌ثانیه)؛ null یعنی نامحدود */
    val expiresAt: Long? = null,
    /** زمان ساخت اشتراک (میلی‌ثانیه، created_ts پنل)؛ برای سهم زمان مانده در تب اشتراک */
    val createdAt: Long? = null,
    /** کل حجم و حجم مصرفی به گیگابایت (اگر پنل داده باشد) */
    val limitGb: Double? = null,
    val usedGb: Double? = null,
    /** پیامی که ادمین در پنل (ربات فروش › پیام اپ) نوشته؛ ربات صفحه‌ی اول نشانش می‌دهد */
    val notice: AppNotice? = null,
    /** DNS کانکی (رفع تحریم)؛ null یعنی این کاربر DNS ندارد */
    val dns: DnsInfo? = null,
    /** ۱.۴۶: DNS در پلن هست ولی پنل الان سرور DNS فعالی ندارد (پنل ۳.۷۷.۳ «unavailable» می‌فرستد) */
    val dnsUnavailable: Boolean = false,
    /** لینک‌های Xray این کاربر (vless:// vmess:// trojan:// ss://) */
    val xray: List<XrayLink> = emptyList(),
    /** خروجی واقعی هر سرور (شناسه‌ی نود ← IP، کشور، شهر) که پنل ۳.۵.۷ به بعد می‌دهد؛ خالی یعنی پنل قدیمی */
    val exits: Map<String, ExitInfo> = emptyMap(),
    /** مسیر AmneziaWG هر سرور (پنل ۳.۹.۱ به بعد)؛ خالی یعنی پنل قدیمی (برنامه خودش حدس می‌زند) */
    val awg: Map<String, AwgRoute> = emptyMap(),
    /** راه هر پروتکل هر سرور (شناسه‌ی نود ← پروتکل ← «tunnel» یا «direct»)؛ پنل ۳.۹.۵ به بعد، خالی یعنی پنل قدیمی */
    val viaProto: Map<String, Map<String, String>> = emptyMap(),
    /** لینک‌های Xray با شناسه‌ی «سرور» برنامه (xray-…)؛ راه (via) و ردیف (group) هر لینک از همین‌جا خوانده می‌شود */
    val xrayById: Map<String, XrayLink> = emptyMap(),
)

/**
 * via: کانفیگ AmneziaWG همین سرور از تانل (سرور ایران) می‌رود یا مستقیم به خود سرور.
 * direct: آدرس کانفیگ دوم «مستقیم» (فقط برای تانل‌ها؛ خالی = ندارد). پنل این آدرس را فقط وقتی می‌دهد
 * که واقعاً به همین سرور اشاره کند، پس کانفیگ مستقیم هیچ‌وقت به سرور دیگری نمی‌رود.
 */
data class AwgRoute(val via: String, val direct: String)

/** جایی که ترافیک یک سرور واقعاً از آن به اینترنت می‌رود (برای کانفیگ تانل، سرور خارج؛ نه سرور ایران) */
data class ExitInfo(val ip: String, val iso: String, val city: String, val geo: Geo?)

/** یک سرور DNS کانکی. role: relay (داخل ایران) یا exit (خارج) */
data class DnsServer(
    val id: String,
    val name: String,
    val note: String,
    val role: String,
    val ip: String,
    val host: String,
    /** آدرس Private DNS (DoT) مخصوص همین کاربر */
    val dot: String,
    val doh: String,
    /** آدرس ثبت IP (HTTPS) و نسخه‌ی HTTP آن روی خود IP */
    val register: String,
    val registerHttp: String,
    /** ریلی (داخل ایران): شناسه و اسم سرور خارجی که تانلش به آن می‌رسد */
    val exit: String = "",
    val exitName: String = "",
)

data class DnsInfo(val token: String, val servers: List<DnsServer>)

/** exit: جایی که ترافیک این لینک از آن به اینترنت می‌رود (پنل ۳.۶.۳ به بعد) */
/**
 * یک لینک Xray از داده‌ی صفحه‌ی اشتراک. پنل (طرح بعدی) می‌تواند خودش بگوید این لینک تانل است یا مستقیم (`via`) و با کدام
 * لینک دیگر یک ردیف است (`group`)؛ اگر نگفت، برنامه از روی اسم حدس می‌زند (اسم کپی تانل با «🇮🇷→» شروع می‌شود).
 */
data class XrayLink(val name: String, val link: String, val exit: ExitInfo? = null, val via: String = "", val group: String = "")

/** پیام ادمین. until: زمان پایان به میلی‌ثانیه (۰ یعنی تا وقتی ادمین پاکش کند) */
data class AppNotice(val id: String, val text: String, val until: Long)

object SubscriptionApi {
    @Volatile internal var CONFIGURED: List<String> = parseHosts(BuildConfig.PANEL_HOSTS)

    /** «https://میزبان[:پورت]» های یک فهرست (ویرگول، فاصله یا خط تازه)؛ مسیر (/admin، /sub/…) و / آخر حذف می‌شود */
    fun parseHosts(spec: String): List<String> = PanelLink.hosts(spec)


    /** اگر کاربر فقط کد را وارد کند، این آدرس (null = این نسخه آدرسی نمی‌شناسد؛ لینک کامل لازم است) */
    val DEFAULT_HOST: String? get() = CONFIGURED.firstOrNull()

    fun canon(base: String): String = base.trimEnd('/')

    /** آدرس لینک ساب سرور ایران که خود پنل در صفحه‌ی اشتراک داده (sub_base)؛ اگر ادمین دامنه را عوض کند، برنامه هم */
    @Volatile var panelSubBase: String? = null

    /** همه‌ی آدرس‌های اشتراک کانکی؛ هر کدام همان صفحه‌ی اشتراک و همان لینک کانفیگ‌ها را می‌دهد */
    val KANKI_HOSTS: List<String> get() = (CONFIGURED + listOfNotNull(panelSubBase)).distinct()

    /** آدرسی که آخرین بار زودتر از همه جواب داد (اول همان امتحان می‌شود) */
    @Volatile var preferred: String? = null

    /**
     * آدرس‌هایی که امتحان می‌شوند. پنل کانکی: همه‌ی آدرس‌هایش، اول آنکه آخرین بار جواب داد؛
     * پنل‌های دیگر فقط خودشان.
     */
    fun hosts(base: String): List<String> {
        val b = canon(base)
        if (b !in KANKI_HOSTS) return listOf(b)
        val p = preferred?.takeIf { it in KANKI_HOSTS }
        return (listOfNotNull(p) + KANKI_HOSTS).distinct()
    }

    /** همان آدرس روی میزبان‌های جایگزین (برای لینک کانفیگ‌ها وقتی میزبان اصلی در دسترس نیست) */
    fun alternates(url: String): List<String> {
        val h = KANKI_HOSTS.firstOrNull { url.startsWith("$it/") } ?: return listOf(url)
        val path = url.removePrefix(h)
        return (listOf(url) + hosts(h).map { it + path }).distinct()
    }

    /** مثل fetch، ولی همه‌ی میزبان‌ها با هم امتحان می‌شوند و اولین جواب سالم برمی‌گردد */
    fun fetchAny(url: String): String = race(alternates(url)).second

    /**
     * همه‌ی آدرس‌ها با هم (نه یکی‌یکی با ۱۵ ثانیه انتظار برای هر کدام): اولین جواب سالم برنده است و بقیه
     * رها می‌شوند. آدرس ترجیحی ۳۰۰ میلی‌ثانیه زودتر شروع می‌کند تا اگر سالم است، همیشه همان بماند
     * (یک آدرس ثابت، بدون پریدن بین سرورها). (آدرس برنده، متن)
     */
    fun race(urls: List<String>, code: String? = null): Pair<String, String> = raceWith(urls) { fetch(it, code) }

    /**
     * همان race برای هر کاری روی هر آدرس (block)؛ اگر همه شکست خوردند، مفیدترین دلیل (PanelError) برمی‌گردد: «کد
     * ناشناخته»ی یک پنل واقعی مهم‌تر از قطع بودن یک واسطه است.
     */
    fun raceWith(items: List<String>, deadlineMs: Long = RACE_MS, block: (String) -> String): Pair<String, String> {
        if (items.isEmpty()) throw PanelError(PanelError.Kind.NO_HOSTS)
        if (items.size == 1) return try { items[0] to block(items[0]) } catch (e: Exception) { throw PanelError.of(e) }
        val done = java.util.concurrent.LinkedBlockingQueue<Result<Pair<String, String>>>()
        // ۱.۳۷: وقتی یکی جواب داد، آدرس‌هایی که هنوز شروع نکرده‌اند دیگر کد اشتراک را نمی‌گیرند
        val over = java.util.concurrent.atomic.AtomicBoolean(false)
        val threads = items.mapIndexed { i, u ->
            Thread {
                // آدرس‌هایی که دیر رسیدند بعد از برنده interrupt می‌شوند: offer هیچ‌وقت منتظر نمی‌ماند و خطا نمی‌دهد
                val slept = i == 0 || runCatching { Thread.sleep(300) }.isSuccess
                if (slept && !over.get() && !Thread.currentThread().isInterrupted) done.offer(runCatching { u to block(u) })
                else done.offer(Result.failure(PanelError(PanelError.Kind.NETWORK)))
            }.apply { isDaemon = true; start() }
        }
        var best: PanelError? = null
        // one deadline for the whole race (not 45 s per host)
        val end = System.nanoTime() + deadlineMs * 1_000_000L
        repeat(items.size) {
            val left = (end - System.nanoTime()) / 1_000_000L
            if (left <= 0) { threads.forEach { it.interrupt() }; throw best ?: PanelError(PanelError.Kind.NETWORK) }
            val r = done.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS) ?: run {
                threads.forEach { it.interrupt() }
                throw best ?: PanelError(PanelError.Kind.NETWORK)
            }
            r.onSuccess { ok ->
                over.set(true)
                threads.forEach { it.interrupt() }
                KANKI_HOSTS.firstOrNull { ok.first == it || ok.first.startsWith("$it/") }?.let { preferred = it }
                return ok
            }.onFailure { best = PanelError.better(best, PanelError.of(it)) }
        }
        throw best ?: PanelError(PanelError.Kind.NETWORK)
    }

    /** the whole wait of [raceWith], however many hosts */
    const val RACE_MS = 45_000L

    /** سرآیند کد اشتراک (پنل ۳.۶۷.۱ به بعد)؛ کد دیگر در هیچ آدرسی نیست */
    const val CODE_HEADER = "X-Kanki-Sub"

    /**
     * آدرسی که کد اشتراک در خودش دارد (`?sub=`) ← (همان آدرس بی کد، کد). کد بی آدرس (صفحه‌ی اشتراک) ← خودش.
     */
    fun splitCode(url: String, code: String? = null): Pair<String, String?> {
        val q = url.indexOf('?')
        if (q < 0) return url to code
        val end = url.indexOf('#', q).let { if (it < 0) url.length else it }
        val parts = url.substring(q + 1, end).split('&').filter { it.isNotEmpty() }
        val sub = parts.firstOrNull { it.startsWith("sub=") } ?: return url to code
        val c = runCatching { java.net.URLDecoder.decode(sub.removePrefix("sub="), "UTF-8") }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: return url to code
        val rest = parts.filterNot { it.startsWith("sub=") }
        return (url.substring(0, q) + (if (rest.isEmpty()) "" else "?" + rest.joinToString("&")) + url.substring(end)) to c
    }

    /**
     * یک درخواست به پنل. کد اشتراک فقط در سرآیند X-Kanki-Sub می‌رود (نه در آدرس، که در لاگ‌ها می‌ماند)؛ پنل یا
     * واسطه‌ی قدیمی آن را نمی‌شناسد و «پیدا نشد» / «روش مجاز نیست» می‌دهد: آن‌وقت یک بار همان آدرس قدیمی (کد در آدرس).
     * code: کد صفحه‌ی اشتراک (برای /sub/me)؛ برای لینک کانفیگ از خود آدرس برداشته می‌شود.
     */
    fun fetch(url: String, code: String? = null): String {
        val (bare, c) = splitCode(url, code)
        if (c == null) return fetchOnce(url, null, null)
        val headerUrl = if (url.endsWith("/sub/$c")) url.removeSuffix("/sub/$c") + "/sub/me" else bare
        return try {
            fetchOnce(headerUrl, c, c)
        } catch (e: HttpStatus) {
            if (e.code !in FALLBACK) throw e
            fetchOnce(if (headerUrl.endsWith("/sub/me")) headerUrl.removeSuffix("/sub/me") + "/sub/$c" else url, null, c)
        }
    }

    /** جواب‌هایی که یعنی «این میزبان /sub/me یا سرآیند را نمی‌شناسد»: همان کد با آدرس قدیمی امتحان می‌شود */
    private val FALLBACK = setOf(400, 401, 403, 404, 405)

    /**
     * صفحه‌ی اشتراک یک حساب روی یک میزبان (origin): اول /sub/me با سرآیند، بعد (فقط اگر میزبان آن را رد کرد) /sub/<کد>.
     */
    fun page(origin: String, code: String): String = fetch("$origin/sub/$code", code)

    /**
     * کد کامل حسابی که کاربر فقط با رمز کوتاه (ارقام کد) یا لینک هش‌شده (/sub/h/<hash>) آمده: صفحه بی رمزگذاری
     * (پنل جواب رمزشده را با کد کامل می‌بندد که این‌جا هنوز معلوم نیست) خوانده و کد از خود صفحه برداشته می‌شود.
     */
    fun discover(origin: String, input: PanelLink.Input): String {
        val html = when (input) {
            is PanelLink.Input.Bare -> try {
                fetchOnce("$origin/sub/me", input.digits, null, seal = false)
            } catch (e: HttpStatus) {
                if (e.code in FALLBACK) throw PanelError(PanelError.Kind.BARE_UNSUPPORTED, e) else throw e
            }
            is PanelLink.Input.Hash -> fetchOnce("$origin/sub/h/${input.hash}", null, null, seal = false)
            is PanelLink.Input.Code -> return input.code
        }
        if (!looksLikePage(html)) throw PanelError(PanelError.Kind.PARSE)
        return PanelLink.codeInPage(html, (input as? PanelLink.Input.Bare)?.digits) ?: throw PanelError(PanelError.Kind.PARSE)
    }

    /** صفحه‌ی اشتراک کانکی است (نه صفحه‌ی خطای یک واسطه یا CDN با کد ۲۰۰) */
    fun looksLikePage(html: String): Boolean =
        html.contains("/api/config/") || Regex("""(?is)<script[^>]*id="data"""").containsMatchIn(html) || Regex("(?is)<h1[^>]*>").containsMatchIn(html)

    /** حجم بی‌سقف (limit_gb == 0) */
    const val UNLIMITED = "∞ / نامحدود"

    /** جواب غیر ۲۰۰ پنل */
    class HttpStatus(val code: Int) : IOException("HTTP $code")

    private const val MAX_BODY = 8 shl 20
    private const val MAX_REDIRECTS = 3

    /**
     * یک درخواست. تغییر مسیر فقط روی همان https://میزبان:پورت دنبال می‌شود (مثلاً / آخر یا مسیر اصلی)؛ میزبان دیگر یا
     * http هرگز (کد اشتراک در سرآیند است و نباید به جای دیگری برود). seal=false: جواب رمزشده خواسته نمی‌شود.
     */
    private fun fetchOnce(url: String, header: String?, code: String?, seal: Boolean = true): String {
        var at = url
        repeat(MAX_REDIRECTS + 1) {
            val c = PanelTls.open(at)
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "KankiVPN-Android")
            c.setRequestProperty("Accept", "text/html, application/json, text/plain")
            if (header != null) c.setRequestProperty(CODE_HEADER, header)
            // شناسه‌ی گوشی (لیست دستگاه‌های پنل) و کانفیگ رمزشده (Seal.kt)
            val dev = Seal.device
            if (dev != null) c.setRequestProperty("X-Kanki-Device", dev)
            if (dev != null && seal) c.setRequestProperty("X-Kanki-Seal", Seal.VERSION)
            try {
                val status = c.responseCode
                if (status in 300..399 && status != 304) {
                    at = sameOrigin(at, c.getHeaderField("Location")) ?: throw HttpStatus(status)
                    return@repeat
                }
                if (status != 200) throw HttpStatus(status)
                val body = readBody(c.inputStream)
                if (!Seal.isSealed(body)) return body
                val sub = code ?: Seal.codeOf(url)?.takeIf { it != "me" && it != "h" }
                if (dev == null || sub == null) throw PanelError(PanelError.Kind.SEAL)
                return try { Seal.open(body, sub, dev) } catch (e: IOException) { throw PanelError(PanelError.Kind.SEAL, e) }
            } finally {
                c.disconnect()
            }
        }
        throw HttpStatus(310)
    }

    private fun readBody(input: java.io.InputStream): String = input.use { s ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 shl 10)
        while (true) {
            val n = s.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BODY) throw PanelError(PanelError.Kind.PARSE)
        }
        out.toString(Charsets.UTF_8.name())
    }

    /** the target of a redirect when it stays on the same https origin (scheme, host and port); null otherwise */
    fun sameOrigin(from: String, location: String?): String? {
        if (location.isNullOrBlank() || location.length > 2048) return null
        val base = runCatching { java.net.URI(from) }.getOrNull() ?: return null
        val to = runCatching { base.resolve(location.trim()) }.getOrNull() ?: return null
        if (!to.scheme.equals("https", ignoreCase = true) || to.rawUserInfo != null) return null
        val port = { u: java.net.URI -> if (u.port == -1) 443 else u.port }
        if (!to.host.equals(base.host, ignoreCase = true) || port(to) != port(base)) return null
        return to.toString()
    }

    fun load(base: String, code: String): Account = parse(page(base, code), base)

    private fun decode(s: String) = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")

    private fun strip(s: String) = decode(s.replace(Regex("<[^>]+>"), "")).trim()

    private val protocolTitles = setOf("openvpn", "wireguard", "amneziawg", "hysteria2")

    /** protocols an older panel may still list that this app no longer runs */
    internal val RETIRED_PROTOS = setOf("kankimix")

    /** پیام ادمین از JSON داخل صفحه‌ی اشتراک (<script id="data">)؛ پنل‌های قدیمی آن را ندارند */
    /** JSON داخل <script id="data"> صفحه‌ی اشتراک؛ null اگر نباشد */
    private fun dataJson(html: String): org.json.JSONObject? {
        val raw = Regex("""(?is)<script[^>]*id="data"[^>]*>(.*?)</script>""").find(html)?.groupValues?.get(1) ?: return null
        return runCatching { org.json.JSONObject(raw) }.getOrNull()
    }

    private fun notice(d: org.json.JSONObject?): AppNotice? {
        val m = d?.optJSONObject("app_msg") ?: return null
        val text = m.optString("text").trim()
        return if (text.isEmpty()) null else AppNotice(m.optString("id"), text, m.optLong("until") * 1000)
    }

    fun parse(html: String, baseIn: String): Account {
        val base = canon(baseIn)
        // the page data, parsed once
        val d0 = dataJson(html)
        val clean = html.replace(Regex("(?is)<script.*?</script>|<style.*?</style>"), "")
        val lines = decode(clean.replace(Regex("<[^>]+>"), "\n"))
            .lines().map { it.trim() }.filter { it.isNotEmpty() }

        fun after(label: String, skip: Int = 1): String {
            val i = lines.indexOfFirst { it.equals(label, ignoreCase = true) }
            return if (i >= 0 && i + skip < lines.size) lines[i + skip] else "—"
        }

        val username = Regex("(?is)<h1[^>]*>(.*?)</h1>").find(clean)
            ?.groupValues?.get(1)?.let { strip(it) } ?: ""
        val status = lines.firstOrNull {
            it in setOf("Active", "Expired", "Disabled", "Limited", "Frozen", "Inactive", "Suspended")
        } ?: "—"

        // عنوان‌های h3 با موقعیتشان، برای پیدا کردن اسم سرور هر کانفیگ
        val headings = Regex("(?is)<h3[^>]*>(.*?)</h3>").findAll(clean)
            .map { it.range.first to strip(it.groupValues[1]) }
            .filter { it.second.lowercase() !in protocolTitles }
            .toList()

        val linkRe = Regex("""(?:https?://[^"'\s<>]+)?/api/config/(\d+)/([a-z0-9]+(?:/[a-z0-9]+)?)\?[^"'\s<>]+""")
        val configs = linkRe.findAll(clean).mapNotNull { m ->
            val raw = decode(m.value)
            // config links carry private keys: only fetch them from the panel we logged in to
            val url = if (raw.startsWith("http")) raw else base + raw
            if (!url.startsWith("$base/")) return@mapNotNull null
            val node = Regex("""[?&]node=([^&#]+)""").find(raw)?.groupValues?.get(1)
                ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                ?.takeIf { n -> n.isNotBlank() && n.length <= 120 && n.none { it.isISOControl() } } ?: "local"
            val name = headings.lastOrNull { it.first < m.range.first }?.second ?: node
            // Hysteria2 در صفحه‌ی اشتراک فقط دکمه‌ی QR دارد؛ همان آدرس بدون /qr متن لینک hysteria2:// را می‌دهد
            // دکمه‌های QR و «لینک» بقیه (amneziawg/qr، wireguard/uri) هم همان کانفیگ‌اند:
            // آدرس بدون پسوند، متن خود کانفیگ است؛ پس هر کانفیگ فقط یک بار شمرده می‌شود
            val proto = m.groupValues[2].substringBefore("/")
            // a protocol the app no longer runs (KANKI MIX, retired in 1.51) is not offered at all
            if (proto in RETIRED_PROTOS) return@mapNotNull null
            ConfigLink(protocol = proto, node = node, nodeName = name, url = url.replace(Regex("/$proto/[a-z0-9]+\\?"), "/$proto?"))
        }.distinctBy { it.url }.toList()

        // اطلاعات واقعی که پنل در data-* صفحه گذاشته (مرورگر با جاوااسکریپت از همین‌ها حساب می‌کند)
        fun attr(name: String) = Regex("""$name="([^"]*)"""").find(html)?.groupValues?.get(1)?.trim().orEmpty()
        // پنل ۳ عددها را در داده‌ی صفحه می‌گذارد (data-traffic-* دیگر نیست)؛ اگر صفت قدیمی بود همان
        val expiresAt = PanelTime.parse(attr("data-expires"))
            ?: d0?.optLong("expires_ts", 0L)?.takeIf { it > 946684800L }?.times(1000)
        val limitGb = attr("data-traffic-limit").toDoubleOrNull() ?: d0?.takeIf { it.has("limit_gb") }?.optDouble("limit_gb")?.takeIf { !it.isNaN() }
        val usedGb = attr("data-traffic-used").toDoubleOrNull() ?: d0?.takeIf { it.has("used_gb") }?.optDouble("used_gb")?.takeIf { !it.isNaN() }

        return Account(
            username = username,
            status = status,
            dataRemaining = when {
                // limit_gb == 0 یعنی بی‌سقف (متن ثابت صفحه «0 GB» می‌نویسد)
                limitGb != null && limitGb <= 0.0 -> UNLIMITED
                limitGb != null && usedGb != null -> String.format(java.util.Locale.US, "%.2f GB", (limitGb - usedGb).coerceAtLeast(0.0))
                else -> after("Data remaining")
            },
            used = if (usedGb != null) String.format(java.util.Locale.US, "%.2f GB", usedGb) else after("Used traffic"),
            // پنل عدد اتصال را با جاوااسکریپت صفحه می‌نویسد (در متن ثابت فقط «—» است)؛ از داده‌ی صفحه: وصل الان / سقف حساب (۰ = بی‌سقف)
            connections = d0?.takeIf { it.has("max_conn") }?.let { "${it.optInt("online", 0)} / ${it.optInt("max_conn", 0).let { m -> if (m > 0) "$m" else "∞" }}" }
                ?: after("Connections"),
            timeRemaining = if (expiresAt != null) PanelTime.remaining(expiresAt) else "نامحدود",
            expiry = if (expiresAt != null) PanelTime.jalali(expiresAt) else "—",
            configs = configs,
            expiresAt = expiresAt,
            createdAt = d0?.optLong("created_ts", 0L)?.takeIf { it > 946684800L }?.times(1000),
            limitGb = limitGb,
            usedGb = usedGb,
            notice = notice(d0),
            dns = d0?.optJSONObject("dns")?.let { parseDns(it) },
            dnsUnavailable = d0?.optJSONObject("dns")?.optBoolean("unavailable", false) == true,
            xray = d0?.optJSONArray("xray")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONObject(i) }
                    .map {
                        XrayLink(
                            it.optString("name"), it.optString("link").trim(), exitOf(it),
                            via = it.optString("via").trim().takeIf { v -> v == "tunnel" || v == "direct" }.orEmpty(),
                            group = it.optString("group").trim().take(80),
                        )
                    }
                    .filter { XrayCfg.supported(it.link) }
            } ?: emptyList(),
            exits = d0?.optJSONArray("nodes")?.let { parseExits(it) } ?: emptyMap(),
            awg = d0?.optJSONArray("nodes")?.let { parseAwg(it) } ?: emptyMap(),
            viaProto = d0?.optJSONArray("nodes")?.let { parseVia(it) } ?: emptyMap(),
        ).also {
            // ۱.۳۷ (بررسی امنیتی): فقط صفحه‌ای که از خود آدرس‌های کانکی آمده می‌تواند آدرس تازه‌ی کانکی اضافه کند؛ پنل دیگری
            // (کاربر می‌تواند با لینک هر پنلی وارد شود) نباید آدرسی بگذارد که بعداً کد اشتراک کانکی به آن برود
            // only a bare https origin (https://host[:port]) the same as PanelLink reads it: no user part, path or odd characters
            if (base in KANKI_HOSTS) d0?.optString("sub_base")?.trim()?.trimEnd('/')
                ?.takeIf { it.startsWith("https://") && it.length < 120 && PanelLink.origin(it) == it }
                ?.let { b -> panelSubBase = b }
        }
    }

    private fun parseExits(a: org.json.JSONArray): Map<String, ExitInfo> =
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i) }.mapNotNull { n ->
            val id = n.optString("id")
            if (id.isBlank()) return@mapNotNull null
            exitOf(n)?.let { id to it }
        }.toMap()

    private fun parseVia(a: org.json.JSONArray): Map<String, Map<String, String>> =
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i) }.mapNotNull { n ->
            val id = n.optString("id")
            val o = n.optJSONObject("via_proto") ?: return@mapNotNull null
            if (id.isBlank()) return@mapNotNull null
            id to o.keys().asSequence().mapNotNull { k -> o.optString(k).takeIf { it == "tunnel" || it == "direct" }?.let { k to it } }.toMap()
        }.toMap()

    private fun parseAwg(a: org.json.JSONArray): Map<String, AwgRoute> =
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i) }.mapNotNull { n ->
            val id = n.optString("id")
            val via = n.optString("awg_via")
            if (id.isBlank() || via !in setOf("tunnel", "direct")) return@mapNotNull null
            // فقط اسم میزبان (یا IPv4) قبول می‌شود؛ پورت همان پورت کانفیگ است
            val d = n.optString("awg_direct").trim().takeIf { it.length <= 253 && it.all { c -> c.isLetterOrDigit() || c == '.' || c == '-' } }.orEmpty()
            id to AwgRoute(via, d)
        }.toMap()

    /** فیلدهای exit_cc / exit_city / exit_lat,lon یک سرور یا یک لینک Xray */
    private fun exitOf(n: org.json.JSONObject): ExitInfo? {
        val cc = n.optString("exit_cc").trim().uppercase()
        if (cc.length != 2) return null
        val geo = if (n.has("exit_lat") && n.has("exit_lon")) Geo(n.optDouble("exit_lat"), n.optDouble("exit_lon"))
            .takeIf { !it.lat.isNaN() && !it.lon.isNaN() } else null
        return ExitInfo(n.optString("exit_ip"), cc, n.optString("exit_city"), geo)
    }

    private fun parseDns(o: org.json.JSONObject): DnsInfo? {
        val arr = o.optJSONArray("servers") ?: return null
        val list = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i) }.map { x ->
            DnsServer(
                id = x.optString("id"), name = x.optString("name"), note = x.optString("note"), role = x.optString("role"),
                ip = x.optString("ip"), host = x.optString("host"), dot = x.optString("dot"), doh = x.optString("doh"),
                register = x.optString("register"), registerHttp = x.optString("register_http"),
                exit = x.optString("exit"), exitName = x.optString("exit_name"),
            )
        }.filter { it.ip.isNotBlank() || it.dot.isNotBlank() }
        return if (list.isEmpty()) null else DnsInfo(o.optString("token"), list)
    }
}

/** اطلاعات قابل نمایش یک کانفیگ (بدون کلیدها) */
data class ConfigInfo(
    val endpoint: String,
    val address: String,
    val dns: String,
    val mtu: String,
    val obfuscation: String?,
    val transport: String = "UDP",
    val cipher: String? = null,
) {
    val host: String get() = endpoint.substringBeforeLast(":").removePrefix("[").removeSuffix("]")
    val port: Int get() = endpoint.substringAfterLast(":", "").toIntOrNull() ?: 0

    companion object {
        fun parse(text: String): ConfigInfo {
            if (XrayCfg.isXray(text)) {
                val link = text.lines().firstOrNull { it.trim().startsWith("URI", ignoreCase = true) }?.substringAfter("=")?.trim().orEmpty()
                val (h, p) = runCatching { XrayCfg.endpoint(link) }.getOrDefault("—" to 0)
                val detail = XrayCfg.detail(link)
                // mKCP روی UDP است؛ بقیه‌ی ترنسپورت‌های Xray روی TCP
                return ConfigInfo(endpoint = "$h:$p", address = "—", dns = "—", mtu = "خودکار", obfuscation = detail.ifBlank { null }, transport = if (detail.contains("KCP")) "UDP" else "TCP", cipher = XrayCfg.protoName(link))
            }
            val m = mutableMapOf<String, String>()
            text.lines().forEach { line ->
                val p = line.split("=", limit = 2)
                if (p.size == 2) m.putIfAbsent(p[0].trim().lowercase(), p[1].trim())
            }
            val jc = m["jc"]
            return ConfigInfo(
                endpoint = m["endpoint"] ?: "—",
                address = m["address"] ?: "—",
                dns = m["dns"] ?: "—",
                mtu = m["mtu"] ?: "خودکار",
                obfuscation = if (jc != null) "فعال · Jc $jc" else null,
            )
        }
    }
}

/**
 * اعمال MTU دلخواه روی کانفیگ وایرگارد/امنزیا. فقط کمتر از MTU خود کانفیگ (که پنل ۳.۳۲ به بعد از روی هسته و تانل‌های سر راه
 * حساب می‌کند تا بسته روی اینترنت موبایل تکه نشود)؛ عدد بزرگ‌تر نادیده گرفته می‌شود (قبلاً MTU دلخواه ۱۳۸۰ جای ۱۳۲۰ پنل
 * می‌نشست و بسته‌ی ۱۴۴۰ بایتی تکه می‌شد).
 */
fun applyMtu(cfg: String, mtu: String): String {
    val v = mtu.trim().toIntOrNull()?.takeIf { it in 576..9000 } ?: return cfg
    val lines = cfg.lines().toMutableList()
    val i = lines.indexOfFirst { it.trim().startsWith("MTU", ignoreCase = true) && it.contains("=") }
    val panel = if (i >= 0) lines[i].substringAfter("=").trim().toIntOrNull() else null
    if (panel != null && v >= panel) return cfg
    if (i >= 0) lines[i] = "MTU = $v" else {
        val j = lines.indexOfFirst { it.trim().equals("[Interface]", ignoreCase = true) }
        if (j >= 0) lines.add(j + 1, "MTU = $v")
    }
    return lines.joinToString("\n")
}

/** گزینه‌های DNS و اعمال آن روی متن کانفیگ */
object DnsOptions {
    val list = listOf(
        "" to "پیش‌فرض سرور",
        "1.1.1.1, 1.0.0.1" to "Cloudflare",
        "8.8.8.8, 8.8.4.4" to "Google",
        "94.140.14.14, 94.140.15.15" to "AdGuard · ضد تبلیغ",
        "9.9.9.9, 149.112.112.112" to "Quad9 · امن",
    )

    /** at most this many servers in one DNS line */
    const val MAX_SERVERS = 4

    /** one IP address literal (IPv4 dotted quad, or IPv6): never a name, so nothing is ever looked up */
    fun isIp(t: String): Boolean {
        if (t.isEmpty() || t.length > 45) return false
        if (!t.contains(':')) {
            val p = t.split('.')
            return p.size == 4 && p.all { o -> o.length in 1..3 && o.all { it in '0'..'9' } && o.toInt() <= 255 }
        }
        if (!t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) return false
        // a string with «:» is parsed as an IPv6 literal only (never resolved)
        return try { java.net.InetAddress.getByName(t) is java.net.Inet6Address } catch (e: java.net.UnknownHostException) { false }
    }

    /**
     * the DNS line typed by the user, made canonical («1.1.1.1, 2606:4700::1111»): "" for none, null if any entry is not an
     * IP address (a name, a line break or other control character, an empty entry, or more than [MAX_SERVERS])
     */
    fun normalize(input: String): String? {
        // checked before trimming: trim() would quietly drop a trailing line break or NUL
        if (input.any { it.isISOControl() }) return null
        val s = input.trim()
        if (s.isEmpty()) return ""
        val parts = s.split(',').map { it.trim() }
        if (parts.size > MAX_SERVERS || parts.any { !isIp(it) }) return null
        return parts.joinToString(", ")
    }

    /** the DNS line put in a config: only a [normalize]d list (a value saved by an older version that is not one is skipped) */
    fun apply(cfg: String, dnsIn: String): String {
        val dns = normalize(dnsIn) ?: return cfg
        if (dns.isEmpty()) return cfg
        val lines = cfg.lines().toMutableList()
        val i = lines.indexOfFirst { it.trim().startsWith("DNS", ignoreCase = true) && it.contains("=") }
        if (i >= 0) {
            lines[i] = "DNS = $dns"
        } else {
            val j = lines.indexOfFirst { it.trim().equals("[Interface]", ignoreCase = true) }
            if (j >= 0) lines.add(j + 1, "DNS = $dns")
        }
        return lines.joinToString("\n")
    }
}

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> String.format(java.util.Locale.US, "%.2f GB", b / 1073741824.0)
    b >= 1L shl 20 -> String.format(java.util.Locale.US, "%.2f MB", b / 1048576.0)
    b >= 1L shl 10 -> String.format(java.util.Locale.US, "%.1f KB", b / 1024.0)
    else -> "$b B"
}

/** «99.62 GB» را به بایت تبدیل می‌کند؛ اگر نشد null */
fun parseSize(s: String): Double? {
    val m = Regex("""([\d.]+)\s*(TB|GB|MB|KB|B)""", RegexOption.IGNORE_CASE).find(s) ?: return null
    val v = m.groupValues[1].toDoubleOrNull() ?: return null
    return v * when (m.groupValues[2].uppercase()) {
        "TB" -> 1099511627776.0; "GB" -> 1073741824.0; "MB" -> 1048576.0; "KB" -> 1024.0; else -> 1.0
    }
}


/** تبدیل تاریخ انقضای پنل به «X روز و Y ساعت» و تاریخ شمسی */
object PanelTime {
    /** زمان ISO (مثل 2026-12-13T05:21:37Z) → میلی‌ثانیه؛ تاریخ خالی یا قدیمی یعنی نامحدود */
    fun parse(v: String): Long? {
        if (v.isBlank()) return null
        val ms = runCatching { java.time.Instant.parse(v).toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.OffsetDateTime.parse(v).toInstant().toEpochMilli() }.getOrNull()
            ?: return null
        return if (ms < 946684800000L) null else ms // قبل از سال ۲۰۰۰ = بدون انقضا
    }

    fun remaining(at: Long, now: Long = System.currentTimeMillis()): String {
        val diff = at - now
        if (diff <= 0) return "منقضی شده"
        val hours = diff / 3_600_000
        val d = hours / 24
        val h = hours % 24
        return when {
            d > 0 && h > 0 -> "$d روز و $h ساعت"
            d > 0 -> "$d روز"
            h > 0 -> "$h ساعت"
            else -> "${(diff / 60_000).coerceAtLeast(1)} دقیقه"
        }
    }

    /** زمان مانده برای نمایش، به زبان برنامه (انگلیسی: «3 days 4 h») */
    fun remainingShown(at: Long?, now: Long = System.currentTimeMillis()): String {
        if (at == null) return tr("نامحدود")
        if (!LangState.en) return remaining(at, now)
        val diff = at - now
        if (diff <= 0) return "Expired"
        val hours = diff / 3_600_000
        val d = hours / 24
        val h = hours % 24
        return when {
            d > 0 && h > 0 -> "$d ${if (d == 1L) "day" else "days"} $h h"
            d > 0 -> "$d ${if (d == 1L) "day" else "days"}"
            h > 0 -> "$h h"
            else -> "${(diff / 60_000).coerceAtLeast(1)} min"
        }
    }

    /**
     * تاریخ انقضا برای نمایش، فقط رقم لاتین و چپ‌به‌راست (بی ویرگول فارسی که در متن راست‌به‌چپ جابه‌جا می‌شد):
     * فارسی تقویم شمسی «1405/10/09 · 18:31»، انگلیسی تقویم میلادی «30 Nov 2026 · 14:05»
     */
    fun dateShown(at: Long?): String {
        if (at == null) return "—"
        if (!LangState.en) return jalali(at)
        val z = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
        return java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm", java.util.Locale.ENGLISH).format(z)
    }

    /** «1405/10/09 · 18:31» */
    fun jalali(at: Long): String {
        val z = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
        val (jy, jm, jd) = toJalali(z.year, z.monthValue, z.dayOfMonth)
        return String.format(java.util.Locale.US, "%04d/%02d/%02d · %02d:%02d", jy, jm, jd, z.hour, z.minute)
    }

    private fun toJalali(gy: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 + gd + gdm[gm - 1]
        var jy = -1595 + 33 * (days / 12053); days %= 12053
        jy += 4 * (days / 1461); days %= 1461
        if (days > 365) { jy += (days - 1) / 365; days = (days - 1) % 365 }
        return if (days < 186) Triple(jy, 1 + days / 31, 1 + days % 31)
        else Triple(jy, 7 + (days - 186) / 30, 1 + (days - 186) % 30)
    }
}
