package cafe.kankipro.vpn

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/*
 * تنها سرویس VPN برنامه (همه‌ی پروتکل‌ها، «همیشه روشن» و کاشی)
 * ------------------------------------------------------------
 *   Hysteria2 و Xray        هسته‌ی رسمی Xray-core (libxray.so، که در واقع برنامه‌ی xray است) یک پراکسی SOCKS5 محلی باز می‌کند و
 *                           hev-socks5-tunnel (tun2socks) ترافیک گوشی را از کارت VPN به آن می‌فرستد
 *   WireGuard و AmneziaWG   هسته‌ی libawg.so (پوشه‌ی awg-core) خود کارت VPN را می‌گیرد؛ در گیمینگ از پشت دروازه (AppGate)
 * آی‌پی سرور از مسیرهای VPN بیرون است تا ترافیک هسته دور خودش نچرخد. فایل‌های هسته هنگام ساخت در build.yml می‌آیند.
 */
class KankiHyService : VpnService() {
    companion object {
        const val START = "cafe.kankipro.vpn.HY_START"
        /** سوکتی که هسته‌ی WireGuard/AmneziaWG کارت VPN را از آن می‌گیرد، در پوشه‌ی filesDir ([coreFiles] جامانده‌اش را پاک می‌کند) */
        const val AWG_SOCK = "awg.sock"
        /**
         * MTU پیش‌فرض کارت شبکه برای tun2socks. بسته‌ی بزرگ‌تر از یک بسته‌ی اینترنت (۸۵۰۰ تا ۱.۵۷.۰) فقط روی خود گوشی جا می‌شد: UDP بازی و
         * QUIC که اندازه را از کارت می‌پرسند بسته‌ای می‌ساختند که در راه سرور تکه یا گم می‌شد.
         */
        const val TUN_MTU = 1400
        private const val HEAL_TRIES = 2
        /** مهلت پیدا کردن دوباره‌ی آدرس سرور روی شبکه‌ی تازه */
        private const val RELOOK_MS = 4_000L
        /** شبکه عوض شد: راهی که روی شبکه‌ی تازه زنده مانده در همین مهلت جواب می‌دهد؛ راه مرده تا آخر [RealPing.ALIVE_MS] هم نمی‌داد */
        internal const val HANDOVER_ALIVE_MS = 1_500L
        private const val HANDOVER_TRIES = 2
        /** نگاه به شمارنده‌های tun2socks تا معلوم شود فایلش را خوانده: هر ۲۰۰ میلی‌ثانیه، حداکثر یک دقیقه */
        private const val HEV_LOOK_MS = 200L
        private const val HEV_LOOKS = 300
        /** مهلت باز شدن پراکسی محلی Xray و آماده شدن هسته‌ی WireGuard */
        private const val PROXY_WAIT_MS = 10_000L
        private const val AWG_WAIT_MS = 15_000L

        /** the running service (for protect() of probe sockets); null when no VPN of ours runs */
        @Volatile private var running: java.lang.ref.WeakReference<KankiHyService>? = null

        /** a socket of the app that must not go into our own VPN (pings of the servers): protected while it runs */
        fun protectSocket(s: java.net.DatagramSocket): Boolean = running?.get()?.protect(s) ?: false
        /** the same for a TCP socket that is not connected yet */
        fun protectSocket(s: Socket): Boolean = running?.get()?.let { vpn ->
            // a small request goes out at once; and protect() needs the descriptor that a fresh Socket gets only with its first option
            s.tcpNoDelay = true
            vpn.protect(s)
        } ?: false
        /** our VPN has a tun up: an unprotected socket would go through it */
        fun tunUp(): Boolean = running?.get()?.tun != null

        /** MTU کارت tun2socks: خط MTU خود کانفیگ در بازه‌ی [MTU_RANGE]، وگرنه [TUN_MTU] */
        internal fun tunMtu(lines: List<String>): Int = value(lines, "MTU")?.toIntOrNull()?.coerceIn(MTU_RANGE) ?: TUN_MTU

        /** مقدار اولین خط «کلید = مقدار» */
        private fun value(lines: List<String>, key: String): String? =
            lines.firstOrNull { it.startsWith(key, ignoreCase = true) && it.contains("=") }?.substringAfter("=")?.trim()
    }

    override fun onCreate() {
        super.onCreate()
        running = java.lang.ref.WeakReference(this)
    }

