package cafe.kankipro.vpn

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.plus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** ربات فروش: تست رایگان، خرید و تمدید فقط همین‌جاست (پنل ۴.۴.۰ دیگر هیچ مسیر فروشی برای برنامه ندارد) */
const val BOT_URL = "https://t.me/kankivpn_bot"
/** فروشگاه ربات: فهرست پلن‌ها همان لحظه باز می‌شود */
const val BOT_BUY_URL = "$BOT_URL?start=buy"
/** ۱.۵۷.۱۱: بخش تست رایگان ربات (پنل ۴.۶.۷)؛ ربات قدیمی‌تر با همین لینک منوی اصلی‌اش را باز می‌کند */
const val BOT_TRIAL_URL = "$BOT_URL?start=trial"
/** ۱.۵۳: هیچ برنامه‌ای (تلگرام یا مرورگر) لینک ربات را باز نکرد */
const val NO_TELEGRAM = "تلگرام یا مرورگری برای باز کردن ربات پیدا نشد."
/** ۱.۵۳: تمدیدی که در ربات شروع شد، جلوی صفحه هر ۳۰ ثانیه تا ۱۵ دقیقه بعد از هر برگشت خوانده می‌شود */
const val RENEW_TICK_MS = 30_000L
const val RENEW_WATCH_MS = 15 * 60_000L
const val SUPPORT_URL = "https://t.me/KANKI_VPN_ADMIN"
/** صفحه‌ی خاموش: نوتیفیکیشن سرعت و نگاه به موتور (وقتی VPN هم خاموش است) این‌قدر دیرتر */
private const val DARK_NOTIF_MS = 4_000L
private const val DARK_WATCH_MS = 5_000L
/** پسوند شناسه‌ی کانفیگ دوم (از راه تانل) در اشتراک؛ همان TUNNEL_SUFFIX پنل */
const val TUNNEL_TWIN = "@tunnel"

/** ۱.۴۵: سنجش سرورها پله‌پله (برگه‌های حالت) */
const val PING_BATCH = 3
const val PING_GAP_MS = 200L

/** سرور یک کانفیگ: «n2@tunnel» و ورودی‌های دیگر تانل «n2~3@tunnel» (پنل ۳.۶۷) هر دو مال «n2»‌اند */
fun nodeParent(id: String): String =
    if (id.endsWith(TUNNEL_TWIN)) id.removeSuffix(TUNNEL_TWIN).let { b -> if (Regex("~[2-9]$").containsMatchIn(b)) b.substringBeforeLast('~') else b } else id

/**
 * همه‌ی وضعیت اپ در یک جا.
 * فقط یک نمونه از آن برای کل برنامه ساخته می‌شود (AppState.from)؛ پس با چرخش صفحه
 * یا ساخته‌شدن دوباره‌ی صفحه، حلقه‌ها دوباره و چندباره راه نمی‌افتند.
 */
class AppState private constructor(internal val ctx: Application) {
    companion object {
        @Volatile
        private var instance: AppState? = null

        fun from(context: Context): AppState =
            instance ?: synchronized(this) {
                instance ?: AppState(context.applicationContext as Application).also { instance = it }
            }
    }

    internal val prefs = SecurePrefs.get(ctx)

