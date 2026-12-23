@file:OptIn(ExperimentalTextApi::class)

package cafe.kankipro.vpn

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

// ------------------------------------------------------------------ رنگ‌ها

/**
 * یک تم رنگی کامل. هر تم یک خانواده‌ی رنگی بسته است و همه‌ی رنگ‌های معنایی (وصل، دو حالت، خطا،
 * هشدار، کشور شما روی نقشه) را خودش و از همان خانواده می‌دهد.
 */
class Palette(
    val id: String,
    val gold: Color, val goldLight: Color, val goldDeep: Color, val shine: Color,
    val ink: Color, val text: Color, val sub: Color,
    val bgTop: Color, val bgMid: Color, val bgBottom: Color,
    val surface: Color, val panel: Color, val onGold: Color, val accent: Color,
    /** حالت «وصل» (نقطه‌ها، خط مسیر روی نقشه، کارت سرور وصل، نوشته‌ی «متصل») */
    val connected: Color,
    /** رنگ دو حالت: گیمینگ و ضد فیلتر */
    val modeGame: Color, val modeAnti: Color,
    /** رنگ WireGuard */
    val protoWg: Color,
    /** خطا (فقط جای خطا) و هشدار (حجم یا زمان کم، پینگ متوسط) */
    val danger: Color, val warn: Color,
    /** کشور خود کاربر روی نقشه */
    val userCountry: Color,
    /** رنگ دوم هر تم (۱.۳۴): گرادیان نورها، لبه‌های شیشه و نوارها از رنگ اصلی به این رنگ می‌رود تا ظاهر یکنواخت نباشد */
    val gold2: Color,
    /** رویه‌ی دکمه‌های پر و کلید روشن (از بالا-چپ به پایین-راست) و رنگ نوشته و آیکون روی آن، با کنتراست دست‌کم ۴.۵ به ۱ */
    val fill: Color, val fillEnd: Color, val onFill: Color,
)

/** نوشته‌ی روی دکمه‌های پر: تم‌های روشن (طلایی، فیروزه‌ای) تیره، تم‌های پررنگ (سبز، قرمز) سفید */
private const val DARK_ON_FILL = 0xFF0B0B0C
private const val LIGHT_ON_FILL = 0xFFFFFFFF

/**
 * تم‌های شیشه‌ای (۱.۳۲، طرح «Kanki Glass»): هر تم فقط یک زمینه و یک رنگ نئونی دارد و همه‌ی رنگ‌های معنایی
 * (وصل، دو حالت، نوار پایین، …) از همین دو ساخته می‌شوند، تا کل برنامه یکدست بماند.
 * زمینه‌ها همه اوبسیدین تیره‌اند (حدود ‎#0A0A0A‎) با ته‌رنگ خیلی کم همان تم، و متن‌ها و لبه‌ها خاکستری خنثی: هیچ آبی یا سبزی از یک تم به
 * تم دیگر نمی‌رسد. خطا و هشدار در همه‌ی تم‌ها یکی‌اند. fill و fillEnd: رویه‌ی دکمه‌های پر؛ در تم نئون سبز و قرمز تیره‌تر از خود نئون، تا نوشته‌ی سفید
 * رویشان خوانا باشد (سفید روی خود سبز نئون ۱.۵ به ۱ بود).
 */
private fun glassTheme(id: String, bg: Long, accent: Long, accent2: Long, fill: Long, fillEnd: Long, onFill: Long): Palette {
    val b = Color(bg)
    val a = Color(accent)
    val hi = lerp(a, Color.White, .40f)
    val deep = lerp(a, Color.Black, .45f)
    return Palette(
        id, a, hi, deep, lerp(a, Color.White, .75f),
        lerp(b, Color.Black, .55f), Color(0xFFF4F4F5), Color(0xFFAFAFB2),
        lerp(b, Color.White, .035f), b, lerp(b, Color.Black, .45f),
        lerp(b, Color.White, .07f).copy(alpha = .90f), lerp(b, Color.Black, .30f).copy(alpha = .96f), Color(DARK_ON_FILL),
        accent = hi,
        connected = a,
        modeGame = a, modeAnti = a, protoWg = a,
        danger = Color(0xFFFF6C65), warn = Color(0xFFFFC24A),
        userCountry = hi,
        gold2 = Color(accent2),
        fill = Color(fill), fillEnd = Color(fillEnd), onFill = Color(onFill),
    )
}

/** چهار تم برنامه؛ اولی پیش‌فرض است و هر تم ذخیره‌شده‌ی نسخه‌های قبل که دیگر نیست هم به همان می‌رسد ([AppState]) */
val Themes: List<Palette> = listOf(
    // سبز نئون؛ رنگ دوم سبزآبی
    glassTheme("kanki", 0xFF0A0B0A, 0xFF2BEE34, 0xFF19E6C1, 0xFF0B7F1C, 0xFF06655A, LIGHT_ON_FILL),
    // قرمز نئون آتشی؛ رنگ دوم سرخابی
    glassTheme("vulcan", 0xFF0E090A, 0xFFFF3326, 0xFFFF2A6D, 0xFFD3281C, 0xFFA30F3C, LIGHT_ON_FILL),
    // طلای مات روی زمینه‌ی تقریباً سیاه؛ رنگ دوم برنز
    glassTheme("malt", 0xFF0D0B08, 0xFFE3B64E, 0xFFBE8A32, 0xFFE9C063, 0xFFC08C35, DARK_ON_FILL),
    // فیروزه‌ای خنک؛ رنگ دوم آبی یخی
    glassTheme("tiffany", 0xFF080B0C, 0xFF16E6D2, 0xFF4FACFE, 0xFF1BE3D0, 0xFF45A9F5, DARK_ON_FILL),
)

