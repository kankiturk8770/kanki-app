package cafe.kankipro.vpn

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// خشکی‌های نقشه. مرز کشورها هیچ‌وقت وسط انیمیشن کشیده نمی‌شود: برای هر نما یک عکس تیز پشت صحنه آماده می‌شود، و زیر حرکت دوربین عکس کل جهان ([MapData.world]) هست،
// پس دوربین از هر جای دنیا به هر جای دیگر برود هیچ تکه‌ای خالی نمی‌ماند. عکس‌ها ماسک بی‌رنگ‌اند و رنگ تم موقع نشان دادن رویشان می‌نشیند.

/** عکس خشکی‌های یک نما: فقط ماسک، بی رنگ */
internal class LandSheet(val view: MapView, val mask: ImageBitmap)

/** عکس کل جهان، برای زیر حرکت دوربین؛ یک بار و همراه خواندن خود نقشه ساخته می‌شود ([MapData.load]) */
internal fun worldSheet(countries: List<Country>): LandSheet =
    landSheet(countries, MapView(-180.0, 180.0, 90.0, -90.0), IntSize(WORLD_PX, WORLD_PX / 2)) { c, line -> fill(c, .07f); edge(c, line, .30f) }

private const val WORLD_PX = 2560

/**
 * تکه‌ی [view] از [countries] روی عکسی به اندازه‌ی [px]؛ نمایی که از ۱۸۰ درجه رد شده ادامه‌ی آن طرف زمین را هم دارد. [ink] هر کشور را در فضای درجه
 * می‌کشد و ضخامت یک پیکسل را می‌گیرد.
 */
private fun landSheet(countries: List<Country>, view: MapView, px: IntSize, ink: DrawScope.(Country, Float) -> Unit): LandSheet {
    val mask = ImageBitmap(px.width, px.height, ImageBitmapConfig.Alpha8)
    val sx = (px.width / (view.lon1 - view.lon0)).toFloat()
    val sy = (px.height / (view.lat0 - view.lat1)).toFloat()
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(mask), Size(px.width.toFloat(), px.height.toFloat())) {
        for (turn in TURNS) {
            val seen = countries.filter { it.maxLon + turn > view.lon0 && it.minLon + turn < view.lon1 && it.maxLat > view.lat1 && it.minLat < view.lat0 }
            withTransform({
                translate(((turn - view.lon0) * sx).toFloat(), (view.lat0 * sy).toFloat())
                scale(sx, sy, pivot = Offset.Zero)
            }) { for (c in seen) ink(c, 1f / sx) }
        }
    }
    return LandSheet(view, mask)
}

/** خود زمین و یک دور کامل آن از هر دو طرف: هیچ نمایی از این بیشتر نمی‌رود */
private val TURNS = listOf(0.0, -360.0, 360.0)

private fun ink(a: Float) = Color.White.copy(alpha = a)
private fun DrawScope.fill(c: Country, a: Float) = drawPath(c.path, ink(a))
private fun DrawScope.edge(c: Country, w: Float, a: Float) = drawPath(c.border, ink(a), style = Stroke(w))

/** یک عکس آماده و پیدایی‌اش روی صفحه */
@Stable
private class Shown(val sheet: LandSheet) { var seen by mutableFloatStateOf(0f) }

/**
 * عکس‌های آماده‌ی صحنه‌ی الان: خشکی‌های نما و کشورهای روشن (شما و سرور). کشیدن هر کدام روی گوشی ده‌ها میلی‌ثانیه طول می‌کشد، پس کار [mapPainter] است و صفحه
 * هیچ‌وقت منتظرش نمی‌ماند: دوربین همان لحظه روی عکس کل جهان و عکس قبلی راه می‌افتد و عکس تازه که آماده شد نرم روی همان‌ها می‌نشیند.
 */
@Stable
private class LandSheets {
    var before by mutableStateOf<LandSheet?>(null)
        private set
    var now by mutableStateOf<Shown?>(null)
        private set
    val lit = mutableStateMapOf<String, Shown>()

    suspend fun land(list: List<Country>, px: IntSize, view: MapView) {
        val made = withContext(mapPainter) {
            landSheet(list, view, px) { c, line -> fill(c, .07f); edge(c, line * 3f, .10f); edge(c, line, .38f) }.also { it.mask.prepareToDraw() }
        }
        before = now?.sheet
        val top = Shown(made)
        now = top
        softly(SHARP_MS) { top.seen = it }
        before = null
    }

