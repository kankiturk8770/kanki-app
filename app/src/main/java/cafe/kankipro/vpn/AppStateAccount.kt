package cafe.kankipro.vpn

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// بخشی از AppState (وضعیت در AppState.kt): حساب و کانفیگ‌ها: ورود، خواندن اشتراک، همگام‌سازی و خروج؛ تست، خرید و تمدید در ربات

/**
 * وقتی ۴ ساعت از آخرین بروزرسانی گذشت (نه زودتر)، بی‌صدا اشتراک و کانفیگ‌ها را از پنل تازه می‌کند. هیچ درخواستی
 * پیش از آن نمی‌رود: تا همان لحظه صبر می‌کند (اگر پنل جواب نداد، ۱۰ دقیقه بعد دوباره).
 */
internal fun AppState.watchSync() {
    bg.launch {
        while (true) {
            val left = syncIntervalMs - (System.currentTimeMillis() - prefs.getLong("last_sync", 0L))
            kotlinx.coroutines.delay(left.coerceIn(60_000L, syncIntervalMs))
            if (!loggedIn || loading || vstate == VState.CONNECTING) continue
            if (System.currentTimeMillis() - prefs.getLong("last_sync", 0L) < syncIntervalMs) continue
            trySync()
            if (System.currentTimeMillis() - prefs.getLong("last_sync", 0L) >= syncIntervalMs) kotlinx.coroutines.delay(10 * 60_000L)
        }
    }
}

/** [silentSync]؛ خطایش فقط ثبت می‌شود (صفحه همان اشتراک ذخیره‌شده را نشان می‌دهد و دور بعد دوباره) */
private suspend fun AppState.trySync() {
    try {
        silentSync()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("Kanki", "background sync: ${PanelError.of(e).kind}")
    }
}

private suspend fun AppState.silentSync() {
    val b = base ?: return
    val c = code ?: return
    // بروزرسانی دستی در جریان است: این دور رد می‌شود (۱۰ دقیقه بعد دوباره)
    if (!syncLock.tryLock()) return
    try {
        val a = augment(withContext(Dispatchers.IO) { loadAccount(b, c) })
        if (lastFromCache) return   // پنل جواب نداد؛ ساعت ثبت نمی‌شود تا بعداً دوباره تلاش شود
        loadInfos(a, force = true)
        adopt(a)
        if (vstate == VState.OFF) fixProto()
        prefs.edit().putLong("last_sync", System.currentTimeMillis()).apply()
        pruneOld(a)
        locate()
    } finally { syncLock.unlock() }
}

/** اشتراک تازه جای قبلی می‌نشیند؛ انتخاب کاربر روی یک لینک Xray عوض‌شده به لینک تازه‌ی همان اینباند می‌رود ([movedXray]) */
internal fun AppState.adopt(a: Account) {
    account?.xrayById?.let { old ->
        node?.takeIf { it.startsWith("xray-") }?.let { n -> movedXray(old, a.xrayById, n)?.let { node = it } }
        if (!filterAuto && filterProto.startsWith("xray-")) movedXray(old, a.xrayById, filterProto)?.takeIf { it != filterProto }?.let { setFilter(false, it, null) }
    }
    account = a
    usageRead = vstate to android.os.SystemClock.elapsedRealtime()
    if (node == null || a.configs.none { it.node == node }) node = a.configs.firstOrNull()?.node
}

/** صفحه‌ی اشتراک ذخیره‌شده‌ی این کد؛ null اگر نیست یا خوانده نمی‌شود */
private fun AppState.savedAccount(b: String, c: String): Account? {
    val html = prefs.getString("subhtml_$c", null) ?: return null
    return try {
        SubscriptionApi.parse(html, prefs.getString("subhost_$c", null) ?: b)
    } catch (e: Exception) {
        android.util.Log.w("Kanki", "saved subscription: ${PanelError.of(e).kind}")
        null
    }
}

/**
 * هنگام باز شدن برنامه: اگر کمتر از ۴ ساعت از آخرین بروزرسانی گذشته باشد، همه‌چیز از حافظه‌ی گوشی
 * خوانده می‌شود و به پنل درخواستی نمی‌رود. وگرنه (یا بار اول) یک بروزرسانی کامل انجام می‌شود.
 */
