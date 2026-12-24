@file:OptIn(ExperimentalTextApi::class)

package cafe.kankipro.vpn

import android.content.res.Resources
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

// لوگوی کانکی (۱.۵۷): همان سپر و K آیکون برنامه، بریده از زمینه و بی کادر مربع. دو تصویر روی هم: فلز خاکستری خنثی (logo_metal) و شیشه و
// نورش (logo_glow، فقط ماسک) که با رنگ همان تم روی آن می‌تابد؛ پس یک لوگو برای هر چهار تم بس است.

/** ضلع هر دو تصویر لوگو (پیکسل) */
private const val LOGO_PX = 512

/** شعاع حلقه‌ی بیرونی HUD نسبت به نصف ضلع لوگو (همان نسبت آیکون) */
const val HUD_REACH = 1.125f

/** شعاع هاله، بیرونی‌ترین نور نشان، نسبت به نصف ضلع لوگو: لایه‌ای که محو یا کوچک می‌شود باید دست‌کم همین‌قدر جا داشته باشد */
const val HALO_REACH = 1.75f

/** تصویر لوگو در نزدیک‌ترین نصف‌شده‌ی بزرگ‌تر از [px]: لوگوی کوچک سربرگ از ۵۱۲ پیکسل یک‌باره کوچک و دندانه‌دار نمی‌شود */
private fun logoLayer(res: Resources, @DrawableRes id: Int, px: Int): ImageBitmap {
    var sample = 1
    while (LOGO_PX / (sample * 2) >= px) sample *= 2
    return BitmapFactory.decodeResource(res, id, BitmapFactory.Options().apply { inScaled = false; inSampleSize = sample }).asImageBitmap()
}

/**
 * نشان برنامه به ضلع [size]. [lit]: نور شیشه (۰ فلز خاموش، ۱ روشن). [halo]: هاله‌ی رنگ تم پشت نشان. [rings]: حلقه‌های HUD دور آن
 * (بیرون از کادر، تا [HUD_REACH] برابر)؛ [spin] آن‌ها را آرام می‌چرخاند. همه فقط هنگام کشیدن خوانده می‌شوند و چیزی دوباره چیده نمی‌شود.
 */
@Composable
fun KankiLogo(
    size: Dp, modifier: Modifier = Modifier,
    lit: () -> Float = { 1f }, halo: () -> Float = { 0f }, rings: () -> Float = { 0f }, spin: Boolean = false,
) {
    val res = LocalContext.current.resources
    val px = with(LocalDensity.current) { size.roundToPx() }
    val metal = remember(res, px) { logoLayer(res, R.drawable.logo_metal, px) }
    val glass = remember(res, px) { logoLayer(res, R.drawable.logo_glow, px) }
    val clock = if (spin) motionTime() else null
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2
        val c = center
        val on = lit().coerceIn(0f, 1f)
        val h = halo().coerceIn(0f, 1f)
        if (h > 0f) drawCircle(Brush.radialGradient(listOf(K.Gold.copy(alpha = .30f * h), K.Gold.copy(alpha = .08f * h), Color.Transparent), c, r * HALO_REACH), r * HALO_REACH, c)
        val ring = rings()
        if (ring > 0f) hudRings(c, r * HUD_REACH, K.Gold, ring, (clock?.value ?: 0f) * 14f)
        val dst = IntSize(this.size.width.toInt(), this.size.height.toInt())
        // سایه‌ی نرم زیر نشان، تا از زمینه جدا بایستد
        val s = c + Offset(0f, r * .14f)
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .55f), Color.Transparent), s, r * 1.05f), r * 1.05f, s)
        drawImage(metal, dstSize = dst, filterQuality = FilterQuality.High)
        if (on > 0f) drawImage(glass, dstSize = dst, alpha = on, colorFilter = ColorFilter.tint(K.Gold), blendMode = BlendMode.Plus, filterQuality = FilterQuality.High)
    }
}

/** کمان‌های نازک بیرونی حلقه‌ی HUD (شروع و طول به درجه)؛ نقطه‌ی هر کمان در شروع آن است */
private val HUD_ARCS = listOf(-58.7f to -68.2f, 145.7f to 60.9f, -27.5f to 54.4f, 121.5f to -68.5f)

/** تکه‌های پررنگ حلقه‌ی میانی */
private val HUD_BARS = listOf(-90f to -34.8f, 180f to 25.2f, 0f to 25.8f, 90f to -34.5f)

/**
 * حلقه‌های HUD آیکون: کمان‌های نازک نقطه‌دار، حلقه‌ی میانی با چهار تکه‌ی نورانی و حلقه‌ی کم‌رنگ داخلی. [show] از ۰ تا ۱ آن‌ها را از
 * شروعشان می‌کشد و روشن می‌کند؛ [turn] چرخش به درجه (دو حلقه خلاف هم).
 */
fun DrawScope.hudRings(c: Offset, r: Float, color: Color, show: Float, turn: Float = 0f) {
    val k = show.coerceIn(0f, 1f)
    val thin = r * .010f
    fun arc(radius: Float, from: Float, sweep: Float, w: Float, col: Color, cap: StrokeCap = StrokeCap.Butt) =
        drawArc(col, from, sweep, false, Offset(c.x - radius, c.y - radius), Size(radius * 2, radius * 2), style = Stroke(w, cap = cap))
    for ((from, sweep) in HUD_ARCS) {
        val a = from + turn
        arc(r, a, sweep * k, thin, color.copy(alpha = .60f * k), StrokeCap.Round)
        val t = Math.toRadians(a.toDouble())
        drawCircle(color.copy(alpha = .55f * k), r * .018f, c + Offset((cos(t) * r).toFloat(), (sin(t) * r).toFloat()))
    }
    val mid = r * .943f
    drawCircle(color.copy(alpha = .38f * k), mid, c, style = Stroke(thin))
    for ((from, sweep) in HUD_BARS) {
        val a = from - turn * .6f
        arc(mid, a, -sweep * .65f, r * .030f, color.copy(alpha = .22f * k))
        arc(mid, a, sweep * k, r * .085f, color.copy(alpha = .14f * k))
        arc(mid, a, sweep * k, r * .036f, color.copy(alpha = .95f * k))
        arc(mid, a, sweep * k, r * .012f, lerp(color, Color.White, .65f).copy(alpha = k))
    }
    drawCircle(color.copy(alpha = .16f * k), r * .86f, c, style = Stroke(thin))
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