    var base by mutableStateOf(prefs.getString("base", null))
    var code by mutableStateOf(prefs.getString("code", null))
    var account by mutableStateOf<Account?>(null)
    var loading by mutableStateOf(false)
    private var told by mutableStateOf<Told?>(null)
    /** پیام خطای جلوی کاربر؛ متن تازه کد پشتیبانی پیام پیش از خودش را نگه نمی‌دارد ([fail]) */
    var error: String?
        get() = told?.text
        set(text) { told = text?.let { Told(it) } }
    /** کد کوتاه همین خطا برای پشتیبانی (docs/ERROR-CODES.md)؛ null یعنی خود متن می‌گوید چه باید کرد */
    val supportCode: String? get() = told?.code
    fun fail(text: String, code: String?) { told = Told(text, code) }
    /** دلیل فنی آخرین اتصال ناموفق؛ کاربر آن را نمی‌بیند (تست زنده آن را ثبت می‌کند) */
    var errorDetail by mutableStateOf<String?>(null)
    /**
     * همه‌ی کارهای پس‌زمینه‌ی اتصال روی رشته‌ی اصلی (یک نویسنده برای vstate). خطایی که از یک کار بیرون بزند دیگر برنامه را
     * نمی‌بندد: ثبت می‌شود، موتور و تونل نیمه‌بالا در NonCancellable آزاد می‌شوند و دکمه به «قطع» برمی‌گردد.
     */
    internal val bg = kotlinx.coroutines.MainScope() + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.w("Kanki", "background task failed: ${e.javaClass.simpleName}")
        recoverAfterFailure()
    }
    /** کار جانبی (مکان، پینگ): خطایش ثبت می‌شود و به اتصال کاری ندارد */
    internal fun side(what: String, block: suspend () -> Unit) = bg.launch {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Kanki", "$what: ${e.javaClass.simpleName}")
        }
    }
    private var vstateNow by mutableStateOf(if (VpnEngine.isUp()) VState.ON else VState.OFF)
    /** every settled change (on / off) also refreshes the Quick Settings tile */
    var vstate: VState
        get() = vstateNow
        set(v) {
            if (vstateNow == v) return
            // «وصل» که روی صفحه آمد زمان از صفر شروع می‌شود (نه از ثانیه‌هایی که سنجش اتصال طول کشید)؛ تونلی که از بیرون برنامه (کاشی) بالا
            // آمده بود همان سن واقعی خودش را دارد
            if (v == VState.ON) onSince = android.os.SystemClock.elapsedRealtime() - if (vstateNow == VState.CONNECTING) 0L else engineAge()
            vstateNow = v
            if (v == VState.ON || v == VState.OFF) KankiTileService.requestRefresh(ctx)
        }

    private fun engineAge(): Long = (VpnEngine.elapsedSec() ?: 0L) * 1000
    private var onSince = android.os.SystemClock.elapsedRealtime() - engineAge()

    /** زمان اتصالی که صفحه نشان می‌دهد (ثانیه)؛ null وقتی وصل نیست */
    fun shownSec(): Long? = if (vstate == VState.ON) (android.os.SystemClock.elapsedRealtime() - onSince) / 1000 else null

    var proto by mutableStateOf(retiredProto(prefs.getString("proto", "amneziawg")))
    var node by mutableStateOf(prefs.getString("node", null))
    var dns by mutableStateOf(DnsOptions.saved(prefs.getString("dns", "") ?: ""))
    var autoConnect by mutableStateOf(prefs.getBoolean("auto", false))
    var robotOnHome by mutableStateOf(prefs.getBoolean("robotHome", true))
    var sounds by mutableStateOf(prefs.getBoolean("sound", true))
    /** مسیر اتصال: tunnel (از طریق سرور واسط) یا direct (مستقیم به سرور) */
    var route by mutableStateOf(prefs.getString("route", "tunnel") ?: "tunnel")

    // ---------------- حالت‌های اتصال (ضد فیلتر، گیمینگ)
    var mode by mutableStateOf(KMode.of(prefs.getString("mode", null)))
        private set
    fun changeMode(m: KMode) { mode = m; prefs.edit { putString("mode", m.key) } }

    /** تب فعلی (برنامه هم می‌تواند تب را عوض کند، مثلاً لمس کارت مصرف تب «اشتراک من» را باز می‌کند) */
    var tab by mutableStateOf(KTab.HOME)

    /** پنل‌های باز صفحه‌ی اول؛ تا وقتی یکی باز است، دکمه‌ی اصلی اتصال کاری نمی‌کند (گیج‌کننده نباشد) */
    var gameSheet by mutableStateOf(false)
    /** پنل ضد فیلتر (لمس دوباره‌ی دکمه‌اش یا نگه‌داشتنش): سرورهای Xray، Amnezia و Hysteria2 */
    var filterSheet by mutableStateOf(false)
    /** پیام کوتاه شناور ([GlassToast]) */
    var toast: String?
        get() = hint?.text
        set(text) { hint = text?.let { Told(it) } }
    private var hint by mutableStateOf<Told?>(null)
    /** کد پشتیبانی همین پیام، وقتی خبر یک خطاست */
    val toastCode: String? get() = hint?.code
    fun say(text: String, code: String?) { hint = Told(text, code) }
    /*
     * گیمینگ (۱.۴۰): با هر پروتکلی (AmneziaWG، WireGuard) فقط بازی‌های یک فهرست («بازی‌ها»)، سرویس‌های
     * گوگل و DNS اینترنت دارند و بقیه‌ی برنامه‌ها تا قطع VPN نه (AppGate، اندروید ۱۰ به بالا). تنظیم جدا برای هر پروتکل نیست.
     */
    /** بار اول (هنوز چیزی انتخاب نشده): بازی‌های نصب‌شده‌ی گوشی، خودکار */
    fun seedGameApps() {
        bg.launch {
            val found = withContext(Dispatchers.IO) { GameApps.detect(ctx) }
            // ۱.۴۵: بازی تازه‌ای که بعداً نصب شد هم خودکار روشن می‌شود؛ بازی‌ای که کاربر خودش برداشت، دیگر برنمی‌گردد
            val seen = prefs.getStringSet("gamesSeen", null)
            val fresh = if (!prefs.contains("gameApps")) found else found.filter { seen != null && it !in seen }
            if (fresh.isNotEmpty() || !prefs.contains("gameApps")) {
                gameApps.addAll(fresh.filter { it !in gameApps })
                saveGameApps()
            }
            prefs.edit { putStringSet("gamesSeen", ((seen ?: emptySet()) + found).toSet()) }
        }
    }
    /** بازی‌های مجاز «فقط بازی» (بار اول: بازی‌های نصب‌شده‌ی گوشی، خودکار) */
    val gameApps = androidx.compose.runtime.mutableStateListOf<String>().apply {
        addAll(prefs.getStringSet("gameApps", emptySet()) ?: emptySet())
    }
    fun toggleGameApp(pkg: String) {
        // Play Store و Chrome هرگز در تونل بازی نیستند (دروازه‌ی گیمینگ آن‌ها را می‌بندد): انتخابشان معنا ندارد
        if (pkg in GameApps.NEVER && pkg !in gameApps) { toast = tr("Play Store و Chrome در گیمینگ همیشه بسته‌اند"); return }
        if (pkg in gameApps) gameApps.remove(pkg) else gameApps.add(pkg)
        saveGameApps()
    }
    private fun saveGameApps() { prefs.edit { putStringSet("gameApps", gameApps.toSet()) } }
    /** فهرست بازی‌ها یک‌جا (تست زنده) */
    fun setGameApps(l: List<String>) { gameApps.clear(); gameApps.addAll(l); saveGameApps() }
    var gameAppsOpen by mutableStateOf(false)

    // گیمینگ: پروتکل و کشوری که کاربر انتخاب کرده (قفل)، یا «انتخاب خودکار» کم‌پینگ‌ترین پروتکل
    var gameAuto by mutableStateOf(prefs.getBoolean("gameAuto", true))
        private set
    // Hysteria2 از ۱.۳۹ در گیمینگ نیست (فقط ضد فیلتر)؛ KANKI MIX از ۱.۵۱ دیگر نیست: هر دو به AmneziaWG برمی‌گردند
    var gameProto by mutableStateOf(retiredProto(prefs.getString("gameProto", "amneziawg"), gaming = true))
        private set
    var gameNode by mutableStateOf(prefs.getString("gameNode", null))
        private set
    fun setGame(auto: Boolean, p: String, n: String?) {
        gameAuto = auto; gameProto = p; gameNode = n
        prefs.edit { putBoolean("gameAuto", auto).putString("gameProto", p).putString("gameNode", n) }
    }

    /** خروج از حساب: انتخاب‌های دستی، سرورهای همان حساب بودند */
    internal fun resetPicks() {
        setFilter(true, "", null)
        gameAuto = true; gameProto = retiredProto(null); gameNode = null
        prefs.edit { remove("gameAuto").remove("gameProto").remove("gameNode").remove("gameSet") }
    }

    // ضد فیلتر: خودکار (مرحله به مرحله) یا انتخاب دستی. filterProto: شناسه‌ی اینباند Xray (xray-…)، Amnezia یا Hysteria2.
    // WireGuard ساده از ۱.۵۴ فقط در گیمینگ است: انتخاب دستی قدیمی آن به «خودکار» برمی‌گردد
    private val filterRetired = prefs.getString("filterProto", "") == "wireguard"
    var filterAuto by mutableStateOf(filterRetired || prefs.getBoolean("filterAuto", true))
        private set
    var filterProto by mutableStateOf(if (filterRetired) "" else prefs.getString("filterProto", "") ?: "")
        private set
    var filterNode by mutableStateOf(if (filterRetired) null else prefs.getString("filterNode", null))
        private set
    /**
     * ضد فیلتر خودکار: true = فقط Xray، false = Amnezia هم (AmneziaWG مستقیم و تانل)، به ترتیب پینگ.
     * از ۱.۳۴.۳ پیش‌فرض هر دو تیک روشن است؛ یک بار برای همه هم روشن می‌شود (کلید filterTicks1343).
     */
    var filterXray by mutableStateOf(
        if (!prefs.getBoolean("filterTicks1343", false)) {
            prefs.edit { putBoolean("filterTicks1343", true).putBoolean("filterXray", false).putBoolean("filterUseX", true) }
            false
        } else prefs.getBoolean("filterXray", false)
    )
        private set
    fun changeFilterXray(v: Boolean) { filterXray = v; prefs.edit { putBoolean("filterXray", v) } }
    /** تیک Xray در پنل ضد فیلتر (تیک Amnezia همان !filterXray است)؛ همیشه دست‌کم یکی روشن است */
    var filterUseX by mutableStateOf(prefs.getBoolean("filterUseX", true))
        private set
    fun changeFilterTicks(xray: Boolean, amnezia: Boolean) {
        if (!xray && !amnezia) return
        filterUseX = xray
        prefs.edit { putBoolean("filterUseX", xray) }
        changeFilterXray(!amnezia)
    }

    fun setFilter(auto: Boolean, p: String, n: String?) {
        filterAuto = auto; filterProto = p; filterNode = n
        prefs.edit { putBoolean("filterAuto", auto).putString("filterProto", p).putString("filterNode", n) }
    }

    /** پروتکل‌های ضد فیلتر (WireGuard ساده فقط در گیمینگ است) */
    internal val FILTER_PROTOS = setOf("xray", "hysteria2", "amneziawg", "amneziawg-direct")

    /** کاربر وسط کار قطع کرد؟ (false یعنی تلاش‌های بعدی انجام نشوند) */
    @Volatile internal var wantTry = true

    /** زمان آخرین لمس پذیرفته‌شده‌ی دکمه‌ی اصلی (برای فاصله‌ی ۲۵۰ میلی‌ثانیه‌ای بین دو لمس) */
    internal val lastTap = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE / 2)

    /** تلاش اتصالی که الان در جریان است (همیشه فقط یکی) */
    internal var connectJob: kotlinx.coroutines.Job? = null
    @Volatile internal var attempt = 0
    internal val connectLock = kotlinx.coroutines.sync.Mutex()

    /** آخرین سری خام سنجش گیمینگ هر کانفیگ (برای تست زنده) */
    val gameSeries = java.util.concurrent.ConcurrentHashMap<String, List<Long?>>()

    /** پایداری هر کانفیگ گیمینگ («node/proto»): افت و لرزش آخرین سنجش، برای برچسب زیر هر خانه‌ی پنل گیمینگ */
    val gameQ = mutableStateMapOf<String, Modes.GameQ>()
    internal val familyMeasured = HashMap<String, Long>()
    /** سنجش در جریان هر خانواده‌ی گیمینگ */
    internal val familyJobs = HashMap<String, kotlinx.coroutines.Job>()
    /** قفل هر کلید WireGuard/AmneziaWG برای سنجش‌ها */
    internal val peerLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    /** زمان و شبکه‌ی آخرین پینگ هر کانفیگ («node/proto»): پینگ تازه پیش از اتصال دوباره گرفته نمی‌شود */
    internal val measuredAt = HashMap<String, MeasuredAt>()

    /**
     * دکمه‌ی اصلی در طول ضد فیلتر خودکار آرام و ثابت «در حال اتصال» می‌ماند: شکست یک کاندیدا آن را لحظه‌ای «قطع» نشان
     * نمی‌دهد (فقط پایان کل کار، یا لغو کاربر)
     */
    @Volatile internal var holdConnecting = false

    /** دکمه‌ی اتصال زده شده ولی هنوز هیچ کانفیگی برای امتحان انتخاب نشده (سنجش اول حالت خودکار)؛ فقط برای نمایش ([shownPick]) */
    internal var choosing by mutableStateOf(false)

    /** پیام فنی آخرین اتصال ناموفق (حتی وقتی به کاربر نشان داده نشد) */
    internal var lastWhy: String? = null
    /** کد پشتیبانی همان دلیل ([codeOf]) */
    internal var lastCode: String? = null

    /** مهلت دست دادن یک اتصال دستی، و هر کاندیدای خودکار (سرور سالم در ۱ تا ۲ ثانیه جواب می‌دهد؛ ۱۲ ثانیه برای آن زیاد است) */
    internal val HANDSHAKE_MS = 12_000L
    internal val AUTO_HANDSHAKE_MS = 6_000L

    /** true یعنی کاربر خودش وصل کرده و باید وصل بماند (برای بازاتصال خودکار) */
    internal var wantOn = false
    internal var autoRetries = 0
    /** آخرین خواندن صفحه‌ی اشتراک از شبکه بود یا از نسخه‌ی ذخیره‌شده */
    @Volatile internal var lastFromCache = false
    /** چرا آخرین خواندن صفحه‌ی اشتراک از پنل ناموفق بود (null = موفق) */
    @Volatile internal var lastError: PanelError? = null
    /** ۱.۴۵: اشتراک و کانفیگ‌ها تا ۴ ساعت از حافظه‌ی گوشی (رمزشده) خوانده می‌شوند؛ پنل فقط بعد از آن، با «بروزرسانی» دستی یا با کد تازه */
    internal val syncIntervalMs = 4L * 60 * 60 * 1000

    // ---------------- ربات راهنما
    /** آموزش قدم‌به‌قدم یک بار دیده شده؟ (بار اول خودکار نشان داده می‌شود) */
    var guideDone: Boolean
        get() = prefs.getBoolean("guideDone", false)
        set(v) { prefs.edit { putBoolean("guideDone", v) } }
    /** نکته‌ی اول یک تب (تنظیمات) دیده شده؟ */
    val tipsSeen = mutableStateMapOf<String, Boolean>().apply {
        listOf("settings").forEach { put(it, prefs.getBoolean("tip_$it", false)) }
    }
    fun markTip(k: String) { tipsSeen[k] = true; prefs.edit { putBoolean("tip_$k", true) } }
    /** پیام‌های ربات که کاربر در همین اجرا بسته است */
    val dismissed = androidx.compose.runtime.mutableStateListOf<String>()

    // ---------------- تونل‌زنی انتخابی: برنامه‌هایی که از VPN رد نمی‌شوند
    val excluded = androidx.compose.runtime.mutableStateListOf<String>().apply {
        addAll(prefs.getStringSet("excluded", emptySet()) ?: emptySet())
    }
    fun toggleExcluded(pkg: String) {
        if (pkg in excluded) excluded.remove(pkg) else excluded.add(pkg)
        prefs.edit { putStringSet("excluded", excluded.toSet()) }
    }

    // ---------------- نوتیفیکیشن ثابت با سرعت لحظه‌ای
    private var notifJob: kotlinx.coroutines.Job? = null
    internal fun startNotif() {
        if (notifJob?.isActive == true) return
        notifJob = bg.launch {
            var last: Pair<Long, Long>? = null
            while (VpnEngine.isUp()) {
                // nobody sees it: nothing is counted or written, and the first number after the screen is on again starts from there
                if (!screenOn()) { last = null; kotlinx.coroutines.delay(DARK_NOTIF_MS); continue }
                val s = VpnEngine.stats()
                var rx = 0L; var tx = 0L
                // bytes in the last 2 s, shown per second
                if (s != null) { last?.let { rx = (s.first - it.first).coerceAtLeast(0) / 2; tx = (s.second - it.second).coerceAtLeast(0) / 2 }; last = s }
                val sec = VpnEngine.elapsedSec() ?: 0L
                val time = String.format(java.util.Locale.US, "%02d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60)
                KankiNotif.show(ctx, LastConfig.title(ctx), "↓ ${formatBytes(rx)}/s   ↑ ${formatBytes(tx)}/s   ·   $time")
                kotlinx.coroutines.delay(2000)
            }
            KankiNotif.hide(ctx)
        }
    }

    /** وضعیت برنامه همیشه همان وضعیت موتور است (هسته‌ای که خودش مرد، تونلی که سیستم بست) */
    private fun watchState() {
        bg.launch {
            while (true) {
                // off, and the screen dark: only Always-On or the tile can change something, and that shows a moment later
                val idle = vstate == VState.OFF && !VpnEngine.isUp() && !screenOn()
                kotlinx.coroutines.delay(if (idle) DARK_WATCH_MS else 2000)
                if (vstate == VState.CONNECTING) continue
                val up = VpnEngine.isUp()
                if (vstate == VState.ON && !up) {
                    vstate = VState.OFF; dropLive(); KankiNotif.hide(ctx)
                    // هسته خودش مرده؛ حداکثر ۳ بار خودکار دوباره وصل می‌شود
                    if (HyEngine.crashed && wantOn && autoRetries < 3) {
                        HyEngine.crashed = false
                        autoRetries++
                        val fromLast = activeKey == null
                        runExclusive { my -> wantTry = true; reconnect(my, fromLast) }
                    }
                }
                else if (vstate == VState.OFF && up) {
                    // a tunnel of the other mode is never shown (nor kept) as this one's
                    if (!tunnelFits()) { userDisconnect(); continue }
                    vstate = VState.ON
                    wantOn = true
                    startNotif()
                }
            }
        }
    }

    @Volatile internal var reviving = false
    // اگر کار وصل شدن پیش از شروع لغو شد، finally اجرا نمی‌شود؛ بعد از ۲ دقیقه دوباره اجازه داده می‌شود
    @Volatile internal var revivedAt = 0L

    /** تازه وارد شده: بعد از خواندن کانفیگ‌ها پینگ همه گرفته شود */
    internal var pingAfterLoad = false

    init {
        // «فقط بازی‌ها اینترنت داشته باشند» برداشته شد (ورود بازی‌ها با سرویس‌های گوگل از آن رد نمی‌شد):
        // تنظیم قدیمی پاک می‌شود تا هیچ اتصالی دیگر برنامه‌ای را بیرون نگذارد
        prefs.edit { remove("gamesOnly").remove("autoGames").remove("appsAdded").remove("appsRemoved") }
        // ۱.۵۳: خرید داخل برنامه برداشته شد: سفارش TON و خرید تومانی در انتظار نسخه‌های قبلی (توکن‌ها) از گوشی پاک می‌شوند
        prefs.edit { remove("toman_pending").remove("ton_pending") }
        // ۱.۵۴: DNS کانکی، مسیر گیمینگ و پیام مدیر دیگر نیستند؛ آخرین کانفیگ DNS هم (کاشی و «همیشه روشن» آن را بالا می‌آوردند)
        prefs.edit { remove("dnsPick").remove("gameRoute").remove("notice_closed").remove("last_usage").remove("ovpn") }
        LastConfig.dropRetired(ctx)
        // نسخه‌های پیش از ۱.۵۴ کانفیگ هسته‌ها (با رمز کاربر) را تا خروج از حساب روی گوشی نگه می‌داشتند
        if (!VpnEngine.isUp()) dropCoreFiles()
        watchState()
        watchHealth()
        watchSync()
        // ۱.۳۲: همه‌ی تم‌های قبلی برداشته شدند (طرح شیشه‌ای)؛ هر کس تمی دارد که دیگر نیست Kanki Default می‌گیرد
        val savedTheme = prefs.getString("theme", null)
        if (Themes.none { it.id == savedTheme }) prefs.edit { putString("theme", Themes[0].id).remove("theme122").remove("theme128") }
        ThemeState.snap(prefs.getString("theme", Themes[0].id) ?: Themes[0].id)
        LangState.lang = prefs.getString("lang", "fa") ?: "fa"
    }

    fun setTheme(id: String) { ThemeState.set(id); prefs.edit { putString("theme", id) } }
    fun setLang(l: String) { LangState.lang = l; LangState.next = null; prefs.edit { putString("lang", l) } }
    var ping by mutableStateOf<Long?>(null)
    val infos = mutableStateMapOf<String, ConfigInfo>()

    /** نتایج تست پینگ: کلید «node/protocol» ؛ مقدار -1 یعنی ناموفق */
    val pings = mutableStateMapOf<String, Long>()

    /** انیمیشن باز شدن قفل بعد از ورود */
    var unlocking by mutableStateOf(false)
    /** خروج از حساب در جریان است ([logout]): صفحه‌ی اصلی همان اول کنار رفته و خالی شدن حساب را نشان نمی‌دهد */
    var leaving by mutableStateOf(false)
    /** درخواست مجوز VPN (توسط MainActivity تنظیم می‌شود) */
    var requestVpn: ((() -> Unit) -> Unit)? = null

    /** مکان کاربر (از IP واقعی، قبل از اتصال) و مکان سرورها */
    var userGeo by mutableStateOf(
        prefs.getString("ugeo", null)?.split(",")?.let { p -> runCatching { Geo(p[0].toDouble(), p[1].toDouble()) }.getOrNull() }
    )
    val nodeGeo = mutableStateMapOf<String, Geo>()
    var userIso by mutableStateOf(prefs.getString("uiso", null))
    val nodeIso = mutableStateMapOf<String, String>()
    /** شهر خروجی هر سرور (اگر معلوم باشد) */
    val nodeCity = mutableStateMapOf<String, String>()
    /** کانفیگ‌هایی که لینکشان هست ولی کانفیگ معتبر ندارند */
    val badCfg = mutableStateMapOf<String, Boolean>()

    /** کشور IP فعلی وقتی وصل است (از داخل تونل گرفته می‌شود)؛ برای «IP شما: …» */
    var exitIso by mutableStateOf<String?>(null)

    fun mtuFor(p: String): String = prefs.getString("mtu_$p", "") ?: ""
    fun setMtu(p: String, v: String) { prefs.edit { putString("mtu_$p", v.trim()) } }

    val loggedIn get() = base != null && code != null

    fun save() {
        prefs.edit {
            putString("proto", proto).putString("node", node)
            putString("dns", dns).putBoolean("auto", autoConnect)
            putBoolean("robotHome", robotOnHome).putBoolean("sound", sounds)
        }
    }

    /** بروزرسانی دستی و خودکار هم‌زمان اجرا نمی‌شوند (دو بار نوشتن هم‌زمان روی همان کانفیگ‌ها) */
    internal val syncLock = kotlinx.coroutines.sync.Mutex()

    /** همین حالا همه‌ی کانفیگ‌ها پینگ گرفته می‌شوند ([pingAll]) */
    internal var pingingAll by mutableStateOf(false)

    /** چند پینگ آخر از داخل تونل (برای نمودار کوچک صفحه‌ی اول) */
    val pingHist = androidx.compose.runtime.mutableStateListOf<Long>()

    /** تونل رفت: پینگ زنده، نمودارش و کشور خروجی آن هم */
    internal fun dropLive() { ping = null; pingHist.clear(); exitIso = null }

    /** کانفیگی که الان به آن وصل است یا در حال وصل شدن است («node|proto»)؛ null وقتی هیچ */
    @Volatile internal var activeKey: String? = null

    // ---------------- تمدیدی که در ربات شروع شد: با برگشتن به برنامه دیده می‌شود (AppStateAccount.kt)
    internal var renewWatch: kotlinx.coroutines.Job? = null

    /**
     * آخرین باری که پرسیدن عددهای اشتراک تمام شد ([readUsage]، [adopt])، چه با جواب و چه بی‌جواب: با کدام وضعیت اتصال، و چه وقت (ساعت یکنوا). خواندنی
     * که وسطش رها شده حساب نیست.
     */
    internal var usageRead by mutableStateOf<Pair<VState, Long>?>(null)
    /** کارت شیشه‌ای «اشتراک شما با موفقیت فعال / تمدید شد» */
    var purchaseDone by mutableStateOf<PurchaseDone?>(null)

    // ---------------- کارت «سرور انتخابی»: انتخاب کشور با همان پروتکل فعال

    var pickerOpen by mutableStateOf(false)
    /** پنل حالت که بعدی باز می‌شود، مستقیم روی تنظیماتش (چرخ‌دنده‌ی فهرست سریع سرورها) */
    var sheetSettings by mutableStateOf(false)
    /** پروتکلی که فهرست کشورها با آن باز شده (همان پروتکل کارت) */
    var pickerProto by mutableStateOf("")

}

