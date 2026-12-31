package cafe.kankipro.vpn

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// اجزای مشترک طراحی جدید (کارت، دکمه‌ی چندگزینه‌ای، پرچم، پینگ و …)

/**
 * سقف فریم انیمیشن‌های تزئینی (دکمه‌ی اتصال، ستاره‌ها، نقشه، لوگو).
 * گوشی ضعیف (رم کم، چهار هسته یا کمتر): ۳۰ فریم؛ بقیه ۶۰ فریم، حتی روی صفحه‌ی ۹۰ و ۱۲۰ هرتز.
 * انیمیشن‌ها فقط سر همین فاصله‌ها عوض می‌شوند، پس صفحه کمتر دوباره کشیده می‌شود و رشته‌ی اصلی برای لمس و اتصال آزاد می‌ماند.
 */
object Motion {
    @Volatile var lowEnd = false
        private set

    /** فاصله‌ی دو فریم (نانوثانیه)، با ۲ میلی‌ثانیه جا برای لرزش ساعت فریم */
    val frameNs: Long get() = if (lowEnd) 31_000_000L else 14_500_000L

    /** فریم‌های اخیر: چندتایشان دیر رسیدند (برای سبک شدن خودکار) */
    private var seen = 0
    private var late = 0

    /**
     * فاصله‌ی واقعی دو فریم پشت‌سرهم. اگر گوشی ۶۰ فریم را نگه نمی‌دارد (از ۹۰ فریم، ۲۵ تا بیش از ۲۴ میلی‌ثانیه)،
     * انیمیشن‌ها خودشان سبک می‌شوند: ۳۰ فریم و تزئین کمتر (همان حالت گوشی ضعیف)، تا آخر این بار باز بودن برنامه.
     * فقط وقتی برنامه جلوی چشم است و فریم می‌گیرد سنجیده می‌شود (مکث‌های بیش از ۲۵۰ میلی‌ثانیه، مثل برگشتن از پس‌زمینه، حساب نمی‌شوند).
     */
    fun frame(deltaNs: Long) {
        if (lowEnd || deltaNs <= 0 || deltaNs > 250_000_000L) return
        seen++
        if (deltaNs > 24_000_000L) late++
        if (seen >= 90) {
            if (late >= 25) lowEnd = true
            seen = 0; late = 0
        }
    }

    fun init(ctx: android.content.Context) {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java) ?: return
        val mem = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        lowEnd = am.isLowRamDevice || mem.totalMem < 3L * 1024 * 1024 * 1024 ||
            Runtime.getRuntime().availableProcessors() <= 4
    }
}

/**
 * false در تبی که زنده نگه داشته شده ولی دیده نمی‌شود، و در همه‌ی صفحه‌ها وقتی خود برنامه از جلوی چشم رفته ([Curtain]): انیمیشن‌ها و سنجش‌هایش
 * می‌ایستند و با برگشتن از همان‌جا ادامه می‌دهند
 */
val LocalShown = compositionLocalOf { true }

/** ساعت مشترک انیمیشن‌های تزئینی (ثانیه)، فقط سر فاصله‌ی Motion.frameNs جلو می‌رود */
@Composable
fun motionTime(): State<Float> {
    val s = remember { mutableFloatStateOf(0f) }
    val shown = LocalShown.current
    LaunchedEffect(shown) {
        if (!shown) return@LaunchedEffect
        val base = s.floatValue
        var start = 0L
        var last = 0L
        var prev = 0L
        while (true) {
            withFrameNanos { now ->
                if (prev != 0L) Motion.frame(now - prev)
                prev = now
                if (start == 0L) { start = now; last = now }
                if (now - last >= Motion.frameNs) {
                    // هر ساعت از صفر؛ دقت عدد اعشاری بعد از ساعت‌ها باز بودن برنامه کم نمی‌شود
                    s.floatValue = (base + (now - start) / 1e9f) % 3600f
                    last = now
                }
            }
        }
    }
    return s
}

/** متن فقط لاتین/عدد است؟ (برای انتخاب فونت Poppins و جهت چپ‌به‌راست) */
fun isLatin(s: String) = s.any { it.isLetterOrDigit() } && s.none { it in '؀'..'ۿ' }

/** متن لاتین (عدد و واحد) را وسط جمله‌ی فارسی جدا نگه می‌دارد تا جابه‌جا نشود */
fun ltr(s: String) = "\u2066" + s.replace(' ', '\u00A0') + "\u2069"

