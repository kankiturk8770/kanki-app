package cafe.kankipro.vpn

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
)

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

@Composable
fun SubscriptionContent(ui: SubTabUi?, refreshing: Boolean, act: SubTabActions) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = D.PagePad),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(D.S1))
        KCard(Modifier.fillMaxWidth(), padding = D.S4, border = K.Gold.copy(alpha = .35f)) {
            SubHeader(ui)
            Spacer(Modifier.height(D.S5))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Gauge(
                    title = "حجم باقی‌مانده",
                    value = ui?.gbLeft ?: "—",
                    unit = if (ui != null && ui.gbLeft != "∞") "GB" else "",
                    frac = ui?.let { it.gbFrac ?: 1f } ?: 0f,
                    color = ringColor(ui?.gbFrac),
                    foot = ui?.gbUsed?.let { trf("مصرف: %s GB", it) } ?: if (ui?.gbLeft == "∞") tr("حجم نامحدود") else "",
                    modifier = Modifier.weight(1f),
                )
                Gauge(
                    title = "زمان باقی‌مانده",
                    value = ui?.timeLeft ?: "—",
                    unit = ui?.timeUnit ?: "",
                    frac = ui?.let { it.timeFrac ?: 1f } ?: 0f,
                    color = ringColor(ui?.timeFrac),
                    foot = ui?.let { u -> u.expiry?.let { trf("انقضا: %s", it) } ?: tr("بدون تاریخ انقضا") } ?: "",
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(D.S4))
            ConnRow(ui?.connections ?: "—")
        }
        Spacer(Modifier.height(D.S4))
        GoldButton("تمدید اشتراک", Modifier.fillMaxWidth(), onClick = act.renew)
        Spacer(Modifier.height(D.S3))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.S2)) {
            MiniAction("بروزرسانی", Modifier.weight(1f), busy = refreshing, onClick = act.refresh) { refreshGlyph(it) }
            MiniAction("کپی کد", Modifier.weight(1f), onClick = act.copyCode) { copyGlyph(it) }
            MiniAction("پشتیبانی", Modifier.weight(1f), onClick = act.support) { supportGlyph(it) }
        }
        Spacer(Modifier.height(D.S4))
    }
}

/** سربرگ کارت: نشان اشتراک در گوشه، اسم حساب و قرص وضعیت */
@Composable
private fun SubHeader(ui: SubTabUi?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(38.dp).drawBehind {
                drawRoundRect(K.Gold.copy(alpha = .12f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()))
                drawRoundRect(K.Gold.copy(alpha = .45f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()), style = Stroke(1.dp.toPx()))
            },
            contentAlignment = Alignment.Center,
        ) { Canvas(Modifier.size(22.dp)) { badgeGlyph(K.Gold) } }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(ui?.name ?: "KANKI", size = 16.sp, color = K.Text, font = Poppins, weight = FontWeight.Bold, ltr = true, maxLines = 1, fit = true)
            T("اشتراک VIP", size = D.TxtSub, color = K.Sub, weight = FontWeight.Medium, maxLines = 1)
        }
        if (ui != null) StatusPill(ui.active, if (ui.active) "فعال" else "منقضی")
    }
}

