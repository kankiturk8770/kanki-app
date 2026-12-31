package cafe.kankipro.vpn

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// اتصال صفحه‌ها (NavBar، HomeUi، SheetsUi، SubTab، SettingsUi) به وضعیت برنامه (AppState) و کارهای اندرویدی

/** نسخه‌ی برنامه؛ مستقیم از خود اپ خوانده می‌شود تا همیشه با build.gradle.kts یکی باشد */
@Suppress("DEPRECATION")
fun appVersion(ctx: Context): String =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

/** a web page link (http or https): never intent:, file:, content:, javascript: or a custom scheme from a panel or a page */
fun isWebUrl(url: String): Boolean =
    url.none { it.isWhitespace() || it.isISOControl() } && url.toUri().let { u -> u.scheme?.lowercase() in setOf("https", "http") && !u.host.isNullOrEmpty() }

/** opens a web page in the browser; false when [url] is not one or nothing on the phone opens it */
fun openUrl(ctx: Context, url: String): Boolean =
    isWebUrl(url) && start(ctx, Intent(Intent.ACTION_VIEW, url.toUri()))

/** starts another app's screen; false (and logged) when nothing on the phone opens it */
private fun start(ctx: Context, i: Intent): Boolean = try {
    ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: android.content.ActivityNotFoundException) {
    android.util.Log.w("KankiUi", "no app opens ${i.action}")
    false
}

private val TG_NAME = Regex("[A-Za-z][A-Za-z0-9_]{3,31}")
private val TG_START = Regex("[A-Za-z0-9_-]{1,64}")

/** t.me/<name>[?start=…] as Telegram's own link (tg://resolve); null when [url] is anything else: only such a link ever leaves http(s) */
fun telegramDeepLink(url: String): Uri? {
    if (!isWebUrl(url)) return null
    val u = url.toUri()
    val name = u.pathSegments.singleOrNull()?.takeIf { TG_NAME.matches(it) }
    if (u.scheme?.lowercase() != "https" || u.authority?.lowercase() != "t.me" || name == null || u.queryParameterNames.any { it != "start" }) return null
    val start = u.getQueryParameter("start")
    if (start != null && !TG_START.matches(start)) return null
    return Uri.Builder().scheme("tg").authority("resolve").appendQueryParameter("domain", name)
        .apply { if (start != null) appendQueryParameter("start", start) }.build()
}

/** the bot or support: straight in the Telegram app (no browser page in between); a phone without it gets the t.me page */
fun openTelegram(ctx: Context, url: String): Boolean =
    telegramDeepLink(url)?.let { start(ctx, Intent(Intent.ACTION_VIEW, it)) } == true || openUrl(ctx, url)

/** صفحه‌ی VPN تنظیمات اندروید: «همیشه روشن» و بستن اینترنت بی VPN فقط آن‌جاست. راهنمایش پیام خود اندروید است، چون برنامه دیگر جلوی چشم نیست */
private fun AppState.openVpnSettings(ctx: Context) {
    if (start(ctx, Intent(android.provider.Settings.ACTION_VPN_SETTINGS)))
        Toast.makeText(ctx, tr("Kanki VPN را انتخاب و «همیشه روشن» را فعال کنید"), Toast.LENGTH_SHORT).show()
    else toast = tr("تنظیمات VPN این گوشی باز نشد؛ آن را از تنظیمات اندروید باز کنید.")
}

private fun shareBot(ctx: Context) {
    start(ctx, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText()), tr("معرفی کانکی")))
}

/** متن «معرفی به دوستان» به زبان برنامه، با لینک تست رایگان ربات */
fun shareText(): String = tr("کانکی وی‌پی‌ان 🔐 با پروتکل‌های ایکس‌ری، امنزیا، وایرگارد و هیستریا") + "\n" + trf("تست رایگان: %s", BOT_TRIAL_URL)

/**
 * کد اشتراک در کلیپ‌بورد (همیشه خود کد، هیچ‌وقت لینک اشتراک)؛ جواب، پیام کوتاهی است که باید نشان داده شود. کد حساس علامت می‌خورد تا اندروید
 * ۱۳ به بالا هم متنش را در پیش‌نمایش کپی روی صفحه نشان ندهد.
 */
