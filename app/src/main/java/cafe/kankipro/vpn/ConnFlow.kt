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

// قواعد خالص جریان اتصال (بی رابط کاربری، قابل تست): فاصله‌ی لمس دکمه، مرحله‌های ضد فیلتر خودکار و مسابقه‌ی داخل هر مرحله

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

/** فاصله‌ی دو تلاش وقتی شبکه جواب نداده: ۲، ۴، ۸ … تا ۶۰ ثانیه، هر بار ۲۵٪ کمتر یا بیشتر (همه‌ی گوشی‌ها با هم نپرسند) */
object Backoff {
    private const val FIRST_MS = 2_000L
    private const val MAX_MS = 60_000L

    /** attempt: از ۰؛ random: ۰ تا ۱ */
    fun ms(attempt: Int, random: Double = kotlin.random.Random.nextDouble()): Long {
        val base = (FIRST_MS shl attempt.coerceIn(0, 10)).coerceAtMost(MAX_MS)
        return (base * (.75 + .5 * random)).toLong()
    }
}

/**
 * چرا وصل نشد، به زبان کاربر؛ [why] پیام خود موتور یا هسته است و هیچ‌وقت به کاربر نشان داده نمی‌شود
 */
fun connectError(why: String?): String = when {
    why == GAME_NONE -> "هیچ بازی‌ای انتخاب نشده؛ در گیمینگ «بازی‌ها» را بزن و بازی‌ات را روشن کن."
    why == null -> CONNECT_FAILED
    // the config asks for something this version does not know (HyUri, WgConf)
    "(update the app)" in why -> "این کانفیگ با این نسخه‌ی برنامه باز نمی‌شود؛ برنامه را به‌روز کنید."
    // Xray refuses VLESS and Trojan without encryption to a public address
    "is prohibited unless the server address" in why -> "این سرور امن نیست و وصل نمی‌شود؛ سرور دیگری انتخاب کنید."
    CERT_FAULT.containsMatchIn(why) -> CERT_FAILED
    else -> CONNECT_FAILED
}

/**
 * the server's certificate was refused, in the words of Go's TLS and of Xray («x509: certificate has expired», «tls: failed to verify
 * certificate», «peer cert is unrecognized»). Other TLS failures (a cut handshake) are the network's and are not blamed on it.
 */
internal val CERT_FAULT = Regex("x509:|certificate|peer cert is", RegexOption.IGNORE_CASE)

const val CERT_FAILED = "اتصال امن به این سرور برقرار نشد. ساعت گوشی را بررسی کنید یا سرور دیگری انتخاب کنید."

const val CONNECT_FAILED = "اتصال برقرار نشد. سرور یا پروتکل دیگری را امتحان کنید."

/**
 * ضد فیلتر خودکار در سه مرحله، به این ترتیب: Xray، Amnezia، Hysteria2 (WireGuard ساده فقط در گیمینگ است).
 */
object AutoStages {
    const val PROBE_MS = 1000L

    val ORDER = listOf("xray", "amnezia", "hysteria2")

    /** مرحله‌ی یک پروتکل (amneziawg و amneziawg-direct هر دو Amnezia)؛ null = در ضد فیلتر نیست */
    fun stageOf(protocol: String): String? = when (protocol) {
        "xray" -> "xray"
        "amneziawg", "amneziawg-direct" -> "amnezia"
        "hysteria2" -> "hysteria2"
        else -> null
    }

    /** کاندیداها به مرحله‌ها، به ترتیب ORDER (مرحله‌ی خالی حذف) */
    fun <T> group(items: List<T>, protocol: (T) -> String): List<Pair<String, List<T>>> =
        ORDER.mapNotNull { st -> items.filter { stageOf(protocol(it)) == st }.takeIf { it.isNotEmpty() }?.let { st to it } }

    /** پینگی که «خوب» است: کمتر یا مساوی این، همان لحظه وصل می‌شود و مرحله‌های بعد سنجیده نمی‌شوند */
    const val GOOD_PING = 300L

    /** در هر مرحله حداکثر این تعداد کانفیگ یکی‌یکی امتحان می‌شود، بعد نوبت پروتکل بعدی است */
    const val PER_STAGE = 2

    /**
     * کدام کانفیگ‌های یک مرحله، به چه ترتیب، امتحان شوند: اول آن‌ها که با پینگ خوب جواب دادند ([answers] از [scan])، بعد آن‌ها که سنجش
     * بی‌ورود درباره‌شان چیزی نمی‌گوید ([blind]) و جوابی نیامد. سروری که باید جواب می‌داد و نداد امتحان نمی‌شود.
     */
    fun <T> plan(items: List<T>, answers: List<Pair<T, Long>>, blind: (T) -> Boolean): List<T> {
        val heard = answers.map { it.first }.toSet()
        return (answers.filter { it.second <= GOOD_PING }.map { it.first } + items.filter { it !in heard && blind(it) }).take(PER_STAGE)
    }

    /**
     * ترتیب کانفیگ‌های گیمینگ: اول آن‌ها که پایداری‌شان تازه سنجیده شده ([quality]: پینگ + لرزش×۳ + افت×۲۰)، بعد به ترتیب پینگ، بعد
     * بی‌جواب‌ها به ترتیب فهرست، و آخر آن‌هایی که همین تازگی به دست‌دادن واقعی هم جواب نداده‌اند ([silent])
     */
    fun <T> rankGames(items: List<T>, answers: Map<T, Long>, quality: (T) -> Double?, silent: (T) -> Boolean): List<T> =
        items.sortedWith(compareBy({ silent(it) }, { quality(it) == null }, { quality(it) ?: answers[it]?.toDouble() ?: Double.MAX_VALUE }))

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
                    android.util.Log.w("KankiAuto", "probe failed: ${e.javaClass.simpleName}")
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
