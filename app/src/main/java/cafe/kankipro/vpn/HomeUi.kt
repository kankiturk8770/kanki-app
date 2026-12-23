package cafe.kankipro.vpn

import kotlin.math.sin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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

    /** یک خط کوتاه: «1959.2 گیگ مانده · 23 روز»، «نامحدود · 23 روز»؛ جزئیات در «اشتراک من» */
    fun quotaLine(en: Boolean = LangState.lang == "en"): String {
        val gb = if (unlimited) (if (en) "Unlimited" else "نامحدود") else latinDigits(gbLeft) + if (en) " GB left" else " گیگ مانده"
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
    /** سرور تونل زنده، تا پایان قطع شدنش (null وقتی قطع است یا هنوز وصل نشده) */
    val server: ServerChipUi? = null,
    /** پروتکل فعال برای کارت «سرور انتخابی» (Sweden · Xray) */
    val cardProto: String? = null,
    /** نوع لینک Xray سرور انتخابی پیش از اتصال («VLESS») */
    val cardRoute: String? = null,
    /** راه سرور انتخابی: true تانل، false مستقیم (برچسب رنگی، مثل فهرست ضد فیلتر) */
    val cardTunnel: Boolean? = null,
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
    val mc = ui.accent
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
                    ui.sub?.let { QuotaChip(it, act.openSub) }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val sz = homeSizes(maxWidth - ROW_PAD * 2, maxHeight)
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        HomeMap(ui, act, sz.map, mc)
                        Spacer(Modifier.height(sz.space))
                        ConnectRow(ui, act, sz, mc)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().padding(start = D.PagePad, end = D.PagePad, top = gap, bottom = gap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    ServerStrip(ui, mc, act.openPicker)
                    if (!ui.hasAccount) {
                        if (ui.loading) Spinner(28.dp) else GoldButton("تلاش دوباره", Modifier.fillMaxWidth(), onClick = act.retry)
                    }
                    if (ui.hasAccount) StatsCard(ui)
                }
            }
        }
    }
}

/** نقشه از لبه تا لبه‌ی صفحه، بی قاب: لبه‌های خشکی در زمینه محو می‌شوند؛ هشدار ربات روی آن */
@Composable
private fun HomeMap(ui: HomeUi, act: HomeActions, height: Dp, mc: Color) {
    // بلندی هشدار (بازشده، حتی وسط ظاهر شدنش): پرچم و برچسب‌ها زیر آن قاب می‌شوند، نه پشتش
    var banner by remember { mutableIntStateOf(0) }
    val covered = if (ui.alert == null) 0.dp else with(androidx.compose.ui.platform.LocalDensity.current) { banner.toDp() } + D.S2
    Box(Modifier.fillMaxWidth().height(height)) {
        WorldMap(
            ui.countries, ui.pins, ui.userGeo, ui.userIso, ui.link.route, Modifier.fillMaxSize().guideTarget("map"),
            accent = if (ui.vstate == VState.OFF) K.Gold else mc,
            topInset = covered,
        )
        Column(Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = D.PagePad, vertical = D.S1)) {
            AnimatedVisibility(visible = ui.alert != null) {
                ui.alert?.let { al -> RobotBanner(al, Modifier.onSizeChanged { banner = it.height }, onAction = act.alertAction, onClose = act.dismissAlert) }
            }
        }
    }
}

/**
 * ردیف سه‌تایی قرینه، مرکز هر سه روی یک خط: اول ضد فیلتر (حالت پیش‌فرض)، وسط اتصال، آخر گیمینگ. فارسی: ضد فیلتر راست و گیمینگ
 * چپ؛ انگلیسی آینه‌ی آن.
 */
@Composable
private fun ConnectRow(ui: HomeUi, act: HomeActions, sz: HomeSizes, mc: Color) {
    Row(Modifier.fillMaxWidth().padding(horizontal = ROW_PAD).height(sz.orb), verticalAlignment = Alignment.CenterVertically) {
        ModeSide(ui, act, KMode.FILTER, "mode_filter", sz, Modifier.padding(end = orbReach(sz.orb) + RING_GAP))
        Box(Modifier.guideTarget("connect")) {
            OrbButton(ui, mc, enabled = ui.hasAccount && !ui.sheetOpen, diameter = sz.orb, onClick = act.toggle)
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
        if (ui.hasAccount) ModeSlot(m, ui.mode == m, enabled = !ui.busy, size = sz.mode, off = m in ui.modesOff, guide = target, onTap = act.tapMode, onLong = act.longMode)
    }
}

/** بلندی دو چیپ بالای صفحه */
private val CHIP_H = 28.dp

/** شیشه‌ی خیلی شفاف چیپ‌های بالا با لبه‌ی مویی؛ [tint]: ته‌رنگ وضعیت (وصل: سبز) */
private fun Modifier.hudChip(tint: Color? = null): Modifier {
    val shape = RoundedCornerShape(50)
    return height(CHIP_H).clip(shape).background(tint?.copy(alpha = .09f) ?: Color.White.copy(alpha = .04f))
        .border(1.dp, tint?.copy(alpha = .16f) ?: Color.White.copy(alpha = .08f), shape)
}

/** «موقعیت شما : ایران» بالای نقشه؛ وقتی وصل است «IP شما : آلمان» (کشور IP خروجی) با نقطه‌ی سبزی که آرام می‌تپد */
@Composable
private fun LocationChip(iso: String?, exit: Boolean, modifier: Modifier) {
    val clock = motionTime()
    Row(modifier.hudChip(K.Good.takeIf { exit }).padding(horizontal = D.S3), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.graphicsLayer { alpha = if (exit) .72f + .28f * sin(clock.value * 2.4f) else 1f }) { Dot(if (exit) K.Good else K.Sub, 6.dp) }
        Spacer(Modifier.width(7.dp))
        T(tr(if (exit) "IP شما" else "موقعیت شما"), size = 11.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.width(5.dp))
        T(countryName(iso) ?: iso ?: "—", size = 11.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 1, fit = true)
    }
}