/** نام هر تم در تنظیمات */
val ThemeNames = mapOf("kanki" to "Kanki Default", "vulcan" to "Vulcanico", "malt" to "Gold Matt", "tiffany" to "Tiffany Pro")

/** ترکیب دو پالت (برای تغییر نرم تم) */
fun lerpPalette(a: Palette, b: Palette, f: Float) = Palette(
    b.id,
    lerp(a.gold, b.gold, f), lerp(a.goldLight, b.goldLight, f), lerp(a.goldDeep, b.goldDeep, f), lerp(a.shine, b.shine, f),
    lerp(a.ink, b.ink, f), lerp(a.text, b.text, f), lerp(a.sub, b.sub, f),
    lerp(a.bgTop, b.bgTop, f), lerp(a.bgMid, b.bgMid, f), lerp(a.bgBottom, b.bgBottom, f),
    lerp(a.surface, b.surface, f), lerp(a.panel, b.panel, f),
    lerp(a.onGold, b.onGold, f), lerp(a.accent, b.accent, f),
    connected = lerp(a.connected, b.connected, f),
    modeGame = lerp(a.modeGame, b.modeGame, f),
    modeAnti = lerp(a.modeAnti, b.modeAnti, f), protoWg = lerp(a.protoWg, b.protoWg, f),
    danger = lerp(a.danger, b.danger, f), warn = lerp(a.warn, b.warn, f),
    userCountry = lerp(a.userCountry, b.userCountry, f),
    gold2 = lerp(a.gold2, b.gold2, f),
    fill = lerp(a.fill, b.fill, f), fillEnd = lerp(a.fillEnd, b.fillEnd, f), onFill = lerp(a.onFill, b.onFill, f),
)

object ThemeState {
    var current: Palette by androidx.compose.runtime.mutableStateOf(Themes[0])
        private set
    /** تم هدف؛ current با انیمیشن به آن می‌رسد (animate را در قاب اصلی صدا بزنید) */
    var targetId: String by androidx.compose.runtime.mutableStateOf(Themes[0].id)
        private set
    private var from: Palette = Themes[0]

    fun set(id: String) {
        val t = Themes.firstOrNull { it.id == id } ?: Themes[0]
        if (t.id == targetId && current.id == t.id) return
        from = current
        targetId = t.id
    }

    /** تم ذخیره‌شده همان لحظه‌ی باز شدن برنامه، بی انیمیشن: اسپلش و صفحه‌ی ورود کد از اول با رنگ تم کاربرند (نه سبز پیش‌فرض) */
    fun snap(id: String) {
        val t = Themes.firstOrNull { it.id == id } ?: Themes[0]
        from = t; targetId = t.id; current = t
    }

    /** عوض شدن تم را نرم می‌کند (رنگ‌ها در ۴۲۰ میلی‌ثانیه از تم قبلی به تم تازه می‌رسند) */
    @Composable
    fun animate() {
        val target = Themes.firstOrNull { it.id == targetId } ?: Themes[0]
        androidx.compose.runtime.LaunchedEffect(targetId) {
            if (current.id == target.id) return@LaunchedEffect
            val start = from
            androidx.compose.animation.core.Animatable(0f).animateTo(1f, tween(420, easing = FastOutSlowInEasing)) {
                current = lerpPalette(start, target, value)
            }
            current = target
        }
    }
}

object K {
    val Gold: Color get() = ThemeState.current.gold
    val GoldLight: Color get() = ThemeState.current.goldLight
    val GoldDeep: Color get() = ThemeState.current.goldDeep
    /** رنگ دوم تم (گرادیان نورها و لبه‌ها) */
    val Gold2: Color get() = ThemeState.current.gold2
    val Shine: Color get() = ThemeState.current.shine
    val Ink: Color get() = ThemeState.current.ink
    val Text: Color get() = ThemeState.current.text
    val Sub: Color get() = ThemeState.current.sub
    /** پله‌های گرادیان پس‌زمینه‌ی هر تم (بالا، وسط، پایین) */
    val BgTop: Color get() = ThemeState.current.bgTop
    val BgMid: Color get() = ThemeState.current.bgMid
    val BgBottom: Color get() = ThemeState.current.bgBottom
    val Line: Color get() = ThemeState.current.gold.copy(alpha = .25f)
    /** نور لبه و برق شیشه: سفید با ته‌رنگ همان تم، نه سفید سرد یکسان */
    val Rim: Color get() = lerp(ThemeState.current.gold, Color.White, .82f)
    val Surface: Color get() = ThemeState.current.surface
    val Panel: Color get() = ThemeState.current.panel
    /** نقش تیره روی خود رنگ نئونی تم (قفل صفحه‌ی ورود)؛ روی دکمه‌های پر: [OnFill] */
    val OnGold: Color get() = ThemeState.current.onGold
    val Fill: Color get() = ThemeState.current.fill
    val FillEnd: Color get() = ThemeState.current.fillEnd
    val OnFill: Color get() = ThemeState.current.onFill
    val Accent: Color get() = ThemeState.current.accent
    /** سبز «خوب» ثابت در همه‌ی تم‌ها (پینگ، پایداری، وضعیت فعال)؛ رنگ‌های وضعیت با تم عوض نمی‌شوند: سبز خوب، زرد متوسط، قرمز بد */
    val Good = Color(0xFF3BE36B)
    /** رنگ «وصل / فعال» (اسمش از قدیم مانده)؛ هر تم رنگ خودش را دارد: زمرد، نعنایی یخی یا آبی‌آسمانی نئونی */
    val Green: Color get() = ThemeState.current.connected
    /** خطا، با تُن همان تم */
    val Red: Color get() = ThemeState.current.danger
    /** هشدار (حجم یا زمان کم)، با تُن همان تم */
    val Warn: Color get() = ThemeState.current.warn
    val UserCountry: Color get() = ThemeState.current.userCountry
}