    @Volatile private var tun: ParcelFileDescriptor? = null
    /** هسته‌ی زنده‌ی همین اتصال (فرزند همین پروسه) */
    @Volatile private var proc: Process? = null
    /** اجرای دوباره‌ی هسته‌ی همین اتصال با همان کارت VPN ([heal]) */
    @Volatile private var relaunch: (() -> Unit)? = null
    /** سرورهای همین اتصال با آی‌پی‌هایی که مسیرهای کارت VPN فعلی بیرون گذاشته‌اند: یکی، یا دو تا برای XHTTP با راه برگشت جدا */
    @Volatile private var servers: List<TunServer> = emptyList()
    /** همین اتصال برای آی‌پی دیگر سرورها (به ترتیب [servers]): هسته، کارت VPN و مسیرهای تازه ([renew]) */
    @Volatile private var rebuild: ((List<InetAddress>) -> Unit)? = null
    /** شبکه‌ی واقعی زیر VPN */
    private var under: UnderlyingNet? = null
    /** همان شبکه: از شروع اتصال ([start])، بعد هر چه [under] بگوید */
    @Volatile private var lastNet: android.net.Network? = null
    /** هسته‌ی Xray همین اتصال سوکت‌هایش را از این راه از VPN بیرون می‌برد */
    private var protector: ProtectSocket? = null
    /** کارهای پس‌زمینه‌ی این سرویس؛ با onDestroy تمام می‌شوند */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var healJob: Job? = null
    private val healLock = ReentrantLock()
    /** هسته‌ای که خودش می‌میرد چند بار بی‌صدا از نو اجرا می‌شود (برای هر اتصال از نو) */
    private val restarts = RestartBudget()
    /**
     * شماره‌ی تلاش فعلی برای اتصال. با هر شروع تازه و هر shutdown یکی زیاد می‌شود؛
     * پس تلاشی که شماره‌اش عوض شده یعنی لغو شده (کاربر قطع کرد، زمان تمام شد یا تلاش تازه‌تری شروع شد)
     * و دیگر نباید VPN را بالا بیاورد.
     */
    @Volatile private var gen = 0
    private val log = StringBuilder()

