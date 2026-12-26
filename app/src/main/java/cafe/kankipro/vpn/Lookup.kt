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
 *
 * آدرس سرور خود تونل ([tunnel]، [server]) [RESERVED] رشته‌ی جدا دارد که پینگ‌ها و سنجش‌ها هرگز به آن‌ها دست نمی‌زنند: پینگ‌های
 * گیرکرده هر چند تا که باشند، وصل شدن و برگشتن پس از عوض شدن شبکه نوبت نمی‌ماند.
 */
internal object Lookup {
    /** چهار سرور مرده پشت هم در اتصال خودکار ۸ پرسش گیرکرده جا می‌گذارند؛ سرور سالم بعدی باید هنوز رشته‌ی آزاد داشته باشد */
    const val THREADS = 24
    /** رشته‌های آدرس سرور خود تونل: دو سرور مرده‌ی پشت هم (هر کدام [SERVER_TRIES] پرسش)؛ بیشترش از [THREADS] رشته‌ی عمومی */
    const val RESERVED = 6
    private val pool = threads(THREADS, "kanki-dns")
    private val reserved = threads(RESERVED, "kanki-dns-srv")

    private fun threads(max: Int, name: String) =
        ThreadPoolExecutor(0, max, 5L, TimeUnit.SECONDS, SynchronousQueue()) { r -> Thread(r, name).apply { isDaemon = true } }

    private val system: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }

    /** همه‌ی آدرس‌های [host]؛ null یعنی تا [timeoutMs] جوابی نیامد یا نام پیدا نشد. [ask]: خود پرسش (مثلاً با DNS یک شبکه‌ی مشخص) */
    fun all(host: String, timeoutMs: Long, ask: (String) -> Array<InetAddress> = system): List<InetAddress>? =
        ask(host, timeoutMs, ask, pool)

    /** همان [all] برای سرور خود تونل: اول رشته‌های جدا، و اگر سرورهای مرده آن‌ها را هم گرفته‌اند یکی از رشته‌های عمومی */
    fun tunnel(host: String, timeoutMs: Long, ask: (String) -> Array<InetAddress> = system): List<InetAddress>? =
        ask(host, timeoutMs, ask, reserved, pool)

    private fun ask(host: String, timeoutMs: Long, ask: (String) -> Array<InetAddress>, vararg pools: ThreadPoolExecutor): List<InetAddress>? {
        if (timeoutMs <= 0) return null
        val answer = pools.firstNotNullOfOrNull { p ->
            try { p.submit(Callable { ask(host) }) } catch (e: RejectedExecutionException) { null }   // full: the next one, or the line below
        }
        if (answer == null) {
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
    fun server(host: String, timeoutMs: Long = 5_000, cancelled: () -> Boolean, ask: (String) -> Array<InetAddress> = system): InetAddress? {
        repeat(SERVER_TRIES) { n ->
            if (cancelled()) return null
            tunnel(host, timeoutMs, ask)?.let { return best(it) }
            if (n < SERVER_TRIES - 1) Thread.sleep(600L * (n + 1))
        }
        return null
    }

    private const val SERVER_TRIES = 3

    /** یک آدرس برای وصل شدن، IPv4 اول */
    fun one(host: String, timeoutMs: Long): InetAddress? = all(host, timeoutMs)?.let { best(it) }

    fun best(all: List<InetAddress>): InetAddress = all.firstOrNull { it is Inet4Address } ?: all.first()
}
