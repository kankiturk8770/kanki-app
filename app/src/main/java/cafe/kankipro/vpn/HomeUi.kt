package cafe.kankipro.vpn

import androidx.compose.foundation.selection.selectable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// صفحه‌ی اتصال (خانه) با طراحی طلایی. فقط ظاهر است؛ داده‌ها از AppState در Screens.kt می‌آیند.

enum class KTab(val title: String) { HOME("خانه"), SERVERS("سرورها"), SUB("اشتراک"), SETTINGS("تنظیمات") }

/** اطلاعات خلاصه‌ی اشتراک برای نوار پایین صفحه‌ی اتصال (فقط عدد)؛ usedFrac: سهم مصرف‌شده از حجم (null = نامحدود) */
data class SubUi(val gbLeft: String, val daysLeft: String, val status: String, val usedFrac: Float? = null, val usedGb: String? = null) {
    /** حجم نامحدود (نه حجمی که پنل نگفته) */
    val unlimited: Boolean get() = gbLeft == "∞"

    /** ۱.۴۵: یک خط خلاصه‌ی حجم: «نامحدود · ۱۲ GB مصرف» یا «۸ گیگ مانده · ۲۳ روز» (اعداد فارسی) */
    fun quotaLine(en: Boolean = LangState.lang == "en"): String = when {
        en && unlimited -> "Unlimited" + (usedGb?.let { " · $it GB used" } ?: "")
        en -> "$gbLeft GB left" + (if (daysLeft == "∞") "" else " · $daysLeft days")
        unlimited -> "نامحدود" + (usedGb?.let { " · " + faDigits(it) + " GB مصرف" } ?: "")
        else -> faDigits(gbLeft) + " گیگ مانده" + (if (daysLeft == "∞") "" else " · " + faDigits(daysLeft) + " روز")
    }
}

/** سروری که الان به آن وصل است (کارت زیر دکمه‌ی اتصال) */
data class ServerChipUi(val flag: String, val country: String, val city: String?, val proto: String, val tunnel: Boolean? = null)

/** همه‌ی چیزهایی که صفحه‌ی اتصال نشان می‌دهد */
data class HomeUi(
    val vstate: VState,
    val hasAccount: Boolean,
    val loading: Boolean,
    val mode: KMode,
    /** پینگ زنده و چند پینگ آخر (برای نمودار کوچک) */
    val livePing: Long?,
    val pingHist: List<Long>,
    /** سرعت لحظه‌ای (بایت بر ثانیه) */
    val rx: Long,
    val tx: Long,
    val elapsedSec: Long?,
    val sub: SubUi?,
    val alert: RobotAlert?,
    val countries: List<Country>?,
    val pins: List<MapPin>,
    val userGeo: Geo?,
    val userIso: String?,
    /** کشوری که چیپ بالای نقشه نشان می‌دهد: کشور کاربر، یا وقتی وصل است کشور IP خروجی */
    val locationIso: String?,
    val locationIsExit: Boolean = false,
    /** یک پنل (گیمینگ/برنامه‌ها) باز است؛ دکمه‌ی اصلی کاری نمی‌کند */
    val sheetOpen: Boolean,
    /** حالت‌هایی که پلن این اشتراک ندارد (کم‌رنگ؛ لمسشان فقط پیام می‌دهد) */
    val modesOff: Set<KMode> = emptySet(),
    /** رنگ اتصال: پروتکل وصل‌شده، وقتی قطع است رنگ حالت */
    val accent: Color = K.Gold,
    /** سرور وصل‌شده (null وقتی قطع است) */
    val server: ServerChipUi? = null,
    /** پروتکل فعال برای کارت «سرور انتخابی» (Sweden · Xray) */
    val cardProto: String? = null,
    /** نوع لینک Xray سرور انتخابی پیش از اتصال («VLESS») */
    val cardRoute: String? = null,
    /** راه سرور انتخابی: true تانل، false مستقیم (برچسب رنگی، مثل فهرست ضد فیلتر) */
    val cardTunnel: Boolean? = null,
)

