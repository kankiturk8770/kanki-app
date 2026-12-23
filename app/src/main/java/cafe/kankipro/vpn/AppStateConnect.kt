package cafe.kankipro.vpn

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// بخشی از AppState (وضعیت در AppState.kt): وصل و قطع: دکمه‌ی اصلی، دو حالت، سرور انتخابی، کاشی و وصل دوباره‌ی خودکار

private fun AppState.memKey(m: KMode) = "op_" + Modes.networkKey(ctx) + "_" + m.key

/** دکمه‌ی اصلی اتصال: بر اساس حالت فعال. لمس‌های پشت‌سرهم (کمتر از ۲۵۰ میلی‌ثانیه) و لمس وسط قطع نادیده گرفته می‌شوند */
fun AppState.toggleMain() {
    if (gameSheet || filterSheet) return
    if (!TapGate.pass(lastTap, android.os.SystemClock.elapsedRealtime())) return
    if (vstate == VState.DISCONNECTING) return
    when (vstate) {
        VState.ON, VState.CONNECTING -> userDisconnect()
        VState.DISCONNECTING -> {}
        VState.OFF -> when {
            !modeAvailable(mode) -> toast = tr(MODE_OFF)
            mode == KMode.GAME -> if (!gameSet) gameSheet = true else launchConnect { connectGame() }
            else -> launchConnect { connectFilter() }
        }
    }
}

/**
 * ۱.۴۵.۱ (سه پلن): حالتی که اشتراک واقعاً پروتکلی برایش دارد. gaming: AmneziaWG و WireGuard؛ v2ray: Xray و Hysteria2
 * (ضد فیلتر)؛ vip همه. پنل خالی هرگز باز نمی‌شود.
 */
fun AppState.modeAvailable(m: KMode): Boolean {
    val a = account ?: return true
    return when (m) {
        KMode.GAME -> Modes.GAME_FAMILIES.any { (key, _) -> gameConfigs(key).isNotEmpty() }
        KMode.FILTER -> a.configs.any { it.protocol in FILTER_PROTOS }
    }
}

/**
 * کاشی‌های حالت (لمس):
 *   ضد فیلتر  همان لمس اول خودش بهترین راه را پیدا و وصل می‌کند (منطق «هوشمند» پیشین)؛ اگر همین حالا با ضد فیلتر وصل
 *             است، پنل انتخاب دستی باز می‌شود (نگه‌داشتن کاشی هم همیشه همین پنل است)
 *   گیمینگ   پنل گیمینگ باز می‌شود
 */
fun AppState.tapMode(m: KMode) {
    if (vstate == VState.DISCONNECTING || (vstate == VState.CONNECTING && m != KMode.GAME)) return
    if (!modeAvailable(m)) { toast = tr(MODE_OFF); return }
    when (m) {
        KMode.FILTER -> {
            val already = mode == KMode.FILTER && vstate == VState.ON
            changeMode(m)
            if (already) filterSheet = true else launchConnect(reconnect = true) { connectFilter() }
        }
        KMode.GAME -> { changeMode(m); gameSheet = true }
    }
}

/**
 * همه‌ی اتصال‌ها (دستی، هوشمند، اتصال دوباره‌ی خودکار) از همین‌جا می‌گذرند تا همیشه فقط یکی در جریان باشد.
 * تلاش قبلی (مثلاً Hysteria2 که تا ~۲۵ ثانیه منتظر سرور می‌ماند) اول قطع می‌شود و تا کاملاً تمام نشود
 * تلاش تازه شروع نمی‌شود؛ وگرنه شکست دیرهنگام آن، تونل تازه را می‌بست و خطایش را نشان می‌داد.
 * block شماره‌ی همین تلاش را می‌گیرد؛ stale(my) یعنی تلاش تازه‌تری (یا قطع کاربر) آمده.
 */
internal fun AppState.runExclusive(block: suspend (Int) -> Unit) {
    val prev = connectJob
    val my = ++attempt
    connectJob = bg.launch {
        if (prev != null && prev.isActive) {
            wantTry = false
            // the attempt before may hold the engine's lock while its core starts: it is cancelled without the lock first
            withContext(Dispatchers.IO) { VpnEngine.cancelPending(ctx); VpnEngine.down(ctx) }
            prev.cancel()
        }
        connectLock.withLock {
            if (stale(my)) return@withLock
            if (vstate == VState.CONNECTING) vstate = VState.OFF
            block(my)
        }
    }
}

