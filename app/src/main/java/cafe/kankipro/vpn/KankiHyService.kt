package cafe.kankipro.vpn

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
        /** MTU پیش‌فرض کارت شبکه برای tun2socks (فقط داخل گوشی است؛ بزرگ‌تر یعنی بسته‌ی کمتر و سرعت بیشتر) */
        const val TUN_MTU = 8500
        private const val HEV_FILE = "hev.yaml"
        private const val HEAL_TRIES = 2
        /** مهلت باز شدن پراکسی محلی Xray و آماده شدن هسته‌ی WireGuard */
        private const val PROXY_WAIT_MS = 10_000L
        private const val AWG_WAIT_MS = 15_000L

        /** the running service (for protect() of probe sockets); null when no VPN of ours runs */
        @Volatile private var running: java.lang.ref.WeakReference<KankiHyService>? = null

        /** a socket of the app that must not go into our own VPN (pings of the servers): protected while it runs */
        fun protectSocket(s: java.net.DatagramSocket): Boolean = running?.get()?.protect(s) ?: false
        fun protectSocket(s: java.net.Socket): Boolean = running?.get()?.protect(s) ?: false
        /** our VPN has a tun up: an unprotected socket would go through it */
        fun tunUp(): Boolean = running?.get()?.tun != null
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
    /** شبکه‌ی واقعی زیر VPN */
    private var under: UnderlyingNet? = null
    @Volatile private var lastNet: android.net.Network? = null
    /** کارهای پس‌زمینه‌ی این سرویس؛ با onDestroy تمام می‌شوند */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var healJob: Job? = null
    private val healLock = ReentrantLock()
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
            if (text == null) { runCatching { stopSelf() }; return START_NOT_STICKY }
            HyEngine.crashed = false
            HyEngine.service = this
            Thread({ doStart(text, my) }, "kanki-vpn").start()
        } else if (intent?.action == VpnService.SERVICE_INTERFACE) {
            // اندروید خودش («همیشه‌روشن») این سرویس را بالا آورده
            AlwaysOn.start(this)
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val n = KankiNotif.build(this, LastConfig.title(this), tr("در حال اتصال…"))
        if (Build.VERSION.SDK_INT >= 34) startForeground(KankiNotif.ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(KankiNotif.ID, n)
    }

    private fun doStart(text: String?, my: Int) {
        try {
            start(text ?: error("no config"), my)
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
     * core [p] of attempt [my] exited on its own: if it still is the live connection's core, the tunnel is torn down and reported,
     * atomically (a newer attempt, or a core replaced by [swapCore], is left alone)
     */
    private fun coreExited(my: Int, p: Process, why: String) = synchronized(this) {
        if (cancelled(my) || proc !== p || HyEngine.state != HyEngine.UP) return@synchronized
        crash(my, why)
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
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return@synchronized
        try {
            under = UnderlyingNet(cm) { net -> onNetwork(net, my) }.also { it.start() }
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
            healJob = scope.launch { heal() }
        }
    }

    /**
     * تونل جواب می‌دهد؟ اگر نه، هسته با همان کارت VPN از نو اجرا می‌شود (حداکثر [HEAL_TRIES] بار). true یعنی تونل جواب داد.
     * WireGuard/AmneziaWG و TCP معمولاً خودشان روی شبکه‌ی تازه ادامه می‌دهند و همان بررسی اول کافی است.
     */
    fun heal(): Boolean = healLock.withLock {
        val my = gen
        repeat(HEAL_TRIES) {
            if (alive(my)) return true
            if (cancelled(my) || !swapCore(my)) return false
        }
        alive(my)
    }

    private fun alive(my: Int): Boolean =
        !cancelled(my) && HyEngine.state == HyEngine.UP && (RealPing.quick(0) != null || RealPing.quick(1) != null)

    /** هسته‌ی قبلی کامل می‌رود و هسته‌ی تازه جایش می‌نشیند؛ کارت VPN و tun2socks دست نمی‌خورند، پس ترافیک بیرون نمی‌رود */
    private fun swapCore(my: Int): Boolean {
        val start = relaunch ?: return false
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

    private fun keepLog(line: String) = synchronized(log) {
        log.append(line).append('\n')
        if (log.length > 6000) log.delete(0, log.length - 4000)
    }

    private fun start(text: String, my: Int) {
        // the log of the attempt before never shows up in this attempt's error
        synchronized(log) { log.setLength(0) }
        val lines = text.lines().map { it.trim() }
        fun v(k: String) = lines.firstOrNull { it.startsWith(k, ignoreCase = true) && it.contains("=") }?.substringAfter("=")?.trim()
        if (HyEngine.isWg(text)) return startAwg(text, my)
        startProxy(v("URI") ?: error("the config has no link"), lines, my)
    }

    /** «بقیه‌ی برنامه‌ها اینترنت نداشته باشند» (فقط با IncludedApplications معنا دارد) */
    private fun blockOthers(lines: List<String>): Boolean =
        lines.any { it.startsWith("BlockOthers", ignoreCase = true) && it.substringAfter("=", "").trim() == "1" }

    /** «فقط بازی» گیمینگ: برنامه‌هایی که اینترنت دارند؛ null یعنی این حالت خاموش است یا اندروید ۹ و قدیمی‌تر */
    private fun gameOnly(lines: List<String>): List<String>? =
        (lines.firstOrNull { it.startsWith("GameOnly", ignoreCase = true) && it.contains("=") }?.substringAfter("=") ?: "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() && AppGate.supported }

    /**
     * دروازه‌ی گیمینگ (۱.۴۵): فقط بازی‌ها، سرویس‌های گوگل که ورود بازی به آن‌هاست (gms، gsf) و DNS سیستم؛ پلی‌استور، کروم و
     * هر برنامه‌ی دیگر بسته‌اند و TCP آن‌ها RST و UDP آن‌ها «پورت در دسترس نیست» می‌گیرد (تا فوری بفهمند و دوباره نفرستند).
     */
    private fun gameGate(fd: ParcelFileDescriptor, apps: List<String>): AppGate =
        AppGate(this, fd, AppGate.uidsOf(this, GameApps.gatePackages(apps)) + android.os.Process.myUid(), reject = true, dnsServers = tunDns, strict = true)

    /** برنامه‌هایی که فقط آن‌ها از VPN رد می‌شوند (حالت «فقط بازی‌ها»)؛ خالی = همه */
    private fun included(lines: List<String>): List<String> =
        (lines.firstOrNull { it.startsWith("IncludedApplications", ignoreCase = true) && it.contains("=") }?.substringAfter("=") ?: "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * کارت شبکه‌ی VPN و tun2socks به پراکسی SOCKS محلی هسته (Hysteria2 و Xray).
     * block: فقط برنامه‌های included اینترنت دارند و بقیه هیچ (با AppGate، اندروید ۱۰ به بالا).
     */
    private fun tunUp(session: String, ip: InetAddress, socksPort: Int, auth: SocksAuth, mtu: Int, dns: List<String>, excluded: List<String>, included: List<String>, block: Boolean, my: Int) {
        val gateMode = block && included.isNotEmpty() && AppGate.supported
        val b = Builder()
            .setSession(session)
            .setMtu(mtu)
            .addAddress("198.18.0.1", 32)
        serverRoutes(b, ip)
        tunDns = dns
        dns.forEach { d -> runCatching { b.addDnsServer(d) } }
        // اندروید اجازه نمی‌دهد هر دو فهرست با هم باشند: «فقط این برنامه‌ها» بر «به‌جز این‌ها» مقدم است.
        // در حالت دروازه همه‌ی برنامه‌ها داخل VPN می‌مانند تا AppGate بقیه را ببندد.
        if (!gateMode) {
            if (included.isNotEmpty()) included.forEach { pkg -> runCatching { b.addAllowedApplication(pkg) } }
            else excluded.forEach { pkg -> runCatching { b.addDisallowedApplication(pkg) } }
        }
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)

        val hevFile = writeHev(mtu, socksPort, auth)

        // بررسی لغو و بالا آوردن VPN با هم (زیر یک قفل با shutdown) انجام می‌شود؛
        // پس اگر زمان تمام شده یا کاربر قطع کرده، VPN دیگر بی‌صدا وصل نمی‌شود
        synchronized(this) {
            if (cancelled(my)) error("cancelled")
            val fd = b.establish() ?: error("VPN permission is missing")
            tun = fd
            if (gateMode) {
                // خود برنامه (پینگ و بررسی سلامت تونل) هم مجاز است
                val g = AppGate(this, fd, AppGate.uidsOf(this, included) + android.os.Process.myUid(), dnsServers = dns)
                gate = g
                if (!TProxyService.TProxyStartService(hevFile.path, g.innerFd)) error("tun2socks did not start")
                g.start()
            } else {
                if (!TProxyService.TProxyStartService(hevFile.path, fd.fd)) error("tun2socks did not start")
            }
            HyEngine.state = HyEngine.UP
        }
        followNetwork(my)
    }

    /**
     * تنظیمات hev-socks5-tunnel: MTU بزرگ کارت داخلی (سربار کمتر، سرعت بیشتر). کتابخانه فقط فایل می‌خواند؛ رمز پراکسی محلی همان
     * لحظه‌ای که خوانده و بسته شد از گوشی پاک می‌شود (و در هر حال با shutdown).
     */
    private fun writeHev(mtu: Int, socksPort: Int, auth: SocksAuth): File {
        val hevCfg = "tunnel:\n  mtu: $mtu\n  ipv4: 198.18.0.1\nsocks5:\n  port: $socksPort\n  address: ${auth.host}\n  udp: 'udp'\n" +
            "  username: '${auth.user}'\n  password: '${auth.pass}'\n" +
            "misc:\n  task-stack-size: 81920\n"
        val f = File(filesDir, HEV_FILE).apply { writeText(hevCfg) }
        hevSeen = watchRead(f)
        return f
    }

    @Suppress("DEPRECATION")   // the File constructor needs Android 10
    private fun watchRead(f: File) = object : android.os.FileObserver(f.path, CLOSE_NOWRITE) {
        override fun onEvent(event: Int, path: String?) {
            stopWatching()
            removeFile(f)
        }
    }.also { it.startWatching() }

    private fun removeFile(f: File) {
        if (f.exists() && !f.delete()) android.util.Log.w("KankiVPN", "${f.name} not removed")
    }

    private var hevSeen: android.os.FileObserver? = null
    @Volatile private var gate: AppGate? = null

    /** سرورهای DNS آخرین کارت شبکه‌ی ساخته‌شده (دروازه فقط DNS به همین‌ها را بی‌پرسش رد می‌کند) */
    @Volatile private var tunDns: List<String> = emptyList()

    /**
     * هسته را اجرا می‌کند؛ تنظیمش ([input]، با رمز و کلید کاربر) فقط از راه stdin می‌رود و هیچ‌وقت روی گوشی نوشته نمی‌شود. پیش از آن
     * هسته‌ی قبلی کامل رفته است. اگر بعداً خودش مرد، تونل بسته و گزارش می‌شود.
     */
    private fun startCore(cmd: List<String>, tag: String, input: String, my: Int, onLine: (String) -> Unit): Process {
        val pb = ProcessBuilder(cmd).directory(filesDir).redirectErrorStream(true)
        pb.environment()["HOME"] = filesDir.path
        pb.environment()["XRAY_LOCATION_ASSET"] = filesDir.path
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
            error("$tag: " + lastLog().ifBlank { "the core did not read its settings" })
        }
        return p
    }

    /** صبر تا پراکسی SOCKS محلی هسته باز شود */
    private fun awaitProxy(p: Process, auth: SocksAuth, socksPort: Int, my: Int) {
        val end = System.nanoTime() + PROXY_WAIT_MS * 1_000_000L
        while (System.nanoTime() < end) {
            if (cancelled(my)) error("xray: cancelled")
            if (!p.isAlive) error("xray: " + lastLog())
            try {
                Socket().use { s -> s.connect(InetSocketAddress(auth.host, socksPort), 300) }
                return
            } catch (e: java.io.IOException) {
                Thread.sleep(100)   // the port is not open yet
            }
        }
        error("xray: the core did not start. " + lastLog())
    }

    /**
     * آی‌پی سرور، همین‌جا و پیش از بالا آمدن VPN (هسته‌ها DNS نمی‌پرسند)؛ IPv4 اول. سه بار، چون DNS شبکه‌ی تازه‌وصل‌شده گاهی بار اول
     * جواب نمی‌دهد.
     */
    private fun resolve(host: String, my: Int): InetAddress {
        var last: java.net.UnknownHostException? = null
        repeat(3) { n ->
            if (cancelled(my)) error("cancelled")
            try {
                val all = InetAddress.getAllByName(host)
                return all.firstOrNull { it is Inet4Address } ?: all.first()
            } catch (e: java.net.UnknownHostException) {
                last = e
                if (n < 2) Thread.sleep(600L * (n + 1))
            }
        }
        throw IllegalStateException("the server address was not found", last)
    }

    /** Hysteria2 و Xray: هر دو با هسته‌ی Xray (libxray.so)، یک پراکسی SOCKS محلی و tun2socks */
    private fun startProxy(link: String, lines: List<String>, my: Int) {
        fun v(k: String) = lines.firstOrNull { it.startsWith(k, ignoreCase = true) && it.contains("=") }?.substringAfter("=")?.trim()
        val dns = (v("DNS") ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        val mtu = v("MTU")?.toIntOrNull()?.coerceIn(1280, 9000) ?: TUN_MTU
        val excluded = (v("ExcludedApplications") ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (!TProxyService.loaded) error("xray: tun2socks library is missing in this build")
        val bin = File(applicationInfo.nativeLibraryDir, "libxray.so")
        if (!bin.exists()) error("xray: core is missing in this build")

        val (host, _) = XrayCfg.endpoint(link)
        val ip = resolve(host, my)
        val auth = SocksAuth.random()
        val socksPort = auth.freePort()
        val cfg = XrayCfg.config(link, ip.hostAddress ?: host, socksPort, auth)
        val launch = {
            val p = startCore(listOf(bin.path, "run", "-c", "stdin:"), "xray", cfg, my) { keepLog(it) }
            awaitProxy(p, auth, socksPort, my)
        }
        launch()
        relaunch = launch
        tunUp(if (HyUri.isLink(link)) "Kanki · Hysteria2" else "Kanki · Xray", ip, socksPort, auth, mtu, dns, excluded, included(lines), blockOthers(lines), my)
    }

    // ---------------------------------------------------------------- WireGuard / AmneziaWG

    /**
     * WireGuard یا AmneziaWG: کارت VPN همین سرویس و هسته‌ی libawg.so (awg-core، همان amneziawg-go). در گیمینگ (خط GameOnly) دروازه
     * جلوی کارت می‌نشیند (فقط بازی‌های انتخابی، سرویس‌های گوگل و DNS). تنظیم دستگاه (UAPI) را کتابخانه‌ی امنزیا از کانفیگ می‌سازد و
     * از stdin به هسته می‌رسد. آدرس سرور بیرون از مسیرهای VPN است تا سوکت هسته دور خودش نچرخد.
     */
    private fun startAwg(text: String, my: Int) {
        val lines = text.lines().map { it.trim() }
        val games = gameOnly(lines)
        val bin = File(applicationInfo.nativeLibraryDir, "libawg.so")
        if (!bin.exists()) error("wireguard: the core is missing in this build")
        // خط‌های خود کانکی (GameOnly و فهرست برنامه‌ها) را کتابخانه نمی‌شناسد
        val clean = text.lines().filterNot { l -> val t = l.trim(); t.startsWith("GameOnly", true) || t.startsWith("IncludedApplications", true) || t.startsWith("ExcludedApplications", true) }.joinToString("\n")
        val cfg = org.amnezia.awg.config.Config.parse(clean.byteInputStream())
        val peer = cfg.peers.firstOrNull() ?: error("wireguard: the config has no server")
        val ep = peer.endpoint.orElse(null) ?: error("wireguard: the config has no server address")
        val ip = resolve(ep.host, my)
        val mtu = cfg.`interface`.mtu.orElse(1280).coerceIn(1280, 1500)
        val dns = cfg.`interface`.dnsServers.mapNotNull { it.hostAddress }.filter { !it.contains(':') }.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        // سرور با آی‌پی (هسته‌ی جدا DNS نمی‌پرسد)
        val withIp = clean.lines().joinToString("\n") { l ->
            if (l.trim().startsWith("Endpoint", true) && l.contains("=")) "Endpoint = " + (if (ip is Inet4Address) ip.hostAddress else "[${ip.hostAddress}]") + ":" + ep.port else l
        }
        val c2 = org.amnezia.awg.config.Config.parse(withIp.byteInputStream())
        val uapi = c2.`interface`.toAwgUserspaceString() + c2.peers.joinToString("") { it.toAwgUserspaceString(true, this) }
        val sock = File(filesDir, "awg.sock")
        HyEngine.coreRx = 0
        HyEngine.coreTx = 0
        // the core prints READY once it has the VPN card; an exit before that ends the wait with its own words
        val launch = { card: ParcelFileDescriptor ->
            val ready = CountDownLatch(1)
            val base = HyEngine.coreRx to HyEngine.coreTx
            val p = startCore(listOf(bin.path, "client", "--sock", sock.path, "--mtu", mtu.toString()), "wireguard", uapi, my) { awgLine(it, base, ready) }
            sendTun(sock, card, p, my)
            awaitReady(p, ready, my)
        }

        val b = Builder().setSession("Kanki · WireGuard").setMtu(mtu)
        val excluded = lines.firstOrNull { it.startsWith("ExcludedApplications", true) && it.contains("=") }?.substringAfter("=")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (games == null) excluded.forEach { pkg -> runCatching { b.addDisallowedApplication(pkg) } }
        // دروازه فقط IPv4 را می‌شناسد: IPv6 بی آدرس (برنامه‌ها فوری IPv4 می‌گیرند)، مسیر ::/0 در serverRoutes تا بیرون نرود
        cfg.`interface`.addresses.filter { it.address is Inet4Address }.forEach { a -> b.addAddress(a.address, a.mask) }
        serverRoutes(b, ip)
        tunDns = dns
        dns.forEach { d -> runCatching { b.addDnsServer(d) } }
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        val fd = synchronized(this) {
            if (cancelled(my)) error("wireguard: cancelled")
            (b.establish() ?: error("VPN permission is missing")).also { tun = it }
        }
        val card = gated(fd, games, my)
        launch(card)
        relaunch = { launch(card) }
        synchronized(this) {
            if (cancelled(my)) error("wireguard: cancelled")
            HyEngine.awg = true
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
                android.util.Log.i("KankiAwg", line.take(200))
                keepLog(line)
            }
        }
    }

    private fun awaitReady(p: Process, ready: CountDownLatch, my: Int) {
        val end = System.nanoTime() + AWG_WAIT_MS * 1_000_000L
        while (!ready.await(100, TimeUnit.MILLISECONDS)) {
            if (cancelled(my)) error("wireguard: cancelled")
            if (!p.isAlive || System.nanoTime() > end) error("wireguard: " + lastLog().ifBlank { "the core did not start" })
        }
    }

    /** «فقط بازی»: دروازه‌ی تازه روی کارت fd و سر دیگرش برای هسته؛ وگرنه خود کارت */
    private fun gated(fd: ParcelFileDescriptor, games: List<String>?, my: Int): ParcelFileDescriptor {
        if (games == null) return fd
        return synchronized(this) {
            if (cancelled(my)) error("cancelled")
            gameGate(fd, games).also { gate = it; it.start() }.inner
        }
    }

    /** کارت VPN را از راه سوکت یونیکس (SCM_RIGHTS) به هسته می‌دهد؛ هسته سوکت را کمی بعد از شروع باز می‌کند */
    private fun sendTun(sock: File, fd: ParcelFileDescriptor, p: Process, my: Int) {
        val end = System.currentTimeMillis() + 5_000
        var last: Exception? = null
        while (System.currentTimeMillis() < end && !cancelled(my)) {
            // the core already exited: no one will ever take the VPN, its own words are the error
            if (!p.isAlive) error("wireguard: " + lastLog().ifBlank { "the core exited" })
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

    private fun lastLog(): String = synchronized(log) {
        log.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(3).joinToString(" | ").take(400)
    }

    /**
     * همه‌ی IPv4 و IPv6 داخل تونل، به‌جز آی‌پی خود سرور (تا سوکت هسته دور خودش نچرخد).
     * ۱.۳۸ (بررسی امنیتی): قبلاً اگر سرور فقط IPv6 داشت، هیچ مسیر IPv6 نبود و IPv6 برنامه‌ها بیرون از تونل می‌رفت.
     */
    private fun serverRoutes(b: Builder, ip: InetAddress) {
        if (ip is Inet4Address) {
            routesExcluding(ip.address).forEach { (net, len) -> b.addRoute(net, len) }
            runCatching { b.addRoute("::", 0) }
        } else {
            b.addRoute("0.0.0.0", 0)
            routesExcluding(ip.address).forEach { (net, len) -> runCatching { b.addRoute(net, len) } }
        }
    }

    @Synchronized
    fun shutdown() {
        gen++   // هر تلاش در حال اجرا لغو می‌شود
        HyEngine.awg = false
        relaunch = null
        healJob?.cancel()
        healJob = null
        lastNet = null
        runCatching { under?.stop() }.onFailure { android.util.Log.w("KankiVPN", "network callback: ${it.javaClass.simpleName}") }
        under = null
        if (TProxyService.loaded) runCatching { TProxyService.TProxyStopService() }
        gate?.stop()
        gate = null
        runCatching { tun?.close() }
        tun = null
        proc?.let { Cores.stop(it) }
        proc = null
        hevSeen?.stopWatching()
        hevSeen = null
        removeFile(File(filesDir, HEV_FILE))
        if (HyEngine.service === this) HyEngine.service = null
        runCatching { stopSelf() }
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
