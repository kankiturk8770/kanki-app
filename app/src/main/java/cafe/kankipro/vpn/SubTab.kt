package cafe.kankipro.vpn

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// تب «اشتراک» (۱.۴۹): کارت حساب به سبک صفحه‌ی اشتراک (sub.html) — وضعیت، دو حلقه‌ی حجم و زمان، اتصال همزمان و دکمه‌ها.
// همه‌ی عددها لاتین؛ داده فقط از Account (صفحه‌ی اشتراک پنل) می‌آید.

/** آنچه تب اشتراک نشان می‌دهد. gbFrac / timeFrac: سهم مانده (۰..۱)؛ null یعنی نامحدود (حلقه‌ی پر) */
data class SubTabUi(
    val name: String,
    val active: Boolean,
    val status: String,
    /** حجم مانده («12.5») یا «∞» */
    val gbLeft: String,
    /** حجم مصرف‌شده («3.2»)؛ null اگر پنل نگفت */
    val gbUsed: String?,
    val gbFrac: Float?,
    /** زمان مانده: عدد و واحد («23» «روز»، «5» «ساعت»)؛ «∞» بدون واحد یعنی نامحدود */
    val timeLeft: String,
    val timeUnit: String,
    val timeFrac: Float?,
    /** تاریخ انقضا (فقط تاریخ، رقم لاتین)؛ null یعنی بدون انقضا */
    val expiry: String?,
    /** «0 / 3» */
    val connections: String,
) {
    /** the pill's word: the panel's own status (a used-up volume or a disabled account is not «expired») */
    val statusText: String get() = if (active) faStatus("active") else faStatus(status.ifBlank { "expired" })
}

class SubTabActions(
    val renew: () -> Unit = {},
    val refresh: () -> Unit = {},
    val copyCode: () -> Unit = {},
    val support: () -> Unit = {},
)

private const val DAY_MS = 86_400_000L

private fun num(v: Double): String =
    if (v >= 100) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v).removeSuffix(".0")

/**
 * داده‌ی تب اشتراک از حساب. سهم زمان: مانده تقسیم بر کل دوره (از ساخت اشتراک تا انقضا)؛ اگر پنل زمان ساخت را نداد، از ۳۰ روز.
 * حجم صفر در پنل یعنی بی‌سقف (∞ و حلقه‌ی پر)، هرگز «0 GB».
 */
fun subTabUi(a: Account, now: Long): SubTabUi {
    val unlimitedGb = a.limitGb != null && a.limitGb <= 0.0
    val left = if (a.limitGb != null && a.usedGb != null && a.limitGb > 0) (a.limitGb - a.usedGb).coerceAtLeast(0.0) else null
    val gbLeft = when {
        unlimitedGb -> "∞"
        left != null -> num(left)
        else -> parseSize(a.dataRemaining)?.let { num(it / 1073741824.0) } ?: "∞"
    }
    val gbFrac = if (left != null && a.limitGb != null) (left / a.limitGb).toFloat().coerceIn(0f, 1f) else null
    val exp = a.expiresAt
    val (timeLeft, timeUnit, timeFrac) = if (exp == null) {
        Triple("∞", "", null)
    } else {
        val rest = (exp - now).coerceAtLeast(0L)
        val total = a.createdAt?.let { c -> (exp - c).takeIf { it > 0 } } ?: (30 * DAY_MS)
        val f = (rest.toDouble() / total).toFloat().coerceIn(0f, 1f)
        if (rest in 1 until DAY_MS) Triple(((rest + 3_599_999L) / 3_600_000L).toString(), "ساعت", f)
        else Triple((rest / DAY_MS).toString(), "روز", f)
    }
    return SubTabUi(
        name = a.username.ifBlank { "KANKI" },
        active = isActive(a.status),
        status = a.status,
        gbLeft = gbLeft,
        gbUsed = a.usedGb?.let { num(it) },
        gbFrac = gbFrac,
        timeLeft = timeLeft,
        timeUnit = timeUnit,
        timeFrac = timeFrac,
        expiry = exp?.let { PanelTime.dateShown(it).substringBefore(" · ") },
        connections = a.connections.ifBlank { "—" },
    )
}

/** رنگ حلقه از سهم مانده: کمتر از ۱۰٪ قرمز، کمتر از ۲۵٪ زرد، بقیه رنگ تم */
private fun ringColor(f: Float?): Color = when {
    f == null -> K.Gold
    f < .10f -> K.Red
    f < .25f -> K.Warn
    else -> K.Gold
}

