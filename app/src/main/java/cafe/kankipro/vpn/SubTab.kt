package cafe.kankipro.vpn

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// تب «اشتراک من» (۱.۵۵): کارت پلن و مصرف، دو کارت کوچک زمان و دستگاه، کپی کد و دکمه‌ها. خود کد اشتراک هیچ‌جا روی صفحه نمی‌آید.
// داده فقط از Account (صفحه‌ی اشتراک پنل) می‌آید.

/** آنچه تب «اشتراک من» نشان می‌دهد؛ عددها با رقم لاتین‌اند و موقع نمایش به رقم زبان برنامه می‌رسند */
data class SubTabUi(
    /** اسم حساب زیر عنوان پلن؛ خالی یعنی نشان داده نشود */
    val name: String,
    val active: Boolean,
    val status: String,
    /** حجم مانده به گیگابایت («12.5») یا «∞» */
    val gbLeft: String,
    /** کل حجم («60»)؛ null: نامحدود یا پنل نگفت */
    val gbLimit: String?,
    /** حجم مصرف‌شده («3.2»)؛ null اگر پنل نگفت */
    val gbUsed: String?,
    /** سهم مانده (۰..۱)؛ null یعنی نامحدود یا نامعلوم */
    val gbFrac: Float?,
    /** زمان مانده: عدد و واحد («23» «روز»، «5» «ساعت»)؛ «∞» بدون واحد یعنی نامحدود */
    val timeLeft: String,
    val timeUnit: String,
    /** سه روز آخر (یا گذشته) */
    val timeLow: Boolean,
    /** تاریخ انقضا (فقط تاریخ، رقم لاتین)؛ null یعنی بدون انقضا */
    val expiry: String?,
    /** دستگاه‌های وصل و سقف پلن («0» و «1»؛ سقف «∞» یعنی بی‌سقف)؛ null اگر پنل نگفت */
    val devices: Pair<String, String>?,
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

/** حجم به گیگابایت با رقم لاتین: عدد کسری با یک رقم اعشار در هر اندازه‌ای («1959.2»)، عدد کامل بدون اعشار («60») */
fun gbText(v: Double): String = String.format(Locale.US, "%.1f", v).removeSuffix(".0")

/**
 * داده‌ی تب «اشتراک من» از حساب. حجم صفر در پنل یعنی بی‌سقف (∞)، هرگز «۰ گیگابایت». code: کد اشتراک، فقط برای اینکه اگر پنل
 * به‌جای اسم حساب خود کد را داده بود روی صفحه نیاید.
 */
fun subTabUi(a: Account, now: Long, code: String? = null): SubTabUi {
    val limit = a.limitGb?.takeIf { it > 0 }
    val left = if (limit != null && a.usedGb != null) (limit - a.usedGb).coerceAtLeast(0.0) else null
    val gbLeft = when {
        a.limitGb != null && limit == null -> "∞"
        left != null -> gbText(left)
        else -> parseSize(a.dataRemaining)?.let { gbText(it / 1073741824.0) } ?: "∞"
    }
    val rest = a.expiresAt?.let { (it - now).coerceAtLeast(0L) }
    val (timeLeft, timeUnit) = when (rest) {
        null -> "∞" to ""
        in 1 until DAY_MS -> ((rest + 3_599_999L) / 3_600_000L).toString() to "ساعت"
        else -> (rest / DAY_MS).toString() to "روز"
    }
    return SubTabUi(
        name = a.username.trim().takeUnless { n -> !code.isNullOrBlank() && n.contains(code.trim(), ignoreCase = true) }.orEmpty(),
        active = isActive(a.status),
        status = a.status,
        gbLeft = gbLeft,
        gbLimit = limit?.takeIf { left != null }?.let { gbText(it) },
        gbUsed = a.usedGb?.let { gbText(it) },
        gbFrac = if (left != null && limit != null) (left / limit).toFloat().coerceIn(0f, 1f) else null,
        timeLeft = timeLeft,
        timeUnit = timeUnit,
        timeLow = rest != null && rest <= 3 * DAY_MS,
        expiry = a.expiresAt?.let { PanelTime.dateShown(it).substringBefore(" · ") },
        devices = a.connections.split("/").map { it.trim() }.takeIf { it.size == 2 && it.none(String::isEmpty) }?.let { it[0] to it[1] },
    )
}

/**
 * تب «اشتراک من» (۱.۵۵): کارت پلن (عنوان، وضعیت، حجم مانده از کل و نوار باریک)، دو کارت کوچک کنار هم (زمان و دستگاه)،
 * بعد تنها دکمه‌ی پررنگ صفحه «تمدید اشتراک» و زیرش سه کار دیگر در یک ردیف هم‌اندازه. همه وسط ارتفاع صفحه؛ صفحه‌ی کوتاه: اسکرول.
 */
@Composable
fun SubscriptionContent(ui: SubTabUi?, refreshing: Boolean, act: SubTabActions) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // صفحه‌ی بلندتر: فاصله‌ها کمی بازتر (۰ روی گوشی ۳۶۰×۶۴۰، که همه‌چیز بی اسکرول جا می‌شود، تا ۱ روی گوشی خیلی بلند)
        val k = ((maxHeight - 440.dp) / 250.dp).coerceIn(0f, 1f)
        val gap = D.S2 + 10.dp * k
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth().bottomFade(scroll).verticalScroll(scroll).heightIn(min = maxHeight)
                .padding(horizontal = D.PagePad).padding(top = D.S1, bottom = D.S2),
            verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
        ) {
            KCard(Modifier.fillMaxWidth(), padding = 14.dp + 6.dp * k, radius = D.RX, border = K.Gold.copy(alpha = .28f)) {
                SubHeader(ui)
                Spacer(Modifier.height(D.S2 + 16.dp * k))
                Usage(ui, D.S2 + 4.dp * k)
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(D.S3)) {
                val endless = ui?.timeLeft == "∞"
                MiniCard(
                    { clockGlyph(it) }, "زمان باقی‌مانده",
                    value = when { ui == null -> "—"; endless -> tr("نامحدود"); else -> latinDigits(ui.timeLeft) + " " + tr(ui.timeUnit) },
                    foot = when { ui == null -> ""; ui.expiry == null -> tr("بدون تاریخ انقضا"); else -> trf("انقضا: %s", ltr(latinDigits(ui.expiry))) },
                    color = if (ui?.timeLow == true) K.Warn else K.Text,
                )
                val dev = ui?.devices
                MiniCard(
                    { devicesGlyph(it) }, "دستگاه‌های متصل",
                    value = when { dev == null -> "—"; dev.second == "∞" -> latinDigits(dev.first); else -> trf("%s از %s", latinDigits(dev.first), latinDigits(dev.second)) },
                    foot = if (dev == null) "" else if (dev.second == "∞") tr("بدون سقف دستگاه") else tr("اتصال همزمان"),
                )
            }
            Column(Modifier.padding(top = D.S1)) {
                // هاله‌ی آرام پشت تنها دکمه‌ی اصلی صفحه
                GoldButton("تمدید اشتراک", Modifier.fillMaxWidth().drawBehind {
                    for ((m, a) in listOf(9f to .035f, 6f to .05f, 3f to .07f)) {
                        val g = m.dp.toPx()
                        drawRoundRect(K.Gold.copy(alpha = a), Offset(-g, -g), Size(size.width + g * 2, size.height + g * 2), CornerRadius(size.height / 2 + g))
                    }
                }, onClick = act.renew)
                Spacer(Modifier.height(gap + D.S2))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.S2)) {
                    ActionTile("کپی کد اشتراک", act.copyCode) { copyGlyph(it) }
                    ActionTile("به‌روزرسانی", act.refresh, busy = refreshing) { refreshGlyph(it) }
                    ActionTile("پشتیبانی", act.support) { supportGlyph(it) }
                }
            }
        }
    }
}