/** اسم‌های فنی زیرساخت تانل که در اپ نشان داده نمی‌شوند */
val TECH_NAME = Regex("(?i)fec|kcp|quic|faketcp|game|h2ws|\\bhq\\b|obfs|salamander|mux|dgram|awg")

/** ترتیب پروتکل‌ها در پینگ همه: Hysteria2، Amnezia، Xray، WireGuard */
val PROTO_ORDER = listOf("hysteria2", "amneziawg-direct", "amneziawg", "xray", "wireguard")

/** پروتکل‌هایی که در گیمینگ پشت دروازه‌ی بازی‌ها می‌روند */
val GAME_GATED = setOf("wireguard", "amneziawg", "amneziawg-direct")

/**
 * a protocol saved by an older version that no longer exists: KANKI MIX (retired in 1.51 with panel 3.85) falls back to
 * AmneziaWG; in gaming Hysteria2 (out of gaming since 1.39) too
 */
fun retiredProto(saved: String?, gaming: Boolean = false): String = when (saved) {
    null, "", "kankimix" -> "amneziawg"
    "hysteria2" -> if (gaming) "amneziawg" else saved
    else -> saved
}

/**
 * the direct copy of an AmneziaWG config: its Endpoint lines point to [host] (from the panel) on the same port. A host with
 * whitespace or control characters (a new line in the config) is refused; an IPv6 address is bracketed.
 */
