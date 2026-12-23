package cafe.kankipro.vpn

import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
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
 * کشتن اجباری و باز صبر. صبر روی یک رشته‌ی جداست، چون قطع از onDestroy و onRevoke روی رشته‌ی اصلی می‌رسد؛ هسته‌ی بعدی پیش از
 * شروع با [awaitGone] منتظر رفتن قبلی می‌ماند، پس هیچ‌وقت دو هسته یک پورت یا یک کارت VPN را نگه نمی‌دارند.
 */
internal object Cores {
    const val GRACE_MS = 600L
    private val reaper = Executors.newSingleThreadExecutor { r -> Thread(r, "kanki-reaper").apply { isDaemon = true } }
    @Volatile private var leaving: Future<*>? = null
    private val swept = AtomicBoolean(false)

    /** بی‌انتظار (برای هر رشته‌ای) */
    fun stop(p: Process) {
        leaving = reaper.submit { end(p) }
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

    /** پیش از اجرای هسته‌ی تازه: همه‌ی هسته‌های قبلی رفته‌اند */
    fun awaitGone() {
        val f = leaving ?: return
        try {
            f.get(GRACE_MS * 3, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            android.util.Log.w("KankiVPN", "the previous core is still running")
        } catch (e: ExecutionException) {
            android.util.Log.w("KankiVPN", "core stop: ${e.cause?.javaClass?.simpleName}")
        }
    }

    /**
     * هسته‌ی یتیم از اجرای قبلی برنامه (وقتی خود برنامه ناگهانی کشته شده، مرجع پروسه هم با آن رفته): فقط یک بار در هر اجرا، پیش از
     * اولین هسته. هسته‌های همین اجرا همیشه با مرجع خودشان بسته می‌شوند.
     */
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
