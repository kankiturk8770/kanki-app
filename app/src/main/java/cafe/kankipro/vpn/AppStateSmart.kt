package cafe.kankipro.vpn

import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * بخشی از AppState (وضعیت در AppState.kt): اتصال هوشمند هر دو حالت.
 *
 * پنل برای هر اشتراک فقط یک دستگاه را هم‌زمان راه می‌دهد؛ پس هیچ‌وقت دو کانفیگ با هم امتحان نمی‌شوند و کار دو مرحله دارد:
 *   ۱. سنجش                   پینگ تازه‌ی همین شبکه؛ وگرنه Xray و Hysteria2 با یک درخواست واقعی از داخل خودشان ([realScan])، و Amnezia
 *                              و WireGuard فقط پینگ سرور، بی کلید کاربر ([preScore])
 *   ۲. اتصال یکی‌یکی          بهترین وصل و با جواب واقعی از داخل تونل تأیید می‌شود؛ اگر نشد، قطع کامل (تا رفتن خود هسته، VpnEngine.down)
 *                              و بعد نفر بعدی
 * اولین کانفیگی که وصل شد برای همین اینترنت به یاد می‌ماند و دفعه‌ی بعد اول از همه امتحان می‌شود.
 */

/** پینگی که از این جدیدتر و روی همین شبکه گرفته شده، دوباره گرفته نمی‌شود */
private const val RECENT_MS = 10 * 60_000L
/** پیش از اتصال خودکار گیمینگ: این تعداد کانفیگ به ترتیب امتیاز */
private const val GAME_TRIES = 3

/** کی و روی کدام شبکه */
internal class MeasuredAt(val at: Long, val net: String)

private fun AppState.memKey(m: KMode) = "op_" + Modes.networkKey(ctx) + "_" + m.key

internal fun AppState.lastGood(m: KMode, among: List<Pair<String, String>>): Pair<String, String>? =
    prefs.getString(memKey(m), null)?.split("|")?.takeIf { it.size == 2 }?.let { it[0] to it[1] }?.takeIf { it in among }

private fun AppState.rememberGood(m: KMode, c: Pair<String, String>) = prefs.edit { putString(memKey(m), c.first + "|" + c.second) }

private fun keyOf(c: Pair<String, String>) = c.first + "/" + c.second

/** پینگ یک کانفیگ (برای نمایش) و این‌که کی و روی کدام شبکه گرفته شد */
internal fun AppState.keepPing(k: String, ms: Long) {
    // اول زمان، بعد پینگ: صفحه با خود پینگ خبر می‌شود و همان لحظه هر دو را می‌خواند
    measuredAt[k] = MeasuredAt(android.os.SystemClock.elapsedRealtime(), Modes.networkKey(ctx))
    pings[k] = ms
}

private fun AppState.isRecent(k: String): Boolean =
    measuredAt[k]?.let { it.net == Modes.networkKey(ctx) && android.os.SystemClock.elapsedRealtime() - it.at < RECENT_MS } == true

/** همین تازگی و روی همین شبکه به دست‌دادن واقعی (پینگ پنل‌ها) جواب نداده. اول خود پینگ خوانده می‌شود تا کارت سرور با اولین جواب هم به‌روز شود */
internal fun AppState.isSilent(c: Pair<String, String>): Boolean = (pings[keyOf(c)] ?: 0L) < 0 && isRecent(keyOf(c))

/** سنجشی که در همین تلاش (از [since]) تمام شد و جوابی نگرفت؛ سنجش نیمه‌کاره چیزی را ثابت نمی‌کند */
private fun AppState.provenDead(c: Pair<String, String>, since: Long): Boolean =
    (measuredAt[keyOf(c)]?.at ?: 0L) >= since && (pings[keyOf(c)] ?: 0L) < 0

/** پیش از وصل شدن معلوم می‌شود که این کانفیگ کار می‌کند؟ (WireGuard و AmneziaWG نه: دست‌دادن با کلید کاربر پیش از اتصال نمی‌رود) */
private fun tellable(c: Pair<String, String>): Boolean = c.second in XrayProbe.PROTOS

/** پینگ واقعی و سالم همین تازگی روی همین شبکه */
private fun AppState.recentPing(c: Pair<String, String>): Long? = pings[keyOf(c)]?.takeIf { it > 0 && isRecent(keyOf(c)) }

