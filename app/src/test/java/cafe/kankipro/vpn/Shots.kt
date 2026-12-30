package cafe.kankipro.vpn

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/*
 * عکس صفحه‌های برنامه، بدون گوشی و شبیه‌ساز: همان صفحه‌های واقعی (HomeContent، SubscriptionContent، …) با
 * داده‌ی نمونه روی Robolectric کشیده می‌شوند و PNG در app/build/shots ذخیره می‌شود.
 * روی گیت‌هاب: .github/workflows/shots.yml (عکس‌ها در شاخه‌ی shots). فقط برای دیدن ظاهر است؛ به
 * کد برنامه دست نمی‌زند.
 */
abstract class ShotsBase {
    init {
        useSoftKeys()
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    protected val out = File(System.getProperty("user.dir") ?: ".", "build/shots").apply { mkdirs() }

    protected fun shotEn(name: String, theme: String, content: @Composable () -> Unit) = shot(name, theme, content, "en")

    protected fun shot(name: String, theme: String = "kanki", content: @Composable () -> Unit) = shot(name, theme, content, "fa")

    /** [act] پیش از عکس (مثل لمس یک فیلتر) */
    protected fun shot(name: String, theme: String, content: @Composable () -> Unit, act: () -> Unit) = shot(name, theme, content, "fa", act)

    private fun shot(name: String, theme: String, content: @Composable () -> Unit, lang: String, act: () -> Unit = {}) {
        ThemeState.set(theme)
        LangState.lang = lang
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (lang == "en") LayoutDirection.Ltr else LayoutDirection.Rtl,
                LocalTextStyle provides TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, color = K.Text),
            ) {
                ThemeState.Animate() // در عکس‌ها تم بلافاصله و بدون درنگ کامل می‌شود
                MaterialTheme(colorScheme = darkColorScheme(primary = K.Gold, background = K.Ink, surface = K.Ink)) {
                    content()
                }
            }
        }
        // انیمیشن‌ها (ستاره‌ها، حلقه‌ی دکمه) چند لحظه جلو می‌روند تا عکس حالت معمول را نشان دهد
        rule.mainClock.advanceTimeBy(2400)
        act()
        rule.mainClock.advanceTimeBy(900)
        rule.waitForIdle()
        File(out, "$name.png").outputStream().use { capture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun capture(): Bitmap = runCatching { rule.onRoot().captureToImage().asAndroidBitmap() }.getOrElse {
        val v = rule.activity.window.decorView.rootView
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
    }

    // ------------------------------------------------------------------ داده‌ی نمونه
    protected val ctx get() = rule.activity

    protected fun countries() = MapData.load(ctx)

    protected val pins = listOf(
        MapPin(Geo(50.1, 8.7), "DE", false), MapPin(Geo(48.9, 2.35), "FR", false),
        MapPin(Geo(52.4, 4.9), "NL", false), MapPin(Geo(41.0, 29.0), "TR", false),
    )

    protected fun home(
        on: Boolean, mode: KMode = KMode.FILTER,
        vs: VState = if (on) VState.ON else VState.OFF, hist: List<Long> = listOf(82, 77, 75, 79, 73, 74, 76, 74),
        alert: RobotAlert? = null,
    ) = HomeUi(
        vstate = vs,
        hasAccount = true,
        loading = false,
        mode = mode,
        live = if (on) LiveUi({ hist.takeLast(3).min() }, { hist }, { 1_350_000 }, { 124_000 }, { 754 }) else LiveUi(),
        alert = alert,
        countries = countries(),
        pins = pins.map { if (it.iso == "DE") it.copy(selected = true) else it },
        userGeo = Geo(35.7, 51.4),
        userIso = "IR",
        exitIso = "DE".takeIf { on },
        sheetOpen = false,
        server = if (on) ServerChipUi("🇩🇪", countryName("DE").orEmpty(), cityName("DE"), "amneziawg", tunnel = true) else null,
        cardName = countryName("DE") + " 1",
        cardIso = "DE",
        cardCity = cityName("DE"),
        cardProto = "AmneziaWG",
        cardTunnel = true,
    )

    protected val robotAlert = RobotAlert("low", 1, "حجم اشتراک شما رو به اتمام است", action = "تمدید", actionId = "buy")

    @Composable
    protected fun Frame(tab: KTab, body: @Composable () -> Unit) {
        KankiBackground {
            Box(Modifier) {
                MainFrame(tab, onTab = {}, onRobot = {}) { if (it == tab) body() }
            }
        }
    }

    /** یک ردیف فهرست به زبان همان عکس، مثل خود برنامه: «آلمان 2» و شهرش */
    protected fun server(node: String, proto: String, iso: String, no: Int, kind: String, ping: Long, side: String) =
        SheetServer(node, proto, flagEmoji(iso).orEmpty(), countryName(iso).orEmpty(), kind, ping, side, city = cityName(iso), no = no)

    protected val account = Account(
        username = "mahtab87", status = "Active", dataRemaining = "1959.20 GB", connections = "1 / 1",
        expiry = "1405/08/24 · 18:20", configs = emptyList(),
        expiresAt = System.currentTimeMillis() + 23L * 86_400_000 + 600_000, limitGb = 1960.0, usedGb = 0.8,
    )

    // ------------------------------------------------------------------ تعریف همه‌ی صفحه‌ها (یک بار، برای همه‌ی تم‌ها)

    /** the login page with an invented code of 26 characters */
    protected fun pgLoginCode(): @Composable () -> Unit = { KankiBackground(calm = true) { LoginContent(TextFieldState("kanki-1-102938475610293847"), null, false, LoginActions()) } }

    /** a refused login, and a connection that failed: the words and the small code for the support */
    protected fun pgLoginError(): @Composable () -> Unit = {
        val e = PanelError(PanelError.Kind.INVALID_CODE)
        KankiBackground(calm = true) { LoginContent(TextFieldState("kanki-1-102938475610293847"), e.persian, false, LoginActions(), e.code) }
    }
    protected fun pgHomeError(): @Composable () -> Unit = {
        Frame(KTab.HOME) { HomeContent(home(false, alert = robotAlertFor(null, 0, CONNECT_FAILED, "timeout", ConnCode.NO_ANSWER)), HomeActions()) }
    }

    protected fun pgHomeOff(): @Composable () -> Unit = { Frame(KTab.HOME) { HomeContent(home(false), HomeActions()) } }
    /** انتخاب خودکار: کره‌ی زمین به رنگ تم به‌جای پرچم */
    protected fun pgHomeAuto(): @Composable () -> Unit = { Frame(KTab.HOME) { HomeContent(home(false, mode = KMode.GAME).copy(auto = true), HomeActions()) } }
    protected fun pgHomeOn(): @Composable () -> Unit = { Frame(KTab.HOME) { HomeContent(home(true), HomeActions()) } }
    /** پیام کوتاه خانه، در جای نوار پینگ و سرعت */
    protected fun pgHomeNotice(): @Composable () -> Unit = {
        Frame(KTab.HOME) { HomeContent(home(false).copy(notice = tr("انتخاب شد؛ برای وصل شدن دکمه‌ی وسط را بزنید")), HomeActions()) }
    }
    protected fun pgHomeConnecting(): @Composable () -> Unit = {
        Frame(KTab.HOME) { HomeContent(home(false, vs = VState.CONNECTING), HomeActions()) }
    }
    protected fun pgHomeAlert(): @Composable () -> Unit = {
        Frame(KTab.HOME) { HomeContent(home(false, alert = robotAlert), HomeActions()) }
    }
    protected fun pgHomeAlertOn(): @Composable () -> Unit = {
        Frame(KTab.HOME) { HomeContent(home(true, alert = robotAlert), HomeActions()) }
    }
    protected fun pgHomeGameOn(): @Composable () -> Unit = {
        Frame(KTab.HOME) { HomeContent(home(true, mode = KMode.GAME), HomeActions()) }
    }
    protected fun pgSub(a: Account = account): @Composable () -> Unit = {
        Frame(KTab.SUB) { SubscriptionContent(subTabUi(a, System.currentTimeMillis()), false, SubTabActions()) }
    }
    /** حساب بی‌سقف: حجم، زمان و دستگاه نامحدود */
    protected val endless get() = account.copy(limitGb = 0.0, usedGb = 0.0, expiresAt = null, connections = "2 / ∞")
    /** رو به پایان: حجم کم و دو روز مانده */
    protected val low get() = account.copy(limitGb = 60.0, usedGb = 57.4, expiresAt = System.currentTimeMillis() + 2L * 86_400_000 + 5_000, connections = "0 / 1")
    /** بیشتر از سقف پلن وصل است */
    protected val crowded get() = account.copy(connections = "4 / 3")
    protected fun pgSettings(): @Composable () -> Unit = {
        Frame(KTab.SETTINGS) { SettingsContent(SettingsUi("", true, true, LangState.lang, 2, BuildConfig.VERSION_NAME), null, SettingsActions(), {}) }
    }
    /** پنلی که از قبل باز است (بی انیمیشن باز شدن) */
    @Composable
    private fun open() = remember { MutableTransitionState(true) }

    protected fun pgGame(init: String = "amnezia", settings: Boolean = false): @Composable () -> Unit = {
        Frame(KTab.HOME) { HomeContent(home(false, mode = KMode.GAME), HomeActions()) }
        // ترکیه: مستقیم ۶۱ و تانلش ۹۰ روبه‌رویش، حتی اگر تانل آلمان (۸۱) بهتر باشد؛ هلند فقط مستقیم
        val servers = listOf(
            server("tr", "amneziawg-direct", "TR", 1, "Amnezia", 61, "direct"),
            server("tr@tunnel", "amneziawg", "TR", 2, "Amnezia", 90, "tunnel"),
            server("de", "amneziawg-direct", "DE", 1, "Amnezia", 68, "direct"),
            server("de@tunnel", "amneziawg", "DE", 2, "Amnezia", 81, "tunnel"),
            server("nl", "amneziawg-direct", "NL", 1, "Amnezia", 95, "direct"),
        )
        GameSheet(
            shown = open(),
            families = listOf(
                GameFamilyUi("amnezia", "Amnezia", servers),
                GameFamilyUi("wireguard", "WireGuard", servers.filter { it.side == "tunnel" }.map { it.copy(proto = "wireguard", kind = "WireGuard") }),
            ),
            initFamily = init, current = "tr|amneziawg-direct", currentAuto = false, busy = false, gameCount = 2, onPickGames = {}, onFamilyShown = {},
            onPick = { _, _ -> }, onFastest = {}, onClose = {}, startInSettings = settings,
        )
    }
    protected fun pgFilter(settings: Boolean = false): @Composable () -> Unit = {
        Frame(KTab.HOME) { HomeContent(home(false, mode = KMode.FILTER), HomeActions()) }
        val x = listOf(
            server("x1", "xray", "DE", 1, "Trojan", 84, "direct"),
            server("x2", "xray", "DE", 2, "Trojan", 131, "tunnel"),
            server("x3", "xray", "TR", 1, "VLESS", 66, "direct"),
            server("x4", "xray", "TR", 2, "VLESS", 118, "tunnel"),
        )
        val awg = listOf(
            server("tr", "amneziawg-direct", "TR", 1, "Amnezia", 61, "direct"),
            server("tr", "amneziawg", "TR", 2, "Amnezia", 92, "tunnel"),
        )
        val fams = listOf(
            GameFamilyUi("xray", "Xray", x),
            GameFamilyUi("amnezia", "Amnezia", awg),
            GameFamilyUi("hysteria2", "Hysteria2", awg.map { it.copy(proto = "hysteria2", kind = "Hysteria2") }),
        )
        FilterSheet(open(), fams, "xray", true, true, false, "x3|xray", false, { _, _ -> }, {}, {}, { _, _ -> }, {}, startInSettings = settings)
    }
    /** یک قدم آموزش ربات روی صفحه‌ی خانه (قدم با guideShot تنظیم می‌شود) */
    protected fun pgGuide(page: @Composable () -> Unit): @Composable () -> Unit = {
        page()
        GuideOverlay {}
    }
    protected fun guideShot(name: String, theme: String, step: Int, page: @Composable () -> Unit) {
        Guide.targets.clear()
        Guide.step = step
        try { shot(name, theme, pgGuide(page)) } finally { Guide.step = -1 }
    }
    /** «بازی‌های مجاز» روی پنل گیمینگ باز، مثل خود برنامه: چیزی از پنل زیر نباید پیدا باشد */
    protected fun pgGameApps(all: List<Triple<String, String, androidx.compose.ui.graphics.Color>> = sampleApps): @Composable () -> Unit = {
        pgGame(settings = true)()
        AppPicker(
            "بازی‌های مجاز", "فقط بازی‌های انتخابی و سرویس‌های گوگل به اینترنت متصل می‌مانند؛ دسترسی سایر برنامه‌ها تا قطع VPN مسدود می‌شود.",
            all.map { (pkg, label, c) -> AppItem(pkg, label, Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888).apply { eraseColor(c.toArgb()) }.asImageBitmap()) },
            games = all.map { it.first }.toSet(), selected = all.take(2).map { it.first }, onToggle = {}, onClose = {}, gamesOnly = true,
        )
    }
    private val sampleApps = listOf(
        Triple("com.example.tdm", "Kanki TDM", androidx.compose.ui.graphics.Color(0xFF8A6BD1)), Triple("com.tencent.ig", "PUBG MOBILE", androidx.compose.ui.graphics.Color(0xFFC79A3B)),
        Triple("com.example.chess", "شطرنج آنلاین", androidx.compose.ui.graphics.Color(0xFF5B7F95)), Triple("com.garena.game.codm", "Call of Duty: Mobile", androidx.compose.ui.graphics.Color(0xFF4A4F55)),
    )
    protected fun pgIntro(): @Composable () -> Unit = { SplashVisual { .68f } }
    protected fun pgUnlock(at: Float): @Composable () -> Unit = { UnlockVisual { at } }

    // ------------------------------------------------------------------ فریم‌های انیمیشن (برای GIF)

    /**
     * صفحه‌ی اول در حالت گیمینگ، هر ۵۰ میلی‌ثانیه یک فریم (build/shots/frames/game-NNN.jpg):
     * خاموش با «ضد فیلتر» ← انتخاب گیمینگ ← در حال اتصال ← وصل، و هر ۱.۵ ثانیه یک نمونه‌ی تازه‌ی پینگ (یکی با پرش بزرگ).
     */
    /**
     * فقط دکمه‌ی اتصال در حالت گیمینگ از نزدیک (build/shots/frames/orb-NNN.jpg، هر ۵۰ میلی‌ثانیه): انتخاب گیمینگ ←
     * در حال اتصال ← وصل؛ هر ۱.۵ ثانیه یک نمونه‌ی پینگ (با چند پرش بزرگ). سریع‌تر از z_game_frames (بدون نقشه). طولانی است، پس روی گیت‌هاب اجرا نمی‌شود؛ فقط با
     * KANKI_ORB=1 (مثلاً KANKI_ORB=1 gradle :app:testDebugUnitTest --tests "cafe.kankipro.vpn.Shots.z_orb_frames").
     */
    @Test fun z_orb_frames() {
        org.junit.Assume.assumeTrue(System.getenv("KANKI_ORB") != null)
        ThemeState.set("malt")
        LangState.lang = "fa"
        val mode = mutableStateOf(KMode.FILTER)
        val vs = mutableStateOf(VState.OFF)
        val hist = mutableStateOf(listOf<Long>(41, 39, 44, 38, 40, 37, 42, 39))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalTextStyle provides TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, color = K.Text),
            ) {
                val on = vs.value == VState.ON
                KankiBackground {
                    Box(Modifier.align(Alignment.Center).size(300.dp).testTag("orb"), contentAlignment = Alignment.Center) {
                        val ui = home(on, mode = mode.value, vs = vs.value, hist = hist.value)
                        OrbButton(ui, enabled = true) {}
                    }
                }
            }
        }
        val dir = File(out, "frames").apply { mkdirs() }
        var n = 0
        val samples = listOf<Long>(39, 41, 92, 45, 150, 46, 40, 38)
        fun grab(count: Int, onFrame: (Int) -> Unit = {}) = repeat(count) { i ->
            onFrame(i)
            rule.mainClock.advanceTimeBy(50)
            val b = rule.onNodeWithTag("orb").fetchSemanticsNode().boundsInRoot
            val full = capture()
            val big = Bitmap.createBitmap(full, b.left.toInt(), b.top.toInt(), b.width.toInt(), b.height.toInt())
            File(dir, String.format(java.util.Locale.US, "orb-%03d.jpg", n++)).outputStream().use { big.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            listOf(big, full).distinct().forEach { it.recycle() }
        }
        rule.mainClock.advanceTimeBy(1500)
        grab(10)
        mode.value = KMode.GAME
        grab(24)
        vs.value = VState.CONNECTING
        grab(60)
        vs.value = VState.ON
        grab(260) { i ->
            if (i % 30 == 20) hist.value = (hist.value + samples[(i / 30) % samples.size]).takeLast(12)
        }
    }

    @Test fun z_game_frames() {
        org.junit.Assume.assumeTrue(System.getenv("KANKI_ORB") != null)
        ThemeState.set("malt")
        LangState.lang = "fa"
        val mode = mutableStateOf(KMode.FILTER)
        val vs = mutableStateOf(VState.OFF)
        val hist = mutableStateOf(listOf<Long>(41, 39, 44, 38, 40, 37, 42, 39))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalTextStyle provides TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, color = K.Text),
            ) {
                MaterialTheme(colorScheme = darkColorScheme(primary = K.Gold, background = K.Ink, surface = K.Ink)) {
                    val on = vs.value == VState.ON
                    Frame(KTab.HOME) {
                        HomeContent(home(on, mode = mode.value, vs = vs.value, hist = hist.value), HomeActions())
                    }
                }
            }
        }
        val dir = File(out, "frames").apply { mkdirs() }
        var n = 0
        val samples = listOf<Long>(39, 92, 45, 38)
        fun grab(count: Int, onFrame: (Int) -> Unit = {}) = repeat(count) { i ->
            onFrame(i)
            rule.mainClock.advanceTimeBy(50)
            val big = capture()
            val small = Bitmap.createScaledBitmap(big, big.width * 2 / 3, big.height * 2 / 3, true)
            File(dir, String.format(java.util.Locale.US, "game-%03d.jpg", n++)).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            if (small !== big) small.recycle()
            big.recycle()
        }
        rule.mainClock.advanceTimeBy(1500)
        grab(12)
        mode.value = KMode.GAME
        grab(18)
        vs.value = VState.CONNECTING
        grab(56)
        vs.value = VState.ON
        grab(100) { i ->
            if (i % 30 == 20) hist.value = (hist.value + samples[(i / 30) % samples.size]).takeLast(12)
        }
    }
}

