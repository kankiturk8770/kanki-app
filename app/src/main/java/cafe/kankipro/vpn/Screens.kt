package cafe.kankipro.vpn

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// اتصال صفحه‌ها (HomeUi، ServersUi، SpeedUi، SettingsUi) به وضعیت برنامه (AppState) و کارهای اندرویدی

/** نسخه‌ی برنامه؛ مستقیم از خود اپ خوانده می‌شود تا همیشه با build.gradle.kts یکی باشد */
@Suppress("DEPRECATION")
fun appVersion(ctx: Context): String =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

fun openUrl(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun openBot(ctx: Context) = openUrl(ctx, BOT_URL)
fun openSupport(ctx: Context) = openUrl(ctx, SUPPORT_URL)

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, tr(msg), Toast.LENGTH_SHORT).show()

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
        if (n?.origin != null) { text = n.code; baseHint = n.origin } else { text = raw; if (raw.isBlank()) baseHint = null }
        state.error = null
    }
    LaunchedEffect(Unit) { Sfx.preload(ctx, R.raw.kanki_switch) }

    // صفحه‌ی ورود (۱.۳۲.۶): ظاهر شیشه‌ای ۱.۳۲ با همان متن‌ها و دکمه‌های ۱.۳۱. متن‌هایی مثل «کد را از ربات تلگرام بگیر و این‌جا بگذار»
    // و آیکون کلید احتمالاً Play Protect را به یاد صفحه‌های دزدیدن کد تلگرام می‌انداخت (۱.۳۲.۰ تا ۱.۳۲.۵ «مضر»)؛ برنگردند.
    // ۱.۴۱: همه‌چیز وسط صفحه (قبلاً خیلی بالا بود)؛ صفحه‌ی کوتاه یا کیبورد باز: اسکرول
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 20.dp),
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
        // ۱.۴۶: یک تست رایگان برای هر دستگاه، و خرید اشتراک تازه (Tonkeeper یا تومانی از راه ربات)
        // ۱.۴۷: تست رایگان VIP فقط همین‌جا (ربات تست V2Ray و آمنزیا می‌دهد)؛ متن دکمه کوتاه («تست رایگان») و حجم و
        // زمانش بعد از فعال شدن روی صفحه‌ی اتصال دیده می‌شود. اگر پنل تست را خاموش کرده، دکمه نمی‌آید. قفل یک تست برای
        // هر دستگاه همان `claimTrial` است.
        LaunchedEffect(Unit) { if (state.catalog == null && !state.storeBusy) state.loadCatalog(); state.loadOffer() }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.catalog?.trialOn != false) {
                GoldButton("تست رایگان", Modifier.fillMaxWidth(), loading = state.trialBusy) {
                    scope.launch { state.claimTrial() }
                }
            }
            LineButton("خرید اشتراک", Modifier.fillMaxWidth()) { state.openStore(renew = false) }
        }
        Spacer(Modifier.height(12.dp))
    }
    }
    StoreSheet(state)
}

// ================================================================== قاب اصلی