/** مهلت سنجش واقعی یک مرحله: شروع هسته، باز شدن راه تا سرور و جواب */
private const val SCAN_MS = 3_500L
/** سنجش آخر، پیش از «هیچ سروری جواب نداد»: روی اینترنت خیلی کند فقط باز شدن راه تا سرور از [SCAN_MS] بیشتر است */
private const val PATIENT_MS = 8_000L
/** در اتصال خودکار این تعداد با هم: با سه‌تا سه‌تا، چند سرور خاموش اول فهرست همه‌ی مهلت مرحله را می‌گرفتند */
private const val SCAN_BATCH = 8
private const val SCAN_GAP_MS = 50L

/**
 * مرحله‌ی ۱ برای Xray و Hysteria2: پینگ خوب تازه همان بس است، وگرنه پینگ واقعی ([realPings]) تا اولین جواب خوب ([good]، حداکثر [limitMs]). رله‌ی
 * زنده‌ی یک تانل مرده یا سرور مستقیمی که فیلتر شده این‌جا جوابی ندارد. جواب‌ها به ترتیب پینگ.
 */
private suspend fun AppState.realScan(
    list: List<Pair<String, String>>, limitMs: Long = SCAN_MS, good: Long = AutoStages.GOOD_PING,
): List<Pair<Pair<String, String>, Long>> {
    val got = LinkedHashMap<Pair<String, String>, Long>()
    list.forEach { c -> recentPing(c)?.let { got[c] = it } }
    if (got.values.none { it <= good }) withTimeoutOrNull(limitMs) {
        launch {
            realPings(list.filter { it !in got }, SCAN_BATCH, SCAN_GAP_MS) { c, ms ->
                if (ms != null) got[c] = ms
                if (ms != null && ms <= good) cancel()
            }
        }
    }
    return got.toList().sortedBy { it.second }
}

/**
 * مرحله‌ی ۱ برای یک کانفیگ AmneziaWG یا WireGuard: پینگ تازه‌ی همین شبکه، وگرنه پینگ ساده‌ی سرور که فقط ترتیب امتحان را می‌دهد (به کاربر
 * نشان داده نمی‌شود). هرگز دست‌دادن با کلید کاربر، چون همان جای تک‌دستگاه اشتراک را می‌گیرد و اتصال واقعی بعدش رد می‌شود.
 */
internal suspend fun AppState.preScore(c: Pair<String, String>): Long? {
    recentPing(c)?.let { return it }
    val host = infos[keyOf(c)]?.host?.takeIf { it != "—" } ?: return null
    // a plain ping would go through the VPN that is on
    return withContext(Dispatchers.IO) { if (Probe.underlying(ctx) != null) null else Pinger.icmp(host, 1) }
}

/** حالت فعال را وصل می‌کند (دکمه‌ی اصلی، انتخاب تازه وقتی وصل است، کاشی، باز شدن برنامه) */
suspend fun AppState.connectMode() = if (mode == KMode.FILTER) connectFilter() else connectGame()

/** چند گزینه را به ترتیب امتحان می‌کند (فقط برای حالت‌های خودکار بیشتر از یکی است)؛ گزینه‌ای که نشد اول کامل قطع می‌شود */
private suspend fun AppState.connectChain(list: List<Pair<String, String>>, handshakeMs: Long): Boolean {
    for ((i, c) in list.withIndex()) {
        if (!wantTry) break
        node = c.first
        selectProto(c.second)
        connect(quiet = i < list.size - 1, chained = true, handshakeMs = handshakeMs)
        if (vstate == VState.ON) return true
    }
    return false
}

/** کانفیگ‌های یک خانواده‌ی گیم (Amnezia، WireGuard) روی همه‌ی سرورها */
fun AppState.gameConfigs(family: String): List<Pair<String, String>> {
    val a = account ?: return emptyList()
    val protos = Modes.familyProtos(family)
    return a.configs.map { it.node }.distinct().flatMap { nd -> protos.filter { hasCfg(nd, it) }.map { nd to it } }
}

/**
 * گیمینگ: سرور انتخابی (قفل؛ هیچ‌وقت بی‌صدا عوض نمی‌شود)، یا «بهترین سرور» همان خانواده: اول آخرین سروری که روی همین اینترنت وصل
 * شد، بعد به ترتیب امتیاز، یکی‌یکی.
 */