private fun AppState.stale(my: Int) = my != attempt

/**
 * قطع به دست کاربر: هر تلاش در جریان (و اتصال دوباره‌ی خودکار) متوقف می‌شود. همان صف تلاش‌ها (connectJob و connectLock):
 * موتور همان لحظه پایین می‌آید، تلاش قبلی لغو و تا پایان finally‌اش صبر می‌شود، بعد قطع کامل زیر همان قفل و در
 * NonCancellable (تونل، موتور و نوتیفیکیشن نیمه‌کاره هیچ‌وقت جا نمی‌مانند).
 */
fun AppState.userDisconnect(): kotlinx.coroutines.Job {
    val prev = connectJob
    val my = ++attempt
    wantTry = false
    if (vstate != VState.OFF) vstate = VState.DISCONNECTING
    val job = bg.launch {
        withContext(kotlinx.coroutines.NonCancellable) {
            withContext(Dispatchers.IO) { VpnEngine.cancelPending(ctx) }
            VpnEngine.down(ctx)
            prev?.cancelAndJoin()
            connectLock.withLock { if (my == attempt || vstate != VState.OFF) disconnect() }
        }
    }
    connectJob = job
    return job
}

/** پس از خطای پیش‌بینی‌نشده‌ی یک کار پس‌زمینه: تونل نیمه‌بالا آزاد و دکمه به حالت عادی */
internal fun AppState.recoverAfterFailure() {
    wantTry = false
    if (vstate == VState.CONNECTING || vstate == VState.DISCONNECTING) {
        bg.launch(kotlinx.coroutines.NonCancellable) {
            runCatching { VpnEngine.down(ctx) }.onFailure { android.util.Log.w("Kanki", "recover: ${it.javaClass.simpleName}") }
            KankiNotif.hide(ctx)
            vstate = VState.OFF
        }
    }
}

/** اتصال در محدوده‌ی خود برنامه (با عوض شدن تب قطع نمی‌شود)، بعد از گرفتن اجازه‌ی VPN */
fun AppState.launchConnect(reconnect: Boolean = false, block: suspend () -> Unit) {
    val go: () -> Unit = {
        runExclusive { my ->
            if (reconnect && vstate != VState.OFF) disconnect()
            wantTry = true
            error = null; errorDetail = null
            // از همان لحظه‌ی لمس «در حال اتصال» دیده شود: ضد فیلتر و گیمینگ اول چند ثانیه پینگ می‌گیرند و
            // قبلاً دکمه در این مدت هیچ تغییری نمی‌کرد (کاربر فکر می‌کرد کار نکرد و دوباره می‌زد، که تلاش را از نو شروع می‌کرد)
            vstate = VState.CONNECTING
            try { block() } finally {
                // لغو وسط کار (لمس دوباره یا قطع): هر چیزی که نیمه بالا آمده همین‌جا و بی‌لغو آزاد می‌شود
                if (!currentCoroutineContext().isActive && vstate == VState.CONNECTING) withContext(kotlinx.coroutines.NonCancellable) { VpnEngine.down(ctx) }
                // تلاش بی‌نتیجه تمام شد (هیچ کانفیگی وصل نشد یا زود برگشت): دکمه به حالت عادی برگردد
                if ((!stale(my) || !currentCoroutineContext().isActive) && vstate == VState.CONNECTING) vstate = VState.OFF
            }
        }
    }
    val ask = requestVpn
    if (ask != null) ask(go) else go()
}