private val latinRun = Regex("[A-Za-z][A-Za-z0-9 .&+-]*[A-Za-z0-9]")

/** هر تکه‌ی لاتین یک جمله‌ی فارسی («DNS»، «Play Store») را جدا نگه می‌دارد تا ترتیب کلمه‌ها و نشانه‌های کنارش به هم نریزد */
fun isolateLatin(s: String) = if (s.any { it in '؀'..'ۿ' }) latinRun.replace(s) { "\u2066" + it.value + "\u2069" } else s

/** ساعت، دقیقه و ثانیه‌ی [seconds]، هر کدام دو رقم لاتین */
fun clockParts(seconds: Long): List<String> =
    listOf(seconds / 3600, seconds / 60 % 60, seconds % 60).map { String.format(java.util.Locale.US, "%02d", it) }

/**
 * زمان سپری‌شده «00:00:03». هر بخش نوشته‌ی جدای خودش است در یک ردیف همیشه چپ‌به‌راست؛ پس جای ساعت، دقیقه و ثانیه را چیدمان تعیین
 * می‌کند، نه جهت متن، و در فارسی روی هیچ گوشی‌ای برعکس نمی‌شود. رقم‌ها هم‌عرض‌اند ([NumT]).
 */
@Composable
fun ClockT(seconds: Long, size: TextUnit, color: Color) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.shrinkToFit().semantics(mergeDescendants = true) { }) {
            clockParts(seconds).forEachIndexed { i, part ->
                if (i > 0) NumT(":", size, color)
                NumT(part, size, color)
            }
        }
    }
}

/**
 * چیزی که در پهنای جایش جا نشود (قلم بزرگ گوشی، گوشی باریک)، در همان چیدمان اول یک‌جا و به اندازه‌ی لازم کوچک می‌شود، نه پله‌پله در چند فریم. فقط متنی که
 * با [LEAST_FIT] هم جا نشود «…» می‌گیرد: هیچ نوشته‌ای، قلم گوشی هر چه باشد، از این سهم اندازه‌ی معمول خودش ریزتر نمی‌شود.
 */
internal fun Modifier.shrinkToFit() = layout { m, c ->
    val most = if (c.hasBoundedWidth) (c.maxWidth * maxOf(fontScale, 1f) / LEAST_FIT).toInt() else Constraints.Infinity
    // دقیقاً پهنای خود نوشته، نه بیشتر: متنی که قاب بزرگ‌تری بگیرد درخشش دورش بریده می‌شود
    val p = m.measure(c.copy(maxWidth = m.maxIntrinsicWidth(c.maxHeight).coerceIn(c.minWidth, most)))
    val k = if (p.width > c.maxWidth) c.maxWidth / p.width.toFloat() else 1f
    layout((p.width * k).roundToInt(), (p.height * k).roundToInt()) {
        if (k < 1f) p.placeWithLayer(0, 0) { scaleX = k; scaleY = k; transformOrigin = TransformOrigin(0f, 0f) } else p.place(0, 0)
    }
}

private const val LEAST_FIT = .68f

/** پیامی که کاربر می‌بیند و اگر خبر یک خطاست کد کوتاهش برای پشتیبانی (docs/ERROR-CODES.md)؛ با هم می‌آیند و با هم می‌روند */
data class Told(val text: String, val code: String? = null)

/** کد کوتاه یک خطا زیر متن همان خطا («کد: K-103»): ریز، خاکستری و خود کد با قلم هم‌عرض لاتین، فقط برای خواندن به پشتیبانی */
@Composable
fun CodeMark(code: String, modifier: Modifier = Modifier) {
    val words = trf("کد: %s", ltr(code))
    val at = words.indexOf(code)
    Text(
        AnnotatedString(words, listOf(AnnotatedString.Range(SpanStyle(fontFamily = FontFamily.Monospace), at, at + code.length))),
        modifier.testTag("code_mark"), maxLines = 1, softWrap = false,
        style = TextStyle(
            fontFamily = Vazir, fontWeight = FontWeight.Medium, fontSize = 10.sp, color = K.Sub,
            textDirection = if (LangState.en) TextDirection.Ltr else TextDirection.Rtl,
        ),
    )
}