/**
 * کوچک‌ترین گوشی (۳۶۰×۶۴۰dp): صفحه‌ی خانه در هر حالت (خاموش، در حال اتصال، وصل، هشدار ربات) و گیمینگ وصل باید بدون اسکرول جا شود و
 * چیزی زیر نوار پایین نرود؛ آموزش، پنل‌ها و دو تب دیگر هم. عکس‌ها با پیشوند s640-.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
class ShotsSmall : ShotsBase() {
    @Test fun w01() = shot("s640-kanki-01-home-off", "kanki", pgHomeOff())
    @Test fun w01b() = shot("s640-kanki-00b-login-code", "kanki", pgLoginCode())
    @Test fun w01c() = shot("s640-kanki-03-home-notice", "kanki", pgHomeNotice())
    @Test fun w02() = shot("s640-kanki-02-home-on", "kanki", pgHomeOn())
    @Test fun w03() = shotEn("s640-kanki-en-02-home-on", "kanki", pgHomeOn())
    @Test fun w04() = shot("s640-kanki-11-home-connecting", "kanki", pgHomeConnecting())
    @Test fun w05() = shot("s640-kanki-13-home-alert-on", "kanki", pgHomeAlertOn())
    @Test fun w06() = shot("s640-kanki-13-home-alert", "kanki", pgHomeAlert())
    @Test fun w06b() = shot("s640-kanki-13b-home-error", "kanki", pgHomeError())
    @Test fun w06c() = shotEn("s640-kanki-en-13b-home-error", "kanki", pgHomeError())
    @Test fun w06d() = shot("s640-kanki-00c-login-error", "kanki", pgLoginError())
    @Test fun w07() = shot("s640-kanki-14-home-game-on", "kanki", pgHomeGameOn())
    @Test fun w07b() = shotEn("s640-kanki-en-14-home-game-on", "kanki", pgHomeGameOn())
    @Test fun w08() = shot("s640-malt-01-home-off", "malt", pgHomeOff())
    @Test fun w09() = shot("s640-malt-02-home-on", "malt", pgHomeOn())
    @Test fun w10() = shot("s640-kanki-05-sub", "kanki", pgSub())
    @Test fun w11() = shot("s640-kanki-06-settings", "kanki", pgSettings())
    @Test fun w12() = shot("s640-kanki-08-gaming", "kanki", pgGame())
    @Test fun w13() = shot("s640-kanki-10-filter", "kanki", pgFilter())
    @Test fun w14() = shot("s640-kanki-10b-filter-settings", "kanki", pgFilter(settings = true))
    @Test fun w15() = guideShot("s640-kanki-12-guide-connect", "kanki", 1, pgHomeOff())
    @Test fun w16() = guideShot("s640-kanki-12-guide-modes", "kanki", 2, pgHomeOff())
    @Test fun w18() = guideShot("s640-kanki-15-guide-robot", "kanki", 5, pgHomeOff())
    @Test fun w17() = guideShot("s640-kanki-13-guide-server", "kanki", 3, pgHomeOff())
}

/** همان گوشی کوچک با قلم بزرگ گوشی (۱.۳): نوشته‌ها باید داخل کارت‌ها و گنبد بمانند */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi", fontScale = 1.3f)
class ShotsBigFont : ShotsBase() {
    @Test fun f01() = shot("f130-kanki-01-home-off", "kanki", pgHomeOff())
    @Test fun f02() = shot("f130-malt-02-home-on", "malt", pgHomeOn())
    @Test fun f03() = shotEn("f130-tiffany-en-02-home-on", "tiffany", pgHomeOn())
    @Test fun f05() = shot("f130-vulcan-05-sub", "vulcan", pgSub(crowded))
}

