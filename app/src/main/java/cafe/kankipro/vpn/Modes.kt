package cafe.kankipro.vpn

import android.content.Context

/*
 * حالت‌های اتصال (دو دکمه‌ی کنار دکمه‌ی اتصال)
 * -----------------------------------------
 *   ضد فیلتر   لمس: خودش بهترین راه را بین Xray، Amnezia و Hysteria2 پیدا و وصل می‌کند (منطق «هوشمند» پیشین)؛
 *              نگه‌داشتن (یا لمس دوباره وقتی وصل است): پنل انتخاب دستی سرور و پروتکل
 *   گیمینگ     کاربر پروتکل (AmneziaWG تانل/مستقیم، WireGuard) و کشور را انتخاب می‌کند؛ «بهترین سرور برای بازی»
 *              پایدارترین را برمی‌دارد. فقط بازی‌ها اینترنت دارند
 * سرور و پروتکلی که کاربر انتخاب کرده قفل است: برنامه خودش آن را عوض نمی‌کند (فقط حالت‌های خودکار اجازه‌ی امتحان
 * گزینه‌ی بعدی را دارند).
 */
enum class KMode(val key: String, val title: String, val sub: String) {
    FILTER("filter", "ضد فیلتر", "بهترین راه عبور از فیلتر را خودش پیدا و وصل می‌کند"),
    GAME("game", "گیمینگ", "کمترین پینگ برای بازی · پروتکل و کشور با شما");

    companion object {
        /** کلیدهای نسخه‌های قبل (smart، auto، web، strict، dns) همه به ضد فیلتر می‌رسند */
        fun of(k: String?): KMode = entries.firstOrNull { it.key == k } ?: FILTER
    }
}

object Modes {
    /**
     * گیمینگ: دو خانواده‌ی پروتکل UDP، به ترتیب نمایش. Amnezia هر دو راه را دارد: مستقیم و تانل.
     */
    val GAME_FAMILIES = listOf(
        "amnezia" to listOf("amneziawg-direct", "amneziawg"),
        "wireguard" to listOf("wireguard"),
    )

    fun familyOf(p: String): String? = GAME_FAMILIES.firstOrNull { p in it.second }?.first

    fun familyProtos(f: String): List<String> = GAME_FAMILIES.firstOrNull { it.first == f }?.second ?: emptyList()

    /**
     * امتیاز یک کانفیگ برای بازی (کمتر = بهتر): میانگین پینگ + لرزش × ۳ + درصد افت × ۲۰.
     * لرزش میانگین فرق رفت‌وبرگشت بسته‌های پشت‌سرهم است. یک مسیر ۵۰ میلی‌ثانیه‌ی پرنوسان از یک مسیر
     * ۶۰ میلی‌ثانیه‌ی صاف عقب می‌افتد. null وقتی هیچ جوابی نیامد.
     */
    /** کیفیت یک کانفیگ برای بازی: درصد افت، لرزش (ms)، امتیاز و تعداد بسته‌های سنجش */
    data class GameQ(val loss: Int, val jitter: Long, val score: Double, val n: Int)

    /** با کمتر از این تعداد بسته درصد افت گول‌زننده است (یک بسته‌ی گم‌شده از ۴ تا یعنی «۲۵٪») و نشان داده نمی‌شود */
    const val LOSS_MIN_SAMPLES = 10

    fun gameQ(series: List<Long?>): GameQ? {
        val score = gameScore(series) ?: return null
        val ok = series.filterNotNull()
        val jitter = if (ok.size < 2) 0L else ok.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average().toLong()
        val loss = (series.count { it == null } * 100 + series.size / 2) / series.size
        return GameQ(loss, jitter, score, series.size)
    }

    /**
     * برچسب پایداری برای بازی: ۰ پایدار، ۱ متوسط، ۲ ضعیف (لرزش ۳۰ms مثل هشدار مسیر پنل).
     * سنجش کوتاه (Hysteria2، هر بار یک دست‌دادن کامل): یک بی‌جواب «متوسط»، نصف یا بیشتر «ضعیف».
     */
    fun stability(q: GameQ): Int = when {
        q.n < LOSS_MIN_SAMPLES -> when {
            q.loss >= 50 || q.jitter >= 30 -> 2
            q.loss == 0 && q.jitter <= 12 -> 0
            else -> 1
        }
        // یک بسته‌ی گم‌شده در ۲۰ تا (۵٪) می‌تواند شانسی باشد: «متوسط»؛ از ۱۰٪ «ضعیف»
        q.loss >= 10 || q.jitter >= 30 -> 2
        q.loss == 0 && q.jitter <= 12 -> 0
        else -> 1
    }

    fun gameScore(series: List<Long?>): Double? {
        val ok = series.filterNotNull()
        if (ok.isEmpty()) return null
        val avg = ok.average()
        val jitter = if (ok.size < 2) 0.0 else ok.zipWithNext { a, b -> kotlin.math.abs(a - b).toDouble() }.average()
        val loss = series.count { it == null } * 100.0 / series.size
        return avg + jitter * 3 + loss * 20
    }


    /** اسم شبکه‌ی فعلی برای حافظه‌ی اپراتور: «wifi» یا کد اپراتور موبایل (مثل 43235 ایرانسل) */
    // allNetworks: the only synchronous way to see the phone's real (non-VPN) network while the app's own VPN is up
    @Suppress("DEPRECATION")
    fun networkKey(ctx: Context): String = runCatching {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm?.allNetworks?.mapNotNull { cm.getNetworkCapabilities(it) }
            ?.firstOrNull { !it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) && it.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) }
        when {
            caps == null -> "none"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            else -> {
                val tm = ctx.getSystemService(android.telephony.TelephonyManager::class.java)
                "mob-" + (tm?.networkOperator?.takeIf { it.isNotBlank() } ?: tm?.networkOperatorName ?: "x")
            }
        }
    }.getOrDefault("x")


}