fun glow(c: Color, r: Float = 22f) = Shadow(color = c.copy(alpha = .75f), offset = Offset.Zero, blurRadius = r)

// ------------------------------------------------------------------ توکن‌های دیزاین

/**
 * سیستم اندازه‌های ثابت کل برنامه:
 * فاصله‌گذاری فقط از این پله‌ها (۴، ۸، ۱۲، ۱۶، ۲۰، ۲۴) و گردی گوشه‌ها فقط از RT تا RX.
 * هر اندازه‌ی دیگری (ارتفاع ردیف، دکمه، آیکون، پرچم) هم فقط از همین‌جا خوانده می‌شود.
 */
object D {
    val S1 = 4.dp
    val S2 = 8.dp
    val S3 = 12.dp
    val S4 = 16.dp
    val S5 = 20.dp
    val S6 = 24.dp
    /** گردی گوشه‌ها: T برچسب، S چیپ و ردیف، M دکمه و کارت کوچک، L کارت، XL پنل و کارت بزرگ */
    val RT = 8.dp
    val RS = 12.dp
    val RM = 16.dp
    val RL = 20.dp
    val RX = 26.dp
    /** ارتفاع دکمه‌ی اصلی هر صفحه (تست دوباره، تمدید سرویس، …) */
    val BtnH = 48.dp
    /** ارتفاع دکمه‌های کوچک (دوباره، بروزرسانی، کپی کد، …) */
    val BtnS = 36.dp
    /** حاشیه‌ی کناری همه‌ی صفحه‌ها */
    val PagePad = 16.dp
    /** padding داخلی همه‌ی کارت‌ها و فاصله‌ی بین کارت‌ها */
    val CardPad = 12.dp
    /** ارتفاع ثابت ردیف‌های لیستی: ردیف اصلی (کشور، تنظیمات، سرور پنل) و ردیف داخلی (کانفیگ داخل کارت باز) */
    val RowH = 52.dp
    val RowS = 40.dp
    /** پنل‌های سرور: قرص پروتکل و سوییچ «همه / مستقیم / تانل» */
    val PillH = 32.dp
    val SideH = 36.dp
    /** آیکون ردیف‌ها، ظرف آیکون و پرچم */
    val Icon = 20.dp
    val IconBox = 36.dp
    val Flag = 32.dp
    /** متن‌ها: عنوان صفحه، عنوان کارت/ردیف، زیرعنوان */
    val TxtPage = 20.sp
    val TxtTitle = 14.sp
    val TxtSub = 11.sp
    /** ردیف‌های صفحه‌ی خانه (S: گوشی کوتاه، LocalCompact) */
    val HomeRow = 56.dp
    val HomeRowS = 50.dp
}

/**
 * لمسی با فیدبک فشردن (کمی کوچک می‌شود و با فنر برمی‌گردد)؛ به‌جای clickable برای دکمه‌ها و کارت‌های مهم.
 */
@Composable
fun Modifier.pressable(enabled: Boolean = true, scale: Float = .965f, onClick: () -> Unit): Modifier {
    val s = remember { Animatable(1f) }
    // the gesture detector lives across recompositions (keyed on enabled only): it must call the newest lambda, never the
    // one captured at its first composition (a row's server, a button's state)
    val currentOnClick by rememberUpdatedState(onClick)
    return this
        .graphicsLayer { scaleX = s.value; scaleY = s.value }
        .pointerInput(enabled) {
            detectTapGestures(
                onPress = {
                    if (!enabled) return@detectTapGestures
                    s.animateTo(scale, tween(90))
                    tryAwaitRelease()
                    s.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
                },
                onTap = { if (enabled) currentOnClick() },
            )
        }
}

/**
 * عدد زنده (پینگ، سرعت، شمار، حجم): همیشه رقم لاتین ([latinDigits])، چپ‌به‌راست و هم‌عرض تا با عوض شدن عدد چیزی نلرزد. هر دو زبان با
 * وزیر: رقم‌های Poppins هم‌عرض نیستند و ویژگی tnum هم ندارد.
 */
