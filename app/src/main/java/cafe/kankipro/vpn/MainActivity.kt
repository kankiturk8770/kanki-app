package cafe.kankipro.vpn

import androidx.compose.foundation.layout.fillMaxSize
import android.app.Activity
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // همه‌ی تم‌ها تیره‌اند: آیکن‌های نوار بالا (ساعت، آنتن، باتری) و پایین همیشه روشن، حتی وقتی گوشی در حالت روشن است
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        // نوار بالا و نوار سه‌دکمه‌ای پایین هم شفاف بمانند: بعضی گوشی‌ها (MIUI/HyperOS) رویشان نوار تیره می‌کشند (همین در تم: values-v29)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        super.onCreate(savedInstanceState)
        LiveTest.take(this, intent)
        // زبان ذخیره‌شده پیش از اولین فریم خوانده می‌شود (AppState آن را بار می‌کند)، تا جهت صفحه از همان اول درست باشد
        AppState.from(this)
        setContent {
            // ۱.۴۶: انگلیسی همیشه چپ‌به‌راست، فارسی راست‌به‌چپ، مستقل از زبان گوشی: جهت Compose، جهت پنجره و زبان Activity
            val en = LangState.en
            LaunchedEffect(en) { lockDirection(en) }
            CompositionLocalProvider(
                LocalLayoutDirection provides if (en) LayoutDirection.Ltr else LayoutDirection.Rtl,
                LocalTextStyle provides TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, color = K.Text),
            ) {
                MaterialTheme(colorScheme = darkColorScheme(primary = K.Gold, onPrimary = K.OnPrimary, background = K.Ink, surface = K.Ink)) {
                    App()
                }
            }
        }
    }

    /** برگشتن از ربات تلگرام: تمدیدی که آن‌جا شروع شده همین حالا بررسی می‌شود */
    override fun onResume() {
        super.onResume()
        AppState.from(this).onAppResume()
    }

    override fun onPause() {
        AppState.from(this).onAppPause()
        super.onPause()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        LiveTest.take(this, intent)
    }

    /** جهت پنجره و زبان منابع Activity همراه زبان برنامه (دیالوگ‌ها و پنجره‌های سیستمی هم همین جهت را می‌گیرند) */
    @Suppress("DEPRECATION")
    private fun lockDirection(en: Boolean) {
        // nu-latn: the platform's own formatters and pickers write 0-9 too, the direction stays right to left
        val loc = if (en) java.util.Locale.ENGLISH else java.util.Locale.forLanguageTag("fa-IR-u-nu-latn")
        window.decorView.layoutDirection = if (en) android.view.View.LAYOUT_DIRECTION_LTR else android.view.View.LAYOUT_DIRECTION_RTL
        val conf = android.content.res.Configuration(resources.configuration)
        conf.setLocale(loc)
        conf.setLayoutDirection(loc)
        resources.updateConfiguration(conf, resources.displayMetrics)
    }
}

/**
 * فقط نسخه‌ی تست (debuggable، که منتشر نمی‌شود؛ نسخه‌ی release این را نادیده می‌گیرد): تست زنده‌ی شبیه‌ساز
 * (.github/live/android.sh) با یک intent یک کانفیگ مشخص را در یک حالت وصل می‌کند و وضعیت را در logcat (KankiLive) می‌نویسد.
 *   am start -n cafe.kankipro.vpn/.MainActivity --es kk_pick "node|protocol" --es kk_mode game --es kk_games "pkg1,pkg2" [--es kk_nogate 1]
 */
object LiveTest {
    @Volatile var pick: String? = null
    @Volatile var mode: String? = null
    @Volatile var games: String? = null
    /** kk_nogate=1: گیمینگ بی دروازه‌ی بازی‌ها، تا خود هسته‌ی WireGuard/AmneziaWG جدا تست شود */
    @Volatile var noGate = false
    @Volatile var gen = 0

