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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.withTranslation
import kotlin.math.sin

// ------------------------------------------------------------------ رنگ‌ها

/**
 * توکن‌های یک تم (۱.۵۷): هر رنگ لهجه در کل برنامه فقط از همین‌جا خوانده می‌شود و هیچ صفحه‌ای رنگ ثابت خودش را ندارد. رنگ‌های معنایی
 * (پینگ خوب، هشدار، خطا) در هر چهار تم یکی‌اند.
 */
class KankiThemePalette(
    val id: String,
    /** رنگ اصلی تم (primary): دکمه‌ها، لبه‌ها، وصل بودن، دو حالت، مسیر روی نقشه */
    val gold: Color, val goldLight: Color, val goldDeep: Color,
    val ink: Color, val text: Color, val sub: Color,
    val bgTop: Color, val bgMid: Color, val bgBottom: Color,
    val surface: Color, val panel: Color,
    /** رنگ دوم هر تم (۱.۳۴): گرادیان نورها، لبه‌های شیشه و نوارها از رنگ اصلی به این رنگ می‌رود تا ظاهر یکنواخت نباشد */
    val gold2: Color,
    /** رویه‌ی دکمه‌های پر و کلید روشن (از بالا-چپ به پایین-راست) و رنگ نوشته و آیکون روی آن، با کنتراست دست‌کم ۴.۵ به ۱ */
    val fill: Color, val fillEnd: Color, val onPrimary: Color,
    /** برچسب مسیر سرور: «مستقیم» و «تانل»، در هر تم دو رنگ دور از هم */
    val routeDirect: Color, val routeTunnel: Color,
)

/**
 * هر تم فقط یک زمینه و یک خانواده‌ی رنگ دارد و بقیه از همین‌ها ساخته می‌شوند، تا کل برنامه یکدست بماند. زمینه‌ها همه اوبسیدین تیره‌اند
 * (حدود ‎#0A0A0A‎) با ته‌رنگ خیلی کم همان تم، و نوشته‌های فرعی و تب‌های خاموش هم خاکستری مرده نیستند و کمی از رنگ اصلی همان تم دارند: هیچ آبی یا سبزی
 * از یک تم به تم دیگر نمی‌رسد. بالا و پایین زمینه سیاه خالص نمی‌شوند و کمی از رنگ تم دارند ([EDGE_TINT]): پشت ساعت و دکمه‌های گوشی همان زمینه‌ی برنامه
 * دیده می‌شود، نه یک نوار سیاه.
 */
private fun glassTheme(
    id: String, bg: Long, primary: Long, second: Long, fill: Long, fillEnd: Long, onPrimary: Long, direct: Long, tunnel: Long,
): KankiThemePalette {
    val b = Color(bg)
    val a = Color(primary)
    return KankiThemePalette(
        id, a, lerp(a, Color.White, .40f), lerp(a, Color.Black, .45f),
        lerp(b, Color.Black, .55f), Color(0xFFF4F4F5), lerp(Color(0xFFB4B4B6), a, .16f),
        lerp(b, a, EDGE_TINT), b, lerp(b, a, EDGE_TINT),
        lerp(b, Color.White, .07f).copy(alpha = .90f), lerp(b, Color.Black, .30f).copy(alpha = .96f),
        gold2 = Color(second),
        fill = Color(fill), fillEnd = Color(fillEnd), onPrimary = Color(onPrimary),
        routeDirect = Color(direct), routeTunnel = Color(tunnel),
    )
}

/** سهم رنگ تم در لبه‌ی بالا و پایین زمینه */
private const val EDGE_TINT = .06f