    private fun cancelled(my: Int) = gen != my

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // started with startForegroundService (the app, Always-On, the tile): foreground at once, before any work
        goForeground()
        if (intent?.action == START) {
            val my = synchronized(this) { ++gen }
            val text = HyEngine.pending
            // the attempt was taken back (down) before the service got here: nothing stays, the notification neither
            if (text == null) { shutdown(); return START_NOT_STICKY }
            HyEngine.crashed = false
            HyEngine.service = this
            restarts.reset()
            Thread({ doStart(text, my) }, "kanki-vpn").start()
        } else if (intent?.action == VpnService.SERVICE_INTERFACE) {
            // اندروید خودش («همیشه‌روشن») این سرویس را بالا آورده؛ تا وصل شدن همین سرویس جلو می‌ماند (قطع کاربر هم آن را می‌بندد)
            if (HyEngine.service == null) HyEngine.service = this
            if (!AppState.from(this).alwaysOnStart()) shutdown()
        } else {
            // nothing to start: never a foreground service without a connection
            shutdownIfIdle()
        }
        return START_NOT_STICKY
    }

    private fun shutdownIfIdle() = synchronized(this) { if (tun == null && proc == null && HyEngine.service !== this) leave() }

    /**
     * the end of the service's work. Always-On binds the service, and stopSelf() alone never ends a bound one: the foreground notice
     * is taken away first, so «connecting…» never stays without a connection.
     */
    private fun leave() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            .onFailure { android.util.Log.w("KankiVPN", "foreground: ${it.javaClass.simpleName}") }
        stopSelf()
    }

    private fun goForeground() {
        val n = KankiNotif.build(this, LastConfig.title(this), tr("در حال اتصال…"))
        if (Build.VERSION.SDK_INT >= 34) startForeground(KankiNotif.ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(KankiNotif.ID, n)
    }

    private fun doStart(text: String, my: Int) {
        try {
            start(text, my)
        } catch (t: Throwable) {
            // تلاش لغو‌شده را کسی که لغوش کرده (shutdown) جمع کرده؛ خطا گزارش نمی‌شود. وگرنه اول همین تلاش جمع می‌شود و بعد
            // FAILED، همه زیر یک قفل: شکست دیرهنگام یک تلاش هرگز اتصال تلاش تازه‌تر را نمی‌بندد
            synchronized(this) {
                if (cancelled(my)) return
                HyEngine.lastError = t.message ?: t.javaClass.simpleName
                shutdownIf(my)
                HyEngine.state = HyEngine.FAILED
            }
        }
    }

    /** shutdown only while attempt [my] is still the current one (a newer attempt is never torn down by an older one) */
    private fun shutdownIf(my: Int) = synchronized(this) {
        if (cancelled(my)) return@synchronized
        shutdown()
    }

    /**
     * core [p] of attempt [my] exited on its own (a newer attempt, or a core replaced by [swapCore], is left alone): a new core is
     * started behind the same VPN card, so nothing leaves the phone unprotected meanwhile. A core that keeps dying ([restarts]) ends
     * the connection and is reported.
     */
    private fun coreExited(my: Int, p: Process, why: String) = synchronized(this) {
        if (cancelled(my) || proc !== p || HyEngine.state != HyEngine.UP) return@synchronized
        android.util.Log.w("KankiVPN", "the core exited")
        if (relaunch == null || !restarts.allow(android.os.SystemClock.elapsedRealtime())) {
            crash(my, why)
            return@synchronized
        }
        healJob?.cancel()
        healJob = scope.launch { heal(my) { !isActive } }
    }

    private fun crash(my: Int, why: String) = synchronized(this) {
        if (cancelled(my)) return@synchronized
        HyEngine.crashed = true
        HyEngine.lastError = why
        shutdownIf(my)
        HyEngine.state = HyEngine.IDLE
    }

    // ---------------------------------------------------------------- عوض شدن شبکه و زنده نگه داشتن تونل

    /**
     * کارت VPN بالاست: از این پس شبکه‌ی واقعی زیر آن به اندروید گفته می‌شود (حجم‌شمار و «بدون اینترنت» درست)، و وقتی وای‌فای و
     * دیتا جابه‌جا شدند، سلامت تونل همان لحظه بررسی می‌شود. کارت VPN در این مدت هرگز بسته نمی‌شود.
     */
    private fun followNetwork(my: Int) = synchronized(this) {
        if (cancelled(my)) return@synchronized
        // a card rebuilt for a new address of the server ([renew]): the same network watch goes on
        if (under != null) return@synchronized
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return@synchronized
        try {
            under = UnderlyingNet(cm, lastNet) { net -> onNetwork(net, my) }.also { it.start() }
        } catch (e: RuntimeException) {
            // the system refused one more callback: the tunnel works, only the check on a network change is missing
            android.util.Log.w("KankiVPN", "network callback: ${e.javaClass.simpleName}")
        }
    }

    private fun onNetwork(net: android.net.Network?, my: Int) {
        synchronized(this) {
            if (cancelled(my)) return
            setUnderlyingNetworks(net?.let { arrayOf(it) })
            val prev = lastNet
            if (net == null) return
            lastNet = net
            if (prev == null || prev == net) return
            healJob?.cancel()
            // a newer network (or a dead core) takes this check's place: it lets go of the lock at once, its answer is about a network that is gone
            healJob = scope.launch { heal(my, networkChanged = true) { !isActive } }
        }
    }

    /**
     * تونل جواب می‌دهد؟ اگر نه، هسته از نو اجرا می‌شود ([renew]، حداکثر [HEAL_TRIES] بار). true یعنی تونل جواب داد.
     * WireGuard/AmneziaWG و TCP معمولاً خودشان روی شبکه‌ی تازه ادامه می‌دهند و همان بررسی اول کافی است.
     *
     * [networkChanged]: وای‌فای و دیتا جابه‌جا شدند. اول آدرس سرور روی شبکه‌ی تازه پرسیده می‌شود: اگر عوض شده، راه قبلی قطعاً مرده و بی
     * سنجش ساخته می‌شود؛ وگرنه سنجش اول کوتاه است ([HANDOVER_ALIVE_MS])، چون سوکت جامانده روی شبکه‌ی قبلی هیچ‌وقت جواب نمی‌دهد. پس از
     * اجرای دوباره مهلت همان مهلت کامل است، تا اینترنت کند هم برسد.
     * [stop]: این بررسی دیگر لازم نیست (شبکه باز عوض شد)؛ بررسی تازه پشت آن نمی‌ماند.
     */
    fun heal(my: Int = gen, networkChanged: Boolean = false, stop: () -> Boolean = { false }): Boolean = healLock.withLock {
        // only a connection that is up: an attempt still starting has its own waits
        fun over() = cancelled(my) || HyEngine.state != HyEngine.UP || stop()
        if (over()) return false
        repeat(HEAL_TRIES) { n ->
            val handover = networkChanged && n == 0
            val seen = if (handover) newAddresses() else null
            val answers = when {
                seen != null -> false
                handover -> alive(HANDOVER_ALIVE_MS, HANDOVER_TRIES, ::over)
                else -> alive(stop = ::over)
            }
            if (answers) return true
            // on a handover the name was asked a moment ago: its answer (another address, or none) holds
            if (over() || !renew(my, if (handover) seen else newAddresses())) return false
        }
        alive(stop = ::over)
    }

    /** هسته‌ای که مرده جوابی ندارد: بی صبر برای مهلت سنجش همان لحظه از نو اجرا می‌شود */
    private fun alive(limitMs: Long = RealPing.ALIVE_MS, tries: Int = RealPing.ALIVE_TRIES, stop: () -> Boolean): Boolean =
        RealPing.alive(limitMs, tries) { stop() || proc?.isAlive != true }

    /**
     * هسته‌ی قبلی کامل می‌رود و هسته‌ی تازه جایش می‌نشیند. [moved]: آنچه [newAddresses] همین حالا روی شبکه‌ی فعلی گوشی دید:
     *   null (همان آی‌پی)  کارت VPN و tun2socks دست نمی‌خورند
     *   آی‌پی دیگر        کارت تازه با مسیرهای تازه (وگرنه بسته‌های هسته به آی‌پی تازه دور خود VPN می‌چرخید). کارت قبلی تا نشستن
     *                    کارت تازه می‌ماند، پس در هیچ حالت ترافیکی بیرون نمی‌رود.
     */
    private fun renew(my: Int, moved: List<InetAddress>?): Boolean {
        val again = rebuild
        val start = if (moved != null && again != null) ({ again(moved) }) else relaunch ?: return false
        val old = synchronized(this) {
            if (cancelled(my)) return false
            proc.also { proc = null }
        }
        if (old != null) Cores.stop(old)
        return try {
            start()
            true
        } catch (e: Exception) {
            android.util.Log.w("KankiVPN", "core restart: ${e.javaClass.simpleName}")
            crash(my, e.message ?: e.javaClass.simpleName)
            false
        }
    }

    /** آی‌پی تازه‌ی سرورها روی شبکه‌ی فعلی گوشی؛ null یعنی همان قبلی ([movedServers]) */
    private fun newAddresses(): List<InetAddress>? {
        val used = servers
        if (used.all { isIpLiteral(it.host) }) return null
        val net = lastNet ?: UnderlyingNet.current(this) ?: return null
        return movedServers(used) { host -> Lookup.tunnel(host, RELOOK_MS) { net.getAllByName(it) } }
    }

    private fun keepLog(line: String) = synchronized(log) {
        log.append(line).append('\n')
        if (log.length > 6000) log.delete(0, log.length - 4000)
    }

    private fun start(text: String, my: Int) {
        // the network this attempt begins on: one that changes while the core starts is a handover, not the first network seen
        synchronized(this) { if (!cancelled(my)) lastNet = UnderlyingNet.current(this) }
        // the log of the attempt before never shows up in this attempt's error
        synchronized(log) { log.setLength(0) }
        val lines = text.lines().map { it.trim() }
        if (HyEngine.isWg(text)) return startAwg(text, my)
        startProxy(value(lines, "URI") ?: error("the config has no link"), lines, my)
    }

    private fun appList(lines: List<String>, key: String): List<String> =
        value(lines, key).orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /** برنامه‌هایی که کاربر از VPN بیرون گذاشته */
    private fun excludedApps(lines: List<String>) = appList(lines, "ExcludedApplications")

    private fun exclude(b: Builder, pkgs: List<String>) = pkgs.forEach { pkg ->
        // برنامه‌ای که کاربر بعد از انتخاب پاک کرده: بقیه‌ی فهرست سر جایش می‌ماند
        try { b.addDisallowedApplication(pkg) } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
            android.util.Log.i("KankiVPN", "excluded app is not installed" + if (BuildConfig.DEBUG) ": $pkg" else "")
        }
    }

    /** «فقط بازی» گیمینگ: برنامه‌هایی که اینترنت دارند؛ null یعنی این حالت خاموش است یا اندروید ۹ و قدیمی‌تر */
    private fun gameOnly(lines: List<String>): List<String>? =
        appList(lines, "GameOnly").takeIf { it.isNotEmpty() && AppGate.supported }

    /**
     * دروازه‌ی گیمینگ (۱.۴۵): فقط بازی‌ها، سرویس‌های گوگل که ورود بازی به آن‌هاست (gms، gsf) و DNS سیستم؛ پلی‌استور، کروم و
     * هر برنامه‌ی دیگر بسته‌اند و TCP آن‌ها RST و UDP آن‌ها «پورت در دسترس نیست» می‌گیرد (تا فوری بفهمند و دوباره نفرستند).
     */
    private fun gameGate(fd: ParcelFileDescriptor, apps: List<String>): AppGate =
        AppGate(this, fd, AppGate.uidsOf(this, GameApps.gatePackages(apps)) + android.os.Process.myUid(), tunDns)

    /** کارت VPN، مشترک همه‌ی پروتکل‌ها: مسیرها (بی آی‌پی سرورها) و DNS، فقط IPv4 (کارت آدرس IPv6 ندارد و چنین DNSی هیچ جوابی نمی‌گیرد) */
    internal fun card(session: String, mtu: Int, ips: List<InetAddress>, dns: List<String>): Builder {
        val b = Builder().setSession(session).setMtu(mtu)
        serverRoutes(b, ips)
        // کارت هیچ‌وقت بی DNS نمی‌ماند: وگرنه اندروید نام‌ها را بیرون از تونل می‌پرسید
        tunDns = dns.filter { ':' !in it && taken(b, it) }.ifEmpty { DnsOptions.FALLBACK.onEach { b.addDnsServer(it) } }
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        lastNet?.let { b.setUnderlyingNetworks(arrayOf(it)) }
        return b
    }

    /** اندروید این سرور DNS را پذیرفت (نشانی خود گوشی و 0.0.0.0 را نمی‌پذیرد) */
    private fun taken(b: Builder, dns: String): Boolean = try {
        b.addDnsServer(dns)
        true
    } catch (e: IllegalArgumentException) {
        android.util.Log.w("KankiVPN", "a dns server of the config was refused: ${e.javaClass.simpleName}")
        false
    }

    /**
     * [b] بالا می‌آید و کارت VPN این اتصال می‌شود. اگر کارتی از پیش هست ([renew])، اندروید کارت تازه را همان لحظه جایش می‌گذارد و بعد
     * قبلی با هر چه از آن می‌خواند بسته می‌شود. زیر قفل: پس از لغو یا قطع، VPN هرگز بی‌صدا بالا نمی‌آید.
     */
    private fun takeCard(b: Builder, of: List<TunServer>, my: Int): ParcelFileDescriptor {
        if (cancelled(my)) error("cancelled")
        val fd = b.establish() ?: error("VPN permission is missing")
        if (tun != null) dropCard()
        tun = fd
        servers = of
        return fd
    }

    /** کارت VPN و هر چه از آن می‌خواند: tun2socks (با فایلش) و دروازه‌ی گیمینگ */
    private fun dropCard() {
        if (TProxyService.loaded) runCatching { TProxyService.TProxyStopService() }.onFailure { android.util.Log.w("KankiVPN", "tun2socks stop: ${it.javaClass.simpleName}") }
        hevRead?.cancel()
        hevRead = null
        HevConfig.clear(this)
        gate?.stop()
        gate = null
        runCatching { tun?.close() }.onFailure { android.util.Log.w("KankiVPN", "card close: ${it.javaClass.simpleName}") }
        tun = null
    }

    /** کارت VPN و tun2socks به پراکسی SOCKS محلی هسته (Hysteria2 و Xray)؛ excluded: برنامه‌هایی که از VPN رد نمی‌شوند */
    private fun tunUp(session: String, of: List<TunServer>, socks: LocalSocks, mtu: Int, dns: List<String>, excluded: List<String>, my: Int) {
        val b = card(session, mtu, of.map { it.ip }, dns).addAddress("198.18.0.1", 32)
        exclude(b, excluded)
        synchronized(this) {
            // tun2socks counts from zero again: what the card before it carried stays in the total
            val before = HyEngine.stats()
            val fd = takeCard(b, of, my)
            if (before != null) {
                HyEngine.coreRx = before.first
                HyEngine.coreTx = before.second
            }
            val f = HevConfig.write(this, mtu, socks)
            if (!TProxyService.TProxyStartService(f.path, fd.fd)) error("tun2socks did not start")
            hevRead = dropWhenRead(f)
            HyEngine.socks = socks
            HyEngine.gated = false
            HyEngine.state = HyEngine.UP
        }
        followNetwork(my)
    }

    /**
     * tun2socks فایلش را روی رشته‌ی خودش می‌خواند و می‌بندد و فقط بعد از آن بسته‌ها را می‌شمارد: اولین بسته‌ی شمرده‌شده یعنی فایل دیگر
     * لازم نیست. اگر هیچ بسته‌ای نیامد، با پایین آمدن تونل پاک می‌شود.
     */
    private fun dropWhenRead(f: File): Job = scope.launch {
        repeat(HEV_LOOKS) {
            delay(HEV_LOOK_MS)
            if (TProxyService.TProxyGetStats().any { it > 0 }) { HevConfig.remove(f); return@launch }
        }
    }

    private var hevRead: Job? = null
    @Volatile private var gate: AppGate? = null

    /** سرورهای DNS آخرین کارت شبکه‌ی ساخته‌شده (دروازه فقط DNS به همین‌ها را بی‌پرسش رد می‌کند) */
    @Volatile private var tunDns: List<String> = emptyList()

    /**
     * هسته را اجرا می‌کند؛ تنظیمش ([input]، با رمز و کلید کاربر) فقط از راه stdin می‌رود و هیچ‌وقت روی گوشی نوشته نمی‌شود. پیش از آن
     * هسته‌ی قبلی کامل رفته است. اگر بعداً خودش مرد، تونل بسته و گزارش می‌شود.
     */
    private fun startCore(cmd: List<String>, tag: String, input: String, my: Int, protect: String? = null, onLine: (String) -> Unit): Process {
        val pb = Cores.command(this, cmd, protect)
        Cores.sweepOrphans()
        Cores.awaitGone()
        val p = synchronized(this) {
            if (cancelled(my)) error("$tag: cancelled")
            pb.start().also { proc = it }
        }
        Thread({
            runCatching { p.inputStream.bufferedReader().forEachLine(onLine) }
                .onFailure { keepLog("$tag output: ${it.javaClass.simpleName}") }
        }, "kanki-$tag-log").start()
        Thread({
            awaitExit(p)
            coreExited(my, p, "$tag core exited. " + lastLog())
        }, "kanki-$tag-mon").start()
        try {
            p.outputStream.use { it.write(input.toByteArray()) }
        } catch (e: java.io.IOException) {
            // the core is already gone: its own last words are the error
            p.waitFor(Cores.GRACE_MS, TimeUnit.MILLISECONDS)
            error("$tag: the core did not read its settings. " + lastLog())
        }
        return p
    }

    /** صبر تا پراکسی SOCKS محلی هسته باز شود */
    private fun awaitProxy(p: Process, auth: SocksAuth, socksPort: Int, my: Int) {
        val end = System.nanoTime() + PROXY_WAIT_MS * 1_000_000L
        while (System.nanoTime() < end) {
            if (cancelled(my)) error("xray: cancelled")
            if (!p.isAlive) error("xray: the core exited. " + lastLog())
            try {
                Socket().use { s -> s.connect(InetSocketAddress(auth.host, socksPort), 300) }
                return
            } catch (e: java.io.IOException) {
                Thread.sleep(100)   // the port is not open yet
            }
        }
        error("xray: the core did not start. " + lastLog())
    }

    /** آی‌پی سرور، همین‌جا و پیش از بالا آمدن VPN؛ هر پرسش با مهلت ([Lookup.server])، پس DNS گیرکرده اتصال را نگه نمی‌دارد */
    private fun resolve(host: String, my: Int): InetAddress =
        Lookup.server(host, cancelled = { cancelled(my) }) ?: error(if (cancelled(my)) "cancelled" else "the server address was not found")

    /**
     * [ProtectSocket] همین اتصال، تا [shutdown]. گوشی‌ای که آن را باز نکند باز هم وصل می‌شود: آدرس خود سرور از مسیرهای کارت بیرون است، فقط
     * نامی که خود هسته بپرسد (فهرست ECH) مثل پیش از ۱.۵۷.۱۰ از داخل VPN می‌رود.
     */
    private fun openProtector(my: Int): String? = synchronized(this) {
        if (cancelled(my)) error("cancelled")
        try {
            (protector ?: ProtectSocket.open(filesDir) { fd -> protect(fd) }.also { protector = it }).path
        } catch (e: java.io.IOException) {
            android.util.Log.w("KankiVPN", "protect socket: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Hysteria2 و Xray: هر دو با هسته‌ی Xray (libxray.so)، یک پراکسی SOCKS محلی و tun2socks */
    private fun startProxy(link: String, lines: List<String>, my: Int) {
        val dns = DnsOptions.of(lines)
        val mtu = tunMtu(lines)
        if (!TProxyService.loaded) error("xray: tun2socks library is missing in this build")
        val bin = File(applicationInfo.nativeLibraryDir, "libxray.so")
        if (!bin.exists()) error("xray: core is missing in this build")

        XrayCfg.outbound(link)   // a link the core could never use is said now, not after the DNS and a start of the core
        val hosts = XrayCfg.hosts(link)
        val name = if (HyUri.isLink(link)) "Kanki · Hysteria2" else "Kanki · Xray"
        val excluded = excludedApps(lines)
        val protect = openProtector(my)
        HyEngine.coreRx = 0
        HyEngine.coreTx = 0
        val open = { ips: List<InetAddress> ->
            val of = hosts.zip(ips) { host, ip -> TunServer(host, ip) }
            val auth = SocksAuth.random()
            val socks = LocalSocks(auth, auth.freePort())
            val dial = of.map { it.ip.hostAddress ?: it.host }
            val cfg = XrayCfg.config(link, dial[0], socks.port, auth, dial.getOrNull(1))
            val launch = {
                val p = startCore(listOf(bin.path, "run", "-c", "stdin:"), "xray", cfg, my, protect) { if (XrayCfg.notable(it)) keepLog(it) }
                awaitProxy(p, auth, socks.port, my)
            }
            launch()
            relaunch = launch
            tunUp(name, of, socks, mtu, dns, excluded, my)
        }
        rebuild = open
        open(hosts.map { resolve(it, my) })
    }

    // ---------------------------------------------------------------- WireGuard / AmneziaWG

    /**
     * WireGuard یا AmneziaWG: کارت VPN همین سرویس و هسته‌ی libawg.so (awg-core، همان amneziawg-go). در گیمینگ (خط GameOnly) دروازه
     * جلوی کارت می‌نشیند (فقط بازی‌های انتخابی، سرویس‌های گوگل و DNS). تنظیم دستگاه (UAPI) را [WgConf] از کانفیگ می‌سازد و از
     * stdin به هسته می‌رسد. آدرس سرور بیرون از مسیرهای VPN است تا سوکت هسته دور خودش نچرخد.
     */
    private fun startAwg(text: String, my: Int) {
        val lines = text.lines().map { it.trim() }
        val games = gameOnly(lines)
        val bin = File(applicationInfo.nativeLibraryDir, "libawg.so")
        if (!bin.exists()) error("wireguard: the core is missing in this build")
        val cfg = WgConf.parse(text)
        val mtu = (cfg.mtu ?: MTU_RANGE.first).coerceIn(MTU_RANGE)
        val sock = File(filesDir, AWG_SOCK)
        HyEngine.coreRx = 0
        HyEngine.coreTx = 0
        val open = { ips: List<InetAddress> ->
            val ip = ips.single()
            val uapi = cfg.uapi(ip)
            // the core prints READY once it has the VPN card; an exit before that ends the wait with its own words
            val launch = { card: ParcelFileDescriptor ->
                val ready = CountDownLatch(1)
                val base = HyEngine.coreRx to HyEngine.coreTx
                val p = startCore(listOf(bin.path, "client", "--sock", sock.path, "--mtu", mtu.toString()), "wireguard", uapi, my) { awgLine(it, base, ready) }
                sendTun(sock, card, p, my)
                awaitReady(p, ready, my)
            }
            val b = card("Kanki · WireGuard", mtu, ips, cfg.dns)
            if (games == null) exclude(b, excludedApps(lines))
            // دروازه فقط IPv4 را می‌شناسد: IPv6 بی آدرس (برنامه‌ها فوری IPv4 می‌گیرند)، مسیر ::/0 در serverRoutes تا بیرون نرود
            cfg.addresses.filter { it.ip is Inet4Address }.forEach { a -> b.addAddress(a.ip, a.len) }
            val card = synchronized(this) { gated(takeCard(b, listOf(TunServer(cfg.host, ip)), my), games) }
            launch(card)
            relaunch = { launch(card) }
        }
        rebuild = open
        open(listOf(resolve(cfg.host, my)))
        synchronized(this) {
            if (cancelled(my)) error("wireguard: cancelled")
            HyEngine.awg = true
            HyEngine.gated = gate != null
            HyEngine.state = HyEngine.UP
        }
        followNetwork(my)
    }

    /** یک خط خروجی هسته: READY، گزارش مصرف (base: مصرف هسته‌ی پیش از اجرای دوباره) یا گزارش خطا */
    private fun awgLine(line: String, base: Pair<Long, Long>, ready: CountDownLatch) {
        when {
            line == "READY" -> ready.countDown()
            line == "WAIT" -> {}
            line.startsWith("STAT ") -> try {
                val o = org.json.JSONObject(line.removePrefix("STAT "))
                HyEngine.coreRx = base.first + o.optLong("rx")
                HyEngine.coreTx = base.second + o.optLong("tx")
            } catch (e: org.json.JSONException) {
                keepLog("bad report from the core")
            }
            else -> {
                // the core's own words can name a peer or an address: in a release they stay in this app's memory
                if (BuildConfig.DEBUG) android.util.Log.i("KankiAwg", line.take(200))
                keepLog(line)
            }
        }
    }

    private fun awaitReady(p: Process, ready: CountDownLatch, my: Int) {
        val end = System.nanoTime() + AWG_WAIT_MS * 1_000_000L
        while (!ready.await(100, TimeUnit.MILLISECONDS)) {
            if (cancelled(my)) error("wireguard: cancelled")
            if (!p.isAlive || System.nanoTime() > end) error("wireguard: the core did not start. " + lastLog())
        }
    }

    /** «فقط بازی»: دروازه‌ی تازه روی کارت fd و سر دیگرش برای هسته؛ وگرنه خود کارت (زیر قفل) */
    private fun gated(fd: ParcelFileDescriptor, games: List<String>?): ParcelFileDescriptor =
        if (games == null) fd else gameGate(fd, games).also { gate = it; it.start() }.inner

    /** کارت VPN را از راه سوکت یونیکس (SCM_RIGHTS) به هسته می‌دهد؛ هسته سوکت را کمی بعد از شروع باز می‌کند */
    private fun sendTun(sock: File, fd: ParcelFileDescriptor, p: Process, my: Int) {
        val end = System.nanoTime() + 5_000 * 1_000_000L
        var last: Exception? = null
        while (System.nanoTime() < end && !cancelled(my)) {
            // the core already exited: no one will ever take the VPN, its own words are the error
            if (!p.isAlive) error("wireguard: the core exited. " + lastLog())
            try {
                android.net.LocalSocket().use { s ->
                    s.connect(android.net.LocalSocketAddress(sock.path, android.net.LocalSocketAddress.Namespace.FILESYSTEM))
                    s.setFileDescriptorsForSend(arrayOf(fd.fileDescriptor))
                    s.outputStream.write(1)
                    s.outputStream.flush()
                }
                return
            } catch (e: Exception) {
                last = e   // the core has not opened its socket yet
                Thread.sleep(100)
            }
        }
        error("core did not take the VPN (${last?.message ?: "cancelled"})")
    }

    /** waits for the core to exit; an interrupted wait kills it (no orphan core) */
    private fun awaitExit(p: Process) {
        try {
            p.waitFor()
        } catch (e: InterruptedException) {
            p.destroyForcibly()
            Thread.currentThread().interrupt()
        }
    }

    /** what the core said about the server's certificate, if that is why nothing answers */
    fun certFault(): String? = synchronized(log) { log.lines().lastOrNull { CERT_FAULT.containsMatchIn(it) }?.trim()?.takeLast(300) }

    private fun lastLog(): String = synchronized(log) {
        log.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(3).joinToString(" | ").takeLast(400)
    }

    /**
     * همه‌ی IPv4 و IPv6 داخل تونل، به‌جز آی‌پی خود سرورها ([vpnRoutes]). گوشی‌ای که مسیر IPv6 نمی‌پذیرد IPv6 هم ندارد: اتصال IPv4 به آن نمی‌افتد.
     */
    private fun serverRoutes(b: Builder, ips: List<InetAddress>) {
        val (v6, v4) = vpnRoutes(ips).partition { (net, _) -> ':' in net }
        v4.forEach { (net, len) -> b.addRoute(net, len) }
        v6.forEach { (net, len) -> runCatching { b.addRoute(net, len) }.onFailure { android.util.Log.w("KankiVPN", "an ipv6 route was refused: ${it.javaClass.simpleName}") } }
    }

    @Synchronized
    fun shutdown() {
        gen++   // هر تلاش در حال اجرا لغو می‌شود
        HyEngine.awg = false
        HyEngine.gated = false
        HyEngine.socks = null
        relaunch = null
        rebuild = null
        servers = emptyList()
        healJob?.cancel()
        healJob = null
        lastNet = null
        runCatching { under?.stop() }.onFailure { android.util.Log.w("KankiVPN", "network callback: ${it.javaClass.simpleName}") }
        under = null
        dropCard()
        proc?.let { Cores.stop(it) }
        proc = null
        protector?.close()
        protector = null
        if (HyEngine.service === this) HyEngine.service = null
        leave()
    }

    override fun onRevoke() {
        shutdown()
        HyEngine.state = HyEngine.IDLE
    }

    override fun onDestroy() {
        if (running?.get() === this) running = null
        shutdown()
        scope.cancel()
        super.onDestroy()
    }
}