/** گوشی‌های میانی (۳۶۰×۷۴۰ و ۳۹۳×۸۵۰): همان حالت‌های صفحه‌ی خانه، برای چک جا شدن بدون اسکرول */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xxhdpi")
class ShotsMid : ShotsBase() {
    @Test fun a01() = shot("s740-kanki-01-home-off", "kanki", pgHomeOff())
    @Test fun a02() = shot("s740-kanki-02-home-on", "kanki", pgHomeOn())
    @Test fun a05() = shot("s740-kanki-13-home-alert", "kanki", pgHomeAlert())
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h850dp-xxhdpi")
class ShotsTall : ShotsBase() {
    @Test fun b01() = shot("s850-kanki-01-home-off", "kanki", pgHomeOff())
    @Test fun b02() = shot("s850-kanki-02-home-on", "kanki", pgHomeOn())
    @Test fun b05() = shot("s850-kanki-13-home-alert", "kanki", pgHomeAlert())
}

// ------------------------------------------------------------------ عکس‌های اصلی: همه‌ی صفحه‌ها در هر چهار تم (۴۱۱×۹۱۵dp)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
class Shots : ShotsBase() {
    @Test fun l01() = shot("kanki-00-login", "kanki") { KankiBackground(calm = true) { LoginScreen(AppState.from(ctx)) } }
    @Test fun l02() = shot("malt-00-login", "malt") { KankiBackground(calm = true) { LoginScreen(AppState.from(ctx)) } }
    @Test fun l03() = shot("vulcan-00b-login-code", "vulcan", pgLoginCode())
    @Test fun l04() = shotEn("tiffany-en-00b-login-code", "tiffany", pgLoginCode())