/** کارهایی که از صفحه‌ی اتصال انجام می‌شود */
class HomeActions(
    val toggle: () -> Unit = {},
    val tapMode: (KMode) -> Unit = {},
    val longMode: (KMode) -> Unit = {},
    /** کارت مصرف: تب «اشتراک» */
    val openSub: () -> Unit = {},
    val alertAction: (String) -> Unit = {},
    val dismissAlert: () -> Unit = {},
    val retry: () -> Unit = {},
    /** کارت «سرور انتخابی»: فهرست کشورهایی که همین پروتکل را دارند */
    val openPicker: () -> Unit = {},
)

// ================================================================== قاب اصلی، سربرگ و نوار پایین

/** قاب همه‌ی تب‌ها: سربرگ بالا، محتوا، نوار تب‌ها پایین */
@Composable
fun MainFrame(tab: KTab, onTab: (KTab) -> Unit, onRobot: () -> Unit, onStore: () -> Unit = {}, content: @Composable BoxScope.() -> Unit) {
    ThemeState.animate() // گذر نرم بین تم‌ها
    // ورود محو + لغزش ملایم محتوا هنگام تعویض تب (سبک و ۶۰فریمی)
    val enter = remember { Animatable(1f) }
    LaunchedEffect(tab) {
        enter.snapTo(0f)
        enter.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
    }
    Column(Modifier.fillMaxSize()) {
        AppHeader(onRobot, onStore)
        Box(
            Modifier.weight(1f).graphicsLayer {
                alpha = enter.value
                translationY = (1f - enter.value) * 14.dp.toPx()
            },
            content = content,
        )
        BottomBar(tab, onTab)
    }
}

/** سربرگ: لوگوی گرد K و KANKI VPN در یک طرف، دو دکمه‌ی گرد برجسته (تمدید و خرید در ربات تلگرام، ربات راهنما) در طرف دیگر؛ اشتراک فقط در تب «اشتراک» */
@Composable
fun AppHeader(onRobot: () -> Unit, onStore: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = D.PagePad, end = D.PagePad, top = D.S2, bottom = D.S2), verticalAlignment = Alignment.CenterVertically) {
        Logo3D(34.dp)
        Spacer(Modifier.width(D.S2))
        BrandTitle(15.sp)
        Spacer(Modifier.weight(1f))
        Box(Modifier.semantics { contentDescription = tr("تمدید و خرید") }.guideTarget("store")) { HeaderIcon(K.Gold, onStore) { storeIcon(it) } }
        Spacer(Modifier.width(D.S3))
        Box(Modifier.guideTarget("robot")) { HeaderIcon(K.Gold, onRobot) { robotHeadIcon(it) } }
    }
}