fun directEndpoint(cfg: String, host: String): String {
    val h = host.trim().removePrefix("[").removeSuffix("]")
    require(h.isNotEmpty() && h.length <= 253 && h.none { it.isWhitespace() || it.isISOControl() || it in "[]/@#?" }) { "direct: bad host" }
    val hp = if (h.contains(':')) "[$h]" else h
    return cfg.lines().joinToString("\n") { line ->
        if (line.trim().startsWith("Endpoint", ignoreCase = true) && line.contains("=")) {
            val port = line.substringAfterLast(":").trim()
            require(port.toIntOrNull() in 1..65535) { "direct: bad port" }
            "Endpoint = $hp:$port"
        } else line
    }
}

/**
 * the cores' files in one of the app's folders that carry secrets. Since 1.54 only tun2socks' own ([HevConfig]) is ever written
 * (and removed once read); the others are what a version before it may have left.
 */
fun coreFiles(dir: java.io.File): List<java.io.File> =
    CORE_FILES.map { java.io.File(dir, it) } + HevConfig.files(dir) +
        (dir.listFiles()?.filter { f -> f.name.startsWith("awg-") && (f.name.endsWith(".uapi") || f.name.endsWith(".sock")) }.orEmpty())

/** all of them, in both folders: on sign-out, and at the start of the app (what a killed process left) */
internal fun AppState.dropCoreFiles() =
    (coreFiles(ctx.filesDir) + coreFiles(ctx.noBackupFilesDir)).forEach { HevConfig.remove(it) }