fun copyCode(ctx: Context, code: String?): String {
    if (code.isNullOrBlank()) return "کدی برای کپی نیست"
    val clip = android.content.ClipData.newPlainText("Kanki", code)
    clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
    return "کد اشتراک کپی شد"
}

// ================================================================== ورود

/** صفحه‌ی ورود: کد یا لینک اشتراک ([PanelLink]) به وضعیت برنامه؛ ظاهرش [LoginContent] */
@Composable
fun LoginScreen(state: AppState) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val code = rememberTextFieldState()
    // اگر لینک کامل جای‌گذاری شود، در کادر فقط کد دیده می‌شود و آدرس پنل همین‌جا نگه داشته می‌شود
    var baseHint by remember { mutableStateOf<String?>(null) }
    fun read(raw: String): String {
        val n = PanelLink.parse(raw) as? PanelLink.Input.Code
        state.error = null
        // a code typed or pasted without its panel's address never keeps the address of an earlier pasted link
        baseHint = n?.origin
        return if (n?.origin != null) n.code else raw
    }
    LaunchedEffect(Unit) { Sfx.preload(ctx, R.raw.kanki_switch) }
    val focus = LocalFocusManager.current
    LoginContent(
        // ورود که پذیرفته شد دکمه تا رفتن کامل این صفحه «لطفاً صبر کنید…» می‌ماند
        code, state.error, state.loading || state.unlocking,
        LoginActions(
            read = ::read,
            login = { focus.clearFocus(); scope.launch { state.login(code.text.toString(), baseHint) } },
            paste = { clip.getText()?.text?.let { code.setTextAndPlaceCursorAtEnd(read(it)) } },
            trial = { state.trialInBot() },
            buy = { state.buyInBot() },
            support = { state.openSupport() },
            setLang = { LangState.next = it },
        ),
        state.supportCode,
    )
}

// ================================================================== قاب اصلی