/** چهار تم برنامه؛ اولی پیش‌فرض است و هر تم ذخیره‌شده‌ی نسخه‌های قبل که دیگر نیست هم به همان می‌رسد ([AppState]) */
val Themes: List<KankiThemePalette> = listOf(
    // زمرد؛ رنگ دوم سبزآبی، تانل فیروزه‌ای روشن از همان خانواده
    glassTheme("kanki", 0xFF0A0B0A, 0xFF22E584, 0xFF14C9B0, 0xFF22E584, 0xFF13B673, 0xFF06140D, 0xFF22E584, 0xFF52D6EC),
    // سرخ گدازه؛ رنگ دوم اخگری، تانل کهربایی. رویه‌ی دکمه کمی تیره‌تر از خود سرخ است تا نوشته‌ی سفید رویش خوانا بماند (۴.۵ به ۱)
    glassTheme("vulcan", 0xFF0E090A, 0xFFF03E47, 0xFFFF7A4A, 0xFFD92F3A, 0xFFAE1D33, 0xFFFFFFFF, 0xFFFF6A70, 0xFFFFB648),
    // طلای مات روی زمینه‌ی تقریباً سیاه؛ رنگ دوم برنز، تانل مسی
    glassTheme("malt", 0xFF0D0B08, 0xFFD8B25C, 0xFFB98A3E, 0xFFD8B25C, 0xFFBD9342, 0xFF0B0D10, 0xFFE3C274, 0xFFE88E70),
    // فیروزه‌ای تیفانی؛ رنگ دوم آبی یخی، تانل همان آبی، روشن‌تر
    glassTheme("tiffany", 0xFF080B0C, 0xFF2ED3C6, 0xFF4FACFE, 0xFF2ED3C6, 0xFF1FAEBB, 0xFF071314, 0xFF2ED3C6, 0xFF6CB8FF),
)

/** نام هر تم در تنظیمات */
val ThemeNames = mapOf("kanki" to "Kanki Default", "vulcan" to "Vulcanico", "malt" to "Gold Matte", "tiffany" to "Tiffany Pro")

/** ترکیب دو پالت (برای تغییر نرم تم) */
fun lerpPalette(a: KankiThemePalette, b: KankiThemePalette, f: Float) = KankiThemePalette(
    b.id,
    lerp(a.gold, b.gold, f), lerp(a.goldLight, b.goldLight, f), lerp(a.goldDeep, b.goldDeep, f),
    lerp(a.ink, b.ink, f), lerp(a.text, b.text, f), lerp(a.sub, b.sub, f),
    lerp(a.bgTop, b.bgTop, f), lerp(a.bgMid, b.bgMid, f), lerp(a.bgBottom, b.bgBottom, f),
    lerp(a.surface, b.surface, f), lerp(a.panel, b.panel, f),
    gold2 = lerp(a.gold2, b.gold2, f),
    fill = lerp(a.fill, b.fill, f), fillEnd = lerp(a.fillEnd, b.fillEnd, f), onPrimary = lerp(a.onPrimary, b.onPrimary, f),
    routeDirect = lerp(a.routeDirect, b.routeDirect, f), routeTunnel = lerp(a.routeTunnel, b.routeTunnel, f),
)

/** زمان عوض شدن رنگ‌ها از یک تم به تم دیگر */
internal const val THEME_MS = 250

object ThemeState {
    var current: KankiThemePalette by androidx.compose.runtime.mutableStateOf(Themes[0])
        private set
    /** تم هدف؛ current با انیمیشن به آن می‌رسد (animate را در قاب اصلی صدا بزنید) */
    var targetId: String by androidx.compose.runtime.mutableStateOf(Themes[0].id)
        private set
    private var from: KankiThemePalette = Themes[0]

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

    /** عوض شدن تم را نرم می‌کند (رنگ‌ها در [THEME_MS] از تم قبلی به تم تازه می‌رسند) */
    @Composable
    fun Animate() {
        val target = Themes.firstOrNull { it.id == targetId } ?: Themes[0]
        androidx.compose.runtime.LaunchedEffect(targetId) {
            if (current.id == target.id) return@LaunchedEffect
            val start = from
            androidx.compose.animation.core.Animatable(0f).animateTo(1f, tween(THEME_MS, easing = FastOutSlowInEasing)) {
                current = lerpPalette(start, target, value)
            }
            current = target
        }
    }
}