/** کد فعال‌سازی کوتاه برای نمایش (kanki-1-7569…)؛ کپی همیشه کد کامل است */
fun shortCode(code: String): String = if (code.length <= 16) code else code.take(14) + "…"

/**
 * تب اشتراک (۱.۴۹.۱): یک کارت شیشه‌ای (نشان VIP، دو حلقه‌ی باریک، اتصال همزمان و کد) و زیرش دکمه‌ی تمدید و سه قرص کوچک؛
 * همه وسط ارتفاع صفحه، تا پایین صفحه خالی نماند. صفحه‌ی کوتاه: اسکرول.
 */
@Composable
fun SubscriptionContent(ui: SubTabUi?, code: String?, refreshing: Boolean, act: SubTabActions) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // صفحه‌ی بلندتر: حلقه‌ها و فاصله‌ها کمی بزرگ‌تر (۰ روی گوشی کوتاه تا ۱ روی گوشی خیلی بلند)، تا پایین صفحه خالی نماند
        val k = ((maxHeight - 540.dp) / 240.dp).coerceIn(0f, 1f)
        val ring = 124.dp + 44.dp * k
        val gap = D.S5 + 14.dp * k
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                .padding(horizontal = D.PagePad, vertical = D.S3),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(D.S4 + 16.dp * k, Alignment.CenterVertically),
        ) {
            KCard(Modifier.fillMaxWidth(), padding = D.S4, radius = D.RX, border = K.Gold.copy(alpha = .28f)) {
                SubHeader(ui)
                Spacer(Modifier.height(gap))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Gauge(
                        title = "حجم باقی‌مانده",
                        value = ui?.gbLeft ?: "—",
                        unit = if (ui != null && ui.gbLeft != "∞") "GB" else "",
                        frac = ui?.let { it.gbFrac ?: 1f } ?: 0f,
                        color = ringColor(ui?.gbFrac),
                        foot = ui?.gbUsed?.let { trf("مصرف: %s", ltr(faDigits("$it GB"))) } ?: if (ui?.gbLeft == "∞") tr("حجم نامحدود") else "",
                        modifier = Modifier.weight(1f),
                        ring = ring,
                    )
                    Gauge(
                        title = "زمان باقی‌مانده",
                        value = ui?.timeLeft ?: "—",
                        unit = ui?.timeUnit ?: "",
                        frac = ui?.let { it.timeFrac ?: 1f } ?: 0f,
                        color = ringColor(ui?.timeFrac),
                        foot = ui?.let { u -> u.expiry?.let { trf("انقضا: %s", ltr(faDigits(it))) } ?: tr("بدون تاریخ انقضا") } ?: "",
                        modifier = Modifier.weight(1f),
                        ring = ring,
                    )
                }
                Spacer(Modifier.height(gap))
                Box(Modifier.fillMaxWidth().height(1.dp).background(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .10f), K.Gold.copy(alpha = .22f), Color.White.copy(alpha = .10f), Color.Transparent)),
                ))
                Spacer(Modifier.height(D.S2 + 4.dp * k))
                InfoLine({ devicesGlyph(it) }, "اتصال همزمان", 38.dp + 8.dp * k) {
                    NumT(ui?.connections ?: "—", 14.sp, K.Text, weight = FontWeight.SemiBold)
                }
                InfoLine({ keyGlyph(it) }, "کد فعال‌سازی", 38.dp + 8.dp * k) {
                    if (code.isNullOrBlank()) {
                        T("—", size = 14.sp, color = K.Sub, maxLines = 1)
                    } else {
                        Row(
                            Modifier.clip(RoundedCornerShape(D.RT)).clickable(onClickLabel = tr("کپی کد"), onClick = act.copyCode)
                                .padding(horizontal = D.S1, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            T(shortCode(code), size = 13.sp, color = K.Text, font = FontFamily.Monospace, weight = FontWeight.Medium, ltr = true, maxLines = 1)
                            Spacer(Modifier.width(6.dp))
                            Canvas(Modifier.size(15.dp)) { copyGlyph(K.Gold) }
                        }
                    }
                }
            }
            Column {
                GoldButton("تمدید اشتراک", Modifier.fillMaxWidth(), onClick = act.renew)
                Spacer(Modifier.height(D.S3))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.S2)) {
                    GlassPill("بروزرسانی", Modifier.weight(1f), busy = refreshing, onClick = act.refresh) { refreshGlyph(it) }
                    GlassPill("کپی کد", Modifier.weight(1f), onClick = act.copyCode) { copyGlyph(it) }
                    GlassPill("پشتیبانی", Modifier.weight(1f), onClick = act.support) { supportGlyph(it) }
                }
            }
        }
    }
}

