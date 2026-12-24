package cafe.kankipro.vpn

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// صفحه‌ی شروع و صفحه‌ی فعال شدن اشتراک (فقط تصویر؛ زمان‌بندی در Intro.kt است). هر دو یک صحنه‌اند: زمینه‌ی مات، لوگوی فلزی درست وسط صفحه و
// حلقه‌های HUD؛ مقدار انیمیشن فقط هنگام کشیدن خوانده می‌شود.

/** طول صفحه‌ی شروع به ثانیه (بی‌صدا)؛ با محو متقاطع بعدش ([SCREEN_FADE_MS]) کمتر از دو ثانیه */
const val SPLASH_SEC = 1.6f

/** طول صفحه‌ی فعال شدن اشتراک، و لحظه‌ی باز شدن قفل (همان لحظه‌ی صدا) */
const val UNLOCK_SEC = 2.4f
const val UNLOCK_CLICK_SEC = .88f

/**
 * ضلع لوگو در صفحه‌ی شروع: درست به اندازه و جای آیکون صفحه‌ی شروع خود اندروید ۱۲ (res/drawable/splash_icon.xml: نصف بوم ۲۸۸)، تا لوگوی
 * خاموش سیستم بی پرش در همین صفحه روشن شود.
 */
private val INTRO_LOGO = 144.dp

/** فاصله‌ی نوشته از وسط صفحه */
private val INTRO_TEXT = INTRO_LOGO * (HUD_REACH / 2) + 34.dp

private val SoftOut = CubicBezierEasing(.16f, 1f, .3f, 1f)

private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

/** زمینه‌ی مات هر دو صفحه: اول همان رنگ پنجره ([R.color.window_bg])، بعد زمینه‌ی تم رویش می‌آید؛ هیچ چیز از پشتش دیده نمی‌شود */
@Composable
private fun IntroStage(backdrop: () -> Float, content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(colorResource(R.color.window_bg)), contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = backdrop() }) { KankiBackground(calm = true) { } }
        content()
    }
}

/**
 * صفحه‌ی شروع ([v] از ۰ تا ۱ در [SPLASH_SEC]): لوگوی فلزی وسط صفحه است، حلقه‌ها دورش کشیده می‌شوند و شیشه‌اش با رنگ تم روشن می‌شود؛ نام
 * برنامه از وسط به دو طرف باز می‌شود و هیچ‌وقت جابه‌جا نمی‌شود. محو شدن آخر ندارد: صفحه‌ی بعدی رویش می‌آید.
 * [lit]: لوگو از فریم اول هست (اندروید ۱۲ به بالا، ادامه‌ی صفحه‌ی شروع سیستم)؛ وگرنه خودش نرم ظاهر می‌شود.
 */
@Composable
fun SplashVisual(lit: Boolean = true, v: () -> Float) {
    fun at(a: Float, b: Float) = SoftOut.transform(seg(v() * SPLASH_SEC, a, b))
    IntroStage({ at(0f, .45f) }) {
        KankiLogo(
            INTRO_LOGO, Modifier.graphicsLayer { alpha = if (lit) 1f else at(0f, .35f) },
            lit = { at(.20f, .85f) }, halo = { at(.25f, .95f) }, rings = { at(.08f, .95f) }, spin = true,
        )
        Column(Modifier.offset(y = INTRO_TEXT + 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.centerReveal { at(.45f, 1.10f) }) { BrandTitle(32.sp) }
            Spacer(Modifier.height(D.S2))
            Box(
                Modifier.size(170.dp, 1.5.dp).graphicsLayer { scaleX = at(.75f, 1.25f) }
                    .background(Brush.horizontalGradient(listOf(Color.Transparent, K.Gold.copy(alpha = .9f), Color.Transparent))),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Secure · Fast · Low Ping", modifier = Modifier.graphicsLayer { alpha = at(.85f, 1.35f) },
                style = TextStyle(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = K.Sub, letterSpacing = 1.sp),
            )
        }
    }
}

/**
 * باز شدن از وسط به دو طرف با لبه‌ی نرم: محتوا از اول سر جای خودش چیده شده و فقط دیده می‌شود. لایه‌ی جدا از خود نوشته بزرگ‌تر است تا هاله‌ی نورش
 * بریده نشود؛ نوشته که کامل باز شد دیگر لایه‌ای نیست.
 */
private fun Modifier.centerReveal(show: () -> Float) = drawWithContent {
    val k = show()
    if (k <= 0f) return@drawWithContent
    if (k >= 1f) {
        drawContent()
        return@drawWithContent
    }
    val half = k * (.5f + REVEAL_EDGE)
    val area = Rect(Offset.Zero, size).inflate(REVEAL_GLOW.toPx())
    drawIntoCanvas { it.saveLayer(area, Paint()) }
    drawContent()
    drawRect(
        Brush.horizontalGradient(
            (.5f - half).coerceAtLeast(0f) to Color.Transparent,
            (.5f - half + REVEAL_EDGE).coerceIn(0f, .5f) to Color.Black,
            (.5f + half - REVEAL_EDGE).coerceIn(.5f, 1f) to Color.Black,
            (.5f + half).coerceAtMost(1f) to Color.Transparent,
            startX = area.left, endX = area.right,
        ),
        area.topLeft, area.size, blendMode = BlendMode.DstIn,
    )
    drawIntoCanvas { it.restore() }
}

/** هاله‌ی نور نوشته تا این فاصله بیرون از خودش می‌رسد */
private val REVEAL_GLOW = 24.dp
private const val REVEAL_EDGE = .16f