@Composable
fun NumT(text: String, size: TextUnit, color: Color, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Bold) =
    T(text, size = size, color = color, weight = weight, modifier = modifier, ltr = true, maxLines = 1, tnum = true)

@Composable
fun T(
    text: String,
    size: TextUnit = 15.sp,
    color: Color = K.Text,
    weight: FontWeight = FontWeight.Bold,
    font: FontFamily = Vazir,
    shadow: Shadow? = null,
    modifier: Modifier = Modifier,
    ltr: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
    /** متن تا ۷۰٪ کوچک می‌شود تا در همان تعداد خط کامل جا شود (بی «…») */
    fit: Boolean = false,
    /** رقم‌های هم‌عرض (فقط فونت وزیر) */
    tnum: Boolean = false,
) {
    val s = latinDigits(tr(text))
    var scale by remember(s, size) { mutableFloatStateOf(1f) }
    Text(
        s, modifier = modifier,
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE || (fit && scale > .7f)) TextOverflow.Clip else TextOverflow.Ellipsis,
        onTextLayout = { r -> if (fit && r.hasVisualOverflow && scale > .7f) scale = (scale - .05f).coerceAtLeast(.7f) },
        style = TextStyle(
            fontFamily = font, fontWeight = weight, fontSize = if (fit) size * scale else size, color = color, shadow = shadow,
            fontFeatureSettings = if (tnum) "tnum" else null,
            // جمله‌ی فارسی که با کلمه‌ی لاتین شروع می‌شود (مثل «Amnezia برای …») هم راست‌به‌چپ بماند
            textDirection = when {
                ltr -> TextDirection.Ltr
                s.any { it in '\u0600'..'\u06FF' } -> TextDirection.Rtl
                else -> TextDirection.Content
            },
        ),
    )
}

// ------------------------------------------------------------------ پس‌زمینه‌ی متحرک

/**
 * پس‌زمینه‌ی شیشه‌ای (۱.۳۲): گرادیان آرام زمینه‌ی تم از بالا به پایین و یک هاله‌ی خیلی کم‌رنگ رنگ تم پشت دکمه‌ی اتصال؛ پشت نقشه هیچ
 * هاله‌ای نیست، تا نقشه روی سیاه تمیز بنشیند (۱.۵۶). ثابت است و هر فریم کشیده نمی‌شود.
 * calm: صفحه‌های آرام (ورود، شروع): هاله کم‌رنگ‌تر.
 */
@Composable
fun KankiBackground(accent: Color = K.Gold, calm: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(K.Ink)) {
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                val w = size.width
                val h = size.height
                drawRect(Brush.verticalGradient(listOf(K.BgTop, K.BgMid, K.BgBottom)))
                val k = if (calm) .7f else 1f
                val glow = Offset(w * .5f, h * .56f)
                drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = .05f * k), Color.Transparent), glow, w * .7f), w * .7f, glow)
                // وینیت ملایم: لبه‌ها کمی تیره‌تر
                drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .35f)), Offset(w / 2, h * .5f), size.maxDimension * .75f))
            },
        )
        content()
    }
}

// ------------------------------------------------------------------ لوگو

/**
 * لوگوی کانکی (۱.۳۳، همان طرح آیکون برنامه): حلقه‌ی شیشه‌ای تیره با لبه‌ی نئونی و حرف K بولد هندسی (مسیر، نه فونت) با گرادیان
 * رنگ تم. animate: حلقه‌ی نور دور لبه آرام می‌چرخد. sweep: جای نوار نور روی شیشه (۰ تا ۱؛ منفی = بدون نوار). glow: هاله‌ی پشت (۰ تا ۱).
 */