/** سربرگ کارت: نشان گرد VIP (حلقه‌ی نئونی و تاج)، اسم حساب و برچسب «اشتراک VIP»، قرص وضعیت در طرف دیگر */
@Composable
private fun SubHeader(ui: SubTabUi?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(46.dp)) {
            val r = size.minDimension / 2
            drawCircle(Brush.radialGradient(listOf(K.Gold.copy(alpha = .30f), Color.Transparent)), r)
            drawCircle(Color.Black.copy(alpha = .45f), r * .82f)
            drawCircle(
                Brush.sweepGradient(listOf(K.Gold, K.Gold2, lerp(K.Gold, Color.White, .4f), K.Gold)),
                r * .82f, style = Stroke(1.5.dp.toPx()),
            )
            val inner = r * .9f
            translate((size.width - inner) / 2 - 0f, (size.height - inner) / 2) {
                scale(inner / size.width, inner / size.width, pivot = Offset.Zero) { crownGlyph(K.Gold) }
            }
        }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(ui?.name ?: "KANKI", size = 16.sp, color = K.Text, font = Poppins, weight = FontWeight.Bold, ltr = true, maxLines = 1, fit = true)
            Spacer(Modifier.height(2.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(K.Gold.copy(alpha = .08f))
                    .border(1.dp, K.Gold.copy(alpha = .22f), RoundedCornerShape(50)).padding(horizontal = D.S2, vertical = 1.dp),
            ) { T("اشتراک VIP", size = 10.5.sp, color = K.Gold, weight = FontWeight.SemiBold, maxLines = 1) }
        }
        if (ui != null) StatusPill(ui.active, ui.statusText)
    }
}

@Composable
private fun StatusPill(on: Boolean, text: String) {
    val c = if (on) K.Good else K.Red
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape).background(c.copy(alpha = .10f)).border(1.dp, c.copy(alpha = .40f), shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).drawBehind {
            drawCircle(c.copy(alpha = .35f), size.minDimension)
            drawCircle(c, size.minDimension / 2)
        })
        Spacer(Modifier.width(6.dp))
        T(text, size = 11.5.sp, color = c, weight = FontWeight.Bold, maxLines = 1)
    }
}

/** حلقه‌ی باریک (۶.۵dp، سر گرد، شیار تیره‌ی نیمه‌شفاف، هاله‌ی نرم) با عدد وسط، عنوان و یک خط کوچک زیرش */
@Composable
private fun Gauge(title: String, value: String, unit: String, frac: Float, color: Color, foot: String, modifier: Modifier, ring: Dp = 124.dp) {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(frac) { anim.animateTo(frac.coerceIn(0f, 1f), tween(900, easing = FastOutSlowInEasing)) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(ring).semantics { contentDescription = tr(title) + " " + value + " " + tr(unit) },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val sw = 6.5.dp.toPx()
                val inset = sw / 2 + 6.dp.toPx()
                val tl = Offset(inset, inset)
                val sz = Size(size.width - inset * 2, size.height - inset * 2)
                drawArc(Color(0x18FFFFFF), 0f, 360f, false, tl, sz, style = Stroke(sw))
                val sweep = 360f * anim.value
                if (sweep > .5f) {
                    // هاله‌ی نرم نئونی: دو لایه‌ی پهن و کم‌رنگ زیر کمان
                    drawArc(color.copy(alpha = .07f), -90f, sweep, false, tl, sz, style = Stroke(sw * 3.2f, cap = StrokeCap.Round))
                    drawArc(color.copy(alpha = .16f), -90f, sweep, false, tl, sz, style = Stroke(sw * 1.9f, cap = StrokeCap.Round))
                    drawArc(
                        Brush.sweepGradient(listOf(lerp(color, Color.White, .2f), color, lerp(color, K.Gold2, .4f), lerp(color, Color.White, .2f))),
                        -90f, sweep, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round),
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                T(faDigits(value), size = if (value.length > 4) 22.sp else if (ring > 150.dp) 32.sp else 28.sp, color = K.Text, font = if (LangState.en) Poppins else Vazir, weight = FontWeight.SemiBold, ltr = true, maxLines = 1, fit = true)
                if (unit.isNotEmpty()) T(unit, size = 11.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1, font = if (isLatin(unit)) Poppins else Vazir)
            }
        }
        Spacer(Modifier.height(D.S2))
        T(title, size = 13.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 1, fit = true)
        if (foot.isNotEmpty()) T(foot, size = 11.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1, fit = true)
    }
}