/** متنی که خودش فونت مناسب (فارسی یا لاتین) را انتخاب می‌کند */
@Composable
fun AutoText(
    text: String, size: TextUnit = 14.sp, color: Color = K.Text, weight: FontWeight = FontWeight.Bold, modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE, fit: Boolean = false,
) {
    val latin = isLatin(tr(text))
    T(text, size = size, color = color, weight = weight, font = if (latin) Poppins else Vazir, ltr = latin, modifier = modifier, maxLines = maxLines, fit = fit)
}

/** کارت اصلی طراحی جدید: شیشه‌ی تیره با لبه‌ی طلایی ملایم */
@Composable
fun KCard(
    modifier: Modifier = Modifier,
    padding: Dp = D.CardPad,
    radius: Dp = D.RL,
    border: Color = K.Gold.copy(alpha = .22f),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier
            .goldGlass(shape, tint = border.copy(alpha = 1f))
            .padding(padding),
        content = content,
    )
}

/**
 * دو لبه‌ی یک صفحه‌ی اسکرولی: تا چیزی آن‌طرف‌تر مانده نرم محو می‌شود (نه بریده)؛ بالا درست زیر سربرگ، تا هیچ نوشته‌ای به لوگو نرسد. به اول یا آخر که رسید همان لبه
 * کامل پیداست.
 */
fun Modifier.edgeFade(scroll: ScrollState, up: Dp = 14.dp, down: Dp = 28.dp): Modifier = drawWithContent {
    val top = up.toPx()
    val end = down.toPx()
    val before = (scroll.value / top).coerceIn(0f, 1f)
    val after = ((scroll.maxValue - scroll.value) / end).coerceIn(0f, 1f)
    if (before <= 0f && after <= 0f) { drawContent(); return@drawWithContent }
    // لایه‌ی جدا، تا فقط خود محتوا محو شود نه زمینه‌ی پشتش
    drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint()) }
    drawContent()
    fun fade(k: Float, from: Float, to: Float) =
        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 1f - k), Color.Black), from, to), Offset(0f, minOf(from, to)), Size(size.width, kotlin.math.abs(to - from)), blendMode = BlendMode.DstIn)
    if (before > 0f) fade(before, 0f, top)
    if (after > 0f) fade(after, size.height, size.height - end)
    drawIntoCanvas { it.restore() }
}

/** یک گزینه‌ی دکمه‌ی چندگزینه‌ای */
data class SegItem(val key: String, val label: String, val icon: String? = null, val enabled: Boolean = true)

/** دکمه‌ی چندگزینه‌ای (مثل انتخاب پروتکل)؛ گزینه‌ی انتخاب‌شده طلایی می‌شود */
@Composable
fun Segmented(items: List<SegItem>, selected: String, modifier: Modifier = Modifier, enabled: Boolean = true, onSelect: (String) -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    Row(
        modifier.fillMaxWidth().height(D.BtnS + D.S1).clip(shape)
            .goldGlass(shape)
            .padding(D.S1),
        horizontalArrangement = Arrangement.spacedBy(D.S1),
    ) {
        items.forEach { item ->
            val sel = item.key == selected
            val on = enabled && item.enabled
            val lit = picked(sel)
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(D.RS)).clickable(enabled = on && !sel) { onSelect(item.key) },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.matchParentSize().graphicsLayer { alpha = lit.value }.goldFill(RoundedCornerShape(D.RS)))
                PickText({ lit.value }) { bold ->
                    val tc = if (bold) K.OnPrimary else if (on) K.Text else K.Sub.copy(alpha = .45f)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        item.icon?.let { ic -> MiniIcon(ic, tc, 13.dp); Spacer(Modifier.width(4.dp)) }
                        AutoText(item.label, size = 12.sp, color = tc, weight = if (bold) FontWeight.Black else FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/** پرچم کشور داخل یک دایره‌ی تیره با حلقه‌ی تم؛ وقتی کشوری در کار نیست ([NO_FLAG]) کره‌ی زمین همه‌ی دایره را می‌گیرد */
@Composable
fun FlagBadge(flag: String, size: Dp = D.Flag, ring: Color = K.Gold.copy(alpha = .55f)) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(Brush.radialGradient(listOf(K.Surface, K.Panel)))
            .border(1.5.dp, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) { if (flag == NO_FLAG) Globe(Modifier.fillMaxSize()) else T(flag, size = (size.value * .46f).sp, weight = FontWeight.Normal) }
}

/** فلش «ادامه» که با جهت صفحه (فارسی/انگلیسی) برمی‌گردد */
@Composable
fun Chevron(color: Color = K.Sub, size: Dp = 14.dp) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val sw = w * .14f
        val x0 = if (rtl) w * .62f else w * .38f
        val x1 = if (rtl) w * .32f else w * .68f
        drawLine(color, Offset(x0, w * .2f), Offset(x1, w * .5f), sw, StrokeCap.Round)
        drawLine(color, Offset(x1, w * .5f), Offset(x0, w * .8f), sw, StrokeCap.Round)
    }
}