object K {
    /** رنگ اصلی تم (primary) */
    val Gold: Color get() = ThemeState.current.gold
    val GoldLight: Color get() = ThemeState.current.goldLight
    val GoldDeep: Color get() = ThemeState.current.goldDeep
    /** رنگ دوم تم (گرادیان نورها و لبه‌ها) */
    val Gold2: Color get() = ThemeState.current.gold2
    val Ink: Color get() = ThemeState.current.ink
    val Text: Color get() = ThemeState.current.text
    val Sub: Color get() = ThemeState.current.sub
    /** پله‌های گرادیان پس‌زمینه‌ی هر تم (بالا، وسط، پایین) */
    val BgTop: Color get() = ThemeState.current.bgTop
    val BgMid: Color get() = ThemeState.current.bgMid
    val BgBottom: Color get() = ThemeState.current.bgBottom
    /** پرده‌ی پشت شیت، دیالوگ و راهنما: همان رنگ لبه‌ی زمینه، پس با باز شدنشان نوار بالا و پایین گوشی سیاه نمی‌شود و رنگش هم عوض نمی‌شود */
    val Veil: Color get() = ThemeState.current.bgBottom
    val Line: Color get() = ThemeState.current.gold.copy(alpha = .25f)
    /** نور لبه و برق شیشه: سفید با ته‌رنگ همان تم، نه سفید سرد یکسان */
    val Rim: Color get() = lerp(ThemeState.current.gold, Color.White, .64f)
    /** نوری که رویه‌های تیره‌ی شیشه‌ای را روشن می‌کند: رنگ روشن خود تم، پس هیچ دکمه و کارتی خاکستری مرده نیست */
    val Frost: Color get() = lerp(ThemeState.current.gold, Color.White, .42f)
    val Surface: Color get() = ThemeState.current.surface
    val Panel: Color get() = ThemeState.current.panel
    val Fill: Color get() = ThemeState.current.fill
    val FillEnd: Color get() = ThemeState.current.fillEnd
    /** نوشته و نقش روی رنگ اصلی و دکمه‌های پر */
    val OnPrimary: Color get() = ThemeState.current.onPrimary
    /** لهجه‌ی روشن‌تر همان تم (عنوان گروه‌ها، چشم ربات) */
    val Accent: Color get() = ThemeState.current.goldLight
    val RouteDirect: Color get() = ThemeState.current.routeDirect
    val RouteTunnel: Color get() = ThemeState.current.routeTunnel
    // رنگ‌های معنایی: در هر چهار تم همان‌اند؛ «وصل» و «فعال» رنگ تم‌اند ([Gold])
    /** کیفیت پینگ و پایداری: سبز خوب، کهربایی متوسط، قرمز بد. پینگ فقط از [semanticPingColor] رنگ می‌گیرد */
    val Good = Color(0xFF22C55E)
    val Fair = Color(0xFFF59E0B)
    val Bad = Color(0xFFEF4444)
    /** هشدار و خطا */
    val Warn = Color(0xFFFFC24A)
    val Red = Color(0xFFFF6C65)
    /** کشور خود کاربر روی نقشه */
    val UserCountry: Color get() = ThemeState.current.goldLight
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
    /** پنل‌های سرور: قرص پروتکل، و چیپ‌های سبک‌تر «همه / مستقیم / تانل» زیرش */
    val PillH = 32.dp
    val SideH = 30.dp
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
    val StatRow = 66.dp
    val StatRowS = 60.dp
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
fun NumT(text: String, size: TextUnit, color: Color, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Bold, fit: Boolean = false) =
    T(text, size = size, color = color, weight = weight, modifier = modifier, ltr = true, maxLines = 1, fit = fit, tnum = true)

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
    /** متن یک‌خطی که اگر جا نشود کوچک می‌شود ([shrinkToFit])، نه «…» */
    fit: Boolean = false,
    /** رقم‌های هم‌عرض (فقط فونت وزیر) */
    tnum: Boolean = false,
) {
    val s = latinDigits(tr(text))
    Text(
        s, modifier = if (fit) modifier.shrinkToFit() else modifier,
        maxLines = maxLines, softWrap = maxLines != 1,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
        style = TextStyle(
            fontFamily = font, fontWeight = weight, fontSize = size, color = color, shadow = shadow,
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
fun KankiBackground(calm: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val k by animateFloatAsState(if (calm) .7f else 1f, tween(STAGE_MS), label = "calm")
    Box(Modifier.fillMaxSize().background(K.Ink)) {
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                val w = size.width
                val h = size.height
                drawRect(Brush.verticalGradient(listOf(K.BgTop, K.BgMid, K.BgBottom)))
                val glow = Offset(w * .5f, h * .56f)
                drawCircle(Brush.radialGradient(listOf(K.Gold.copy(alpha = .05f * k), Color.Transparent), glow, w * .7f), w * .7f, glow)
                // دو پهلو کمی تیره‌تر؛ بالا و پایین نه، چون پشت نوارهای گوشی‌اند و سیاه دیده می‌شدند
                val side = Color.Black.copy(alpha = .12f)
                drawRect(Brush.horizontalGradient(0f to side, .3f to Color.Transparent, .7f to Color.Transparent, 1f to side))
            },
        )
        content()
    }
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
        nc.withTranslation(0f, depth) { drawPath(path, paint) }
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
                else listOf(lerp(K.BgMid, K.Frost, if (small) .10f else .075f), lerp(K.BgMid, K.Frost, .03f), lerp(K.BgMid, Color.Black, .36f)),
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

/** لبه‌ی دکمه‌ی پر، وقتی خاموش است */
private const val GLASS_EDGE = .20f

/** کوتاه‌تر از این قرص و برچسب است، نه کارت: سایه و برق سبک‌تر، تا نوشته‌ی ریزش شلوغ نشود */
private val GLASS_SMALL = 36.dp

/** همان شکل، [by] پیکسل تورفته‌تر: گوشه‌های هم‌مرکز */
private fun Outline.inset(by: Float): Outline =
    if (this is Outline.Rounded) Outline.Rounded(RoundRect(bounds.deflate(by), CornerRadius((roundRect.topLeftCornerRadius.x - by).coerceAtLeast(0f)))) else Outline.Rectangle(bounds.deflate(by))

/**
 * شیشه‌ی مات هم‌ته‌رنگ تم: برای ردیف‌ها، قرص‌ها، برچسب‌ها و دکمه‌های فرعی. مثل [goldGlass] از بالا-چپ نور می‌گیرد، ولی آرام‌تر: زمینه پیداست، سایه
 * کوتاه‌تر است و کلاهک براق ندارد. selected: همان شیشه با ته‌رنگ و لبه‌ی روشن‌تر [tint]، بی هاله و بی خط پررنگ.
 */
fun Modifier.softGlass(shape: androidx.compose.ui.graphics.Shape, selected: Boolean = false, tint: Color = K.Gold): Modifier =
    softGlass(shape, if (selected) 1f else 0f, tint)

/** همان شیشه وسط راه انتخاب شدن: [lit] از ۰ (خاموش) تا ۱ (انتخاب‌شده) */
fun Modifier.softGlass(shape: androidx.compose.ui.graphics.Shape, lit: Float, tint: Color = K.Gold): Modifier = glassFace(shape, lit, tint).clip(shape)

/** رویه‌ی [softGlass] بی بریدن محتوا؛ [base]: رنگ زیر شیشه، برای چیزی که روی نقشه می‌نشیند. رنگ‌ها و شکل‌ها یک بار ساخته می‌شوند، نه در هر کشیدن */
internal fun Modifier.glassFace(shape: androidx.compose.ui.graphics.Shape, lit: Float, tint: Color = K.Gold, base: Color = Color.Transparent): Modifier = this
    .drawWithCache {
        val o = shape.createOutline(size, layoutDirection, this)
        val w = size.width
        val h = size.height
        val u = 1.dp.toPx()
        val small = h < GLASS_SMALL.toPx()
        val k = if (small) .6f else 1f
        // نور مات بالا، زلال وسط، عمق تیره پایین
        val body = Brush.verticalGradient(
            0f to lerp(K.Frost.copy(alpha = .11f), tint.copy(alpha = .20f), lit),
            .72f to lerp(K.Frost.copy(alpha = .075f), tint.copy(alpha = .13f), lit),
            1f to lerp(Color.Black.copy(alpha = .10f), lerp(tint, Color.Black, .40f).copy(alpha = .16f), lit),
        )
        val light = lerp(K.Rim, lerp(tint, Color.White, .45f), lit)
        val glow = Brush.radialGradient(listOf(light.copy(alpha = .10f * k), Color.Transparent), Offset(w * .14f, 0f), (h * 1.9f).coerceIn(1f, maxOf(w * .6f, 1f)))
        // خط نور زیر لبه‌ی بالا، با گوشه‌ها محو می‌شود
        val rim = o.inset(1.4f * u)
        val shine = Brush.verticalGradient(listOf(light.copy(alpha = (.24f + .18f * lit) * k), Color.Transparent), endY = minOf(h * .34f, 14.dp.toPx()))
        val out = Path().apply { addOutline(o) }
        onDrawBehind {
            // سایه فقط بیرون شکل: از پشت خود شیشه پیدا نیست و تیره‌اش نمی‌کند
            clipPath(out, ClipOp.Difference) {
                if (small) translate(top = u) { drawOutline(o, Color.Black.copy(alpha = .24f)) } else liftShadow(o, 4.dp.toPx(), .24f)
            }
            if (base != Color.Transparent) drawOutline(o, base)
            drawOutline(o, body)
            drawOutline(o, glow)
            drawOutline(rim, shine, style = Stroke(u))
        }
    }
    .border(
        1.dp,
        Brush.linearGradient(
            listOf(
                lerp(K.Rim.copy(alpha = .30f + .16f * lit), lerp(tint, Color.White, .35f).copy(alpha = .78f), lit),
                lerp(K.Gold.copy(alpha = .15f), tint.copy(alpha = .40f), lit),
                lerp(K.Gold.copy(alpha = .26f), tint.copy(alpha = .52f), lit),
            ),
        ),
        shape,
    )

/**
 * دکمه‌ی پر: رویه‌ی [K.Fill] تا [K.FillEnd] با لبه‌ی باریک نئونی، برق کوتاه فقط روی لبه‌ی بالا (نه پشت نوشته، تا کنتراست [K.OnPrimary]
 * نیفتد)، سایه و درخشش ملایم رنگ تم. همه‌ی دکمه‌های اصلی و کوچک پر از همین ساخته می‌شوند.
 */
fun Modifier.goldFill(shape: androidx.compose.ui.graphics.Shape, enabled: Boolean = true): Modifier = this
    .drawBehind {
        val o = shape.createOutline(size, layoutDirection, this)
        liftShadow(o, 5.dp.toPx(), if (enabled) .5f else .25f, if (enabled) K.Gold else Color.Unspecified)
    }
    .clip(shape)
    .drawBehind {
        if (!enabled) { drawRect(K.Frost.copy(alpha = .08f)); return@drawBehind }
        drawRect(Brush.linearGradient(listOf(K.Fill, K.FillEnd), Offset.Zero, Offset(size.width, size.height)))
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .20f), Color.Transparent), endY = size.height * .26f))
    }
    .border(
        1.dp,
        if (enabled) Brush.verticalGradient(listOf(lerp(K.Gold, Color.White, .5f).copy(alpha = .85f), K.Gold.copy(alpha = .60f)))
        else SolidColor(K.Gold.copy(alpha = GLASS_EDGE)),
        shape,
    )

