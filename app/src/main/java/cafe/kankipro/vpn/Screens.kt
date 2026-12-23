package cafe.kankipro.vpn

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// اتصال صفحه‌ها (NavBar، HomeUi، SheetsUi، SubTab، SettingsUi) به وضعیت برنامه (AppState) و کارهای اندرویدی

/** نسخه‌ی برنامه؛ مستقیم از خود اپ خوانده می‌شود تا همیشه با build.gradle.kts یکی باشد */
@Suppress("DEPRECATION")
fun appVersion(ctx: Context): String =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

/** a web page link (http or https): never intent:, file:, content:, javascript: or a custom scheme from a panel or a page */
fun isWebUrl(url: String): Boolean =
    url.none { it.isWhitespace() || it.isISOControl() } && Uri.parse(url).let { u -> u.scheme?.lowercase() in setOf("https", "http") && !u.host.isNullOrEmpty() }

/** opens a web page in the browser; false when [url] is not one or nothing on the phone opens it */
fun openUrl(ctx: Context, url: String): Boolean =
    isWebUrl(url) && start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)))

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
    val u = Uri.parse(url)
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

fun openSupport(ctx: Context) { if (!openTelegram(ctx, SUPPORT_URL)) toast(ctx, NO_TELEGRAM) }

/** صفحه‌ی VPN تنظیمات اندروید: «همیشه روشن» و بستن اینترنت بی VPN فقط آن‌جاست */
private fun openVpnSettings(ctx: Context) = toast(
    ctx,
    if (start(ctx, Intent(android.provider.Settings.ACTION_VPN_SETTINGS))) "Kanki VPN را انتخاب و «همیشه روشن» را فعال کنید"
    else "تنظیمات VPN این گوشی باز نشد؛ آن را از تنظیمات اندروید باز کنید.",
)

private fun shareBot(ctx: Context) {
    start(ctx, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText()), tr("معرفی کانکی")))
}

/** متن «معرفی به دوستان» به زبان برنامه، با ربات BOT_URL */
fun shareText(): String = tr("کانکی وی‌پی‌ان 🔐 با پروتکل‌های ایکس‌ری، امنزیا، وایرگارد و هیستریا") + "\n" + trf("تست رایگان: %s", BOT_URL)

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, tr(msg), Toast.LENGTH_SHORT).show()

/**
 * کد اشتراک در کلیپ‌بورد (همیشه خود کد، هیچ‌وقت لینک اشتراک) و یک پیام کوتاه. کد حساس علامت می‌خورد تا اندروید ۱۳ به بالا هم متنش را
 * در پیش‌نمایش کپی روی صفحه نشان ندهد.
 */
fun copyCode(ctx: Context, code: String?) {
    if (code.isNullOrBlank()) { toast(ctx, "کدی برای کپی نیست"); return }
    val clip = android.content.ClipData.newPlainText("Kanki", code)
    clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
    toast(ctx, "کد اشتراک کپی شد")
}

// ================================================================== ورود