@Composable
private fun StatusPill(on: Boolean, text: String) {
    val c = if (on) K.Good else K.Red
    Row(
        Modifier.drawBehind {
            drawRoundRect(c.copy(alpha = .12f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            drawRoundRect(c.copy(alpha = .55f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2), style = Stroke(1.dp.toPx()))
        }.padding(horizontal = D.S3, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).drawBehind {
            drawCircle(c.copy(alpha = .35f), size.minDimension)
            drawCircle(c, size.minDimension / 2)
        })
        Spacer(Modifier.width(6.dp))
        T(text, size = 12.sp, color = c, weight = FontWeight.Bold, maxLines = 1)
    }
}

/** حلقه‌ی پیشرفت با عدد وسط، عنوان و یک خط کوچک زیرش */
@Composable
private fun Gauge(title: String, value: String, unit: String, frac: Float, color: Color, foot: String, modifier: Modifier, ring: Dp = 112.dp) {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(frac) { anim.animateTo(frac.coerceIn(0f, 1f), tween(900, easing = FastOutSlowInEasing)) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(ring).semantics { contentDescription = tr(title) + " " + value + " " + tr(unit) },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val sw = 9.dp.toPx()
                val inset = sw / 2 + 4.dp.toPx()
                val tl = Offset(inset, inset)
                val sz = Size(size.width - inset * 2, size.height - inset * 2)
                drawArc(Color.White.copy(alpha = .07f), 0f, 360f, false, tl, sz, style = Stroke(sw))
                val sweep = 360f * anim.value
                if (sweep > .5f) {
                    // هاله‌ی نرم زیر کمان، بعد خود کمان با گرادیان رنگ
                    drawArc(color.copy(alpha = .22f), -90f, sweep, false, tl, sz, style = Stroke(sw * 2.1f, cap = StrokeCap.Round))
                    drawArc(
                        Brush.sweepGradient(listOf(lerp(color, Color.White, .25f), color, lerp(color, K.Gold2, .45f), lerp(color, Color.White, .25f))),
                        -90f, sweep, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round),
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                T(value, size = if (value.length > 4) 20.sp else 26.sp, color = K.Text, font = Poppins, weight = FontWeight.Bold, ltr = true, maxLines = 1, fit = true)
                if (unit.isNotEmpty()) T(unit, size = 11.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1, font = if (isLatin(unit)) Poppins else Vazir)
            }
        }
        Spacer(Modifier.height(D.S2))
        T(title, size = 13.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 1, fit = true)
        if (foot.isNotEmpty()) T(foot, size = 11.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1, fit = true)
    }
}

/** ردیف باریک «اتصال همزمان: 0 / 3» */
@Composable
private fun ConnRow(value: String) {
    Row(
        Modifier.fillMaxWidth().height(40.dp).drawBehind {
            drawRoundRect(Color.Black.copy(alpha = .22f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(D.RS.toPx()))
            drawRoundRect(Color.White.copy(alpha = .07f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(D.RS.toPx()), style = Stroke(1.dp.toPx()))
        }.padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(18.dp)) { devicesGlyph(K.Gold) }
        Spacer(Modifier.width(D.S2))
        T("اتصال همزمان", size = 13.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.weight(1f))
        T(value, size = 14.sp, color = K.Text, font = Poppins, weight = FontWeight.SemiBold, ltr = true, maxLines = 1)
    }
}

/** دکمه‌ی کوچک شیشه‌ای با آیکون و برچسب یک‌خطی */
@Composable
private fun MiniAction(label: String, modifier: Modifier, busy: Boolean = false, onClick: () -> Unit, icon: DrawScope.(Color) -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    Column(
        modifier.height(64.dp).goldGlass(shape).pressable(enabled = !busy, onClick = onClick).padding(vertical = D.S2),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(Modifier.size(20.dp)) { icon(if (busy) K.Sub else K.Gold) }
        Spacer(Modifier.height(5.dp))
        T(label, size = 12.sp, color = if (busy) K.Sub else K.Text, weight = FontWeight.Bold, maxLines = 1, fit = true)
    }
}

// ------------------------------------------------------------------ آیکون‌های تب اشتراک (خطی، گرد، هم‌وزن نوار پایین)

/** نشان اشتراک: سپر با تیک */
fun DrawScope.badgeGlyph(c: Color) {
    iconPath("M12 2.8 19.5 5.6v5.6c0 4.6-3.1 8.4-7.5 9.9-4.4-1.5-7.5-5.3-7.5-9.9V5.6z", c, 1.9f, Brush.verticalGradient(listOf(c.copy(alpha = .30f), c.copy(alpha = .06f))))
    iconPath("M8.6 11.9l2.4 2.4 4.6-4.8", c, 2.1f)
}

fun DrawScope.refreshGlyph(c: Color) {
    iconPath("M19.5 12a7.5 7.5 0 1 1-2.2-5.3", c, 1.9f)
    iconPath("M19.6 4.2v4.4h-4.4", c, 1.9f)
}

fun DrawScope.copyGlyph(c: Color) {
    iconPath("M9 8.2a1.8 1.8 0 0 1 1.8-1.8h7.4A1.8 1.8 0 0 1 20 8.2v10a1.8 1.8 0 0 1-1.8 1.8h-7.4A1.8 1.8 0 0 1 9 18.2z", c, 1.9f, Brush.verticalGradient(listOf(c.copy(alpha = .22f), c.copy(alpha = .05f))))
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