/**
 * فعال شدن اشتراک ([v] از ۰ تا ۱ در [UNLOCK_SEC]): یک قفل خطی شیشه‌ای داخل حلقه‌ی نئونی؛ حلقه که کامل شد قفل باز می‌شود و به لوگوی
 * K تبدیل می‌شود که با رنگ تم روشن می‌شود. مثل صفحه‌ی شروع مات است و محو شدن آخر ندارد.
 */
@Composable
fun UnlockVisual(v: () -> Float) {
    fun raw(a: Float, b: Float) = seg(v() * UNLOCK_SEC, a, b)
    fun at(a: Float, b: Float) = SoftOut.transform(raw(a, b))
    val click = UNLOCK_CLICK_SEC
    IntroStage({ 1f }) {
        Canvas(Modifier.size(INTRO_LOGO)) {
            val r = size.minDimension / 2 * HUD_REACH
            val gone = at(click + .10f, click + .50f)
            val trace = FastOutSlowInEasing.transform(raw(.05f, click))
            if (gone < 1f) {
                val show = at(0f, .35f) * (1f - gone)
                drawCircle(Brush.radialGradient(listOf(K.Gold.copy(alpha = .16f * show), Color.Transparent), center, r * 1.3f), r * 1.3f, center)
                neonArc(r * .80f, 360f * trace, show)
                lockGlyph(r * .80f, FastOutSlowInEasing.transform(raw(click - .06f, click + .16f)), show, 1f + .22f * gone)
            }
            // موج نور لحظه‌ی باز شدن
            val wave = raw(click, click + .70f)
            if (wave > 0f && wave < 1f) {
                val wr = r * (.80f + 1.05f * SoftOut.transform(wave))
                drawCircle(K.Gold.copy(alpha = (1f - wave) * .16f), wr, center, style = Stroke(9.dp.toPx()))
                drawCircle(K.GoldLight.copy(alpha = (1f - wave) * .55f), wr, center, style = Stroke(1.4.dp.toPx()))
            }
        }
        KankiLogo(
            INTRO_LOGO,
            Modifier.graphicsLayer {
                val k = at(click + .12f, click + .62f)
                alpha = k
                scaleX = .78f + .22f * k; scaleY = scaleX
            },
            lit = { at(click + .28f, click + .90f) }, halo = { at(click + .20f, click + .90f) }, rings = { at(click + .20f, click + .95f) }, spin = true,
        )
        Column(Modifier.offset(y = INTRO_TEXT + 28.dp).graphicsLayer { alpha = at(click + .42f, click + .90f) }, horizontalAlignment = Alignment.CenterHorizontally) {
            T("✓ اشتراک شما فعال شد", size = 22.sp, color = K.Gold, weight = FontWeight.Black, shadow = glow(K.Gold, 18f), maxLines = 1)
            Spacer(Modifier.height(6.dp))
            T("به کانکی وی‌پی‌ان خوش آمدید", size = 15.sp, color = K.Sub, maxLines = 1)
        }
    }
}

/** حلقه‌ی نئونی که از بالا کشیده می‌شود، روی یک شیار کم‌رنگ */
private fun DrawScope.neonArc(r: Float, sweep: Float, show: Float) {
    val tl = Offset(center.x - r, center.y - r)
    val box = Size(r * 2, r * 2)
    drawCircle(K.Gold.copy(alpha = .12f * show), r, center, style = Stroke(1.5.dp.toPx()))
    if (sweep <= 0f) return
    for ((w, a) in listOf(9f to .10f, 5f to .18f, 2.4f to 1f)) drawArc(K.Gold.copy(alpha = a * show), -90f, sweep, false, tl, box, style = Stroke(w.dp.toPx(), cap = StrokeCap.Round))
}

/** قفل خطی: بدنه‌ی شیشه‌ای با لبه‌ی نئونی و کمان بالایش که با [open] بالا می‌رود */
private fun DrawScope.lockGlyph(r: Float, open: Float, show: Float, grow: Float) {
    val u = r / 65f * grow
    val c = Offset(center.x, center.y + 3f * u)
    val line = Stroke(3f * u, cap = StrokeCap.Round)
    val w = 46f * u
    val h = 36f * u
    val body = Offset(c.x - w / 2, c.y - 4f * u)
    val round = CornerRadius(10f * u)
    val edge = Brush.verticalGradient(listOf(lerp(K.Gold, Color.White, .45f), K.Gold), body.y - 26f * u, body.y + h)
    val sr = 14f * u
    val lift = 9f * u * open
    val top = body.y - 9f * u - lift
    drawArc(edge, 180f, 180f, false, Offset(c.x - sr, top - sr), Size(sr * 2, sr * 2), alpha = show, style = line)
    drawLine(edge, Offset(c.x - sr, top), Offset(c.x - sr, body.y), line.width, StrokeCap.Round, alpha = show)
    drawLine(edge, Offset(c.x + sr, top), Offset(c.x + sr, body.y - 9f * u * open), line.width, StrokeCap.Round, alpha = show)
    drawRoundRect(Brush.verticalGradient(listOf(K.Gold.copy(alpha = .22f), K.Gold.copy(alpha = .06f)), body.y, body.y + h), body, Size(w, h), round, alpha = show)
    drawRoundRect(edge, body, Size(w, h), round, alpha = show, style = line)
    val dot = Offset(c.x, body.y + h * .44f)
    drawCircle(K.GoldLight, 3.6f * u, dot, alpha = show)
    drawLine(K.GoldLight, dot, dot + Offset(0f, 7f * u), 2.6f * u, StrokeCap.Round, alpha = show)
}
