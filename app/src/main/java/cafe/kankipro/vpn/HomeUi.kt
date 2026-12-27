package cafe.kankipro.vpn

import kotlin.math.sin
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// صفحه‌ی اتصال (خانه) با طراحی طلایی. فقط ظاهر است؛ داده‌ها از AppState در Screens.kt می‌آیند.

/** سروری که الان به آن وصل است (کارت زیر دکمه‌ی اتصال): پرچم، اسم کانفیگ، شهر، پروتکل و راهش */
data class ServerChipUi(
    val flag: String, val country: String, val city: String?, val proto: String, val tunnel: Boolean? = null,
    /** نشانه‌ی کوتاه لینک Xray («Reality»، «CDN»، [XrayCfg.routeLabel]) */
    val route: String? = null,
)

/**
 * عددهای زنده‌ی اتصال که هر ثانیه عوض می‌شوند (پینگ و چند پینگ آخر، سرعت به بایت بر ثانیه، زمان اتصال)؛ null: هنوز هیچ سنجش واقعی نرسیده.
 * تابع‌اند نه مقدار: فقط خانه‌ای که عدد را نشان می‌دهد آن را می‌خواند و دوباره چیده می‌شود، نه کل صفحه.
 */
@Stable
class LiveUi(
    val ping: () -> Long? = { null },
    val pingHist: () -> List<Long> = { emptyList() },
    val rx: () -> Long? = { null },
    val tx: () -> Long? = { null },
    val elapsedSec: () -> Long? = { null },
)

/** همه‌ی چیزهایی که صفحه‌ی اتصال نشان می‌دهد */
data class HomeUi(
    val vstate: VState,
    val hasAccount: Boolean,
    val loading: Boolean,
    val mode: KMode,
    val live: LiveUi,
    val alert: RobotAlert?,
    val countries: List<Country>?,
    val pins: List<MapPin>,
    val userGeo: Geo?,
    val userIso: String?,
    /** کشور IP خروجی تونل (چیپ گوشه‌ی نقشه)؛ null وقتی وصل نیست، و همان‌جا کشور خود کاربر ([userIso]) گفته می‌شود */
    val exitIso: String? = null,
    /** یک پنل (گیمینگ/برنامه‌ها) باز است؛ دکمه‌ی اصلی کاری نمی‌کند */
    val sheetOpen: Boolean,
    /** حالت‌هایی که پلن این اشتراک ندارد (کم‌رنگ؛ لمسشان فقط پیام می‌دهد) */
    val modesOff: Set<KMode> = emptySet(),
    /** سرور تونل زنده، تا پایان قطع شدنش (null وقتی قطع است یا هنوز وصل نشده) */
    val server: ServerChipUi? = null,
    /** حالت خودکار هنوز دارد بین سرورها می‌گردد: کارت هیچ سروری را اسم نمی‌برد تا یکی انتخاب شود */
    val searching: Boolean = false,
    /** پروتکل سرور انتخابی پیش از اتصال (Sweden · Xray) */
    val cardProto: String? = null,
    /** اسم سرور انتخابی پیش از اتصال («سوئد 2»)؛ null: فقط کشورش */
    val cardName: String? = null,
    /** شهر و نشانه‌ی کوتاه لینک سرور انتخابی، همان دو چیزی که بعد از اتصال هم گفته می‌شود ([ServerChipUi]) */
    val cardCity: String? = null,
    val cardRoute: String? = null,
    /** راه سرور انتخابی: true تانل، false مستقیم (برچسب رنگی، مثل فهرست ضد فیلتر) */
    val cardTunnel: Boolean? = null,
) {
    /** وسط وصل یا قطع: حالت و سرور عوض نمی‌شوند */
    val busy: Boolean get() = vstate == VState.CONNECTING || vstate == VState.DISCONNECTING
}