/** فلش بازشو با همان خط [Chevron]: بسته رو به پایین؛ با باز شدن نرم برمی‌گردد رو به بالا */
@Composable
fun ChevronDown(open: Boolean, color: Color = K.Sub, size: Dp = 14.dp) {
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(220), label = "chevronDown")
    Canvas(Modifier.size(size).graphicsLayer { rotationZ = turn }) {
        val w = this.size.width
        val sw = w * .14f
        drawLine(color, Offset(w * .2f, w * .35f), Offset(w * .5f, w * .65f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * .5f, w * .65f), Offset(w * .8f, w * .35f), sw, StrokeCap.Round)
    }
}

/** چرخنده‌ی کوچک «در حال انجام» */
@Composable
fun Spinner(size: Dp = 16.dp, color: Color = K.Gold) {
    val t = rememberInfiniteTransition(label = "sp")
    val a by t.animateFloat(0f, 360f, infiniteRepeatable(tween(850, easing = LinearEasing)), label = "a")
    Canvas(Modifier.size(size)) {
        rotate(a) { drawArc(color, 0f, 270f, false, style = Stroke(this.size.width * .14f, cap = StrokeCap.Round)) }
    }
}

/**
 * دکمه‌ی گرد کریستالی (۱.۳۲) برای همه‌ی دکمه‌های گرد (سربرگ، حالت‌ها، آیکون‌ها): سایه‌ی عمیق زیرش، رویه‌ی شیشه‌ای
 * تیره با برق بالا، لبه‌ی گرادیانی (سفید بالا، رنگ پایین). lit: ۰ عادی تا ۱ انتخاب‌شده (ته‌رنگ رنگ داخل شیشه، حلقه‌ی
 * نئونی کامل و درخشش ملایم).
 */
fun Modifier.raisedCircle(tint: Color, lit: Float = 0f): Modifier = this
    .drawBehind {
        val o = CircleShape.createOutline(size, layoutDirection, this)
        liftShadow(o, 5.dp.toPx(), .5f)
        if (lit > .01f) for ((w, a) in listOf(12f to .06f, 7f to .12f, 3f to .24f)) drawCircle(tint.copy(alpha = a * lit), size.minDimension / 2, style = Stroke(w.dp.toPx()))
    }
    .clip(CircleShape)
    .background(
        Brush.verticalGradient(
            listOf(lerp(lerp(K.BgMid, K.Frost, .13f), tint, .08f + .14f * lit), lerp(lerp(K.BgMid, Color.Black, .42f), tint, .06f + .04f * lit)),
        ),
    )
    .drawWithContent {
        val r = size.minDimension / 2
        drawCircle(Brush.radialGradient(listOf(K.Frost.copy(alpha = .12f), Color.Transparent), Offset(size.width * .34f, size.height * .2f), r * .95f), r)
        // سایه‌ی داخلی پایین و برق نیم‌دایره‌ی بالا (کلاهک شیشه)
        drawCircle(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .35f)), startY = size.height * .55f, endY = size.height), r)
        drawOval(
            Brush.verticalGradient(listOf(K.Frost.copy(alpha = .20f), Color.Transparent), startY = 0f, endY = size.height * .46f),
            Offset(size.width * .16f, size.height * .04f), Size(size.width * .68f, size.height * .44f),
        )
        if (lit > .01f) drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = .22f * lit), Color.Transparent), center, r), r)
        drawContent()
    }
    .border(
        (1f + .4f * lit).dp,
        Brush.linearGradient(
            listOf(
                lerp(K.Rim.copy(alpha = .7f), lerp(tint, Color.White, .5f), lit),
                lerp(K.Rim.copy(alpha = .08f), tint, lit),
                Color.Black.copy(alpha = .4f * (1f - lit)),
                tint.copy(alpha = .5f + .5f * lit),
            ),
        ),
        CircleShape,
    )