/** حجم و روز مانده با یک نشان کوچک حجم، یک چیپ باریک؛ اشتراک غیرفعال: وضعیتش، قرمز. لمس = «اشتراک من» */
@Composable
private fun QuotaChip(s: SubUi, onClick: () -> Unit) {
    val active = isActive(s.status)
    val low = (s.usedFrac ?: 0f) > .85f
    Row(
        Modifier.guideTarget("sub").hudChip()
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = tr("اشتراک من"), onClick = onClick).padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiniIcon("data", if (!active) K.Red else if (low) K.Warn else K.Sub, 11.dp)
        Spacer(Modifier.width(6.dp))
        T(if (active) s.quotaLine() else faStatus(s.status), size = 11.sp, color = if (active) K.Text else K.Red, weight = FontWeight.Bold, maxLines = 1, tnum = true)
    }
}

/** کارت سرور زیر دکمه‌ی اتصال: سرور تونل زنده، وگرنه سرور انتخابی؛ برچسب وضعیتش همیشه همان وضعیت دکمه است ([LinkView]) */
@Composable
private fun ServerStrip(ui: HomeUi, c: Color, onPick: () -> Unit) {
    val pick = ui.pins.firstOrNull { it.selected }
    val live = ui.server
    val open = onPick.takeIf { ui.cardProto != null && !ui.busy }
    if (live != null) Box(Modifier.fillMaxWidth().guideTarget("server_card")) {
        StripCard(
            live.flag, live.country + " · " + if (live.tunnel != null) protoLabel(live.proto) else protoTitle(live.proto),
            live.city ?: tr("سرور انتخابی"), ui.link, c, open, live.tunnel,
        )
    } else if (ui.hasAccount && pick != null) Box(Modifier.fillMaxWidth().guideTarget("server_card")) {
        StripCard(
            flagEmoji(pick.iso) ?: "🌐",
            listOfNotNull(countryName(pick.iso) ?: pick.iso ?: "—", ui.cardProto?.let { if (ui.cardTunnel != null) protoLabel(it) else protoTitle(it) }).joinToString(" · "),
            listOfNotNull(tr("سرور انتخابی"), ui.cardRoute).joinToString(" · "),
            ui.link, c, open, ui.cardTunnel,
        )
    }
}

/** کارت باریک: پرچم گرد، کشور، یک خط توضیح و برچسب وضعیت با نقطه‌ی نورانی */
@Composable
private fun StripCard(flag: String, country: String, sub: String, link: LinkView, c: Color, onClick: (() -> Unit)?, tunnel: Boolean?) {
    val shape = RoundedCornerShape(D.RL)
    // «وصل» در هر چهار تم سبز است: نقطه‌ی قرمز تم Vulcanico خطا به نظر می‌آمد
    val state = when (link) { LinkView.CONNECTED -> K.Good; LinkView.READY -> K.Sub; else -> K.Warn }
    Row(
        Modifier.fillMaxWidth().height(if (LocalCompact.current) D.HomeRowS else D.HomeRow).softGlass(shape, selected = link.live, tint = c)
            .then(if (onClick != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = tr("انتخاب سرور"), onClick = onClick) else Modifier)
            .padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlagBadge(flag, 30.dp, Color.White.copy(alpha = .22f))
        Spacer(Modifier.width(D.S2 + 2.dp))
        Column(Modifier.weight(1f)) {
            T(country, size = 13.5.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true)
            // راه کانفیگ با همان برچسب رنگی فهرست‌ها («مستقیم» / «تانل»)، کنار شهر یا نوع لینک
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (tunnel != null) { SideTag(if (tunnel) "تانل" else "مستقیم", if (tunnel) K.Gold2 else K.Gold); Spacer(Modifier.width(6.dp)) }
                AutoText(sub, size = 11.sp, color = K.Sub, weight = FontWeight.Bold, maxLines = 1, fit = true)
            }
        }
        Spacer(Modifier.width(D.S2))
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(state.copy(alpha = .10f)).padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(state, 6.dp)
            Spacer(Modifier.width(6.dp))
            T(link.pill, size = 11.sp, color = if (link == LinkView.READY) K.Sub else K.Text, weight = FontWeight.Bold, maxLines = 1)
        }
        if (onClick != null) { Spacer(Modifier.width(D.S2)); Chevron(size = 10.dp) }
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
