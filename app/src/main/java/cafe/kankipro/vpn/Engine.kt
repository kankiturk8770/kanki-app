package cafe.kankipro.vpn

import android.content.Context
import android.content.Intent

/** اتصال به کتابخانه‌ی hev-socks5-tunnel؛ هر چهار تابع با همین اسم‌ها لازم‌اند (خود کتابخانه هنگام بار شدن دنبال همه‌شان می‌گردد) */
object TProxyService {
    val loaded: Boolean = try {
        System.loadLibrary("hev-socks5-tunnel"); true
    } catch (e: UnsatisfiedLinkError) {
        android.util.Log.w("KankiVPN", "tun2socks library: ${e.forLog()}")
        false
    }

    external fun TProxyStartService(configPath: String, fd: Int): Boolean
    external fun TProxyStopService(): Boolean
    external fun TProxyIsRunning(): Boolean
    external fun TProxyGetStats(): LongArray
}

/** پراکسی SOCKS5 محلی هسته‌ی زنده (Xray و Hysteria2) */
class LocalSocks(val auth: SocksAuth, val port: Int)

/** بالا و پایین آوردن همه‌ی اتصال‌ها (از VpnEngine صدا زده می‌شود)؛ کار اصلی در KankiHyService */
object HyEngine {
    const val IDLE = 0
    const val STARTING = 1
    const val UP = 2
    const val FAILED = 3

    @Volatile internal var state = IDLE
    @Volatile internal var pending: String? = null
    @Volatile internal var lastError: String? = null
    @Volatile internal var service: KankiHyService? = null
    /** وقتی هسته خودش (بدون دستور کاربر) از بین برود true می‌شود */
    @Volatile internal var crashed = false
    /** اتصال فعلی WireGuard/AmneziaWG است (هسته‌ی libawg.so)؛ دریافت و ارسال از گزارش‌های خود هسته */
    @Volatile internal var awg = false
    /** مصرف تا این‌جا: گزارش هسته (awg)، یا مصرف کارت‌های VPN پیشین همین اتصال وقتی tun2socks از نو شروع کرد */
    @Volatile internal var coreRx = 0L
    @Volatile internal var coreTx = 0L
    /** پراکسی محلی اتصال فعلی؛ null یعنی اتصال Xray/Hysteria2 در کار نیست */
    @Volatile internal var socks: LocalSocks? = null
    /** تونل فعلی از پشت دروازه‌ی گیمینگ (AppGate) است: فقط بازی‌ها اینترنت دارند */
    @Volatile internal var gated = false

    /** کانفیگ WireGuard / AmneziaWG (با هسته‌ی libawg.so)؛ بقیه لینک‌اند (Hysteria2 و Xray، با هسته‌ی libxray.so) */
    fun isWg(text: String) = text.lineSequence().any { it.trim().equals("[Peer]", ignoreCase = true) }

    fun isUp() = state == UP

    /** تا وقتی اتصال برقرار شود یا خطا بدهد صبر می‌کند (روی رشته‌ی پس‌زمینه صدا زده شود) */
    fun up(ctx: Context, text: String) {
        // روی رشته‌ی اصلی صبر کردن باعث قفل شدن می‌شود (سرویس هم روی همان رشته شروع می‌شود)
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { "engine: called on main thread" }
        down(ctx)
        pending = text
        lastError = null
        state = STARTING
        val app = ctx.applicationContext
        try {
            // Android 8+: a service started from the background (Always-On, the tile) must be a foreground service
            androidx.core.content.ContextCompat.startForegroundService(app, Intent(app, KankiHyService::class.java).setAction(KankiHyService.START))
        } catch (e: Exception) {
            state = IDLE
            throw IllegalStateException("open the app and connect from there (${e.javaClass.simpleName})")
        }
        val end = android.os.SystemClock.elapsedRealtime() + 25_000
        while (android.os.SystemClock.elapsedRealtime() < end) {
            when (state) {
                UP -> return
                FAILED -> { val e = lastError; down(ctx); throw IllegalStateException(e ?: "the core failed") }
                // down() از جای دیگر (قطع کاربر یا تلاش تازه): فوراً تمام، نه ۲۵ ثانیه انتظار
                IDLE -> throw IllegalStateException("cancelled")
            }
            Thread.sleep(150)
        }
        down(ctx)
        throw IllegalStateException("timeout (server did not answer)")
    }

    fun down(ctx: Context) {
        // سرویسی که هنوز onStartCommand نگرفته، با pending خالی خودش کنار می‌رود (VPN بی‌صاحب بالا نمی‌آید)
        pending = null
        service?.shutdown()
        service = null
        state = IDLE
    }

    /** (دریافت، ارسال) به بایت از شروع اتصال */
    fun stats(): Pair<Long, Long>? = when {
        state != UP -> null
        awg -> coreRx to coreTx
        !TProxyService.loaded -> null
        // [tx_packets, tx_bytes, rx_packets, rx_bytes]
        else -> TProxyService.TProxyGetStats().takeIf { it.size >= 4 }?.let { (coreRx + it[1]) to (coreTx + it[3]) }
    }

    /**
     * تونل وصل است ولی جواب نمی‌دهد: هسته با همان کارت VPN از نو اجرا می‌شود (هیچ لحظه‌ای بی‌محافظ نیست). true یعنی تونل دوباره
     * جواب داد. رشته‌ی پس‌زمینه.
     */
    fun heal(): Boolean = service?.heal() ?: false
}
