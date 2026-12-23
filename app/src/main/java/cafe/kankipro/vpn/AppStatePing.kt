package cafe.kankipro.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

// بخشی از AppState (وضعیت در AppState.kt): سنجش سرورها: پینگ تک، پینگ همه و امتیاز بازی

/**
 * پروتکل‌هایی که پینگشان یک دست‌دادن واقعی با کلید کاربر است. پنل برای هر اشتراک یک دستگاه را راه می‌دهد؛ پس وسط وصل یا قطع هیچ‌کدام
 * سنجیده نمی‌شوند تا جای خود اتصال را نگیرند.
 */
private val KEYED = setOf("amneziawg", "amneziawg-direct", "wireguard")

/**
 * امتیاز گیمینگ هر کانفیگ (Modes.gameScore)، AmneziaWG و WireGuard: ۲۰ دست‌دادن. کانفیگی که سنجیده نشد با همان
 * پینگ. فقط برای نمایش (پنل گیمینگ)، هیچ‌وقت پیش از یک اتصال. The series run on IO; gameQ (UI state) is written on Main.
 */
internal suspend fun AppState.gameScores(list: List<Pair<String, String>>): Map<Pair<String, String>, Double?> {
    // UI state read here, on Main: the account, the live key and whether a connection is on
    val configs = account?.configs.orEmpty()
    val live = activeKey
    val liveOn = vstate != VState.OFF
    val done = java.util.concurrent.ConcurrentHashMap<String, List<Long?>>()
    val res = withContext(Dispatchers.IO) { measureGames(list, configs, live, liveOn, newAttempt(), done) }
    for ((k, series) in done) keepSeries(k, series)
    return res
}

/**
 * نتیجه‌ی یک سری کامل در ردیف همان کانفیگ: پایداری و پینگ با هم. نه «بی‌جواب» می‌ماند وقتی ۲۰ بار جواب داده، نه سبز و «پایدار» وقتی همه‌ی
 * بسته‌ها گم شده‌اند
 */
internal fun AppState.keepSeries(k: String, series: List<Long?>) {
    val q = Modes.gameQ(series)
    if (q != null) gameQ[k] = q else gameQ.remove(k)
    keepPing(k, seriesPing(series))
}

/** پینگ یک سری کامل: میانه‌ی جواب‌ها (یک بسته‌ی کند عدد را عوض نمی‌کند)؛ -1 اگر هیچ بسته‌ای جواب نگرفت */
internal fun seriesPing(series: List<Long?>): Long = series.filterNotNull().sorted().let { if (it.isEmpty()) -1L else it[(it.size - 1) / 2] }

/** true از وقتی که پس از همین لحظه وصل یا قطع تازه‌ای شروع شود: سنجش نیمه‌کاره کنار می‌رود و نتیجه‌ای ثبت نمی‌کند */
internal fun AppState.newAttempt(): () -> Boolean {
    val now = attempt
    return { attempt != now }
}