@Composable
fun MainScreen(state: AppState, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tab = state.tab
    var showSplit by remember { mutableStateOf(false) }
    var askLogout by remember { mutableStateOf(false) }
    var signOut by remember { mutableStateOf(false) }

    // نقشه‌ی کشورها (یک بار از فایل خوانده می‌شود)
    var countries by remember { mutableStateOf(MapData.countries) }
    LaunchedEffect(Unit) { if (countries == null) countries = withContext(Dispatchers.Default) { MapData.load(ctx) } }

    // آموزش ربات: بار اول بعد از ورود، ربات اول می‌پرسد آموزش بدهد یا نه (با صدا یا فقط متن)، وقتی خانه کامل دیده شد
    val settled = LocalSettled.current
    LaunchedEffect(state.account != null) {
        if (state.account != null && !state.guideDone && !Guide.active && !Guide.asking) {
            snapshotFlow(settled).first { it }
            delay(900)
            state.tab = KTab.HOME
            Guide.asking = true
        }
    }
    // وقتی آموزش در حال اجراست، ربات خودش تب و پنل هر قدم را باز می‌کند (پنل گیمینگ…)
    var guideSheet by remember { mutableStateOf(false) }
    LaunchedEffect(Guide.step) {
        val st = Guide.current
        if (st == null) {
            // آموزش تمام شد یا رد شد: پنلی که ربات باز کرده بود بسته می‌شود
            if (guideSheet) { state.gameSheet = false; state.filterSheet = false; guideSheet = false }
            return@LaunchedEffect
        }
        state.tab = st.tab
        state.gameSheet = st.sheet == "game"
        state.filterSheet = st.sheet == "filter"
        guideSheet = st.sheet != null
        showSplit = false
    }

    fun startGuide() { state.tab = KTab.HOME; Guide.start() }

    // پیام کوتاه در خانه جای پینگ و سرعت می‌آید؛ در دو تب دیگر و روی پنل باز، شناور بالای نوار پایین
    val anySheet = state.gameSheet || state.filterSheet || state.pickerOpen || state.gameAppsOpen || showSplit
    val inHome = tab == KTab.HOME && !anySheet

    MainFrame(tab, onTab = { state.tab = it }, onRobot = { startGuide() }, onStore = { state.renewInBot() }) { t ->
        when (t) {
            KTab.HOME -> HomeTab(state, countries, state.toast.takeIf { inHome }, onToggle)
            KTab.SUB -> SubTab(state)
            KTab.SETTINGS -> SettingsContent(
                SettingsUi(state.dns, state.autoConnect, state.sounds, LangState.lang, state.excluded.size, appVersion(ctx)),
                tip = if (state.tipsSeen["settings"] == true) null else RobotAlert("tip_settings", 0, "اگه برنامه‌ای (مثل بانک) با VPN کار نکرد، از «تونل‌زنی انتخابی» بیرونش بذار. راهنمای کامل هم همین پایینه 👇"),
                act = SettingsActions(
                    setDns = { state.dns = it; state.save() },
                    setAuto = { state.autoConnect = it; state.save() },
                    setSounds = { state.sounds = it; state.save() },
                    setTheme = { state.setTheme(it) },
                    setLang = { LangState.next = it },
                    openSplit = { showSplit = true },
                    openKill = { state.openVpnSettings(ctx) },
                    guide = { startGuide() },
                    buy = { state.renewInBot() },
                    support = { state.openSupport() },
                    share = { shareBot(ctx) },
                    logout = { askLogout = true },
                ),
                onCloseTip = { state.markTip("settings") },
            )
        }
    }

    val a = state.account

    // دکمه‌ی «برگشت» گوشی اول پنل باز را می‌بندد، بعد به تب خانه برمی‌گردد
    androidx.activity.compose.BackHandler(enabled = state.gameSheet || state.filterSheet || showSplit || state.gameAppsOpen || state.pickerOpen || tab != KTab.HOME) {
        when {
            state.pickerOpen -> state.pickerOpen = false
            showSplit -> showSplit = false
            state.gameAppsOpen -> state.gameAppsOpen = false
            state.gameSheet -> state.gameSheet = false
            state.filterSheet -> state.filterSheet = false
            else -> state.tab = KTab.HOME
        }
    }

    // پنل گیمینگ (روی همه‌ی صفحه، روی نقشه‌ی کم‌رنگ‌شده)
    if (tab == KTab.HOME) ModeSheets(state)
    ServerPickerSheet(state)

    Overlay(showSplit) { SplitTunnelPanel(state) { showSplit = false } }
    Overlay(state.gameAppsOpen) { GameAppsPanel(state) { state.gameAppsOpen = false } }
    // پیام کوتاه (مثل «این حالت در پلن اشتراک شما نیست») با باز شدن هر پنلی یا رفتن به تب دیگر همان لحظه برداشته می‌شود
    LaunchedEffect(anySheet) { if (anySheet) state.toast = null }
    LaunchedEffect(Unit) { snapshotFlow { state.tab }.drop(1).collect { state.toast = null } }
    ToastTimer(state.toast) { state.toast = null }
    GlassToast(state.toast.takeIf { !inHome }, state.toastCode)
    // اول پرسش کامل می‌رود، بعد خروج؛ در محدوده‌ی خود برنامه، تا با بسته شدن صفحه نیمه‌کاره نماند
    Overlay(askLogout, onGone = { if (signOut) { signOut = false; state.bg.launch { state.logout() } } }) {
        LogoutDialog(onConfirm = { signOut = true; askLogout = false }, onDismiss = { askLogout = false }, modifier = Modifier.cardPop(this))
    }
    // ۱.۵۳: تمدید / خرید در ربات روی همین حساب نشست
    val bought = rememberLast(state.purchaseDone)
    Overlay(state.purchaseDone != null) { bought?.let { PurchaseDoneCard(it, Modifier.cardPop(this)) { state.purchaseDone = null } } }

    // «برگشت» گوشی روی سؤال اول یعنی «بعداً»
    androidx.activity.compose.BackHandler(enabled = Guide.asking) { Guide.asking = false; state.guideDone = true }
    GuideOverlay(
        onAnswer = { yes ->
            if (!yes) {
                Guide.asking = false
                state.guideDone = true
                state.toast = tr("هر وقت خواستی، روی ربات بالای صفحه بزن")
            } else {
                state.tab = KTab.HOME
                Guide.start(from = 1)
            }
        },
    ) { state.guideDone = true }
}