suspend fun AppState.connectGame() {
    if (account == null) return
    if (gameAuto) { connectGameAuto(Modes.familyOf(gameProto) ?: "amnezia"); return }
    val n = gameNode
    if (n == null || !hasCfg(n, gameProto)) {
        error = trf("%s روی این سرور نیست. از «گیمینگ» دوباره انتخاب کنید.", protoTitle(gameProto))
        return
    }
    // خطای دقیق‌تر خود اتصال (مثلاً «بازی‌ای انتخاب نشده») جای خود را به این پیام کلی نمی‌دهد
    if (!connectChain(listOf(n to gameProto), HANDSHAKE_MS) && wantTry && (error == null || error == CONNECT_FAILED))
        fail(trf("اتصال با %s برقرار نشد. سرور یا پروتکل دیگری انتخاب کنید یا «ضد فیلتر» را بزنید.", protoTitle(gameProto) + " · " + configName(n, gameProto)), supportCode ?: lastCode)
}

private suspend fun AppState.connectGameAuto(family: String) {
    val all = gameConfigs(family)
    if (all.isEmpty()) {
        error = trf("%s در اشتراک شما نیست. از «گیمینگ» پروتکل دیگری انتخاب کنید.", familyTitle(family))
        return
    }
    val known = lastGood(KMode.GAME, all)
    val ranked = AutoStages.rankGames(
        all, AutoStages.scan(all, good = 0) { preScore(it) }.toMap(),
        quality = { c -> gameQ[keyOf(c)]?.takeIf { isRecent(keyOf(c)) }?.score },
        silent = { isSilent(it) },
    )
    holdConnecting = true
    try {
        val list = (listOfNotNull(known) + ranked.take(GAME_TRIES)).distinct()
        if (connectChain(list, if (list.size > 1) AUTO_HANDSHAKE_MS else HANDSHAKE_MS)) node?.let { rememberGood(KMode.GAME, it to proto) }
    } finally {
        holdConnecting = false
    }
}

fun AppState.familyTitle(f: String) = when (f) { "hysteria2" -> "Hysteria2"; "amnezia" -> "Amnezia"; else -> "WireGuard" }

/**
 * ضد فیلتر. دستی: فقط همان سرور و پروتکل (یک اینباند Xray، Amnezia یا Hysteria2). خودکار: [connectFilterAuto].
 */
suspend fun AppState.connectFilter() {
    if (account == null) return
    if (filterAuto) { connectFilterAuto(); return }
    val p = filterProto
    val n = filterNode
    val list = when {
        p.startsWith("xray-") -> listOf(p to "xray")
        n != null && p in FILTER_PROTOS -> listOf(n to p)
        n != null -> listOf(n to "amneziawg-direct", n to "amneziawg")
        else -> emptyList()
    }.filter { hasCfg(it.first, it.second) }
    if (list.isEmpty()) { error = "گزینه‌ی انتخابی ضد فیلتر در اشتراک شما نیست. روی «ضد فیلتر» بزنید و دوباره انتخاب کنید."; return }
    if (!connectChain(list, HANDSHAKE_MS) && wantTry && (error == null || error == CONNECT_FAILED))
        fail(trf("اتصال با %s برقرار نشد. روی «ضد فیلتر» بزنید و گزینه‌ی دیگری انتخاب کنید.", list.first().let { (n, x) -> configName(n, x) }), supportCode ?: lastCode)
}

/** همه‌ی کانفیگ‌های ضد فیلتر این اشتراک */
private fun AppState.filterConfigs(): List<Pair<String, String>> =
    account?.configs.orEmpty().filter { it.protocol in FILTER_PROTOS && hasCfg(it.node, it.protocol) }.map { it.node to it.protocol }.distinct()

/** کاندیداهای ضد فیلتر خودکار: با تیک‌های پنل (Xray / Amnezia و Hysteria2) */
internal fun AppState.filterPool(): List<Pair<String, String>> =
    filterConfigs().filter { (_, p) -> if (p == "xray") filterUseX else !filterXray }

