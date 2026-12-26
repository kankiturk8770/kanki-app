package cafe.kankipro.vpn

import kotlin.math.sin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutLinearInEasing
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// صفحه‌ی اتصال (خانه) با طراحی طلایی. فقط ظاهر است؛ داده‌ها از AppState در Screens.kt می‌آیند.

/** اطلاعات خلاصه‌ی اشتراک برای چیپ بالای صفحه‌ی خانه (فقط عدد)؛ usedFrac: سهم مصرف‌شده از حجم (null = نامحدود) */
data class SubUi(val gbLeft: String, val daysLeft: String, val status: String, val usedFrac: Float? = null) {
    /** حجم نامحدود (نه حجمی که پنل نگفته) */
    val unlimited: Boolean get() = gbLeft == "∞"

    /** یک خط کوتاه: «1959.2 گیگ · 23 روز»، «نامحدود · 23 روز»؛ جزئیات در «اشتراک من» */
    fun quotaLine(en: Boolean = LangState.lang == "en"): String {
        val gb = if (unlimited) (if (en) "Unlimited" else "نامحدود") else latinDigits(gbLeft) + if (en) " GB" else " گیگ"
        val days = if (daysLeft == "∞") null else latinDigits(daysLeft) + if (en) " days" else " روز"
        return listOfNotNull(gb, days).joinToString(" · ")
    }
}

/** خط بین شما و سرور روی نقشه: نیست، در حال وصل شدن (خط‌چین محو)، زنده (نور در حال حرکت) */
enum class RouteMode { NONE, PENDING, LIVE }

/** هر چیز صفحه‌ی خانه که از وضعیت اتصال می‌آید، یک‌جا از خود [VState]: برچسب کارت سرور، خط نقشه و زنده بودن پینگ و سرعت */
enum class LinkView(val pill: String, val route: RouteMode, val live: Boolean) {
    READY("آماده", RouteMode.NONE, false),
    CONNECTING("در حال اتصال", RouteMode.PENDING, false),
    CONNECTED("اتصال پایدار", RouteMode.LIVE, true),
    CLOSING("در حال قطع", RouteMode.NONE, false);

    companion object {
        fun of(s: VState): LinkView = when (s) {
            VState.OFF -> READY
            VState.CONNECTING -> CONNECTING
            VState.ON -> CONNECTED
            VState.DISCONNECTING -> CLOSING
        }
    }
}

/** سروری که الان به آن وصل است (کارت زیر دکمه‌ی اتصال) */
data class ServerChipUi(val flag: String, val country: String, val city: String?, val proto: String, val tunnel: Boolean? = null)

/**
 * عددهای زنده‌ی اتصال که هر ثانیه عوض می‌شوند (پینگ و چند پینگ آخر، سرعت به بایت بر ثانیه، زمان اتصال). تابع‌اند نه مقدار: فقط خانه‌ای که عدد
 * را نشان می‌دهد آن را می‌خواند و دوباره چیده می‌شود، نه کل صفحه.
 */
@Stable
class LiveUi(
    val ping: () -> Long? = { null },
    val pingHist: () -> List<Long> = { emptyList() },
    val rx: () -> Long = { 0L },
    val tx: () -> Long = { 0L },
    val elapsedSec: () -> Long? = { null },
)