@Composable
fun MainScreen(state: AppState, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val tab = state.tab
    var showSplit by remember { mutableStateOf(false) }

    // نقشه‌ی کشورها (یک بار از فایل خوانده می‌شود)
    var countries by remember { mutableStateOf(MapData.countries) }
    LaunchedEffect(Unit) { if (countries == null) countries = withContext(Dispatchers.Default) { LightsData.load(ctx); MapData.load(ctx) } }

    // آموزش ربات: بار اول بعد از ورود، ربات اول می‌پرسد آموزش بدهد یا نه (با صدا یا فقط متن)
    LaunchedEffect(state.account != null) {
        if (state.account != null && !state.guideDone && !Guide.active && !Guide.asking) {
            delay(900)
            state.tab = KTab.HOME
            Guide.asking = true
        }
    }
    // وقتی آموزش در حال اجراست، ربات خودش تب و پنل هر قدم را باز می‌کند (سرورها، تست سرعت، پنل گیمینگ…)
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
        state.accountOpen = false; showSplit = false
    }

    fun startGuide() { state.tab = KTab.HOME; Guide.start() }

    // بیرون رفتن از تب سرورها کشور باز را می‌بندد (برگشتن: همه بسته، مرتب)
    LaunchedEffect(tab) { if (tab != KTab.SERVERS) state.openNode = null }
    MainFrame(tab, onTab = { state.tab = it }, onRobot = { startGuide() }, onAccount = { state.accountOpen = true }, onStore = { state.openStore(renew = true) }) {
        when (tab) {
            KTab.HOME -> HomeTab(state, countries, onToggle)
            KTab.SERVERS -> ServersTab(state)
            KTab.TEST -> SpeedContent(
                // زیرعنوان همیشه وضعیت واقعی اتصال (نه فقط لحظه‌ی شروع تست)
                state.speed.copy(
                    live = state.speedLive,
                    viaVpn = if (state.speed.running) state.speed.viaVpn else state.vstate == VState.ON,
                    vpnPlace = if (state.speed.running) state.speed.vpnPlace else if (state.vstate == VState.ON) state.node?.let { n -> (countryName(state.isoOfNode(n)) ?: state.placeName(n)) + " · " + protoTitle(state.proto) } else null,
                ),
                net = state.netCheck.let { n -> n.speed?.let { s -> n.copy(speed = if (s.running) s.copy(live = state.speedLive) else s) } ?: n },
                section = state.speedSection,
                history = state.speedHistory,
                tip = if (state.tipsSeen["test"] == true) null else RobotAlert("tip_test", 0, "«تست سرعت» از همان مسیری که وصلی می‌سنجد؛ «اینترنت من» اینترنت خود گوشی را بیرون از VPN بررسی می‌کند. تست حجم مصرف می‌کنه، پس زیاد تکرارش نکن 😉"),
                act = SpeedActions(
                    start = { state.runSpeedTest() },
                    section = { state.speedSection = it },
                    mode = { state.setSpeedMode(it) },
                    pick = { state.setSpeedPick(it) },
                    netStart = { state.runNetCheck() },
                    netSpeed = { state.setNetSpeed(it) },
                    share = { text ->
                        runCatching {
                            ctx.startActivity(
                                Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), tr("اشتراک‌گذاری نتیجه"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    clearHistory = { state.clearSpeedHistory() },
                    closeTip = { state.markTip("test") },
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
                    setLang = { state.setLang(it); scope.launch { state.refresh() } },
                    openSplit = { showSplit = true },
                    openKill = {
                        runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        toast(ctx, "Kanki VPN را انتخاب و «همیشه روشن» را فعال کنید")
                    },
                    guide = { startGuide() },
                    buy = { state.openStore(renew = true) },
                    support = { openSupport(ctx) },
                    share = {
                        runCatching {
                            ctx.startActivity(
                                Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(Intent.EXTRA_TEXT, "کانکی وی‌پی‌ان 🔐 امنزیا، وایرگارد و هیستریا با یک اشتراک\nتست رایگان: $BOT_URL"),
                                    "معرفی کانکی",
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    logout = { scope.launch { state.logout() } },
                ),
                onCloseTip = { state.markTip("settings") },
            )
        }
    }

    val a = state.account

    // دکمه‌ی «برگشت» گوشی اول پنل باز را می‌بندد، بعد به تب خانه برمی‌گردد
    androidx.activity.compose.BackHandler(enabled = state.gameSheet || state.filterSheet || state.accountOpen || showSplit || state.gameAppsOpen || state.storeOpen || state.pickerOpen || tab != KTab.HOME) {
        when {
            state.storeOpen -> state.storeBack()
            state.pickerOpen -> state.pickerOpen = false
            showSplit -> showSplit = false
            state.gameAppsOpen -> state.gameAppsOpen = false
            state.gameSheet -> state.gameSheet = false
            state.filterSheet -> state.filterSheet = false
            state.accountOpen -> state.accountOpen = false
            else -> state.tab = KTab.HOME
        }
    }

    // پنل گیمینگ (روی همه‌ی صفحه، روی نقشه‌ی کم‌رنگ‌شده)
    if (tab == KTab.HOME) ModeSheets(state)
    AccountSheet(
        state.accountOpen, a,
        AccountActions(
            close = { state.accountOpen = false },
            refresh = { scope.launch { state.refresh(); toast(ctx, "اطلاعات بروز شد") } },
            copy = { clip.setText(AnnotatedString(state.subLink)); toast(ctx, "لینک اشتراک کپی شد") },
            renew = { state.accountOpen = false; state.openStore(renew = true) },
            support = { openSupport(ctx) },
        ),
    )
    ServerPickerSheet(state)
    StoreSheet(state)

    if (showSplit) SplitTunnelPanel(state) { showSplit = false }
    if (state.gameAppsOpen) GameAppsPanel(state) { state.gameAppsOpen = false }
    // پیام کوتاه شناور (مثل «اشتراک شما DNS ندارد»): بالای نوار پایین، ۳ ثانیه بعد خودش محو می‌شود
    GlassToast(state.toast) { state.toast = null }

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

    // سرعت لحظه‌ای، زمان اتصال و پینگ زنده
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var rx by remember { mutableLongStateOf(0L) }
    var tx by remember { mutableLongStateOf(0L) }
    /** مصرف کل این اتصال (دریافت + ارسال) */
    var session by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.vstate) {
        var last: Pair<Long, Long>? = null
        var tick = 0
        while (state.vstate == VState.ON) {
            now = System.currentTimeMillis()
            val s = VpnEngine.stats(ctx)
            if (s != null) {
                last?.let { p -> rx = (s.first - p.first).coerceAtLeast(0); tx = (s.second - p.second).coerceAtLeast(0) }
                last = s
                session = s.first + s.second
            }
            if (tick % 3 == 0) launch { state.samplePing() }   // نمودار زنده‌ی پینگ (هر ۳ ثانیه یک نمونه‌ی سبک)
            if (state.mode == KMode.DNS) state.syncDnsActive()
            tick++
            delay(1000)
        }
        rx = 0; tx = 0; session = 0
    }
    // هشدارهای زمانی (مثل روزهای باقی‌مانده) هر دقیقه دوباره بررسی شوند
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = System.currentTimeMillis() } }
    // اسم شبکه (وای‌فای / موبایل) فقط بار اول خوانده می‌شود، نه هر بار که به خانه برمی‌گردی
    LaunchedEffect(Unit) {
        if (state.netName.isBlank()) state.netName = withContext(Dispatchers.IO) { Modes.networkName(ctx) }
    }
    LaunchedEffect(Unit) { state.loadOffer() }
    val alert = robotAlertFor(a, now, state.error, state.errorDetail, state.closedNotice, state.offer)?.takeIf { it.id !in state.dismissed }

    val dnsInfo = a?.dns
    // سروری که روی نقشه نشان داده می‌شود: وقتی وصل است همان سرور، وگرنه انتخاب همین حالت
    val shownNode = when {
        state.vstate != VState.OFF -> state.node
        state.mode == KMode.GAME -> state.gameNode ?: state.node
        state.mode == KMode.FILTER && !state.filterAuto -> if (state.filterProto.startsWith("xray-")) state.filterProto else state.filterNode
        else -> state.node
    }
    // پروتکل سرور نشان‌داده‌شده (انتخاب دستی Xray در ضد فیلتر شناسه‌ی اینباند است)
    val shownProto = if (shownNode?.startsWith("xray") == true && state.vstate == VState.OFF) "xray" else state.proto
    // چیپ بالای نقشه: قبل از اتصال (و در حالت DNS) کشور واقعی کاربر؛ بعد از اتصال کشور IP خروجی
    // (که از داخل تونل گرفته می‌شود؛ تا آن موقع کشور خروجی همان سرور)
    val viaExit = state.vstate == VState.ON && state.mode != KMode.DNS
    val locIso = if (viaExit) state.exitIso ?: state.node?.let { state.isoOfNode(it) } else state.userIso

    // نام چند برنامه‌ی مجاز برای کارت DNS

    val ui = HomeUi(
        vstate = state.vstate,
        hasAccount = a != null,
        loading = state.loading,
        mode = state.mode,
        modesOff = KMode.values().filterNot { state.modeAvailable(it) }.toSet(),
        livePing = state.ping,
        pingHist = state.pingHist.toList(),
        rx = rx, tx = tx,
        elapsedSec = if (state.vstate == VState.ON && VpnEngine.connectedAt > 0) ((now - VpnEngine.connectedAt) / 1000).coerceAtLeast(0) else null,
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
        sheetOpen = state.gameSheet || state.filterSheet,
        smart = SmartPanelUi(
            open = state.smartOpen,
            done = state.smartDone,
            total = state.smartTotal,
            status = state.smartStatus,
            rows = state.smartRows.map { SmartRowUi(it.node + "|" + it.proto, it.flag, it.title, it.ping) },
            current = state.smartCurrent,
        ),
        dns = DnsCardUi(
            hasDns = dnsInfo != null,
            servers = listOf(DnsRowUi("", tr("خودکار"), "auto", "✨")) + (dnsInfo?.servers ?: emptyList()).map { s ->
                val exitIso = if (s.role == "relay" && s.exit.isNotBlank()) state.isoOfNode(s.exit) else null
                DnsRowUi(
                    s.id, s.name.ifBlank { s.host.ifBlank { s.ip } }, s.role,
                    flag = flagEmoji(state.isoOfNode(s.id)) ?: "🌍",
                    exitFlag = flagEmoji(exitIso) ?: "🌍",
                    exitTitle = s.exitName.ifBlank { countryName(exitIso) ?: "" },
                )
            },
            pick = state.dnsPick,
            active = state.dnsActive?.let { (if (it.role == "relay") it.exitName else "").ifBlank { it.name.ifBlank { it.ip } } },
            activeRoute = state.dnsRoute(state.dnsActive),
            sessionBytes = if (state.vstate == VState.ON && state.mode == KMode.DNS) session else null,
        ),
        // رنگ اتصال: DNS فیروزه‌ای، بقیه رنگ پروتکل وصل‌شده؛ قطع: رنگ حالت انتخاب‌شده
        accent = when {
            state.vstate != VState.OFF && state.mode == KMode.DNS -> modeColor(KMode.DNS)
            state.vstate != VState.OFF -> protoColor(state.proto)
            else -> modeColor(state.mode)
        },
        server = if (state.vstate == VState.ON && state.mode != KMode.DNS) state.node?.let { n ->
            val iso = state.isoOfNode(n)
            // ۱.۴۶: همیشه راه کانفیگ (تانل یا مستقیم) و برای Xray نوعش (VLESS، Trojan…)
            ServerChipUi(flagEmoji(iso) ?: "🌐", countryName(iso) ?: state.placeName(n),
                listOfNotNull(state.placeCity(n), state.xrayKind(n, state.proto)).joinToString(" · ").ifBlank { null }, state.proto,
                tunnel = state.cfgSide(n, state.proto) == "tunnel")
        } else null,
        cardProto = shownProto.takeIf { state.pickerRows(it).isNotEmpty() },
        cardRoute = shownNode?.takeIf { state.hasCfg(it, shownProto) }?.let { n -> state.xrayKind(n, shownProto) },
        cardTunnel = shownNode?.takeIf { state.hasCfg(it, shownProto) }?.let { n -> state.cfgSide(n, shownProto) == "tunnel" },
        dnsNoticeAt = state.dnsNoticeAt,
        dnsNoticeText = state.dnsNoticeText,
    )

    HomeContent(
        ui,
        HomeActions(
            toggle = onToggle,
            tapMode = { m -> state.tapMode(m) },
            longMode = { m ->
                if (!state.modeAvailable(m)) state.tapMode(m) else when (m) {
                    KMode.GAME -> { state.pickMode(m); state.gameSheet = true }
                    // نگه‌داشتن ضد فیلتر: فقط سرورهای Xray و Amnezia (نه همه‌ی سرورها)
                    KMode.FILTER -> { state.pickMode(m); state.filterSheet = true }
                    else -> state.tapMode(m)
                }
            },
            openAccount = { state.accountOpen = true },
            dns = DnsActions(pickDns = { state.changeDnsPick(it) }),
            alertAction = { id ->
                when (id) {
                    "renew", "offer" -> state.openStore(renew = true)
                    "support" -> openSupport(ctx)
                    "smart" -> { state.error = null; state.errorDetail = null; state.pickMode(KMode.SMART); state.smartConnect() }
                }
            },
            dismissAlert = {
                alert?.let { al ->
                    // خطای اتصال فقط پاک می‌شود (اگر همان خطا دوباره آمد، دوباره نشان داده شود)
                    if (al.id.startsWith("err:")) { state.error = null; state.errorDetail = null }
                    else state.dismissed.add(al.id)
                    if (al.id.startsWith("msg:")) state.closeNotice(al.id.removePrefix("msg:"))
                }
            },
            retry = { scope.launch { state.refresh() } },
            openPicker = { state.pickerProto = shownProto; state.pickerOpen = true },
        ),
    )
}

/** «VLESS · اسم اینباند» برای ردیف Xray (اسم از خود لینک یا پنل، کوتاه) */
private fun xrayLabel(l: ConfigLink): String {
    val link = l.url.removePrefix("xray:")
    val remark = runCatching { java.net.URLDecoder.decode(link.substringAfter("#", ""), "UTF-8") }.getOrDefault("")
        .ifBlank { l.nodeName }.replace(Regex("[\\p{So}\\p{Cn}]"), "").trim()
    val proto = XrayCfg.protoName(link)
    return if (remark.isBlank() || remark.equals(proto, ignoreCase = true)) proto else proto + " · " + remark.take(24)
}

/** گیگ و روز باقی‌مانده (فقط عدد) */
private fun subUi(a: Account, now: Long): SubUi {
    // limit_gb == 0 در پنل یعنی بی‌سقف: «∞ / نامحدود» (هرگز «۰ GB» یا نوار پر)
    val gb = if (a.limitGb != null && a.limitGb <= 0.0) "∞" else if (a.limitGb != null && a.usedGb != null && a.limitGb > 0) {
        val left = (a.limitGb - a.usedGb).coerceAtLeast(0.0)
        if (left >= 10) String.format(java.util.Locale.US, "%.0f", left) else String.format(java.util.Locale.US, "%.1f", left)
    } else {
        parseSize(a.dataRemaining)?.let { b -> String.format(java.util.Locale.US, "%.1f", b / 1073741824.0) } ?: "∞"
    }
    val days = a.expiresAt?.let { e -> ((e - now).coerceAtLeast(0) / 86_400_000L).toString() } ?: "∞"
    val frac = if (a.limitGb != null && a.usedGb != null && a.limitGb > 0) (a.usedGb / a.limitGb).toFloat() else null
    val used = a.usedGb?.let { u -> if (u >= 10) String.format(java.util.Locale.US, "%.0f", u) else String.format(java.util.Locale.US, "%.1f", u) }
    return SubUi(gb, days, a.status, frac, used)
}

/** پنل‌های گیمینگ و ضد فیلتر */
@Composable
private fun ModeSheets(state: AppState) {
    val scope = rememberCoroutineScope()
    // بسته‌اند: هیچ چیز ساخته نمی‌شود (وگرنه با هر نتیجه‌ی پینگ کل صفحه‌ی خانه دوباره حساب می‌شد)
    if (!state.gameSheet && !state.filterSheet) return
    val a = state.account ?: return
    val nodes = a.configs.distinctBy { it.node }

    /** پرچم و اسم سرور از روی مکان واقعی خروجی‌اش (کشور · شهر) */
    fun place(id: String): Pair<String, String> =
        (flagEmoji(state.isoOfNode(id)) ?: "🌐") to state.placeName(id)
    fun server(id: String, p: String, tag: String?): SheetServer {
        val (flag, name) = place(id)
        return SheetServer(id, p, flag, name, tag, state.protoPing(id, p), state.cfgSide(id, p), state.gameQ["$id/$p"])
    }

    // پینگ همه‌ی کانفیگ‌ها با باز شدن پنل
    LaunchedEffect(state.gameSheet) { if (state.gameSheet) state.pingAll() }

    // only the protocols this subscription really has
    val families = Modes.GAME_FAMILIES.filter { (key, _) -> state.gameConfigs(key).isNotEmpty() }.map { (key, _) ->
        val list = state.gameConfigs(key).map { (id, p) -> server(id, p, state.cfgTag(id, p)) }
            .sortedBy { it.ping?.takeIf { v -> v > 0 } ?: 99_999L }
        GameFamilyUi(
            key, state.familyTitle(key),
            when (key) {
                "kankimix" -> tr("پروتکل خود کانکی: وای‌فای و دیتا با هم، کمترین لگ و پکت‌لاس")
                "hysteria2" -> tr("روی UDP (QUIC): پرسرعت و پایدار، حتی روی اینترنت ضعیف و پرپکت‌لاس")
                "amnezia" -> tr("پایدار روی شبکه‌ی محدود؛ مستقیم یا از تانل ایران")
                else -> tr("سبک و سریع، روی اینترنت پایدار")
            },
            list,
        )
    }
    val busy = state.vstate == VState.CONNECTING || state.smartBusy
    GameSheet(
        visible = state.gameSheet,
        families = families,
        initFamily = Modes.familyOf(state.gameProto) ?: "kankimix",
        current = state.gameNode?.let { it + "|" + state.gameProto } ?: ("|" + state.gameProto),
        currentAuto = state.gameAuto,
        busy = busy,
        kmixDup = state.kmixDup,
        onKmixDup = { state.changeKmixDup(it) },
        gameCount = state.gameApps.size,
        onPickGames = { state.seedGameApps(); state.gameAppsOpen = true },
        // پینگ همه با باز شدن پنل یک بار (با محدودیت همزمانی) گرفته می‌شود؛ اینجا دوباره پینگ نمی‌شود
        onFamilyShown = { state.measureFamily(it) },
        onConnect = { n, p ->
            state.setGame(false, p, n)
            state.gameSheet = false
            state.error = null; state.errorDetail = null
            state.launchConnect(reconnect = true) { state.connectGame() }
        },
        onFastest = { f ->
            state.setGame(true, Modes.familyProtos(f).first(), null)
            state.gameSheet = false
            state.error = null; state.errorDetail = null
            state.launchConnect(reconnect = true) { state.connectGame() }
        },
        onClose = { state.gameSheet = false },
    )

    // ضد فیلتر: فقط Xray و Amnezia
    // هر لینک Xray درست همان‌جایی که پنل گفته: تانل در خانه‌ی تانل، مستقیم در خانه‌ی مستقیم (state.cfgSide)؛
    // ردیف = «group» پنل، یا اگر پنل نداد کشور خروج + نوع پروتکل. برنامه هیچ کپی تانلی خودش نمی‌سازد: نبود = «—»
    val xrayRows = a.configs.filter { it.protocol == "xray" && state.hasCfg(it.node, "xray") }
        .map { c ->
            val pn = XrayCfg.protoName(c.url.removePrefix("xray:"))
            server(c.node, "xray", pn).let { sv -> sv.copy(name = sv.name + " · " + pn, group = state.xrayGroup(c.node)) }
        }
        .sortedBy { it.ping?.takeIf { v -> v > 0 } ?: 99_999L }
    fun rowsOf(ps: List<String>) = nodes.flatMap { n -> ps.filter { state.hasCfg(n.node, it) }.map { p -> server(n.node, p, state.cfgTag(n.node, p)) } }
        .sortedBy { it.ping?.takeIf { v -> v > 0 } ?: 99_999L }
    // ضد فیلتر (۱.۴۱): Xray، Amnezia (مستقیم و تانل)، WireGuard و Hysteria2؛ فقط آن‌هایی که در اشتراک هست
    val filterFams = listOf(
        GameFamilyUi("xray", "Xray", "", xrayRows),
        GameFamilyUi("amnezia", "Amnezia", "", rowsOf(listOf("amneziawg-direct", "amneziawg"))),
        GameFamilyUi("wireguard", "WireGuard", "", rowsOf(listOf("wireguard"))),
        GameFamilyUi("hysteria2", "Hysteria2", "", rowsOf(listOf("hysteria2"))),
    ).filter { it.servers.isNotEmpty() }
    FilterSheet(
        visible = state.filterSheet,
        families = filterFams,
        // پلن هر کاربر (v2ray، gaming، vip) پروتکل‌های خودش را دارد: تب اول همیشه یکی از تب‌های واقعاً موجود است
        initFamily = when {
            state.filterProto.startsWith("xray-") -> "xray"
            state.filterProto.startsWith("amneziawg") -> "amnezia"
            state.filterProto == "wireguard" || state.filterProto == "hysteria2" -> state.filterProto
            else -> "xray"
        }.takeIf { k -> filterFams.any { it.key == k } } ?: filterFams.firstOrNull()?.key.orEmpty(),
        useX = state.filterUseX,
        useAwg = !state.filterXray,
        auto = state.filterAuto,
        current = when {
            state.filterProto.startsWith("xray-") -> state.filterProto + "|xray"
            state.filterNode != null -> state.filterNode + "|" + state.filterProto.ifBlank { if (state.hasCfg(state.filterNode, "amneziawg-direct")) "amneziawg-direct" else "amneziawg" }
            else -> null
        },
        busy = busy,
        onTicks = { x, w -> state.changeFilterTicks(x, w) },
        onShown = { state.startPingAll() },
        onAuto = {
            state.filterSheet = false
            state.pickMode(KMode.FILTER)
            state.setFilter(true, "", null)
            state.error = null; state.errorDetail = null
            state.launchConnect(reconnect = true) { state.connectFilter() }
        },
        onConnect = { n, p ->
            state.filterSheet = false
            state.pickMode(KMode.FILTER)
            if (p == "xray") state.setFilter(false, n, null) else state.setFilter(false, p, n)
            state.error = null; state.errorDetail = null
            state.launchConnect(reconnect = true) { state.connectFilter() }
        },
        onClose = { state.filterSheet = false },
    )
}

// ================================================================== تب سرورها

/** اسم کانفیگ در خانه‌اش (تانل یا مستقیم بودن را ستون می‌گوید): «KANKI MIX»، «Hysteria2»، «Xray · VLESS» */
private fun cellTitle(l: ConfigLink): String = when (l.protocol) {
    "amneziawg", "amneziawg-direct" -> "AmneziaWG"
    "xray" -> "Xray · " + XrayCfg.protoName(l.url.removePrefix("xray:"))
    else -> protoTitle(l.protocol)
}

@Composable
private fun ServersTab(state: AppState) {
    val a = state.account
    // ترتیب ثابت داخل هر کشور (۱.۲۹، خواسته‌ی صاحب اپ): KANKI MIX اول، بعد Hysteria2، Amnezia، Xray و WireGuard آخر
    val order = PROTO_ORDER
    val usable = a?.configs?.filter { it.protocol in order && state.hasCfg(it.node, it.protocol) } ?: emptyList()
    // کارت‌ها بر اساس کشور (Xray هم زیر کشور خودش می‌رود اگر اسمش کشور را بگوید)
    // کشور هر کانفیگ = کشور خروجی واقعی سرورش (از پنل یا از داخل تونل)، نه کشور Endpoint
    val groups = usable.groupBy { l -> state.isoOfNode(l.node) ?: ("node:" + l.node) }
    val selKey = "${state.node}/${state.protoKey()}"
    val cards = groups.map { (key, links) ->
        val iso = key.takeIf { !it.startsWith("node:") }
        // چند سرور جدا در یک کشور (کانفیگ‌هایی که از یک IP خارج می‌شوند یک سرورند)
        val multi = links.map { state.placeCity(it.node) ?: state.parentOf(it.node) }.distinct().size > 1
        fun row(l: ConfigLink): CfgRowUi {
            val k = "${l.node}/${l.protocol}"
            return CfgRowUi(
                node = l.node, proto = l.protocol, title = cellTitle(l),
                ping = state.protoPing(l.node, l.protocol), busy = state.pinging[k] == true,
                selected = k == selKey,
                host = state.infos[k]?.host?.takeIf { it.isNotBlank() && it != "—" },
            )
        }
        val rows = links.sortedBy { order.indexOf(it.protocol) }.map { row(it) }
        // هر پروتکل هر سرور یک ردیف: تانل و مستقیم همان سرور کنار هم (Xray: لینک و نسخه‌ی «(تانل)» همان لینک)
        val famOrder = FAMILY_ORDER
        val lines = links.groupBy { l ->
            val fam = when (l.protocol) { "amneziawg", "amneziawg-direct" -> "amnezia"; else -> l.protocol }
            val who = if (l.protocol == "xray") state.xrayGroup(l.node) else state.parentOf(l.node)
            Triple(if (multi) (state.placeCity(l.node) ?: state.parentOf(l.node)) else "", fam, who)
        }.entries.sortedWith(compareBy({ it.key.first }, { famOrder.indexOf(it.key.second) })).flatMap { (key, g) ->
            val side = { l: ConfigLink -> state.cfgSide(l.node, l.protocol) }
            val t = g.filter { side(it) == "tunnel" }
            val d = g.filter { side(it) != "tunnel" }
            // ۱.۴۵: ردیف Xray نوع و اسم همان اینباند را می‌گوید (VLESS · …)، نه دوباره اسم شهر
            fun place(i: Int): String? = if (key.second == "xray") (t.getOrNull(i) ?: d.getOrNull(i))?.let { xrayLabel(it) } else key.first.ifBlank { null }
            (0 until maxOf(t.size, d.size)).map { i -> CfgLineUi(place(i), t.getOrNull(i)?.let { row(it) }, d.getOrNull(i)?.let { row(it) }) }
        }
        CountryCardUi(
            id = key,
            name = countryName(iso) ?: links.first().nodeName,
            // شهرهای سرورهای این کشور (از روی IP خروجی)
            city = links.mapNotNull { exitCityName(iso, state.cityOf(it.node)) }.distinct().joinToString(" · ").ifBlank { links.first().nodeName },
            flag = flagEmoji(iso) ?: "🌐",
            best = rows.mapNotNull { it.ping }.filter { it > 0 }.minOrNull() ?: rows.mapNotNull { it.ping }.firstOrNull(),
            expanded = state.openNode == key,
            selected = rows.any { it.selected },
            rows = rows,
            lines = lines,
        )
    }.sortedBy { c -> c.best?.takeIf { it > 0 } ?: 99_999L }

    // آموزش: در قدم «کانفیگ‌های هر کشور» ربات کارت اول را باز می‌کند
    LaunchedEffect(Guide.step) {
        if (Guide.current?.target == "country" && state.openNode == null) cards.firstOrNull()?.let { state.openNode = it.id }
    }

    ServersContent(
        cards, state.pingAllUi,
        tip = if (state.tipsSeen["servers"] == true) null else RobotAlert("tip_servers", 0, "روی هر کشور بزن تا کانفیگ‌هاش باز بشه؛ با یه لمس روی هر کانفیگ وصل می‌شی. «شروع» پینگ همه رو با هم می‌گیره."),
        act = ServersActions(
            toggle = { id -> state.openNode = if (state.openNode == id) null else id },
            pick = { id, p -> state.pickFromServers(id, p) },
            pingAll = { state.startPingAll() },
            mtu = { p -> state.mtuFor(p) },
            panelMtu = { n, p -> state.panelMtu(n, p) },
            setMtu = { p, v -> state.setMtu(p, v) },
            closeTip = { state.markTip("servers") },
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
        "بازی‌های مجاز", "فقط این بازی‌ها (و سرویس‌های گوگل برای ورود) اینترنت دارند؛ بقیه‌ی برنامه‌ها تا قطع VPN نه",
        selected = state.gameApps, onToggle = { state.toggleGameApp(it) }, onClose = onClose, gamesOnly = true,
    )
}

/** فهرست برنامه‌های گوشی با کلید روشن/خاموش (روشن‌ها بالای فهرست) */
@Composable
private fun AppPickerPanel(title: String, sub: String, selected: List<String>, onToggle: (String) -> Unit, onClose: () -> Unit, gamesOnly: Boolean = false) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<AppItem>?>(null) }
    var q by remember { mutableStateOf("") }
    // gamesOnly: فقط بازی‌های نصب‌شده (و آن‌هایی که کاربر خودش افزوده)؛ «افزودن بازی» همه‌ی برنامه‌ها را نشان می‌دهد
    var games by remember { mutableStateOf<Set<String>>(emptySet()) }
    var all by remember { mutableStateOf(!gamesOnly) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { AppsRepo.load(ctx) }
        if (gamesOnly) games = withContext(Dispatchers.IO) { GameApps.detect(ctx).toSet() }
    }
    Box(
        Modifier.fillMaxSize().background(K.Ink.copy(alpha = .97f))
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { },
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    T(title, size = 20.sp, color = K.Text, weight = FontWeight.Black)
                    T(sub, size = 11.sp, color = K.Sub, weight = FontWeight.Normal)
                }
                SmallLine("بستن", onClick = onClose)
            }
            Spacer(Modifier.height(10.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = q, onValueChange = { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { T("جستجو…", size = 13.sp, color = K.Sub) },
                    textStyle = TextStyle(fontFamily = Vazir, fontSize = 14.sp, color = K.Text),
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = K.Gold, unfocusedBorderColor = K.Line, cursorColor = K.Gold),
                )
            }
            Spacer(Modifier.height(8.dp))
            val list = apps
            if (list == null) {
                Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = K.Gold) }
            } else {
                // گیمینگ: سرویس‌های گوگل همیشه باز و Play Store / Chrome همیشه بسته‌اند، پس کلیدی برایشان نیست
                val fixed = if (gamesOnly) GameApps.NEVER + GameApps.GOOGLE else emptySet()
                val shown = list.filter { it.pkg !in fixed }.filter { all || it.pkg in games || it.pkg in selected }
                    .filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }
                    .sortedByDescending { it.pkg in selected }
                if (gamesOnly) {
                    SmallLine(if (all) "فقط بازی‌ها" else "افزودن بازی", Modifier.padding(bottom = D.S2), onClick = { all = !all })
                    if (!all && shown.isEmpty()) T("بازی‌ای روی گوشی پیدا نشد؛ با «افزودن بازی» خودت انتخاب کن.", size = 12.sp, color = K.Sub, weight = FontWeight.Normal)
                    T("سرویس‌های گوگل و DNS همیشه باز؛ Play Store و Chrome در گیمینگ همیشه بسته‌اند.", size = 11.sp, color = K.Sub, weight = FontWeight.Normal, modifier = Modifier.padding(bottom = D.S1))
                }
                androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f)) {
                    items(shown.size) { idx ->
                        val app = shown[idx]
                        val on = app.pkg in selected
                        Row(
                            Modifier.fillMaxWidth().clickable { onToggle(app.pkg) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            app.icon?.let { Image(it, null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))) }
                                ?: Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(K.Surface))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                T(app.label, size = 14.sp)
                                T(app.pkg, size = 10.sp, color = K.Sub, font = Poppins, ltr = true)
                            }
                            GlassSwitch(on, { onToggle(app.pkg) })
                        }
                        HDivider()
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            T("تغییرات از اتصال بعدی اعمال می‌شود", size = 11.sp, color = K.Sub, weight = FontWeight.Normal)
        }
    }
}