/**
 * ضد فیلتر خودکار: اول راهی که آخرین بار روی همین اینترنت وصل شد (مگر معلوم شود سرورش جواب نمی‌دهد). بعد سه مرحله ([AutoStages]):
 * Xray، Amnezia، Hysteria2؛ در هر مرحله همه‌ی کاندیداها با هم سنجیده می‌شوند ([realScan]، [preScore]) و بهترین‌ها یکی‌یکی وصل
 * ([AutoStages.plan]). وصل یعنی جواب واقعی از داخل تونل در ۶ ثانیه؛ وگرنه قطع کامل و کاندیدای بعدی، بعد مرحله‌ی بعد، و در پایان
 * سریع‌ترین جواب‌های دور کل سنجش. اگر اصلاً جوابی نبود، آن‌ها که سنجششان نیمه‌کاره ماند یک بار با مهلت بلند ([PATIENT_MS]): سروری که
 * فقط کند است هرگز «جواب نداد» گزارش نمی‌شود. تیک‌های پنل (Xray / Amnezia و Hysteria2) محترم‌اند.
 */
private suspend fun AppState.connectFilterAuto() {
    val pool = filterPool()
    if (pool.isEmpty()) {
        error = if (filterConfigs().isEmpty()) "کانفیگی برای اتصال پیدا نشد. اشتراک را بروز کنید."
            else "پروتکل‌های تیک‌خورده در اشتراک شما نیستند. روی «ضد فیلتر» بزنید و از چرخ‌دنده بقیه را هم روشن کنید."
        return
    }
    val tried = LinkedHashSet<Pair<String, String>>()
    lastWhy = null
    lastCode = null
    var certBad = false
    suspend fun tryOne(c: Pair<String, String>, handshakeMs: Long = AUTO_HANDSHAKE_MS): Boolean {
        // cancelled (the user's tap, or a newer attempt): the chain ends here, and wantTry is never turned back on
        if (!wantTry || !currentCoroutineContext().isActive || !tried.add(c)) return false
        node = c.first
        selectProto(c.second)
        connect(quiet = true, chained = true, handshakeMs = handshakeMs)
        if (vstate != VState.ON) { certBad = certBad || connectError(lastWhy) == CERT_FAILED; return false }
        rememberGood(KMode.FILTER, c)
        return true
    }
    // a stage has one kind of protocol: the real ping for Xray and Hysteria2, the keyless one for Amnezia
    suspend fun scan(list: List<Pair<String, String>>) = if (list.all { tellable(it) }) realScan(list) else AutoStages.scan(list) { preScore(it) }
    val since = android.os.SystemClock.elapsedRealtime()
    holdConnecting = true
    try {
        val known = lastGood(KMode.FILTER, pool)
        if (known != null && (!tellable(known) || scan(listOf(known)).isNotEmpty()) && tryOne(known)) return
        val slow = ArrayList<Pair<Pair<String, String>, Long>>()
        val stages = AutoStages.group(pool) { it.second }
        for ((_, list) in stages) {
            if (!wantTry) return
            val res = scan(list)
            slow.addAll(res.filter { it.second > AutoStages.GOOD_PING })
            for (c in AutoStages.plan(list, res) { !tellable(it) && !isSilent(it) }) if (tryOne(c)) return
        }
        val unsure = pool.filter { tellable(it) && it !in tried && !provenDead(it, since) }
        if (wantTry && slow.isEmpty() && unsure.isNotEmpty()) slow.addAll(realScan(unsure, PATIENT_MS, good = Long.MAX_VALUE))
        // هیچ‌کدام وصل نشد: سریع‌ترین جواب‌های دور؛ اگر هیچ سنجشی جواب نداد (شبکه‌ای که پینگ را می‌بندد)، اولین هر مرحله
        val far = slow.sortedBy { it.second }.map { it.first }.distinct().take(AutoStages.PER_STAGE)
        for (c in far.ifEmpty { if (tried.isEmpty()) stages.map { it.second.first() } else emptyList() }) if (tryOne(c, HANDSHAKE_MS)) return
        // هیچ کانفیگی حتی امتحان نشد: هیچ سنجشی جوابی نداشت
        if (wantTry) { if (certBad) fail(CERT_FAILED, ConnCode.SECURE) else fail("هیچ سروری جواب نداد. اینترنت را بررسی کنید.", lastCode ?: ConnCode.NO_ANSWER) }
    } finally {
        holdConnecting = false
    }
}