/** دکمه‌ی گرد برجسته‌ی سربرگ (۱.۲۹: دایره به‌جای مربع، با سایه و لبه‌ی نورانی) */
@Composable
fun HeaderIcon(tint: Color, onClick: () -> Unit, draw: DrawScope.(Color) -> Unit) {
    Box(
        Modifier.size(40.dp).raisedCircle(tint).pressable(scale = .9f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Canvas(Modifier.size(22.dp)) { draw(tint) } }
}

/** کیف خرید (فروشگاه و تمدید)، دوتُن */
fun DrawScope.storeIcon(c: Color) {
    val u = size.width / 24f
    drawCircle(c.copy(alpha = .14f), 9f * u, center)
    iconPath("M5 8.5h14l-1.2 11a1.6 1.6 0 0 1-1.6 1.5H7.8a1.6 1.6 0 0 1-1.6-1.5z", c, 2.1f)
    iconPath("M9 10.5V7a3 3 0 0 1 6 0v3.5", lerp(c, Color.White, .3f), 2.1f)
}

/** سر ربات راهنما برای دکمه‌ی سربرگ: سر گرد طلایی، صفحه‌ی صورت تیره، دو چشم روشن و آنتن */
fun DrawScope.robotHeadIcon(c: Color) {
    val u = size.width / 24f
    val eye = K.Accent
    drawLine(c, Offset(12f * u, 5.6f * u), Offset(12f * u, 2.8f * u), 1.6f * u, StrokeCap.Round)
    drawCircle(eye, 1.6f * u, Offset(12f * u, 2.4f * u))
    drawRoundRect(c, Offset(1.6f * u, 10f * u), Size(2.6f * u, 5.4f * u), CornerRadius(1.2f * u))
    drawRoundRect(c, Offset(19.8f * u, 10f * u), Size(2.6f * u, 5.4f * u), CornerRadius(1.2f * u))
    drawRoundRect(Brush.verticalGradient(listOf(lerp(c, Color.White, .35f), c, lerp(c, Color.Black, .35f)), startY = 5.5f * u, endY = 21f * u),
        Offset(3.6f * u, 5.6f * u), Size(16.8f * u, 15f * u), CornerRadius(5.2f * u))
    drawRoundRect(Color.Black.copy(alpha = .82f), Offset(5.6f * u, 9f * u), Size(12.8f * u, 8.2f * u), CornerRadius(3.6f * u))
    for (x in listOf(9.3f, 14.7f)) {
        drawCircle(eye.copy(alpha = .30f), 2.4f * u, Offset(x * u, 13.1f * u))
        drawCircle(eye, 1.5f * u, Offset(x * u, 13.1f * u))
        drawCircle(Color.White.copy(alpha = .9f), .55f * u, Offset((x - .5f) * u, 12.6f * u))
    }
    drawRoundRect(Color.White.copy(alpha = .35f), Offset(6.5f * u, 6.6f * u), Size(11f * u, 1.3f * u), CornerRadius(.7f * u))
}

/**
 * نوار تب‌های پایین (۱.۳۴.۴، گلس‌مورفیسم): خود نوار شیشه‌ی مات تیره با لبه‌ی باریک نورانی (بالا روشن، پایین رنگ تم) و یک خط
 * نور نازک بالا، بی کلاهک بزرگ. تب انتخاب‌شده یک «لنز» شیشه‌ای است، نه قرص پر: ته‌رنگ کم‌رنگ تم، لبه‌ی دورنگ (رنگ اصلی تا رنگ
 * دوم تم)، هاله‌ی نرم زیرش و یک خط نئونی کوتاه پایینش؛ با فنر بین تب‌ها می‌لغزد. آیکون و اسم تب انتخاب‌شده رنگ تم، بقیه خاکستری.
 * فاصله‌ها یکسان: ۸dp دور هر لنز تا لبه‌ی نوار، ۶dp بین تب‌ها. لمس با `selectable` و نقش Tab استاندارد (موج لمس خود سیستم).
 */
@Composable
fun BottomBar(current: KTab, onSelect: (KTab) -> Unit) {
    val barShape = RoundedCornerShape(26.dp)
    val lensShape = RoundedCornerShape(19.dp)
    val idx by animateFloatAsState(current.ordinal.toFloat(), spring(dampingRatio = .72f, stiffness = 420f), label = "nav")
    val ac = K.Gold
    val ac2 = K.Gold2
    val pad = 7.dp
    val gap = 6.dp
    val barH = 62.dp
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = D.S3).padding(top = D.S1, bottom = D.S2).height(barH)
            .drawBehind {
                // سایه‌ی نرم زیر نوار (شناور روی زمینه)
                liftShadow(barShape.createOutline(size, layoutDirection, this), 8.dp.toPx(), .55f)
            }
            .clip(barShape)
            .drawBehind {
                // شیشه‌ی مات: تیره و نیمه‌شفاف، کمی روشن‌تر بالا؛ رگه‌ی رنگ تم خیلی کم پایین
                drawRect(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.White, .07f).copy(alpha = .92f), lerp(K.BgMid, Color.Black, .5f).copy(alpha = .94f))))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, ac.copy(alpha = .05f)), startY = size.height * .5f))
                // خط نور نازک لبه‌ی بالا (شیشه)
                drawLine(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .28f), Color.White.copy(alpha = .28f), Color.Transparent)),
                    Offset(size.width * .08f, 1.dp.toPx()), Offset(size.width * .92f, 1.dp.toPx()), 1.dp.toPx(),
                )
            }
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = .22f), Color.White.copy(alpha = .06f), ac.copy(alpha = .28f))),
                barShape,
            )
            .padding(pad),
    ) {
        val n = KTab.entries.size
        val tabW = (maxWidth - gap * (n - 1)) / n
        // لنز شیشه‌ای زیر تب انتخاب‌شده (offset با جهت صفحه برمی‌گردد، مثل خود ردیف)
        Box(
            Modifier.offset(x = (tabW + gap) * idx).width(tabW).fillMaxHeight()
                .drawBehind {
                    // هاله‌ی نرم رنگ تم زیر لنز
                    drawRoundRect(
                        Brush.radialGradient(listOf(ac.copy(alpha = .22f), Color.Transparent), Offset(size.width / 2, size.height * .9f), size.width * .7f),
                        Offset(-size.width * .2f, 0f), Size(size.width * 1.4f, size.height * 1.2f),
                    )
                }
                .clip(lensShape)
                .drawBehind {
                    drawRect(Brush.verticalGradient(listOf(ac.copy(alpha = .11f), ac.copy(alpha = .04f), ac2.copy(alpha = .07f))))
                    // برق مورب ملایم بالای لنز
                    drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .10f), Color.Transparent), endY = size.height * .45f))
                    // خط نئونی کوتاه پایین لنز
                    val w = size.width * .34f
                    drawRoundRect(
                        Brush.horizontalGradient(listOf(ac, ac2), startX = (size.width - w) / 2, endX = (size.width + w) / 2),
                        Offset((size.width - w) / 2, size.height - 6.dp.toPx()), Size(w, 2.5.dp.toPx()), CornerRadius(1.25.dp.toPx()),
                    )
                }
                .border(1.dp, Brush.linearGradient(listOf(lerp(ac, Color.White, .45f).copy(alpha = .45f), ac.copy(alpha = .14f), ac2.copy(alpha = .35f))), lensShape),
        )
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            KTab.entries.forEachIndexed { i, t ->
                val sel = t == current
                val c by animateColorAsState(if (sel) lerp(ac, Color.White, .12f) else NavIdle, tween(260), label = "navC")
                val ids = listOf("nav_home", "nav_servers", "nav_sub", "nav_settings")
                val lift by animateFloatAsState(if (sel) 1f else 0f, spring(dampingRatio = .45f, stiffness = 380f), label = "lift")
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(lensShape)
                        .selectable(
                            selected = sel,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = androidx.compose.foundation.LocalIndication.current,
                            role = androidx.compose.ui.semantics.Role.Tab,
                        ) { onSelect(t) }
                        .guideTarget(ids[i])
                        .padding(bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Canvas(Modifier.size(22.dp).graphicsLayer {
                        translationY = -1.5.dp.toPx() * lift
                    }) {
                        // هاله‌ی نرم سبز پشت آیکون فعال (هرگز سطح پر)
                        if (lift > .01f) drawCircle(Brush.radialGradient(listOf(ac.copy(alpha = .28f * lift), ac.copy(alpha = .08f * lift), Color.Transparent)), size.minDimension * 1.05f)
                        navIcon(i, c)
                    }
                    Spacer(Modifier.height(3.dp))
                    T(t.title, size = 11.sp, color = if (sel) lerp(c, Color.White, .35f) else c, weight = if (sel) FontWeight.Black else FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

// ================================================================== صفحه‌ی اتصال

/**
 * گوشی کوتاه (فضای صفحه‌ی خانه کمتر از ۵۶۰dp): کارت‌ها و کاشی‌ها یک پله کوتاه‌تر و فاصله‌ها یک پله کمتر می‌شوند تا
 * صفحه‌ی خانه بدون اسکرول جا شود
 */
val LocalCompact = compositionLocalOf { false }

/** اندازه‌های بخش کشسان صفحه‌ی اتصال (نقشه و ردیف دکمه‌ها) */
data class HomeSizes(val map: Dp, val orb: Dp, val mode: Dp, val space: Dp)

/**
 * نقشه و دکمه‌ی اتصال فضای آزاد [free] را پر می‌کنند، بی جای خالی اضافه: دکمه ۷٪ (وقتی پهنا کم است ۱۰٪، تا حلقه‌ی دو
 * دکمه‌ی کناری به آن نچسبد) کوچک‌تر از چیدمان چهار دکمه‌ای پیشین، بالا و پایینش جای یکسان [space]، و هرچه بماند مال نقشه است تا سقف [MAP_MAX]؛ از آن بیشتر به
 * فاصله‌ها می‌رود.
 */
fun homeSizes(width: Dp, free: Dp): HomeSizes {
    val byH = (free * .63f - 70.dp) / 1.06f * .93f
    val byW = (width / 2 - 36.dp) / .698f * .9f
    val orb = minOf(byH, byW).coerceIn(104.dp, 220.dp)
    val space = (free * .045f).coerceIn(10.dp, 26.dp)
    val map = (free - orb - space * 2).coerceIn(80.dp, MAP_MAX)
    val mode = (orb * .3f).coerceIn(48.dp, 62.dp)
    return HomeSizes(map, orb, mode, ((free - map - orb) / 2).coerceAtLeast(0.dp))
}

private val MAP_MAX = 280.dp

/**
 * صفحه‌ی اتصال. هرگز اسکرول نمی‌خورد: کارت‌های پایین اندازه‌ی ثابت دارند و هرچه بماند بین نقشه و دکمه‌ی اتصال
 * تقسیم می‌شود ([homeSizes]). هشدار ربات جای جدا نمی‌گیرد و روی نقشه می‌آید.
 */
@Composable
fun HomeContent(ui: HomeUi, act: HomeActions, modifier: Modifier = Modifier) {
    val mc = ui.accent
    val on = ui.vstate == VState.ON
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxHeight < 560.dp
        val gap = if (compact) D.S1 else D.S2
        CompositionLocalProvider(LocalCompact provides compact) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(start = D.PagePad, end = D.PagePad, bottom = gap)) {
                    LocationChip(ui.locationIso, ui.locationIsExit)
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = D.PagePad)) {
                    val sz = homeSizes(maxWidth, maxHeight)
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        HomeMap(ui, act, sz.map, gap, mc, on)
                        Spacer(Modifier.height(sz.space))
                        ConnectRow(ui, act, sz, mc)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().padding(start = D.PagePad, end = D.PagePad, top = gap, bottom = gap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    // کارت سرور: وصل = سرور واقعی با «اتصال پایدار»؛ قطع = سرور انتخابی روی نقشه با «آماده»
                    val pick = ui.pins.firstOrNull { it.selected }
                    // کارت «سرور انتخابی»: کشور · پروتکل فعال؛ لمس = فهرست کشورهایی که همین پروتکل را دارند
                    if (on && ui.server != null) Box(Modifier.fillMaxWidth().guideTarget("server_card")) { ConnectedCard(ui.server, mc, act.openPicker) }
                    else if (ui.hasAccount && pick != null) Box(Modifier.fillMaxWidth().guideTarget("server_card")) { StripCard(
                        flagEmoji(pick.iso) ?: "🌐",
                        listOfNotNull(countryName(pick.iso) ?: pick.iso ?: "—", ui.cardProto?.let { if (ui.cardTunnel != null) protoLabel(it) else protoTitle(it) }).joinToString(" · "),
                        listOfNotNull(tr("سرور انتخابی"), ui.cardRoute).joinToString(" · "),
                        if (ui.vstate == VState.CONNECTING) "در حال اتصال" else "آماده", K.Gold, selected = false,
                        onClick = act.openPicker.takeIf { ui.cardProto != null && ui.vstate != VState.CONNECTING },
                        tunnel = ui.cardTunnel,
                    ) }
                    if (!ui.hasAccount) {
                        if (ui.loading) Spinner(28.dp) else GoldButton("تلاش دوباره", Modifier.fillMaxWidth(), onClick = act.retry)
                    } else {
                        ModeHint(ui.mode)
                    }
                    if (ui.hasAccount || ui.sub != null) StatsCard(ui, act.openSub)
                }
            }
        }
    }
}