@Composable
fun Logo3D(size: Dp, animate: Boolean = false, sweep: Float = -1f, glow: Float = 0f) {
    val clock = if (animate) motionTime() else null
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val r = w / 2
        val c = center
        val a = K.Gold
        if (glow > 0f) drawCircle(Brush.radialGradient(listOf(a.copy(alpha = .38f * glow), Color.Transparent), c, r * 1.7f), r * 1.7f, c)
        // سایه‌ی نرم زیر نشان
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .6f), Color.Transparent), c + Offset(0f, r * .12f), r * 1.15f), r * 1.15f, c + Offset(0f, r * .12f))
        // بدنه‌ی شیشه‌ی تیره
        drawCircle(Brush.linearGradient(listOf(lerp(K.BgMid, Color.White, .10f), lerp(K.BgMid, Color.Black, .55f)), Offset(w * .2f, 0f), Offset(w * .7f, w)), r, c)
        drawCircle(Brush.radialGradient(listOf(a.copy(alpha = .14f), Color.Transparent), Offset(c.x, w * 1.02f), r), r, c)
        // لبه‌ی نئونی: روشن بالا-چپ، رنگ تم، تیره‌تر پایین-راست
        val rimW = maxOf(1.3.dp.toPx(), w * .045f)
        drawCircle(a.copy(alpha = .22f), r - rimW / 2, c, style = Stroke(rimW * 2.2f))
        drawCircle(
            Brush.linearGradient(listOf(lerp(a, Color.White, .55f), a, K.Gold2), Offset(w * .1f, w * .05f), Offset(w * .9f, w)),
            r - rimW / 2, c, style = Stroke(rimW),
        )
        drawCircle(a.copy(alpha = .25f), r * .86f, c, style = Stroke(maxOf(.6.dp.toPx(), w * .012f)))
        // برق شیشه بالا
        drawOval(Brush.verticalGradient(listOf(Color.White.copy(alpha = .22f), Color.Transparent), startY = c.y - r * .78f, endY = c.y - r * .2f),
            Offset(c.x - r * .6f, c.y - r * .8f), Size(r * 1.2f, r * .62f))
        // حرف K: مسیر هندسی در کادر ۳۱×۳۲ (همان آیکون برنامه)، وسط دایره
        val k = r * 1.08f / 32f
        val ox = c.x - 15.5f * k
        val oy = c.y - 16f * k
        val pts = floatArrayOf(0f, 0f, 7.5f, 0f, 7.5f, 12.2f, 20f, 0f, 30.2f, 0f, 15.6f, 14.2f, 31f, 32f, 21f, 32f, 10.6f, 19.6f, 7.5f, 22.6f, 7.5f, 32f, 0f, 32f)
        val kp = Path().apply {
            moveTo(ox + pts[0] * k, oy + pts[1] * k)
            var i = 2
            while (i < pts.size) { lineTo(ox + pts[i] * k, oy + pts[i + 1] * k); i += 2 }
            close()
        }
        drawPath(kp, a.copy(alpha = .30f), style = Stroke(w * .05f, join = StrokeJoin.Round))
        drawPath(kp, Brush.linearGradient(listOf(lerp(a, Color.White, .6f), a, lerp(a, Color.Black, .25f)), Offset(ox, oy), Offset(ox + 22f * k, oy + 32f * k)))
        drawPath(kp, Color.White.copy(alpha = .35f), style = Stroke(maxOf(.5.dp.toPx(), w * .008f), join = StrokeJoin.Round))
        if (clock != null) {
            val rot = clock.value * 110f % 360f
            rotate(rot, c) {
                drawCircle(Brush.sweepGradient(listOf(Color.Transparent, Color.Transparent, a.copy(alpha = .9f), lerp(a, Color.White, .6f), Color.Transparent), c),
                    r + 2.5.dp.toPx(), c, style = Stroke(1.6.dp.toPx()))
            }
        }
        if (sweep in -.4f..1.4f) {
            val face = Path().apply { addOval(Rect(c, r)) }
            clipPath(face) {
                val x = sweep * w
                drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = .28f), Color.Transparent), Offset(x - w * .22f, 0f), Offset(x + w * .22f, w * .5f)), size = Size(w, w))
            }
        }
    }
}

/** نقره‌ای روشن کلمه‌ی KANKI؛ در همه‌ی تم‌ها یکی، تا نام برنامه همه‌جا خوانا بماند */
val Silver = Color(0xFFF3F6F8)

/** نام برنامه: KANKI نقره‌ای و فقط VPN به رنگ تم */
@Composable
fun BrandTitle(size: TextUnit = 26.sp) {
    Text(
        buildAnnotatedString {
            append("KANKI ")
            pushStyle(SpanStyle(color = K.Gold, shadow = glow(K.Gold, 18f)))
            append("VPN")
            pop()
        },
        maxLines = 1,
        style = TextStyle(fontFamily = Orbitron, fontWeight = FontWeight.Black, fontSize = size, color = Silver, textDirection = TextDirection.Ltr),
    )
}

// ------------------------------------------------------------------ نور نئونی

private val neonLayers = listOf(4.5f to .07f, 3.0f to .15f, 1.9f to .32f, 1.0f to 1f)

/** دایره‌ی نئونی کامل */
fun DrawScope.neonRing(color: Color, c: Offset, r: Float, w: Float, strength: Float = 1f) {
    for ((m, a) in neonLayers) drawCircle(color.copy(alpha = a * strength), r, c, style = Stroke(w * m))
    drawCircle(Color.White.copy(alpha = .55f * strength), r, c, style = Stroke(w * .35f))
}

// ------------------------------------------------------------------ دکمه‌ی اتصال

/** حالت اتصال؛ DISCONNECTING: قطع در جریان است (موتور و تونل در حال آزاد شدن)، دکمه تا پایانش لمس نمی‌گیرد */
enum class VState { OFF, CONNECTING, ON, DISCONNECTING }

// ------------------------------------------------------------------ اجزای مشترک

/**
 * سایه‌ی نرم واقعی (با محو شدن) زیر یک شکل، کمی پایین‌تر از خودش: هر کارت و دکمه انگار از صفحه بیرون آمده (۱.۲۹).
 * depth فاصله‌ی سایه تا شکل؛ glow رنگ تم که کم‌رنگ دور سایه پخش می‌شود (Unspecified = بدون رنگ).
 */
