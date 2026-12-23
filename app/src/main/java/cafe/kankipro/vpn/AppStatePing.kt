package cafe.kankipro.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// بخشی از AppState (وضعیت در AppState.kt): سنجش سرورها: پینگ تک، پینگ همه و امتیاز بازی

/** سنجش‌ها پله‌پله: هر PING_GAP_MS یکی شروع می‌شود و حداکثر PING_BATCH با هم */
private suspend fun <T, R> AppState.staggered(list: List<T>, f: suspend (T) -> R): List<R> {
    val gate = kotlinx.coroutines.sync.Semaphore(PING_BATCH)
    return kotlinx.coroutines.coroutineScope {
        list.mapIndexed { i, c ->
            async {
                kotlinx.coroutines.delay(i * PING_GAP_MS)
                gate.acquire()
                try { f(c) } finally { gate.release() }
            }
        }.awaitAll()
    }
}

/** پینگ واقعی چند کانفیگ با هم (Probe)؛ نتیجه در pings هم ذخیره می‌شود */
internal suspend fun AppState.pingMany(list: List<Pair<String, String>>): Map<Pair<String, String>, Long?> {
    val res = staggered(list) { c -> c to probe(c.first, c.second) }
    res.forEach { (c, v) -> pings["${c.first}/${c.second}"] = v ?: -1L }
    return res.toMap()
}

/**
 * امتیاز گیمینگ هر کانفیگ (Modes.gameScore)، AmneziaWG و WireGuard: ۲۰ دست‌دادن. کانفیگی که سنجیده نشد با همان
 * پینگ. The series run on IO; gameQ (UI state) is written on Main.
 */
internal suspend fun AppState.gameScores(list: List<Pair<String, String>>): Map<Pair<String, String>, Double?> {
    // UI state read here, on Main: the account, the live key and whether a connection is on
    val configs = account?.configs.orEmpty()
    val live = activeKey
    val liveOn = vstate != VState.OFF
    val quality = HashMap<String, Modes.GameQ>()
    val res = withContext(Dispatchers.IO) { measureGames(list, configs, live, liveOn, quality) }
    gameQ.putAll(quality)
    return res
}

private suspend fun AppState.measureGames(
    list: List<Pair<String, String>>, configs: List<ConfigLink>, live: String?, liveOn: Boolean,
    quality: MutableMap<String, Modes.GameQ>,
): Map<Pair<String, String>, Double?> {
    val net = Probe.underlying(ctx)
    return kotlinx.coroutines.coroutineScope {
        // ۱.۴۲: کانفیگ‌های یک کلید (مستقیم و تانل همان سرور) پشت هم سنجیده می‌شوند، نه هم‌زمان: دست‌دادن‌های هم‌زمان یک کلید از دو
        // راه، سرور WireGuard را به «تکرار» و «سیل» می‌انداخت (جواب نمی‌داد یا دیر می‌داد) و پایداری و پینگ غلط درمی‌آمد
        // ۱.۴۵: پله‌پله، هر ۲۰۰ میلی‌ثانیه یک گروه و حداکثر ۳ گروه با هم
        val gate = kotlinx.coroutines.sync.Semaphore(PING_BATCH)
        list.groupBy { peerOf(it.first, it.second) }.values.toList().mapIndexed { gi, group ->
            async { kotlinx.coroutines.delay(gi * PING_GAP_MS); gate.acquire(); try { group.map { c ->
                c to try {
                    val l = configs.firstOrNull { it.node == c.first && it.protocol == c.second } ?: return@map c to null
                    // کانفیگی که همین الان وصل است دوباره دست نمی‌دهد (سرور اتصال زنده را به سوکت آزمایش می‌برد)
                    val mine = live != null && liveOn && peerOf(c.first, c.second) == peerOf(live.substringBefore("|"), live.substringAfter("|"))
                    val series = if (mine) null else when (c.second) {
                        // ۲۰ بسته: یک بسته‌ی گم‌شده ۵٪ است، نه ۱۳٪ (با ۸ بسته یک بسته‌ی شانسی «ضعیف» نشان می‌داد)
                        "amneziawg", "amneziawg-direct", "wireguard" -> Probe.wgSeries(net, fetchConfig(l), 20, 60)
                        else -> null
                    }
                    val q = series?.let { Modes.gameQ(it) }
                    if (series != null) gameSeries["${c.first}/${c.second}"] = series
                    if (q != null) synchronized(quality) { quality["${c.first}/${c.second}"] = q }
                    q?.score ?: pings["${c.first}/${c.second}"]?.takeIf { it > 0 }?.toDouble()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("KankiPing", "game series ${c.second}: ${e.javaClass.simpleName}")
                    null
                }
            } } finally { gate.release() } }
        }.awaitAll().flatten().toMap()
    }
}