    /** کشورهای [isos]، تا جایی که در راه دوربین از [from] تا [to] دیده می‌شوند و با دقت نزدیک‌ترین نما */
    suspend fun countries(list: List<Country>, px: IntSize, from: MapView, to: MapView, isos: Set<String>, gone: String?) = coroutineScope {
        lit.keys.toList().forEach { if (it !in isos && it != gone) lit.remove(it) }
        for (iso in isos) {
            val made = withContext(mapPainter) { country(list, px, from.near(to), to, iso)?.also { it.mask.prepareToDraw() } } ?: continue
            // کشوری که از قبل روشن بود همان‌طور روشن می‌ماند و فقط عکسش تیزتر می‌شود
            val was = lit[iso]
            val top = Shown(made).also { it.seen = was?.seen ?: 0f }
            lit[iso] = top
            if (top.seen < 1f) launch { val at = top.seen; softly(SHARP_MS) { top.seen = at + (1f - at) * it } }
        }
    }
}

/** عکس تازه‌ی یک نما در این زمان روی عکس قبلی تیز می‌شود */
private const val SHARP_MS = 160

/** عکس‌های نقشه یکی‌یکی و بیرون از رشته‌ی اصلی کشیده می‌شوند */
internal var mapPainter: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)

/** کشور [iso] تنها، برای راه دوربین بین دو نما؛ null: در این راه نیست */
private fun country(list: List<Country>, px: IntSize, near: MapView, to: MapView, iso: String): LandSheet? {
    val c = list.firstOrNull { it.iso == iso } ?: return null
    val all = MapView(minOf(near.lon0, to.lon0), maxOf(near.lon1, to.lon1), maxOf(near.lat0, to.lat0), minOf(near.lat1, to.lat1))
    val k = px.width / minOf(near.wide, to.wide)
    val pad = 6 / k
    // کشوری که از ۱۸۰ درجه رد می‌شود (روسیه، آمریکا) دو تکه‌ی دور از هم دارد: همه‌ی راه
    val view = if (c.maxLon - c.minLon > 300f) all else {
        val turn = nearLon((c.minLon + c.maxLon) / 2.0, all.lon) - (c.minLon + c.maxLon) / 2.0
        MapView(maxOf(all.lon0, c.minLon + turn - pad), minOf(all.lon1, c.maxLon + turn + pad), minOf(all.lat0, c.maxLat + pad), maxOf(all.lat1, c.minLat - pad))
    }
    val w = (view.lon1 - view.lon0) * k
    val h = (view.lat0 - view.lat1) * k
    if (w < 1 || h < 1) return null
    val less = minOf(1.0, px.width * LIT_MAX / w, px.height * LIT_MAX / h)
    return landSheet(listOf(c), view, IntSize((w * less).toInt().coerceAtLeast(1), (h * less).toInt().coerceAtLeast(1))) { one, dot ->
        // عکس کوچک‌تر موقع نشان دادن بزرگ می‌شود؛ خط مرزش به همان اندازه نازک‌تر است تا روی صفحه مثل بقیه‌ی کشورها باشد
        val line = dot * less.toFloat()
        fill(one, .25f); edge(one, line * 4f, .28f); edge(one, line * 1.6f, 1f)
    }
}

/** عکس یک کشور روشن از این چند برابر قاب بزرگ‌تر نمی‌شود */
private const val LIT_MAX = 2.0

/** محو شدن نرم لبه‌های یک نما روی عکس کل جهان، وسط حرکت دوربین */
private val softSpot: ImageBitmap by lazy {
    ImageBitmap(64, 64).also { bmp ->
        val edge = arrayOf(0f to Color.Transparent, .16f to Color.Black, .84f to Color.Black, 1f to Color.Transparent)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bmp), Size(64f, 64f)) {
            drawRect(Brush.horizontalGradient(*edge))
            drawRect(Brush.verticalGradient(*edge), blendMode = BlendMode.DstIn)
        }
    }
}

