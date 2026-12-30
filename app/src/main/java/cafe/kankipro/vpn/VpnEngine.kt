package cafe.kankipro.vpn

import android.content.Context

/**
 * روشن و خاموش کردن VPN برای بقیه‌ی برنامه (صفحه، کاشی، نوتیفیکیشن، «همیشه روشن»): یکی‌یکی و با زمان اتصال.
 * خود موتور (همه‌ی پروتکل‌ها) در HyEngine و KankiHyService است.
 */
object VpnEngine {
    /** when this connection started, on the monotonic clock (a change of the phone's time never changes the shown duration); 0 = off */
    @Volatile
    private var connectedAt: Long = 0L

    private fun now() = android.os.SystemClock.elapsedRealtime()

    /** مدت اتصال فعلی به ثانیه؛ null وقتی وصل نیست */
    fun elapsedSec(): Long? = connectedAt.takeIf { it > 0L }?.let { (now() - it) / 1000 }

    /**
     * ۱.۴۵: روشن، خاموش و عوض کردن موتور فقط یکی‌یکی (یک Mutex کوروتین)؛ دو دکمه یا دکمه و نوتیفیکیشن با هم
     * دیگر دو کارت شبکه یا موتور نیمه‌خاموش نمی‌سازند. پیش از هر روشن شدن، موتور و کارت شبکه‌ی قبلی کاملاً آزاد
     * می‌شوند. همیشه روی Dispatchers.IO (هرگز رشته‌ی اصلی).
     */
    private val lock = kotlinx.coroutines.sync.Mutex()

    suspend fun up(ctx: Context, configText: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { lock.withLock { upNow(ctx, configText) } }

    suspend fun down(ctx: Context) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // an up() that holds the lock while it waits for its core (up to 25 s) is cancelled first, so this never waits it out
            cancelPending(ctx)
            lock.withLock { downNow(ctx); coreGone() }
        }

    /**
     * without the lock: the attempt in flight is cancelled at once (state IDLE, its service torn down), which ends HyEngine.up()'s wait and so releases the lock of the up() that holds it
     */
    fun cancelPending(ctx: Context) {
        HyEngine.down(ctx)
    }

    private suspend fun <T> kotlinx.coroutines.sync.Mutex.withLock(f: () -> T): T {
        lock()
        try { return f() } finally { unlock() }
    }

    private fun upNow(ctx: Context, configText: String) {
        // the tun of the engine before is released first (an engine switch never holds two)
        if (isUp()) downNow(ctx)
        HyEngine.up(ctx, configText)
        connectedAt = now()
    }

    private fun downNow(ctx: Context) {
        runCatching { HyEngine.down(ctx) }.onFailure { android.util.Log.w("KankiVPN", "engine down: ${it.javaClass.simpleName}") }
        connectedAt = 0L
    }

    /**
     * the disconnect is over only when the core process itself is gone: its connections to the server are closed then, so the
     * subscription's one device slot is free before anything else connects
     */
    private fun coreGone() {
        try {
            Cores.awaitGone()
        } catch (e: IllegalStateException) {
            // the next core refuses to start for the same reason and says it to the user
            android.util.Log.w("KankiVPN", "engine down: ${e.forLog()}")
        }
    }

    fun isUp(): Boolean = HyEngine.isUp()

    /** کل دریافت و ارسال این نشست به بایت */
    fun stats(): Pair<Long, Long>? = HyEngine.stats()
}