/**
 * با باز شدن یک پروتکل در پنل گیمینگ، همه‌ی کانفیگ‌هایش (تانل و مستقیم) با یک سری بسته‌ی واقعی سنجیده می‌شوند تا زیر هر
 * خانه «پایدار / متوسط / ضعیف» و درصد افت دیده شود. بعد از «تست پینگ همه» تا با هم دست ندهند؛ هر پروتکل حداکثر دقیقه‌ای یک بار.
 */
fun AppState.measureFamily(f: String) {
    val now = android.os.SystemClock.elapsedRealtime()
    if (familyMeasured[f]?.let { now - it < 60_000 } == true) return
    familyMeasured[f] = now
    bg.launch {
        kotlinx.coroutines.delay(600)
        while (pingAllUi.running) kotlinx.coroutines.delay(200)
        val list = gameConfigs(f)
        if (list.isNotEmpty()) gameScores(list)
    }
}

/** آخرین پینگ اندازه‌گیری‌شده‌ی یک کانفیگ (-1: جواب نداد) */
fun AppState.protoPing(nodeId: String?, p: String): Long? = pings["$nodeId/$p"]

/** «تست پینگ همه» در محدوده‌ی خود برنامه (با عوض کردن تب قطع نمی‌شود) */
fun AppState.startPingAll() { bg.launch { pingAll() } }

/**
 * پینگ همه‌ی کانفیگ‌ها (نه فقط یکی برای هر سرور)، حداکثر [PING_BATCH] تا هم‌زمان، هر کدام با روش پروتکل خودش ([probe])
 */
suspend fun AppState.pingAll() {
    val a = account ?: return
    if (pingAllUi.running) return
    val targets = a.configs.mapNotNull { l ->
        val k = "${l.node}/${l.protocol}"
        if (badCfg[k] == true) null else infos[k]?.takeIf { i -> i.host != "—" }?.let { k to it }
    }.distinctBy { it.first }
        // به همان ترتیبی که در کارت هر کشور و پنل گیمینگ دیده می‌شود (بالا به پایین)، نه ترتیب اشتراک
        .sortedBy { (k, _) -> PROTO_ORDER.indexOf(k.substringAfterLast("/")).let { if (it < 0) 99 else it } }
    val udp = targets.count { it.second.transport != "TCP" }
    pingAllUi = PingAllUi(running = true, done = 0, total = targets.size, udp = udp, tcp = targets.size - udp)
    val gate = kotlinx.coroutines.sync.Semaphore(PING_BATCH)
    // کانفیگ‌های یک کلید (مستقیم و تانل همان سرور) پشت هم، نه هم‌زمان (دست‌دادن هم‌زمان یک کلید از دو راه را سرور رد می‌کرد)
    val locks = HashMap<String, kotlinx.coroutines.sync.Mutex>()
    targets.forEach { (k, _) -> locks.getOrPut(peerOf(k.substringBeforeLast("/"), k.substringAfterLast("/"))) { kotlinx.coroutines.sync.Mutex() } }
    try {
        kotlinx.coroutines.coroutineScope {
            targets.mapIndexed { i, (k, _) ->
                async {
                    // ۱.۴۵: پله‌پله، هر ۲۰۰ میلی‌ثانیه یکی و حداکثر ۳ با هم (سیل بسته‌ی هم‌زمان خط موبایل را پر می‌کرد)
                    kotlinx.coroutines.delay(i * PING_GAP_MS)
                    val (nd, pr) = k.substringBeforeLast("/") to k.substringAfterLast("/")
                    locks.getValue(peerOf(nd, pr)).lock()
                    gate.acquire()
                    try {
                        pinging[k] = true
                        probe(nd, pr)
                    } finally {
                        pinging[k] = false
                        gate.release()
                        locks.getValue(peerOf(nd, pr)).unlock()
                        pingAllUi = pingAllUi.copy(done = pingAllUi.done + 1)
                    }
                    Unit
                }
            }.awaitAll()
        }
    } finally {
        pingAllUi = pingAllUi.copy(running = false, finished = true)
    }
}

/** یک نمونه‌ی سبک پینگ (یک درخواست HTTP کوچک از داخل تونل) برای نمودار زنده */
suspend fun AppState.samplePing() {
    val v = withContext(Dispatchers.IO) { livePing() } ?: return
    if (vstate != VState.ON) return
    pingHist.add(v)
    while (pingHist.size > 24) pingHist.removeAt(0)
    // عدد نمایش داده‌شده: کمترین از چند نمونه‌ی آخر (مثل پینگ واقعی، بدون نوسان یک‌باره)
    ping = pingHist.takeLast(3).minOrNull()
}