@Composable
fun LoginScreen(state: AppState) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    // اگر لینک کامل جای‌گذاری شود، در کادر فقط کد دیده می‌شود و آدرس پنل همین‌جا نگه داشته می‌شود
    var baseHint by remember { mutableStateOf<String?>(null) }
    fun accept(raw: String) {
        val n = PanelLink.parse(raw) as? PanelLink.Input.Code
        // a code typed or pasted without its panel's address never keeps the address of an earlier pasted link
        if (n?.origin != null) { text = n.code; baseHint = n.origin } else { text = raw; baseHint = null }
        state.error = null
    }
    LaunchedEffect(Unit) { Sfx.preload(ctx, R.raw.kanki_switch) }

    // صفحه‌ی ورود (۱.۳۲.۶): ظاهر شیشه‌ای ۱.۳۲ با همان متن‌ها و دکمه‌های ۱.۳۱. متن‌هایی مثل «کد را از ربات تلگرام بگیر و این‌جا بگذار»
    // و آیکون کلید احتمالاً Play Protect را به یاد صفحه‌های دزدیدن کد تلگرام می‌انداخت (۱.۳۲.۰ تا ۱.۳۲.۵ «مضر»)؛ برنگردند.
    // ۱.۴۱: همه‌چیز وسط صفحه (قبلاً خیلی بالا بود)؛ صفحه‌ی کوتاه یا کیبورد باز: اسکرول
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 36.dp, bottom = 20.dp), // بالا: هاله‌ی لوگو کامل جا شود
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Logo3D(96.dp, animate = true, glow = 1f)
        Spacer(Modifier.height(14.dp))
        BrandTitle(22.sp)
        Spacer(Modifier.height(20.dp))

        KCard(Modifier.fillMaxWidth(), padding = 18.dp, radius = D.RX) {
            T("ورود به حساب", size = 21.sp, weight = FontWeight.Black, modifier = Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(6.dp))
            T("لذت اینترنتی ایمن، سریع و آزاد", size = 13.sp, color = K.Sub, weight = FontWeight.Normal, modifier = Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(16.dp))

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { accept(it) },
                    modifier = Modifier.fillMaxWidth().goldGlass(RoundedCornerShape(16.dp)),
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = K.Text),
                    // خط‌چین کل عرض کادر (نه چند خط تیره‌ی کوتاه وسط)
                    placeholder = {
                        Canvas(Modifier.fillMaxWidth().height(2.dp)) {
                            val y = size.height / 2
                            drawLine(
                                color = K.Sub.copy(alpha = .45f),
                                start = Offset(0f, y), end = Offset(size.width, y),
                                strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx())),
                            )
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = K.Gold.copy(alpha = .8f), unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = Color(0x33000000), unfocusedContainerColor = Color(0x33000000),
                        cursorColor = K.Gold,
                    ),
                )
            }

            state.error?.let {
                Spacer(Modifier.height(10.dp))
                T(it, size = 13.sp, color = K.Red)
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GoldButton("ورود", Modifier.weight(1f), loading = state.loading) {
                    scope.launch { state.login(text, baseHint) }
                }
                LineButton("جای‌گذاری", Modifier.weight(1f)) {
                    clip.getText()?.text?.let { accept(it) }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        // تست رایگان و خرید فقط در ربات تلگرام؛ متن زیر دکمه عمداً فقط «کد فعال‌سازی» است (یادداشت Play Protect بالا)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LineButton("دریافت تست رایگان در ربات", Modifier.fillMaxWidth()) { state.trialInBot() }
            T("کد فعال‌سازی را از ربات بگیرید و در کادر بالا وارد کنید.", size = 12.sp, color = K.Sub, weight = FontWeight.Normal, modifier = Modifier.align(Alignment.CenterHorizontally))
            LineButton("خرید اشتراک", Modifier.fillMaxWidth()) { state.buyInBot() }
        }
        Spacer(Modifier.height(12.dp))
    }
    }
}

// ================================================================== قاب اصلی