    // ------------------------------------------------------------------ Kanki Default
    @Test fun m01() = shot("kanki-01-home-off", "kanki", pgHomeOff())
    @Test fun m02() = shot("kanki-02-home-on", "kanki", pgHomeOn())
    @Test fun m05() = shot("kanki-05-sub", "kanki", pgSub())
    @Test fun m05b() = shot("kanki-05c-sub-unlimited", "kanki", pgSub(endless))
    @Test fun m05c() = shot("kanki-05d-sub-low", "kanki", pgSub(low))
    @Test fun m06() = shot("kanki-06-settings", "kanki", pgSettings())
    @Test fun m06d() = shot("kanki-06c-settings-end", "kanki", pgSettings()) { rule.onNode(hasScrollAction()).performTouchInput { swipeUp(durationMillis = 90) } }
    @Test fun v06b() = shot("vulcan-06c-settings-end", "vulcan", pgSettings()) { rule.onNode(hasScrollAction()).performTouchInput { swipeUp(durationMillis = 90) } }
    @Test fun m06b() = shot("kanki-05b-purchase-done", "kanki") {
        pgSub()()
        PurchaseDoneCard(PurchaseDone(PurchaseChange.RENEWED, "142", "1405/11/04")) {}
    }
    @Test fun m06c() = shot("kanki-06b-logout", "kanki") { pgSettings()(); LogoutDialog({}, {}) }
    @Test fun m08() = shot("kanki-08-gaming", "kanki", pgGame())
    // WireGuard در این نمونه کانفیگ مستقیم ندارد: آن گزینه پیدا ولی خاموش است
    @Test fun m08b() = shot("kanki-08d-gaming-side-off", "kanki", pgGame("wireguard"))
    // دکمه‌ی ورود که منتظر است
    @Test fun m00w() = shot("kanki-00w-login-wait", "kanki") { KankiBackground(calm = true) { LoginContent(TextFieldState("kanki-1-102938475610293847"), null, true, LoginActions()) } }
    @Test fun m08c() = shot("kanki-08c-gaming-settings", "kanki", pgGame(settings = true))
    @Test fun m08d() = shot("kanki-08e-game-apps", "kanki", pgGameApps())
    @Test fun m09() = shot("kanki-09-intro", "kanki", pgIntro())
    @Test fun m09b() = shot("kanki-09b-unlock", "kanki", pgUnlock(.36f))
    @Test fun g09() = shot("malt-09b-unlocked", "malt", pgUnlock(.80f))
    @Test fun m10() = shot("kanki-10-filter", "kanki", pgFilter())
    @Test fun m11() = shot("kanki-11-game-on", "kanki", pgHomeGameOn())