suspend fun AppState.startupLoad() {
    val b = base ?: return
    val c = code ?: return
    val fresh = System.currentTimeMillis() - prefs.getLong("last_sync", 0L) < syncIntervalMs
    // نسخه‌ی ذخیره‌شده همیشه اول نشان داده می‌شود (حتی اگر قدیمی باشد): صفحه هیچ‌وقت خالی نمی‌ماند تا اینترنت جواب بدهد
    val cached = savedAccount(b, c)?.let { augment(it) }?.takeIf { it.configs.isNotEmpty() }
    if (cached == null) {
        refresh()
        if (pingAfterLoad && account != null) { pingAfterLoad = false; startPingAll() }
        return
    }
    if (account == null) account = cached
    if (node == null || cached.configs.none { it.node == node }) node = cached.configs.firstOrNull()?.node
    // هیچ خطایی در خواندن از حافظه برنامه را نمی‌بندد (این‌جا هنگام باز شدن برنامه است)
    try {
        loadInfos(cached, force = false)
        fixProto()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // the cached account stays on screen; the next sync reads the configs again
        android.util.Log.w("Kanki", "cached configs: ${PanelError.of(e).kind}")
    }
    locateNodes()
    side("location") { locate() }   // مکان خود کاربر از شبکه؛ اتصال خودکار منتظرش نمی‌ماند
    if (!fresh) {
        // بیش از ۴ ساعت گذشته: بروزرسانی پشت صحنه (اتصال خودکار منتظرش نمی‌ماند)؛ تا جواب پنل نیامده همین کانفیگ‌ها
        // نشان داده می‌شوند و اگر پنل جواب نداد یا جواب ناقص داد، همین‌ها می‌مانند
        bg.launch { trySync() }
    }
    if (pingAfterLoad && account != null) { pingAfterLoad = false; startPingAll() }
}

/** این سرور واقعاً این پروتکل را دارد؟ */
fun AppState.hasCfg(nodeId: String?, protocol: String): Boolean {
    val a = account ?: return false
    return a.configs.any { it.node == nodeId && it.protocol == protocol } && badCfg["$nodeId/$protocol"] != true
}

/**
 * پروتکل‌های قدیمی (OpenVPN، IKEv2) که پنل‌های قدیمی هنوز می‌فرستند کنار گذاشته می‌شوند. کانفیگ‌های بخش «تانل» همان‌هایی‌اند که از پنل می‌آیند
 * (Endpoint آن‌ها دامنه‌ی ایرانی است).
 *
 * بخش «مستقیم»: فقط AmneziaWG (وایرگارد ساده‌ی مستقیم در ایران وصل نمی‌شود، پس برایش
 * نسخه‌ی مستقیم ساخته نمی‌شود). برای هر سرور، همان کانفیگ AmneziaWG برداشته می‌شود و
 * فقط Endpoint آن با دامنه‌ی مستقیم کشورِ همان سرور عوض می‌شود (در fetchConfig).
 * سرور تازه (مثلاً فرانسه یا هلند) که بعداً به پنل اضافه شود، خودکار تشخیص داده می‌شود.
 */
internal fun augment(a: Account): Account {
    val all = a.configs.filter { !it.protocol.startsWith("openvpn") && !it.protocol.startsWith("ikev2") }
    // پنل ۳.۹.۱ به بعد خودش می‌گوید کانفیگ AmneziaWG هر سرور از تانل است یا مستقیم، و آدرس مستقیم
    // درست کدام است. کانفیگی که خودش مستقیم است «مستقیم» نام می‌گیرد و نسخه‌ی دوم ندارد.
    val base = all.map { l -> if (l.protocol == "amneziawg" && a.awg[l.node]?.via == "direct") l.copy(protocol = "amneziawg-direct") else l }
    val direct = base.filter { it.protocol == "amneziawg" }.mapNotNull { l ->
        val r = a.awg[l.node]
        // پنل‌های پیش از ۳.۹.۱ آدرس مستقیم نمی‌دهند: برایشان نسخه‌ی مستقیم ساخته نمی‌شود (هیچ دامنه‌ای حدس زده نمی‌شود)
        val h = r?.direct?.takeIf { it.isNotBlank() }
        h?.let { l.copy(protocol = l.protocol + "-direct", url = l.url + "#direct=" + it) }
    }
    // هر لینک Xray یک «سرور» جدا با پروتکل xray؛ مکانش (اگر پنل داده) کنار خروجی‌های بقیه‌ی سرورها
    val xrayExits = mutableMapOf<String, ExitInfo>()
    val xrayById = mutableMapOf<String, XrayLink>()
    val xray = a.xray.mapIndexed { i, x ->
        val id = "xray-" + java.security.MessageDigest.getInstance("SHA-256").digest(x.link.toByteArray()).hex().take(8)
        x.exit?.let { xrayExits[id] = it }
        xrayById[id] = x
        ConfigLink(protocol = "xray", node = id, nodeName = x.name.ifBlank { XrayCfg.protoName(x.link) + " " + (i + 1) }, url = "xray:" + x.link)
    }
    return a.copy(configs = base + direct + xray, exits = a.exits + xrayExits, xrayById = xrayById)
}