/** نقشه داخل یک قاب گرد تیره با لبه‌ی شیشه‌ای؛ هشدار ربات روی آن */
@Composable
private fun HomeMap(ui: HomeUi, act: HomeActions, height: Dp, gap: Dp, mc: Color, on: Boolean) {
    Box(Modifier.fillMaxWidth().height(height)) {
        WorldMap(
            ui.countries, ui.pins, ui.userGeo, ui.userIso, on,
            Modifier.fillMaxSize()
                .drawBehind { liftShadow(RoundedCornerShape(D.RX).createOutline(size, layoutDirection, this), 6.dp.toPx(), .5f) }
                .clip(RoundedCornerShape(D.RX))
                .background(Brush.radialGradient(listOf(K.Gold.copy(alpha = .07f), Color.Transparent), radius = 900f))
                .background(lerp(K.BgMid, Color.Black, .45f).copy(alpha = .85f))
                .drawWithContent {
                    drawContent()
                    // شیشه‌ی روی نقشه: نور مورب کم‌رنگ و کلاهک براق بالا
                    drawRect(Brush.linearGradient(listOf(Color.White.copy(alpha = .07f), Color.Transparent, Color.Black.copy(alpha = .12f)), Offset.Zero, Offset(size.width * .5f, size.height)))
                    drawOval(Brush.verticalGradient(listOf(Color.White.copy(alpha = .14f), Color.Transparent), startY = 0f, endY = 34.dp.toPx()),
                        Offset(size.width * .05f, -30.dp.toPx()), Size(size.width * .9f, 64.dp.toPx()))
                }
                .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = .5f), Color.White.copy(alpha = .07f), Color.Black.copy(alpha = .3f), K.Gold.copy(alpha = .45f))), RoundedCornerShape(D.RX))
                .guideTarget("map"),
            accent = if (ui.vstate == VState.OFF) K.Gold else mc,
        )
        Column(Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(vertical = gap)) {
            AnimatedVisibility(visible = ui.alert != null) {
                ui.alert?.let { al -> RobotBanner(al, onAction = act.alertAction, onClose = act.dismissAlert) }
            }
        }
    }
}

