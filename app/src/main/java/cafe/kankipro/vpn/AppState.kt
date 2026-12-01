package cafe.kankipro.vpn

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

const val BOT_URL = "https://t.me/kankivpn_bot"
const val SUPPORT_URL = "https://t.me/KANKI_VPN_ADMIN"
/** پسوند شناسه‌ی کانفیگ دوم KANKI MIX (از راه تانل) در اشتراک؛ همان TUNNEL_SUFFIX پنل */
const val TUNNEL_TWIN = "@tunnel"

/** ۱.۴۵: سنجش سرورها پله‌پله (برگه‌های حالت و «دوباره» سرورها) */
const val PING_BATCH = 3
const val PING_GAP_MS = 200L

/** سرور یک کانفیگ: «n2@tunnel» و ورودی‌های دیگر تانل «n2~3@tunnel» (پنل ۳.۶۷) هر دو مال «n2»‌اند */
fun nodeParent(id: String): String =
    if (id.endsWith(TUNNEL_TWIN)) id.removeSuffix(TUNNEL_TWIN).let { b -> if (Regex("~[2-9]$").containsMatchIn(b)) b.substringBeforeLast('~') else b } else id

/**
 * همه‌ی وضعیت اپ در یک جا.
 * فقط یک نمونه از آن برای کل برنامه ساخته می‌شود (AppState.from)؛ پس با چرخش صفحه
 * یا ساخته‌شدن دوباره‌ی صفحه، حلقه‌ها و شنودگر شبکه دوباره و چندباره راه نمی‌افتند.
 */

class AppState private constructor(context: Context) {
    companion object {
        @Volatile
        private var instance: AppState? = null

        fun from(context: Context): AppState =
            instance ?: synchronized(this) {
                instance ?: AppState(context.applicationContext).also { instance = it }
            }
    }

    private val ctx = context.applicationContext
    private val prefs = SecurePrefs.get(ctx)

