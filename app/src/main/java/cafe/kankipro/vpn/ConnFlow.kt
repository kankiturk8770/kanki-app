package cafe.kankipro.vpn

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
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
 * «هوشمند» در چهار مرحله، به این ترتیب: Xray (ضد فیلتر)، Amnezia، Hysteria2، WireGuard.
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
     * همه‌ی کاندیداهای یک مرحله هم‌زمان سنجیده می‌شوند (کل مرحله حداکثر `timeoutMs`). همین که یکی با پینگ خوب (≤ `good`) جواب
     * داد، سنجش بقیه همان لحظه لغو و برمی‌گردد (اول همان، بعد بقیه‌ی جواب‌هایی که تا آن لحظه آمده بودند). اگر هیچ جواب خوبی
     * نیامد، همه‌ی جواب‌های سالم مهلت به ترتیب پینگ. خالی = هیچ‌کدام جواب نداد.
     *
     * The probes run detached from the caller (their own SupervisorJob): a probe stuck in blocking socket I/O cannot be
     * interrupted by cancellation, and the caller's scope would otherwise wait for it before returning `fast`. Each probe still
     * ends on its own socket timeouts; a probe that throws counts as no answer and never aborts the stage.
     */
    suspend fun <T> scan(items: List<T>, timeoutMs: Long = PROBE_MS, good: Long = GOOD_PING, probe: suspend (T) -> Long?): List<Pair<T, Long>> {
        if (items.isEmpty()) return emptyList()
        val ctx = currentCoroutineContext()
        val probes = CoroutineScope(ctx.minusKey(Job) + SupervisorJob())
        val jobs = items.map { item ->
            probes.async {
                try {
                    probe(item)?.takeIf { it > 0 }?.let { item to it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // a broken probe is a server with no answer; the stage goes on with the rest
                    android.util.Log.w("KankiSmart", "probe failed: ${e.javaClass.simpleName}")
                    null
                }
            }
        }
        val got = ArrayList<Pair<T, Long>>()
        var fast: Pair<T, Long>? = null
        try {
            withTimeoutOrNull(timeoutMs) {
                var left = jobs
                while (left.isNotEmpty() && fast == null) {
                    val (done, r) = select { left.forEach { j -> j.onAwait { j to it } } }
                    left = left - done
                    if (r != null) { got.add(r); if (r.second <= good) fast = r }
                }
            }
        } finally {
            probes.cancel()
        }
        val f = fast
        return listOfNotNull(f) + got.filter { it !== f }.sortedBy { it.second }
    }
}