/** دریافت متن کانفیگ؛ برای نسخه‌ی مستقیم، آدرس Endpoint عوض می‌شود */
internal fun AppState.fetchConfig(l: ConfigLink, forceNet: Boolean = false): String {
    if (l.protocol == "xray") return XrayCfg.wrap(l.url.removePrefix("xray:"))
    val url = l.url.substringBefore("#direct=")
    val host = l.url.substringAfter("#direct=", "")
    val cacheKey = "cfg_${l.node}_${l.protocol.substringBefore("-direct")}"
    val cached = prefs.getString(cacheKey, null)
    // کانفیگ یک بار گرفته و ذخیره می‌شود؛ فقط در بروزرسانی (دستی یا ۴ ساعته) دوباره از پنل خوانده می‌شود.
    // اگر پنل در دسترس نبود (فیلتر/قطعی)، آخرین کانفیگ سالم استفاده می‌شود
    val txt = if (!forceNet && cached != null) cached else
        runCatching {
            SubscriptionApi.fetchAny(url).let {
                when (l.protocol) { "hysteria2" -> HyUri.wrap(it); else -> it }
            }
        }
            // هر کانفیگ سالمی ذخیره می‌شود (نه فقط WireGuard): Hysteria2 هم وقتی پنل در دسترس نیست از حافظه می‌آید
            .onSuccess { t -> if (validCfg(l.protocol, t)) prefs.edit().putString(cacheKey, t).apply() }
            .getOrElse { e -> cached ?: throw e }
    if (host.isBlank()) return txt
    return directEndpoint(txt, host)
}

/**
 * صفحه‌ی اشتراک: همه‌ی آدرس‌های پنل با هم (کد فقط در سرآیند X-Kanki-Sub)، اولین جواب سالم؛
 * اگر هیچ‌کدام در دسترس نبود از نسخه‌ی ذخیره‌شده خوانده می‌شود. لینک کانفیگ‌ها با همان آدرسی
 * که جواب داده سنجیده می‌شوند (و آن آدرس برای خواندن نسخه‌ی ذخیره‌شده نگه داشته می‌شود).
 */
private fun AppState.loadAccount(b: String, c: String): Account {
    lastFromCache = false
    lastError = null
    var err: Exception = PanelError(PanelError.Kind.NETWORK)
    if (SubscriptionApi.preferred == null) SubscriptionApi.preferred = prefs.getString("subhost_$c", null)
    if (SubscriptionApi.panelSubBase == null) SubscriptionApi.panelSubBase = prefs.getString("sub_base", null)
    try {
        val (h, html) = SubscriptionApi.raceWith(SubscriptionApi.hosts(b)) { SubscriptionApi.page(it, c) }
        if (!SubscriptionApi.looksLikePage(html)) throw PanelError(PanelError.Kind.PARSE)
        val acc = SubscriptionApi.parse(html, h)
        // جواب ناقص (لگ، صفحه‌ی خطای یک واسطه) جای اشتراک سالم ذخیره‌شده نمی‌نشیند: اگر حساب تمام یا بسته نشده ولی هیچ
        // کانفیگی نیامد و نسخه‌ی قبلی کانفیگ داشت، همان نسخه‌ی قبلی خوانده می‌شود
        if (acc.configs.isEmpty() && acc.status.lowercase() !in setOf("expired", "disabled", "limited", "frozen", "inactive", "suspended")) {
            val old = savedAccount(b, c)
            if (old != null && old.configs.isNotEmpty()) throw java.io.IOException("subscription page came back without configs")
        }
        prefs.edit().putString("subhtml_$c", html).putString("subhost_$c", h)
            .apply { SubscriptionApi.panelSubBase?.let { putString("sub_base", it) } }.apply()
        return acc
    } catch (e: Exception) {
        err = e
    }
    lastFromCache = true
    lastError = PanelError.of(err)
    // «کد نامعتبر» از خود پنل: نسخه‌ی ذخیره‌شده جای جواب پنل را نمی‌گیرد (کد عوض یا حذف شده)
    val html = prefs.getString("subhtml_$c", null)?.takeIf { lastError?.kind != PanelError.Kind.INVALID_CODE }
        ?: throw (lastError ?: PanelError(PanelError.Kind.NETWORK))
    return SubscriptionApi.parse(html, prefs.getString("subhost_$c", null) ?: b)
}