    fun on(ctx: android.content.Context) = (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun take(ctx: android.content.Context, i: android.content.Intent?) {
        if (i == null || !on(ctx)) return
        log("intent ${i.getStringExtra("kk_pick")} ${i.getStringExtra("kk_mode")}")
        i.getStringExtra("kk_pick")?.let { pick = it; mode = i.getStringExtra("kk_mode"); games = i.getStringExtra("kk_games"); noGate = i.getStringExtra("kk_nogate") == "1"; gen++ }
    }

    fun log(m: String) = android.util.Log.i("KankiLive", m)
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val state = remember { AppState.from(ctx) }

    var afterGrant by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) afterGrant?.invoke()
        else state.fail("برای اتصال باید اجازه‌ی VPN را تأیید کنید.", ConnCode.PERMISSION)
        afterGrant = null
    }
    // درخواست مجوز VPN: با بسته‌شدن صفحه آزاد می‌شود تا صفحه‌ی قدیمی در حافظه نماند
    DisposableEffect(state, permission) {
        state.requestVpn = { onGranted ->
            val intent = VpnService.prepare(ctx)
            if (intent == null) onGranted() else { afterGrant = onGranted; permission.launch(intent) }
        }
        onDispose { state.requestVpn = null }
    }

    // دکمه‌ی اصلی: وصل/قطع بر اساس حالت فعال؛ هنگام اتصال، لمس یعنی لغو
    fun toggle() = state.toggleMain()

    // اجازه‌ی نوتیفیکیشن (اندروید ۱۳ به بالا) برای نمایش سرعت در نوار اعلان
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    var splash by rememberSaveable { mutableStateOf(true) }

    // بارگذاری اطلاعات و اتصال خودکار. اتصال خودکار فقط یک بار برای هر باز شدن برنامه: چرخش صفحه یا برگشتن به آن، اتصالی را که
    // کاربر خودش قطع کرده دوباره وصل نمی‌کند (خود همین اجرای برنامه در صفحه‌ی ذخیره‌شده می‌ماند)
    val run = remember { android.os.Process.getStartElapsedRealtime() }
    var autoRun by rememberSaveable { mutableLongStateOf(-1L) }
    LaunchedEffect(state.loggedIn) {
        if (state.loggedIn) {
            state.startupLoad()
            if (autoRun != run) {
                autoRun = run
                if (state.autoConnect && state.vstate == VState.OFF && state.account != null) toggle()
            }
        }
    }

    // تست زنده (فقط نسخه‌ی تست): فهرست کانفیگ‌ها، وصل شدن به کانفیگ خواسته‌شده و وضعیت هر ۲ ثانیه در logcat
    if (LiveTest.on(ctx)) LaunchedEffect(state.loggedIn) {
        var done = -1
        while (true) {
            val a = state.account
            if (a != null && LiveTest.gen != done && LiveTest.pick != null) {
                done = LiveTest.gen
                a.configs.forEach { c -> LiveTest.log("cfg ${c.node}|${c.protocol} side=${state.cfgSide(c.node, c.protocol)} tag=${state.cfgTag(c.node, c.protocol)} port=${state.infos["${c.node}/${c.protocol}"]?.port}") }
                val (n, p) = (LiveTest.pick ?: "").split("|").let { it[0] to it.getOrElse(1) { "" } }
                // «PINGALL|»: پینگ همه‌ی کانفیگ‌ها با همان «تست پینگ همه» و سنجش گیمینگ، نتیجه‌ی هر کدام در logcat
                if (n == "PINGALL") {
                    state.pingAll()
                    listOf("amnezia", "wireguard").forEach { state.measureFamily(it) }
                    kotlinx.coroutines.delay(45_000)
                    a.configs.forEach { c ->
                        val k = "${c.node}/${c.protocol}"
                        LiveTest.log("ping ${c.node}|${c.protocol} side=${state.cfgSide(c.node, c.protocol)} vpn=${state.vstate} ping=${state.protoPing(c.node, c.protocol)} q=${state.gameQ[k]} info=${state.infos.containsKey(k)} series=${state.gameSeries[k]?.joinToString(",") { it?.toString() ?: "x" }}")
                    }
                    LiveTest.log("pingall done")
                    continue
                }
                LiveTest.games?.takeIf { it != "-" }?.let { g -> state.setGameApps(g.split(",").map { it.trim() }.filter { it.isNotEmpty() }) }
                state.changeMode(KMode.of(LiveTest.mode ?: "game"))
                LiveTest.log("pick $n|$p mode=${state.mode.key} games=${state.gameApps.toList()}")
                state.connectTo(n, p)
            }
            LiveTest.log("state ${state.vstate} mode=${state.mode.key} err=${state.error ?: ""} code=${state.supportCode ?: ""} detail=${state.errorDetail ?: ""}")
            kotlinx.coroutines.delay(2000)
        }
    }

    // صفحه‌ها روی یک زمینه‌ی مات ثابت، با گذر پیوسته و بی فریم خالی ([StageFade]). صفحه‌ی شروع روی همه‌ی این‌هاست و از روی خانه‌ی آماده کنار می‌رود
    // ([Curtain])
    val stage = when {
        state.unlocking -> Stage.UNLOCK
        state.leaving -> Stage.LEAVING
        state.loggedIn -> Stage.HOME
        else -> Stage.LOGIN
    }
    Curtain(splash, cover = { SplashScreen { splash = false } }) {
        KankiBackground(calm = stage != Stage.HOME) {
            Box(Modifier.fillMaxSize().turnover(LangState.next, state::setLang)) {
                StageFade(stage, shrinks = { it == Stage.LOGIN }) { s ->
                    when (s) {
                        Stage.UNLOCK -> UnlockScreen { state.unlocking = false }
                        Stage.LEAVING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(28.dp) }
                        Stage.HOME -> MainScreen(state) { toggle() }
                        // با کیبورد هم: فرم کوتاه می‌شود و اسکرول می‌خورد، نه این که دکمه‌ی «ورود» زیر کیبورد بماند
                        Stage.LOGIN -> Box(Modifier.safeDrawingPadding()) { LoginScreen(state) }
                    }
                }
            }
        }
    }
}

/** صفحه‌های اصلی برنامه. [LEAVING]: خروج از حساب تا بسته شدن کامل تونل؛ اگر وصل نباشد آن‌قدر کوتاه است که دیده نمی‌شود */
private enum class Stage { LOGIN, UNLOCK, HOME, LEAVING }
