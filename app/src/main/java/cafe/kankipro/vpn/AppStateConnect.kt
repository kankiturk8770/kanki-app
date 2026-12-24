package cafe.kankipro.vpn

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// بخشی از AppState (وضعیت در AppState.kt): وصل و قطع: دکمه‌ی اصلی، دو حالت، سرور انتخابی، کاشی و وصل دوباره‌ی خودکار

/** وسط وصل یا قطع: نه حالت عوض می‌شود، نه سرور، نه پروتکل (تونلی که دارد بالا می‌آید همیشه مال همان حالتی است که با آن شروع شد) */
val AppState.busy: Boolean get() = vstate == VState.CONNECTING || vstate == VState.DISCONNECTING

/** تونل زنده درست همان است که حالت فعال می‌خواهد: گیمینگ پشت دروازه‌ی بازی‌ها ([AppGate])، ضد فیلتر بی آن */
internal fun AppState.tunnelFits(): Boolean = HyEngine.gated == (mode == KMode.GAME && AppGate.supported && !LiveTest.noGate)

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
            else -> launchConnect { connectMode() }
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
 * دکمه‌های حالت (لمس). هیچ‌کدام اتصالی را شروع نمی‌کنند؛ وصل شدن فقط با دکمه‌ی اصلی است:
 *   حالت دیگر            فقط همان انتخاب می‌شود
 *   حالت انتخاب‌شده       پنل خودش باز می‌شود (سرور، پروتکل، تنظیمات)
 * وسط وصل یا قطع هیچ. تا وصل است حالت عوض نمی‌شود: تونل زنده مال همین حالت است (در گیمینگ از پشت دروازه‌ی بازی‌ها).
 */
fun AppState.tapMode(m: KMode) {
    if (busy) return
    when {
        !modeAvailable(m) -> toast = tr(MODE_OFF)
        m == mode -> if (m == KMode.GAME) gameSheet = true else filterSheet = true
        vstate == VState.ON -> toast = tr(MODE_LOCKED)
        else -> changeMode(m)
    }
}

/** نگه‌داشتن دکمه‌ی حالت: انتخاب همان حالت و باز شدن پنلش */
fun AppState.holdMode(m: KMode) {
    if (m != mode) tapMode(m)
    if (m == mode) tapMode(m)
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
    XrayProbe.cancelAll()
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
    XrayProbe.cancelAll()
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
            choosing = true
            vstate = VState.CONNECTING
            try { block() } finally {
                // لغو وسط کار (لمس دوباره یا قطع): هر چیزی که نیمه بالا آمده همین‌جا و بی‌لغو آزاد می‌شود
                // تلاش بی‌نتیجه (هیچ کانفیگی وصل نشد یا زود برگشت) هم سرویس «همیشه روشن» را با اعلان «در حال اتصال» جا نمی‌گذارد
                if ((!stale(my) || !currentCoroutineContext().isActive) && vstate == VState.CONNECTING) {
                    withContext(kotlinx.coroutines.NonCancellable) { VpnEngine.down(ctx) }
                    vstate = VState.OFF
                }
            }
        }
    }
    val ask = requestVpn
    if (ask != null) ask(go) else go()
}

