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

    /** پینگی که «خوب» است: کمتر یا مساوی این، همان لحظه وصل می‌شود و مرحله‌های بعد سنجیده نمی‌شوند */
    const val GOOD_PING = 300L

    /**
     * همه‌ی کاندیداهای یک مرحله هم‌زمان سنجیده می‌شوند (هر کدام حداکثر `timeoutMs`). همین که یکی با پینگ خوب (≤ `good`) جواب
     * داد، سنجش بقیه همان لحظه لغو و برمی‌گردد (اول همان، بعد بقیه‌ی جواب‌هایی که تا آن لحظه آمده بودند). اگر هیچ جواب خوبی
     * نیامد، همه‌ی جواب‌های سالم مهلت به ترتیب پینگ. خالی = هیچ‌کدام جواب نداد.
     */
    suspend fun <T> scan(items: List<T>, timeoutMs: Long = PROBE_MS, good: Long = GOOD_PING, probe: suspend (T) -> Long?): List<Pair<T, Long>> {
        if (items.isEmpty()) return emptyList()
        return coroutineScope {
            val jobs = items.map { item -> async { withTimeoutOrNull(timeoutMs) { probe(item) }?.takeIf { it > 0 }?.let { item to it } } }
            var left = jobs
            val got = ArrayList<Pair<T, Long>>()
            var fast: Pair<T, Long>? = null
            while (left.isNotEmpty() && fast == null) {
                val (done, r) = select { left.forEach { j -> j.onAwait { j to it } } }
                left = left - done
                if (r != null) { got.add(r); if (r.second <= good) fast = r }
            }
            jobs.forEach { it.cancel() }
            val rest = got.filter { it !== fast }.sortedBy { it.second }
            listOfNotNull(fast) + rest
        }
    }
}

