package cafe.kankipro.vpn

import android.content.Context

/**
 * روشن و خاموش کردن VPN برای بقیه‌ی برنامه (صفحه، کاشی، نوتیفیکیشن، «همیشه روشن»): یکی‌یکی و با زمان اتصال.
 * خود موتور (همه‌ی پروتکل‌ها) در HyEngine و KankiHyService است.
 */
object VpnEngine {
    /** زمان شروع اتصال فعلی (میلی‌ثانیه) */
    @Volatile
    var connectedAt: Long = 0L
        private set

    /**
     * ۱.۴۵: روشن، خاموش و عوض کردن موتور فقط یکی‌یکی (یک Mutex کوروتین)؛ دو دکمه یا دکمه و نوتیفیکیشن با هم
     * دیگر دو کارت شبکه یا موتور نیمه‌خاموش نمی‌سازند. پیش از هر روشن شدن، موتور و کارت شبکه‌ی قبلی کاملاً آزاد
     * می‌شوند. همیشه روی Dispatchers.IO (هرگز رشته‌ی اصلی).
     */
    private val lock = kotlinx.coroutines.sync.Mutex()

    suspend fun up(ctx: Context, configText: String, resetTimer: Boolean = true) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { lock.withLock { upNow(ctx, configText, resetTimer) } }

    suspend fun down(ctx: Context) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // an up() that holds the lock while it waits for its core (up to 25 s) is cancelled first, so this never waits it out
            cancelPending(ctx)
            lock.withLock { downNow(ctx) }
        }

    /**
     * without the lock: the attempt in flight is cancelled at once (state IDLE, its service torn down), which ends HyEngine.up()'s wait and so releases the lock of the up() that holds it
     */
    fun cancelPending(ctx: Context) {
        HyEngine.down(ctx)
    }

    /** for plain threads (receivers, Always-On): the same lock. Never on the main thread (runBlocking there freezes the UI). */
    fun upBlocking(ctx: Context, configText: String) {
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { "VpnEngine.upBlocking on the main thread" }
        kotlinx.coroutines.runBlocking { up(ctx, configText) }
    }

    fun downBlocking(ctx: Context) {
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { "VpnEngine.downBlocking on the main thread" }
        kotlinx.coroutines.runBlocking { down(ctx) }
    }

    private suspend fun <T> kotlinx.coroutines.sync.Mutex.withLock(f: () -> T): T {
        lock()
        try { return f() } finally { unlock() }
    }

    private fun upNow(ctx: Context, configText: String, resetTimer: Boolean) {
        // the tun of the engine before is released first (an engine switch never holds two)
        if (isUp()) downNow(ctx, keepTimer = true)
        HyEngine.up(ctx, configText)
        if (resetTimer || connectedAt == 0L) connectedAt = System.currentTimeMillis()
    }

    /** اتصالی که بیرون از صفحه (کاشی، نوتیفیکیشن، «همیشه روشن») برقرار شده */
    fun markConnected() { connectedAt = System.currentTimeMillis() }

    private fun downNow(ctx: Context, keepTimer: Boolean = false) {
        runCatching { HyEngine.down(ctx) }.onFailure { android.util.Log.w("KankiVPN", "engine down: ${it.javaClass.simpleName}") }
        if (!keepTimer) connectedAt = 0L
    }

    fun isUp(): Boolean = HyEngine.isUp()

    /** کل دریافت و ارسال این نشست به بایت */
    fun stats(): Pair<Long, Long>? = HyEngine.stats()
}