/** خطای خواندن اشتراک: جمله‌ی کاربر و کد پشتیبانی همان دلیل */
private fun AppState.fail(e: PanelError) = fail(e.persian, e.code)

/**
 * ورود با کد اشتراک. baseHint: اگر کاربر لینک کامل جای‌گذاری کرده بود، آدرس پنل همان لینک
 * (در کادر فقط کد نشان داده می‌شود)؛ وگرنه برنامه آدرس را خودش پیدا می‌کند.
 */
suspend fun AppState.login(input: String, baseHint: String? = null): Boolean {
    val n = PanelLink.parse(input)
    if (n == null) { fail(PanelError(PanelError.Kind.BAD_INPUT)); return false }
    val given = when (n) {
        is PanelLink.Input.Code -> n.origin
        is PanelLink.Input.Bare -> n.origin
        is PanelLink.Input.Hash -> n.origin
    }
    // آدرس: آنچه در لینک خود کاربر بود (یا لینکی که پیش‌تر در کادر جای‌گذاری شد)، وگرنه آدرس‌های این نسخه
    val host = given ?: baseHint ?: SubscriptionApi.DEFAULT_HOST
    if (host == null) { fail(PanelError(PanelError.Kind.NO_HOSTS)); return false }
    loading = true; error = null
    return try {
        val (h, c, a) = withContext(Dispatchers.IO) {
            // کد کوتاه یا لینک هش‌شده: کد کامل از صفحه‌ی خود حساب (روی همه‌ی میزبان‌ها)، بعد ورود عادی و رمزشده
            val (h0, c) = if (n is PanelLink.Input.Code) host to n.code
                else SubscriptionApi.raceWith(SubscriptionApi.hosts(host)) { SubscriptionApi.discover(it, n) }
            val h = if (n is PanelLink.Input.Hash) h0 else host
            Triple(h, c, loadAccount(h, c))
        }
        val aug = augment(a)
        tab = KTab.HOME
        unlocking = true
        base = h; code = c
        prefs.edit().putString("base", base).putString("code", code).putLong("last_sync", System.currentTimeMillis()).apply()
        node = null
        adopt(aug)
        pruneOld(aug)   // کانفیگ‌های ذخیره‌شده‌ی اشتراک قبلی جای این یکی را نمی‌گیرند
        loading = false
        // بعد از ورود (startupLoad) پینگ همه‌ی کانفیگ‌ها هم گرفته می‌شود؛ موقعیت خروجی‌ها از داده‌ی پنل می‌آید
        pingAfterLoad = true
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        loading = false
        throw e
    } catch (e: Exception) {
        loading = false
        val pe = PanelError.of(e)
        android.util.Log.w("Kanki", "login failed: ${pe.kind}")
        fail(pe)
        false
    }
}

/** مکان ذخیره‌شده‌ی خروجی هر سرور (locateExit) */
private val PLACE_KEYS = listOf("ngeo_", "niso_", "ncity_")

/**
 * بعد از یک بروزرسانی کامل و سالم: کانفیگ‌های ذخیره‌شده‌ی سرورها و پروتکل‌هایی که دیگر در اشتراک نیستند پاک
 * می‌شوند تا نسخه‌ی قدیمی هیچ‌وقت جای تازه را نگیرد و حافظه پر نشود.
 */
private fun AppState.pruneOld(a: Account) {
    val keep = a.configs.map { "cfg_${it.node}_${it.protocol.substringBefore("-direct")}" }.toSet() +
        a.configs.flatMap { c -> PLACE_KEYS.map { it + c.node } }
    val e = prefs.edit()
    prefs.all.keys.filter { k -> (k.startsWith("cfg_") || PLACE_KEYS.any { k.startsWith(it) }) && k !in keep }.forEach { e.remove(it) }
    e.apply()
    val live = a.configs.map { "${it.node}/${it.protocol}" }.toSet()
    infos.keys.filter { it !in live }.forEach { infos.remove(it) }
    badCfg.keys.filter { it !in live }.forEach { badCfg.remove(it) }
}

