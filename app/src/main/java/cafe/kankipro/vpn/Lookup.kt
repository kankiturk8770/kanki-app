package cafe.kankipro.vpn

import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * پیدا کردن آدرس یک نام با مهلت. getaddrinfo اندروید هیچ مهلتی نمی‌پذیرد و از تونل مرده ۱۵ تا ۳۰ ثانیه رشته‌ی خود را نگه می‌دارد؛
 * این‌جا روی یکی از چند رشته‌ی جدا اجرا می‌شود و صدازننده سر مهلت آزاد است (رشته هم با تمام شدن همان پرسش). وقتی همه‌ی
 * [THREADS] رشته گیر کرده‌اند، جواب همان لحظه «نشد» است: رشته‌ها هیچ‌وقت روی هم جمع نمی‌شوند.
 */
internal object Lookup {
    /** چهار سرور مرده پشت هم در اتصال خودکار ۸ پرسش گیرکرده جا می‌گذارند؛ سرور سالم بعدی باید هنوز رشته‌ی آزاد داشته باشد */
    const val THREADS = 24
    private val pool = ThreadPoolExecutor(0, THREADS, 5L, TimeUnit.SECONDS, SynchronousQueue()) { r ->
        Thread(r, "kanki-dns").apply { isDaemon = true }
    }

    /** همه‌ی آدرس‌های [host]؛ null یعنی تا [timeoutMs] جوابی نیامد یا نام پیدا نشد. [ask]: خود پرسش (مثلاً با DNS یک شبکه‌ی مشخص) */
    fun all(host: String, timeoutMs: Long, ask: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }): List<InetAddress>? {
        if (timeoutMs <= 0) return null
        val answer = try {
            pool.submit(Callable { ask(host) })
        } catch (e: RejectedExecutionException) {
            android.util.Log.w("KankiDns", "every lookup thread is stuck")
            return null
        }
        return try {
            answer.get(timeoutMs, TimeUnit.MILLISECONDS).toList().takeIf { it.isNotEmpty() }
        } catch (e: TimeoutException) {
            answer.cancel(true)
            null
        } catch (e: ExecutionException) {
            if (e.cause !is UnknownHostException) android.util.Log.w("KankiDns", "lookup: ${e.cause?.javaClass?.simpleName}")
            null
        }
    }

    /**
     * آدرس سرور پیش از بالا آمدن VPN (هسته‌ها DNS نمی‌پرسند). سه بار، چون DNS شبکه‌ی تازه‌وصل‌شده گاهی بار اول جواب نمی‌دهد؛ هر بار
     * حداکثر [timeoutMs] و بین دو بار [cancelled] دیده می‌شود. null: پیدا نشد یا لغو شد.
     */
    fun server(host: String, timeoutMs: Long = 5_000, cancelled: () -> Boolean, ask: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }): InetAddress? {
        repeat(SERVER_TRIES) { n ->
            if (cancelled()) return null
            all(host, timeoutMs, ask)?.let { return best(it) }
            if (n < SERVER_TRIES - 1) Thread.sleep(600L * (n + 1))
        }
        return null
    }

    private const val SERVER_TRIES = 3

    /** یک آدرس برای وصل شدن، IPv4 اول */
    fun one(host: String, timeoutMs: Long): InetAddress? = all(host, timeoutMs)?.let { best(it) }

    fun best(all: List<InetAddress>): InetAddress = all.firstOrNull { it is Inet4Address } ?: all.first()
}
