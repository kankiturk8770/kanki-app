package cafe.kankipro.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/*
 * بخشی از AppState (وضعیت در AppState.kt): اتصال هوشمند هر دو حالت.
 *
 * پنل برای هر اشتراک فقط یک دستگاه را هم‌زمان راه می‌دهد؛ پس هیچ‌وقت دو کانفیگ با هم امتحان نمی‌شوند و کار دو مرحله دارد:
 *   ۱. سنجش سبک ([preScore])  بی هیچ کلید و رمز کاربر (باز شدن پورت، جواب QUIC، پینگ سرور) یا پینگ تازه‌ی همین شبکه؛ هم‌زمان برای همه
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

private fun AppState.lastGood(m: KMode, among: List<Pair<String, String>>): Pair<String, String>? =
    prefs.getString(memKey(m), null)?.split("|")?.takeIf { it.size == 2 }?.let { it[0] to it[1] }?.takeIf { it in among }

private fun AppState.rememberGood(m: KMode, c: Pair<String, String>) = prefs.edit().putString(memKey(m), c.first + "|" + c.second).apply()

private fun keyOf(c: Pair<String, String>) = c.first + "/" + c.second

/** پینگ یک کانفیگ (برای نمایش) و این‌که کی و روی کدام شبکه گرفته شد */
internal fun AppState.keepPing(k: String, ms: Long) {
    pings[k] = ms
    measuredAt[k] = MeasuredAt(android.os.SystemClock.elapsedRealtime(), Modes.networkKey(ctx))
}

private fun AppState.isRecent(k: String): Boolean =
    measuredAt[k]?.let { it.net == Modes.networkKey(ctx) && android.os.SystemClock.elapsedRealtime() - it.at < RECENT_MS } == true

/** همین تازگی و روی همین شبکه به دست‌دادن واقعی (پینگ پنل‌ها) جواب نداده */
private fun AppState.isSilent(c: Pair<String, String>): Boolean = isRecent(keyOf(c)) && (pings[keyOf(c)] ?: 0L) < 0

/** جواب این پروتکل بی کلید کاربر معلوم می‌شود؟ (WireGuard، AmneziaWG و mKCP به غریبه هیچ جوابی نمی‌دهند) */
private fun AppState.tellable(c: Pair<String, String>): Boolean =
    c.second == "hysteria2" || (c.second == "xray" && infos[keyOf(c)]?.let { it.transport == "TCP" && it.port > 0 } == true)

/**
 * مرحله‌ی ۱ برای یک کانفیگ: پینگ تازه‌ی همین شبکه، وگرنه یک سنجش بی‌ورود. هرگز دست‌دادن با کلید کاربر، چون همان جای تک‌دستگاه اشتراک را
 * می‌گیرد و اتصال واقعی بعدش رد می‌شود. null: جوابی نیامد، یا این‌طور معلوم نمی‌شود ([tellable])
 */
internal suspend fun AppState.preScore(c: Pair<String, String>): Long? {
    val k = keyOf(c)
    if (isRecent(k)) pings[k]?.takeIf { it > 0 }?.let { return it }
    val link = account?.configs?.firstOrNull { it.node == c.first && it.protocol == c.second } ?: return null
    val info = infos[k]?.takeIf { it.host != "—" }
    val ms = withContext(Dispatchers.IO) {
        val net = Probe.underlying(ctx)
        when {
            c.second == "hysteria2" -> Probe.hysteria(net, fetchConfig(link))
            info == null -> null
            tellable(c) -> Probe.tcp(net, info.host, info.port)
            net != null -> null   // a plain ping would go through the VPN that is on
            else -> Pinger.icmp(info.host, 1)
        }
    }
    // a plain ping of the server says nothing about the protocol itself: it orders the tries, but is not shown as its ping
    if (ms != null && tellable(c)) keepPing(k, ms)
    return ms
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
        error = trf("اتصال با %s برقرار نشد. سرور یا پروتکل دیگری انتخاب کنید یا «ضد فیلتر» را بزنید.", protoTitle(gameProto) + " · " + placeName(n))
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
        error = trf("اتصال با %s برقرار نشد. روی «ضد فیلتر» بزنید و گزینه‌ی دیگری انتخاب کنید.", placeName(list.first().first))
}

/** همه‌ی کانفیگ‌های ضد فیلتر این اشتراک */
private fun AppState.filterConfigs(): List<Pair<String, String>> =
    account?.configs.orEmpty().filter { it.protocol in FILTER_PROTOS && hasCfg(it.node, it.protocol) }.map { it.node to it.protocol }.distinct()

/** کاندیداهای ضد فیلتر خودکار: با تیک‌های پنل (Xray / Amnezia و Hysteria2) */
internal fun AppState.filterPool(): List<Pair<String, String>> =
    filterConfigs().filter { (_, p) -> if (p == "xray") filterUseX else !filterXray }

/**
 * ضد فیلتر خودکار: اول راهی که آخرین بار روی همین اینترنت وصل شد (مگر معلوم شود سرورش جواب نمی‌دهد). بعد سه مرحله ([AutoStages]):
 * Xray، Amnezia، Hysteria2؛ در هر مرحله همه‌ی کاندیداها با هم سنجش سبک می‌شوند (حداکثر ۱ ثانیه) و بهترین‌ها یکی‌یکی وصل
 * ([AutoStages.plan]). وصل یعنی جواب واقعی از داخل تونل در ۶ ثانیه؛ وگرنه قطع کامل و کاندیدای بعدی، بعد مرحله‌ی بعد، و در پایان
 * سریع‌ترین جواب کل سنجش. تیک‌های پنل (Xray / Amnezia و Hysteria2) محترم‌اند.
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
    var certBad = false
    suspend fun tryOne(c: Pair<String, String>): Boolean {
        // cancelled (the user's tap, or a newer attempt): the chain ends here, and wantTry is never turned back on
        if (!wantTry || !currentCoroutineContext().isActive || !tried.add(c)) return false
        node = c.first
        selectProto(c.second)
        connect(quiet = true, chained = true, handshakeMs = AUTO_HANDSHAKE_MS)
        if (vstate != VState.ON) { certBad = certBad || connectError(lastWhy) == CERT_FAILED; return false }
        rememberGood(KMode.FILTER, c)
        return true
    }
    suspend fun scan(list: List<Pair<String, String>>) = AutoStages.scan(list) { preScore(it) }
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
        // هیچ‌کدام وصل نشد: سریع‌ترین جواب دور؛ اگر هیچ سنجشی جواب نداد (شبکه‌ای که پینگ را می‌بندد)، اولین هر مرحله
        val last = slow.minByOrNull { it.second }?.let { listOf(it.first) } ?: if (tried.isEmpty()) stages.map { it.second.first() } else emptyList()
        for (c in last) if (tryOne(c)) return
        if (wantTry) error = if (certBad) CERT_FAILED else "هیچ سروری جواب نداد. اینترنت را بررسی کنید."
    } finally {
        holdConnecting = false
    }
}