/** the two sockets are made again by every connection ([KankiHyService], [ProtectSocket]) and stay behind when the process is killed */
private val CORE_FILES = listOf("hev.yaml", "xray.json", "hy2.yaml", "xray-direct.json", KankiHyService.AWG_SOCK, ProtectSocket.NAME)

/** پروتکل‌هایی که برنامه وصل می‌کند */
internal val APP_PROTOS = setOf("amneziawg", "amneziawg-direct", "wireguard", "hysteria2", "xray")

/** کانفیگ‌هایی که هم‌زمان از پنل خوانده می‌شوند */
internal const val CONFIG_FETCHES = 4

/** پیام حالتی که پلن این اشتراک ندارد */
const val MODE_OFF = "این حالت در پلن اشتراک شما نیست"

/** لمس حالت دیگر وقتی VPN وصل است */
const val MODE_LOCKED = "برای عوض کردن حالت، اول اتصال را قطع کنید"

/** انتخاب در پنل‌ها وقتی قطع است */
const val PICK_KEPT = "انتخاب شد؛ برای وصل شدن دکمه‌ی وسط را بزنید"

/** بعد از باز شدن ربات برای تمدید */
const val RENEW_HINT = "در ربات «تمدید اشتراک» را بزنید."

/**
 * the rows of the server picker: each server once per route, so the direct copy of an AmneziaWG config is never hidden by the
 * tunnel one of the same node, and two rows never look the same (server, side)
 */
fun pickerPairs(all: List<Pair<String, String>>, side: (Pair<String, String>) -> String): List<Pair<String, String>> =
    all.distinctBy { it.first to side(it) }

/** خطای اتصال گیمینگ وقتی هیچ بازی‌ای انتخاب یا پیدا نشده */
const val GAME_NONE = "gaming: no game is chosen"

/** پرچم ایران (اول اسم کپی تانل لینک‌های Xray پنل ۳.۳۹: «🇮🇷→🇩🇪 Germany · Trojan») */
const val IR_FLAG = "\uD83C\uDDEE\uD83C\uDDF7"

/** اسم لینک Xray می‌گوید کپی تانل است؟ (فقط وقتی پنل via نداده) */
fun xrayTunnelName(name: String): Boolean {
    val n = name.trim()
    return n.startsWith(IR_FLAG) || n.contains("→") || n.endsWith("(تانل)")
}
