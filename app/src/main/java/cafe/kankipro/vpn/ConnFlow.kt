package cafe.kankipro.vpn

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

// قواعد خالص جریان اتصال (بی رابط کاربری، قابل تست): فاصله‌ی لمس دکمه، مرحله‌های «هوشمند» و مسابقه‌ی داخل هر مرحله

/** دکمه‌ی اصلی: دو لمس که کمتر از ۲۵۰ میلی‌ثانیه فاصله دارند یکی حساب می‌شوند (یک نویسنده، بی قفل) */
object TapGate {
    const val GAP_MS = 250L

    /** true اگر این لمس پذیرفته شد (و زمانش ثبت شد) */
    fun pass(last: AtomicLong, now: Long): Boolean {
        while (true) {
            val l = last.get()
            if (now - l < GAP_MS) return false
            if (last.compareAndSet(l, now)) return true
        }
    }
}

/**
 * «هوشمند» در چهار مرحله، به این ترتیب: Xray (ضد فیلتر)، Amnezia، Hysteria2، WireGuard. KANKI MIX مال گیمینگ است و هیچ‌وقت
 * این‌جا نمی‌آید.
 */
object SmartStages {
    const val PROBE_MS = 1000L

    val ORDER = listOf("xray", "amnezia", "hysteria2", "wireguard")

    /** مرحله‌ی یک پروتکل (amneziawg و amneziawg-direct هر دو Amnezia)؛ null = در هوشمند نیست */
    fun stageOf(protocol: String): String? = when (protocol) {
        "xray" -> "xray"
        "amneziawg", "amneziawg-direct" -> "amnezia"
        "hysteria2" -> "hysteria2"
        "wireguard" -> "wireguard"
        else -> null
    }

    /** کاندیداها به مرحله‌ها، به ترتیب ORDER (مرحله‌ی خالی حذف) */
    fun <T> group(items: List<T>, protocol: (T) -> String): List<Pair<String, List<T>>> =
        ORDER.mapNotNull { st -> items.filter { stageOf(protocol(it)) == st }.takeIf { it.isNotEmpty() }?.let { st to it } }

    /**
     * همه‌ی کاندیداهای یک مرحله هم‌زمان سنجیده می‌شوند (هر کدام حداکثر `timeoutMs`)؛ اولین که سالم جواب داد برنده است و
     * بقیه‌ی سنجش‌های همان مرحله همان لحظه لغو می‌شوند. null = هیچ‌کدام در مهلت جواب نداد.
     */
    suspend fun <T> race(items: List<T>, timeoutMs: Long = PROBE_MS, probe: suspend (T) -> Long?): Pair<T, Long>? {
        if (items.isEmpty()) return null
        return coroutineScope {
            val jobs = items.map { item -> async { withTimeoutOrNull(timeoutMs) { probe(item) }?.takeIf { it > 0 }?.let { item to it } } }
            var left = jobs
            var won: Pair<T, Long>? = null
            while (left.isNotEmpty() && won == null) {
                val (done, r) = select { left.forEach { j -> j.onAwait { j to it } } }
                left = left - done
                won = r
            }
            jobs.forEach { it.cancel() }
            won
        }
    }
}