// ================================================================== تب خانه

/**
 * سرعت لحظه‌ای، زمان اتصال و پینگ زنده؛ فقط وقتی صفحه جلوی چشم است (در پس‌زمینه باتری و حجم مصرف نمی‌شود). هر عدد را فقط خانه‌ای می‌خواند که
 * نشانش می‌دهد ([LiveUi])، پس شمارنده‌ی هر ثانیه کل صفحه را دوباره نمی‌چیند.
 */
@Composable
private fun rememberLive(state: AppState): LiveUi {
    val rx = remember { mutableStateOf<Long?>(null) }
    val tx = remember { mutableStateOf<Long?>(null) }
    val elapsed = remember { mutableStateOf<Long?>(null) }
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val shown = LocalShown.current
    LaunchedEffect(state.vstate, life, shown) {
        // عددها فقط با تمام شدن خود اتصال پاک می‌شوند، نه با رفتن به تب دیگر؛ تا اولین اختلاف واقعی دو شمارش هم هیچ سرعتی گفته نمی‌شود
        if (state.vstate != VState.ON) { rx.value = null; tx.value = null; elapsed.value = null; return@LaunchedEffect }
        if (!shown) return@LaunchedEffect
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var last: Pair<Long, Long>? = null
            var tick = 0
            var sample: kotlinx.coroutines.Job? = null
            while (state.vstate == VState.ON) {
                elapsed.value = state.shownSec()
                val s = VpnEngine.stats()
                if (s != null) {
                    last?.let { p -> rx.value = (s.first - p.first).coerceAtLeast(0); tx.value = (s.second - p.second).coerceAtLeast(0) }
                    last = s
                }
                // نمودار زنده‌ی پینگ (هر ۳ ثانیه یک نمونه‌ی سبک؛ تا قبلی تمام نشده، بعدی نه)
                if (tick % 3 == 0 && sample?.isActive != true) sample = launch { state.samplePing() }
                tick++
                delay(1000)
            }
        }
    }
    return remember(state) { LiveUi({ state.ping }, { state.pingHist.toList() }, { rx.value }, { tx.value }, { elapsed.value }) }
}

/** کشور خروجی که هیچ راهی برای دانستنش نبود */
private const val NO_COUNTRY = "—"

