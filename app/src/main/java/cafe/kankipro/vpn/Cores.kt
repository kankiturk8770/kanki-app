package cafe.kankipro.vpn

import android.content.Context
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * how often a core that exits by itself is started again behind the same VPN card: at most [max] times in a row. A core that lived
 * [calmMs] counts as healthy and starts the count over, so a crash loop always ends.
 */
internal class RestartBudget(private val max: Int = 3, private val calmMs: Long = 60_000) {
    private var used = 0
    private var last = 0L

    @Synchronized
    fun allow(now: Long): Boolean {
        if (used > 0 && now - last >= calmMs) used = 0
        if (used >= max) return false
        used++
        last = now
        return true
    }

    @Synchronized
    fun reset() { used = 0 }
}

/**
 * خاموش کردن قطعی هسته‌ها (libxray.so و libawg.so، پروسه‌های فرزند همین برنامه): اول خواهش (SIGTERM)، تا [GRACE_MS] صبر، بعد
 * کشتن اجباری و باز صبر. صبر روی یک رشته‌ی جداست، چون قطع از onDestroy و onRevoke روی رشته‌ی اصلی می‌رسد. هر هسته‌ای که خاموش شد
 * تا رفتن کامل در [leaving] می‌ماند و هسته‌ی بعدی تا آن وقت شروع نمی‌شود ([awaitGone])، پس هیچ‌وقت دو هسته یک پورت، یک سوکت یا
 * یک کارت VPN را نگه نمی‌دارند.
 */
internal object Cores {
    const val GRACE_MS = 600L
    /** کشتن اجباری تا این تعداد بار تکرار می‌شود، هر بار با [GRACE_MS] صبر */
    private const val KILL_ROUNDS = 3
    private val reaper = Executors.newCachedThreadPool { r -> Thread(r, "kanki-reaper").apply { isDaemon = true } }
    /** the cores told to stop and not yet seen dead: the processes themselves, so nothing is lost with a waiting thread */
    private val leaving: MutableSet<Process> = ConcurrentHashMap.newKeySet()
    private val swept = AtomicBoolean(false)

    /** فرمان اجرای یک هسته در پوشه‌ی خود برنامه. [protect]: مسیر [ProtectSocket] اتصال؛ سنجش پیش از اتصال ندارد، چون VPN بالا نیست */
    fun command(ctx: Context, cmd: List<String>, protect: String? = null): ProcessBuilder =
        ProcessBuilder(cmd).directory(ctx.filesDir).redirectErrorStream(true).apply {
            environment()["HOME"] = ctx.filesDir.path
            environment()["KANKI_DNS"] = phoneDns(ctx)
            if (protect != null) environment()[ProtectSocket.ENV] = protect
        }

    /**
     * سرورهای DNS شبکه‌ی همین لحظه‌ی گوشی، با کاما. آی‌پی سرورها را خود برنامه پیدا می‌کند؛ این فقط برای نامی است که داخل تنظیم یک لینک
     * باشد (مثل سروری که فهرست ECH از آن پرسیده می‌شود)، چون هسته‌ی Go روی اندروید راهی برای پرسیدن از گوشی ندارد (xray-trim/main.go).
     */
    private fun phoneDns(ctx: Context): String {
        val net = UnderlyingNet.current(ctx) ?: return ""
        val link = ctx.getSystemService(android.net.ConnectivityManager::class.java)?.getLinkProperties(net) ?: return ""
        return dnsList(link.dnsServers)
    }

    /**
     * فقط آدرس‌هایی که هسته می‌تواند به آن‌ها وصل شود، IPv4 اول. نام کارت شبکه (%wlan0) که اندروید گاهی به آدرس می‌چسباند می‌رود؛
     * آدرس link-local بی آن نام به جایی نمی‌رسد و هسته هم روی اندروید کارت‌ها را با نام نمی‌شناسد، پس در فهرست نمی‌آید.
     */
    internal fun dnsList(servers: List<InetAddress>): String = servers
        .filterNot { it.isAnyLocalAddress || it.isLinkLocalAddress || it.isMulticastAddress }
        .sortedBy { it !is Inet4Address }
        .mapNotNull { it.hostAddress?.substringBefore('%') }
        .distinct().joinToString(",")

    /** بی‌انتظار (برای هر رشته‌ای) */
    fun stop(p: Process) {
        if (!p.isAlive) return
        leaving.add(p)
        reaper.execute { if (end(p)) leaving.remove(p) }
    }

    /** تا رفتن کامل پروسه صبر می‌کند (حداکثر دو برابر [GRACE_MS])؛ false یعنی با کشتن اجباری هم نرفت */
    fun end(p: Process): Boolean = try {
        p.destroy()
        p.waitFor(GRACE_MS, TimeUnit.MILLISECONDS) || p.destroyForcibly().waitFor(GRACE_MS, TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        p.destroyForcibly()
        Thread.currentThread().interrupt()
        false
    }

    /**
     * پیش از اجرای هسته‌ی تازه (و بعد از هر قطع کامل): همه‌ی هسته‌های قبلی رفته‌اند. هر کدام [GRACE_MS] برای رفتن وقت دارد، بعد همین‌جا
     * کشته می‌شود. هسته‌ای که با آن هم نرود هرگز نادیده گرفته نمی‌شود: خطا، و هسته‌ی تازه شروع نمی‌شود.
     */
    fun awaitGone() {
        // the set itself, never a copy of it: a core that leaves while the copy is made fails the copy, and with it the new connection
        for (p in leaving) {
            if (!gone(p)) {
                android.util.Log.w("KankiVPN", "the previous core did not end")
                throw IllegalStateException("the previous core is still running")
            }
            leaving.remove(p)
        }
    }

    private fun gone(p: Process): Boolean {
        if (p.waitFor(GRACE_MS, TimeUnit.MILLISECONDS)) return true
        repeat(KILL_ROUNDS) { if (p.destroyForcibly().waitFor(GRACE_MS, TimeUnit.MILLISECONDS)) return true }
        return false
    }

    /**
     * هسته‌ی یتیم از اجرای قبلی برنامه (وقتی خود برنامه ناگهانی کشته شده، مرجع پروسه هم با آن رفته): فقط یک بار در هر اجرا، پیش از
     * اولین هسته. هسته‌های همین اجرا همیشه با مرجع خودشان بسته می‌شوند. صدازننده‌ی دوم (سنجش و اتصال هم‌زمان) تا پایان همان یک بار صبر
     * می‌کند، تا هسته‌ی تازه‌ی خودش با یتیم‌ها کشته نشود.
     */
    @Synchronized
    fun sweepOrphans() {
        if (!swept.compareAndSet(false, true)) return
        val me = android.os.Process.myPid()
        for (d in File("/proc").listFiles().orEmpty()) {
            val pid = d.name.toIntOrNull()?.takeIf { it != me } ?: continue
            // the processes of other apps are not readable: only our own uid's are ours to end
            val cmd = try { File(d, "cmdline").readText() } catch (e: java.io.IOException) { continue }
            if (CORE_BINARIES.any { it in cmd }) android.os.Process.killProcess(pid)
        }
    }

    /** libhysteria.so: فقط تا ۱.۵۳ بود؛ هسته‌ی یتیم همان نسخه درست بعد از به‌روزرسانی */
    private val CORE_BINARIES = listOf("libxray.so", "libawg.so", "libhysteria.so")
}