/** لایه‌ی خشکی‌ها: همه‌ی کشورها با ته‌رنگ شفاف تم، کشور شما به لهجه‌ی روشن آن و کشور سرور به رنگ اصلی؛ دریا هیچ رنگی ندارد و زمینه‌ی خود صفحه دیده می‌شود */
@Composable
internal fun LandLayer(countries: List<Country>?, stage: MapStage, userIso: String?, px: IntSize) {
    val sheets = remember { LandSheets() }
    val to = stage.shot.view
    val server = stage.marks.pin?.iso
    LaunchedEffect(countries, px, to, userIso, server) {
        val list = countries ?: return@LaunchedEffect
        sheets.countries(list, px, stage.view, to, setOfNotNull(userIso, server), stage.gone?.iso)
    }
    LaunchedEffect(countries, px, to) { countries?.let { sheets.land(it, px, to) } }
    Spacer(
        Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawBehind {
            val v = stage.view
            val now = sheets.now
            // لایه‌ی جدای خود نقشه، تا ماسک‌ها فقط خشکی را محو کنند نه زمینه‌ی پشتش؛ مرز لایه نمای بزرگ‌تر از قاب را هم می‌بُرد
            clipRect {
                drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint()) }
                if (now != null && now.seen >= 1f && stage.t >= 1f && now.sheet.view == stage.shot.view) sheet(now.sheet, v, K.Gold) else {
                    MapData.world?.let { w -> for (turn in TURNS) sheet(w, v, K.Gold, at = w.view.turned(turn)) }
                    sheets.before?.let { over(it, v, 1f) }
                    now?.let { over(it.sheet, v, it.seen) }
                }
                fun lit(iso: String?, c: Color, a: Float) { if (iso != null && a > 0f) sheets.lit[iso]?.let { sheet(it.sheet, v, c, a * it.seen) } }
                val left = stage.gone?.iso
                // کشور خود شما وقتی کشور سرور هم هست رنگ سرور را می‌گیرد
                val taken = (if (server == userIso) stage.pinSeen else 0f) + (if (left == userIso) stage.goneSeen else 0f)
                lit(userIso, K.UserCountry, YOU_LIT * (1f - taken).coerceIn(0f, 1f))
                lit(left, K.Gold, stage.goneSeen)
                lit(server, K.Gold, stage.pinSeen)
                drawRect(edgeMaskV, blendMode = BlendMode.DstIn)
                drawRect(edgeMaskH, blendMode = BlendMode.DstIn)
                drawIntoCanvas { it.restore() }
            }
        },
    )
}

/** کشور شما کمی کم‌نورتر از کشور سرور است */
private const val YOU_LIT = .70f

private val MapView.wide: Double get() = lon1 - lon0
private fun MapView.turned(by: Double): MapView = if (by == 0.0) this else copy(lon0 = lon0 + by, lon1 = lon1 + by)

/** نمای [of] جایش را روی همان تکه از آنچه تا حالا کشیده شده می‌گیرد، به اندازه‌ی [k] و با لبه‌ی محو؛ پس مرزها وسط راه تیز می‌شوند و هیچ‌چیز نمی‌پرد */
private fun DrawScope.over(of: LandSheet, v: MapView, k: Float) {
    fun soft(alpha: Float, mode: BlendMode) = placed(of.view.near(v), v) { drawImage(softSpot, dstSize = whole(), alpha = alpha, blendMode = mode) }
    soft(k, BlendMode.DstOut)
    drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint().apply { blendMode = BlendMode.Plus; alpha = k }) }
    sheet(of, v, K.Gold)
    soft(1f, BlendMode.DstIn)
    drawIntoCanvas { it.restore() }
}

private fun DrawScope.whole() = IntSize(size.width.toInt(), size.height.toInt())

/** یک عکس سر جایش در نمای [v]؛ [at]: آن دور زمین که کشیده می‌شود */
private fun DrawScope.sheet(of: LandSheet, v: MapView, color: Color, alpha: Float = 1f, at: MapView = of.view.near(v)) {
    if (at.lon1 <= v.lon0 || at.lon0 >= v.lon1) return
    placed(at, v) { drawImage(of.mask, dstSize = whole(), alpha = alpha, colorFilter = ColorFilter.tint(color)) }
}

/** کشیدن چیزی که برای نمای [of] ساخته شده، سر جایش در نمای [v] */
private inline fun DrawScope.placed(of: MapView, v: MapView, block: DrawScope.() -> Unit) {
    val sx = (size.width / (v.lon1 - v.lon0)).toFloat()
    val sy = (size.height / (v.lat0 - v.lat1)).toFloat()
    withTransform({
        translate(((of.lon0 - v.lon0) * sx).toFloat(), ((v.lat0 - of.lat0) * sy).toFloat())
        scale(((of.lon1 - of.lon0) / (v.lon1 - v.lon0)).toFloat(), ((of.lat0 - of.lat1) / (v.lat0 - v.lat1)).toFloat(), pivot = Offset.Zero)
    }) { block() }
}

/** ماسک محو شدن نرم لبه‌های خشکی‌ها در زمینه‌ی صفحه (فقط زمین؛ سنجاق‌ها همیشه داخل ناحیه‌ی امن و کامل‌اند) */
private val edgeMaskV = Brush.verticalGradient(0f to Color.Transparent, .10f to Color.Black.copy(alpha = .35f), .24f to Color.Black, .70f to Color.Black, .88f to Color.Black.copy(alpha = .35f), 1f to Color.Transparent)
private val edgeMaskH = Brush.horizontalGradient(0f to Color.Transparent, .08f to Color.Black.copy(alpha = .35f), .20f to Color.Black, .80f to Color.Black, .92f to Color.Black.copy(alpha = .35f), 1f to Color.Transparent)