/** یک ردیف کلید و مقدار داخل کارت: آیکون کوچک و برچسب در یک طرف، مقدار در طرف دیگر */
@Composable
private fun InfoLine(icon: DrawScope.(Color) -> Unit, label: String, minH: Dp, value: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = minH), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(16.dp)) { icon(K.Gold.copy(alpha = .9f)) }
        Spacer(Modifier.width(D.S2))
        T(label, size = 13.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.weight(1f))
        value()
    }
}

/** قرص شیشه‌ای کم‌ارتفاع (۴۲dp، لبه‌ی ۱dp نیمه‌شفاف، بی برق بالا): آیکون ۱۶dp کنار برچسب */
@Composable
private fun GlassPill(label: String, modifier: Modifier, busy: Boolean = false, onClick: () -> Unit, icon: DrawScope.(Color) -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier.height(42.dp).clip(shape).background(Color.White.copy(alpha = .045f))
            .border(1.dp, Color.White.copy(alpha = .10f), shape)
            .pressable(enabled = !busy, onClick = onClick).padding(horizontal = D.S2),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(16.dp)) { icon(if (busy) K.Sub else K.Gold) }
        Spacer(Modifier.width(6.dp))
        T(label, size = 12.sp, color = if (busy) K.Sub else K.Text, weight = FontWeight.SemiBold, maxLines = 1, fit = true)
    }
}

/** ۱.۵۳: تمدید یا خرید در ربات روی همین حساب نشست: چه شد و حجم و انقضای تازه (همان عددهای تب اشتراک) */
data class PurchaseDone(val change: PurchaseChange, val gbLeft: String?, val expiry: String?)

/** کارت شیشه‌ای وسط صفحه: تیک سبز، «اشتراک شما با موفقیت فعال / تمدید شد»، حجم و انقضای تازه و «باشه» */
@Composable
fun PurchaseDoneCard(d: PurchaseDone, onClose: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onClose)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = .72f))
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        KCard(
            Modifier.padding(D.PagePad).fillMaxWidth()
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { },
            padding = D.S5, radius = D.RX, border = K.Gold.copy(alpha = .45f),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.size(64.dp)) {
                    val r = size.minDimension / 2
                    drawCircle(Brush.radialGradient(listOf(K.Gold.copy(alpha = .32f), Color.Transparent)), r)
                    drawCircle(K.Gold.copy(alpha = .12f), r * .72f)
                    drawCircle(K.Gold, r * .72f, style = Stroke(1.75.dp.toPx()))
                    val inner = r * .9f
                    translate((size.width - inner) / 2, (size.height - inner) / 2) {
                        scale(inner / size.width, inner / size.width, pivot = Offset.Zero) { iconPath("M7 12.4l3.2 3.2L17.2 8.6", K.Gold, 2.2f) }
                    }
                }
                Spacer(Modifier.height(D.S3))
                T(
                    if (d.change == PurchaseChange.RENEWED) "اشتراک شما با موفقیت تمدید شد" else "اشتراک شما با موفقیت فعال شد",
                    size = 17.sp, color = K.Text, weight = FontWeight.Black, maxLines = 2,
                )
                val lines = listOfNotNull(
                    d.gbLeft?.let { if (it == "∞") tr("حجم نامحدود") else trf("حجم باقی‌مانده: %s", ltr(faDigits("$it GB"))) },
                    d.expiry?.let { trf("انقضا: %s", ltr(faDigits(it))) },
                )
                if (lines.isNotEmpty()) {
                    Spacer(Modifier.height(D.S2))
                    T(lines.joinToString(" · "), size = 13.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 2)
                }
                Spacer(Modifier.height(D.S5))
                GoldButton("باشه", Modifier.fillMaxWidth(), onClick = onClose)
            }
        }
    }
}