private suspend fun AppState.measureGames(
    list: List<Pair<String, String>>, configs: List<ConfigLink>, live: String?, liveOn: Boolean, stop: () -> Boolean,
    done: MutableMap<String, List<Long?>>,
): Map<Pair<String, String>, Double?> {
    val net = Probe.underlying(ctx)
    return kotlinx.coroutines.coroutineScope {
        // ۱.۴۲: کانفیگ‌های یک کلید (مستقیم و تانل همان سرور) پشت هم سنجیده می‌شوند، نه هم‌زمان: دست‌دادن‌های هم‌زمان یک کلید از دو
        // راه، سرور WireGuard را به «تکرار» و «سیل» می‌انداخت (جواب نمی‌داد یا دیر می‌داد) و پایداری و پینگ غلط درمی‌آمد
        // ۱.۴۵: پله‌پله، هر ۲۰۰ میلی‌ثانیه یک گروه و حداکثر ۳ گروه با هم
        val gate = Semaphore(PING_BATCH)
        list.groupBy { peerOf(it.first, it.second) }.values.toList().mapIndexed { gi, group ->
            val lock = peerLock(group.first().first, group.first().second)
            async { kotlinx.coroutines.delay(gi * PING_GAP_MS); lock.withLock { gate.withPermit { group.map { c ->
                c to try {
                    val l = configs.firstOrNull { it.node == c.first && it.protocol == c.second } ?: return@map c to null
                    // کانفیگی که همین الان وصل است دوباره دست نمی‌دهد (سرور اتصال زنده را به سوکت آزمایش می‌برد)
                    val mine = live != null && liveOn && peerOf(c.first, c.second) == peerOf(live.substringBefore("|"), live.substringAfter("|"))
                    // ۲۰ بسته: یک بسته‌ی گم‌شده ۵٪ است، نه ۱۳٪ (با ۸ بسته یک بسته‌ی شانسی «ضعیف» نشان می‌داد)
                    val series = if (!mine && !busy && !stop() && c.second in KEYED) Probe.wgSeries(net, fetchConfig(l), 20, 60, stop) else null
                    if (series != null) { gameSeries["${c.first}/${c.second}"] = series; done["${c.first}/${c.second}"] = series }
                    series?.let { Modes.gameQ(it) }?.score ?: pings["${c.first}/${c.second}"]?.takeIf { it > 0 }?.toDouble()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("KankiPing", "game series ${c.second}: ${e.javaClass.simpleName}")
                    null
                }
            } } } }
        }.awaitAll().flatten().toMap()
    }
}

/**
 * با باز شدن یک پروتکل در پنل گیمینگ، همه‌ی کانفیگ‌هایش (تانل و مستقیم) با یک سری بسته‌ی واقعی سنجیده می‌شوند تا زیر هر
 * خانه «پایدار / متوسط / ضعیف» و درصد افت دیده شود. بعد از «تست پینگ همه» تا با هم دست ندهند؛ هر پروتکل حداکثر دقیقه‌ای یک بار،
 * مگر کاربر خودش تازه کردن را زده باشد ([force]). سنجشی که هنوز در جریان است خودش تازه است و دوباره شروع نمی‌شود.
 */
fun AppState.measureFamily(f: String, force: Boolean = false) {
    val now = android.os.SystemClock.elapsedRealtime()
    if (familyJobs[f]?.isActive == true || !force && familyMeasured[f]?.let { now - it < 60_000 } == true) return
    familyMeasured[f] = now
    familyJobs[f] = bg.launch {
        kotlinx.coroutines.delay(600)
        while (pingingAll) kotlinx.coroutines.delay(200)
        val list = gameConfigs(f)
        val cut = newAttempt()
        if (list.isNotEmpty()) gameScores(list)
        // سنجشی که وصل یا قطع نیمه‌کاره‌اش گذاشت، بار بعد که پنل باز شد از نو
        if (cut()) familyMeasured.remove(f)
    }
}

/** آخرین پینگ اندازه‌گیری‌شده‌ی یک کانفیگ (-1: جواب نداد) */
fun AppState.protoPing(nodeId: String?, p: String): Long? = pings["$nodeId/$p"]

/** پینگ همه در محدوده‌ی خود برنامه (با عوض کردن تب قطع نمی‌شود) */
fun AppState.startPingAll(force: Boolean = false) { bg.launch { pingAll(force) } }

/** پینگ واقعی بقیه‌ی سرورها فقط بیرون از تونل معنی دارد */
private const val PING_NEEDS_OFF = "برای تست پینگ واقعی بقیه سرورها ابتدا اتصال را قطع کنید"

/**
 * پینگ همه‌ی کانفیگ‌ها (نه فقط یکی برای هر سرور)، حداکثر [PING_BATCH] تا هم‌زمان: AmneziaWG و WireGuard با دست‌دادن خودشان ([probe])،
 * Xray و Hysteria2 با یک درخواست واقعی از داخل خودشان ([realPings]). [force]: کاربر خودش «پینگ دوباره» را زده؛ عدد سرور وصل هم از نو
 * گرفته می‌شود. تا وقتی اتصالی هست (یا در راه است) پینگ قبلی بقیه‌ی سرورهای Xray و Hysteria2 دست نمی‌خورد و کاربر دلیلش را می‌بیند.
 */