fun DrawScope.liftShadow(o: Outline, depth: Float, alpha: Float = .55f, glow: Color = Color.Unspecified) {
    val path = Path().apply { addOutline(o) }.asAndroidPath()
    drawIntoCanvas { cv ->
        val nc = cv.nativeCanvas
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        if (glow.isSpecified) {
            paint.color = glow.copy(alpha = glow.alpha * .22f).toArgb()
            paint.maskFilter = android.graphics.BlurMaskFilter(depth * 2.4f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            nc.drawPath(path, paint)
        }
        paint.color = Color.Black.copy(alpha = alpha).toArgb()
        paint.maskFilter = android.graphics.BlurMaskFilter(depth * 1.6f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        nc.save(); nc.translate(0f, depth); nc.drawPath(path, paint); nc.restore()
    }
}

/**
 * لبه‌ی برجسته (bevel) داخل یک شکل: خط نور نازک بالای لبه و سایه‌ی ملایم پایین، تا سطح مثل دکمه‌ی فیزیکی دیده شود.
 * باید داخل clip همان شکل کشیده شود.
 */
fun DrawScope.bevel(o: Outline, strength: Float = 1f, light: Color = Color.White) {
    val h = size.height
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .30f * strength)), startY = h * .55f, endY = h))
    drawOutline(
        o,
        Brush.verticalGradient(listOf(light.copy(alpha = .38f * strength), light.copy(alpha = .06f * strength), Color.Transparent), startY = 0f, endY = h * .5f),
        style = Stroke(1.4.dp.toPx()),
    )
}

/**
 * شیشه‌ی کریستالی (۱.۳۲، طرح «Kanki Glass»؛ از ۱.۳۲.۳ برق سفید نصف شد تا رویه تیره و شفاف بماند و فقط لبه بدرخشد): رویه‌ی نیمه‌شفاف تیره با نور مورب، برق لبه‌ی بالا (specular)، سایه‌ی
 * عمیق زیر کارت برای جدا شدن لایه‌ها و لبه‌ی گرادیانی (سفید در گوشه‌ی بالا، کم‌رنگ وسط، رنگ تم در گوشه‌ی پایین).
 * selected: ته‌رنگ تم داخل شیشه، لبه‌ی نئونی کامل و درخشش ملایم بیرون لبه (فقط برای حالت فعال).
 */
fun Modifier.goldGlass(shape: androidx.compose.ui.graphics.Shape, selected: Boolean = false, tint: Color = K.Gold): Modifier = this
    .drawBehind {
        val o = shape.createOutline(size, layoutDirection, this)
        liftShadow(o, 6.dp.toPx(), .5f)
        if (selected) for ((m, a) in listOf(12f to .05f, 7f to .10f, 3.5f to .18f)) drawOutline(o, tint.copy(alpha = a), style = Stroke(m.dp.toPx()))
    }
    .clip(shape)
    .drawBehind {
        // همه (دکمه، چیپ، کارت): شیشه‌ی کریستالی مثل طرح؛ رویه‌ی روشن‌تر بالا-چپ، تیره پایین-راست
        val small = size.height < 76.dp.toPx()
        val w = size.width
        val h = size.height
        drawRect(
            Brush.linearGradient(
                if (selected) listOf(lerp(K.BgMid, tint, .24f), lerp(K.BgMid, tint, .09f), lerp(K.BgMid, Color.Black, .4f))
                else listOf(lerp(K.BgMid, Color.White, if (small) .065f else .05f), lerp(K.BgMid, Color.White, .018f), lerp(K.BgMid, Color.Black, .36f)),
                Offset(0f, 0f), Offset(w * .45f, h * 1.1f),
            ),
        )
        // نور نرم گوشه‌ی بالا
        drawCircle(Brush.radialGradient(listOf(K.Rim.copy(alpha = if (small) .10f else .06f), Color.Transparent), Offset(w * .28f, 0f), maxOf(w, h) * .75f), maxOf(w, h) * .75f, Offset(w * .28f, 0f))
    }
    .drawWithContent {
        val small = size.height < 76.dp.toPx()
        val w = size.width
        val h = size.height
        // کلاهک براق شیشه (نیم‌بیضی بالا)، مثل دکمه‌های طرح؛ روی کارت بزرگ پهن‌تر و کم‌ارتفاع‌تر
        val capH = if (small) h * .8f else minOf(h * .5f, 70.dp.toPx())
        val capW = if (small) w * .72f else w * .9f
        drawOval(
            Brush.verticalGradient(listOf(K.Rim.copy(alpha = if (small) .14f else .08f), Color.Transparent), startY = 0f, endY = capH * .55f),
            Offset((w - capW) / 2, -capH * .45f), Size(capW, capH),
        )
        // سایه‌ی داخلی پایین و خط نور لبه‌ی بالا
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = if (small) .30f else .24f)), startY = h * .6f, endY = h))
        val o = shape.createOutline(size, layoutDirection, this)
        drawOutline(o, Brush.verticalGradient(listOf(K.Rim.copy(alpha = .5f), Color.Transparent), endY = minOf(h * .35f, 40.dp.toPx())), style = Stroke(1.2.dp.toPx()))
        drawContent()
    }
    .border(
        if (selected) 1.4.dp else 1.dp,
        Brush.linearGradient(
            if (selected) listOf(lerp(tint, Color.White, .5f), tint, tint.copy(alpha = .35f), if (tint == K.Gold) K.Gold2 else tint)
            else listOf(K.Rim.copy(alpha = .50f), K.Rim.copy(alpha = .08f), Color.Black.copy(alpha = .35f), (if (tint == K.Gold) K.Gold2 else tint).copy(alpha = .5f)),
        ),
        shape,
    )