@Composable
fun MainScreen(state: AppState, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tab = state.tab
    var showSplit by remember { mutableStateOf(false) }
    var askLogout by remember { mutableStateOf(false) }

    // نقشه‌ی کشورها (یک بار از فایل خوانده می‌شود)
    var countries by remember { mutableStateOf(MapData.countries) }
    LaunchedEffect(Unit) { if (countries == null) countries = withContext(Dispatchers.Default) { MapData.load(ctx) } }

    // آموزش ربات: بار اول بعد از ورود، ربات اول می‌پرسد آموزش بدهد یا نه (با صدا یا فقط متن)
    LaunchedEffect(state.account != null) {
        if (state.account != null && !state.guideDone && !Guide.active && !Guide.asking) {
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

    MainFrame(tab, onTab = { state.tab = it }, onRobot = { startGuide() }, onStore = { state.renewInBot() }) { t ->
        when (t) {
            KTab.HOME -> HomeTab(state, countries, onToggle)
            KTab.SUB -> SubscriptionContent(
                // تب زنده می‌ماند: زمان مانده با هر بار باز شدنش (و هر داده‌ی تازه) دوباره حساب می‌شود
                state.account?.let { acc -> subTabUi(acc, remember(acc, LocalShown.current) { System.currentTimeMillis() }, state.code) },
                refreshing = state.loading,
                act = SubTabActions(
                    renew = { state.renewInBot() },
                    refresh = { scope.launch { state.refresh(); if (state.error == null) toast(ctx, "اطلاعات بروز شد") } },
                    copyCode = { copyCode(ctx, state.code) },
                    support = { openSupport(ctx) },
                ),
            )
            KTab.SETTINGS -> SettingsContent(
                SettingsUi(state.dns, state.autoConnect, state.sounds, LangState.lang, state.excluded.size, appVersion(ctx)),
                tip = if (state.tipsSeen["settings"] == true) null else RobotAlert("tip_settings", 0, "اگه برنامه‌ای (مثل بانک) با VPN کار نکرد، از «تونل‌زنی انتخابی» بیرونش بذار. راهنمای کامل هم همین پایینه 👇"),
                act = SettingsActions(
                    setDns = { state.dns = it; state.save() },
                    setAuto = { state.autoConnect = it; state.save() },
                    setSounds = { state.sounds = it; state.save() },
                    setTheme = { state.setTheme(it) },
                    setLang = { state.setLang(it) },
                    openSplit = { showSplit = true },
                    openKill = { openVpnSettings(ctx) },
                    guide = { startGuide() },
                    buy = { state.renewInBot() },
                    support = { openSupport(ctx) },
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

    if (showSplit) SplitTunnelPanel(state) { showSplit = false }
    if (state.gameAppsOpen) GameAppsPanel(state) { state.gameAppsOpen = false }
    // پیام کوتاه شناور (مثل «این حالت در پلن اشتراک شما نیست»): بالای نوار پایین، ۳ ثانیه بعد خودش محو می‌شود
    GlassToast(state.toast) { state.toast = null }
    if (askLogout) LogoutDialog(onConfirm = { askLogout = false; scope.launch { state.logout() } }, onDismiss = { askLogout = false })
    // ۱.۵۳: تمدید / خرید در ربات روی همین حساب نشست
    state.purchaseDone?.let { PurchaseDoneCard(it) { state.purchaseDone = null } }

    // «برگشت» گوشی روی سؤال اول یعنی «بعداً»
    androidx.activity.compose.BackHandler(enabled = Guide.asking) { Guide.asking = false; state.guideDone = true }
    GuideOverlay(
        onAnswer = { yes ->
            if (!yes) {
                Guide.asking = false
                state.guideDone = true
                toast(ctx, "هر وقت خواستی، روی ربات بالای صفحه بزن")
            } else {
                state.tab = KTab.HOME
                Guide.start(from = 1)
            }
        },
    ) { state.guideDone = true }
}

// ================================================================== تب خانه

@Composable
private fun HomeTab(state: AppState, countries: List<Country>?, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val a = state.account

    // سرعت لحظه‌ای، زمان اتصال و پینگ زنده؛ فقط وقتی صفحه جلوی چشم است (در پس‌زمینه باتری و حجم مصرف نمی‌شود)
    var rx by remember { mutableLongStateOf(0L) }
    var tx by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableStateOf<Long?>(null) }
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val shown = LocalShown.current
    LaunchedEffect(state.vstate, life, shown) {
        // عددها فقط با تمام شدن خود اتصال صفر می‌شوند، نه با رفتن به تب دیگر
        if (state.vstate != VState.ON) { rx = 0; tx = 0; elapsed = null; return@LaunchedEffect }
        if (!shown) return@LaunchedEffect
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var last: Pair<Long, Long>? = null
            var tick = 0
            var sample: kotlinx.coroutines.Job? = null
            while (state.vstate == VState.ON) {
                elapsed = VpnEngine.elapsedSec()
                val s = VpnEngine.stats()
                if (s != null) {
                    last?.let { p -> rx = (s.first - p.first).coerceAtLeast(0); tx = (s.second - p.second).coerceAtLeast(0) }
                    last = s
                }
                // نمودار زنده‌ی پینگ (هر ۳ ثانیه یک نمونه‌ی سبک؛ تا قبلی تمام نشده، بعدی نه)
                if (tick % 3 == 0 && sample?.isActive != true) sample = launch { state.samplePing() }
                tick++
                delay(1000)
            }
        }
    }
    // هشدارهای زمانی (مثل روزهای باقی‌مانده) هر دقیقه دوباره بررسی شوند
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(life) { life.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { now = System.currentTimeMillis(); delay(60_000) } } }
    val alert = robotAlertFor(a, now, state.error, state.errorDetail)?.takeIf { it.id !in state.dismissed }

    // سرور و پروتکل کارت «سرور» و نقشه: وقتی وصل است همان اتصال، وگرنه انتخاب همین حالت
    val (shownNode, shownProto) = remember(state) { derivedStateOf { state.shownPick() } }.value
    // چیپ بالای نقشه: قبل از اتصال کشور واقعی کاربر؛ بعد از اتصال کشور IP خروجی
    // (که از داخل تونل گرفته می‌شود؛ تا آن موقع کشور خروجی همان سرور)
    val viaExit = state.vstate == VState.ON
    val locIso = if (viaExit) state.exitIso ?: state.node?.let { state.isoOfNode(it) } else state.userIso

    val ui = HomeUi(
        vstate = state.vstate,
        hasAccount = a != null,
        loading = state.loading,
        mode = state.mode,
        modesOff = KMode.entries.filterNot { state.modeAvailable(it) }.toSet(),
        livePing = state.ping,
        pingHist = state.pingHist.toList(),
        rx = rx, tx = tx,
        elapsedSec = elapsed,
        sub = a?.let { subUi(it, now) },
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
        locationIso = locIso,
        locationIsExit = viaExit,
        sheetOpen = state.gameSheet || state.filterSheet || state.pickerOpen,
        // رنگ اتصال: رنگ پروتکل وصل‌شده؛ قطع: رنگ حالت انتخاب‌شده
        accent = if (state.vstate != VState.OFF) protoColor(state.proto) else modeColor(state.mode),
        // تا تونل کامل بسته نشده، کارت همان سرور را با «در حال قطع» نشان می‌دهد
        server = if (state.vstate == VState.ON || state.vstate == VState.DISCONNECTING) state.node?.let { n ->
            val iso = state.isoOfNode(n)
            // ۱.۴۶: همیشه راه کانفیگ (تانل یا مستقیم) و برای Xray نوعش (VLESS، Trojan…)
            ServerChipUi(flagEmoji(iso) ?: "🌐", countryName(iso) ?: state.placeName(n),
                listOfNotNull(state.placeCity(n), state.xrayKind(n, state.proto)).joinToString(" · ").ifBlank { null }, state.proto,
                tunnel = state.cfgSide(n, state.proto) == "tunnel")
        } else null,
        cardProto = shownProto.takeIf { state.pickerRows(it).isNotEmpty() },
        cardRoute = shownNode?.takeIf { state.hasCfg(it, shownProto) }?.let { n -> state.xrayKind(n, shownProto) },
        cardTunnel = shownNode?.takeIf { state.hasCfg(it, shownProto) }?.let { n -> state.cfgSide(n, shownProto) == "tunnel" },
    )

    HomeContent(
        ui,
        HomeActions(
            toggle = onToggle,
            tapMode = { m -> state.tapMode(m) },
            longMode = { m -> state.holdMode(m) },
            openSub = { state.tab = KTab.SUB },
            alertAction = { id ->
                when (id) {
                    "renew" -> state.renewInBot()
                    "support" -> openSupport(ctx)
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

/** حجم و روز باقی‌مانده برای چیپ بالای خانه: همان عددهای تب «اشتراک من» ([subTabUi]) */
fun subUi(a: Account, now: Long): SubUi {
    val s = subTabUi(a, now)
    val days = a.expiresAt?.let { e -> ((e - now).coerceAtLeast(0) / 86_400_000L).toString() } ?: "∞"
    return SubUi(s.gbLeft, days, a.status, s.gbFrac?.let { 1f - it })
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
        "بازی‌های مجاز", "فقط بازی‌های انتخابی و سرویس‌های گوگل به اینترنت متصل می‌مانند؛ دسترسی سایر برنامه‌ها تا قطع VPN مسدود می‌شود.",
        selected = state.gameApps, onToggle = { state.toggleGameApp(it) }, onClose = onClose, gamesOnly = true,
    )
}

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
    onToggle: (String) -> Unit, onClose: () -> Unit, gamesOnly: Boolean,
) {
    val focus = LocalFocusManager.current
    var q by remember { mutableStateOf("") }
    var all by remember { mutableStateOf(!gamesOnly) }
    Box(
        // لمس جای خالی به پنل زیرش نمی‌رسد و کیبورد را می‌بندد (نه clickable: همه‌ی صفحه را برای صفحه‌خوان یک دکمه می‌کرد)
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(K.BgTop, K.BgMid, K.BgBottom)))
            .pointerInput(Unit) { detectTapGestures { focus.clearFocus() } },
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = D.PagePad, vertical = D.S3)) {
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
                    if (all) SmallLine("فقط بازی‌ها") { all = false } else SmallGold("افزودن بازی") { all = true }
                }
            }
            Spacer(Modifier.height(D.S2))
            if (gamesOnly) T(isolateLatin(tr("سرویس‌های گوگل و DNS همیشه باز؛ Play Store و Chrome در گیمینگ همیشه بسته‌اند.")), size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal, modifier = Modifier.padding(bottom = D.S2))
            if (apps == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Spinner(28.dp) }
            } else {
                // گیمینگ: سرویس‌های گوگل همیشه باز و Play Store / Chrome همیشه بسته‌اند، پس کلیدی برایشان نیست
                val fixed = if (gamesOnly) GameApps.NEVER + GameApps.GOOGLE else emptySet()
                val shown = apps.filter { it.pkg !in fixed }.filter { all || it.pkg in games || it.pkg in selected }
                    .filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }
                    .sortedByDescending { it.pkg in selected }
                if (gamesOnly && !all && shown.isEmpty()) T("بازی‌ای روی گوشی پیدا نشد؛ با «افزودن بازی» خودت انتخاب کن.", size = 12.sp, color = K.Sub, weight = FontWeight.Normal)
                androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(D.S2)) {
                    items(shown.size, key = { shown[it].pkg }) { AppCard(shown[it], shown[it].pkg in selected, onToggle) }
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
                if (q.isEmpty()) T("جستجو…", size = 13.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1)
                field()
            }
        },
    )
}

/** کارت یک برنامه، مثل کارت سرورها: روشن = ته‌رنگ کم تم؛ لمس هر جای کارت کلیدش را عوض می‌کند */
@Composable
private fun AppCard(app: AppItem, on: Boolean, onToggle: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(D.HomeRow).softGlass(RoundedCornerShape(D.RM), selected = on)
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