/** دکمه‌ی گرد آیکون‌دار: شیشه‌ی مات با لبه‌ی نازک؛ [label] برای صفحه‌خوان */
@Composable
fun RoundIcon(label: String, size: Dp = D.IconBox, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.size(size).softGlass(CircleShape).semantics { contentDescription = tr(label); role = Role.Button }
            .pressable(scale = .92f, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** خط جداکننده‌ی افقی */
@Composable
fun HDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(K.Gold.copy(alpha = .10f)))
}

/** دکمه‌ی کوچک طلایی (برجسته) */
@Composable
fun SmallGold(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RS)
    Box(
        modifier.height(D.BtnS).goldFill(shape)
            .pressable(onClick = onClick).padding(horizontal = D.S4),
        contentAlignment = Alignment.Center,
    ) { T(text, size = 13.sp, color = K.OnPrimary, weight = FontWeight.Black) }
}

/** دکمه‌ی کوچک شیشه‌ای (۱.۳۲) با نوشته‌ی رنگی */
@Composable
fun SmallLine(text: String, modifier: Modifier = Modifier, color: Color = K.Gold, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RS)
    Box(
        modifier.height(D.BtnS).goldGlass(shape).pressable(onClick = onClick).padding(horizontal = D.S3),
        contentAlignment = Alignment.Center,
    ) { T(text, size = 13.sp, color = color, weight = FontWeight.Bold) }
}

/** عنوان یک صفحه */
@Composable
fun Heading(title: String) = T(title, size = D.TxtPage, color = K.Text, weight = FontWeight.Black)

/** پیام کوتاه تا این مدت می‌ماند */
private const val TOAST_MS = 2_000L

/** لبه‌های امن صفحه: نوارهای سیستم و بریدگی دوربین. زمینه‌ها تا خود لبه‌ی نمایشگر می‌روند و فقط محتوا از این لبه‌ها فاصله می‌گیرد */
val SafeEdges: WindowInsets @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

@Composable
fun Modifier.safeEdges(): Modifier = windowInsetsPadding(SafeEdges)

/** برقی آرام با رنگ [light] که روی زمینه‌ی [base] از یک سر تا سر دیگر رد می‌شود؛ [time]: [motionTime] */
internal fun DrawScope.glintBrush(time: Float, base: Color, light: Color): Brush {
    val at = size.width * (-.6f + 2.2f * (time / 1.1f % 1f))
    return Brush.horizontalGradient(listOf(base, light, base), at - size.width * .6f, at + size.width * .6f)
}

/** جای چیزی که هنوز در راه است: نوار باریکی به رنگ تم با برقی آرام */
@Composable
fun Shimmer(modifier: Modifier) {
    val clock = motionTime()
    Canvas(modifier) { drawRoundRect(glintBrush(clock.value, K.Gold.copy(alpha = .16f), K.Gold.copy(alpha = .60f)), cornerRadius = CornerRadius(size.height / 2)) }
}

/** پیام کوتاه بعد از [TOAST_MS] خودش می‌رود؛ پیام تازه زمان را از اول می‌گیرد، و پیامی که زیر صفحه‌ی شروع آمده تا دیده شدن خانه می‌ماند */
@Composable
fun ToastTimer(text: String?, onGone: () -> Unit) {
    val seen = LocalShown.current
    LaunchedEffect(text, seen) {
        if (text != null && seen) { kotlinx.coroutines.delay(TOAST_MS); onGone() }
    }
}

/**
 * پیام کوتاه شیشه‌ای شناور به رنگ تم، درست بالای نوار تب‌ها، در دو تب دیگر و روی پنل باز (در خانه همان پیام در قاب پینگ و سرعت می‌آید: [StatsCard]). لمس را
 * نمی‌گیرد و تا پایان محو شدن متنش همان می‌ماند.
 */
@Composable
fun GlassToast(text: String?, code: String? = null) {
    val said = rememberLast(text?.let { Told(it, code) })
    Box(Modifier.fillMaxSize().safeEdges().padding(start = D.S5, end = D.S5, bottom = NAV_ROOM + D.S1), contentAlignment = Alignment.BottomCenter) {
        Hover(text != null) {
            val shape = RoundedCornerShape(50)
            Row(
                Modifier.testTag("toast").goldGlass(shape).border(1.dp, K.Gold.copy(alpha = .45f), shape).padding(horizontal = D.S4, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Dot(K.Gold, 7.dp)
                Spacer(Modifier.width(D.S2))
                Column {
                    T(said?.text.orEmpty(), size = 13.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 2)
                    said?.code?.let { CodeMark(it) }
                }
            }
        }
    }
}