/** ته‌رنگ و لبه‌ی چیزهای انتخاب‌شده و برچسب‌ها: شیشه‌ی کم‌رنگ، نه رنگ پر */
private const val SOFT_FILL = .13f
private const val SOFT_EDGE = .30f

/**
 * شیشه‌ی مات کم‌رنگ: برای ردیف‌ها، قرص‌ها، برچسب‌ها و دکمه‌های فرعی. selected: همان شیشه با ته‌رنگ [tint] و لبه‌ی نازک همان رنگ، بی
 * هاله و بی خط پررنگ.
 */
fun Modifier.softGlass(shape: androidx.compose.ui.graphics.Shape, selected: Boolean = false, tint: Color = K.Gold): Modifier = this
    .clip(shape)
    .background(if (selected) tint.copy(alpha = SOFT_FILL) else K.Rim.copy(alpha = .05f))
    .border(1.dp, if (selected) tint.copy(alpha = SOFT_EDGE) else K.Rim.copy(alpha = .10f), shape)

/**
 * دکمه‌ی پر: رویه‌ی [K.Fill] تا [K.FillEnd] با لبه‌ی باریک نئونی، برق کوتاه فقط روی لبه‌ی بالا (نه پشت نوشته، تا کنتراست [K.OnFill]
 * نیفتد)، سایه و درخشش ملایم رنگ تم. همه‌ی دکمه‌های اصلی و کوچک پر از همین ساخته می‌شوند.
 */
fun Modifier.goldFill(shape: androidx.compose.ui.graphics.Shape, enabled: Boolean = true): Modifier = this
    .drawBehind {
        val o = shape.createOutline(size, layoutDirection, this)
        liftShadow(o, 5.dp.toPx(), if (enabled) .5f else .25f, if (enabled) K.Gold else Color.Unspecified)
    }
    .clip(shape)
    .drawBehind {
        if (!enabled) { drawRect(Color.White.copy(alpha = .06f)); return@drawBehind }
        drawRect(Brush.linearGradient(listOf(K.Fill, K.FillEnd), Offset.Zero, Offset(size.width, size.height)))
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .20f), Color.Transparent), endY = size.height * .26f))
    }
    .border(
        1.dp,
        if (enabled) Brush.verticalGradient(listOf(lerp(K.Gold, Color.White, .5f).copy(alpha = .85f), K.Gold.copy(alpha = .60f)))
        else Brush.verticalGradient(listOf(Color.White.copy(alpha = .10f), Color.White.copy(alpha = .10f))),
        shape,
    )

@Composable
fun GoldButton(text: String, modifier: Modifier = Modifier, loading: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RL)
    Box(
        modifier.height(D.BtnH)
            .goldFill(shape, enabled = enabled)
            .pressable(enabled = enabled && !loading, onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.Button; if (!enabled || loading) disabled() },
        contentAlignment = Alignment.Center,
    ) {
        T(if (loading) "لطفاً صبر کنید…" else text, size = 15.sp, color = if (enabled) K.OnFill else K.Sub, weight = FontWeight.Black)
    }
}

/** دکمه‌ی شیشه‌ای دوم (۱.۳۲): همان شیشه‌ی کریستالی دکمه‌ها با نوشته‌ی رنگ تم */
@Composable
fun LineButton(text: String, modifier: Modifier = Modifier, color: Color = K.Gold, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RL)
    Box(
        modifier.height(D.BtnH).goldGlass(shape).pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { T(text, size = 15.sp, color = color, weight = FontWeight.Black) }
}