/** یک کانفیگ مشخص در حالت مناسبش قفل می‌شود (بی اتصال) */
fun AppState.lockPick(id: String, p: String) {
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

/** قفل روی یک کانفیگ و همان لحظه وصل (تست زنده) */
fun AppState.connectTo(id: String, p: String) {
    if (busy) return
    lockPick(id, p)
    launchConnect(reconnect = true) { connectMode() }
}

/**
 * انتخاب کاربر در یک پنل عوض شد ([setGame]، [setFilter]، [lockPick]): اتصال زنده به همان منتقل می‌شود؛ وقتی قطع است فقط نگه داشته
 * می‌شود تا دکمه‌ی اصلی
 */
fun AppState.pickChanged() {
    error = null; errorDetail = null
    when (vstate) {
        VState.ON -> launchConnect(reconnect = true) { connectMode() }
        VState.OFF -> if (toast == null) toast = tr(PICK_KEPT)
        VState.CONNECTING, VState.DISCONNECTING -> {}
    }
}

/** «اتصال خودکار» در پیام خطای ربات: انتخاب دستی برداشته می‌شود و بهترین راه پیدا و وصل می‌شود */
fun AppState.autoConnectNow() {
    if (busy) return
    error = null; errorDetail = null
    if (!modeAvailable(KMode.FILTER)) { toast = tr(MODE_OFF); return }
    changeMode(KMode.FILTER)
    setFilter(true, "", null)
    launchConnect(reconnect = true) { connectMode() }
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
            val was = mode
            disconnect()
            // تا سه بار (شبکه‌ی تازه گاهی چند ثانیه طول می‌کشد تا واقعاً اینترنت بدهد)؛ فقط تلاش آخر خطا نشان می‌دهد
            wantTry = true
            tries(3, my) { quiet ->
                // between two tries the button is off and the user may pick the other mode: the old connection is not theirs any more
                if (mode == was) reconnect(my, fromLast, quiet) else wantTry = false
            }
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
 * گوش دادن)، بعد آخرین کانفیگ وصل می‌شود؛ اگر سرور جواب نداد تا [ALWAYS_ON_TRIES] بار با فاصله. true: اتصالی هست یا در راه است.
 * false: چیزی برای وصل شدن نیست (کانفیگی نیست، یا یک قطع دارد تمام می‌شود) و سرویس باید کنار برود. رشته‌ی اصلی.
 */
internal fun AppState.alwaysOnStart(): Boolean {
    if (vstate != VState.OFF) return vstate != VState.DISCONNECTING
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
suspend fun AppState.connect(quiet: Boolean = false, chained: Boolean = false, handshakeMs: Long = HANDSHAKE_MS) {
    if (!chained) wantTry = true
    if (!wantTry) return
    val a = account ?: return
    val link = a.configs.firstOrNull { it.protocol == proto && it.node == node }
    if (link == null) { error = "این پروتکل برای اشتراک شما فعال نیست."; return }
    error = null
    lastWhy = null
    val modeNow = mode
    // an ungated protocol never runs in gaming (every app would have internet there), nor a gaming-only one in anti-filter
    if (link.protocol !in (if (modeNow == KMode.GAME) GAME_GATED else FILTER_PROTOS)) { error = CONNECT_FAILED; errorDetail = MODE_MISMATCH; return }

    choosing = false
    vstate = VState.CONNECTING
    activeKey = link.node + "|" + link.protocol
    // UI state is read here, on Main; the IO block only sees these copies
    val excludedNow = excluded.toSet()
    val gamesNow = gameApps.toSet()
    val gated = modeNow == KMode.GAME && AppGate.supported && !LiveTest.noGate
    val dnsNow = dns
    val mtuNow = mtuFor(proto)
    try {
        val keep = withContext(Dispatchers.IO) {
            var cfg = applyMtu(fetchConfig(link), mtuNow)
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
            VpnEngine.up(ctx, DnsOptions.apply(cfg, dnsNow))
            // کاربر وسط بالا آمدن «قطع» زد: همین‌جا پایین بیاید، نه اینکه بعداً «متصل» دیده شود
            if (!wantTry) { VpnEngine.down(ctx); throw IllegalStateException("cancelled") }
            cfg
        }
        // تا وقتی واقعاً از داخل تونل جواب نیاید، «متصل» نشان داده نمی‌شود
        val ok = awaitHandshake(handshakeMs)
        if (!ok) throw IllegalStateException(HyEngine.service?.certFault() ?: NO_ANSWER)
        // کاربر وسط اتصال «قطع» زد
        if (!wantTry) throw IllegalStateException("cancelled")
        // «متصل» فقط وقتی تونل زنده درست همان تونل این حالت است: گیمینگ پشت دروازه، ضد فیلتر بی آن. وگرنه بسته می‌شود
        if (mode != modeNow || !tunnelFits()) throw IllegalStateException(MODE_MISMATCH)
        vstate = VState.ON
        wantOn = true
        // با DNS خود سرور ذخیره می‌شود؛ انتخاب کاربر هر بار هنگام وصل شدن رویش می‌آید ([connectLast])
        LastConfig.save(ctx, keep, "${flagEmoji(isoOfNode(link.node)) ?: "🌐"} ${configName(link.node, link.protocol)} · ${protoTitle(link.protocol)}", modeNow)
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
        lastWhy = e.message ?: e.javaClass.simpleName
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
        val left = (end - android.os.SystemClock.elapsedRealtime()).toInt()
        if (left > 0 && RealPing.quick(i++, minOf(left, RealPing.QUICK_MS)) != null) return@withContext true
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

/** سرور دیگری با همان پروتکل (کارت «سرور انتخابی»): اتصال زنده به آن منتقل می‌شود، وگرنه فقط انتخاب می‌ماند */
fun AppState.pickServer(id: String, p: String) {
    pickerOpen = false
    if (busy || (id == node && p == proto && vstate == VState.ON)) return
    lockPick(id, p)
    pickChanged()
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
                launchConnect { connectMode() }
            }
            cfg != null -> runExclusive { my -> wantTry = true; connectLast(cfg, my) }
        }
        KankiTileService.requestRefresh(ctx)
    }
}

/**
 * the last connected config as it was saved (Always-On, the tile without an account, or the account could not be read), with the DNS
 * chosen in the settings now. Like [connect], on means an answer came through the tunnel.
 */
private suspend fun AppState.connectLast(cfg: String, my: Int, quiet: Boolean = false) {
    error = null; errorDetail = null
    // a config of its own, not one of the account's: a pick left over from an attempt before is not what is connected
    activeKey = null
    // the saved config brings its own mode back: the screen never says one mode over the other's tunnel
    changeMode(LastConfig.mode(ctx))
    choosing = false
    vstate = VState.CONNECTING
    try {
        val dnsNow = dns
        withContext(Dispatchers.IO) { VpnEngine.up(ctx, DnsOptions.apply(cfg, dnsNow)) }
        if (stale(my)) throw kotlinx.coroutines.CancellationException("a newer attempt")
        if (!awaitHandshake(HANDSHAKE_MS)) throw IllegalStateException(HyEngine.service?.certFault() ?: NO_ANSWER)
        if (stale(my) || !wantTry) throw kotlinx.coroutines.CancellationException("cancelled")
        if (!tunnelFits()) throw IllegalStateException(MODE_MISMATCH)
        vstate = VState.ON
        wantOn = true
        startNotif()
        side("exit location") { measurePing(); locateExit() }
    } catch (e: Exception) {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { VpnEngine.down(ctx) }
        vstate = VState.OFF
        if (e is kotlinx.coroutines.CancellationException) throw e
        android.util.Log.w("KankiVPN", "last config: ${e.javaClass.simpleName}")
        if (!quiet) { error = connectError(e.message); errorDetail = "last: ${e.message ?: e.javaClass.simpleName}" }
    }
}

/** the tunnel that came up is not the one the chosen mode asks for (gaming's gate missing, or there without gaming) */
private const val MODE_MISMATCH = "the tunnel does not match the mode"
private const val NO_ANSWER = "no handshake: server did not answer (filtered or down)"

suspend fun AppState.disconnect() {
    activeKey = null
    wantOn = false
    wantTry = false
    withContext(Dispatchers.IO) { VpnEngine.down(ctx) }
    KankiNotif.hide(ctx)
    vstate = VState.OFF
    KankiTileService.requestRefresh(ctx)
    dropLive()
}