@Composable
private fun HomeTab(state: AppState, countries: List<Country>?, notice: String?, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val a = state.account

    val live = rememberLive(state)
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    // هشدارهای زمانی (مثل روزهای باقی‌مانده) هر دقیقه دوباره بررسی شوند
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(life) { life.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { now = System.currentTimeMillis(); delay(60_000) } } }
    val alert = robotAlertFor(a, now, state.error, state.errorDetail, state.supportCode)?.takeIf { it.id !in state.dismissed }

    // سرور و پروتکل کارت «سرور» و نقشه: وقتی وصل است همان اتصال، وگرنه انتخاب همین حالت
    val (shownNode, shownProto) = remember(state) { derivedStateOf { state.shownPick() } }.value
    val pick = shownNode?.takeIf { state.hasCfg(it, shownProto) }

    val ui = HomeUi(
        vstate = state.vstate,
        hasAccount = a != null,
        loading = state.loading,
        mode = state.mode,
        modesOff = KMode.entries.filterNot { state.modeAvailable(it) }.toSet(),
        live = live,
        alert = alert,
        countries = countries,
        // یک سنجاق برای هر کشور خروجی (هر کشور جهان، ایران هم: سروری که واقعاً از ایران خارج می‌شود سنجاق خودش را دارد)؛
        // کشور نامعلوم سنجاق ندارد. مختصات: خروجی واقعی، وگرنه شهر مرکز داده یا نقطه‌ی برچسب همان کشور
        pins = a?.configs?.map { it.node }?.distinct()?.mapNotNull { id ->
            val iso = state.isoOfNode(id) ?: return@mapNotNull null
            (state.nodeGeo[id] ?: geoOfIso(iso))?.let { MapPin(it, iso, id == shownNode) }
        }?.sortedByDescending { it.selected }?.distinctBy { it.iso } ?: emptyList(),
        userGeo = state.userGeo,
        userIso = state.userIso,
        // کشور IP خروجی از داخل تونل گرفته می‌شود؛ تا آن موقع کشور خروجی همان سرور
        exitIso = if (state.vstate == VState.ON) state.exitIso ?: state.node?.let { state.isoOfNode(it) } ?: NO_COUNTRY else null,
        sheetOpen = state.gameSheet || state.filterSheet || state.pickerOpen,
        // تا تونل کامل بسته نشده، کارت همان سرور را با «در حال قطع» نشان می‌دهد
        server = if (state.vstate == VState.ON || state.vstate == VState.DISCONNECTING) state.node?.let { n ->
            val iso = state.isoOfNode(n)
            ServerChipUi(flagEmoji(iso) ?: NO_FLAG, state.configName(n, state.proto), state.placeCity(n), state.proto,
                tunnel = state.cfgSide(n, state.proto) == "tunnel", route = state.xrayRoute(n, state.proto))
        } else null,
        auto = if (state.mode == KMode.GAME) state.gameAuto else state.filterAuto,
        searching = state.searching,
        cardProto = shownProto.takeIf { state.pickerRows(it).isNotEmpty() },
        // انتخابی که دیگر در اشتراک نیست اسمی ندارد: کارت همان‌جا می‌ماند و فهرست را پیشنهاد می‌کند
        cardName = pick?.let { state.configName(it, shownProto) }
            ?: a?.configs?.firstOrNull { it.node == shownNode }?.let { state.placeName(it.node) }
            ?: tr("انتخاب سرور").takeIf { a?.configs?.isNotEmpty() == true },
        cardIso = shownNode?.let { state.isoOfNode(it) },
        cardCity = pick?.let { state.placeCity(it) },
        cardRoute = pick?.let { state.xrayRoute(it, shownProto) },
        cardTunnel = pick?.let { state.cfgSide(it, shownProto) == "tunnel" },
        notice = notice,
    )

    HomeContent(
        ui,
        HomeActions(
            // پیام «انتخاب شد؛ …» با خود لمس دکمه می‌رود، نه وسط وصل شدن
            toggle = { state.toast = null; onToggle() },
            tapMode = { m -> state.tapMode(m) },
            longMode = { m -> state.holdMode(m) },
            alertAction = { id ->
                when (id) {
                    "renew" -> state.renewInBot()
                    "support" -> state.openSupport()
                    "auto" -> state.autoConnectNow()
                }
            },
            dismissAlert = {
                alert?.let { al ->
                    // خطای اتصال فقط پاک می‌شود (اگر همان خطا دوباره آمد، دوباره نشان داده شود)
                    if (al.id.startsWith("err:")) { state.error = null; state.errorDetail = null }
                    else state.dismissed.add(al.id)
                }
            },
            retry = { scope.launch { state.refresh() } },
            openPicker = { state.pickerProto = shownProto; state.pickerOpen = true },
        ),
    )
}

// ================================================================== تب اشتراک من

@Composable
private fun SubTab(state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val here = LocalShown.current
    LaunchedEffect(here, state.vstate) { if (here) state.readUsage() }
    SubscriptionContent(
        // تب زنده می‌ماند: زمان مانده با هر بار باز شدنش (و هر داده‌ی تازه) دوباره حساب می‌شود
        state.account?.let { acc ->
            // شمار اتصال‌ها از یک وضعیت دیگر یا چند ساعت پیش نشان داده نمی‌شود: تا جواب پنل نوار نور، پس عدد جلوی چشم نمی‌پرد
            val counted = remember(here, state.usageRead, state.vstate) { state.usageKnown() }
            subTabUi(acc, remember(acc, here) { System.currentTimeMillis() }, state.code, counted)
        },
        refreshing = state.loading,
        act = SubTabActions(
            renew = { state.renewInBot() },
            refresh = {
                scope.launch {
                    val said = state.refreshNow()
                    state.say(said, state.supportCode)
                }
            },
            copyCode = { state.toast = tr(copyCode(ctx, state.code)); !state.code.isNullOrBlank() },
            support = { state.openSupport() },
        ),
    )
}

// ================================================================== تونل‌زنی انتخابی