@Composable
fun Dot(color: Color, size: Dp = 9.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

// ------------------------------------------------------------------ ربات کانکی

/** رنگ چشم‌های ربات: لهجه‌ی همان تم (یاقوت کبود، آبی فولادی یا سرخابی) */
private val RobotEye: Color get() = K.Accent

private const val TAU = (2 * Math.PI).toFloat()

/** ربات بامزه‌ی طلایی با چشم‌های به رنگ لهجه‌ی تم؛ animate=false برای جاهای کوچک (مثل دکمه‌ی سربرگ) */
@Composable
fun RobotFace(size: Dp, highlight: Float = 1f, animate: Boolean = true) {
    // ساعت مشترک، نه انیمیشن بی‌پایان خودش: در تبی که دیده نمی‌شود می‌ایستد
    val clock = if (animate) motionTime() else null
    Canvas(Modifier.size(size).graphicsLayer { translationY = clock?.let { 2.5f * sin(it.value * TAU / 2.6f) } ?: 0f; alpha = highlight }) {
        drawRobot(clock?.let { it.value / 3.6f % 1f } ?: 0f, clock?.let { 14f * sin(it.value * TAU / 1.6f) } ?: 0f, body = true)
    }
}

/**
 * کشیدن ربات داخل بوم مربعی. body=false فقط سر را بزرگ‌تر می‌کشد (آیکون سربرگ).
 */
fun DrawScope.drawRobot(blink: Float = 0f, wave: Float = 0f, body: Boolean = true) {
    val w = size.width
    val deep = K.GoldDeep
    val hx = if (body) w * .15f else w * .10f
    val hy = if (body) w * .20f else w * .28f
    val hw = if (body) w * .66f else w * .80f
    val hh = if (body) w * .48f else w * .56f
    val cx = hx + hw / 2
    // آنتن
    drawLine(deep, Offset(cx, hy), Offset(cx, hy - w * .09f), w * .035f, StrokeCap.Round)
    drawCircle(K.GoldLight, w * .045f, Offset(cx, hy - w * .11f))
    // گوش‌ها
    drawRoundRect(deep, Offset(hx - w * .05f, hy + hh * .30f), Size(w * .07f, hh * .38f), CornerRadius(w * .03f))
    drawRoundRect(deep, Offset(hx + hw - w * .02f, hy + hh * .30f), Size(w * .07f, hh * .38f), CornerRadius(w * .03f))
    if (body) {
        // دست تکان‌دهنده
        val sh = Offset(hx + hw - w * .04f, hy + hh + w * .10f)
        rotate(wave, sh) {
            drawLine(deep, sh, Offset(w * .96f, hy + hh - w * .02f), w * .06f, StrokeCap.Round)
            drawCircle(K.Gold, w * .045f, Offset(w * .96f, hy + hh - w * .02f))
        }
        // بدن کوچک با دکمه‌ی آبی
        drawRoundRect(Brush.verticalGradient(listOf(K.Gold, deep)), Offset(cx - w * .17f, hy + hh + w * .03f), Size(w * .34f, w * .20f), CornerRadius(w * .08f))
        val bc = Offset(cx, hy + hh + w * .13f)
        drawCircle(K.Panel.copy(alpha = 1f), w * .055f, bc)
        drawCircle(RobotEye, w * .036f, bc)
    }
    // سر
    drawRoundRect(Brush.verticalGradient(listOf(K.GoldLight, K.Gold, deep)), Offset(hx, hy), Size(hw, hh), CornerRadius(hw * .30f))
    drawRoundRect(Color.White.copy(alpha = .22f), Offset(hx + hw * .14f, hy + hh * .06f), Size(hw * .72f, hh * .11f), CornerRadius(hh * .06f))
    // صفحه‌ی صورت
    val vx = hx + hw * .12f
    val vy = hy + hh * .25f
    val vw = hw * .76f
    val vh = hh * .58f
    drawRoundRect(lerp(K.Ink, K.GoldDeep, .12f), Offset(vx, vy), Size(vw, vh), CornerRadius(vh * .45f))
    // چشم‌ها
    val er = vh * .25f
    val eyeY = vy + vh * .44f
    for (ex in listOf(vx + vw * .30f, vx + vw * .70f)) {
        drawCircle(RobotEye.copy(alpha = .22f), er * 1.5f, Offset(ex, eyeY))
        if (blink > .95f) {
            drawLine(RobotEye, Offset(ex - er, eyeY), Offset(ex + er, eyeY), er * .4f, StrokeCap.Round)
        } else {
            drawCircle(RobotEye, er, Offset(ex, eyeY))
            drawCircle(Color.White.copy(alpha = .85f), er * .32f, Offset(ex - er * .3f, eyeY - er * .32f))
        }
    }
    // لبخند
    drawArc(
        RobotEye.copy(alpha = .9f), 20f, 140f, false,
        topLeft = Offset(cx - vw * .10f, vy + vh * .66f), size = Size(vw * .20f, vh * .16f),
        style = Stroke(w * .018f, cap = StrokeCap.Round),
    )
}

/**
 * کلید روشن/خاموش همه‌ی برنامه، یک شکل و یک اندازه: شیار باریک شیشه‌ای که روشنش رویه‌ی پر تم است ([K.Fill]) و دایره‌ای که نرم می‌لغزد.
 * [onCheckedChange] خالی: فقط نمایش؛ لمس و نقش «کلید» با خود ردیف است.
 */
@Composable
fun KankiSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val on by animateFloatAsState(if (checked) 1f else 0f, tween(180, easing = FastOutSlowInEasing), label = "switch")
    Box(
        modifier
            .then(
                if (onCheckedChange == null) Modifier
                else Modifier.toggleable(checked, remember { MutableInteractionSource() }, null, enabled, Role.Switch, onCheckedChange).minimumInteractiveComponentSize(),
            )
            .graphicsLayer { alpha = if (enabled) 1f else .45f },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(42.dp, 24.dp)) {
            val round = CornerRadius(size.height / 2)
            val line = 1.dp.toPx()
            drawRoundRect(K.Rim.copy(alpha = .09f), cornerRadius = round)
            drawRoundRect(Brush.linearGradient(listOf(K.Fill, K.FillEnd)), cornerRadius = round, alpha = on)
            drawRoundRect(lerp(K.Rim.copy(alpha = .20f), K.Gold.copy(alpha = .65f), on), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), round, style = Stroke(line))
            val r = size.height / 2 - 4.dp.toPx() + 1.dp.toPx() * on
            val span = size.width - size.height
            val x = size.height / 2 + span * if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) 1f - on else on
            drawCircle(Color.Black.copy(alpha = .28f), r + line, Offset(x, size.height / 2 + line * .6f))
            drawCircle(lerp(K.Sub, K.OnFill, on), r, Offset(x, size.height / 2))
        }
    }
}