/** چند گزینه را به ترتیب امتحان می‌کند (فقط برای حالت‌های خودکار بیشتر از یکی است) */
private suspend fun AppState.connectChain(list: List<Pair<String, String>>): Boolean {
    for ((i, c) in list.withIndex()) {
        if (!wantTry) break
        node = c.first
        selectProto(c.second)
        connect(quiet = i < list.size - 1, chained = true)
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
 * گیمینگ: خانواده‌ی پروتکل (Amnezia، WireGuard) با سرور انتخابی (قفل؛ هیچ‌وقت بی‌صدا عوض
 * نمی‌شود)، یا «سریع‌ترین سرور» همان خانواده (کم‌پینگ‌ترین؛ اگر وصل نشد، بعدی؛ حداکثر سه تلاش).
 * پروتکلی که از تب سرورها انتخاب شده (مثلاً Hysteria2) هم مستقیم همان وصل می‌شود.
 */
suspend fun AppState.connectGame() {
    val fam = Modes.familyOf(gameProto)
    val list = if (gameAuto) {
        val all = gameConfigs(fam ?: "amnezia")
        if (all.isEmpty()) {
            error = trf("%s در اشتراک شما نیست. از «گیمینگ» پروتکل دیگری انتخاب کنید.", familyTitle(fam ?: "amnezia"))
            return
        }
        // «بهترین سرور برای بازی»: هر دو راه (تانل و مستقیم) با هم سنجیده می‌شوند؛ کاربر راه خاص را از فهرست خودش برمی‌دارد
        val m = pingMany(all)
        // پینگ واقعی است: کانفیگی که جواب نداد واقعاً وصل نمی‌شود و امتحانش فقط معطلی است
        // (هر تلاش ناموفق ۱۲ تا ۲۵ ثانیه). فقط اگر هیچ‌کدام جواب نداد، دو تای اول امتحان می‌شوند.
        val alive = all.filter { (m[it] ?: -1L) > 0 }.sortedBy { m[it] }
        if (alive.isEmpty()) all.take(2) else {
            // چهار کم‌پینگ‌ترین با پینگ، لرزش و افت سنجیده می‌شوند (امتیاز = پینگ + لرزش×۳ + افت×۲۰)
            val sc = gameScores(alive.take(4))
            val ranked = alive.take(4).sortedBy { sc[it] ?: ((m[it] ?: 99_999L) + 10_000.0) } + alive.drop(4)
            ranked.take(3)
        }
    } else {
        val n = gameNode
        if (n == null || !hasCfg(n, gameProto)) {
            error = trf("%s روی این سرور نیست. از «گیمینگ» دوباره انتخاب کنید.", protoTitle(gameProto))
            return
        }
        listOf(n to gameProto)
    }
    val ok = connectChain(list)
    // خطای دقیق‌تر خود اتصال (مثلاً «بازی‌ای انتخاب نشده») جای خود را به این پیام کلی نمی‌دهد
    if (!ok && wantTry && !gameAuto && (error == null || error == CONNECT_FAILED)) {
        error = trf("اتصال با %s برقرار نشد. سرور یا پروتکل دیگری انتخاب کنید یا «ضد فیلتر» را بزنید.", protoTitle(gameProto) + " · " + placeName(gameNode ?: ""))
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
    if (list.isEmpty()) { error = "گزینه‌ی انتخابی ضد فیلتر در اشتراک شما نیست. آن را نگه دارید و دوباره انتخاب کنید."; return }
    if (!connectChain(list) && wantTry && (error == null || error == CONNECT_FAILED)) error = trf("اتصال با %s برقرار نشد. «ضد فیلتر» را نگه دارید و گزینه‌ی دیگری انتخاب کنید.", placeName(list.first().first))
}

/** همه‌ی کانفیگ‌های ضد فیلتر این اشتراک */
private fun AppState.filterConfigs(): List<Pair<String, String>> =
    account?.configs.orEmpty().filter { it.protocol in FILTER_PROTOS && hasCfg(it.node, it.protocol) }.map { it.node to it.protocol }.distinct()

/** کاندیداهای ضد فیلتر خودکار: با تیک‌های پنل (Xray / Amnezia و Hysteria2) */
internal fun AppState.filterPool(): List<Pair<String, String>> =
    filterConfigs().filter { (_, p) -> if (p == "xray") filterUseX else !filterXray }

/**
 * ضد فیلتر خودکار (۱.۵۴: ادغام «هوشمند»): اول راهی که آخرین بار روی همین اینترنت وصل شد، اگر هنوز پینگ خوب دارد. بعد سه
 * مرحله (AutoStages): Xray، Amnezia، Hysteria2؛ در هر مرحله همه‌ی کاندیداها هم‌زمان (حداکثر ۱ ثانیه) سنجیده می‌شوند و اولین با
 * پینگ خوب (≤ ۳۰۰) همان لحظه وصل می‌شود. وصل یعنی جواب واقعی از داخل تونل در ۶ ثانیه؛ وگرنه کاندیدای خوب بعدی همان
 * مرحله، بعد مرحله‌ی بعد، و در پایان سریع‌ترین جواب کل سنجش. تیک‌های پنل (Xray / Amnezia و Hysteria2) محترم‌اند.
 */
private suspend fun AppState.connectFilterAuto() {
    if (account == null) return
    val pool = filterPool()
    if (pool.isEmpty()) {
        error = if (filterConfigs().isEmpty()) "کانفیگی برای اتصال پیدا نشد. اشتراک را بروز کنید."
            else "پروتکل‌های تیک‌خورده در اشتراک شما نیستند. «ضد فیلتر» را نگه دارید و از چرخ‌دنده بقیه را هم روشن کنید."
        return
    }
    val key = memKey(KMode.FILTER)
    val tried = HashSet<Pair<String, String>>()
    suspend fun tryOne(c: Pair<String, String>): Boolean {
        // cancelled (the user's tap, or a newer attempt): the chain ends here, and wantTry is never turned back on
        if (!wantTry || !currentCoroutineContext().isActive || !tried.add(c)) return false
        node = c.first
        selectProto(c.second)
        connect(quiet = true, chained = true, handshakeMs = AUTO_HANDSHAKE_MS)
        if (vstate != VState.ON) return false
        prefs.edit().putString(key, c.first + "|" + c.second).apply()
        return true
    }
    suspend fun scan(list: List<Pair<String, String>>): List<Pair<Pair<String, String>, Long>> =
        AutoStages.scan(list) { (n, p) -> probe(n, p, store = false) }
            .onEach { (c, ms) -> pings["${c.first}/${c.second}"] = ms }
    holdConnecting = true
    try {
        val remembered = prefs.getString(key, null)?.split("|")?.takeIf { it.size == 2 }?.let { it[0] to it[1] }?.takeIf { it in pool }
        if (remembered != null && scan(listOf(remembered)).any { it.second <= AutoStages.GOOD_PING } && tryOne(remembered)) return
        var fallback: Pair<Pair<String, String>, Long>? = null
        val stages = AutoStages.group(pool) { it.second }
        for ((_, list) in stages) {
            if (!wantTry) return
            val res = scan(list)
            val (good, slow) = res.partition { it.second <= AutoStages.GOOD_PING }
            slow.firstOrNull()?.let { b -> val f = fallback; if (f == null || b.second < f.second) fallback = b }
            for ((c, _) in good.take(2)) if (tryOne(c)) return
        }
        // هیچ پینگ خوبی وصل نشد: سریع‌ترین جواب؛ اگر هیچ سنجشی جواب نداد (شبکه‌ای که پینگ را می‌بندد)، اولین هر مرحله
        val last = fallback?.let { listOf(it.first) } ?: if (tried.isEmpty()) stages.map { it.second.first() } else emptyList()
        for (c in last) if (tryOne(c)) return
        if (wantTry) error = "هیچ سروری جواب نداد. اینترنت را بررسی کنید."
    } finally {
        holdConnecting = false
    }
}

/** انتخاب در تب سرورها: همان سرور و پروتکل در حالت مناسبش قفل می‌شود */
fun AppState.lockFromServers(id: String, p: String) {
    node = id
    selectProto(p)
    when {
        p == "xray" -> { setFilter(false, id, null); changeMode(KMode.FILTER) }
        // Hysteria2 فقط در ضد فیلتر است؛ در حالت ضد فیلتر، Amnezia (مستقیم/تانل) هم انتخاب دستی همین حالت است
        p == "hysteria2" || (mode == KMode.FILTER && p in FILTER_PROTOS) -> { setFilter(false, p, id); changeMode(KMode.FILTER) }
        // WireGuard همیشه، و AmneziaWG بیرون از ضد فیلتر، انتخاب دستی گیمینگ‌اند؛ عوض شدن حالت گفته می‌شود
        else -> {
            if (mode == KMode.FILTER) toast = tr("این پروتکل در حالت گیمینگ وصل می‌شود: فقط بازی‌ها اینترنت دارند")
            setGame(false, p, id); changeMode(KMode.GAME)
        }
    }
}

/** «اتصال خودکار» (پنل ضد فیلتر و پیام خطای ربات): انتخاب دستی برداشته می‌شود و بهترین راه پیدا و وصل می‌شود */
fun AppState.autoConnectNow() {
    error = null; errorDetail = null
    if (!modeAvailable(KMode.FILTER)) { toast = tr(MODE_OFF); return }
    changeMode(KMode.FILTER)
    setFilter(true, "", null)
    launchConnect(reconnect = true) { connectFilter() }
}

/** «یک کلیک تا کانفیگ»: کانفیگ انتخابی قفل و (بعد از گرفتن اجازه‌ی VPN) به همان وصل می‌شود */
fun AppState.pickFromServers(id: String, p: String) {
    if (vstate == VState.CONNECTING) { toast = tr("در حال اتصال است؛ برای عوض کردن سرور، اول اتصال را لغو کنید."); return }
    lockFromServers(id, p)
    error = null; errorDetail = null
    tab = KTab.HOME
    launchConnect(reconnect = true) { if (mode == KMode.FILTER) connectFilter() else connectGame() }
}

/**
 * قطع و وصل دوباره‌ی تونل (همان سرور و پروتکل)؛ همزمان فقط یک بار، و مثل بقیه‌ی اتصال‌ها از runExclusive،
 * پس اگر کاربر وسطش سرور یا حالت دیگری زد یا قطع کرد، فوراً کنار می‌رود.
 */
private fun AppState.revive() {
    val now = android.os.SystemClock.elapsedRealtime()
    if ((reviving && now - revivedAt < 120_000) || vstate != VState.ON) return
    reviving = true
    revivedAt = now
    runExclusive { my ->
        try {
            // اول بی‌قطعی: هسته با همان کارت VPN از نو؛ فقط اگر نشد، قطع و وصل کامل
            if (withContext(Dispatchers.IO) { HyEngine.heal() }) return@runExclusive
            if (stale(my)) return@runExclusive
            val fromLast = activeKey == null
            disconnect()
            // تا سه بار (شبکه‌ی تازه گاهی چند ثانیه طول می‌کشد تا واقعاً اینترنت بدهد)؛ فقط تلاش آخر خطا نشان می‌دهد
            wantTry = true
            tries(3, my) { quiet -> reconnect(my, fromLast, quiet) }
        } finally { reviving = false }
    }
}

/**
 * همان اتصال، دوباره: کانفیگی که کاربر انتخاب کرده بود، یا (fromLast) آخرین کانفیگ ذخیره‌شده، وقتی اتصال از کاشی یا «همیشه روشن»
 * و بی حساب بالا آمده بود
 */
internal suspend fun AppState.reconnect(my: Int, fromLast: Boolean, quiet: Boolean = false) {
    val cfg = if (fromLast || account == null) LastConfig.cfg(ctx) else null
    if (cfg != null) connectLast(cfg, my, quiet) else connect(quiet)
}

/**
 * «همیشه روشن»: اندروید خودش سرویس را بالا آورده (مثلاً بعد از روشن شدن گوشی). اول تا آمدن شبکه‌ی واقعی صبر می‌شود (بی مهلت، فقط
 * گوش دادن)، بعد آخرین کانفیگ وصل می‌شود؛ اگر سرور جواب نداد تا [ALWAYS_ON_TRIES] بار با فاصله. false: کانفیگی نیست یا همین حالا
 * اتصالی در جریان است. رشته‌ی اصلی.
 */
internal fun AppState.alwaysOnStart(): Boolean {
    if (vstate != VState.OFF) return true
    val cfg = LastConfig.cfg(ctx) ?: return false
    runExclusive { my ->
        wantTry = true
        awaitUnderlying()
        tries(ALWAYS_ON_TRIES, my) { quiet -> connectLast(cfg, my, quiet) }
    }
    return true
}

private const val ALWAYS_ON_TRIES = 6

/** تا [n] بار با فاصله‌ی [Backoff]؛ وصل شد، کاربر قطع کرد (پیش یا وسط صبر) یا تلاش تازه‌تری آمد: تمام. quiet: این تلاش آخر نیست */
private suspend fun AppState.tries(n: Int, my: Int, once: suspend (quiet: Boolean) -> Unit) {
    for (k in 0 until n) {
        if (k > 0) kotlinx.coroutines.delay(Backoff.ms(k - 1))
        if (vstate == VState.ON || !wantTry || stale(my)) return
        once(k < n - 1)
    }
}

/** تا وقتی یک شبکه‌ی واقعی (وای‌فای، دیتا) با اینترنت هست صبر می‌کند */
private suspend fun AppState.awaitUnderlying() {
    val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return
    val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
    val nets = UnderlyingNet(cm) { if (it != null) ready.complete(Unit) }
    try {
        nets.start()
    } catch (e: RuntimeException) {
        // the system refused one more callback: the tries themselves find out
        android.util.Log.w("KankiVPN", "network callback: ${e.javaClass.simpleName}")
        return
    }
    try { ready.await() } finally { nets.stop() }
}

internal fun AppState.screenOn(): Boolean =
    runCatching { ctx.getSystemService(android.os.PowerManager::class.java)?.isInteractive ?: true }.getOrDefault(true)

/**
 * هر ۳۰ ثانیه (فقط وقتی صفحه روشن است، تا باتری و دیتا هدر نرود) از داخل تونل تست می‌کند؛
 * اگر ۲ بار پشت‌سرهم جواب نیامد، دوباره وصل می‌شود. مرگ هسته جدا و فوری شناسایی می‌شود، و عوض شدن شبکه (وای‌فای ⇄ دیتا) را خود سرویس VPN دنبال می‌کند.
 */
internal fun AppState.watchHealth() {
    bg.launch {
        var fails = 0
        while (true) {
            kotlinx.coroutines.delay(30_000)
            if (vstate != VState.ON || !wantOn || !screenOn()) { fails = 0; continue }
            val ok = withContext(Dispatchers.IO) { RealPing.alive() }
            if (ok) { fails = 0; autoRetries = 0; continue }
            // اگر اصلاً شبکه‌ای زیر تونل نیست (قطعی گوشی)، بازاتصال بی‌فایده است
            if (!hasUnderlyingNet()) { fails = 0; continue }
            fails++
            if (fails >= 2) {
                fails = 0
                revive()
            }
        }
    }
}

// allNetworks: the only synchronous way to see the phone's real (non-VPN) network while the app's own VPN is up
@Suppress("DEPRECATION")
private fun AppState.hasUnderlyingNet(): Boolean = runCatching {
    val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return@runCatching true
    cm.allNetworks.any { n ->
        val c = cm.getNetworkCapabilities(n)
        c != null && c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            !c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
    }
}.getOrDefault(true)

/** پروتکل‌های موجود برای یک مسیر (تانل یا مستقیم) */
fun AppState.available(nodeId: String? = node, r: String = route): List<String> = if (r == "direct") buildList {
    if (hasCfg(nodeId, "amneziawg-direct")) add("amneziawg-direct")
} else buildList {
    if (hasCfg(nodeId, "amneziawg")) add("amneziawg")
    if (hasCfg(nodeId, "wireguard")) add("wireguard")
    if (hasCfg(nodeId, "hysteria2")) add("hysteria2")
    if (hasCfg(nodeId, "xray")) add("xray")
}

fun AppState.fixProto() {
    if (available().isEmpty()) {
        val other = if (route == "direct") "tunnel" else "direct"
        if (available(node, other).isNotEmpty()) { route = other; prefs.edit().putString("route", other).apply() }
    }
    val av = available()
    if (av.isNotEmpty() && proto !in av) { proto = av.first(); save() }
}

/**
 * به سرور و پروتکل فعلی (node، proto) وصل می‌شود. هیچ‌وقت خودش سرور یا پروتکل را عوض نمی‌کند.
 * chained: بخشی از یک زنجیره‌ی امتحان است (لغو کاربر برای کل زنجیره معتبر می‌ماند).
 */
suspend fun AppState.connect(quiet: Boolean = false, chained: Boolean = false, handshakeMs: Long = 12000) {
    if (!chained) wantTry = true
    if (!wantTry) return
    val a = account ?: return
    val link = a.configs.firstOrNull { it.protocol == proto && it.node == node }
    if (link == null) { error = "این پروتکل برای اشتراک شما فعال نیست."; return }
    error = null

    vstate = VState.CONNECTING
    activeKey = link.node + "|" + link.protocol
    // UI state is read here, on Main; the IO block only sees these copies
    val excludedNow = excluded.toSet()
    val gamesNow = gameApps.toSet()
    val gated = mode == KMode.GAME && link.protocol in GAME_GATED && AppGate.supported && !LiveTest.noGate
    val dnsNow = dns
    val mtuNow = mtuFor(proto)
    try {
        val finalCfg = withContext(Dispatchers.IO) {
            var cfg = applyMtu(DnsOptions.apply(fetchConfig(link), dnsNow), mtuNow)
            cfg = applyKeepalive(cfg, 25)
            if (HyEngine.isWg(cfg)) cfg = stripIpv6(cfg)
            cfg = applyExcluded(cfg, excludedNow)
            if (gated) {
                // گیمینگ با هر پروتکلی: فقط بازی‌های همان یک فهرست («بازی‌ها») اینترنت دارند؛ بقیه‌ی برنامه‌ها تا قطع بسته‌اند
                val games = gamesNow.ifEmpty { GameApps.detect(ctx).toSet() }
                if (games.isEmpty()) throw IllegalStateException(GAME_NONE)
                cfg = applyGameOnly(cfg, games)
            }
            if (!wantTry) throw IllegalStateException("cancelled")
            VpnEngine.up(ctx, cfg)
            // کاربر وسط بالا آمدن «قطع» زد: همین‌جا پایین بیاید، نه اینکه بعداً «متصل» دیده شود
            if (!wantTry) { VpnEngine.down(ctx); throw IllegalStateException("cancelled") }
            cfg
        }
        // تا وقتی واقعاً از داخل تونل جواب نیاید، «متصل» نشان داده نمی‌شود
        val ok = awaitHandshake(handshakeMs)
        if (!ok) throw IllegalStateException(NO_ANSWER)
        // کاربر وسط اتصال «قطع» زد
        if (!wantTry) throw IllegalStateException("cancelled")
        vstate = VState.ON
        wantOn = true
        LastConfig.save(ctx, finalCfg, "${flagEmoji(isoOfNode(link.node)) ?: "🌐"} ${placeName(link.node)} · ${protoTitle(link.protocol)}")
        startNotif()
        // در کار جدا، تا قطع و وصل دوباره منتظر این درخواست‌ها نماند
        side("exit location") { measurePing(); locateExit() }
    } catch (e: Exception) {
        // «قطع» وسط اتصال: کار لغو شده، پس بدون NonCancellable همین down هم اجرا نمی‌شد و VPN وصل می‌ماند
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { VpnEngine.down(ctx) }
        if (e is kotlinx.coroutines.CancellationException) {
            vstate = VState.OFF
            throw e
        }
        vstate = if (holdConnecting && wantTry) VState.CONNECTING else VState.OFF
        if (!quiet && wantTry) {
            error = connectError(e.message)
            errorDetail = if (e.message == GAME_NONE) null else "${link.protocol}: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}

/** چند بار از داخل تونل درخواست می‌فرستد؛ اگر جواب آمد یعنی هندشیک واقعی انجام شده */
// هر تلاش مهلت کوتاه دارد و دو آدرس به نوبت امتحان می‌شوند، تا یک درخواست کند (مثلاً اولین بسته
// که پیش از تمام شدن هندشیک امنزیا رفته) کل زمان را نخورد و اتصال سالم «ناموفق» حساب نشود
private suspend fun AppState.awaitHandshake(timeoutMs: Long): Boolean = withContext(Dispatchers.IO) {
    val end = android.os.SystemClock.elapsedRealtime() + timeoutMs
    var i = 0
    while (android.os.SystemClock.elapsedRealtime() < end) {
        if (!wantTry) return@withContext false
        if (RealPing.quick(i++) != null) return@withContext true
        kotlinx.coroutines.delay(400)
    }
    false
}

/** انتخاب پروتکل؛ «Amnezia Direct» یعنی مسیر مستقیم، بقیه یعنی تانل */
fun AppState.selectProto(p: String) {
    val r = if (p.endsWith("-direct")) "direct" else "tunnel"
    if (route != r) { route = r; prefs.edit().putString("route", r).apply() }
    proto = p
    save()
}

/** کانفیگ‌های خانواده‌ی پروتکل فعال: (node, protocol)؛ مستقیم و تانل یک سرور دو ردیف جدا (فهرست برچسب راه را نشان می‌دهد) */
fun AppState.pickerRows(p: String = pickerProto.ifEmpty { proto }): List<Pair<String, String>> {
    val a = account ?: return emptyList()
    val fam = protoFamily(p)
    return pickerPairs(a.configs.filter { protoFamily(it.protocol) == fam && hasCfg(it.node, it.protocol) }.map { it.node to it.protocol }) { (n, x) -> cfgSide(n, x) }
}

/** سرور دیگری با همان پروتکل: قطع و وصل تمیز روی همان پروتکل */
fun AppState.pickServer(id: String, p: String) {
    pickerOpen = false
    if (id == node && p == proto && vstate == VState.ON) return
    if (vstate == VState.CONNECTING || vstate == VState.DISCONNECTING) return
    pickFromServers(id, p)
}

/**
 * the Quick Settings tile: on → the user's Disconnect; off → «ضد فیلتر» when signed in (after loading the account) and the
 * plan has it, else the last config. All in the app's scope; the tile is redrawn when the state settles.
 */
fun AppState.tileToggle(up: Boolean, cfg: String?) {
    if (up) { userDisconnect(); return }
    bg.launch {
        if (loggedIn && account == null) {
            try {
                startupLoad()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Kanki", "tile load: ${e.javaClass.simpleName}")
            }
        }
        when {
            vstate != VState.OFF -> {} // حین خواندن حساب، برنامه خودش وصل شده (اتصال خودکار)
            loggedIn && account != null && modeAvailable(KMode.FILTER) -> {
                changeMode(KMode.FILTER)
                launchConnect { connectFilter() }
            }
            cfg != null -> runExclusive { my -> wantTry = true; connectLast(cfg, my) }
        }
        KankiTileService.requestRefresh(ctx)
    }
}

/**
 * the last connected config as it was saved (Always-On, the tile without an account, or the account could not be read). Like
 * [connect], on means an answer came through the tunnel.
 */
private suspend fun AppState.connectLast(cfg: String, my: Int, quiet: Boolean = false) {
    error = null; errorDetail = null
    vstate = VState.CONNECTING
    try {
        withContext(Dispatchers.IO) { VpnEngine.up(ctx, cfg) }
        if (stale(my)) throw kotlinx.coroutines.CancellationException("a newer attempt")
        if (!awaitHandshake(12_000)) throw IllegalStateException(NO_ANSWER)
        if (stale(my) || !wantTry) throw kotlinx.coroutines.CancellationException("cancelled")
        vstate = VState.ON
        wantOn = true
        startNotif()
    } catch (e: Exception) {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { VpnEngine.down(ctx) }
        vstate = VState.OFF
        if (e is kotlinx.coroutines.CancellationException) throw e
        android.util.Log.w("KankiVPN", "last config: ${e.javaClass.simpleName}")
        if (!quiet) { error = connectError(e.message); errorDetail = "last: ${e.message ?: e.javaClass.simpleName}" }
    }
}

private const val NO_ANSWER = "no handshake: server did not answer (filtered or down)"

suspend fun AppState.disconnect() {
    activeKey = null
    wantOn = false
    wantTry = false
    exitIso = null
    withContext(Dispatchers.IO) { VpnEngine.down(ctx) }
    KankiNotif.hide(ctx)
    vstate = VState.OFF
    KankiTileService.requestRefresh(ctx)
    ping = null
    pingHist.clear()
}