/** همه‌ی چیزهایی که صفحه‌ی اتصال نشان می‌دهد */
data class HomeUi(
    val vstate: VState,
    val hasAccount: Boolean,
    val loading: Boolean,
    val mode: KMode,
    val live: LiveUi,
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
    /** سرور تونل زنده، تا پایان قطع شدنش (null وقتی قطع است یا هنوز وصل نشده) */
    val server: ServerChipUi? = null,
    /** پروتکل فعال برای کارت «سرور انتخابی» (Sweden · Xray) */
    val cardProto: String? = null,
    /** اسم سرور انتخابی پیش از اتصال («سوئد 2»)؛ null: فقط کشورش */
    val cardName: String? = null,
    /** نوع لینک Xray سرور انتخابی پیش از اتصال («VLESS») */
    val cardRoute: String? = null,
    /** راه سرور انتخابی: true تانل، false مستقیم (برچسب رنگی، مثل فهرست ضد فیلتر) */
    val cardTunnel: Boolean? = null,
    /** پیام کوتاهی ([GlassToast]) همین حالا سر جای هشدار ربات است؛ هشدار تا رفتنش کنار می‌رود */
    val noted: Boolean = false,
) {
    /** وسط وصل یا قطع: حالت و سرور عوض نمی‌شوند */
    val busy: Boolean get() = vstate == VState.CONNECTING || vstate == VState.DISCONNECTING

    val link: LinkView get() = LinkView.of(vstate)
}