suspend fun AppState.pingAll(force: Boolean = false) {
    val a = account ?: return
    if (pingingAll) return
    val targets = a.configs.map { it.node to it.protocol }.distinct()
        .filter { (n, p) -> badCfg["$n/$p"] != true && infos["$n/$p"]?.let { it.host != "—" } == true }
        .sortedBy { (_, p) -> PROTO_ORDER.indexOf(p).let { if (it < 0) 99 else it } }
    val off = vstate == VState.OFF && !XrayProbe.vpnOn()
    val (real, keyed) = targets.partition { it.second in XrayProbe.PROTOS }
    if (force && !off && real.any { !isLive(it) }) toast = tr(PING_NEEDS_OFF)
    pingingAll = true
    val gate = Semaphore(PING_BATCH)
    try {
        kotlinx.coroutines.coroutineScope {
            if (off) launch { realPings(real) }
            (if (off) keyed else keyed + real.filter { isLive(it) }).forEachIndexed { i, (n, p) ->
                launch {
                    // ۱.۴۵: پله‌پله، هر ۲۰۰ میلی‌ثانیه یکی و حداکثر ۳ با هم (سیل بسته‌ی هم‌زمان خط موبایل را پر می‌کرد)
                    kotlinx.coroutines.delay(i * PING_GAP_MS)
                    peerLock(n, p).withLock { gate.withPermit { probe(n, p, force = force) } }
                }
            }
        }
    } finally {
        pingingAll = false
    }
}

/** همین کانفیگ الان وصل است (یا دارد وصل می‌شود) */
private fun AppState.isLive(c: Pair<String, String>): Boolean = vstate != VState.OFF && activeKey == c.first + "|" + c.second

/**
 * پینگ واقعی چند کانفیگ Xray و Hysteria2 ([XrayProbe]): هر نتیجه همان لحظه در [AppState.pings] می‌نشیند و به [onEach] می‌رسد (رشته‌ی
 * اصلی؛ null = جواب نداد). فقط با VPN خاموش؛ با وصل یا قطع تازه همان‌جا تمام می‌شود و برای سنجیده‌نشده‌ها چیزی ثبت نمی‌کند.
 */
internal suspend fun AppState.realPings(
    list: List<Pair<String, String>>, parallel: Int = PING_BATCH, gapMs: Long = PING_GAP_MS, onEach: (Pair<String, String>, Long?) -> Unit = { _, _ -> },
) {
    val configs = account?.configs.orEmpty()
    val cut = newAttempt()
    val byKey = list.associateBy { it.first + "/" + it.second }
    val targets = withContext(Dispatchers.IO) {
        byKey.mapNotNull { (k, c) -> configs.firstOrNull { it.node == c.first && it.protocol == c.second }?.let { XrayProbe.Target(k, linkOf(it)) } }
    }
    XrayProbe.run(ctx, targets, cut, parallel, gapMs) { k, ms ->
        withContext(Dispatchers.Main) {
            if (!cut()) { keepPing(k, ms ?: -1L); byKey[k]?.let { onEach(it, ms) } }
        }
    }
}

/** لینک خود سرور؛ خالی (= کانفیگ خراب، «جواب نداد») اگر متن کانفیگ گرفته نشد یا لینکی ندارد */
private fun AppState.linkOf(l: ConfigLink): String = try {
    XrayCfg.linkOf(fetchConfig(l)).orEmpty()
} catch (e: Exception) {
    android.util.Log.w("KankiPing", "config ${l.protocol}: ${e.javaClass.simpleName}")
    ""
}

/** یک نمونه‌ی سبک پینگ (یک درخواست HTTP کوچک از داخل تونل) برای نمودار زنده */
suspend fun AppState.samplePing() {
    val v = withContext(Dispatchers.IO) { RealPing.live() } ?: return
    if (vstate != VState.ON) return
    pingHist.add(v)
    while (pingHist.size > 24) pingHist.removeAt(0)
    // عدد نمایش داده‌شده: کمترین از چند نمونه‌ی آخر (مثل پینگ واقعی، بدون نوسان یک‌باره)
    ping = pingHist.takeLast(3).minOrNull()
}