/** «خروج از حساب» اول می‌پرسد: اشتراک و کانفیگ‌ها از گوشی پاک می‌شوند و برای برگشتن کد لازم است */
@Composable
fun LogoutDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = .72f))
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        KCard(
            Modifier.padding(D.PagePad).widthIn(max = 420.dp).fillMaxWidth()
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { },
            padding = D.S5, radius = D.RX, border = K.Red.copy(alpha = .45f),
        ) {
            T("از حساب خارج می‌شوید؟", size = 17.sp, color = K.Text, weight = FontWeight.Black)
            Spacer(Modifier.height(D.S2))
            T("اشتراک و کانفیگ‌ها از این گوشی پاک می‌شوند. برای ورود دوباره، کد اشتراک لازم است.", size = 13.sp, color = K.Sub, weight = FontWeight.Medium)
            Spacer(Modifier.height(D.S5))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.S2)) {
                LineButton("خروج", Modifier.weight(1f), color = K.Red, onClick = onConfirm)
                GoldButton("انصراف", Modifier.weight(1f), onClick = onDismiss)
            }
        }
    }
}

// ------------------------------------------------------------------ آیکون‌های تب اشتراک (خطی، گرد، هم‌وزن نوار پایین)

/** تاج VIP سه‌پر (خطی) برای نشان سربرگ */
fun DrawScope.crownGlyph(c: Color) {
    val u = size.width / 24f
    iconPath("M5.4 16.2 4.6 9.4l4.2 3L12 7.2l3.2 5.2 4.2-3-.8 6.8z", c, 1.7f, Brush.verticalGradient(listOf(c.copy(alpha = .22f), c.copy(alpha = .04f))))
    iconPath("M6.2 18.8h11.6", c, 1.7f)
    for ((x, y) in listOf(4.6f to 8.3f, 12f to 6f, 19.4f to 8.3f)) drawCircle(c, .9f * u, Offset(x * u, y * u))
}

fun DrawScope.keyGlyph(c: Color) {
    iconPath("M8 8.2a4 4 0 1 0 0 8a4 4 0 1 0 0-8zM12 12.2h8.5M17.5 12.2v3M20.2 12.2v2.2", c, 1.9f)
}

fun DrawScope.refreshGlyph(c: Color) {
    iconPath("M19.5 12a7.5 7.5 0 1 1-2.2-5.3", c, 1.9f)
    iconPath("M19.6 4.2v4.4h-4.4", c, 1.9f)
}

fun DrawScope.copyGlyph(c: Color) {
    iconPath("M9 8.2a1.8 1.8 0 0 1 1.8-1.8h7.4A1.8 1.8 0 0 1 20 8.2v10a1.8 1.8 0 0 1-1.8 1.8h-7.4A1.8 1.8 0 0 1 9 18.2z", c, 1.9f)
    iconPath("M15 4H6.2A2.2 2.2 0 0 0 4 6.2V15", c, 1.9f)
}

fun DrawScope.supportGlyph(c: Color) {
    iconPath("M4.5 12.5v-1a7.5 7.5 0 0 1 15 0v1", c, 1.9f)
    iconPath("M4.5 12.8a1.6 1.6 0 0 1 1.6-1.6h.8v5.6h-.8a1.6 1.6 0 0 1-1.6-1.6zM19.5 12.8a1.6 1.6 0 0 0-1.6-1.6h-.8v5.6h.8a1.6 1.6 0 0 0 1.6-1.6z", c, 1.9f, Brush.verticalGradient(listOf(c.copy(alpha = .30f), c.copy(alpha = .08f))))
    iconPath("M17.4 17c0 1.9-1.9 3-4.4 3", c, 1.9f)
}

fun DrawScope.devicesGlyph(c: Color) {
    iconPath("M3.5 6.5a1.8 1.8 0 0 1 1.8-1.8h10.4a1.8 1.8 0 0 1 1.8 1.8v6.8H3.5z", c, 1.9f)
    iconPath("M2.5 16.5h15", c, 1.9f)
    iconPath("M18 9.5h2.2a1.3 1.3 0 0 1 1.3 1.3v7.4a1.3 1.3 0 0 1-1.3 1.3H18z", c, 1.9f, Brush.verticalGradient(listOf(c.copy(alpha = .28f), c.copy(alpha = .06f))))
}