/** صفحه‌ی تونل‌زنی انتخابی: برنامه‌هایی که از VPN رد نمی‌شوند */
@Composable
fun SplitTunnelPanel(state: AppState, onClose: () -> Unit) =
    AppPickerPanel(
        "تونل‌زنی انتخابی", "برنامه‌های روشن‌شده مستقیم و بدون VPN وصل می‌شوند (مثل بانک و اسنپ)",
        selected = state.excluded, onToggle = { state.toggleExcluded(it) }, onClose = onClose,
    )

/** گیمینگ «فقط بازی»: بازی‌هایی که اینترنت دارند (سرویس‌های گوگل و DNS همیشه باز می‌مانند) */
@Composable
fun GameAppsPanel(state: AppState, onClose: () -> Unit) {
    LaunchedEffect(Unit) { state.seedGameApps() }
    AppPickerPanel(
        "بازی‌های مجاز", gameAppsSub(AppGate.supported),
        selected = state.gameApps, onToggle = { state.toggleGameApp(it) }, onClose = onClose, gamesOnly = true,
    )
}

/** زیر عنوان «بازی‌های مجاز». [gated]: اندروید صاحب هر اتصال را می‌گوید ([AppGate.supported]، از ۱۰)؛ پیش از آن دروازه‌ای نیست و هیچ برنامه‌ای بسته نمی‌شود */
internal fun gameAppsSub(gated: Boolean): String =
    if (gated) "فقط بازی‌های انتخابی و سرویس‌های گوگل به اینترنت متصل می‌مانند؛ دسترسی سایر برنامه‌ها تا قطع VPN مسدود می‌شود."
    else "روی اندروید 8 و 9 همه‌ی برنامه‌ها از VPN رد می‌شوند؛ محدود کردن اینترنت به بازی‌ها فقط از اندروید 10 به بالا کار می‌کند."

/** راهنمای بالای همان فهرست */
internal fun gameAppsHint(gated: Boolean): String =
    if (gated) "سرویس‌های گوگل و DNS همیشه باز؛ Play Store و Chrome در گیمینگ همیشه بسته‌اند."
    else "روی این گوشی هیچ برنامه‌ای بسته نمی‌شود؛ Play Store و Chrome هم در گیمینگ اینترنت دارند."

/** فهرست برنامه‌های گوشی با کلید روشن/خاموش (روشن‌ها بالای فهرست) */
@Composable
private fun AppPickerPanel(title: String, sub: String, selected: List<String>, onToggle: (String) -> Unit, onClose: () -> Unit, gamesOnly: Boolean = false) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<AppItem>?>(null) }
    var games by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) {
        if (gamesOnly) games = withContext(Dispatchers.IO) { GameApps.detect(ctx).toSet() }
        apps = withContext(Dispatchers.IO) { AppsRepo.load(ctx) }
    }
    AppPicker(title, sub, apps, games, selected, onToggle, onClose, gamesOnly)
}

/**
 * ظاهر همان فهرست، روی زمینه‌ی کدر خود تم (نه سیاه شفاف: پنل زیرش از پشت پیدا بود). [apps] خالی (null): هنوز خوانده می‌شود. [gamesOnly]:
 * فقط بازی‌های نصب‌شده ([games]) و آن‌هایی که کاربر خودش افزوده؛ «افزودن بازی» همه‌ی برنامه‌ها را نشان می‌دهد.
 */