/**
 * ردیف سه‌تایی قرینه: ضد فیلتر چپ، اتصال وسط، گیمینگ راست، مرکز هر سه روی یک خط. چپ و راست جای واقعی صفحه‌اند، پس ردیف
 * همیشه چپ‌به‌راست چیده می‌شود (فارسی و انگلیسی یکی)؛ محتوای هر دکمه جهت زبان خودش را دارد.
 */
@Composable
private fun ConnectRow(ui: HomeUi, act: HomeActions, sz: HomeSizes, mc: Color) {
    val dir = LocalLayoutDirection.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().height(sz.orb), verticalAlignment = Alignment.CenterVertically) {
            ModeSide(ui, act, KMode.FILTER, "mode_filter", sz.mode, dir)
            Box(Modifier.guideTarget("connect")) {
                CompositionLocalProvider(LocalLayoutDirection provides dir) {
                    OrbButton(ui, mc, enabled = ui.hasAccount && !ui.sheetOpen, diameter = sz.orb, onClick = act.toggle)
                }
            }
            ModeSide(ui, act, KMode.GAME, "mode_game", sz.mode, dir)
        }
    }
}

/** یک طرف ردیف اتصال: جای برابر در دو طرف، حتی وقتی حساب خوانده نشده و دکمه‌ای نیست (دکمه‌ی اتصال وسط می‌ماند) */
@Composable
private fun RowScope.ModeSide(ui: HomeUi, act: HomeActions, m: KMode, target: String, size: Dp, dir: LayoutDirection) {
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        if (ui.hasAccount) CompositionLocalProvider(LocalLayoutDirection provides dir) {
            ModeSlot(
                m, selected = ui.mode == m, enabled = ui.vstate != VState.CONNECTING || m == KMode.GAME, size = size, off = m in ui.modesOff,
                modifier = Modifier.guideTarget(target), onTap = act.tapMode, onLong = act.longMode,
            )
        }
    }
}