/**
 * پینگ واقعی اتصال فعلی، با روش درست همان پروتکل (قبلاً یک روش برای همه بود و Xray و Hysteria2
 * گاهی ۳ و گاهی ۴۰۰ نشان می‌دادند، چون خود گوشی اتصال TCP را جواب می‌دهد):
 *   Xray، Hysteria2     دومین درخواست روی یک اتصال زنده (یک رفت‌وبرگشت)
 *   WireGuard، AWG          زمان وصل شدن TCP (بسته واقعاً تا سرور می‌رود)
 */
private fun AppState.livePing(): Long? {
    val p = activeKey?.substringAfter("|") ?: proto
    return when {
        p == "xray" || p == "hysteria2" -> RealPing.proxied()
        else -> RealPing.l3()
    }
}

/** پینگ واقعی اتصال فعلی، چند بار و کمترین (برای ستون پینگ همان کانفیگ در تب سرورها) */
private fun AppState.livePingBest(tries: Int = 3): Long? {
    livePing()
    return (1..tries).mapNotNull { livePing() }.minOrNull()
}

/** خانواده‌ی کانفیگ برای «همان کلید»: تانل و مستقیم یک سرور یک کاربرند */
private fun AppState.peerOf(nodeId: String, p: String) = parentOf(nodeId) + "|" + p.removeSuffix("-direct")

/**
 * پینگ واقعی یک کانفیگ (Probe): سرور فقط وقتی جواب می‌دهد که این کاربر را واقعاً داشته باشد، و وقتی VPN
 * وصل است از تونل رد نمی‌شود. کانفیگی که الان به آن وصل است دست‌دادن تازه نمی‌گیرد (سرور آدرس اتصال
 * زنده را به سوکت پینگ عوض می‌کرد)؛ پینگ زنده‌ی داخل تونل برای آن است. کانفیگی که در حال وصل شدن است
 * هم دست نمی‌خورد: دو دست‌دادن هم‌زمان با یک کلید، اولی (همان اتصال) را باطل می‌کرد و اتصال چند ثانیه
 * عقب می‌افتاد یا وصل نمی‌شد. store: نتیجه در pings هم برود.
 */
suspend fun AppState.probe(nodeId: String, p: String, store: Boolean = true): Long? {
    val k = "$nodeId/$p"
    val live = activeKey
    val mine = live != null && vstate != VState.OFF && peerOf(nodeId, p) == peerOf(live.substringBefore("|"), live.substringAfter("|"))
    if (mine && vstate == VState.CONNECTING) return pings[k]?.takeIf { it > 0 }
    var skipped = false
    val r = if (mine) {
        ping ?: withContext(Dispatchers.IO) { livePingBest() }
    } else withContext(Dispatchers.IO) {
        runCatching {
            val l = account?.configs?.firstOrNull { it.node == nodeId && it.protocol == p } ?: return@runCatching null
            val text = fetchConfig(l)
            val net = Probe.underlying(ctx)
            // وقتی VPN بالاست، پینگ‌هایی که نمی‌شود بیرون از تونل فرستاد (پینگ ICMP) از داخل
            // تونل می‌رفتند و عدد غلط می‌دادند: آخرین پینگ درست همان کانفیگ (پیش از اتصال) نشان داده می‌شود
            val viaTunnelOnly = net != null && ((p != "hysteria2" && p !in setOf("amneziawg", "amneziawg-direct", "wireguard") &&
                infos[k]?.let { it.transport != "TCP" || it.port <= 0 } != false))
            if (viaTunnelOnly) { skipped = true; return@runCatching pings[k]?.takeIf { it > 0 } }
            when (p) {
                "amneziawg", "amneziawg-direct", "wireguard" -> Probe.wg(net, text)
                "hysteria2" -> Probe.hysteria(net, text)
                else -> infos[k]?.takeIf { it.host != "—" }?.let { i ->
                    // Xray روی TCP: اتصال به پورت خودش؛ mKCP (UDP) پاسخی بدون کلید ندارد: پینگ ساده‌ی آدرس
                    if (i.transport == "TCP" && i.port > 0) Probe.tcp(net, i.host, i.port) else Pinger.icmp(i.host)
                }
            }
        }.onFailure { android.util.Log.w("KankiPing", "$p: ${it.javaClass.simpleName}") }.getOrNull()
    }
    // پینگی که این بار گرفته نشد (فقط از داخل تونل ممکن بود) «خراب» علامت نمی‌خورد
    if (store && !(skipped && r == null)) pings[k] = r ?: -1L
    return r
}

/** پینگ واقعی از داخل تونل (HTTP روی اتصال زنده؛ نه HTTPS که چند رفت‌وبرگشت اضافه دارد) */
suspend fun AppState.measurePing() {
    ping = withContext(Dispatchers.IO) { livePingBest() }
}