/** سربرگ کارت: نشان گرد تاج، عنوان پلن و زیرش اسم حساب، قرص وضعیت در طرف دیگر */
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
            translate((size.width - inner) / 2, (size.height - inner) / 2) {
                scale(inner / size.width, inner / size.width, pivot = Offset.Zero) { crownGlyph(K.Gold) }
            }
        }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T("KANKI VIP", size = 18.sp, color = K.Text, font = Poppins, weight = FontWeight.Bold, ltr = true, maxLines = 1, fit = true)
            if (!ui?.name.isNullOrEmpty()) T(ui?.name.orEmpty(), size = 12.sp, color = K.Sub, font = Poppins, weight = FontWeight.Medium, ltr = true, maxLines = 1, fit = true)
        }
        if (ui != null) { Spacer(Modifier.width(D.S2)); StatusPill(ui.active, ui.statusText) }
    }
}

/** «۱۹۵۹ گیگابایت از ۲۰۰۰»، نوار باریک سهم مانده و زیرش حجم مصرف‌شده */
@Composable
private fun Usage(ui: SubTabUi?, gap: Dp) {
    val endless = ui?.gbLeft == "∞"
    val warn = ui?.gbFrac?.let { it < .15f } == true
    T("حجم باقی‌مانده", size = 12.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1)
    Spacer(Modifier.height(2.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        T(
            when { ui == null -> "—"; endless -> tr("نامحدود"); else -> latinDigits(ui.gbLeft) },
            size = 30.sp, color = if (warn) K.Warn else K.Text, font = if (LangState.en) Poppins else Vazir, weight = FontWeight.Black, maxLines = 1,
        )
        if (ui != null && !endless) {
            Spacer(Modifier.width(6.dp))
            T(
                ui.gbLimit?.let { trf("گیگابایت از %s", latinDigits(it)) } ?: tr("گیگابایت"),
                size = 14.sp, color = K.Sub, weight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(bottom = 6.dp),
            )
        }
    }
    Spacer(Modifier.height(gap))
    // پنل قدیمی که کل حجم را نمی‌دهد: سهمی نیست که نوارش کشیده شود
    if (ui == null || endless || ui.gbFrac != null) NeonBar(if (ui == null) 0f else ui.gbFrac ?: 1f, warn = warn)
    ui?.gbUsed?.let {
        Spacer(Modifier.height(gap))
        T(trf("حجم مصرف‌شده: %s گیگابایت", latinDigits(it)), size = 12.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1)
    }
}

/** یک کارت کوچک: آیکون و برچسب، مقدار درشت و یک خط کوچک زیرش */
@Composable
private fun RowScope.MiniCard(icon: DrawScope.(Color) -> Unit, label: String, value: String, foot: String, color: Color = K.Text) {
    KCard(Modifier.weight(1f).fillMaxHeight(), padding = D.S3, radius = D.RL) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(16.dp)) { icon(K.Gold) }
            Spacer(Modifier.width(6.dp))
            T(label, size = 12.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1, fit = true)
        }
        Spacer(Modifier.height(D.S2))
        T(value, size = 20.sp, color = color, weight = FontWeight.Black, maxLines = 1, fit = true)
        if (foot.isNotEmpty()) T(foot, size = 11.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1, fit = true)
    }
}