suspend fun AppState.refresh() {
    syncLock.lock()
    try { refreshLocked() } finally { syncLock.unlock() }
}

private suspend fun AppState.refreshLocked() {
    val b = base ?: return
    val c = code ?: return
    loading = true; error = null
    try {
        val a = try {
            withContext(Dispatchers.IO) { loadAccount(b, c) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.i("Kanki", "refresh, first try: ${PanelError.of(e).kind}")
            kotlinx.coroutines.delay(1500)
            withContext(Dispatchers.IO) { loadAccount(b, c) }
        }
        val aug = augment(a)
        adopt(aug)
        // بروزرسانی کامل: همه‌ی کانفیگ‌ها دوباره از پنل خوانده می‌شود، تا عوض‌شدن دامنه‌ی تانل جا نماند
        loadInfos(aug, force = true)
        // پنل جواب نداد و نسخه‌ی ذخیره‌شده نشان داده می‌شود: دلیلش هم گفته شود (هیچ‌وقت بی‌صدا)
        if (lastFromCache) lastError?.let { fail(tr(it.persian) + tr(" (اطلاعات ذخیره‌شده نمایش داده می‌شود)"), it.code) }
        if (!lastFromCache) {
            prefs.edit().putLong("last_sync", System.currentTimeMillis()).apply()
            pruneOld(aug)
        }
        if (vstate == VState.OFF) fixProto()
        locate()
    } catch (e: kotlinx.coroutines.CancellationException) {
        loading = false
        throw e
    } catch (e: Exception) {
        fail(PanelError.of(e))
    }
    loading = false
}

/** «به‌روزرسانی» دستی: مثل [refresh]، و نتیجه‌اش در یک جمله برای کسی که دکمه را زده (کد خطا، اگر هست: [AppState.supportCode]) */
suspend fun AppState.refreshNow(): String {
    refresh()
    val failed = error ?: return tr("اطلاعات بروز شد")
    return tr(lastError?.persian ?: failed)
}

/**
 * «اشتراک من» جلوی چشم است: حجم، زمان و اتصال‌های فعال همین حالا، نه مال آخرین بروزرسانی که شاید چهار ساعت پیش بوده. فقط صفحه‌ی اشتراک خوانده
 * می‌شود و فقط همین عددها عوض می‌شوند، نه سرورها. بی‌صدا: اگر نشد همان عددهای قبلی می‌مانند. تا اتصال عوض نشده، هر [USAGE_GAP_MS] یک بار؛ یک
 * بروزرسانی در جریان همان عددها را می‌آورد، پس اول منتظر آن می‌ماند.
 */
internal suspend fun AppState.readUsage() {
    val b = base ?: return
    val c = code ?: return
    if (busy) return
    syncLock.withLock {
        if (usageKnown(USAGE_GAP_MS)) return
        val state = vstate
        try {
            val a = withContext(Dispatchers.IO) { loadAccount(b, c) }
            if (!lastFromCache && code == c) account = account?.withUsage(a)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Kanki", "usage: ${PanelError.of(e).kind}")
        }
        usageRead = state to android.os.SystemClock.elapsedRealtime()
    }
}

private const val USAGE_GAP_MS = 60_000L

/** شمار اتصال‌ها تا این مدت، و فقط تا اتصال همین گوشی عوض نشده، عددی است که می‌شود نشانش داد؛ بعد از آن تا جواب تازه «در راه» است */
private const val USAGE_TRUST_MS = 10 * 60_000L

/** عددهای اشتراک برای همین وضعیت اتصال و در همین [within] میلی‌ثانیه پرسیده شده‌اند */
internal fun AppState.usageKnown(within: Long = USAGE_TRUST_MS): Boolean =
    usageRead?.let { (state, at) -> state == vstate && android.os.SystemClock.elapsedRealtime() - at < within } == true

/** همین حساب با عددهای [a]: وضعیت، حجم، زمان و اتصال‌ها؛ سرورها و کانفیگ‌ها همان می‌مانند */
internal fun Account.withUsage(a: Account): Account = copy(
    status = a.status, dataRemaining = a.dataRemaining, connections = a.connections, expiry = a.expiry,
    expiresAt = a.expiresAt, limitGb = a.limitGb, usedGb = a.usedGb,
)

/** متن کانفیگ برای این پروتکل سالم است (نیمه‌کاره یا صفحه‌ی خطای یک واسطه نیست) */
private fun AppState.validCfg(protocol: String, txt: String): Boolean = when {
    protocol == "hysteria2" -> txt.contains("hysteria2://")
    protocol == "xray" -> XrayCfg.isXray(txt)
    else -> txt.contains("[Interface]") && txt.contains("[Peer]")
}

/**
 * کانفیگ‌ها حداکثر چهارتا با هم خوانده می‌شوند؛ نتیجه‌ها روی رشته‌ی اصلی نوشته می‌شوند.
 * force = true: کانفیگ‌هایی که قبلاً خوانده شده‌اند هم دوباره از پنل خوانده می‌شوند
 */
private suspend fun AppState.loadInfos(a: Account, force: Boolean = false) {
    val todo = a.configs.filter { it.protocol in APP_PROTOS && (force || !infos.containsKey("${it.node}/${it.protocol}")) }
    val gate = kotlinx.coroutines.sync.Semaphore(CONFIG_FETCHES)
    val read = kotlinx.coroutines.coroutineScope {
        todo.map { l -> async(Dispatchers.IO) { l to gate.withPermit { readInfo(l, force) } } }.awaitAll()
    }
    for ((l, info) in read) {
        val key = "${l.node}/${l.protocol}"
        if (info != null) { infos[key] = info; badCfg.remove(key) }
        else if (!infos.containsKey(key)) badCfg[key] = true   // اگر قبلاً سالم خوانده شده بود، همان می‌ماند
    }
}

/** یک کانفیگ؛ null اگر نرسید یا خراب بود (متن نیمه‌کاره برنامه را نمی‌بندد، آن کانفیگ فقط «خراب» علامت می‌خورد) */
private fun AppState.readInfo(l: ConfigLink, force: Boolean): ConfigInfo? = try {
    fetchConfig(l, forceNet = force).takeIf { validCfg(l.protocol, it) }?.let { ConfigInfo.parse(it) }
} catch (e: Exception) {
    android.util.Log.w("Kanki", "config ${l.protocol}: ${PanelError.of(e).kind}")
    null
}

/** «دریافت تست رایگان در ربات»: منوی اصلی ربات (تست پارامتر جدا ندارد)؛ کاربر آن‌جا تست را می‌زند */
fun AppState.trialInBot() { openBotLink(BOT_URL) }

/** «خرید اشتراک»: فروشگاه ربات */
fun AppState.buyInBot() { openBotLink(BOT_BUY_URL) }

private fun AppState.openBotLink(url: String): Boolean = openTelegram(ctx, url).also { if (!it) toast = tr(NO_TELEGRAM) }

/** پشتیبانی در تلگرام */
fun AppState.openSupport() { openBotLink(SUPPORT_URL) }

/**
 * «تمدید اشتراک»: ربات باز می‌شود و گفته می‌شود «تمدید اشتراک» را بزنید؛ درخواستی به پنل نمی‌رود. پیش از رفتن، عکس اشتراک
 * ذخیره می‌شود تا برگشتن به برنامه تمدید نشسته را ببیند. بی حساب = خرید.
 */
fun AppState.renewInBot() {
    val c = code
    if (!loggedIn || c == null) { buyInBot(); return }
    account?.let { savePendingRenew(PendingRenew(System.currentTimeMillis(), c, SubSnapshot.of(it))) }
    if (openBotLink(BOT_URL)) toast = tr(RENEW_HINT)
}

/** تمدید در انتظار همین حساب؛ کهنه، خراب یا مال حساب دیگر پاک می‌شود */
private fun AppState.loadPendingRenew(): PendingRenew? {
    val now = System.currentTimeMillis()
    val p = PendingRenew.parse(prefs.getString(PendingRenew.KEY, null), now)?.takeIf { it.validFor(code, now) }
    if (p == null && prefs.contains(PendingRenew.KEY)) savePendingRenew(null)
    return p
}

private fun AppState.savePendingRenew(p: PendingRenew?) {
    if (p == null) prefs.edit().remove(PendingRenew.KEY).apply() else prefs.edit().putString(PendingRenew.KEY, p.toJson()).apply()
}

/** برگشتن به برنامه (onResume): تمدیدی که در ربات شروع شده همین حالا خوانده می‌شود */
fun AppState.onAppResume() {
    watchRenewal()
}

/** برنامه پشت صفحه رفت: در پس‌زمینه چیزی خوانده نمی‌شود (باتری و حجم)؛ با برگشتن دوباره */
fun AppState.onAppPause() {
    renewWatch?.cancel()
    renewWatch = null
}

/**
 * فقط وقتی برنامه جلوی صفحه است: همین حالا، بعد هر [RENEW_TICK_MS] تا [RENEW_WATCH_MS] (تأیید رسید دستی است؛ برگشت
 * بعدی دوباره شروع می‌کند). فقط صفحه‌ی اشتراک خوانده می‌شود؛ وقتی حجم یا زمان بیشتر شد، همه‌چیز تازه و تأیید نشان داده
 * می‌شود.
 */
private fun AppState.watchRenewal() {
    if (loadPendingRenew() == null) return
    renewWatch?.cancel()
    renewWatch = bg.launch {
        val end = android.os.SystemClock.elapsedRealtime() + RENEW_WATCH_MS
        while (isActive && android.os.SystemClock.elapsedRealtime() < end) {
            val p = loadPendingRenew() ?: return@launch
            val change = renewalChange(p)
            if (change != null) {
                savePendingRenew(null)
                refresh()
                showDone(change)
                return@launch
            }
            kotlinx.coroutines.delay(RENEW_TICK_MS)
        }
    }
}

/** اشتراک همین حساب بی‌کش از پنل، در مقایسه با عکس پیش از تمدید (null: هنوز هیچ، یا پنل جواب نداد) */
private suspend fun AppState.renewalChange(p: PendingRenew): PurchaseChange? {
    val b = base ?: return null
    return syncLock.withLock {
        if (code != p.code) return@withLock null
        try {
            val a = withContext(Dispatchers.IO) { loadAccount(b, p.code) }
            if (lastFromCache) null else PurchaseDiff.changed(p.before, SubSnapshot.of(a))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("KankiStore", "renewal check: ${PanelError.of(e).kind}")
            null
        }
    }
}

private fun AppState.showDone(c: PurchaseChange) {
    val ui = account?.let { subTabUi(it, System.currentTimeMillis()) }
    purchaseDone = PurchaseDone(c, ui?.gbLeft, ui?.expiry)
}

/** خروج کامل: اشتراک و همه‌ی چیزهایی که از آن ذخیره شده (کانفیگ‌ها و کلیدها) از گوشی پاک می‌شود */
suspend fun AppState.logout() {
    leaving = true
    try { forgetAccount() } finally { leaving = false }
}

/** [logout]: همه‌ی پاک کردن‌ها یک‌جا و بی مکث، پس هیچ صفحه‌ای حساب نیمه‌پاک را نمی‌بیند */
private suspend fun AppState.forgetAccount() {
    // any attempt in flight (and the auto-reconnect) ends first, the same way as the user's own Disconnect
    userDisconnect().join()
    // ۱.۵۳: تمدید در انتظار مال همین حساب بود
    renewWatch?.cancel(); renewWatch = null; purchaseDone = null
    val e = prefs.edit().remove("base").remove("code").remove("node").remove("last_sync").remove("ugeo").remove("uiso").remove("sub_base")
        .remove(PendingRenew.KEY)
    // ۱.۳۷: آدرس‌هایی که از پنل این حساب آمده‌اند با خروج پاک می‌شوند (به حساب بعدی نمی‌رسند)
    SubscriptionApi.panelSubBase = null; SubscriptionApi.preferred = null
    prefs.all.keys
        .filter { k -> (PLACE_KEYS + listOf("cfg_", "subhtml_", "subhost_", "op_")).any { k.startsWith(it) } }
        .forEach { e.remove(it) }
    e.apply()
    LastConfig.clear(ctx)
    // the cores' config files hold this account's keys and passwords
    dropCoreFiles()
    dismissed.clear()
    base = null; code = null; account = null; node = null; usageRead = null
    infos.clear(); badCfg.clear()
    pings.clear(); gameQ.clear(); gameSeries.clear(); familyMeasured.clear(); measuredAt.clear()
    resetPicks()
    nodeGeo.clear(); nodeIso.clear(); nodeCity.clear(); userGeo = null; userIso = null
    dropLive()
    gameSheet = false; filterSheet = false; gameAppsOpen = false; pickerOpen = false; sheetSettings = false
    error = null; errorDetail = null
}