@Composable
fun GoldButton(
    text: String, modifier: Modifier = Modifier, loading: Boolean = false, enabled: Boolean = true, icon: (DrawScope.(Color) -> Unit)? = null, onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(D.RL)
    Box(
        modifier.height(D.BtnH)
            .goldFill(shape, enabled = enabled)
            .pressable(enabled = enabled && !loading, onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.Button; if (!enabled || loading) disabled() },
        contentAlignment = Alignment.Center,
    ) {
        val ink = if (enabled) K.OnPrimary else K.Sub
        TextFade(loading, label = "button", align = Alignment.Center) { busy ->
            Row(horizontalArrangement = Arrangement.spacedBy(D.S2, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                if (busy) Spinner(18.dp, ink) else icon?.let { draw -> Canvas(Modifier.size(20.dp)) { draw(ink) } }
                T(if (busy) "لطفاً صبر کنید…" else text, size = 15.sp, color = ink, weight = FontWeight.Black, maxLines = 1)
            }
        }
    }
}

/** دکمه‌ی توخالی، برای کاری که نباید به جای دکمه‌ی اصلی زده شود: فقط لبه، ته‌رنگ کم و نوشته به رنگ [color] */
@Composable
fun LineButton(text: String, modifier: Modifier = Modifier, color: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RL)
    Box(
        modifier.height(D.BtnH).clip(shape).background(color.copy(alpha = .07f)).border(1.2.dp, color.copy(alpha = .65f), shape).pressable(onClick = onClick),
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
            drawCircle(lerp(K.Sub, K.OnPrimary, on), r, Offset(x, size.height / 2))
        }
    }
}