    // ------------------------------------------------------------------ انگلیسی: چیدمان آینه و هیچ اسم فارسی
    @Test fun e01() = shotEn("kanki-en-01-home-off", "kanki", pgHomeOff())
    @Test fun e02() = shotEn("kanki-en-02-home-on", "kanki", pgHomeOn())
    @Test fun e05() = shotEn("kanki-en-05-sub", "kanki", pgSub())
    @Test fun e06() = shotEn("kanki-en-06-settings", "kanki", pgSettings())
    @Test fun e08() = shotEn("kanki-en-08e-game-apps", "kanki", pgGameApps())
    @Test fun e10() = shotEn("kanki-en-10-filter", "kanki", pgFilter())
    @Test fun e10b() = shotEn("kanki-en-10b-filter-settings", "kanki", pgFilter(settings = true))

    @Test fun e01v() = shotEn("vulcan-en-02-home-on", "vulcan", pgHomeOn())
    @Test fun e01g() = shotEn("malt-en-05-sub", "malt", pgSub(crowded))
    @Test fun e01t() = shotEn("tiffany-en-01-home-off", "tiffany", pgHomeOff())

    // ------------------------------------------------------------------ Vulcanico
    @Test fun v01() = shot("vulcan-01-home-off", "vulcan", pgHomeOff())
    @Test fun v01a() = shot("vulcan-01a-home-auto", "vulcan", pgHomeAuto())
    @Test fun m01a() = shot("kanki-01a-home-auto", "kanki", pgHomeAuto())
    @Test fun g01a() = shot("malt-01a-home-auto", "malt", pgHomeAuto())
    @Test fun t01a() = shot("tiffany-01a-home-auto", "tiffany", pgHomeAuto())
    @Test fun v02() = shot("vulcan-02-home-on", "vulcan", pgHomeOn())
    @Test fun v03() = shot("vulcan-03-home-notice", "vulcan", pgHomeNotice())
    @Test fun v04() = shot("vulcan-10-filter", "vulcan", pgFilter())
    @Test fun v05() = shot("vulcan-05-sub", "vulcan", pgSub())
    @Test fun v06() = shot("vulcan-06-settings", "vulcan", pgSettings())
    @Test fun v08() = shot("vulcan-08c-gaming-settings", "vulcan", pgGame(settings = true))
    @Test fun v08b() = shot("vulcan-08e-game-apps", "vulcan", pgGameApps())
    @Test fun v09() = shot("vulcan-09-intro", "vulcan", pgIntro())
    @Test fun v10() = shot("vulcan-10b-filter-settings", "vulcan", pgFilter(settings = true))
    @Test fun v11() = shot("vulcan-11-game-on", "vulcan", pgHomeGameOn())