@Composable
internal fun AppPicker(
    title: String, sub: String, apps: List<AppItem>?, games: Set<String>, selected: List<String>,
    onToggle: (String) -> Unit, onClose: () -> Unit, gamesOnly: Boolean, gated: Boolean = AppGate.supported,
) {
    val focus = LocalFocusManager.current
    var q by remember { mutableStateOf("") }
    var all by remember { mutableStateOf(!gamesOnly) }
    Box(
        // لمس جای خالی به پنل زیرش نمی‌رسد و کیبورد را می‌بندد (نه clickable: همه‌ی صفحه را برای صفحه‌خوان یک دکمه می‌کرد)
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(K.BgTop, K.BgMid, K.BgBottom)))
            .pointerInput(Unit) { detectTapGestures { focus.clearFocus() } },
    ) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = D.PagePad, vertical = D.S3)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Heading(title)
                    T(isolateLatin(tr(sub)), size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
                }
                Spacer(Modifier.width(D.S3))
                RoundIcon("بستن", SHEET_BTN, onClick = onClose) { Canvas(Modifier.size(12.dp)) { crossIcon(K.Text) } }
            }
            Spacer(Modifier.height(D.S3))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppSearch(q, Modifier.weight(1f)) { q = it }
                if (gamesOnly) {
                    Spacer(Modifier.width(D.S2))
                    TextFade(all, label = "all") { if (it) SmallLine("فقط بازی‌ها") { all = false } else SmallGold("افزودن بازی") { all = true } }
                }
            }
            Spacer(Modifier.height(D.S2))
            if (gamesOnly) T(isolateLatin(tr(gameAppsHint(gated))), size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal, modifier = Modifier.padding(bottom = D.S2))
            val list = rememberLast(apps)
            Swap(apps != null, Modifier.weight(1f).fillMaxWidth(), "apps") { ready ->
                if (!ready || list == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(28.dp) }
                    return@Swap
                }
                // گیمینگ: سرویس‌های گوگل همیشه باز و Play Store / Chrome همیشه بسته‌اند، پس کلیدی برایشان نیست
                val fixed = if (gamesOnly) GameApps.NEVER + GameApps.GOOGLE else emptySet()
                val shown = list.filter { it.pkg !in fixed }.filter { all || it.pkg in games || it.pkg in selected }
                    .filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }
                    .sortedByDescending { it.pkg in selected }
                val rows = rememberRows(shown)
                Column(Modifier.fillMaxSize()) {
                    Unfold(gamesOnly && !all && shown.isEmpty()) { T("بازی‌ای روی گوشی پیدا نشد؛ با «افزودن بازی» خودت انتخاب کن.", size = 12.sp, color = K.Sub, weight = FontWeight.Normal) }
                    // برنامه‌ای که با جستجو یا کلیدش می‌آید، می‌رود یا بالای فهرست می‌نشیند نرم جابه‌جا می‌شود
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(D.S2)) {
                        items(rows.all, key = { it.pkg }) { AppCard(it, it.pkg in selected, Modifier.animateItem().going(rows.stays(it)), onToggle) }
                    }
                }
            }
            Spacer(Modifier.height(D.S2))
            T("تغییرات از اتصال بعدی اعمال می‌شود", size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
        }
    }
}

/** خانه‌ی جستجوی فهرست برنامه‌ها، هم‌بلندی دکمه‌ی کنارش */
@Composable
private fun AppSearch(q: String, modifier: Modifier, onChange: (String) -> Unit) {
    androidx.compose.foundation.text.BasicTextField(
        value = q, onValueChange = onChange, singleLine = true,
        modifier = modifier.height(D.BtnS).softGlass(RoundedCornerShape(D.RS)).padding(horizontal = D.S3).semantics { contentDescription = tr("جستجو…") },
        textStyle = TextStyle(fontFamily = Vazir, fontSize = 13.sp, color = K.Text), cursorBrush = androidx.compose.ui.graphics.SolidColor(K.Gold),
        decorationBox = { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                TextFade(q.isEmpty(), label = "hint") { if (it) T("جستجو…", size = 13.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1) }
                field()
            }
        },
    )
}

/** کارت یک برنامه، مثل کارت سرورها: روشن = ته‌رنگ کم تم؛ لمس هر جای کارت کلیدش را عوض می‌کند */
@Composable
private fun AppCard(app: AppItem, on: Boolean, modifier: Modifier, onToggle: (String) -> Unit) {
    Row(
        modifier.fillMaxWidth().height(D.HomeRow).softGlass(RoundedCornerShape(D.RM), picked(on).value)
            .toggleable(on, role = androidx.compose.ui.semantics.Role.Switch) { onToggle(app.pkg) }.padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(app.icon, null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            AutoText(app.label, size = D.TxtTitle, color = K.Text, maxLines = 1, fit = true)
            T(app.pkg, size = 10.sp, color = K.Sub, font = Poppins, weight = FontWeight.Normal, ltr = true, maxLines = 1)
        }
        Spacer(Modifier.width(D.S2))
        KankiSwitch(on, onCheckedChange = null)
    }
}