/** کارهایی که از صفحه‌ی اتصال انجام می‌شود */
class HomeActions(
    val toggle: () -> Unit = {},
    val tapMode: (KMode) -> Unit = {},
    val longMode: (KMode) -> Unit = {},
    val alertAction: (String) -> Unit = {},
    val dismissAlert: () -> Unit = {},
    val retry: () -> Unit = {},
    /** کارت «سرور انتخابی»: فهرست کشورهایی که همین پروتکل را دارند */
    val openPicker: () -> Unit = {},
)

// ================================================================== صفحه‌ی اتصال

/**
 * گوشی کوتاه (فضای صفحه‌ی خانه کمتر از ۵۶۰dp): کارت‌ها و کاشی‌ها یک پله کوتاه‌تر و فاصله‌ها یک پله کمتر می‌شوند تا
 * صفحه‌ی خانه بدون اسکرول جا شود
 */
val LocalCompact = compositionLocalOf { false }

/** اندازه‌های بخش کشسان صفحه‌ی اتصال (نقشه و ردیف دکمه‌ها) */
data class HomeSizes(val map: Dp, val orb: Dp, val mode: Dp, val space: Dp)

/**
 * نقشه و دکمه‌ی اتصال فضای آزاد [free] را پر می‌کنند، بی جای خالی اضافه: بالا و پایین دکمه جای یکسان [HomeSizes.space]، و هرچه بماند مال
 * نقشه است تا سقف [MAP_MAX]؛ از آن بیشتر به فاصله‌ها می‌رود. [width] پهنای ردیف سه دکمه است: دکمه‌ی اتصال تا جایی بزرگ می‌شود که دو طرفش،
 * بیرون از بیرونی‌ترین حلقه‌اش ([orbReach]) و فاصله‌ی [RING_GAP]، جای یک حالت و اسمش ([MODE_SIDE]) بماند.
 */
fun homeSizes(width: Dp, free: Dp): HomeSizes {
    val byH = (free * .63f - 70.dp) / 1.06f * .93f
    val byW = (width / 2 - RING_GAP - MODE_SIDE) / (RING_REACH / 2)
    val orb = minOf(byH, byW).coerceIn(104.dp, 206.dp)
    val space = (free * .045f).coerceIn(10.dp, 26.dp)
    val map = (free - orb - space * 2).coerceIn(80.dp, MAP_MAX)
    val mode = (orb * .3f).coerceIn(48.dp, 56.dp)
    return HomeSizes(map, orb, mode, ((free - map - orb) / 2).coerceAtLeast(0.dp))
}

private val MAP_MAX = 312.dp

/** فاصله‌ی خالی بین بیرونی‌ترین حلقه‌ی دکمه‌ی اتصال و دو حالت کنارش، در همه‌ی حالت‌ها و پهناها */
internal val RING_GAP = 18.dp

/** کمترین پهنای یک حالت: دایره‌اش با درخشش دورش، و اسمش با فلش */
private val MODE_SIDE = 68.dp

/** حاشیه‌ی ردیف سه دکمه تا لبه‌ی صفحه؛ کمتر از بقیه‌ی صفحه، تا دو حالت از دکمه‌ی اتصال دورتر بنشینند */
private val ROW_PAD = D.S2

/**
 * صفحه‌ی اتصال. هرگز اسکرول نمی‌خورد: کارت‌های پایین اندازه‌ی ثابت دارند و هرچه بماند بین نقشه و دکمه‌ی اتصال
 * تقسیم می‌شود ([homeSizes]). چیپ موقعیت و هشدار ربات جای جدا نمی‌گیرند و روی نقشه‌اند.
 *
 * همه‌ی بخش‌ها وضعیت را فقط از یک جا می‌گیرند ([rememberUiConn])، با داده‌ی همان وضعیت ([rememberShown])؛ هیچ بخشی خودش [VState] را نمی‌خواند.
 */