/** کارهایی که از صفحه‌ی اتصال انجام می‌شود */
class HomeActions(
    val toggle: () -> Unit = {},
    val tapMode: (KMode) -> Unit = {},
    val longMode: (KMode) -> Unit = {},
    /** چیپ حجم و روز: تب «اشتراک من» */
    val openSub: () -> Unit = {},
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

private val MAP_MAX = 280.dp

/** فاصله‌ی خالی بین بیرونی‌ترین حلقه‌ی دکمه‌ی اتصال و دو حالت کنارش، در همه‌ی حالت‌ها و پهناها */
internal val RING_GAP = 18.dp

/** کمترین پهنای یک حالت: دایره‌اش با درخشش دورش، و اسمش با فلش */
private val MODE_SIDE = 68.dp

/** حاشیه‌ی ردیف سه دکمه تا لبه‌ی صفحه؛ کمتر از بقیه‌ی صفحه، تا دو حالت از دکمه‌ی اتصال دورتر بنشینند */
private val ROW_PAD = D.S2

/**
 * صفحه‌ی اتصال. هرگز اسکرول نمی‌خورد: کارت‌های پایین اندازه‌ی ثابت دارند و هرچه بماند بین نقشه و دکمه‌ی اتصال
 * تقسیم می‌شود ([homeSizes]). هشدار ربات جای جدا نمی‌گیرد و روی نقشه می‌آید.
 */
@Composable
fun HomeContent(ui: HomeUi, act: HomeActions, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxHeight < 560.dp
        val gap = if (compact) D.S2 else D.S3
        CompositionLocalProvider(LocalCompact provides compact) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = D.PagePad, end = D.PagePad, bottom = D.S1),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    LocationChip(ui.locationIso, ui.locationIsExit, Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(D.S2))
                    val sub = rememberLast(ui.sub)
                    Appear(ui.sub != null) { sub?.let { QuotaChip(it, act.openSub) } }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val sz = homeSizes(maxWidth - ROW_PAD * 2, maxHeight)
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        HomeMap(ui, act, sz.map)
                        Spacer(Modifier.height(sz.space))
                        ConnectRow(ui, act, sz)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().padding(start = D.PagePad, end = D.PagePad, top = gap, bottom = gap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    ServerStrip(ui, act.openPicker)
                    // حساب هنوز خوانده نشده: چرخنده یا «تلاش دوباره»، وگرنه پینگ و سرعت؛ هر سه در یک قاب، تا چیزی از خانه جابه‌جا نشود
                    Swap(if (ui.hasAccount) null else ui.loading, Modifier.fillMaxWidth(), "account") { loading ->
                        Box(Modifier.fillMaxWidth().height(if (compact) D.StatRowS else D.StatRow), contentAlignment = Alignment.Center) {
                            when (loading) {
                                null -> StatsCard(ui)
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

/** نقشه از لبه تا لبه‌ی صفحه، بی قاب: لبه‌های خشکی در زمینه محو می‌شوند؛ هشدار ربات روی آن */
@Composable
private fun HomeMap(ui: HomeUi, act: HomeActions, height: Dp) {
    // بلندی هشدار (بازشده، حتی وسط ظاهر شدنش): پرچم و برچسب‌ها زیر آن قاب می‌شوند، نه پشتش
    var banner by remember { mutableIntStateOf(0) }
    val covered = if (ui.alert == null) 0.dp else with(androidx.compose.ui.platform.LocalDensity.current) { banner.toDp() } + D.S3
    Box(Modifier.fillMaxWidth().height(height)) {
        WorldMap(
            ui.countries, ui.pins, ui.userGeo, ui.userIso, ui.link.route, Modifier.fillMaxSize().guideTarget("map"),
            topInset = covered,
        )
        // کارت کامل از بالا سر می‌خورد و با محو شدن می‌آید و می‌رود؛ هیچ‌وقت از وسط بریده نمی‌شود، پس خط اولش همیشه خواناست. پیام کوتاه و
        // هشدار نوبتی همین جا را می‌گیرند
        AnimatedContent(
            ui.alert.takeIf { !ui.noted }, Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = D.PagePad, vertical = D.S1),
            transitionSpec = { bannerSwap() }, contentAlignment = Alignment.TopCenter, contentKey = { it?.id }, label = "banner",
        ) { al ->
            if (al != null) RobotBanner(al, Modifier.onSizeChanged { banner = it.height }, onAction = act.alertAction, onClose = act.dismissAlert)
            else Spacer(Modifier.fillMaxWidth())
        }
    }
}

/** اول قبلی می‌رود، بعد تازه می‌آید. کارت وقتی پیداست که از روی چیپ‌های بالا رد شده، پس نوشته‌ها روی هم نمی‌افتند */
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
private fun ConnectRow(ui: HomeUi, act: HomeActions, sz: HomeSizes) {
    Row(Modifier.fillMaxWidth().padding(horizontal = ROW_PAD).height(sz.orb), verticalAlignment = Alignment.CenterVertically) {
        ModeSide(ui, act, KMode.FILTER, "mode_filter", sz, Modifier.padding(end = orbReach(sz.orb) + RING_GAP))
        Box(Modifier.guideTarget("connect")) {
            OrbButton(ui, enabled = ui.hasAccount && !ui.sheetOpen, diameter = sz.orb, onClick = act.toggle)
        }
        ModeSide(ui, act, KMode.GAME, "mode_game", sz, Modifier.padding(start = orbReach(sz.orb) + RING_GAP))
    }
}

/**
 * یک طرف ردیف اتصال: جای برابر در دو طرف، حتی وقتی حساب خوانده نشده و دکمه‌ای نیست (دکمه‌ی اتصال وسط می‌ماند). [clear]: حریم حلقه‌های دکمه‌ی
 * اتصال؛ حالت و اسمش وسط جای باقی‌مانده می‌نشینند و هیچ‌وقت واردش نمی‌شوند.
 */
@Composable
private fun RowScope.ModeSide(ui: HomeUi, act: HomeActions, m: KMode, target: String, sz: HomeSizes, clear: Modifier) {
    Box(Modifier.weight(1f).then(clear), contentAlignment = Alignment.Center) {
        Appear(ui.hasAccount) {
            ModeSlot(
                m, ui.mode == m, enabled = !ui.busy, size = sz.mode, off = m in ui.modesOff, guide = target, onTap = act.tapMode, onLong = act.longMode,
                live = ui.vstate == VState.ON, connecting = ui.vstate == VState.CONNECTING,
            )
        }
    }
}

/** بلندی دو چیپ بالای صفحه */
internal val CHIP_H = 28.dp

/** شیشه‌ی خیلی شفاف چیپ‌های بالا با لبه‌ی مویی به رنگ [tint] (بی‌اتصال: خنثی) */
private fun Modifier.hudChip(tint: Color): Modifier {
    val shape = RoundedCornerShape(50)
    return height(CHIP_H).clip(shape).background(tint.copy(alpha = .07f)).border(1.dp, tint.copy(alpha = .22f), shape)
}

/** «موقعیت شما : ایران» بالای نقشه؛ وقتی وصل است «IP شما : آلمان» (کشور IP خروجی) به رنگ تم، با نقطه‌ای که آرام می‌تپد */
@Composable
private fun LocationChip(iso: String?, exit: Boolean, modifier: Modifier) {
    val clock = motionTime()
    val tint by animateColorAsState(if (exit) K.Gold else K.Rim, tween(STATE_MS), label = "ipTint")
    val dot by animateColorAsState(if (exit) K.Gold else K.Sub, tween(STATE_MS), label = "ipDot")
    Row(modifier.hudChip(tint).padding(horizontal = D.S3), verticalAlignment = Alignment.CenterVertically) {
        LiveDot(dot) { if (exit) .72f + .28f * sin(clock.value * 2.4f) else 1f }
        Spacer(Modifier.width(7.dp))
        AnimatedContent(exit to iso, transitionSpec = { stateSwap() }, contentAlignment = Alignment.CenterStart, label = "ip") { (out, cc) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(tr(if (out) "IP شما" else "موقعیت شما"), size = 11.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1)
                Spacer(Modifier.width(5.dp))
                T(countryName(cc) ?: cc ?: "—", size = 11.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 1, fit = true)
            }
        }
    }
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

/** حجم و روز مانده با یک نشان کوچک حجم، یک چیپ باریک به رنگ تم؛ حجم رو به پایان زرد، اشتراک غیرفعال وضعیتش و قرمز. لمس = «اشتراک من» */
@Composable
private fun QuotaChip(s: SubUi, onClick: () -> Unit) {
    val active = isActive(s.status)
    val low = (s.usedFrac ?: 0f) > .85f
    val tint = if (!active) K.Red else if (low) K.Warn else K.Gold
    Row(
        Modifier.guideTarget("sub").hudChip(tint)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = tr("اشتراک من"), onClick = onClick).padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiniIcon("data", tint, 11.dp)
        Spacer(Modifier.width(6.dp))
        T(if (active) s.quotaLine() else faStatus(s.status), size = 11.sp, color = if (active) K.Text else K.Red, weight = FontWeight.Bold, maxLines = 1, tnum = true)
    }
}

/** زمان نرم عوض شدن رنگ و نوشته‌های خانه با وضعیت اتصال */
internal const val STATE_MS = 240
internal fun <T> stateTween() = tween<T>(STATE_MS, easing = LinearOutSlowInEasing)

/**
 * کارت سرور زیر دکمه‌ی اتصال: سرور تونل زنده، وگرنه سرور انتخابی؛ برچسب وضعیتش همیشه همان وضعیت دکمه است ([LinkView]). تا سروری نیست جایش خالی
 * می‌ماند و بقیه‌ی خانه سر جایش است.
 */
@Composable
private fun ServerStrip(ui: HomeUi, onPick: () -> Unit) {
    val now = stripText(ui)
    val card = rememberLast(now)
    Box(Modifier.fillMaxWidth().height(if (LocalCompact.current) D.HomeRowS else D.HomeRow).guideTarget("server_card")) {
        Appear(now != null) { card?.let { StripCard(it, ui.link, onPick.takeIf { now != null && ui.cardProto != null && !ui.busy }) } }
    }
}

/** نوشته‌های کارت سرور؛ [tunnel]: برچسب «مستقیم» / «تانل»، null یعنی بی برچسب */
private data class StripText(val flag: String, val title: String, val sub: String, val tunnel: Boolean?)

/** وصل: سرور همان اتصال (گیمینگ: با نشان حالت، «گیمینگ · آمستردام»)؛ قطع: سرور انتخابی. اسم پروتکل همان اسم کارت‌های پنل‌هاست */
private fun stripText(ui: HomeUi): StripText? {
    ui.server?.let {
        val cue = if (ui.mode == KMode.GAME) tr("گیمینگ") else null
        return StripText(it.flag, it.country + " · " + protoLabel(it.proto), listOfNotNull(cue, it.city).joinToString(" · ").ifEmpty { tr("سرور انتخابی") }, it.tunnel)
    }
    val pick = ui.pins.firstOrNull { it.selected }
    if (!ui.hasAccount || pick == null) return null
    return StripText(
        flagEmoji(pick.iso) ?: "🌐",
        listOfNotNull(ui.cardName ?: countryName(pick.iso) ?: pick.iso ?: "—", ui.cardProto?.let { protoLabel(it) }).joinToString(" · "),
        listOfNotNull(tr("سرور انتخابی"), ui.cardRoute).joinToString(" · "),
        ui.cardTunnel,
    )
}

/**
 * کارت باریک: پرچم گرد، اسم کانفیگ، یک خط توضیح، برچسب وضعیت و فلش. جای فلش همیشه هست و وقتی لمس کاری نمی‌کند (وسط وصل یا قطع) فقط کم‌رنگ
 * می‌شود، پس هیچ نوشته‌ای جابه‌جا نمی‌شود. وصل: نقطه و لبه به رنگ تم.
 */
@Composable
private fun StripCard(text: StripText, link: LinkView, onClick: (() -> Unit)?) {
    val shape = RoundedCornerShape(D.RL)
    val state by animateColorAsState(when (link) { LinkView.CONNECTED -> K.Gold; LinkView.READY -> K.Sub; else -> K.Warn }, tween(STATE_MS), label = "linkDot")
    val lit by animateFloatAsState(if (link.live) 1f else 0f, tween(STATE_MS), label = "linkLit")
    val arrow by animateFloatAsState(if (onClick != null) 1f else .25f, tween(STATE_MS), label = "arrow")
    Row(
        Modifier.fillMaxSize().softGlass(shape, lit)
            .then(if (onClick != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = tr("انتخاب سرور"), onClick = onClick) else Modifier)
            .padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Swap(text.flag, label = "stripFlag") { FlagBadge(it, 30.dp, Color.White.copy(alpha = .22f)) }
        Spacer(Modifier.width(D.S2 + 2.dp))
        Column(Modifier.weight(1f)) {
            Swap(text.title, Modifier.fillMaxWidth(), "stripTitle") { T(it, size = 13.5.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true) }
            // راه کانفیگ با همان برچسب رنگی فهرست‌ها («مستقیم» / «تانل»)، کنار شهر یا نوع لینک
            Swap(text.tunnel to text.sub, Modifier.fillMaxWidth(), "stripSub") { (tunnel, sub) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (tunnel != null) { SideTag(tunnel); Spacer(Modifier.width(6.dp)) }
                    AutoText(sub, size = 11.sp, color = K.Sub, weight = FontWeight.Bold, maxLines = 1, fit = true)
                }
            }
        }
        Spacer(Modifier.width(D.S2))
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(state.copy(alpha = .10f)).padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiveDot(state)
            Spacer(Modifier.width(6.dp))
            AnimatedContent(link, transitionSpec = { stateSwap() }, contentAlignment = Alignment.Center, label = "linkPill") { l ->
                T(l.pill, size = 11.sp, color = if (l == LinkView.READY) K.Sub else K.Text, weight = FontWeight.Bold, maxLines = 1)
            }
        }
        Spacer(Modifier.width(D.S2))
        Box(Modifier.graphicsLayer { alpha = arrow }) { Chevron(size = 10.dp) }
    }
}

/** جابه‌جایی نرم نوشته‌ی یک وضعیت با وضعیت بعدی در [STATE_MS]، بی پرش اندازه؛ نوشته‌ی قبلی زود می‌رود تا دو نوشته روی هم خوانده نشوند */
internal fun stateSwap(): ContentTransform =
    ContentTransform(fadeIn(tween(STATE_MS - 70, delayMillis = 70, easing = LinearOutSlowInEasing)), fadeOut(tween(90)), sizeTransform = SizeTransform(clip = false) { _, _ -> stateTween() })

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