    var base by mutableStateOf(prefs.getString("base", null))
    var code by mutableStateOf(prefs.getString("code", null))
    var account by mutableStateOf<Account?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    /** جزئیات فنی آخرین خطا (با زدن «جزئیات» دیده می‌شود) */
    var errorDetail by mutableStateOf<String?>(null)
    /**
     * همه‌ی کارهای پس‌زمینه‌ی اتصال روی رشته‌ی اصلی (یک نویسنده برای vstate). خطایی که از یک کار بیرون بزند دیگر برنامه را
     * نمی‌بندد: ثبت می‌شود، موتور و تونل نیمه‌بالا در NonCancellable آزاد می‌شوند و دکمه به «قطع» برمی‌گردد.
     */
    private val bg = kotlinx.coroutines.MainScope() + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.w("Kanki", "background task failed: ${e.javaClass.simpleName}")
        recoverAfterFailure()
    }
    var vstate by mutableStateOf(if (VpnEngine.isUp(ctx)) VState.ON else VState.OFF)
    var proto by mutableStateOf(prefs.getString("proto", "amneziawg") ?: "amneziawg")
    var node by mutableStateOf(prefs.getString("node", null))
    var dns by mutableStateOf(prefs.getString("dns", "") ?: "")
    var autoConnect by mutableStateOf(prefs.getBoolean("auto", false))
    var robotOnHome by mutableStateOf(prefs.getBoolean("robotHome", true))
    var sounds by mutableStateOf(prefs.getBoolean("sound", true))
    /** مسیر اتصال: tunnel (از طریق سرور واسط) یا direct (مستقیم به سرور) */
    var route by mutableStateOf(prefs.getString("route", "tunnel") ?: "tunnel")

    // ---------------- حالت‌های اتصال (هوشمند، گیمینگ، ضد فیلتر، DNS)
    var mode by mutableStateOf(KMode.of(prefs.getString("mode", "smart")))
        private set
    fun changeMode(m: KMode) {
        // ۱.۴۵.۱: تا کاربر خودش حالت دیگری انتخاب نکرده، اتصالی که «هوشمند» ساخته روی هوشمند می‌ماند (حلقه و رنگ
        // هیچ‌وقت به ضد فیلتر نمی‌پرد، حتی وقتی برنده Xray است)
        if (smartLock && m != KMode.SMART && !userPick) return
        if (m != KMode.SMART) smartLock = false
        mode = m; prefs.edit().putString("mode", m.key).apply()
    }

    /** اتصال فعلی را «هوشمند» ساخته است */
    var smartLock by mutableStateOf(false)
        private set
    /** changeMode از یک انتخاب خود کاربر می‌آید (کاشی، پنل، تب سرورها) */
    @Volatile private var userPick = false

    /** انتخاب حالت با دست کاربر: قفل هوشمند را باز می‌کند */
    fun pickMode(m: KMode) {
        userPick = true
        try { changeMode(m) } finally { userPick = false }
    }

    /** تب فعلی (برنامه هم می‌تواند تب را عوض کند، مثلاً لمس دوباره‌ی «ضد فیلتر» تب سرورها را باز می‌کند) */
    var tab by mutableStateOf(KTab.HOME)

    /** پنل‌های باز صفحه‌ی اول؛ تا وقتی یکی باز است، دکمه‌ی اصلی اتصال کاری نمی‌کند (گیج‌کننده نباشد) */
    var gameSheet by mutableStateOf(false)
    /** پنل ضد فیلتر (نگه‌داشتن کاشی، یا لمس دوباره وقتی همین حالت انتخاب است): فقط سرورهای Xray و Amnezia */
    var filterSheet by mutableStateOf(false)
    /** پیام کوتاه شناور پایین صفحه (۱.۴۱): بعد از ۳ ثانیه خودش محو می‌شود و نقشه را نمی‌پوشاند */
    var toast by mutableStateOf<String?>(null)
    /**
     * لحظه‌ی (میلی‌ثانیه) آخرین لمس DNS بی DNS: صفحه‌ی خانه پیام کوچکش را فقط تا ۳ ثانیه بعد از همین لحظه نشان می‌دهد؛
     * برگشتن به صفحه یا ساخته شدن دوباره‌اش آن را دوباره نشان نمی‌دهد (۱.۴۶). فقط لمس کاربر آن را می‌گذارد.
     */
    var dnsNoticeAt by mutableStateOf(0L)
    /** متن همان پیام: DNS در پلن نیست، یا هست و پنل الان سروری برایش ندارد */
    val dnsNoticeText: String get() = if (account?.dnsUnavailable == true) "DNS کانکی الان در دسترس نیست" else "اشتراک شما DNS ندارد"
    private fun noteNoDns() { dnsNoticeAt = System.currentTimeMillis() }

    /** KANKI MIX: هر بسته‌ی بازی دو بار فرستاده شود (ضد پکت‌لاس)؛ وسط اتصال هم عوض می‌شود */
    var kmixDup by mutableStateOf(prefs.getBoolean("kmixDup", true))
        private set
    fun changeKmixDup(v: Boolean) {
        kmixDup = v
        prefs.edit().putBoolean("kmixDup", v).apply()
        if (HyEngine.kmix) KmixCore.setGaming(v)
    }

    /*
     * گیمینگ (۱.۴۰): با هر پروتکلی (KANKI MIX، AmneziaWG، WireGuard) فقط بازی‌های یک فهرست («بازی‌ها»)، سرویس‌های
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
            prefs.edit().putStringSet("gamesSeen", ((seen ?: emptySet()) + found).toSet()).apply()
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
    private fun saveGameApps() { prefs.edit().putStringSet("gameApps", gameApps.toSet()).apply() }
    /** فهرست بازی‌ها یک‌جا (تست زنده) */
    fun setGameApps(l: List<String>) { gameApps.clear(); gameApps.addAll(l); saveGameApps() }
    var gameAppsOpen by mutableStateOf(false)

    // گیمینگ: پروتکل و کشوری که کاربر انتخاب کرده (قفل)، یا «انتخاب خودکار» کم‌پینگ‌ترین پروتکل
    var gameAuto by mutableStateOf(prefs.getBoolean("gameAuto", true))
        private set
    // Hysteria2 از ۱.۳۹ در گیمینگ نیست (فقط ضد فیلتر)؛ انتخاب قدیمی به KANKI MIX برمی‌گردد
    var gameProto by mutableStateOf((prefs.getString("gameProto", "amneziawg") ?: "amneziawg").let { if (it == "hysteria2") "kankimix" else it })
        private set
    var gameNode by mutableStateOf(prefs.getString("gameNode", null))
        private set
    /** کاربر حداقل یک بار پنل گیمینگ را تأیید کرده؟ (وگرنه دکمه‌ی اصلی اول پنل را باز می‌کند) */
    var gameSet by mutableStateOf(prefs.getBoolean("gameSet", false))
        private set
    /** مسیر «سریع‌ترین سرور» گیمینگ: auto، direct یا tunnel (Modes.GAME_ROUTES) */
    var gameRoute by mutableStateOf(prefs.getString("gameRoute", "auto")?.takeIf { it in Modes.GAME_ROUTES } ?: "auto")
        private set
    fun changeGameRoute(r: String) {
        if (r !in Modes.GAME_ROUTES) return
        gameRoute = r
        prefs.edit().putString("gameRoute", r).apply()
    }
    fun setGame(auto: Boolean, p: String, n: String?) {
        gameAuto = auto; gameProto = p; gameNode = n; gameSet = true
        prefs.edit().putBoolean("gameAuto", auto).putString("gameProto", p).putString("gameNode", n).putBoolean("gameSet", true).apply()
    }

    // ضد فیلتر: خودکار (اول مستقیم، بعد تانل) یا انتخاب دستی. filterProto: شناسه‌ی اینباند Xray (xray-…) یا amneziawg
    var filterAuto by mutableStateOf(prefs.getBoolean("filterAuto", true))
        private set
    var filterProto by mutableStateOf(prefs.getString("filterProto", "") ?: "")
        private set
    var filterNode by mutableStateOf(prefs.getString("filterNode", null))
        private set
    /**
     * ضد فیلتر خودکار: true = فقط Xray، false = Amnezia هم (AmneziaWG مستقیم و تانل)، به ترتیب پینگ.
     * از ۱.۳۴.۳ پیش‌فرض هر دو تیک روشن است؛ یک بار برای همه هم روشن می‌شود (کلید filterTicks1343).
     */
    var filterXray by mutableStateOf(
        if (!prefs.getBoolean("filterTicks1343", false)) {
            prefs.edit().putBoolean("filterTicks1343", true).putBoolean("filterXray", false).putBoolean("filterUseX", true).apply()
            false
        } else prefs.getBoolean("filterXray", false)
    )
        private set
    fun changeFilterXray(v: Boolean) { filterXray = v; prefs.edit().putBoolean("filterXray", v).apply() }
    /** تیک Xray در پنل ضد فیلتر (تیک Amnezia همان !filterXray است)؛ همیشه دست‌کم یکی روشن است */
    var filterUseX by mutableStateOf(prefs.getBoolean("filterUseX", true))
        private set
    fun changeFilterTicks(xray: Boolean, amnezia: Boolean) {
        if (!xray && !amnezia) return
        filterUseX = xray
        prefs.edit().putBoolean("filterUseX", xray).apply()
        changeFilterXray(!amnezia)
    }

    fun setFilter(auto: Boolean, p: String, n: String?) {
        filterAuto = auto; filterProto = p; filterNode = n
        prefs.edit().putBoolean("filterAuto", auto).putString("filterProto", p).putString("filterNode", n).apply()
    }

    /** سرور DNS انتخابی ("" = خودکار: اول ریلی ایران) و سروری که الان به آن وصل است */
    var dnsPick by mutableStateOf(prefs.getString("dnsPick", "") ?: "")
        private set
    fun changeDnsPick(id: String) { dnsPick = id; prefs.edit().putString("dnsPick", id).apply() }
    var dnsActive by mutableStateOf<DnsServer?>(null)
    /** اسم شبکه‌ی فعلی (Wi-Fi، ایرانسل …) */
    var netName by mutableStateOf("")
    /** مرحله‌ی فعلی اتصال برای نمایش کوچک («سنجش پینگ…»، «اتصال به …») */
    var tryStep by mutableStateOf<String?>(null)

    private fun memKey(m: KMode) = "op_" + Modes.networkKey(ctx) + "_" + m.key

    private val FILTER_PROTOS = setOf("xray", "hysteria2", "amneziawg", "amneziawg-direct", "wireguard")

    /** کاربر وسط کار قطع کرد؟ (false یعنی تلاش‌های بعدی انجام نشوند) */
    @Volatile private var wantTry = true

    /** زمان آخرین لمس پذیرفته‌شده‌ی دکمه‌ی اصلی (برای فاصله‌ی ۲۵۰ میلی‌ثانیه‌ای بین دو لمس) */
    private val lastTap = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE / 2)

    /** دکمه‌ی اصلی اتصال: بر اساس حالت فعال. لمس‌های پشت‌سرهم (کمتر از ۲۵۰ میلی‌ثانیه) و لمس وسط قطع نادیده گرفته می‌شوند */
    fun toggleMain() {
        if (gameSheet || filterSheet) return
        if (!TapGate.pass(lastTap, android.os.SystemClock.elapsedRealtime())) return
        if (vstate == VState.DISCONNECTING) return
        // وسط سنجش «هوشمند»: لمس یعنی لغو
        if (smartBusy && vstate == VState.OFF) { wantTry = false; smartStatus = "لغو شد"; return }
        when (vstate) {
            VState.ON, VState.CONNECTING -> userDisconnect()
            VState.DISCONNECTING -> {}
            VState.OFF -> when (mode) {
                KMode.SMART -> smartConnect()
                KMode.GAME -> if (!gameSet) gameSheet = true else launchConnect { connectGame() }
                KMode.FILTER -> launchConnect { connectFilter() }
                KMode.DNS -> if (account != null && account?.dns == null) noteNoDns() else launchConnect { connectDns() }
            }
        }
    }

    /**
     * کاشی‌های حالت (لمس):
     *   هوشمند   همه را می‌سنجد و به بهترین وصل می‌شود (اگر همین حالا با هوشمند وصل است، کاری نمی‌کند)
     *   گیمینگ   پنل گیمینگ باز می‌شود
     *   ضد فیلتر  لمس اول: خودش بهترین راه را پیدا و وصل می‌کند (اول مستقیم، بعد تانل)؛
     *             لمس دوباره (وقتی همین حالت انتخاب است): تب سرورها برای انتخاب دستی
     *   DNS      انتخاب می‌شود؛ اگر VPN دیگری وصل است، به DNS سوییچ می‌کند
     */
    /**
     * ۱.۴۵.۱ (سه پلن): حالتی که اشتراک واقعاً پروتکلی برایش دارد. gaming: KANKI MIX، AmneziaWG، WireGuard و DNS؛
     * v2ray: Xray و Hysteria2 (ضد فیلتر)؛ vip همه. پنل خالی هرگز باز نمی‌شود.
     */
    fun modeAvailable(m: KMode): Boolean {
        val a = account ?: return true
        val ps = a.configs.map { it.protocol }.toSet()
        return when (m) {
            KMode.SMART -> ps.isNotEmpty()
            KMode.GAME -> Modes.GAME_FAMILIES.any { (key, _) -> gameConfigs(key).isNotEmpty() }
            KMode.FILTER -> ps.any { it in FILTER_PROTOS }
            KMode.DNS -> a.dns != null
        }
    }

    fun tapMode(m: KMode) {
        if (vstate == VState.CONNECTING && m != KMode.GAME) return
        if (m != KMode.DNS && !modeAvailable(m)) { toast = tr("این حالت در پلن اشتراک شما نیست"); return }
        when (m) {
            KMode.SMART -> {
                val already = mode == KMode.SMART && vstate == VState.ON
                pickMode(m)
                if (!already) smartConnect()
            }
            KMode.GAME -> {
                // DNS وصل است و کاربر گیمینگ را می‌زند: DNS قطع می‌شود تا صفحه چیزی جز واقعیت نشان ندهد
                if (mode == KMode.DNS && vstate != VState.OFF) userDisconnect()
                pickMode(m); gameSheet = true
            }
            KMode.FILTER -> {
                // ۱.۴۱: مثل گیمینگ، همان لمس اول پاپ‌آپ ضد فیلتر باز می‌شود (Xray، Amnezia، WireGuard، Hysteria2؛ «اتصال خودکار» بالای فهرست)
                if (mode == KMode.DNS && vstate != VState.OFF) userDisconnect()
                pickMode(m); filterSheet = true
            }
            KMode.DNS -> {
                // دکمه‌ی DNS همیشه دیده می‌شود (۱.۳۲)؛ اشتراکی که DNS ندارد همان لحظه پیامش را می‌گیرد و حالت عوض نمی‌شود
                if (account != null && account?.dns == null) { noteNoDns(); return }
                val wasOther = mode != KMode.DNS && vstate == VState.ON
                pickMode(m)
                if (wasOther) launchConnect(reconnect = true) { connectDns() }
            }
        }
    }

    /** تلاش اتصالی که الان در جریان است (همیشه فقط یکی) */
    private var connectJob: kotlinx.coroutines.Job? = null
    @Volatile private var attempt = 0
    private val connectLock = kotlinx.coroutines.sync.Mutex()

    /**
     * همه‌ی اتصال‌ها (دستی، هوشمند، اتصال دوباره‌ی خودکار) از همین‌جا می‌گذرند تا همیشه فقط یکی در جریان باشد.
     * تلاش قبلی (مثلاً KANKI MIX که تا ~۲۰ ثانیه منتظر سرور می‌ماند) اول قطع می‌شود و تا کاملاً تمام نشود
     * تلاش تازه شروع نمی‌شود؛ وگرنه شکست دیرهنگام آن، تونل تازه را می‌بست و خطایش را نشان می‌داد.
     * block شماره‌ی همین تلاش را می‌گیرد؛ stale(my) یعنی تلاش تازه‌تری (یا قطع کاربر) آمده.
     */
    private fun runExclusive(block: suspend (Int) -> Unit) {
        val prev = connectJob
        val my = ++attempt
        connectJob = bg.launch {
            if (prev != null && prev.isActive) {
                wantTry = false
                withContext(Dispatchers.IO) { VpnEngine.down(ctx) }
                prev.cancel()
            }
            connectLock.withLock {
                if (stale(my)) return@withLock
                if (vstate == VState.CONNECTING) vstate = VState.OFF
                block(my)
            }
        }
    }

    private fun stale(my: Int) = my != attempt

    /**
     * قطع به دست کاربر: هر تلاش در جریان (و اتصال دوباره‌ی خودکار) متوقف می‌شود. همان صف تلاش‌ها (connectJob و connectLock):
     * موتور همان لحظه پایین می‌آید، تلاش قبلی لغو و تا پایان finally‌اش صبر می‌شود، بعد قطع کامل زیر همان قفل و در
     * NonCancellable (تونل، موتور و نوتیفیکیشن نیمه‌کاره هیچ‌وقت جا نمی‌مانند).
     */
    fun userDisconnect() {
        val prev = connectJob
        val my = ++attempt
        wantTry = false
        if (vstate != VState.OFF) vstate = VState.DISCONNECTING
        connectJob = bg.launch {
            withContext(kotlinx.coroutines.NonCancellable) {
                VpnEngine.down(ctx)
                prev?.cancelAndJoin()
                connectLock.withLock { if (my == attempt || vstate != VState.OFF) disconnect() }
            }
        }
    }

    /** پس از خطای پیش‌بینی‌نشده‌ی یک کار پس‌زمینه: تونل نیمه‌بالا آزاد و دکمه به حالت عادی */
    private fun recoverAfterFailure() {
        wantTry = false
        smartBusy = false
        tryStep = null
        if (vstate == VState.CONNECTING || vstate == VState.DISCONNECTING) {
            kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.NonCancellable) {
                runCatching { VpnEngine.down(ctx) }.onFailure { android.util.Log.w("Kanki", "recover: ${it.javaClass.simpleName}") }
                KankiNotif.hide(ctx)
                vstate = VState.OFF
            }
        }
    }

    /** اتصال در محدوده‌ی خود برنامه (با عوض شدن تب قطع نمی‌شود)، بعد از گرفتن اجازه‌ی VPN */
    fun launchConnect(reconnect: Boolean = false, block: suspend () -> Unit) {
        val go: () -> Unit = {
            runExclusive { my ->
                if (reconnect && vstate != VState.OFF) disconnect()
                wantTry = true
                error = null; errorDetail = null
                // از همان لحظه‌ی لمس «در حال اتصال» دیده شود: ضد فیلتر و گیمینگ اول چند ثانیه پینگ می‌گیرند و
                // قبلاً دکمه در این مدت هیچ تغییری نمی‌کرد (کاربر فکر می‌کرد کار نکرد و دوباره می‌زد، که تلاش را از نو شروع می‌کرد)
                vstate = VState.CONNECTING
                try { block() } finally {
                    // لغو وسط کار (لمس دوباره یا قطع): هر چیزی که نیمه بالا آمده همین‌جا و بی‌لغو آزاد می‌شود
                    if (!currentCoroutineContext().isActive && vstate == VState.CONNECTING) withContext(kotlinx.coroutines.NonCancellable) { VpnEngine.down(ctx) }
                    // تلاش بی‌نتیجه تمام شد (هیچ کانفیگی وصل نشد یا زود برگشت): دکمه به حالت عادی برگردد
                    if ((!stale(my) || !currentCoroutineContext().isActive) && vstate == VState.CONNECTING) vstate = VState.OFF
                }
            }
        }
        val ask = requestVpn
        if (ask != null) ask(go) else go()
    }

    /** چند گزینه را به ترتیب امتحان می‌کند (فقط برای حالت‌های خودکار بیشتر از یکی است) */
    private suspend fun connectChain(list: List<Pair<String, String>>, title: (Pair<String, String>) -> String): Boolean {
        for ((i, c) in list.withIndex()) {
            if (!wantTry) break
            node = c.first
            selectProto(c.second)
            tryStep = trf("اتصال به %s…", title(c))
            connect(quiet = i < list.size - 1, chained = true)
            if (vstate == VState.ON) { tryStep = null; return true }
        }
        tryStep = null
        return false
    }

    private fun nodeName(n: String) = placeName(n)

    // ---------------- کانفیگ‌های دوم (از راه تانل ایران)
    // پنل ۳.۷ به بعد برای هر سرور یک کانفیگ دوم KANKI MIX از راه تانل ایران هم می‌دهد، و پنل ۳.۹.۴ به بعد
    // (وقتی ادمین تیک «این سرور تانل دارد» را بزند) از همه‌ی پروتکل‌ها: وایرگارد، امنزیا، هیستریا و KANKI MIX.
    // همه به شکل یک سرور جدا با شناسه‌ی «<شناسه‌ی سرور>@tunnel». کشور و شهرش همان سرور اصلی است؛ فقط برچسبش فرق دارد.
    /** شناسه‌ی سرور اصلیِ کانفیگ تانل (برای بقیه همان شناسه) */
    /** سرور یک کانفیگ: «n2@tunnel» و ورودی‌های دیگر تانل «n2~3@tunnel» (پنل ۳.۶۷) هر دو مال «n2»‌اند */
    fun parentOf(id: String) = nodeParent(id)
    fun isTunnelTwin(id: String?) = id?.endsWith(TUNNEL_TWIN) == true
    private fun hasTwin(id: String) = account?.configs?.any { it.node == id + TUNNEL_TWIN } == true
    /**
     * برچسب کانفیگ‌های یک سرور: کانفیگ تانل «تانل» (یا اسمی که ادمین در پنل برایش گذاشته)، کانفیگ اصلیِ
     * سروری که تانل هم دارد «مستقیم»؛ null اگر آن سرور فقط یکی دارد.
     */
    fun tunnelTag(id: String): String? = when {
        isTunnelTwin(id) -> {
            // اسم‌هایی که خود پنل داده (nodeName حالا «کشور · شهر» است و برای هر دو یکی است)
            fun panelName(x: String) = account?.configs?.firstOrNull { it.node == x }?.nodeName?.trim().orEmpty()
            val n = panelName(id)
            val p = panelName(parentOf(id))
            // اسم فنی تانل (مثل Game-FEC یا KCP) به کاربر نشان داده نمی‌شود
            n.takeIf { it.isNotBlank() && it != id && it != p && it != "$p (تانل)" && !TECH_NAME.containsMatchIn(it) } ?: tr("تانل")
        }
        hasTwin(id) -> tr("مستقیم")
        else -> null
    }
    /**
     * برچسب یک کانفیگ: امنزیای سروری که تانل جدا ندارد از روی Endpoint خودش «تانل» یا «مستقیم» است؛ کانفیگ اصلی
     * پروتکل‌های دیگر که پنل گفته به آدرس ایران می‌رود «تانل»؛ بقیه برچسب tunnelTag را می‌گیرند.
     */
    fun cfgTag(id: String, p: String): String? = when {
        p == "amneziawg-direct" -> tr("مستقیم")
        p == "amneziawg" && !isTunnelTwin(id) -> tr("تانل")
        isTunnelTwin(id) -> tunnelTag(id)
        // پنل ۳.۹.۵ به بعد می‌گوید کانفیگ اصلی هر پروتکل به آدرس ایران می‌رود یا به خود سرور
        account?.viaProto?.get(id)?.get(p) == "tunnel" -> tr("تانل")
        // WireGuard مستقیم پنل ۳.۵۷ (با بسته‌های Jc قبل از دست دادن؛ فقط اپ کانکی)
        p == "wireguard" && account?.viaProto?.get(id)?.get(p) == "direct" -> tr("مستقیم")
        else -> tunnelTag(id)
    }

    /** نوع یک لینک Xray («VLESS XHTTP»، «Trojan») از اسمی که پنل داده؛ null برای پروتکل‌های دیگر */
    fun xrayKind(id: String, p: String): String? {
        if (p != "xray") return null
        val n = account?.xrayById?.get(id)?.name ?: return null
        return n.substringAfterLast('·').trim().removeSuffix("(تانل)").trim().takeIf { it.isNotEmpty() && it.length <= 24 && it.none { c -> c in '\u0600'..'\u06FF' } }
    }

    /**
     * راه یک کانفیگ: «tunnel» (از آدرس ایران) یا «direct» (مستقیم به خود سرور). کانفیگ دوم هر سرور
     * (@tunnel) و AmneziaWG تانل همیشه تانل‌اند؛ بقیه را پنل ۳.۹.۵ با via_proto می‌گوید. پنل قدیمی: وایرگارد تانل
     * (مستقیم در ایران وصل نمی‌شود)، بقیه مستقیم.
     */
    fun cfgSide(id: String, p: String): String = when {
        isTunnelTwin(id) -> "tunnel"
        p == "amneziawg-direct" -> "direct"
        p == "amneziawg" -> "tunnel"
        // Xray: همان چیزی که پنل گفته (via)؛ پنل قدیمی: کپی تانل اسمش «🇮🇷→…» (۳.۳۹) یا «… (تانل)» (قدیمی‌تر) است
        p == "xray" -> account?.xrayById?.get(id)?.let { x ->
            x.via.ifBlank { if (xrayTunnelName(x.name)) "tunnel" else "direct" }
        } ?: "direct"
        else -> account?.viaProto?.get(id)?.get(p) ?: if (p == "wireguard") "tunnel" else "direct"
    }

    /**
     * ردیف یک لینک Xray: «group» پنل؛ اگر پنل نداد، اسم لینک بی نشانه‌ی تانل («🇮🇷→» اول یا «(تانل)» آخر)، پس کپی تانل و
     * مستقیم همان لینک یک ردیف می‌شوند.
     */
    fun xrayGroup(id: String): String {
        val x = account?.xrayById?.get(id) ?: return id
        return x.group.ifBlank {
            x.name.trim().removeSuffix("(تانل)").trim()
                .let { n -> if (n.startsWith(IR_FLAG)) n.removePrefix(IR_FLAG).trimStart('→', ' ') else n }
                .ifBlank { id }
        }
    }

    /** سنجش‌ها پله‌پله: هر PING_GAP_MS یکی شروع می‌شود و حداکثر PING_BATCH با هم */
    private suspend fun <T, R> staggered(list: List<T>, f: suspend (T) -> R): List<R> {
        val gate = kotlinx.coroutines.sync.Semaphore(PING_BATCH)
        return kotlinx.coroutines.coroutineScope {
            list.mapIndexed { i, c ->
                async {
                    kotlinx.coroutines.delay(i * PING_GAP_MS)
                    gate.acquire()
                    try { f(c) } finally { gate.release() }
                }
            }.awaitAll()
        }
    }

    /** شهر خروجی سرور (کانفیگ تانل: شهر سرور اصلی) */
    fun cityOf(id: String): String? = nodeCity[id] ?: nodeCity[parentOf(id)]

    /** پینگ واقعی چند کانفیگ با هم (Probe)؛ نتیجه در pings هم ذخیره می‌شود */
    private suspend fun pingMany(list: List<Pair<String, String>>): Map<Pair<String, String>, Long?> {
        val res = staggered(list) { c -> c to probe(c.first, c.second) }
        res.forEach { (c, v) -> pings["${c.first}/${c.second}"] = v ?: -1L }
        return res.toMap()
    }

    /** کانفیگ‌های یک خانواده‌ی گیم (KANKI MIX، Amnezia، WireGuard) روی همه‌ی سرورها */
    fun gameConfigs(family: String): List<Pair<String, String>> {
        val a = account ?: return emptyList()
        val protos = Modes.familyProtos(family)
        return a.configs.map { it.node }.distinct().flatMap { nd -> protos.filter { hasCfg(nd, it) }.map { nd to it } }
    }

    /**
     * گیمینگ: خانواده‌ی پروتکل (KANKI MIX، Amnezia، WireGuard) با سرور انتخابی (قفل؛ هیچ‌وقت بی‌صدا عوض
     * نمی‌شود)، یا «سریع‌ترین سرور» همان خانواده (کم‌پینگ‌ترین؛ اگر وصل نشد، بعدی؛ حداکثر سه تلاش).
     * پروتکلی که از تب سرورها انتخاب شده (مثلاً Hysteria2) هم مستقیم همان وصل می‌شود.
     */
    suspend fun connectGame() {
        netName = Modes.networkName(ctx)
        val fam = Modes.familyOf(gameProto)
        val list = if (gameAuto) {
            val all = gameConfigs(fam ?: "kankimix")
            if (all.isEmpty()) {
                error = trf("%s در اشتراک شما نیست. از «گیمینگ» پروتکل دیگری انتخاب کنید.", familyTitle(fam ?: "kankimix"))
                return
            }
            // «بهترین سرور برای بازی»: هر دو راه (تانل و مستقیم) با هم سنجیده می‌شوند؛ کاربر راه خاص را از فهرست خودش برمی‌دارد
            val routed = all
            tryStep = "سنجش پینگ…"
            val m = pingMany(routed)
            // پینگ واقعی است: کانفیگی که جواب نداد واقعاً وصل نمی‌شود و امتحانش فقط معطلی است
            // (هر تلاش ناموفق ۱۲ تا ۲۵ ثانیه). فقط اگر هیچ‌کدام جواب نداد، دو تای اول امتحان می‌شوند.
            val alive = routed.filter { (m[it] ?: -1L) > 0 }.sortedBy { m[it] }
            if (alive.isEmpty()) routed.take(2) else {
                // چهار کم‌پینگ‌ترین با پینگ، لرزش و افت سنجیده می‌شوند (امتیاز = پینگ + لرزش×۳ + افت×۲۰)
                tryStep = "سنجش لرزش و افت…"
                val sc = gameScores(alive.take(4))
                val ranked = alive.take(4).sortedBy { sc[it] ?: ((m[it] ?: 99_999L) + 10_000.0) } + alive.drop(4)
                ranked.take(3)
            }
        } else {
            val n = gameNode
            if (n == null || !hasCfg(n, gameProto)) {
                error = trf("%s روی این سرور نیست. از «گیمینگ» دوباره انتخاب کنید.", protoTitle(gameProto))
                return
            }
            listOf(n to gameProto)
        }
        val ok = connectChain(list) { c -> nodeName(c.first) + " · " + protoTitle(c.second) }
        // خطای دقیق‌تر خود اتصال (مثلاً «بازی‌ای انتخاب نشده») جای خود را به این پیام کلی نمی‌دهد
        if (!ok && wantTry && !gameAuto && error == null) {
            error = trf("اتصال با %s برقرار نشد. سرور یا پروتکل دیگری انتخاب کنید یا «هوشمند» را بزنید.", protoTitle(gameProto) + " · " + nodeName(gameNode ?: ""))
        }
    }

    /** راه یک کانفیگ گیم: «tunnel» (از سرور ایران) یا «direct» (مستقیم تا سرور خارج) */
    fun gameVia(n: String, p: String): String = when {
        isTunnelTwin(n) -> "tunnel"
        p == "amneziawg-direct" -> "direct"
        p == "amneziawg" -> account?.awg?.get(n)?.via ?: "tunnel"
        else -> account?.viaProto?.get(n)?.get(p)?.takeIf { it == "tunnel" } ?: "direct"
    }

    /**
     * امتیاز گیمینگ هر کانفیگ (Modes.gameScore) برای همه‌ی پروتکل‌های گیمینگ: AmneziaWG/WireGuard (۸ دست‌دادن)،
     * KANKI MIX (۱۲ پینگ هسته)، Hysteria2 (۴ پینگ هسته). کانفیگی که سنجیده نشد با همان پینگ.
     */
    private suspend fun gameScores(list: List<Pair<String, String>>): Map<Pair<String, String>, Double?> = withContext(Dispatchers.IO) {
        val net = Probe.underlying(ctx)
        kotlinx.coroutines.coroutineScope {
            // ۱.۴۲: کانفیگ‌های یک کلید (مستقیم و تانل همان سرور) پشت هم سنجیده می‌شوند، نه هم‌زمان: دست‌دادن‌های هم‌زمان یک کلید از دو
            // راه، سرور WireGuard را به «تکرار» و «سیل» می‌انداخت (جواب نمی‌داد یا دیر می‌داد) و پایداری و پینگ غلط درمی‌آمد
            // ۱.۴۵: پله‌پله، هر ۲۰۰ میلی‌ثانیه یک گروه و حداکثر ۳ گروه با هم
            val gate = kotlinx.coroutines.sync.Semaphore(PING_BATCH)
            list.groupBy { peerOf(it.first, it.second) }.values.toList().mapIndexed { gi, group ->
                async { kotlinx.coroutines.delay(gi * PING_GAP_MS); gate.acquire(); try { group.map { c ->
                    c to runCatching {
                        val l = account?.configs?.firstOrNull { it.node == c.first && it.protocol == c.second } ?: return@runCatching null
                        // کانفیگی که همین الان وصل است دوباره دست نمی‌دهد (سرور اتصال زنده را به سوکت آزمایش می‌برد)
                        val live = activeKey
                        val mine = live != null && vstate != VState.OFF && peerOf(c.first, c.second) == peerOf(live.substringBefore("|"), live.substringAfter("|"))
                        val series = if (mine) null else when (c.second) {
                            // ۲۰ بسته: یک بسته‌ی گم‌شده ۵٪ است، نه ۱۳٪ (با ۸ بسته یک بسته‌ی شانسی «ضعیف» نشان می‌داد)
                            "amneziawg", "amneziawg-direct", "wireguard" -> Probe.wgSeries(net, fetchConfig(l), 20, 60)
                            "kankimix" -> Probe.kmixSeries(net, fetchConfig(l), 20, 40)
                            // Hysteria2: هر پینگ یک دست‌دادن کامل خود هسته است (سنگین‌تر)، پس چهار بار پشت هم
                            "hysteria2" -> fetchConfig(l).let { t -> List(4) { Probe.hysteria(ctx, net, t) } }
                            else -> null
                        }
                        val q = series?.let { Modes.gameQ(it) }
                        if (series != null) gameSeries["${c.first}/${c.second}"] = series
                        if (q != null) gameQ["${c.first}/${c.second}"] = q
                        q?.score ?: pings["${c.first}/${c.second}"]?.takeIf { it > 0 }?.toDouble()
                    }.getOrNull()
                } } finally { gate.release() } }
            }.awaitAll().flatten().toMap()
        }
    }

    /** آخرین سری خام سنجش گیمینگ هر کانفیگ (برای تست زنده) */
    val gameSeries = java.util.concurrent.ConcurrentHashMap<String, List<Long?>>()

    /** پایداری هر کانفیگ گیمینگ («node/proto»): افت و لرزش آخرین سنجش، برای برچسب زیر هر خانه‌ی پنل گیمینگ */
    val gameQ = mutableStateMapOf<String, Modes.GameQ>()
    private val familyMeasured = HashMap<String, Long>()

    /**
     * با باز شدن یک پروتکل در پنل گیمینگ، همه‌ی کانفیگ‌هایش (تانل و مستقیم) با یک سری بسته‌ی واقعی سنجیده می‌شوند تا زیر هر
     * خانه «پایدار / متوسط / ضعیف» و درصد افت دیده شود. بعد از «تست پینگ همه» تا با هم دست ندهند؛ هر پروتکل حداکثر دقیقه‌ای یک بار.
     */
    fun measureFamily(f: String) {
        val now = System.currentTimeMillis()
        if (now - (familyMeasured[f] ?: 0L) < 60_000) return
        familyMeasured[f] = now
        bg.launch {
            kotlinx.coroutines.delay(600)
            while (pingAllUi.running) kotlinx.coroutines.delay(200)
            val list = gameConfigs(f)
            if (list.isNotEmpty()) gameScores(list)
        }
    }

    fun familyTitle(f: String) = when (f) { "kankimix" -> "KANKI MIX"; "hysteria2" -> "Hysteria2"; "amnezia" -> "Amnezia"; else -> "WireGuard" }

    /**
     * ضد فیلتر. خودکار با «اولویت Xray» (پیش‌فرض): فقط اینباندهای Xray، کمترین پینگ اول؛ بدون آن تیک:
     * همه‌ی راه‌ها (Xray، AmneziaWG مستقیم و تانل، …) با هم به ترتیب پینگ. آخرین راهی که روی همین
     * اینترنت وصل شد، دفعه‌ی بعد اول امتحان می‌شود.
     * دستی: فقط همان اینباند Xray، یا AmneziaWG همان کشور (اول مستقیم، بعد تانل).
     */
    suspend fun connectFilter() {
        netName = Modes.networkName(ctx)
        val a = account ?: return
        if (!filterAuto) {
            val p = filterProto
            val n = filterNode
            val list = when {
                p.startsWith("xray-") -> listOf(p to "xray").filter { hasCfg(it.first, "xray") }
                // یک سرور Amnezia مشخص از پنل ضد فیلتر (تانل یا مستقیم): دقیقاً همان
                // یک سرور مشخص از پنل ضد فیلتر (Amnezia تانل یا مستقیم، WireGuard، Hysteria2): دقیقاً همان
                n != null && p in FILTER_PICK -> listOf(n to p).filter { hasCfg(it.first, it.second) }
                n != null -> listOf(n to "amneziawg-direct", n to "amneziawg").filter { hasCfg(it.first, it.second) }
                else -> emptyList()
            }
            if (list.isEmpty()) { error = "گزینه‌ی انتخابی ضد فیلتر در اشتراک شما نیست. آن را نگه دارید و دوباره انتخاب کنید."; return }
            val ok = connectChain(list) { c -> nodeName(c.first) }
            if (!ok && wantTry) error = trf("اتصال با %s برقرار نشد. گزینه‌ی دیگری انتخاب کنید یا «هوشمند» را بزنید.", nodeName(list.first().first))
            return
        }
        val nodes = a.configs.map { it.node }.distinct()
        val xray = nodes.filter { hasCfg(it, "xray") }.map { it to "xray" }
        val direct = nodes.filter { hasCfg(it, "amneziawg-direct") }.map { it to "amneziawg-direct" }
        val tunnel = listOf("amneziawg", "hysteria2", "wireguard").flatMap { p -> nodes.filter { hasCfg(it, p) }.map { it to p } }
        // تیک‌های پنل ضد فیلتر: Xray (پیش‌فرض روشن) و Amnezia (همه‌ی راه‌ها)؛ کمترین پینگ اول
        val pool = (if (filterUseX) xray else emptyList()) + (if (!filterXray) direct + tunnel else emptyList())
        if (pool.isEmpty()) {
            error = if (filterXray && (direct + tunnel).isNotEmpty())
                "اشتراک شما Xray ندارد. «ضد فیلتر» را نگه دارید و تیک Amnezia را بزنید."
            else "کانفیگی برای اتصال پیدا نشد. اشتراک را بروز کنید."
            return
        }
        tryStep = "سنجش راه‌ها…"
        val m = pingMany(pool)
        fun ok(c: Pair<String, String>) = (m[c] ?: -1L) > 0
        val ranked = pool.filter { ok(it) }.sortedBy { m[it] ?: 99_999L }
        val remembered = prefs.getString(memKey(KMode.FILTER), null)?.split("|")?.takeIf { it.size == 2 }
            ?.let { it[0] to it[1] }?.takeIf { it in pool && ok(it) }
        // کانفیگ بی‌جواب (پینگ واقعی) فقط وقتی امتحان می‌شود که هیچ‌کدام جواب نداده باشد
        val list = (listOfNotNull(remembered) + ranked.take(5) + (if (ranked.isEmpty()) pool.take(2) else emptyList())).distinct().take(7)
        val done = connectChain(list) { c -> nodeName(c.first) + " · " + protoTitle(c.second) }
        if (done) prefs.edit().putString(memKey(KMode.FILTER), node + "|" + proto).apply()
        else if (wantTry) error = if (filterXray) "هیچ اینباند Xray وصل نشد. «ضد فیلتر» را نگه دارید و تیک Amnezia را بزنید یا «هوشمند» را بزنید."
            else "هیچ راهی وصل نشد. اینترنت را بررسی کنید یا «هوشمند» را بزنید."
    }

    /** انتخاب در تب سرورها: همان سرور و پروتکل در حالت مناسبش قفل می‌شود */
    fun lockFromServers(id: String, p: String) {
        node = id
        selectProto(p)
        when {
            p == "xray" -> { setFilter(false, id, null); pickMode(KMode.FILTER) }
            // در حالت ضد فیلتر، AmneziaWG (مستقیم/تانل) هم انتخاب دستی همین حالت است
            mode == KMode.FILTER && p in FILTER_PICK -> setFilter(false, p, id)
            // Hysteria2 فقط در ضد فیلتر است (گیمینگ: KANKI MIX، WireGuard، AmneziaWG)
            p == "hysteria2" -> { setFilter(false, p, id); pickMode(KMode.FILTER) }
            // KANKI MIX فقط گیمینگ است؛ WireGuard و AmneziaWG بیرون از ضد فیلتر هم انتخاب دستی گیمینگ‌اند
            else -> { setGame(false, p, id); pickMode(KMode.GAME) }
        }
    }

    /** «یک کلیک تا کانفیگ»: کانفیگ انتخابی قفل و (بعد از گرفتن اجازه‌ی VPN) به همان وصل می‌شود */
    fun pickFromServers(id: String, p: String) {
        if (vstate == VState.CONNECTING || smartBusy) return
        lockFromServers(id, p)
        error = null; errorDetail = null
        tab = KTab.HOME
        launchConnect(reconnect = true) { if (mode == KMode.FILTER) connectFilter() else connectGame() }
    }

    /** مسیر یک سرور DNS برای نمایش: ریلی داخل ایران (از تانل پنل به خروجی) یا خروجی مستقیم */
    fun dnsRoute(s: DnsServer?): String? = when {
        s == null -> null
        s.role == "relay" -> "تانل"
        else -> "مستقیم"
    }

    /** موتور DNS اگر وسط کار به سرور دیگری رفت (ریلی ⇄ مستقیم)، همان نشان داده شود */
    fun syncDnsActive() {
        val ip = KankiDns.activeIp ?: return
        val cur = dnsActive ?: return
        if (cur.ip == ip) return
        account?.dns?.servers?.firstOrNull { it.ip == ip }?.let { dnsActive = it }
    }

    /**
     * حالت DNS: ثبت IP و بالا آوردن VPN کوچکِ DNS. هر دو نوع سرور پشتیبانی می‌شود:
     * «relay» (سرور داخل ایران که از تانل مخفی پنل به خروجی خارج می‌رود) و «exit» (خارج، مستقیم).
     * اول ریلی‌ها (به ترتیب سرعت)، بعد خروجی‌های مستقیم؛ موتور اگر سرور فعلی جواب نداد خودش سراغ بعدی می‌رود.
     * اگر کاربر سرور خاصی انتخاب کرده باشد و جواب بدهد، همان اول است.
     */
    suspend fun connectDns() {
        // بی DNS (پلن عوض شد یا پنل سروری ندارد): وصل‌کردن دوباره‌ی پس‌زمینه بی‌صدا تمام می‌شود؛ پیام فقط با لمس کاربر می‌آید
        val info = account?.dns ?: run { if (vstate == VState.CONNECTING) vstate = VState.OFF; return }
        error = null
        // Private DNS اندروید روی سرور دیگری است: DNS کانکی دور زده می‌شود؛ به‌جای «وصل» بی‌اثر، دلیلش گفته می‌شود
        KankiDns.strictPrivateDns(ctx, info.servers)?.let { host ->
            if (vstate == VState.CONNECTING) vstate = VState.OFF
            error = "Private DNS گوشی روشن است؛ برای DNS کانکی آن را در تنظیمات اندروید «خودکار» یا «خاموش» کنید"
            errorDetail = "dns-private: $host"
            return
        }
        vstate = VState.CONNECTING
        try {
            val order = KankiDns.ordered(info, dnsPick.ifBlank { null })
            // همه همزمان ثبت می‌شوند (آدرس ثبت HTTP روی خود IP هر سرور)
            val reg = withContext(Dispatchers.IO) {
                kotlinx.coroutines.coroutineScope { order.map { s -> async { s to KankiDns.register(s) } }.awaitAll() }
            }
            val ok = reg.filter { it.second != null }
            fun fastest(l: List<Pair<DnsServer, Long?>>) = l.sortedBy { it.second ?: Long.MAX_VALUE }.map { it.first }
            val ranked = (ok.filter { it.first.id == dnsPick && dnsPick.isNotBlank() }.map { it.first } +
                fastest(ok.filter { it.first.role == "relay" }) + fastest(ok.filter { it.first.role != "relay" })).distinct()
            val best = ranked.firstOrNull() ?: throw IllegalStateException("no DNS server answered the registration")
            // بقیه‌ی سرورها (حتی آن‌هایی که الان ثبت نشدند) به ترتیب ریلی ← مستقیم برای جابه‌جایی خودکار می‌مانند
            val fallback = ranked + order.filter { it !in ranked }.sortedBy { if (it.role == "relay") 0 else 1 }
            // DNS برای همه‌ی برنامه‌هاست (انتخاب برنامه در حالت DNS برداشته شد)
            val text = applyExcluded(KankiDns.wrap(fallback), excluded.toSet())
            if (!wantTry) throw IllegalStateException("cancelled")
            withContext(Dispatchers.IO) { VpnEngine.up(ctx, text); if (!wantTry) { VpnEngine.down(ctx); throw IllegalStateException("cancelled") } }
            val alive = withContext(Dispatchers.IO) { awaitHandshake(6000) }
            if (!alive) throw IllegalStateException("no internet after DNS mode")
            if (!wantTry) throw IllegalStateException("cancelled")
            dnsActive = best
            vstate = VState.ON
            wantOn = true
            LastConfig.save(ctx, text, "🛡 " + best.name.ifBlank { "Kanki DNS" } + " · " + tr(dnsRoute(best) ?: "رفع تحریم"))
            startNotif()
        } catch (e: Exception) {
            // «قطع» وسط اتصال: کار لغو شده، پس بدون NonCancellable همین down هم اجرا نمی‌شد و VPN وصل می‌ماند
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { VpnEngine.down(ctx) }
            vstate = VState.OFF
            dnsActive = null
            // پیشنهاد وصل شدن به VPN داده نمی‌شود؛ فقط پشتیبانی
            if (wantTry) {
                error = "DNS وصل نشد؛ مشکلی پیش آمده، با پشتیبانی تماس بگیرید"
                errorDetail = "dns: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private var lastNet: android.net.Network? = null

    /** true یعنی کاربر خودش وصل کرده و باید وصل بماند (برای بازاتصال خودکار) */
    private var wantOn = false
    private var autoRetries = 0
    /** آخرین خواندن صفحه‌ی اشتراک از شبکه بود یا از نسخه‌ی ذخیره‌شده */
    @Volatile private var lastFromCache = false
    /** چرا آخرین خواندن صفحه‌ی اشتراک از پنل ناموفق بود (null = موفق) */
    @Volatile private var lastError: PanelError? = null
    /** ۱.۴۵: اشتراک و کانفیگ‌ها تا ۴ ساعت از حافظه‌ی گوشی (رمزشده) خوانده می‌شوند؛ پنل فقط بعد از آن، با «بروزرسانی» دستی یا با کد تازه */
    private val syncIntervalMs = 4L * 60 * 60 * 1000

    // ---------------- ربات راهنما
    /** آموزش قدم‌به‌قدم یک بار دیده شده؟ (بار اول خودکار نشان داده می‌شود) */
    var guideDone: Boolean
        get() = prefs.getBoolean("guideDone", false)
        set(v) { prefs.edit().putBoolean("guideDone", v).apply() }
    /** نکته‌ی اول هر تب (سرورها، تست، تنظیمات) دیده شده؟ */
    val tipsSeen = mutableStateMapOf<String, Boolean>().apply {
        listOf("servers", "test", "settings").forEach { put(it, prefs.getBoolean("tip_$it", false)) }
    }
    fun markTip(k: String) { tipsSeen[k] = true; prefs.edit().putBoolean("tip_$k", true).apply() }
    /** پیام‌های ربات که کاربر در همین اجرا بسته است */
    val dismissed = androidx.compose.runtime.mutableStateListOf<String>()
    /** شناسه‌ی آخرین پیام ادمین که کاربر بسته؛ ذخیره می‌شود تا بعد از باز کردن دوباره‌ی برنامه برنگردد */
    var closedNotice by mutableStateOf(prefs.getString("notice_closed", null))
        private set
    fun closeNotice(id: String) { closedNotice = id; prefs.edit().putString("notice_closed", id).apply() }

    // ---------------- تونل‌زنی انتخابی: برنامه‌هایی که از VPN رد نمی‌شوند
    val excluded = androidx.compose.runtime.mutableStateListOf<String>().apply {
        addAll(prefs.getStringSet("excluded", emptySet()) ?: emptySet())
    }
    fun toggleExcluded(pkg: String) {
        if (pkg in excluded) excluded.remove(pkg) else excluded.add(pkg)
        prefs.edit().putStringSet("excluded", excluded.toSet()).apply()
    }

    // ---------------- انتخاب هوشمند بهترین سرور
    data class SmartRow(val node: String, val proto: String, val title: String, val flag: String, val ping: Long, val jitter: Long)
    val smartRows = androidx.compose.runtime.mutableStateListOf<SmartRow>()
    var smartBusy by mutableStateOf(false)
    /** پنل کوچک انتخاب هوشمند باز است؟ (بعد از اتصال موفق خودکار بسته می‌شود) */
    var smartOpen by mutableStateOf(false)
    /** پیشرفت سنجش: چند تا از چند تا */
    var smartDone by mutableStateOf(0)
    var smartTotal by mutableStateOf(0)
    /** متن مرحله‌ی فعلی پنل */
    var smartStatus by mutableStateOf("")
    /** ردیفی که الان به آن وصل می‌شود («node|proto») */
    var smartCurrent by mutableStateOf<String?>(null)

    /** پینگ و جیتر همه‌ی کانفیگ‌ها را می‌سنجد؛ نتیجه به ترتیب کیفیت */
    /** پروتکل‌های فقط گیمینگ: نه در هوشمند، نه در ضد فیلتر خودکار */
    private val GAME_ONLY = setOf("kankimix")
    /** پروتکل‌هایی که پاپ‌آپ ضد فیلتر با سرور مشخص وصل می‌کند (Xray جدا، با شناسه‌ی اینباندش) */
    private val FILTER_PICK = setOf("amneziawg-direct", "amneziawg", "wireguard", "hysteria2")
    /** ۱.۴۱: هوشمند فقط پروتکل‌های ضد فیلتر را می‌سنجد و وصل می‌کند؛ هیچ‌وقت سرورها و پروتکل‌های گیمینگ (KANKI MIX) */
    private val SMART_PROTOS = setOf("xray", "amneziawg-direct", "amneziawg", "wireguard", "hysteria2")

    /**
     * «هوشمند»: پنل کوچکی باز می‌شود، پینگ همه‌ی کانفیگ‌ها (Xray، AmneziaWG تانل و مستقیم، WireGuard،
     * Hysteria2) گرفته می‌شود، به کمترین پینگ وصل می‌شود و بعد از اتصال موفق پنل خودش بسته می‌شود.
     * اگر بهترین واقعاً وصل نشد، بعدی امتحان می‌شود (فقط حالت‌های خودکار اجازه‌ی عوض کردن دارند).
     */
    fun smartConnect() {
        if (smartBusy) return
        // پنل بعد از گرفتن اجازه‌ی VPN باز می‌شود (اگر کاربر رد کرد، پنل باز نمی‌ماند)
        val go: () -> Unit = {
            if (!smartBusy) {
                // ۱.۴۱: سنجش در پس‌زمینه؛ فهرست متنی روی نقشه باز نمی‌شود (حلقه‌ی دور دکمه‌ی هوشمند می‌چرخد)
                smartOpen = false
                smartBusy = true
                smartRows.clear()
                smartDone = 0; smartTotal = 0; smartCurrent = null
                smartStatus = "سنجش پینگ همه‌ی سرورها…"
                error = null; errorDetail = null
                runExclusive { runSmart() }
            }
        }
        val ask = requestVpn
        if (ask != null) ask(go) else go()
    }

    /**
     * دکمه‌ی اصلی در طول «هوشمند» آرام و ثابت «در حال اتصال» می‌ماند: شکست یک کاندیدا آن را لحظه‌ای «قطع» نشان نمی‌دهد
     * (فقط پایان کل کار، یا لغو کاربر)
     */
    @Volatile private var holdConnecting = false

    /** «هوشمند»: مهلت دست دادن هر کاندیدا (سرور سالم در ۱ تا ۲ ثانیه جواب می‌دهد؛ ۱۲ ثانیه‌ی اتصال دستی برای این‌جا زیاد است) */
    private val SMART_HANDSHAKE_MS = 6000L

    /**
     * «هوشمند» در چهار مرحله (SmartStages): Xray (ضد فیلتر)، Amnezia، Hysteria2، WireGuard. در هر مرحله همه‌ی کاندیداها
     * هم‌زمان (حداکثر ۱ ثانیه) سنجیده می‌شوند؛ اولین با پینگ خوب (≤ ۳۰۰) همان لحظه وصل می‌شود و بقیه لغو. وصل یعنی جواب واقعی
     * از داخل تونل در ۶ ثانیه؛ وگرنه کاندیدای خوب بعدی همان مرحله، بعد مرحله‌ی بعد. KANKI MIX هرگز.
     */
    private suspend fun runSmart() {
        pickMode(KMode.SMART)
        smartLock = true
        try {
            if (vstate != VState.OFF) disconnect()
            wantTry = true
            holdConnecting = true
            vstate = VState.CONNECTING
            val a = account ?: return
            val cands = a.configs.map { it.node }.distinct().flatMap { n ->
                (available(n, "tunnel") + available(n, "direct")).distinct()
                    .filter { p -> p in SMART_PROTOS && p !in GAME_ONLY && infos["$n/$p"]?.host?.let { it != "—" } == true }
                    .map { p -> n to p }
            }
            val stages = SmartStages.group(cands) { it.second }
            smartTotal = stages.size
            smartDone = 0
            if (stages.isEmpty()) { error = "هیچ سروری برای اتصال هوشمند پیدا نشد."; return }
            // یک کاندیدا: وصل با مهلت کوتاه دست دادن (۶ ثانیه)؛ «وصل» یعنی جواب واقعی از داخل تونل آمده
            suspend fun tryOne(c: Pair<String, String>, ping: Long): Boolean {
                if (!wantTry) return false
                pings["${c.first}/${c.second}"] = ping
                val title = "${placeName(c.first)} · ${protoTitle(c.second)}"
                smartRows.clear()
                smartRows.add(SmartRow(c.first, c.second, title, flagEmoji(isoOfNode(c.first)) ?: "🌐", ping, 0))
                smartCurrent = c.first + "|" + c.second
                smartStatus = trf("اتصال به %s…", title)
                node = c.first
                selectProto(c.second)
                connect(quiet = true, chained = true, handshakeMs = SMART_HANDSHAKE_MS)
                if (vstate == VState.ON) { smartStatus = trf("وصل شد: %s", title); return true }
                vstate = VState.CONNECTING
                wantTry = true
                return false
            }
            // به ترتیب Xray، Amnezia، Hysteria2، WireGuard: اولین سرور با پینگ خوب (≤ ۳۰۰) همان لحظه وصل می‌شود؛ اگر مرحله‌ای
            // جواب خوب نداشت یا وصل نشد، مرحله‌ی بعد. اگر هیچ‌جا پینگ خوب نبود، سریع‌ترین جواب کل سنجش.
            var fallback: Pair<Pair<String, String>, Long>? = null
            for ((i, st) in stages.withIndex()) {
                if (!wantTry) return
                val (stage, list) = st
                smartStatus = trf("سنجش %s…", when (stage) { "xray" -> "Xray"; "amnezia" -> "Amnezia"; "hysteria2" -> "Hysteria2"; else -> "WireGuard" })
                val res = SmartStages.scan(list) { (n, p) -> probe(n, p, store = false) }
                smartDone = i + 1
                if (!wantTry) return
                res.forEach { (c, ms) -> pings["${c.first}/${c.second}"] = ms }
                val good = res.filter { it.second <= SmartStages.GOOD_PING }
                res.firstOrNull { it.second > SmartStages.GOOD_PING }?.let { b -> val f = fallback; if (f == null || b.second < f.second) fallback = b }
                for ((c, ms) in good.take(2)) if (tryOne(c, ms)) return
            }
            fallback?.let { (c, ms) -> if (tryOne(c, ms)) return }
            if (wantTry && vstate != VState.ON) error = "هیچ سروری جواب نداد. اینترنت را بررسی کنید."
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "انتخاب هوشمند ناموفق بود، دوباره امتحان کنید"
        } finally {
            holdConnecting = false
            if (vstate == VState.CONNECTING) {
                withContext(kotlinx.coroutines.NonCancellable) { VpnEngine.down(ctx) }
                vstate = VState.OFF
            }
            smartBusy = false
            smartOpen = false
            smartCurrent = null
        }
    }

    // ---------------- نوتیفیکیشن ثابت با سرعت لحظه‌ای
    private var notifJob: kotlinx.coroutines.Job? = null
    private fun startNotif() {
        if (notifJob?.isActive == true) return
        notifJob = bg.launch {
            var last: Pair<Long, Long>? = null
            while (VpnEngine.isUp(ctx)) {
                val s = VpnEngine.stats(ctx)
                var rx = 0L; var tx = 0L
                if (s != null) { last?.let { rx = (s.first - it.first).coerceAtLeast(0); tx = (s.second - it.second).coerceAtLeast(0) }; last = s }
                val sec = ((System.currentTimeMillis() - VpnEngine.connectedAt) / 1000).coerceAtLeast(0)
                val time = String.format(java.util.Locale.US, "%02d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60)
                if (screenOn()) KankiNotif.show(ctx, LastConfig.title(ctx), "↓ ${formatBytes(rx)}/s   ↑ ${formatBytes(tx)}/s   ·   $time")
                kotlinx.coroutines.delay(2000)
            }
            KankiNotif.hide(ctx)
        }
    }

    /** هماهنگی وضعیت با دکمه‌ی منوی کشویی و نوتیفیکیشن */
    private fun watchState() {
        bg.launch {
            while (true) {
                kotlinx.coroutines.delay(2000)
                if (realTesting || vstate == VState.CONNECTING) continue
                val up = VpnEngine.isUp(ctx)
                if (vstate == VState.ON && !up) {
                    vstate = VState.OFF; ping = null; KankiNotif.hide(ctx)
                    // هسته‌ی Hysteria2 خودش مرده؛ حداکثر ۳ بار خودکار دوباره وصل می‌شود
                    if (HyEngine.crashed && wantOn && autoRetries < 3) {
                        HyEngine.crashed = false
                        autoRetries++
                        runExclusive { wantTry = true; connect() }
                    }
                }
                else if (vstate == VState.OFF && up) {
                    if (VpnEngine.connectedAt == 0L) VpnEngine.markConnected()
                    vstate = VState.ON
                    wantOn = true   // اتصالی که از بیرون برنامه (کاشی/نوتیفیکیشن) برقرار شده هم زیر نظر باشد
                    startNotif()
                }
            }
        }
    }

    /** وقتی شبکه عوض شد (وای‌فای ⇄ دیتا) و تونل جواب نداد، خودکار دوباره وصل می‌شود */
    private fun watchNetwork() {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val req = android.net.NetworkRequest.Builder()
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching {
            cm.registerNetworkCallback(req, object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    val prev = lastNet
                    lastNet = network
                    if (prev == null || prev == network) return
                    // KANKI MIX سوکت‌هایش را فوراً روی شبکه‌ی تازه می‌سازد؛ بازی قطع نمی‌شود
                    if (HyEngine.kmix) KmixCore.reconnect()
                    bg.launch {
                        kotlinx.coroutines.delay(2500)
                        if (vstate != VState.ON) return@launch
                        val alive = withContext(Dispatchers.IO) { RealPing.once() != null || RealPing.once() != null }
                        if (!alive) revive()
                    }
                }

                // شبکه‌ی فعلی قطع شد (مثلاً وای‌فای رفت و دیتا ماند): بعد از چند ثانیه سلامت تونل بررسی می‌شود
                override fun onLost(network: android.net.Network) {
                    // شبکه‌ی دوم (مثلاً دیتا وقتی وای‌فای وصل است) رفت: تونل روی آن نبود
                    if (lastNet != null && network != lastNet) return
                    bg.launch {
                        kotlinx.coroutines.delay(3500)
                        if (vstate != VState.ON || !hasUnderlyingNet()) return@launch
                        val alive = withContext(Dispatchers.IO) { RealPing.alive() }
                        if (!alive) revive()
                    }
                }
            })
        }
    }

    @Volatile private var reviving = false
    // اگر کار وصل شدن پیش از شروع لغو شد، finally اجرا نمی‌شود؛ بعد از ۲ دقیقه دوباره اجازه داده می‌شود
    @Volatile private var revivedAt = 0L

    /**
     * قطع و وصل دوباره‌ی تونل (همان سرور و پروتکل)؛ همزمان فقط یک بار، و مثل بقیه‌ی اتصال‌ها از runExclusive،
     * پس اگر کاربر وسطش سرور یا حالت دیگری زد یا قطع کرد، فوراً کنار می‌رود.
     */
    private fun revive() {
        if ((reviving && System.currentTimeMillis() - revivedAt < 120_000) || vstate != VState.ON) return
        reviving = true
        revivedAt = System.currentTimeMillis()
        val wasDns = dnsActive != null
        runExclusive { my ->
            try {
                disconnect()
                // تا سه بار (شبکه‌ی تازه گاهی چند ثانیه طول می‌کشد تا واقعاً اینترنت بدهد)؛ فقط تلاش آخر خطا نشان می‌دهد
                for (k in 1..3) {
                    if (stale(my)) break
                    wantTry = true
                    if (wasDns) connectDns() else connect(quiet = k < 3)
                    if (vstate == VState.ON || !wantTry || stale(my)) break
                    kotlinx.coroutines.delay(2000L * k)
                }
            } finally { reviving = false }
        }
    }

    private fun screenOn(): Boolean =
        runCatching { ctx.getSystemService(android.os.PowerManager::class.java)?.isInteractive ?: true }.getOrDefault(true)

    /**
     * هر ۳۰ ثانیه (فقط وقتی صفحه روشن است، تا باتری و دیتا هدر نرود) از داخل تونل تست می‌کند؛
     * اگر ۲ بار پشت‌سرهم جواب نیامد، دوباره وصل می‌شود. مرگ هسته‌ی Hysteria جدا و فوری شناسایی می‌شود.
     */
    private fun watchHealth() {
        bg.launch {
            var fails = 0
            while (true) {
                kotlinx.coroutines.delay(30_000)
                if (vstate != VState.ON || realTesting || !wantOn || !screenOn()) { fails = 0; continue }
                val ok = withContext(Dispatchers.IO) { RealPing.alive() }
                if (ok) { fails = 0; autoRetries = 0; continue }
                // اگر اصلاً شبکه‌ای زیر تونل نیست (قطعی گوشی)، بازاتصال بی‌فایده است
                if (!hasUnderlyingNet()) { fails = 0; continue }
                fails++
                if (fails >= 2) {
                    fails = 0
                    revive()
                }
            }
        }
    }

    private fun hasUnderlyingNet(): Boolean = runCatching {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return@runCatching true
        cm.allNetworks.any { n ->
            val c = cm.getNetworkCapabilities(n)
            c != null && c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
        }
    }.getOrDefault(true)

    /**
     * وقتی ۴ ساعت از آخرین بروزرسانی گذشت (نه زودتر)، بی‌صدا اشتراک و کانفیگ‌ها را از پنل تازه می‌کند. هیچ درخواستی
     * پیش از آن نمی‌رود: تا همان لحظه صبر می‌کند (اگر پنل جواب نداد، ۱۰ دقیقه بعد دوباره).
     */
    private fun watchSync() {
        bg.launch {
            while (true) {
                val left = syncIntervalMs - (System.currentTimeMillis() - prefs.getLong("last_sync", 0L))
                kotlinx.coroutines.delay(left.coerceIn(60_000L, syncIntervalMs))
                if (!loggedIn || loading || vstate == VState.CONNECTING || realTesting) continue
                if (System.currentTimeMillis() - prefs.getLong("last_sync", 0L) < syncIntervalMs) continue
                silentSync()
                if (System.currentTimeMillis() - prefs.getLong("last_sync", 0L) >= syncIntervalMs) kotlinx.coroutines.delay(10 * 60_000L)
            }
        }
    }

    private suspend fun silentSync() {
        val b = base ?: return
        val c = code ?: return
        // بروزرسانی دستی در جریان است: این دور رد می‌شود (نیم ساعت بعد دوباره)
        if (!syncLock.tryLock()) return
        try { runCatching {
            val a = augment(withContext(Dispatchers.IO) { loadAccount(b, c) })
            if (lastFromCache) return@runCatching   // پنل جواب نداد؛ ساعت ثبت نمی‌شود تا بعداً دوباره تلاش شود
            loadInfos(a, force = true)
            account = a
            if (node == null || a.configs.none { it.node == node }) node = a.configs.firstOrNull()?.node
            if (vstate == VState.OFF) fixProto()
            prefs.edit().putLong("last_sync", System.currentTimeMillis()).putLong("last_usage", System.currentTimeMillis()).apply()
            pruneOld(a)
            locate()
        } } finally { syncLock.unlock() }
    }

    /**
     * هنگام باز شدن برنامه: اگر کمتر از ۳ ساعت از آخرین بروزرسانی گذشته باشد، همه‌چیز از حافظه‌ی گوشی
     * خوانده می‌شود و به پنل درخواستی نمی‌رود. وگرنه (یا بار اول) یک بروزرسانی کامل انجام می‌شود.
     */
    suspend fun startupLoad() {
        val b = base ?: return
        val c = code ?: return
        val fresh = System.currentTimeMillis() - prefs.getLong("last_sync", 0L) < syncIntervalMs
        // نسخه‌ی ذخیره‌شده همیشه اول نشان داده می‌شود (حتی اگر قدیمی باشد): صفحه هیچ‌وقت خالی نمی‌ماند تا اینترنت جواب بدهد
        val html = prefs.getString("subhtml_$c", null)
        val cached = if (html != null) runCatching { augment(SubscriptionApi.parse(html, prefs.getString("subhost_$c", null) ?: b)) }.getOrNull()
            ?.takeIf { it.configs.isNotEmpty() } else null
        if (cached == null) {
            refresh()
            if (pingAfterLoad && account != null) { pingAfterLoad = false; startPingAll() }
            return
        }
        if (account == null) account = cached
        if (node == null || cached.configs.none { it.node == node }) node = cached.configs.firstOrNull()?.node
        // هیچ خطایی در خواندن از حافظه برنامه را نمی‌بندد (این‌جا هنگام باز شدن برنامه است)
        try {
            loadInfos(cached, force = false)
            fixProto()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
        }
        locateNodes()
        bg.launch { runCatching { locate() } }   // مکان خود کاربر از شبکه؛ اتصال خودکار منتظرش نمی‌ماند
        if (!fresh) {
            // بیش از ۴ ساعت گذشته: بروزرسانی پشت صحنه (اتصال خودکار منتظرش نمی‌ماند)؛ تا جواب پنل نیامده همین کانفیگ‌ها
            // نشان داده می‌شوند و اگر پنل جواب نداد یا جواب ناقص داد، همین‌ها می‌مانند
            bg.launch { runCatching { silentSync() } }
        }
        if (pingAfterLoad && account != null) { pingAfterLoad = false; startPingAll() }
    }

    /** تازه وارد شده: بعد از خواندن کانفیگ‌ها پینگ همه گرفته شود */
    private var pingAfterLoad = false

    init {
        // «فقط بازی‌ها اینترنت داشته باشند» برداشته شد (ورود بازی‌ها با سرویس‌های گوگل از آن رد نمی‌شد):
        // تنظیم قدیمی پاک می‌شود تا هیچ اتصالی دیگر برنامه‌ای را بیرون نگذارد
        prefs.edit().remove("gamesOnly").remove("autoGames").remove("appsAdded").remove("appsRemoved").apply()
        watchNetwork()
        watchState()
        watchHealth()
        watchSync()
        // ۱.۳۲: همه‌ی تم‌های قبلی برداشته شدند (طرح شیشه‌ای)؛ هر کس تمی دارد که دیگر نیست Kanki Default می‌گیرد
        val savedTheme = prefs.getString("theme", null)
        if (Themes.none { it.id == savedTheme }) prefs.edit().putString("theme", Themes[0].id).remove("theme122").remove("theme128").apply()
        ThemeState.snap(prefs.getString("theme", Themes[0].id) ?: Themes[0].id)
        LangState.lang = prefs.getString("lang", "fa") ?: "fa"
    }

    fun setTheme(id: String) { ThemeState.set(id); prefs.edit().putString("theme", id).apply() }
    fun setLang(l: String) { LangState.lang = l; prefs.edit().putString("lang", l).apply() }
    var ping by mutableStateOf<Long?>(null)
    val infos = mutableStateMapOf<String, ConfigInfo>()

    /** سروری که در تب سرورها باز است (بین تب‌ها حفظ می‌شود) */
    var openNode by mutableStateOf<String?>(null)
    /** نتایج تست پینگ: کلید «node/protocol» ؛ مقدار -1 یعنی ناموفق */
    val pings = mutableStateMapOf<String, Long>()
    val pinging = mutableStateMapOf<String, Boolean>()
    /** نتایج پینگ واقعی UDP (از داخل تونل) و TCP */
    val udpPings = mutableStateMapOf<String, Long>()
    val tcpPings = mutableStateMapOf<String, Long>()
    val busyTests = mutableStateMapOf<String, Boolean>()

    /** انیمیشن باز شدن قفل بعد از ورود */
    var unlocking by mutableStateOf(false)
    /** پنل اطلاعات حساب */
    var accountOpen by mutableStateOf(false)
    /** درخواست مجوز VPN (توسط MainActivity تنظیم می‌شود) */
    var requestVpn: ((() -> Unit) -> Unit)? = null
    private var realTesting = false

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

    /** این سرور واقعاً این پروتکل را دارد؟ */
    fun hasCfg(nodeId: String?, protocol: String): Boolean {
        val a = account ?: return false
        return a.configs.any { it.node == nodeId && it.protocol == protocol } && badCfg["$nodeId/$protocol"] != true
    }

    /**
     * پروتکل‌های قدیمی (OpenVPN، IKEv2) که پنل‌های قدیمی هنوز می‌فرستند کنار گذاشته می‌شوند. کانفیگ‌های بخش «تانل» همان‌هایی‌اند که از پنل می‌آیند
     * (Endpoint آن‌ها دامنه‌ی ایرانی است).
     *
     * بخش «مستقیم»: فقط AmneziaWG (وایرگارد ساده‌ی مستقیم در ایران وصل نمی‌شود، پس برایش
     * نسخه‌ی مستقیم ساخته نمی‌شود). برای هر سرور، همان کانفیگ AmneziaWG برداشته می‌شود و
     * فقط Endpoint آن با دامنه‌ی مستقیم کشورِ همان سرور عوض می‌شود (در fetchConfig).
     * سرور تازه (مثلاً فرانسه یا هلند) که بعداً به پنل اضافه شود، خودکار تشخیص داده می‌شود.
     */
    private fun augment(a: Account): Account {
        val all = a.configs.filter { !it.protocol.startsWith("openvpn") && !it.protocol.startsWith("ikev2") }
        // پنل ۳.۹.۱ به بعد خودش می‌گوید کانفیگ AmneziaWG هر سرور از تانل است یا مستقیم، و آدرس مستقیم
        // درست کدام است. کانفیگی که خودش مستقیم است «مستقیم» نام می‌گیرد و نسخه‌ی دوم ندارد.
        val base = all.map { l -> if (l.protocol == "amneziawg" && a.awg[l.node]?.via == "direct") l.copy(protocol = "amneziawg-direct") else l }
        val direct = base.filter { it.protocol == "amneziawg" }.mapNotNull { l ->
            val r = a.awg[l.node]
            // پنل‌های پیش از ۳.۹.۱ آدرس مستقیم نمی‌دهند: برایشان نسخه‌ی مستقیم ساخته نمی‌شود (هیچ دامنه‌ای حدس زده نمی‌شود)
            val h = r?.direct?.takeIf { it.isNotBlank() }
            h?.let { l.copy(protocol = l.protocol + "-direct", url = l.url + "#direct=" + it) }
        }
        // هر لینک Xray یک «سرور» جدا با پروتکل xray؛ مکانش (اگر پنل داده) کنار خروجی‌های بقیه‌ی سرورها
        val xrayExits = mutableMapOf<String, ExitInfo>()
        val xrayById = mutableMapOf<String, XrayLink>()
        val xray = a.xray.mapIndexed { i, x ->
            val id = "xray-" + java.security.MessageDigest.getInstance("SHA-256").digest(x.link.toByteArray()).joinToString("") { "%02x".format(it) }.take(8)
            x.exit?.let { xrayExits[id] = it }
            xrayById[id] = x
            ConfigLink(protocol = "xray", node = id, nodeName = x.name.ifBlank { XrayCfg.protoName(x.link) + " " + (i + 1) }, url = "xray:" + x.link)
        }
        return a.copy(configs = base + direct + xray, exits = a.exits + xrayExits, xrayById = xrayById)
    }

    /** دریافت متن کانفیگ؛ برای نسخه‌ی مستقیم، آدرس Endpoint عوض می‌شود */
    private fun fetchConfig(l: ConfigLink, forceNet: Boolean = false): String {
        if (l.protocol == "xray") return XrayCfg.wrap(l.url.removePrefix("xray:"))
        val url = l.url.substringBefore("#direct=")
        val host = l.url.substringAfter("#direct=", "")
        val cacheKey = "cfg_${l.node}_${l.protocol.substringBefore("-direct")}"
        val cached = prefs.getString(cacheKey, null)
        // کانفیگ یک بار گرفته و ذخیره می‌شود؛ فقط در بروزرسانی (دستی یا ۳ ساعته) دوباره از پنل خوانده می‌شود.
        // اگر پنل در دسترس نبود (فیلتر/قطعی)، آخرین کانفیگ سالم استفاده می‌شود
        val txt = if (!forceNet && cached != null) cached else
            runCatching {
                SubscriptionApi.fetchAny(url).let {
                    when (l.protocol) { "hysteria2" -> HyUri.wrap(it); "kankimix" -> KmixUri.wrap(it); else -> it }
                }
            }
                // هر کانفیگ سالمی ذخیره می‌شود (نه فقط WireGuard): KANKI MIX و Hysteria2 هم وقتی پنل در دسترس نیست از حافظه می‌آیند
                .onSuccess { t -> if (validCfg(l.protocol, t)) prefs.edit().putString(cacheKey, t).apply() }
                .getOrElse { e -> cached ?: throw e }
        if (host.isBlank()) return txt
        return txt.lines().joinToString("\n") { line ->
            if (line.trim().startsWith("Endpoint", ignoreCase = true) && line.contains("=")) {
                val port = line.substringAfterLast(":").trim()
                "Endpoint = $host:$port"
            } else line
        }
    }

    /**
     * صفحه‌ی اشتراک: همه‌ی آدرس‌های پنل با هم (کد فقط در سرآیند X-Kanki-Sub)، اولین جواب سالم؛
     * اگر هیچ‌کدام در دسترس نبود از نسخه‌ی ذخیره‌شده خوانده می‌شود. لینک کانفیگ‌ها با همان آدرسی
     * که جواب داده سنجیده می‌شوند (و آن آدرس برای خواندن نسخه‌ی ذخیره‌شده نگه داشته می‌شود).
     */
    private fun loadAccount(b: String, c: String): Account {
        lastFromCache = false
        lastError = null
        var err: Exception = PanelError(PanelError.Kind.NETWORK)
        if (SubscriptionApi.preferred == null) SubscriptionApi.preferred = prefs.getString("subhost_$c", null)
        if (SubscriptionApi.panelSubBase == null) SubscriptionApi.panelSubBase = prefs.getString("sub_base", null)
        try {
            val (h, html) = SubscriptionApi.raceWith(SubscriptionApi.hosts(b)) { SubscriptionApi.page(it, c) }
            if (!SubscriptionApi.looksLikePage(html)) throw PanelError(PanelError.Kind.PARSE)
            val acc = SubscriptionApi.parse(html, h)
            // جواب ناقص (لگ، صفحه‌ی خطای یک واسطه) جای اشتراک سالم ذخیره‌شده نمی‌نشیند: اگر حساب تمام یا بسته نشده ولی هیچ
            // کانفیگی نیامد و نسخه‌ی قبلی کانفیگ داشت، همان نسخه‌ی قبلی خوانده می‌شود
            if (acc.configs.isEmpty() && acc.status.lowercase() !in setOf("expired", "disabled", "limited", "frozen", "inactive", "suspended")) {
                val old = prefs.getString("subhtml_$c", null)?.let { runCatching { SubscriptionApi.parse(it, prefs.getString("subhost_$c", null) ?: b) }.getOrNull() }
                if (old != null && old.configs.isNotEmpty()) throw java.io.IOException("subscription page came back without configs")
            }
            prefs.edit().putString("subhtml_$c", html).putString("subhost_$c", h)
                .apply { SubscriptionApi.panelSubBase?.let { putString("sub_base", it) } }.apply()
            return acc
        } catch (e: Exception) {
            err = e
        }
        lastFromCache = true
        lastError = PanelError.of(err)
        // «کد نامعتبر» از خود پنل: نسخه‌ی ذخیره‌شده جای جواب پنل را نمی‌گیرد (کد عوض یا حذف شده)
        val html = prefs.getString("subhtml_$c", null)?.takeIf { lastError?.kind != PanelError.Kind.INVALID_CODE }
            ?: throw (lastError ?: PanelError(PanelError.Kind.NETWORK))
        return SubscriptionApi.parse(html, prefs.getString("subhost_$c", null) ?: b)
    }

    /** پروتکل‌های موجود برای یک مسیر (تانل یا مستقیم) */
    fun available(nodeId: String? = node, r: String = route): List<String> = if (r == "direct") buildList {
        if (hasCfg(nodeId, "amneziawg-direct")) add("amneziawg-direct")
    } else buildList {
        if (hasCfg(nodeId, "kankimix")) add("kankimix")
        if (hasCfg(nodeId, "amneziawg")) add("amneziawg")
        if (hasCfg(nodeId, "wireguard")) add("wireguard")
        if (hasCfg(nodeId, "hysteria2")) add("hysteria2")
        if (hasCfg(nodeId, "xray")) add("xray")
    }

    /** سوییچ سریع سرور (اگر وصل است، قطع و به سرور جدید وصل می‌شود) */
    suspend fun switchNode(n: String) {
        if (n == node) return
        val wasOn = vstate == VState.ON
        if (wasOn) disconnect()
        node = n
        fixProto()
        save()
        if (wasOn) connect()
    }

    fun fixProto() {
        if (available().isEmpty()) {
            val other = if (route == "direct") "tunnel" else "direct"
            if (available(node, other).isNotEmpty()) { route = other; prefs.edit().putString("route", other).apply() }
        }
        val av = available()
        if (av.isNotEmpty() && proto !in av) { proto = av.first(); save() }
    }

    /**
     * بعد از اتصال: IP عمومی خروجی از داخل خود تونل (همان IP که سایت‌ها می‌بینند) = مکان واقعی مقصد.
     * برای دفعه‌های بعد هم ذخیره می‌شود (برای پنل‌های قدیمی که exit_cc نمی‌دهند).
     */
    suspend fun locateExit() {
        val n = node ?: return
        exitIso = null
        if (mode == KMode.DNS) return
        kotlinx.coroutines.delay(800)
        val hit = withContext(Dispatchers.IO) { GeoLookup.lookupExit(ctx) ?: run { Thread.sleep(1500); GeoLookup.lookupExit(ctx) } } ?: return
        if (vstate != VState.ON || node != n) return
        exitIso = hit.iso
        // IP ایران از داخل تونل یعنی خروجی هنوز درست نیست (مثلاً فقط تا سرور ایران رسیده)؛ ذخیره نمی‌شود
        if (hit.iso == "IR") return
        nodeGeo[n] = hit.geo
        nodeIso[n] = hit.iso
        if (hit.city.isNotBlank()) nodeCity[n] = hit.city
        prefs.edit().putString("ngeo_$n", "${hit.geo.lat},${hit.geo.lon}").putString("niso_$n", hit.iso)
            .putString("ncity_$n", hit.city).apply()
    }

    /** کشور IP فعلی وقتی وصل است (از داخل تونل گرفته می‌شود)؛ برای «IP شما: …» */
    var exitIso by mutableStateOf<String?>(null)

    /** کشور یک سرور برای نمایش: خروجی واقعی (پنل یا ذخیره از داخل تونل)، وگرنه از اسمی که ادمین گذاشته */
    fun isoOfNode(id: String): String? =
        nodeIso[id] ?: nodeIso[parentOf(id)] ?: account?.configs?.firstOrNull { it.node == id }?.let { isoOfFlag(flagOf(it.nodeName)) }

    /**
     * مکان کاربر و سرورها.
     * کاربر: از راه شبکه‌ی اصلی گوشی (بیرون از VPN)، پس حتی وقتی وصل است کشور واقعی خودش است.
     * سرورها (هیچ‌وقت از روی IP یا اسم دامنه‌ی Endpoint، چون برای تانل‌ها سرور ایران است):
     *   ۱) خروجی واقعی که پنل داده (exit_cc / exit_city / exit_lat,lon)
     *   ۲) خروجی‌ای که قبلاً بعد از اتصال از داخل همان تونل گرفته و ذخیره شده
     *   ۳) فقط کشور از روی اسمی که ادمین برای سرور گذاشته (مثلاً GERMANY)
     */
    suspend fun locate() {
        // اول سرورها (بدون شبکه)، تا همه‌ی سنجاق‌ها همان لحظه روی نقشه بیایند
        locateNodes()
        withContext(Dispatchers.IO) { GeoLookup.lookupSelf(ctx) }?.let { hit ->
            userGeo = hit.geo
            userIso = hit.iso
            prefs.edit().putString("ugeo", "${hit.geo.lat},${hit.geo.lon}").putString("uiso", hit.iso).apply()
        }
    }

    private fun locateNodes() {
        val a = account ?: return
        // سرورهایی که هنوز کشورشان معلوم نشد (مثلاً یک اینباند Xray که پنل خروجی‌اش را نداده)؛ در پاس دوم
        // از روی IP خروجی به سرور هم‌خانه‌شان وصل می‌شوند تا جدا و بی‌کشور نمانند («قاطی پاتی» سرورهای Xray)
        val unresolved = mutableListOf<String>()
        for ((nodeId, links) in a.configs.groupBy { it.node }) {
            val ex = a.exits[nodeId]
            // خروجی ایران (از نسخه‌های قبل) معتبر نیست: یعنی فقط تا سرور ایران رسیده بوده
            val savedIso = prefs.getString("niso_$nodeId", null)?.takeIf { it != "IR" }
            val savedGeo = prefs.getString("ngeo_$nodeId", null)?.split(",")?.let { p ->
                runCatching { Geo(p[0].toDouble(), p[1].toDouble()) }.getOrNull()
            }
            val iso = ex?.iso ?: savedIso ?: isoOfFlag(flagOf(links.first().nodeName))
            if (iso == null) { nodeIso.remove(nodeId); nodeGeo.remove(nodeId); unresolved.add(nodeId); continue }
            nodeIso[nodeId] = iso
            val geo = ex?.geo ?: savedGeo?.takeIf { savedIso == iso } ?: geoOfIso(iso)
            if (geo != null) nodeGeo[nodeId] = geo else nodeGeo.remove(nodeId)
            val city = ex?.city?.takeIf { it.isNotBlank() } ?: prefs.getString("ncity_$nodeId", null)?.takeIf { savedIso == iso && it.isNotBlank() }
            if (city != null) nodeCity[nodeId] = city else nodeCity.remove(nodeId)
        }
        // پاس دوم: سرور بی‌کشور که IP خروجی‌اش با یک سرور شناخته‌شده یکی است، همان کشور/شهر/مکان را می‌گیرد
        // (اینباند Xray روی همان سروری که WireGuard دارد ← زیر همان کشور، نه یک کارت جدا)
        for (nodeId in unresolved) {
            val ip = a.exits[nodeId]?.ip?.takeIf { it.isNotBlank() } ?: continue
            val sibling = a.exits.entries.firstOrNull { it.key != nodeId && it.value.ip == ip && nodeIso.containsKey(it.key) }?.key ?: continue
            nodeIso[sibling]?.let { nodeIso[nodeId] = it }
            nodeGeo[sibling]?.let { nodeGeo[nodeId] = it } ?: nodeGeo.remove(nodeId)
            nodeCity[sibling]?.let { nodeCity[nodeId] = it } ?: nodeCity.remove(nodeId)
        }
    }

    /**
     * شهر یک سرور برای نمایش. دو سرور جدا در یک شهر شماره می‌خورند (استکهلم ۲)؛ کانفیگ‌هایی که
     * از یک IP خارج می‌شوند (مثلاً WireGuard و Xray روی یک سرور) یک سرورند و یک اسم دارند.
     */
    fun placeCity(id: String): String? {
        val iso = isoOfNode(id) ?: return null
        val city = exitCityName(iso, cityOf(id)) ?: return null
        val a = account ?: return city
        // کانفیگ تانل KANKI MIX همان سرور است (همان IP خروجی): یک سرور شمرده می‌شود
        fun who(n: String) = a.exits[n]?.ip?.takeIf { it.isNotBlank() } ?: a.exits[parentOf(n)]?.ip?.takeIf { it.isNotBlank() } ?: parentOf(n)
        val same = a.configs.map { it.node }.distinct()
            .filter { isoOfNode(it) == iso && exitCityName(iso, cityOf(it)) == city }
            .map { who(it) }.distinct()
        if (same.size < 2) return city
        return city + " " + faDigits((same.indexOf(who(id)) + 1).toString())
    }

    /**
     * اسم یک سرور: از روی جایی که ترافیکش واقعاً به اینترنت می‌رود (کشور · شهر)، نه اسمی که
     * ادمین در پنل گذاشته (مثل TeST). اگر کشورش معلوم نیست، همان اسم پنل.
     */
    fun placeName(id: String): String {
        val c = countryName(isoOfNode(id)) ?: return account?.configs?.firstOrNull { it.node == id }?.nodeName ?: id
        return placeCity(id)?.let { "$c · $it" } ?: c
    }

    fun mtuFor(p: String): String = prefs.getString("mtu_$p", "") ?: ""
    /** MTU که پنل در کانفیگ یک سرور گذاشته (از متن ذخیره‌شده‌ی خود کانفیگ؛ null اگر هنوز خوانده نشده) */
    fun panelMtu(node: String, p: String): String? = infos["$node/$p"]?.mtu?.takeIf { it.toIntOrNull() != null }
    fun setMtu(p: String, v: String) { prefs.edit().putString("mtu_$p", v.trim()).apply() }

    /** کلید کانفیگ فعال */
    fun protoKey(p: String = proto) = p

    val loggedIn get() = base != null && code != null
    val subLink get() = if (loggedIn) "$base/sub/$code" else ""

    fun save() {
        prefs.edit()
            .putString("proto", proto).putString("node", node)
            .putString("dns", dns).putBoolean("auto", autoConnect)
            .putBoolean("robotHome", robotOnHome).putBoolean("sound", sounds)
            .remove("ovpn")
            .apply()
    }

    /**
     * ورود با کد اشتراک. baseHint: اگر کاربر لینک کامل جای‌گذاری کرده بود، آدرس پنل همان لینک
     * (در کادر فقط کد نشان داده می‌شود)؛ وگرنه برنامه آدرس را خودش پیدا می‌کند.
     */
    suspend fun login(input: String, baseHint: String? = null): Boolean {
        val n = PanelLink.parse(input)
        if (n == null) { error = PanelError(PanelError.Kind.BAD_INPUT).persian; return false }
        val given = when (n) {
            is PanelLink.Input.Code -> n.origin
            is PanelLink.Input.Bare -> n.origin
            is PanelLink.Input.Hash -> n.origin
        }
        // آدرس: آنچه در لینک خود کاربر بود (یا لینکی که پیش‌تر در کادر جای‌گذاری شد)، وگرنه آدرس‌های این نسخه
        val host = given ?: baseHint ?: SubscriptionApi.DEFAULT_HOST
        if (host == null) { error = PanelError(PanelError.Kind.NO_HOSTS).persian; return false }
        loading = true; error = null
        return try {
            val (h, c, a) = withContext(Dispatchers.IO) {
                // کد کوتاه یا لینک هش‌شده: کد کامل از صفحه‌ی خود حساب (روی همه‌ی میزبان‌ها)، بعد ورود عادی و رمزشده
                val (h0, c) = if (n is PanelLink.Input.Code) host to n.code
                    else SubscriptionApi.raceWith(SubscriptionApi.hosts(host)) { SubscriptionApi.discover(it, n) }
                val h = if (n is PanelLink.Input.Hash) h0 else host
                Triple(h, c, loadAccount(h, c))
            }
            val aug = augment(a)
            unlocking = true
            base = h; code = c
            prefs.edit().putString("base", base).putString("code", code).putLong("last_sync", System.currentTimeMillis()).putLong("last_usage", System.currentTimeMillis()).apply()
            account = aug
            pruneOld(aug)   // کانفیگ‌های ذخیره‌شده‌ی اشتراک قبلی جای این یکی را نمی‌گیرند
            node = aug.configs.firstOrNull()?.node
            loading = false
            // بعد از ورود (startupLoad) پینگ همه‌ی کانفیگ‌ها هم گرفته می‌شود؛ موقعیت خروجی‌ها از داده‌ی پنل می‌آید
            pingAfterLoad = true
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            loading = false
            throw e
        } catch (e: Exception) {
            loading = false
            val pe = PanelError.of(e)
            android.util.Log.w("Kanki", "login failed: ${pe.kind}")
            error = pe.persian
            false
        }
    }

    /** بروزرسانی دستی و خودکار هم‌زمان اجرا نمی‌شوند (دو بار نوشتن هم‌زمان روی همان کانفیگ‌ها) */
    private val syncLock = kotlinx.coroutines.sync.Mutex()

    /**
     * بعد از یک بروزرسانی کامل و سالم: کانفیگ‌های ذخیره‌شده‌ی سرورها و پروتکل‌هایی که دیگر در اشتراک نیستند پاک
     * می‌شوند تا نسخه‌ی قدیمی هیچ‌وقت جای تازه را نگیرد و حافظه پر نشود.
     */
    private fun pruneOld(a: Account) {
        val keep = a.configs.map { "cfg_${it.node}_${it.protocol.substringBefore("-direct")}" }.toSet()
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith("cfg_") && it !in keep }.forEach { e.remove(it) }
        e.apply()
        val live = a.configs.map { "${it.node}/${it.protocol}" }.toSet()
        infos.keys.filter { it !in live }.forEach { infos.remove(it) }
        badCfg.keys.filter { it !in live }.forEach { badCfg.remove(it) }
    }

    suspend fun refresh() {
        syncLock.lock()
        try { refreshLocked() } finally { syncLock.unlock() }
    }

    private suspend fun refreshLocked() {
        val b = base ?: return
        val c = code ?: return
        loading = true; error = null
        try {
            val a = withContext(Dispatchers.IO) {
                runCatching { loadAccount(b, c) }.getOrElse {
                    Thread.sleep(1500)
                    loadAccount(b, c)
                }
            }
            val aug = augment(a)
            account = aug
            // گره‌های Xray فقط در فهرست کامل (augment) هستند؛ پس با همان مقایسه شود
            if (node == null || aug.configs.none { it.node == node }) node = aug.configs.firstOrNull()?.node
            // بروزرسانی کامل: همه‌ی کانفیگ‌ها دوباره از پنل خوانده می‌شود، تا عوض‌شدن دامنه‌ی تانل جا نماند
            loadInfos(aug, force = true)
            // پنل جواب نداد و نسخه‌ی ذخیره‌شده نشان داده می‌شود: دلیلش هم گفته شود (هیچ‌وقت بی‌صدا)
            if (lastFromCache) lastError?.let { error = it.persian + " (اطلاعات ذخیره‌شده نمایش داده می‌شود)" }
            if (!lastFromCache) {
                prefs.edit().putLong("last_sync", System.currentTimeMillis()).putLong("last_usage", System.currentTimeMillis()).apply()
                pruneOld(aug)
            }
            if (vstate == VState.OFF) fixProto()
            locate()
        } catch (e: kotlinx.coroutines.CancellationException) {
            loading = false
            throw e
        } catch (e: Exception) {
            error = PanelError.of(e).persian
        }
        loading = false
    }

    /** متن کانفیگ برای این پروتکل سالم است (نیمه‌کاره یا صفحه‌ی خطای یک واسطه نیست) */
    private fun validCfg(protocol: String, txt: String): Boolean = when {
        protocol == "hysteria2" -> txt.contains("hysteria2://")
        protocol == "kankimix" -> KmixUri.isKmix(txt)
        protocol == "xray" -> XrayCfg.isXray(txt)
        else -> txt.contains("[Interface]") && txt.contains("[Peer]")
    }

    /** force = true: کانفیگ‌هایی که قبلاً خوانده شده‌اند هم دوباره از پنل خوانده می‌شوند */
    private suspend fun loadInfos(a: Account, force: Boolean = false) {
        for (l in a.configs.filter { it.protocol in setOf("kankimix", "amneziawg", "amneziawg-direct", "wireguard", "hysteria2", "xray") }) {
            val key = "${l.node}/${l.protocol}"
            if (!force && infos.containsKey(key)) continue
            val txt = runCatching { withContext(Dispatchers.IO) { fetchConfig(l, forceNet = force) } }.getOrNull()
            val ok = txt != null && validCfg(l.protocol, txt)
            // متن خراب (مثلاً نیمه‌کاره رسیده) برنامه را نمی‌بندد؛ آن کانفیگ فقط «خراب» علامت می‌خورد
            val info = if (ok && txt != null) runCatching { ConfigInfo.parse(txt) }.getOrNull() else null
            if (info != null) { infos[key] = info; badCfg.remove(key) }
            else if (!infos.containsKey(key)) badCfg[key] = true   // اگر قبلاً سالم خوانده شده بود، همان می‌ماند
        }
    }

    /**
     * به سرور و پروتکل فعلی (node، proto) وصل می‌شود. هیچ‌وقت خودش سرور یا پروتکل را عوض نمی‌کند.
     * chained: بخشی از یک زنجیره‌ی امتحان است (لغو کاربر برای کل زنجیره معتبر می‌ماند).
     */
    suspend fun connect(quiet: Boolean = false, chained: Boolean = false, handshakeMs: Long = 12000) {
        if (!chained) wantTry = true
        if (!wantTry) return
        val a = account ?: return
        val key = protoKey()
        val link = a.configs.firstOrNull { it.protocol == key && it.node == node }
        if (link == null) { error = "این پروتکل برای اشتراک شما فعال نیست."; return }
        error = null

        vstate = VState.CONNECTING
        activeKey = link.node + "|" + link.protocol
        try {
            val finalCfg = withContext(Dispatchers.IO) {
                var cfg = applyMtu(DnsOptions.apply(fetchConfig(link), dns), mtuFor(proto))
                cfg = applyKeepalive(cfg, 25)
                if (!HyEngine.isHy(cfg)) cfg = stripIpv6(cfg)
                cfg = applyExcluded(cfg, excluded.toSet())
                cfg = applyKmixGaming(cfg, kmixDup)
                if (mode == KMode.GAME && link.protocol in GAME_GATED && AppGate.supported && !LiveTest.noGate) {
                    // گیمینگ با هر پروتکلی: فقط بازی‌های همان یک فهرست («بازی‌ها») اینترنت دارند؛ بقیه‌ی برنامه‌ها تا قطع بسته‌اند
                    val games = gameApps.toSet().ifEmpty { GameApps.detect(ctx).toSet() }
                    if (games.isEmpty()) throw IllegalStateException(GAME_NONE)
                    cfg = applyGameOnly(cfg, games)
                }
                if (!wantTry) throw IllegalStateException("cancelled")
                VpnEngine.up(ctx, cfg)
                // کاربر وسط بالا آمدن «قطع» زد: همین‌جا پایین بیاید، نه اینکه بعداً «متصل» دیده شود
                if (!wantTry) { VpnEngine.down(ctx); throw IllegalStateException("cancelled") }
                cfg
            }
            // تا وقتی واقعاً از داخل تونل جواب نیاید، «متصل» نشان داده نمی‌شود
            val ok = withContext(Dispatchers.IO) { awaitHandshake(handshakeMs) }
            if (!ok) throw IllegalStateException("no handshake: server did not answer (filtered or down)")
            // کاربر وسط اتصال «قطع» زد
            if (!wantTry) throw IllegalStateException("cancelled")
            vstate = VState.ON
            wantOn = true
            LastConfig.save(ctx, finalCfg, "${flagEmoji(isoOfNode(link.node)) ?: "🌐"} ${placeName(link.node)} · ${protoTitle(link.protocol)}")
            startNotif()
            // در کار جدا، تا قطع و وصل دوباره منتظر این درخواست‌ها نماند
            bg.launch { measurePing(); locateExit() }
        } catch (e: Exception) {
            // «قطع» وسط اتصال: کار لغو شده، پس بدون NonCancellable همین down هم اجرا نمی‌شد و VPN وصل می‌ماند
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { VpnEngine.down(ctx) }
            vstate = if (holdConnecting && wantTry) VState.CONNECTING else VState.OFF
            if (!quiet && wantTry && e.message == GAME_NONE) {
                error = "هیچ بازی‌ای انتخاب نشده؛ در گیمینگ «بازی‌ها» را بزن و بازی‌ات را روشن کن."
            } else if (!quiet && wantTry) {
                error = "اتصال برقرار نشد. سرور یا پروتکل دیگری را امتحان کنید."
                errorDetail = "${protoKey()}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    /** چند بار از داخل تونل درخواست می‌فرستد؛ اگر جواب آمد یعنی هندشیک واقعی انجام شده */
    // هر تلاش مهلت کوتاه دارد و دو آدرس به نوبت امتحان می‌شوند، تا یک درخواست کند (مثلاً اولین بسته
    // که پیش از تمام شدن هندشیک امنزیا رفته) کل زمان را نخورد و اتصال سالم «ناموفق» حساب نشود
    /**
     * سنجش سبک سرعت بعد از اتصال (هوشمند): ۱۲۸ کیلوبایت از داخل تونل در ۶ ثانیه. فقط می‌گوید داده واقعاً رد می‌شود، نه سرعت دقیق.
     */
    private suspend fun quickThroughput(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val c = java.net.URL("https://speed.cloudflare.com/__down?bytes=131072").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 5000; c.readTimeout = 5000; c.useCaches = false
            val end = System.currentTimeMillis() + 6000
            var got = 0
            try {
                c.inputStream.use { ins ->
                    val b = ByteArray(16384)
                    while (got < 131072 && System.currentTimeMillis() < end) {
                        val n = ins.read(b); if (n < 0) break; got += n
                    }
                }
            } finally { c.disconnect() }
            got >= 65536
        }.getOrDefault(false)
    }

    private fun awaitHandshake(timeoutMs: Long = 12000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        var i = 0
        while (System.currentTimeMillis() < end) {
            if (!wantTry) return false
            if (RealPing.quick(i++) != null) return true
            Thread.sleep(400)
        }
        return false
    }

    /** انتخاب پروتکل؛ «Amnezia Direct» یعنی مسیر مستقیم، بقیه یعنی تانل */
    fun selectProto(p: String) {
        val r = if (p.endsWith("-direct")) "direct" else "tunnel"
        if (route != r) { route = r; prefs.edit().putString("route", r).apply() }
        proto = p
        save()
    }

    /** سوییچ سریع به پروتکل دیگر (اگر وصل است، قطع و دوباره وصل می‌شود) */
    suspend fun switchTo(p: String) {
        val wasOn = vstate == VState.ON
        if (wasOn) disconnect()
        selectProto(p)
        if (wasOn) connect()
    }

    /** بهترین پینگ اندازه‌گیری‌شده‌ی یک کانفیگ (UDP واقعی، بعد TCP، بعد پینگ ساده) */
    fun protoPing(nodeId: String?, p: String): Long? {
        val k = "$nodeId/$p"
        return listOfNotNull(udpPings[k], tcpPings[k], pings[k]).firstOrNull { it > 0 }
            ?: listOfNotNull(udpPings[k], tcpPings[k], pings[k]).firstOrNull()
    }

    // ---------------- تست سرعت (در محدوده‌ی خود برنامه، تا با عوض کردن تب قطع نشود)
    var speed by mutableStateOf(SpeedUi(mode = prefs.getString("speed_mode", "quick") ?: "quick", pick = prefs.getString("speed_pick", "auto") ?: "auto"))
    /** سرعت لحظه‌ای جدا نگه داشته می‌شود چون از رشته‌ی پس‌زمینه بروز می‌شود */
    var speedLive by mutableStateOf(0.0)
    /** بخش باز تب تست: speed یا net («اینترنت من») */
    var speedSection by mutableStateOf("speed")
    var netCheck by mutableStateOf(NetUi(withSpeed = prefs.getBoolean("net_speed", true)))
    /** تاریخچه‌ی تست‌ها (تازه‌ترین اول، حداکثر ۲۰) */
    var speedHistory by mutableStateOf(loadSpeedHistory())

    private fun loadSpeedHistory(): List<SpeedRecord> = runCatching {
        val a = org.json.JSONArray(prefs.getString("speed_hist", "[]") ?: "[]")
        (0 until minOf(a.length(), 20)).mapNotNull { a.optJSONObject(it)?.let { o -> SpeedRecord.fromJson(o) } }
    }.getOrDefault(emptyList())

    private fun addSpeedRecord(r: SpeedRecord) {
        if (r.down == null && r.up == null) return
        speedHistory = (listOf(r) + speedHistory).take(20)
        val a = org.json.JSONArray()
        speedHistory.forEach { a.put(it.toJson()) }
        prefs.edit().putString("speed_hist", a.toString()).apply()
    }

    fun clearSpeedHistory() { speedHistory = emptyList(); prefs.edit().remove("speed_hist").apply() }
    fun setSpeedMode(m: String) { if (m in setOf("quick", "full")) { speed = speed.copy(mode = m); prefs.edit().putString("speed_mode", m).apply() } }
    fun setSpeedPick(m: String) { if (m in setOf("auto", "cf")) { speed = speed.copy(pick = m); prefs.edit().putString("speed_pick", m).apply() } }
    fun setNetSpeed(on: Boolean) { netCheck = netCheck.copy(withSpeed = on); prefs.edit().putBoolean("net_speed", on).apply() }

    /** اسم جای VPN برای تاریخچه */
    private fun vpnPlaceNow(): String? = if (vstate == VState.ON) node?.let { n -> (countryName(isoOfNode(n)) ?: placeName(n)) + " · " + protoTitle(proto) } else null

    /**
     * یک دور کامل تست سرعت روی net (null = مسیر عادی؛ وقتی VPN وصل است از داخل تونل). get/set حالت را می‌خواند و می‌نویسد
     * تا هم «تست سرعت» و هم «اینترنت من» از همین استفاده کنند. udp: پینگ و پکت‌لاس UDP (اگر از قبل سنجیده شده).
     */
    private suspend fun speedRound(
        net: android.net.Network?, quick: Boolean, pick: String,
        get: () -> SpeedUi, set: (SpeedUi) -> Unit,
        udp: (suspend () -> Pair<String, List<Long?>>?)?,
    ) {
        val downS = if (quick) 7.0 else 14.0
        val upS = if (quick) 6.0 else 12.0
        set(get().copy(phase = "ping"))
        // IP و شرکت اینترنت مسیر تست (کوچک)، همزمان با پیدا کردن سرور
        val metaJob = bg.async(Dispatchers.IO) { SpeedEngine.meta(net) }
        var srv = if (pick == "cf") SpeedEngine.CLOUDFLARE else withContext(Dispatchers.IO) { SpeedEngine.pickServer(net) } ?: SpeedEngine.CLOUDFLARE
        set(get().copy(server = srv.title))
        val pts = ArrayList<Float>()
        var lat = withContext(Dispatchers.IO) { SpeedEngine.latency(srv, if (quick) 16 else 24, net) { synchronized(pts) { pts.add(it.toFloat()) } } }
        if (lat == null && srv.kind != "cf") {
            srv = SpeedEngine.CLOUDFLARE
            set(get().copy(server = srv.title))
            lat = withContext(Dispatchers.IO) { SpeedEngine.latency(srv, if (quick) 16 else 24, net) }
        }
        lat?.let { l -> set(get().copy(ping = l.ping, jitter = l.jitter, pingPts = l.samples.map { it.toFloat() })) }
        udp?.invoke()?.let { (name, r) ->
            set(get().copy(loss = UdpSeries.lossPct(r), udpTarget = name))
        }
        metaJob.await()?.let { m ->
            val place = listOfNotNull(m.city.takeIf { it.isNotBlank() }, countryName(m.country) ?: m.country.takeIf { it.isNotBlank() }).joinToString(if (LangState.en) ", " else "، ")
            set(get().copy(ip = m.ip, isp = m.isp.takeIf { it.isNotBlank() }, colo = m.colo.takeIf { it.isNotBlank() && srv.kind == "cf" }, where = place.takeIf { it.isNotBlank() }))
        }
        set(get().copy(phase = "down"))
        // اگر سرور Ookla جواب نداد: یک بار با آدرس‌های قدیمی Ookla، بعد با Cloudflare
        suspend fun withFallback(block: (SpeedEngine.Server) -> SpeedEngine.Bw): SpeedEngine.Bw = withContext(Dispatchers.IO) {
            try { block(srv) } catch (e: java.io.IOException) {
                if (srv.kind == "ookla" && !srv.legacy) {
                    srv.legacy = true
                    try { block(srv) } catch (e2: java.io.IOException) { srv = SpeedEngine.CLOUDFLARE; block(srv) }
                } else if (srv.kind == "ookla") { srv = SpeedEngine.CLOUDFLARE; block(srv) } else throw e
            }
        }
        val curve = ArrayList<Float>()
        fun live(v: Double) {
            speedLive = v
            curve.add(v.toFloat())
            if (curve.size % 3 == 0) {
                val c = SpeedEngine.downsample(curve.map { it.toDouble() })
                val g = get()
                set(if (g.phase == "up") g.copy(live = v, upPts = c) else g.copy(live = v, downPts = c))
            }
        }
        val d = withFallback { s -> SpeedEngine.download(s, downS, if (quick) 6 else 8, net) { live(it) } }
        speedLive = 0.0; curve.clear()
        set(get().copy(phase = "up", down = d.mbps, downPeak = d.peak, downPts = d.points, server = srv.title,
            loadedDown = d.loaded.takeIf { it.size >= 2 }?.let { SpeedEngine.percentile(it, .5) }))
        val u = withFallback { s -> SpeedEngine.upload(s, upS, if (quick) 4 else 6, net) { live(it) } }
        speedLive = 0.0
        set(get().copy(running = false, phase = "done", up = u.mbps, upPeak = u.peak, upPts = u.points,
            loadedUp = u.loaded.takeIf { it.size >= 2 }?.let { SpeedEngine.percentile(it, .5) },
            usedBytes = d.bytes + u.bytes, live = 0.0))
    }

    fun runSpeedTest() {
        if (speed.running || netCheck.running) return
        val keep = speed
        val via = vstate == VState.ON
        speed = SpeedUi(running = true, phase = "server", viaVpn = via, mode = keep.mode, pick = keep.pick, vpnPlace = vpnPlaceNow())
        speedLive = 0.0
        bg.launch {
            try {
                // ۱.۴۱: VPN خاموش = مستقیم روی اینترنت خود گوشی (شبکه‌ی واقعی، هیچ کانفیگی از برنامه)؛ وصل = از داخل همان تونل
                val net = if (via) null else withContext(Dispatchers.IO) { Probe.underlying(ctx) }
                speedRound(net, speed.mode == "quick", speed.pick, { speed }, { speed = it }) {
                    withContext(Dispatchers.IO) { udpSeries(net, via) }
                }
                addSpeedRecord(SpeedRecord.of(speed, "vpn".takeIf { via } ?: "direct", speed.vpnPlace, System.currentTimeMillis()))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                speedLive = 0.0
                speed = speed.copy(running = false, phase = "", live = 0.0, error = "تست ناموفق بود. اینترنت را بررسی کنید.")
            }
        }
    }

    /**
     * سری UDP برای پکت‌لاس (مقصد، نتیجه‌ی هر بسته):
     * بی VPN: ۵۰ بسته‌ی پینگ KANKI MIX به کم‌پینگ‌ترین سرور KANKI MIX این اشتراک (همان مسیر UDP که بازی می‌رود)؛
     * با VPN یا بدون KANKI MIX: ۵۰ سؤال DNS روی UDP به 1.1.1.1 (وقتی وصلی از داخل تونل).
     */
    @Suppress("UNUSED_PARAMETER")
    private fun udpSeries(net: android.net.Network?, viaVpn: Boolean): Pair<String, List<Long?>>? {
        // ۱.۴۱: همیشه ۵۰ سؤال DNS روی UDP به Cloudflare روی همان مسیر تست (بی VPN: شبکه‌ی خود گوشی)؛ هیچ‌وقت سرورهای برنامه
        return UdpSeries.dns(50, 40, net)?.let { "Cloudflare DNS" to it }
    }

    /** «اینترنت من»: بررسی کامل اینترنت خود گوشی، بیرون از VPN */
    fun runNetCheck() {
        if (speed.running || netCheck.running) return
        val withSpeed = netCheck.withSpeed
        val vpnUp = vstate == VState.ON
        netCheck = NetUi(running = true, step = 0, withSpeed = withSpeed)
        bg.launch {
            try {
                val net = withContext(Dispatchers.IO) { NetCheck.network(ctx) }
                if (vpnUp && net == null) {
                    netCheck = netCheck.copy(running = false, step = -1, error = "شبکه‌ی واقعی گوشی پیدا نشد؛ یک بار VPN را قطع کن و دوباره بررسی کن.")
                    return@launch
                }
                netCheck = netCheck.copy(bypass = net != null, info = withContext(Dispatchers.IO) { NetCheck.info(ctx, net) })
                netCheck = netCheck.copy(step = 1)
                netCheck = netCheck.copy(meta = withContext(Dispatchers.IO) { SpeedEngine.meta(net) })
                netCheck = netCheck.copy(step = 2)
                netCheck = netCheck.copy(timing = withContext(Dispatchers.IO) { NetCheck.timing(net) })
                netCheck = netCheck.copy(step = 3)
                netCheck = netCheck.copy(targets = withContext(Dispatchers.IO) {
                    NetCheck.parallel(NetCheck.TARGETS, 16_000, { NetCheck.tcpPing(net, it) }, { NetCheck.TargetResult(it, null, null) })
                })
                netCheck = netCheck.copy(step = 4)
                val udp = withContext(Dispatchers.IO) {
                    val rows = ArrayList<UdpRow>()
                    fun row(name: String, r: List<Long?>?) {
                        if (r == null) { rows.add(UdpRow(name, null, null, null)); return }
                        val s = UdpSeries.summary(r)
                        rows.add(UdpRow(name, s?.first, s?.second, UdpSeries.lossPct(r)))
                    }
                    val jobs = listOf(
                        "Cloudflare DNS · 1.1.1.1" to { UdpSeries.dns(50, 40, net, "1.1.1.1") },
                        "Google DNS · 8.8.8.8" to { UdpSeries.dns(50, 40, net, "8.8.8.8") },
                    )
                    val res = NetCheck.parallel(jobs, 20_000, { it.second() }, { null })
                    jobs.forEachIndexed { i, j -> row(j.first, res[i]) }
                    rows
                }
                netCheck = netCheck.copy(udp = udp, step = 5)
                netCheck = netCheck.copy(sites = withContext(Dispatchers.IO) {
                    NetCheck.parallel(NetCheck.SITES, 15_000, { NetCheck.site(net, it) }, { NetCheck.SiteResult(it, "tcp", null) })
                })
                if (withSpeed) {
                    netCheck = netCheck.copy(step = 6, speed = SpeedUi(running = true, phase = "server", viaVpn = false))
                    val best = udp.filter { it.ping != null }.minByOrNull { it.loss ?: 100.0 }
                    try {
                        speedRound(net, true, "auto", { netCheck.speed ?: SpeedUi() }, { s -> netCheck = netCheck.copy(speed = s) }) {
                            null
                        }
                        // پکت‌لاس همان UDP سنجیده‌شده (دوباره فرستاده نمی‌شود)
                        best?.let { b -> netCheck.speed?.let { s -> netCheck = netCheck.copy(speed = s.copy(loss = b.loss, udpTarget = b.name)) } }
                        netCheck.speed?.let { addSpeedRecord(SpeedRecord.of(it, "direct", null, System.currentTimeMillis())) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        speedLive = 0.0
                        netCheck = netCheck.copy(speed = netCheck.speed?.copy(running = false, phase = "", live = 0.0, error = "تست سرعت ناموفق بود."))
                    }
                }
                netCheck = netCheck.copy(running = false, done = true, step = NET_STEPS.size)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                speedLive = 0.0
                netCheck = netCheck.copy(running = false, error = "بررسی ناموفق بود. اینترنت را بررسی کنید.")
            }
        }
    }

    /** بروزرسانی اطلاعات کانفیگ‌های یک سرور */
    suspend fun refreshNode(nodeId: String) {
        infos.keys.filter { it.startsWith("$nodeId/") }.forEach { infos.remove(it) }
        refresh()
    }

    /** پینگ TCP واقعی: زمان دست‌دادن TCP با خود سرور */
    suspend fun tcpTest(nodeId: String, p: String) {
        val key = "tcp:$nodeId/$p"
        val info = infos["$nodeId/$p"] ?: return
        busyTests[key] = true
        val r = withContext(Dispatchers.IO) {
            val ports = if (info.transport == "TCP" && info.port > 0) listOf(info.port) else listOf(443, 80, 22, 8443, 2053)
            var r: Long? = null
            // بیرون از تونل (وقتی وصلی، از داخل تونل عدد غلط می‌داد)
            val net = Probe.underlying(ctx)
            for (pt in ports) { r = Probe.tcp(net, info.host, pt); if (r != null) break }
            r
        }
        tcpPings["$nodeId/$p"] = r ?: -1L
        busyTests[key] = false
    }


    /** وضعیت «تست پینگ همه» در تب سرورها */
    var pingAllUi by mutableStateOf(PingAllUi())
        private set

    /** «تست پینگ همه» در محدوده‌ی خود برنامه (با عوض کردن تب قطع نمی‌شود) */
    fun startPingAll() { bg.launch { pingAll() } }

    /**
     * پینگ همه‌ی کانفیگ‌ها (نه فقط یکی برای هر سرور)، حداکثر ۶ تا همزمان:
     * UDP (AmneziaWG، WireGuard، Hysteria2) با پینگ ICMP خود سرور، TCP (Xray) با زمان اتصال به پورتش.
     */
    suspend fun pingAll() {
        val a = account ?: return
        if (pingAllUi.running) return
        val targets = a.configs.mapNotNull { l ->
            val k = "${l.node}/${l.protocol}"
            if (badCfg[k] == true) null else infos[k]?.takeIf { i -> i.host != "—" }?.let { k to it }
        }.distinctBy { it.first }
            // به همان ترتیبی که در کارت هر کشور و پنل گیمینگ دیده می‌شود (بالا به پایین)، نه ترتیب اشتراک
            .sortedBy { (k, _) -> PROTO_ORDER.indexOf(k.substringAfterLast("/")).let { if (it < 0) 99 else it } }
        val udp = targets.count { it.second.transport != "TCP" }
        pingAllUi = PingAllUi(running = true, done = 0, total = targets.size, udp = udp, tcp = targets.size - udp)
        val gate = kotlinx.coroutines.sync.Semaphore(PING_BATCH)
        // کانفیگ‌های یک کلید (مستقیم و تانل همان سرور) پشت هم، نه هم‌زمان (دست‌دادن هم‌زمان یک کلید از دو راه را سرور رد می‌کرد)
        val locks = HashMap<String, kotlinx.coroutines.sync.Mutex>()
        targets.forEach { (k, _) -> locks.getOrPut(peerOf(k.substringBeforeLast("/"), k.substringAfterLast("/"))) { kotlinx.coroutines.sync.Mutex() } }
        try {
            kotlinx.coroutines.coroutineScope {
                targets.mapIndexed { i, (k, _) ->
                    async {
                        // ۱.۴۵: پله‌پله، هر ۲۰۰ میلی‌ثانیه یکی و حداکثر ۳ با هم (سیل بسته‌ی هم‌زمان خط موبایل را پر می‌کرد)
                        kotlinx.coroutines.delay(i * PING_GAP_MS)
                        val (nd, pr) = k.substringBeforeLast("/") to k.substringAfterLast("/")
                        locks.getValue(peerOf(nd, pr)).lock()
                        gate.acquire()
                        try {
                            pinging[k] = true
                            probe(nd, pr)
                        } finally {
                            pinging[k] = false
                            gate.release()
                            locks.getValue(peerOf(nd, pr)).unlock()
                            pingAllUi = pingAllUi.copy(done = pingAllUi.done + 1)
                        }
                        Unit
                    }
                }.awaitAll()
            }
        } finally {
            pingAllUi = pingAllUi.copy(running = false, finished = true)
        }
    }

    /** چند پینگ آخر از داخل تونل (برای نمودار کوچک صفحه‌ی اول) */
    val pingHist = androidx.compose.runtime.mutableStateListOf<Long>()

    /** یک نمونه‌ی سبک پینگ (یک درخواست HTTP کوچک از داخل تونل) برای نمودار زنده */
    suspend fun samplePing() {
        val v = withContext(Dispatchers.IO) { livePing() } ?: return
        if (vstate != VState.ON) return
        pingHist.add(v)
        while (pingHist.size > 24) pingHist.removeAt(0)
        // عدد نمایش داده‌شده: کمترین از چند نمونه‌ی آخر (مثل پینگ واقعی، بدون نوسان یک‌باره)
        ping = pingHist.takeLast(3).minOrNull()
    }

    /**
     * پینگ واقعی اتصال فعلی، با روش درست همان پروتکل (قبلاً یک روش برای همه بود و KANKI MIX، Xray و Hysteria2
     * گاهی ۳ و گاهی ۴۰۰ نشان می‌دادند، چون خود گوشی اتصال TCP را جواب می‌دهد):
     *   KANKI MIX           پینگ خود هسته تا سرور، از همان مسیر UDP بسته‌های بازی (تانل یا مستقیم)
     *   Xray، Hysteria2     دومین درخواست روی یک اتصال زنده (یک رفت‌وبرگشت)
     *   WireGuard، AWG          زمان وصل شدن TCP (بسته واقعاً تا سرور می‌رود)
     */
    private fun livePing(): Long? {
        val p = activeKey?.substringAfter("|") ?: proto
        return when {
            p == "kankimix" -> KmixCore.ping().takeIf { it > 0 } ?: RealPing.proxied()
            p == "xray" || p == "hysteria2" -> RealPing.proxied()
            else -> RealPing.l3()
        }
    }

    /** پینگ واقعی اتصال فعلی، چند بار و کمترین (برای ستون پینگ همان کانفیگ در تب سرورها) */
    private fun livePingBest(tries: Int = 3): Long? {
        livePing()
        return (1..tries).mapNotNull { livePing() }.minOrNull()
    }

    /** کانفیگی که الان به آن وصل است یا در حال وصل شدن است («node|proto»)؛ null وقتی هیچ */
    @Volatile private var activeKey: String? = null

    /** خانواده‌ی کانفیگ برای «همان کلید»: تانل و مستقیم یک سرور یک کاربرند */
    private fun peerOf(nodeId: String, p: String) = parentOf(nodeId) + "|" + p.removeSuffix("-direct")

    /**
     * پینگ واقعی یک کانفیگ (Probe): سرور فقط وقتی جواب می‌دهد که این کاربر را واقعاً داشته باشد، و وقتی VPN
     * وصل است از تونل رد نمی‌شود. کانفیگی که الان به آن وصل است دست‌دادن تازه نمی‌گیرد (سرور آدرس اتصال
     * زنده را به سوکت پینگ عوض می‌کرد)؛ پینگ زنده‌ی داخل تونل برای آن است. کانفیگی که در حال وصل شدن است
     * هم دست نمی‌خورد: دو دست‌دادن هم‌زمان با یک کلید، اولی (همان اتصال) را باطل می‌کرد و اتصال چند ثانیه
     * عقب می‌افتاد یا وصل نمی‌شد. store: نتیجه در pings هم برود.
     */
    suspend fun probe(nodeId: String, p: String, store: Boolean = true): Long? {
        val k = "$nodeId/$p"
        val live = activeKey
        val mine = live != null && vstate != VState.OFF && peerOf(nodeId, p) == peerOf(live.substringBefore("|"), live.substringAfter("|"))
        if (mine && vstate == VState.CONNECTING) return pings[k]?.takeIf { it > 0 }
        var skipped = false
        val r = if (mine) {
            ping ?: withContext(Dispatchers.IO) { livePingBest() }
        } else withContext(Dispatchers.IO) {
            runCatching {
                val l = account?.configs?.firstOrNull { it.node == nodeId && it.protocol == p } ?: return@runCatching null
                val text = fetchConfig(l)
                val net = Probe.underlying(ctx)
                // وقتی VPN بالاست، پینگ‌هایی که نمی‌شود بیرون از تونل فرستاد (پینگ ICMP) از داخل
                // تونل می‌رفتند و عدد غلط می‌دادند: آخرین پینگ درست همان کانفیگ (پیش از اتصال) نشان داده می‌شود
                val viaTunnelOnly = net != null && ((p != "hysteria2" && p !in setOf("amneziawg", "amneziawg-direct", "wireguard", "kankimix") &&
                    infos[k]?.let { it.transport != "TCP" || it.port <= 0 } != false))
                if (viaTunnelOnly) { skipped = true; return@runCatching pings[k]?.takeIf { it > 0 } }
                when (p) {
                    "amneziawg", "amneziawg-direct", "wireguard" -> Probe.wg(net, text)
                    "kankimix" -> Probe.kmix(net, text)
                    "hysteria2" -> Probe.hysteria(ctx, net, text)
                    else -> infos[k]?.takeIf { it.host != "—" }?.let { i ->
                        // Xray روی TCP: اتصال به پورت خودش؛ mKCP (UDP) پاسخی بدون کلید ندارد: پینگ ساده‌ی آدرس
                        if (i.transport == "TCP" && i.port > 0) Probe.tcp(net, i.host, i.port) else Pinger.icmp(i.host)
                    }
                }
            }.getOrNull()
        }
        // پینگی که این بار گرفته نشد (فقط از داخل تونل ممکن بود) «خراب» علامت نمی‌خورد
        if (store && !(skipped && r == null)) pings[k] = r ?: -1L
        return r
    }

    /** تست پینگ یک کانفیگ */
    suspend fun pingTest(nodeId: String, p: String) {
        val key = "$nodeId/$p"
        if (infos[key] == null) return
        pinging[key] = true
        try { probe(nodeId, p) } finally { pinging[key] = false }
    }

    // ---------------- فروشگاه، تست رایگان، Tonkeeper و خرید تومانی از راه ربات (API خود برنامه در پنل)

    var storeOpen by mutableStateOf(false)
    /** تمدید همین اشتراک (وقتی وارد شده) یا اشتراک تازه */
    var storeRenew by mutableStateOf(false)
    var catalog by mutableStateOf<AppApi.Catalog?>(null)
    var storeBusy by mutableStateOf(false)
    var storeMsg by mutableStateOf<String?>(null)
    /** سفارش TON در انتظار تأیید روی شبکه (برای QR و کپی اگر Tonkeeper نصب نیست) */
    var tonOrder by mutableStateOf<AppApi.TonOrder?>(null)
    var tonWalletMissing by mutableStateOf(false)
    var trialBusy by mutableStateOf(false)
    /** ۱.۴۷: فروشگاه دو مرحله دارد: ۱ پلن و کد تخفیف، ۲ قیمت لحظه‌ای و روش پرداخت */
    var storeStep by mutableIntStateOf(1)
    var storePlan by mutableStateOf<AppApi.Plan?>(null)
    var storeDiscount by mutableStateOf("")
    var quote by mutableStateOf<AppApi.Quote?>(null)
    var quoteBusy by mutableStateOf(false)
    var quoteMsg by mutableStateOf<String?>(null)
    private var quoteJob: kotlinx.coroutines.Job? = null
    /** ۱.۴۷: تخفیف خرید اول این گوشی بعد از تست (از پنل)؛ null یعنی ندارد */
    var offer by mutableStateOf<AppApi.Offer?>(null)
    private var offerAt = 0L

    /** تخفیف این گوشی را از پنل می‌خواند (حداکثر هر ۱۰ دقیقه یک بار، مگر force) */
    fun loadOffer(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - offerAt < 10 * 60_000L) return
        offerAt = now
        bg.launch {
            try {
                offer = withContext(Dispatchers.IO) { AppApi.offer(AppApi.hosts(base), DeviceId.of(ctx)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // بدون تخفیف همه‌چیز مثل قبل کار می‌کند؛ دفعه‌ی بعد دوباره خوانده می‌شود
                offerAt = 0L
                android.util.Log.i("KankiStore", "offer: " + PanelError.of(e).kind.name)
            }
        }
    }
    private var payWatch: PayWatch? = null
    /** «بررسی وضعیت پرداخت» در حال خواندن */
    var payChecking by mutableStateOf(false)

    /** فروشگاه از صفحه‌ی ورود (اشتراک تازه)، اطلاعات حساب «تمدید سرویس» یا آیکون فروشگاه خانه */
    fun openStore(renew: Boolean) {
        storeRenew = renew && loggedIn
        storeMsg = null
        // سفارش TON در انتظار: همان مرحله‌ی پرداخت؛ وگرنه از انتخاب پلن
        storeStep = if (tonOrder != null) 2 else 1
        storeOpen = true
        if (catalog == null && !storeBusy) loadCatalog()
        loadOffer()
    }

    /** مرحله‌ی ۱ → ۲: پلن و کد تخفیف انتخاب شد؛ قیمت لحظه‌ای از پنل خوانده می‌شود */
    fun storeNext(plan: AppApi.Plan, discount: String) {
        storePlan = plan
        storeDiscount = discount.trim()
        storeMsg = null
        storeStep = 2
        loadQuote()
    }

    /** «بازگشت» و دکمه‌ی برگشت گوشی: از مرحله‌ی ۲ به ۱ (سفارش TON در انتظار سر جایش می‌ماند)، از مرحله‌ی ۱ بستن */
    fun storeBack() {
        if (storeStep == 2) { storeStep = 1; storeMsg = null } else storeOpen = false
    }

    fun loadQuote() {
        val p = storePlan ?: return
        quoteJob?.cancel()
        quote = null; quoteMsg = null; quoteBusy = true
        val discount = storeDiscount
        val job = bg.launch {
            try {
                quote = withContext(Dispatchers.IO) { AppApi.quote(AppApi.hosts(base), p.id, discount, DeviceId.of(ctx)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: AppApi.OrderError) {
                quoteMsg = orderErrorText(e.code)
            } catch (e: Exception) {
                quoteMsg = PanelError.of(e).persian
            }
        }
        quoteJob = job
        // فقط درخواست آخر «در حال خواندن» را خاموش می‌کند (درخواست لغوشده‌ی قبلی نه)
        job.invokeOnCompletion { if (quoteJob === job) quoteBusy = false }
    }

    fun loadCatalog() {
        storeBusy = true
        bg.launch {
            try {
                catalog = withContext(Dispatchers.IO) { AppApi.catalog(AppApi.hosts(base)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                storeMsg = PanelError.of(e).persian
            } finally {
                storeBusy = false
            }
        }
    }

    private fun storeCode(): String? = if (storeRenew && loggedIn) code else null

    /** Tonkeeper: سفارش با قیمت خود پنل، باز کردن کیف پول، و هر ۳ ثانیه خواندن وضعیت تا پنل پرداخت را روی شبکه تأیید کند */
    fun payTon(plan: AppApi.Plan, discount: String) {
        if (storeBusy) return
        storeBusy = true; storeMsg = null; tonWalletMissing = false
        bg.launch {
            try {
                val o = withContext(Dispatchers.IO) { AppApi.tonOrder(AppApi.hosts(base), plan.id, storeCode(), discount, DeviceId.of(ctx)) }
                tonOrder = o
                val i = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(o.uri)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                if (i.resolveActivity(ctx.packageManager) != null) runCatching { ctx.startActivity(i) }.onFailure { tonWalletMissing = true }
                else tonWalletMissing = true
                pollOrder(o.orderId, storeCode())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: AppApi.OrderError) {
                storeMsg = orderErrorText(e.code)
            } catch (e: Exception) {
                storeMsg = PanelError.of(e).persian
            } finally {
                storeBusy = false
            }
        }
    }

    private fun orderErrorText(code: String): String = when (code) {
        "ton_unavailable", "rate_unavailable" -> "پرداخت با TON الان در دسترس نیست؛ کمی بعد دوباره امتحان کنید."
        "invalid_discount_code" -> "کد تخفیف معتبر نیست."
        "quote_unavailable" -> "نرخ لحظه‌ای دریافت نشد."
        "unknown_activation_code" -> "این اشتراک پیدا نشد؛ یک بار خارج و دوباره وارد شوید."
        "sales_closed" -> "فروش موقتاً بسته است."
        "bot_unavailable" -> "ربات فعلاً در دسترس نیست؛ کمی بعد دوباره امتحان کنید."
        "plan_not_offered", "unknown_plan", "plan_required" -> "این پلن دیگر فروخته نمی‌شود."
        else -> "درخواست انجام نشد؛ دوباره امتحان کنید."
    }

    /**
     * خواندن وضعیت هر ۳ ثانیه (حداکثر ۳۰ دقیقه) و فوری با برگشتن از Tonkeeper یا دکمه‌ی «بررسی وضعیت پرداخت». فقط «paid» از پنل
     * اشتراک را فعال می‌کند؛ برنامه هرگز خودش پرداخت را تأیید نمی‌کند
     */
    private fun pollOrder(orderId: String, renewing: String?) {
        payWatch?.cancel()
        payWatch = PayWatch(bg, fetch = { woken ->
            val manual = woken && payChecking
            val st = try {
                withContext(Dispatchers.IO) { AppApi.status(AppApi.hosts(base), orderId) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (manual) storeMsg = PanelError.of(e).persian
                null
            } finally {
                if (manual) payChecking = false
            }
            if (manual && st != null && st.status == "pending") toast = tr("پرداخت هنوز روی شبکه دیده نشده؛ چند ثانیه بعد دوباره بررسی می‌شود.")
            st
        }, onFinal = { st ->
            tonOrder = null
            when (st.status) {
                "paid" -> {
                    storeOpen = false
                    toast = tr("پرداخت روی شبکه تأیید شد؛ اشتراک فعال شد ✅")
                    if (renewing != null && renewing == code) refresh() else st.code?.let { login(it) }
                }
                else -> storeMsg = "مهلت این سفارش تمام شد؛ دوباره سفارش دهید."
            }
        })
    }

    /** برگشتن به برنامه (onResume): اگر سفارش TON باز است، همین حالا وضعیتش خوانده می‌شود */
    fun onAppResume() {
        if (tonOrder != null) payWatch?.wake()
    }

    /** دکمه‌ی «بررسی وضعیت پرداخت» (لمس‌های پشت‌سرهم یکی حساب می‌شوند) */
    fun checkPayment() {
        if (payWatch?.manual() == true) { payChecking = true; storeMsg = null }
    }

    /** خرید تومانی: توکن یک‌بارمصرف از پنل و باز کردن ربات تلگرام روی صفحه‌ی پرداخت همان پلن */
    fun payToman(plan: AppApi.Plan) {
        if (storeBusy) return
        storeBusy = true; storeMsg = null
        bg.launch {
            try {
                val link = withContext(Dispatchers.IO) { AppApi.tomanIntent(AppApi.hosts(base), plan.id, storeCode(), DeviceId.of(ctx)) }
                openUrl(ctx, link)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: AppApi.OrderError) {
                storeMsg = orderErrorText(e.code)
            } catch (e: Exception) {
                storeMsg = PanelError.of(e).persian
            } finally {
                storeBusy = false
            }
        }
    }

    /** «دریافت تست رایگان»: یک تست برای هر دستگاه؛ کد فعال‌سازی که پنل داد همان لحظه وارد و فعال می‌شود */
    suspend fun claimTrial() {
        if (trialBusy) return
        trialBusy = true; error = null
        try {
            val r = withContext(Dispatchers.IO) { AppApi.trial(AppApi.hosts(base), DeviceId.of(ctx)) }
            when (r) {
                is AppApi.Trial.Ok -> login(r.code)
                AppApi.Trial.AlreadyClaimed -> error = "تست رایگان قبلاً روی این دستگاه استفاده شده است"
                AppApi.Trial.Off -> error = "تست رایگان فعلاً فعال نیست"
                is AppApi.Trial.Failed -> error = "دریافت تست رایگان انجام نشد؛ دوباره امتحان کنید"
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = PanelError.of(e).persian
        } finally {
            trialBusy = false
        }
    }

    /** بازگشت از ربات بعد از تأیید پرداخت (kankivpn://activated?code=…): همین اشتراک تازه می‌شود، یا کد تازه وارد می‌شود */
    suspend fun ingestReturn(c: String) {
        payWatch?.cancel()
        storeOpen = false
        if (loggedIn && c == code) refresh() else login(c)
    }

    // ---------------- کارت «سرور انتخابی»: انتخاب کشور با همان پروتکل فعال

    var pickerOpen by mutableStateOf(false)
    /** پروتکلی که فهرست کشورها با آن باز شده (همان پروتکل کارت) */
    var pickerProto by mutableStateOf("")

    /** خانواده‌ی یک پروتکل برای انتخاب سرور (AmneziaWG مستقیم و تانل یکی‌اند) */
    fun protoFamily(p: String): String = when (p) {
        "amneziawg", "amneziawg-direct" -> "amnezia"
        else -> p
    }

    /** سرورهایی که پروتکل فعال (همان خانواده) را دارند: (node, protocol)، هر سرور یک بار */
    fun pickerRows(p: String = pickerProto.ifEmpty { proto }): List<Pair<String, String>> {
        val a = account ?: return emptyList()
        val fam = protoFamily(p)
        return a.configs.filter { protoFamily(it.protocol) == fam && hasCfg(it.node, it.protocol) }
            .map { it.node to it.protocol }.distinctBy { it.first }
    }

    /** سرور دیگری با همان پروتکل: قطع و وصل تمیز روی همان پروتکل */
    fun pickServer(id: String, p: String) {
        pickerOpen = false
        if (id == node && p == proto && vstate == VState.ON) return
        if (vstate == VState.CONNECTING || vstate == VState.DISCONNECTING || smartBusy) return
        // گیمینگ و ضد فیلتر انتخاب دستی خودشان را دارند (فهرست بازی‌ها، Xray با شناسه‌ی اینباند)؛ بقیه (هوشمند) همان حالت
        // می‌ماند و فقط سرور عوض می‌شود، روی همان پروتکل
        if (mode == KMode.GAME || mode == KMode.FILTER) { pickFromServers(id, p); return }
        error = null; errorDetail = null
        launchConnect(reconnect = true) {
            node = id
            selectProto(p)
            connect()
        }
    }

    suspend fun disconnect() {
        activeKey = null
        wantOn = false
        wantTry = false
        dnsActive = null
        tryStep = null
        exitIso = null
        withContext(Dispatchers.IO) { VpnEngine.down(ctx) }
        KankiNotif.hide(ctx)
        vstate = VState.OFF
        ping = null
        pingHist.clear()
    }

    /** پینگ واقعی از داخل تونل (HTTP روی اتصال زنده؛ نه HTTPS که چند رفت‌وبرگشت اضافه دارد) */
    suspend fun measurePing() {
        ping = withContext(Dispatchers.IO) { livePingBest() }
    }

    /** خروج کامل: اشتراک و همه‌ی چیزهایی که از آن ذخیره شده (کانفیگ‌ها و کلیدها) از گوشی پاک می‌شود */
    suspend fun logout() {
        disconnect()
        val e = prefs.edit().remove("base").remove("code").remove("node").remove("last_sync").remove("last_usage").remove("ugeo").remove("uiso").remove("sub_base")
        // ۱.۳۷: آدرس‌هایی که از پنل این حساب آمده‌اند با خروج پاک می‌شوند (به حساب بعدی نمی‌رسند)
        SubscriptionApi.panelSubBase = null; SubscriptionApi.preferred = null
        prefs.all.keys
            .filter { it.startsWith("cfg_") || it.startsWith("subhtml_") || it.startsWith("subhost_") || it.startsWith("ngeo_") || it.startsWith("niso_") || it.startsWith("ncity_") }
            .forEach { e.remove(it) }
        e.apply()
        LastConfig.clear(ctx)
        runCatching { java.io.File(ctx.filesDir, "hy2.yaml").delete() }
        dismissed.clear()
        speed = SpeedUi(); netCheck = NetUi(); speedHistory = emptyList(); prefs.edit().remove("speed_hist").apply()
        base = null; code = null; account = null; node = null
        infos.clear(); badCfg.clear()
        pings.clear(); pinging.clear(); udpPings.clear(); tcpPings.clear(); busyTests.clear()
        nodeGeo.clear(); nodeIso.clear(); nodeCity.clear(); exitIso = null; userGeo = null; userIso = null
        smartRows.clear(); smartOpen = false
        pingHist.clear(); pingAllUi = PingAllUi()
        gameSheet = false; filterSheet = false; tab = KTab.HOME
        openNode = null; accountOpen = false
        error = null; errorDetail = null
    }
}

/** ترتیب پروتکل‌ها در تب سرورها، پنل گیمینگ و «تست پینگ همه»: KANKI MIX، Hysteria2، Amnezia، Xray، WireGuard */
/** اسم‌های فنی زیرساخت تانل که در اپ نشان داده نمی‌شوند */
val TECH_NAME = Regex("(?i)fec|kcp|quic|faketcp|game|h2ws|\\bhq\\b|obfs|salamander|mux|dgram|awg")

val PROTO_ORDER = listOf("kankimix", "hysteria2", "amneziawg-direct", "amneziawg", "xray", "wireguard")

/** همان ترتیب برای خانواده‌ها (AmneziaWG تانل و مستقیم یک خانواده‌اند) */
val FAMILY_ORDER = listOf("kankimix", "hysteria2", "amnezia", "xray", "wireguard")

/** پروتکل‌هایی که در گیمینگ پشت دروازه‌ی بازی‌ها می‌روند */
val GAME_GATED = setOf("kankimix", "wireguard", "amneziawg", "amneziawg-direct")

/** خطای اتصال گیمینگ وقتی هیچ بازی‌ای انتخاب یا پیدا نشده */
const val GAME_NONE = "gaming: no game is chosen"

/** پرچم ایران (اول اسم کپی تانل لینک‌های Xray پنل ۳.۳۹: «🇮🇷→🇩🇪 Germany · Trojan») */
const val IR_FLAG = "\uD83C\uDDEE\uD83C\uDDF7"

/** اسم لینک Xray می‌گوید کپی تانل است؟ (فقط وقتی پنل via نداده) */
fun xrayTunnelName(name: String): Boolean {
    val n = name.trim()
    return n.startsWith(IR_FLAG) || n.contains("→") || n.endsWith("(تانل)")
}