@Composable
private fun StatusPill(on: Boolean, text: String) {
    val c = if (on) K.Gold else K.Red
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape).background(c.copy(alpha = .10f)).border(1.dp, c.copy(alpha = .40f), shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).drawBehind {
            drawCircle(c.copy(alpha = .20f), size.minDimension * 1.15f)
            drawCircle(c.copy(alpha = .40f), size.minDimension * .8f)
            drawCircle(c, size.minDimension / 2)
        })
        Spacer(Modifier.width(8.dp))
        T(text, size = 11.5.sp, color = c, weight = FontWeight.Bold, maxLines = 1)
    }
}

/** یک کار فرعی: کاشی شیشه‌ای کم‌رنگ، آیکون بالا و اسم زیرش؛ هر سه هم‌اندازه. busy: در حال انجام، تا تمام شدنش دوباره زده نمی‌شود */
@Composable
private fun RowScope.ActionTile(label: String, onClick: () -> Unit, busy: Boolean = false, icon: DrawScope.(Color) -> Unit) {
    Column(
        Modifier.weight(1f).height(62.dp).softGlass(RoundedCornerShape(D.RM)).pressable(enabled = !busy, onClick = onClick).padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        if (busy) Spinner(20.dp) else Canvas(Modifier.size(20.dp)) { icon(K.Gold) }
        Spacer(Modifier.height(5.dp))
        T(label, size = 11.5.sp, color = if (busy) K.Sub else K.Text, weight = FontWeight.Bold, maxLines = 1, fit = true)
    }
}

/** ۱.۵۳: تمدید یا خرید در ربات روی همین حساب نشست: چه شد و حجم و انقضای تازه (همان عددهای تب «اشتراک من») */
data class PurchaseDone(val change: PurchaseChange, val gbLeft: String?, val expiry: String?)

/** کارت شیشه‌ای وسط صفحه: تیک به رنگ تم، «اشتراک شما با موفقیت فعال / تمدید شد»، حجم و انقضای تازه و «باشه» */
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
                    d.gbLeft?.let { if (it == "∞") tr("حجم نامحدود") else trf("حجم باقی‌مانده: %s", ltr(latinDigits("$it GB"))) },
                    d.expiry?.let { trf("انقضا: %s", ltr(latinDigits(it))) },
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

// ------------------------------------------------------------------ آیکون‌های تب «اشتراک من» (خطی، گرد، هم‌وزن نوار پایین)

/** تاج VIP سه‌پر (خطی) برای نشان سربرگ */
fun DrawScope.crownGlyph(c: Color) {
    val u = size.width / 24f
    iconPath("M5.4 16.2 4.6 9.4l4.2 3L12 7.2l3.2 5.2 4.2-3-.8 6.8z", c, 1.7f, Brush.verticalGradient(listOf(c.copy(alpha = .22f), c.copy(alpha = .04f))))
    iconPath("M6.2 18.8h11.6", c, 1.7f)
    for ((x, y) in listOf(4.6f to 8.3f, 12f to 6f, 19.4f to 8.3f)) drawCircle(c, .9f * u, Offset(x * u, y * u))
}

fun DrawScope.clockGlyph(c: Color) {
    iconPath("M12 3.8a8.2 8.2 0 1 0 0 16.4a8.2 8.2 0 1 0 0-16.4z", c, 1.9f, Brush.verticalGradient(listOf(c.copy(alpha = .22f), c.copy(alpha = .04f))))
    iconPath("M12 7.6V12l3 2", c, 1.9f)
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