    // ------------------------------------------------------------------ Gold Matte
    @Test fun g01() = shot("malt-01-home-off", "malt", pgHomeOff())
    @Test fun g02() = shot("malt-02-home-on", "malt", pgHomeOn())
    @Test fun g05() = shot("malt-05-sub", "malt", pgSub())
    @Test fun g06() = shot("malt-06-settings", "malt", pgSettings())
    @Test fun g08() = shot("malt-08-gaming", "malt", pgGame())
    @Test fun g08b() = shot("malt-08e-game-apps", "malt", pgGameApps())
    @Test fun g11() = shot("malt-11-game-on", "malt", pgHomeGameOn())

    // ------------------------------------------------------------------ Tiffany Pro
    @Test fun t01() = shot("tiffany-01-home-off", "tiffany", pgHomeOff())
    @Test fun t02() = shot("tiffany-02-home-on", "tiffany", pgHomeOn())
    @Test fun t05() = shot("tiffany-05-sub", "tiffany", pgSub())
    @Test fun t06() = shot("tiffany-06-settings", "tiffany", pgSettings())
    @Test fun t08() = shot("tiffany-08-gaming", "tiffany", pgGame())
    @Test fun t08b() = shot("tiffany-08e-game-apps", "tiffany", pgGameApps())
    @Test fun t10() = shot("tiffany-10-filter", "tiffany", pgFilter())
    @Test fun t11() = shot("tiffany-11-game-on", "tiffany", pgHomeGameOn())

    // ------------------------------------------------------------------ ربات راهنما: هر قدم (0 تا 5) روی صفحه‌ی خودش
    @Test fun r01() = guideShot("malt-12-guide-hello", "malt", 0, pgHomeOff())
    @Test fun r03() = guideShot("kanki-12-guide-connect", "kanki", 1, pgHomeOff())
    @Test fun r06() = guideShot("vulcan-12-guide-modes", "vulcan", 2, pgHomeOff())
    @Test fun r02() = guideShot("malt-13-guide-server", "malt", 3, pgHomeOff())
    @Test fun r07() = guideShot("vulcan-13-guide-store", "vulcan", 4, pgHomeOff())
    @Test fun r05() = guideShot("malt-15-guide-robot", "malt", 5, pgHomeOff())
    @Test fun r04() {
        Guide.asking = true
        try { shot("malt-14-guide-ask", "malt", pgGuide(pgHomeOff())) } finally { Guide.asking = false }
    }
}