@Composable
fun HomeContent(real: HomeUi, act: HomeActions, modifier: Modifier = Modifier) {
    val conn = rememberUiConn(real.vstate)
    val ui = rememberShown(real, conn)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxHeight < 560.dp
        val gap = if (compact) D.S2 else D.S3
        CompositionLocalProvider(LocalCompact provides compact) {
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val sz = homeSizes(maxWidth - ROW_PAD * 2, maxHeight)
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        HomeMap(ui, act, conn, sz.map)
                        Spacer(Modifier.height(sz.space))
                        ConnectRow(ui, conn, act, sz)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().padding(start = D.PagePad, end = D.PagePad, top = gap, bottom = gap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    ServerStrip(ui, conn, act.openPicker)
                    // حساب هنوز خوانده نشده: چرخنده یا «تلاش دوباره»، وگرنه پینگ و سرعت؛ هر سه در یک قاب، تا چیزی از خانه جابه‌جا نشود
                    Swap(if (ui.hasAccount) null else ui.loading, Modifier.fillMaxWidth(), "account") { loading ->
                        Box(Modifier.fillMaxWidth().height(if (compact) D.StatRowS else D.StatRow), contentAlignment = Alignment.Center) {
                            when (loading) {
                                null -> StatsCard(ui.live, conn)
                                true -> Spinner(28.dp)
                                false -> GoldButton("تلاش دوباره", Modifier.fillMaxWidth(), onClick = act.retry)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** نقشه از لبه تا لبه‌ی صفحه، بی قاب: لبه‌های خشکی در زمینه محو می‌شوند. چیپ موقعیت در گوشه‌ی شروع آن است و وسطش آزاد؛ هشدار ربات زیر چیپ می‌آید */
@Composable
private fun HomeMap(ui: HomeUi, act: HomeActions, conn: UiConnState, height: Dp) {
    // بلندی هشدار (بازشده، حتی وسط ظاهر شدنش): پرچم و برچسب‌ها زیر آن قاب می‌شوند، نه پشتش
    var banner by remember { mutableIntStateOf(0) }
    val chipZone = D.S1 + CHIP_H + D.S1
    val covered = if (ui.alert == null) 0.dp else chipZone + with(LocalDensity.current) { banner.toDp() } + D.S2
    BoxWithConstraints(Modifier.fillMaxWidth().height(height)) {
        val chip = minOf(CHIP_MAX, maxWidth * .56f)
        WorldMap(
            ui.countries, ui.pins, ui.userGeo, ui.userIso, conn.route, Modifier.fillMaxSize().guideTarget("map"),
            topInset = covered, corner = DpSize(D.PagePad + chip + D.S1, chipZone),
        )
        // کارت کامل از بالا سر می‌خورد و با محو شدن می‌آید و می‌رود؛ هیچ‌وقت از وسط بریده نمی‌شود، پس خط اولش همیشه خواناست
        AnimatedContent(
            ui.alert, Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(start = D.PagePad, end = D.PagePad, top = chipZone),
            transitionSpec = { bannerSwap() }, contentAlignment = Alignment.TopCenter, contentKey = { it?.id }, label = "banner",
        ) { al ->
            if (al != null) RobotBanner(al, Modifier.onSizeChanged { banner = it.height }, onAction = act.alertAction, onClose = act.dismissAlert)
            else Spacer(Modifier.fillMaxWidth())
        }
        LocationChip(ui.exitIso ?: ui.userIso, ui.exitIso != null, conn.live, Modifier.align(Alignment.TopStart).padding(horizontal = D.PagePad, vertical = D.S1).widthIn(CHIP_MIN, chip))
    }
}

/** اول قبلی می‌رود، بعد تازه می‌آید. کارت وقتی پیداست که از روی چیپ موقعیت رد شده، پس نوشته‌ها روی هم نمی‌افتند */
private fun bannerSwap(): ContentTransform = ContentTransform(
    slideInVertically(tween(280, BANNER_OUT_MS, LinearOutSlowInEasing)) { -it } + fadeIn(tween(200, BANNER_OUT_MS + 80, LinearOutSlowInEasing)),
    slideOutVertically(tween(BANNER_OUT_MS + 80, easing = FastOutLinearInEasing)) { -it } + fadeOut(tween(BANNER_OUT_MS, easing = LinearEasing)),
    sizeTransform = SizeTransform(clip = false),
)

private const val BANNER_OUT_MS = 120

/**
 * ردیف سه‌تایی قرینه، مرکز هر سه روی یک خط: اول ضد فیلتر (حالت پیش‌فرض)، وسط اتصال، آخر گیمینگ. فارسی: ضد فیلتر راست و گیمینگ
 * چپ؛ انگلیسی آینه‌ی آن.
 */
@Composable
private fun ConnectRow(ui: HomeUi, conn: UiConnState, act: HomeActions, sz: HomeSizes) {
    Row(Modifier.fillMaxWidth().padding(horizontal = ROW_PAD).height(sz.orb), verticalAlignment = Alignment.CenterVertically) {
        ModeSide(ui, conn, act, KMode.FILTER, "mode_filter", sz, Modifier.padding(end = orbReach(sz.orb) + RING_GAP))
        Box(Modifier.guideTarget("connect")) {
            OrbButton(ui, enabled = ui.hasAccount && !ui.sheetOpen, diameter = sz.orb, conn = conn, onClick = act.toggle)
        }
        ModeSide(ui, conn, act, KMode.GAME, "mode_game", sz, Modifier.padding(start = orbReach(sz.orb) + RING_GAP))
    }
}

/**
 * یک طرف ردیف اتصال: جای برابر در دو طرف، حتی وقتی حساب خوانده نشده و دکمه‌ای نیست (دکمه‌ی اتصال وسط می‌ماند). [clear]: حریم حلقه‌های دکمه‌ی
 * اتصال؛ حالت و اسمش وسط جای باقی‌مانده می‌نشینند و هیچ‌وقت واردش نمی‌شوند.
 */
@Composable
private fun RowScope.ModeSide(ui: HomeUi, conn: UiConnState, act: HomeActions, m: KMode, target: String, sz: HomeSizes, clear: Modifier) {
    Box(Modifier.weight(1f).then(clear), contentAlignment = Alignment.Center) {
        Appear(ui.hasAccount) {
            ModeSlot(
                m, ui.mode == m, enabled = !ui.busy && !conn.busy, size = sz.mode, off = m in ui.modesOff, guide = target, onTap = act.tapMode, onLong = act.longMode,
                live = conn.live, connecting = conn == UiConnState.Connecting,
            )
        }
    }
}

/** چیپ موقعیت: بلندی، کمترین پهنا (با عوض شدن نوشته‌اش کمتر تکان بخورد) و بیشترین پهنا؛ نقشه گوشه‌ی زیرش را خالی می‌گذارد */
internal val CHIP_H = 30.dp
private val CHIP_MIN = 112.dp
private val CHIP_MAX = 200.dp

/**
 * چیپ شیشه‌ای گوشه‌ی بالای نقشه، زیر لوگو: «موقعیت شما ایران» با نشان سنجاق، و وقتی وصل است «IP شما آلمان» (کشور IP خروجی، [exit]) با سپری که آرام
 * می‌تپد. همیشه به رنگ تم است و با زنده شدن تونل ([live]) روشن‌تر می‌شود. نوشته و نشان با محو شدن هم‌زمان عوض می‌شوند، پس هیچ لحظه‌ای خالی نیست؛
 * پهنایش با نوشته‌ی تازه نرم باز و بسته می‌شود.
 */
@Composable
private fun LocationChip(iso: String?, exit: Boolean, live: Boolean, modifier: Modifier) {
    val clock = if (live) motionTime() else null
    val lit = animateFloatAsState(if (live) 1f else 0f, lights(live), label = "ipLit")
    val shape = RoundedCornerShape(50)
    val glow = K.Gold
    val face = lerp(lerp(K.BgMid, K.Frost, .13f), K.Gold, .10f * lit.value)
    Row(
        modifier.testTag("chip").height(CHIP_H)
            .drawBehind {
                val spread = 3.dp.toPx()
                val round = CornerRadius(size.height / 2 + spread)
                if (lit.value > 0f) drawRoundRect(glow.copy(alpha = .13f * lit.value), Offset(-spread, -spread), Size(size.width + spread * 2, size.height + spread * 2), round)
            }
            .clip(shape).background(face.copy(alpha = .90f)).border(1.dp, K.Gold.copy(alpha = .25f + .40f * lit.value), shape).capsuleSize()
            .padding(start = 9.dp, end = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = K.GoldLight
        Canvas(Modifier.size(15.dp)) {
            val beat = clock?.let { .72f + .28f * sin(it.value * 2.4f) } ?: 1f
            if (lit.value < 1f) placeIcon(ink.copy(alpha = 1f - lit.value))
            if (lit.value > 0f) {
                drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = .40f * lit.value * beat), Color.Transparent), center, size.width), size.width)
                shieldIcon(ink.copy(alpha = lit.value * (.55f + .45f * beat)))
            }
        }
        Spacer(Modifier.width(6.dp))
        AnimatedContent(exit to iso, transitionSpec = { stateSwap() }, contentAlignment = startEdge(), label = "ip") { (out, cc) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(tr(if (out) "IP شما" else "موقعیت شما"), size = 11.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1)
                Spacer(Modifier.width(5.dp))
                T(countryName(cc) ?: cc ?: tr("نامشخص"), size = 11.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 1, fit = true)
            }
        }
    }
}

/** سنجاق جای کاربر، خطی */
private fun DrawScope.placeIcon(c: Color) {
    iconPath("M12 21.4c4.6-4.5 7-8 7-11.4a7 7 0 1 0-14 0c0 3.4 2.4 6.9 7 11.4z", c, 2.1f)
    iconPath("M12 7.4a2.6 2.6 0 1 0 0 5.2a2.6 2.6 0 1 0 0-5.2z", c, 2.1f)
}

/** سپر با تیک، خطی */
private fun DrawScope.shieldIcon(c: Color) {
    iconPath("M12 2.6l7.6 2.8v5.7c0 4.7-3.1 8.2-7.6 10.3c-4.5-2.1-7.6-5.6-7.6-10.3V5.4z", c, 2.1f)
    iconPath("M8.5 11.9l2.5 2.5l4.6-4.9", c, 2.1f)
}

/** نقطه‌ی وضعیت با هاله‌ی نرم؛ [beat] شدت نورش است و فقط هنگام کشیدن خوانده می‌شود */
@Composable
internal fun LiveDot(color: Color, d: Dp = 6.dp, beat: () -> Float = { 1f }) {
    Canvas(Modifier.size(d)) {
        val r = size.minDimension / 2
        val a = beat()
        drawCircle(color.copy(alpha = color.alpha * .20f * a), r * 2.1f)
        drawCircle(color.copy(alpha = color.alpha * a), r)
    }
}

/** زمان نرم عوض شدن رنگ و نوشته‌های خانه با وضعیت اتصال */
internal const val STATE_MS = 240
internal fun <T> stateTween() = tween<T>(STATE_MS, easing = LinearOutSlowInEasing)

/**
 * کارت سرور زیر دکمه‌ی اتصال: سرور تونل زنده، وگرنه سرور انتخابی؛ برچسب وضعیتش همیشه همان وضعیت دکمه است ([UiConnState]). تا سروری نیست جایش
 * خالی می‌ماند و بقیه‌ی خانه سر جایش است.
 */
@Composable
private fun ServerStrip(ui: HomeUi, conn: UiConnState, onPick: () -> Unit) {
    val now = stripText(ui)
    val card = rememberLast(now)
    Box(Modifier.fillMaxWidth().height(if (LocalCompact.current) D.HomeRowS else D.HomeRow).guideTarget("server_card")) {
        Appear(now != null) { card?.let { StripCard(it, conn, onPick.takeIf { now != null && ui.cardProto != null && !ui.busy && !conn.busy }) } }
    }
}

/** نوشته‌های کارت سرور؛ [tunnel]: برچسب «مستقیم» / «تانل»، null یعنی بی برچسب */
private data class StripText(val flag: String, val title: String, val sub: String, val tunnel: Boolean?)

/**
 * وصل: سرور همان اتصال؛ قطع: سرور انتخابی. زیرعنوان در هر دو یک شکل کوتاه دارد: «شهر · نشانه‌ی لینک» («استکهلم · Reality»)، و در گیمینگ با نشان
 * حالت در اولش («گیمینگ · استانبول»). سروری که نه شهرش معلوم است و نه نشانه‌ای دارد، اسم حالت را می‌گیرد. تا حالت خودکار انتخاب نکرده،
 * هیچ سروری اسم برده نمی‌شود ([HomeUi.searching]).
 */
private fun stripText(ui: HomeUi): StripText? {
    fun line(vararg parts: String?) = (listOf(tr("گیمینگ").takeIf { ui.mode == KMode.GAME }) + parts).filterNotNull().joinToString(" · ").ifEmpty { tr(ui.mode.title) }
    ui.server?.let { return StripText(it.flag, it.country + " · " + protoLabel(it.proto), line(it.city, it.route), it.tunnel) }
    if (!ui.hasAccount) return null
    if (ui.searching) return StripText("🌐", tr("یافتن سریع‌ترین سرور…"), tr(ui.mode.title), null)
    val pick = ui.pins.firstOrNull { it.selected } ?: return null
    return StripText(
        flagEmoji(pick.iso) ?: "🌐",
        listOfNotNull(ui.cardName ?: countryName(pick.iso) ?: pick.iso ?: "—", ui.cardProto?.let { protoLabel(it) }).joinToString(" · "),
        line(ui.cardCity, ui.cardRoute), ui.cardTunnel,
    )
}

/**
 * کارت باریک: پرچم گرد، اسم کانفیگ، یک خط توضیح، برچسب وضعیت و فلش. جای فلش همیشه هست و وقتی لمس کاری نمی‌کند (وسط وصل یا قطع) فقط کم‌رنگ
 * می‌شود، پس هیچ نوشته‌ای جابه‌جا نمی‌شود. وضعیت همیشه به رنگ خود تم است: خاموش ملایم، در حال گذر رنگ دوم، وصل روشن، و هیچ‌وقت خالی نیست.
 */
@Composable
private fun StripCard(text: StripText, conn: UiConnState, onClick: (() -> Unit)?) {
    val shape = RoundedCornerShape(D.RL)
    val state by animateColorAsState(if (conn.live) K.Gold else if (conn.busy) K.GoldLight else lerp(K.Sub, K.Gold, .55f), tween(STATE_MS), label = "linkDot")
    val lit by animateFloatAsState(if (conn.live) 1f else 0f, conn.lights(), label = "linkLit")
    val arrow by animateFloatAsState(if (onClick != null) 1f else .25f, tween(STATE_MS), label = "arrow")
    Row(
        Modifier.fillMaxSize().softGlass(shape, lit)
            .then(if (onClick != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = tr("انتخاب سرور"), onClick = onClick) else Modifier)
            .padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Swap(text.flag, label = "stripFlag") { FlagBadge(it, 30.dp, K.Frost.copy(alpha = .30f)) }
        Spacer(Modifier.width(D.S2 + 2.dp))
        Column(Modifier.weight(1f)) {
            Swap(text.title, Modifier.fillMaxWidth(), "stripTitle") { T(it, size = 13.5.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true) }
            // راه کانفیگ با همان برچسب رنگی فهرست‌ها («مستقیم» / «تانل»)، کنار شهر و نشانه‌ی لینک؛ با قلم بزرگ گوشی کمی کوچک می‌شود و فقط جمله‌ی خیلی بلند «…» می‌گیرد
            Swap(text.tunnel to text.sub, Modifier.fillMaxWidth(), "stripSub") { (tunnel, sub) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (tunnel != null) { SideTag(tunnel); Spacer(Modifier.width(6.dp)) }
                    AutoText(sub, size = 11.sp, color = K.Sub, weight = FontWeight.Bold, maxLines = 1, fit = true)
                }
            }
        }
        Spacer(Modifier.width(D.S3))
        Row(
            Modifier.testTag("pill").clip(RoundedCornerShape(50)).background(state.copy(alpha = .12f)).border(1.dp, state.copy(alpha = .26f), RoundedCornerShape(50)).capsuleSize().padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiveDot(state)
            Spacer(Modifier.width(6.dp))
            AnimatedContent(conn, transitionSpec = { stateSwap() }, contentAlignment = startEdge(), label = "linkPill") { l ->
                T(l.pill, size = 11.sp, color = if (l == UiConnState.Disconnected) lerp(K.Sub, K.Frost, .5f) else K.Text, weight = FontWeight.Bold, maxLines = 1)
            }
        }
        Spacer(Modifier.width(D.S2))
        Box(Modifier.graphicsLayer { alpha = arrow }) { Chevron(size = 10.dp) }
    }
}

/**
 * نوشته‌ی یک وضعیت جایش را به نوشته‌ی بعدی می‌دهد: اول قبلی کامل محو می‌شود، بعد تازه می‌آید، پس دو نوشته هیچ‌وقت روی هم نیستند. اندازه‌ی کپسول
 * دورش را [capsuleSize] نرم عوض می‌کند.
 */
internal fun stateSwap(): ContentTransform = ContentTransform(fadeIn(tween(WORDS_IN_MS, WORDS_OUT_MS)), fadeOut(tween(WORDS_OUT_MS)), sizeTransform = null)

private const val WORDS_OUT_MS = 80
private const val WORDS_IN_MS = 140

/**
 * لبه‌ی شروع نوشته، برای [AnimatedContent]: آن جای محتوا را همیشه چپ‌به‌راست حساب می‌کند و با CenterStart نوشته‌ی قبلی، وقتی پهنای بعدی فرق دارد، در فارسی
 * یک‌باره به چپ می‌پرد.
 */
@Composable
private fun startEdge(): Alignment = if (LocalLayoutDirection.current == LayoutDirection.Rtl) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft

private fun Modifier.capsuleSize(): Modifier = animateContentSize(tween(260, easing = FastOutSlowInEasing))

/** تیک انتخاب (دایره به رنگ تم) */
@Composable
fun CheckMark(on: Boolean, size: Dp = 22.dp, color: Color = K.Gold) {
    val lit by animateFloatAsState(if (on) 1f else 0f, tween(160), label = "check")
    val ink = K.OnPrimary
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        drawCircle(color, r, alpha = lit)
        drawCircle(lerp(K.Sub.copy(alpha = .4f), color, lit), r - .75.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        val w = r * 1.1f
        val at = Offset(center.x - w / 2, center.y - w / 2)
        drawLine(ink, at + Offset(w * .12f, w * .52f), at + Offset(w * .40f, w * .80f), w * .16f, StrokeCap.Round, alpha = lit)
        drawLine(ink, at + Offset(w * .40f, w * .80f), at + Offset(w * .90f, w * .22f), w * .16f, StrokeCap.Round, alpha = lit)
    }
}