/** «موقعیت شما : ایران» بالای نقشه؛ وقتی وصل است «IP شما : آلمان» (کشور IP خروجی) */
@Composable
private fun LocationChip(iso: String?, on: Boolean) {
    val c = if (on) K.Green else K.Gold
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.goldGlass(shape, tint = c)
            .padding(horizontal = D.S3, vertical = D.S1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(c, 6.dp)
        Spacer(Modifier.width(7.dp))
        T(tr(if (on) "IP شما" else "موقعیت شما") + " : " + (countryName(iso) ?: iso ?: "—"), size = 11.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.width(7.dp))
        Dot(c.copy(alpha = .5f), 4.dp)
    }
}

/** کارت سرور وصل‌شده: پرچم، کشور و شهر، پروتکل و «اتصال پایدار» */
@Composable
private fun ConnectedCard(s: ServerChipUi, c: Color, onClick: () -> Unit) {
    StripCard(s.flag, s.country + " · " + if (s.tunnel != null) protoLabel(s.proto) else protoTitle(s.proto), s.city ?: tr("سرور انتخابی"), "اتصال پایدار", c, selected = true, onClick = onClick, tunnel = s.tunnel)
}

/** کارت باریک سرور زیر دکمه‌ی اتصال: پرچم گرد، کشور، یک خط توضیح و یک برچسب وضعیت با نقطه‌ی نورانی */
@Composable
private fun StripCard(flag: String, country: String, sub: String, pill: String, c: Color, selected: Boolean, onClick: (() -> Unit)? = null, tunnel: Boolean? = null) {
    val shape = RoundedCornerShape(D.RL)
    Row(
        Modifier.fillMaxWidth().height(if (LocalCompact.current) D.HomeRowS else D.HomeRow + 4.dp).goldGlass(shape, selected = selected, tint = c)
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = tr("انتخاب سرور"), onClick = onClick) else Modifier)
            .padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(Color.Black.copy(alpha = .4f)).border(1.5.dp, Color.White.copy(alpha = .45f), CircleShape),
            contentAlignment = Alignment.Center,
        ) { T(flag, size = 19.sp, weight = FontWeight.Normal) }
        Spacer(Modifier.width(D.S2 + 2.dp))
        Column(Modifier.weight(1f)) {
            T(country, size = 14.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true)
            // راه کانفیگ با همان برچسب رنگی فهرست ضد فیلتر («مستقیم» / «تانل»)، کنار شهر یا نوع لینک
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (tunnel != null) { SideTag(if (tunnel) "تانل" else "مستقیم", if (tunnel) K.Gold2 else K.Gold); Spacer(Modifier.width(6.dp)) }
                AutoText(sub, size = 11.sp, color = K.Sub, weight = FontWeight.Bold)
            }
        }
        val sh = RoundedCornerShape(50)
        Row(
            Modifier.clip(sh).background(Color.Black.copy(alpha = .35f)).border(1.dp, c.copy(alpha = .6f), sh).padding(horizontal = D.S3, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(c, 6.dp)
            Spacer(Modifier.width(6.dp))
            T(pill, size = 11.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 1)
        }
        if (onClick != null) {
            Spacer(Modifier.width(D.S2))
            Canvas(Modifier.size(10.dp)) {
                val w = size.width
                val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                val x0 = if (rtl) w * .7f else w * .3f
                val x1 = if (rtl) w * .3f else w * .7f
                drawLine(K.Sub, Offset(x0, w * .1f), Offset(x1, w * .5f), w * .16f, StrokeCap.Round)
                drawLine(K.Sub, Offset(x1, w * .5f), Offset(x0, w * .9f), w * .16f, StrokeCap.Round)
            }
        }
    }
}

/** تیک انتخاب (دایره به رنگ «وصل» تم) */
@Composable
fun CheckMark(on: Boolean, size: Dp = 22.dp, color: Color = K.Green) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (on) color else Color.Transparent)
            .border(1.5.dp, if (on) color else K.Sub.copy(alpha = .4f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Canvas(Modifier.size(size * .55f)) {
            val w = this.size.width
            drawLine(K.Ink, Offset(w * .12f, w * .52f), Offset(w * .40f, w * .80f), w * .16f, StrokeCap.Round)
            drawLine(K.Ink, Offset(w * .40f, w * .80f), Offset(w * .90f, w * .22f), w * .16f, StrokeCap.Round)
        }
    }
}