/** پینگ واقعی اتصال فعلی ([RealPing.live])، چند بار و کمترین (برای ستون پینگ همان کانفیگ در پنل‌ها) */
private fun livePingBest(tries: Int = 3): Long? {
    RealPing.live()
    return (1..tries).mapNotNull { RealPing.live() }.minOrNull()
}

/** خانواده‌ی کانفیگ برای «همان کلید»: تانل و مستقیم یک سرور یک کاربرند */
private fun AppState.peerOf(nodeId: String, p: String) = parentOf(nodeId) + "|" + p.removeSuffix("-direct")

/** کانفیگ‌های یک کلید همیشه پشت هم سنجیده می‌شوند، نه هم‌زمان (دست‌دادن هم‌زمان یک کلید از دو راه را سرور رد می‌کرد) */
private fun AppState.peerLock(nodeId: String, p: String) = peerLocks.computeIfAbsent(peerOf(nodeId, p)) { kotlinx.coroutines.sync.Mutex() }

/**
 * پینگ یک کانفیگ AmneziaWG یا WireGuard ([Probe.wg])، یا همان کانفیگی که وصل است: سرور فقط وقتی جواب می‌دهد که این کاربر را واقعاً
 * داشته باشد، و وقتی VPN وصل است از تونل رد نمی‌شود. کانفیگ وصل دست‌دادن تازه نمی‌گیرد (سرور آدرس اتصال زنده را به سوکت پینگ عوض
 * می‌کرد؛ خواهر هم‌کلیدش هم همین‌طور)؛ پینگ زنده‌ی داخل تونل برای آن است، و با [force] همیشه از نو. کانفیگی که در حال وصل شدن است
 * هم دست نمی‌خورد: دو دست‌دادن هم‌زمان با یک کلید، اولی (همان اتصال) را باطل می‌کرد و اتصال چند ثانیه عقب می‌افتاد یا وصل نمی‌شد.
 * Xray و Hysteria2 دسته‌ای سنجیده می‌شوند ([realPings])؛ این‌جا فقط آخرین پینگشان برمی‌گردد.
 */
suspend fun AppState.probe(nodeId: String, p: String, force: Boolean = false): Long? {
    val k = "$nodeId/$p"
    val last = pings[k]?.takeIf { it > 0 }
    val live = activeKey
    val mine = isLive(nodeId to p)
    val sibling = !mine && live != null && vstate != VState.OFF && p in KEYED && peerOf(nodeId, p) == peerOf(live.substringBefore("|"), live.substringAfter("|"))
    if (mine && vstate == VState.CONNECTING || busy && p in KEYED || sibling || !mine && p !in KEYED) return last
    val cut = newAttempt()
    val r = if (mine) {
        (if (force) null else ping) ?: withContext(Dispatchers.IO) { livePingBest() }
    } else withContext(Dispatchers.IO) {
        val l = account?.configs?.firstOrNull { it.node == nodeId && it.protocol == p } ?: return@withContext null
        try {
            Probe.wg(Probe.underlying(ctx), fetchConfig(l), cut)
        } catch (e: Exception) {
            android.util.Log.w("KankiPing", "$p: ${e.javaClass.simpleName}")
            null
        }
    }
    // پینگی که این بار تمام نشد (اتصال وسطش وصل یا قطع شد) «خراب» علامت نمی‌خورد
    val skipped = cut() || mine && vstate != VState.ON
    if (mine && !skipped && r != null) ping = r
    if (!(skipped && r == null)) keepPing(k, r ?: -1L)
    return r
}

/** پینگ واقعی از داخل تونل (HTTP روی اتصال زنده؛ نه HTTPS که چند رفت‌وبرگشت اضافه دارد) */
suspend fun AppState.measurePing() {
    val v = withContext(Dispatchers.IO) { livePingBest() } ?: return
    // سنجش ناموفق عددی را که نمودار زنده همین حالا گرفته پاک نمی‌کند، و بعد از قطع هم عددی جا نمی‌ماند
    if (vstate == VState.ON) ping = v
}
