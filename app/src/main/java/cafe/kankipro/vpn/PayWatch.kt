package cafe.kankipro.vpn

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * خواندن وضعیت یک سفارش TON: هر [tickMs] یک بار تا [lifetimeMs]، و فوری وقتی کاربر از Tonkeeper برمی‌گردد ([wake]) یا
 * «بررسی وضعیت پرداخت» را می‌زند ([manual]، با فاصله‌ی حداقل [debounceMs]). همه‌ی خواندن‌ها در یک حلقه‌اند، پس هیچ‌وقت
 * دو درخواست هم‌زمان نمی‌رود. فقط وضعیت‌های [finals] (پیش‌فرض «paid» و «expired») حلقه را تمام می‌کنند ([onFinal]).
 * fetch: وضعیت (null = خطای شبکه یا این دور خوانده نشد، دور بعد دوباره)؛ woken = این خواندن را بازگشت یا دکمه خواست.
 * همان برای خرید تومانی از ربات (۱.۵۰) با «rejected» هم در [finals]. [onTimeout]: the watch reached [lifetimeMs] with no final
 * status (never after cancel()): the waiting order and its UI are cleared there.
 */
class PayWatch(
    scope: CoroutineScope,
    private val fetch: suspend (woken: Boolean) -> AppApi.Status?,
    private val onFinal: suspend (AppApi.Status) -> Unit,
    private val tickMs: Long = 3000,
    private val lifetimeMs: Long = 30 * 60_000L,
    private val debounceMs: Long = 2000,
    private val clock: () -> Long = System::currentTimeMillis,
    private val finals: Set<String> = setOf("paid", "expired"),
    private val onTimeout: (suspend () -> Unit)? = null,
) {
    private val wakes = Channel<Unit>(Channel.CONFLATED)
    private val lastManual = AtomicLong(Long.MIN_VALUE / 2)

    val job: Job = scope.launch {
        val end = clock() + lifetimeMs
        while (isActive && clock() < end) {
            val woken = withTimeoutOrNull(tickMs) { wakes.receive() } != null
            val st = fetch(woken) ?: continue
            if (st.status in finals) {
                onFinal(st)
                return@launch
            }
        }
        if (isActive) onTimeout?.invoke()
    }

    /** بازگشت به برنامه: همین حالا یک بار بخوان (بی صبر برای دور بعد) */
    fun wake(): Boolean = job.isActive && wakes.trySend(Unit).isSuccess

    /** دکمه‌ی «بررسی وضعیت پرداخت»: لمس‌های پشت‌سرهم در [debounceMs] فقط یک خواندن‌اند. false = نادیده گرفته شد */
    fun manual(): Boolean {
        val now = clock()
        val prev = lastManual.get()
        if (now - prev < debounceMs || !lastManual.compareAndSet(prev, now)) return false
        return wake()
    }

    val active: Boolean get() = job.isActive

    fun cancel() = job.cancel()

}
