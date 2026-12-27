package cafe.kankipro.vpn

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

// رسم نقشه در سه لایه‌ی جدا، تا انیمیشن هیچ‌وقت مرز کشورها را دوباره نکشد: خشکی‌ها (عکس آماده)، خط اتصال و موج‌ها (هر فریم)، سنجاق و نام‌ها

/** سنجاق سرور فعال (dp): قطر پرچم و بلندی میله؛ و شعاع نقطه‌ی سرورهای دیگر */
private const val BADGE_ON = 21f
private const val POLE_ON = 15f
private const val DOT = 1.7f

/** حرکت دوربین نقشه: نزدیک شدن به سرور با اتصال، برگشتن با قطع، و رفتن از یک سرور به سرور دیگر */
private const val ZOOM_IN_MS = 450
private const val ZOOM_OUT_MS = 350
private const val MOVE_MS = 420

/** کمان اتصال: کمی بعد از شروع زوم از شما تا سرور کشیده می‌شود (بسته‌های نور فقط بعد از آن راه می‌افتند)، و با قطع محو می‌شود */
private const val TRACE_AT_MS = 50
private const val TRACE_MS = 400
private const val ROUTE_OUT_MS = 250

/** سنجاقی که کشورش عوض شده: سر جای خودش محو و کوچک می‌شود، تا این اندازه، و تازه همین‌طور سر جای خودش پیدا می‌شود */
private const val PIN_MS = 200
private const val PIN_SMALL = .84f

/** کمترین خمیدگی کمان، برای کشورهای نزدیک هم، و سهمی از بلندی نقشه که کمان بالاتر از آن نمی‌رود */
private val MIN_LIFT = 40.dp
private const val ARC_TOP = .08f

/**
 * یک نمای کامل نقشه، همه با طول و عرض جغرافیایی؛ دوربین، نقطه‌های سرورهای دیگر ([dots]) و «شما» با هم از یک صحنه به صحنه‌ی بعدی می‌روند. همه‌ی
 * لایه‌ها فقط همین را می‌خوانند، پس هیچ فریمی نیست که نیمی از سرور تازه و نیمی از سرور قبلی باشد. [tag]: گوشه‌ی نوشته‌ی «شما» نسبت به نقطه‌اش
 * (پیکسل، [youLabel]).
 */
internal data class MapScene(val view: MapView, val pin: MapPin?, val dots: List<Geo>, val you: Geo?, val tag: Offset, val userIso: String?, val live: Boolean)

private fun glide(a: Geo?, b: Geo?, t: Float): Geo? = when {
    a == null -> b
    b == null -> a
    else -> Geo(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
}

/** صحنه‌ی روی صفحه و راه رسیدن به آن: [t] از ۰ (همان که روی صفحه بود، [from]) تا ۱ ([scene]) */
@Stable
internal class MapStage(first: MapScene, private var size: IntSize) {
    var scene by mutableStateOf(first)
        private set
    var from by mutableStateOf(first)
        private set
    var t by mutableFloatStateOf(1f)
        private set

    /** سنجاقی که دارد می‌رود، و پیدایی‌اش وقتی رفتنش شروع شد */
    var gone by mutableStateOf<MapPin?>(null)
        private set
    private var goneFrom = 1f

    /** پیدایی سنجاق این صحنه؛ همان ساعتی که [gone] را می‌برد */
    var pinSeen by mutableFloatStateOf(1f)
        private set

    val view: MapView get() = from.view.lerp(scene.view, t)
    val you: Geo? get() = glide(from.you, scene.you, t)
    val tag: Offset get() = lerp(from.tag, scene.tag, t)

    /** جای سنجاق این صحنه: فقط در همان کشور جابه‌جا می‌شود (جای دقیق‌تر خروجی)، هیچ‌وقت از کشوری به کشور دیگر سر نمی‌خورد */
    val pinGeo: Geo? get() = scene.pin?.let { p -> from.pin?.takeIf { it.iso == p.iso }?.let { glide(it.geo, p.geo, t) } ?: p.geo }
    val goneSeen: Float get() = goneFrom * (1f - pinSeen)

    /** پیدایی چیزی که در صحنه‌ی قبلی بود ([before]) یا در این صحنه هست ([now])؛ آنچه تازه آمده یا رفته نرم پیدا و محو می‌شود */
    fun seen(before: Boolean, now: Boolean): Float = if (before && now) 1f else if (now) t else if (before) 1f - t else 0f

    /**
     * رفتن به صحنه‌ی تازه از همان جایی که الان روی صفحه است، حتی وسط حرکت قبلی. فقط اندازه‌ی تازه‌ی قاب، آن هم پیش از آن که صفحه جا افتاده باشد
     * ([settled])، بی حرکت است؛ عوض شدن سرور یا هشدار روی نقشه، هم‌زمان با وصل یا قطع هم، هیچ‌وقت نمی‌پرد.
     */
    suspend fun go(next: MapScene, frame: IntSize, settled: Boolean) {
        if (next == scene && frame == size) return
        val jump = frame != size && !settled
        val ms = when {
            next.live && !scene.live -> ZOOM_IN_MS
            !next.live && scene.live -> ZOOM_OUT_MS
            else -> MOVE_MS
        }
        val now = scene.copy(view = view, you = you, tag = tag, pin = scene.pin?.let { p -> pinGeo?.let { p.copy(geo = it) } })
        val swap = next.pin?.iso != scene.pin?.iso
        if (swap) { gone = now.pin; goneFrom = pinSeen; pinSeen = 0f }
        size = frame
        scene = next
        from = if (jump) next else now
        t = if (jump) 1f else 0f
        if (jump) pinSeen = 1f
        coroutineScope {
            if (pinSeen < 1f) launch {
                animate(pinSeen, 1f, animationSpec = tween((PIN_MS * (1f - pinSeen)).toInt(), easing = FastOutSlowInEasing)) { v, _ -> pinSeen = v }
            }
            if (t < 1f) animate(0f, 1f, animationSpec = tween(ms, easing = FastOutSlowInEasing)) { v, _ -> t = v }
        }
    }
}

/**
 * نقشه‌ی جهان (فقط نمایش، لمس نمی‌شود). تمام کشورهای جهان از داده‌ی Natural Earth؛ کشور شما به لهجه‌ی روشن تم و کشور سرور به رنگ اصلی آن.
 * زمینه‌اش کاملاً شفاف است. فقط سرور فعال سنجاق «پرچم روی میله» و برچسب دارد؛ بقیه‌ی سرورها نقطه‌های کوچک‌اند. «شما» یک نقطه‌ی راداری روی زمین است
 * (اگر هم‌کشور سرور باشد کمی کنار می‌رود) و اسمش همیشه آن طرف نقطه که کمان نیست. قطع: نمای کلی دور شما و سرورها، بی هیچ خطی؛ در حال اتصال: خط‌چین محو ([route])؛ وصل: زوم متعادل
 * روی جعبه‌ی شما و سرور، کمانی که از پای شما تا پای میله‌ی سرور کشیده می‌شود و بعد نورهایی که رویش به سرور می‌روند.
 * [topInset]: نوار بالای نقشه که زیر یک هشدار است: پرچم، برچسب و «شما» همه زیر آن قاب می‌شوند.
 */
@Composable
fun WorldMap(countries: List<Country>?, pins: List<MapPin>, user: Geo?, userIso: String?, route: RouteMode, modifier: Modifier = Modifier, topInset: Dp = 0.dp) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val size = IntSize(constraints.maxWidth, constraints.maxHeight)
        if (size.width < 2 || size.height < 2) return@BoxWithConstraints
        val cover = with(density) { topInset.toPx() }.coerceIn(0f, size.height * .5f)
        val tm = rememberTextMeasurer(cacheSize = 24)
        val font = if (LangState.en) Poppins else Vazir
        // اندازه‌ی متن‌های نقشه با dp است، نه فونت گوشی؛ نقشه یک تصویر است
        val label = remember(tm, font, density, LangState.en) { tm.measure(tr("شما"), TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = with(density) { 10.dp.toSp() })) }
        val next = remember(size, density, cover, pins, user, userIso, route, label) { mapScene(size, density, cover, pins, user, userIso, route, label.size) }
        val stage = remember { MapStage(next, size) }
        val settled = LocalSettled.current
        LaunchedEffect(next, size) { stage.go(next, size, settled()) }

        // نقشه‌ای که هنوز خوانده نشده: خشکی‌ها، سنجاق‌ها و «شما» یک‌جا و با هم پیدا می‌شوند، نه سنجاق‌ها تنها روی سیاهی
        val shown by animateFloatAsState(if (countries != null) 1f else 0f, tween(400, easing = LinearOutSlowInEasing), label = "map")
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
            LandLayer(countries, stage)
            RouteLayer(stage, route, next.pin)
            MarkLayer(stage, cover, tm, font, label)
        }
    }
}

/** قاب نقشه و جای همه‌چیز در آن. [label]: اندازه‌ی نوشته‌ی «شما» */
internal fun mapScene(size: IntSize, density: Density, cover: Float, pins: List<MapPin>, user: Geo?, userIso: String?, route: RouteMode, label: IntSize): MapScene = with(density) {
    val w = size.width.toFloat()
    val h = size.height.toFloat()
    val aspect = (w / h).toDouble()
    val live = route == RouteMode.LIVE
    val inset = 4.dp.toPx()
    // جای دقیق کاربر هنوز معلوم نیست: همان کشورش
    val home = user ?: geoOfIso(userIso)
    // حاشیه‌ی امن: دست‌کم ۲۸٪ / ۱۸٪، و روی کارت کوتاه به اندازه‌ی واقعی میله، پرچم و برچسب (dp)، تا هیچ‌کدام بریده نشود؛ پایین به اندازه‌ی «شما» زیر نقطه‌اش
    val top = maxOf(SAFE_TOP, (((POLE_ON + BADGE_ON + 34f).dp.toPx() + cover) / h).toDouble()).coerceAtMost(if (cover > 0f) .78 else .6)
    val side = maxOf(SAFE_SIDE, (52.dp.toPx() / w).toDouble()).coerceAtMost(.4)
    val bottom = maxOf(SAFE_BOTTOM, ((YOU_GAP.dp.toPx() + label.height + inset) / h).toDouble()).coerceAtMost(.9 - top)
    val sel = pins.firstOrNull { it.selected }
    val safe = safePoints(home, userIso)
    val all = pins.map { it.geo } + listOfNotNull(home) + safe
    val view = if (live) frameView(if (home == null && sel == null) all else listOfNotNull(home, sel?.geo) + safe, aspect, 16.0, top, side, bottom)
        else frameView(all, aspect, 30.0, top, side, bottom)
    // شما: روی زمین، همیشه داخل کشور خودتان. اگر روی پای میله‌ی سرور می‌افتد (هم‌شهر یا خیلی نزدیک)، به نقطه‌ی داخلی کشورتان (نقطه‌ی برچسب
    // Natural Earth) می‌رود؛ اگر آن هم نزدیک است، کمی پایین‌تر از پای میله (هرگز به کشور دیگر)
    val apart = 18.dp.toPx()
    val server = sel?.let { view.project(it.geo, w, h) }
    val you = home?.let { u ->
        fun clear(g: Geo) = server == null || (view.project(g, w, h) - server).getDistance() >= apart
        when {
            clear(u) -> u
            else -> MapData.label(userIso)?.takeIf { clear(it) } ?: sel?.geo?.let { Geo(it.lat - apart / h * (view.lat0 - view.lat1), it.lon) }
        }
    }
    // نوشته‌ی «شما» آن طرف نقطه که کمان (یا خط‌چین اتصال) از آن بیرون نمی‌رود؛ بی خط، زیر نقطه
    val tag = you?.let { view.project(it, w, h) }?.let { at ->
        val leave = if (server == null || route == RouteMode.NONE) Offset.Zero else arcControl(at, server, MIN_LIFT.toPx(), h * ARC_TOP) - at
        youLabel(at, leave, Size(label.width.toFloat(), label.height.toFloat()), YOU_GAP.dp.toPx(), Size(w, h), inset) - at
    } ?: Offset.Zero
    MapScene(view, sel, pins.filter { !it.selected }.map { it.geo }, you, tag, userIso, live)
}

// ------------------------------------------------------------------ لایه‌ی ثابت: خشکی‌ها

/** خشکی‌های یک نما: فقط ماسک (بی رنگ)، پس عوض شدن تم هیچ‌چیز را دوباره نمی‌کشد و رنگ موقع نشان دادن روی آن می‌نشیند */
private class Land(val view: MapView, val pinIso: String?, val userIso: String?, val base: ImageBitmap, val pin: ImageBitmap, val you: ImageBitmap)

/** عکس آماده‌ی صحنه‌ی الان و صحنه‌ی قبلی (تا پایان حرکت دوربین)؛ فقط با عوض شدن نما، سرور، کشور شما یا اندازه‌ی قاب از نو کشیده می‌شود */
private class LandCache {
    private var countries: List<Country>? = null
    private var size = IntSize.Zero
    var now: Land? = null
        private set
    var before: Land? = null

    fun at(list: List<Country>?, px: IntSize, s: MapScene, density: Density): Land? {
        val old = now
        if (list === countries && px == size && old != null && old.view == s.view && old.pinIso == s.pin?.iso && old.userIso == s.userIso) return old
        before = old.takeIf { list === countries && px == size }
        countries = list
        size = px
        now = list?.let { drawLand(it, px, s, density) }
        return now
    }
}

/** محو شدن نرم لبه‌های نمای نزدیک‌تر روی نمای بازتر، وسط حرکت دوربین */
private val softSpot: ImageBitmap by lazy {
    ImageBitmap(64, 64).also { bmp ->
        val edge = arrayOf(0f to Color.Transparent, .22f to Color.Black, .78f to Color.Black, 1f to Color.Transparent)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bmp), Size(64f, 64f)) {
            drawRect(Brush.horizontalGradient(*edge))
            drawRect(Brush.verticalGradient(*edge), blendMode = BlendMode.DstIn)
        }
    }
}

private fun drawLand(countries: List<Country>, px: IntSize, s: MapScene, density: Density): Land {
    val v = s.view
    val sx = (px.width / (v.lon1 - v.lon0)).toFloat()
    val sy = (px.height / (v.lat0 - v.lat1)).toFloat()
    val line = 1f / sx
    fun mask(block: DrawScope.() -> Unit) = ImageBitmap(px.width, px.height, ImageBitmapConfig.Alpha8).also { bmp ->
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bmp), Size(px.width.toFloat(), px.height.toFloat())) {
            withTransform({
                translate((-v.lon0 * sx).toFloat(), (v.lat0 * sy).toFloat())
                scale(sx, sy, pivot = Offset.Zero)
            }) { block() }
        }
    }
    fun ink(a: Float) = Color.White.copy(alpha = a)
    fun DrawScope.edge(c: Country, w: Float, a: Float) = drawPath(c.path, ink(a), style = Stroke(line * w))
    val seen = countries.filterNot { it.maxLon < v.lon0 || it.minLon > v.lon1 || it.maxLat < v.lat1 || it.minLat > v.lat0 }
    return Land(
        v, s.pin?.iso, s.userIso,
        // فقط ته‌رنگ شفاف روی خشکی؛ دریا هیچ رنگی ندارد و زمینه‌ی خود صفحه دیده می‌شود
        base = mask {
            for (c in seen) {
                drawPath(c.path, ink(.07f))
                if (c.iso != s.pin?.iso && c.iso != s.userIso) { edge(c, 3f, .10f); edge(c, 1f, .38f) }
            }
        },
        pin = mask { for (c in seen) if (c.iso == s.pin?.iso) { drawPath(c.path, ink(.26f)); edge(c, 4f, .28f); edge(c, 1.6f, 1f) } },
        you = mask { for (c in seen) if (c.iso == s.userIso && c.iso != s.pin?.iso) { drawPath(c.path, ink(.16f)); edge(c, 4f, .25f); edge(c, 1.4f, .75f) } },
    )
}

@Composable
private fun LandLayer(countries: List<Country>?, stage: MapStage) {
    val cache = remember { LandCache() }
    Spacer(
        Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
            val now = cache.at(countries, IntSize(size.width.toInt(), size.height.toInt()), stage.scene, this)
            onDrawBehind {
                if (now == null) return@onDrawBehind
                val v = stage.view
                if (stage.t >= 1f) cache.before = null
                // لایه‌ی جدای خود نقشه، تا ماسک‌ها فقط خشکی را محو کنند نه زمینه‌ی پشتش؛ مرز لایه نمای بزرگ‌تر از قاب را هم می‌بُرد
                clipRect {
                    drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint()) }
                    val old = cache.before
                    if (old == null) land(now, v) else moving(old, now, v, stage.t)
                    drawRect(edgeMaskV, blendMode = BlendMode.DstIn)
                    drawRect(edgeMaskH, blendMode = BlendMode.DstIn)
                    drawIntoCanvas { it.restore() }
                }
            }
        },
    )
}

/**
 * وسط حرکت دوربین: نمای بازتر زیر است و نمای نزدیک‌تر، با لبه‌ی محو، جایش را روی همان تکه می‌گیرد؛ پس مرزها وسط زوم تیز می‌شوند و در پایان
 * چیزی نمی‌پرد.
 */
private fun DrawScope.moving(old: Land, now: Land, v: MapView, t: Float) {
    val closer = now.view.lon1 - now.view.lon0 <= old.view.lon1 - old.view.lon0
    val wide = if (closer) old else now
    val tight = if (closer) now else old
    val k = smooth(if (closer) t else 1f - t)
    // فقط سرور یا کشور شما عوض شده و نما همان است: محو متقاطع ساده
    val same = wide.view == tight.view
    fun DrawScope.soft(alpha: Float, mode: BlendMode) = placed(tight.view, v) { drawImage(softSpot, dstSize = IntSize(size.width.toInt(), size.height.toInt()), alpha = alpha, blendMode = mode) }
    land(wide, v, if (same) 1f - k else 1f)
    if (!same) soft(k, BlendMode.DstOut)
    drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint().apply { blendMode = BlendMode.Plus; alpha = k }) }
    land(tight, v)
    if (!same) soft(1f, BlendMode.DstIn)
    drawIntoCanvas { it.restore() }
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

private fun DrawScope.land(l: Land, v: MapView, alpha: Float = 1f) = placed(l.view, v) {
    drawImage(l.base, alpha = alpha, colorFilter = ColorFilter.tint(K.Gold))
    drawImage(l.you, alpha = alpha, colorFilter = ColorFilter.tint(K.UserCountry))
    drawImage(l.pin, alpha = alpha, colorFilter = ColorFilter.tint(K.Gold))
}

/** ماسک محو شدن نرم لبه‌های خشکی‌ها در زمینه‌ی صفحه (فقط زمین؛ سنجاق‌ها همیشه داخل ناحیه‌ی امن و کامل‌اند) */
private val edgeMaskV = Brush.verticalGradient(0f to Color.Transparent, .10f to Color.Black.copy(alpha = .35f), .24f to Color.Black, .70f to Color.Black, .88f to Color.Black.copy(alpha = .35f), 1f to Color.Transparent)
private val edgeMaskH = Brush.horizontalGradient(0f to Color.Transparent, .08f to Color.Black.copy(alpha = .35f), .20f to Color.Black, .80f to Color.Black, .92f to Color.Black.copy(alpha = .35f), 1f to Color.Transparent)

// ------------------------------------------------------------------ لایه‌ی زنده: خط اتصال، بسته‌های نور و موج‌ها

/**
 * کمان اتصال: [trace] چقدرش کشیده شده، [alpha] پیدا بودنش، [to] سروری که کمان به آن می‌رود (تا پایان محو شدن همان می‌ماند). [gen] نسل کمان است: هر
 * شروع و هر پایان نسل تازه‌ای است، و بسته‌های نور فقط با ساعت نسلی راه می‌روند که کمانش همین حالا کامل شده ([whole])، از ثانیه‌ی صفر.
 */
@Stable
internal class RouteMotion {
    var trace by mutableFloatStateOf(0f)
        private set
    var alpha by mutableFloatStateOf(0f)
        private set
    var to by mutableStateOf<MapPin?>(null)
        private set
    var gen by mutableIntStateOf(0)
        private set
    private var drawn by mutableIntStateOf(-1)

    val whole: Boolean get() = drawn == gen

    /** جای دقیق‌تر همان سرور (کشورش همان است): کمان با سنجاق می‌رود، از نو کشیده نمی‌شود */
    fun follow(pin: MapPin?) { if (pin != null && pin.iso == to?.iso) to = pin }

    suspend fun draw(pin: MapPin) {
        gen++
        trace = 0f
        to = pin
        alpha = 1f
        animate(0f, 1f, animationSpec = tween(TRACE_MS, TRACE_AT_MS, FastOutSlowInEasing)) { v, _ -> trace = v }
        drawn = gen
    }

    suspend fun hide() {
        if (alpha <= 0f) return
        // نورهایش هم با خود خط محو می‌شوند، و با رفتنش نسل تمام است
        animate(alpha, 0f, animationSpec = tween(ROUTE_OUT_MS, easing = LinearEasing)) { v, _ -> alpha = v }
        gen++
        trace = 0f
    }
}

/** کمان و طولش برای دو سر [a] و [b]؛ فقط وقتی دو سر جابه‌جا شوند (حرکت دوربین) از نو ساخته می‌شود */
private class ArcShape {
    private var a = Offset.Unspecified
    private var b = Offset.Unspecified
    val path = Path()
    val part = Path()
    val measure = PathMeasure()

    fun set(from: Offset, to: Offset, minLift: Float, top: Float) {
        if (from == a && to == b) return
        a = from; b = to
        val m = arcControl(from, to, minLift, top)
        path.rewind(); path.moveTo(from.x, from.y); path.quadraticTo(m.x, m.y, to.x, to.y)
        measure.setPath(path, false)
    }

    fun at(q: Float): Offset = measure.getPosition(measure.length * q.coerceIn(0f, 1f))
}

/** کمان اتصال به [server] تا [live] است. فقط اتصال تازه یا کشور دیگر آن را از نو می‌کشد، نه جای دقیق‌تر خروجی که کمی بعد از وصل شدن می‌رسد */
@Composable
internal fun rememberRoute(live: Boolean, server: MapPin?): RouteMotion {
    val m = remember { RouteMotion() }
    LaunchedEffect(live, server?.iso) {
        m.hide()
        if (live && server != null) m.draw(server)
    }
    LaunchedEffect(server) { m.follow(server) }
    return m
}

/**
 * ثانیه‌های گذشته از کامل شدن همین نسل کمان (null: هنوز کامل نیست). هر نسل ساعت خودش را دارد که از صفر راه می‌افتد: اولین نور همیشه از «شما»
 * بیرون می‌آید، هیچ‌وقت از وسط راه. [whole] موقع کشیدن هم پرسیده می‌شود، تا نور نسل قبلی حتی یک فریم روی کمان تازه نماند.
 */
@Composable
internal fun RouteMotion.seconds(): () -> Float? {
    val clock = if (whole) key(gen) { motionTime() } else null
    return { clock?.value?.takeIf { whole } }
}

@Composable
private fun RouteLayer(stage: MapStage, route: RouteMode, server: MapPin?) {
    val m = rememberRoute(route == RouteMode.LIVE, server)
    // خط‌چین محو فقط وقتی واقعاً در حال وصل شدن است؛ قطع هیچ خطی نیست که اتصال به نظر بیاید
    val pend by animateFloatAsState(if (route == RouteMode.PENDING) 1f else 0f, tween(if (route == RouteMode.PENDING) 350 else ROUTE_OUT_MS), label = "pend")
    val clock = motionTime()
    val packets = m.seconds()
    val arc = remember { ArcShape() }
    val dashes = remember { listOf(ArcShape(), ArcShape()) }
    Spacer(
        Modifier.fillMaxSize().graphicsLayer { }.drawBehind {
            val w = size.width
            val h = size.height
            val v = stage.view
            val you = stage.you?.let { v.project(it, w, h) }
            val top = h * ARC_TOP
            if (you != null) {
                val ring = 4.dp.toPx()
                val room = YOU_WAVE.dp.toPx() - ring
                for (k in 0 until 2) {
                    val p = (clock.value / 2f + k * .5f) % 1f
                    drawCircle(K.UserCountry.copy(alpha = (1 - p) * .6f * stage.seen(stage.from.you != null, stage.scene.you != null)), ring + room * p, you, style = Stroke(1.dp.toPx()))
                }
            }
            if (you != null && pend > .01f) {
                val sw = 1.3.dp.toPx()
                // سرور که وسط اتصال پیدا یا عوض شود، خط‌چین قبلی با سنجاقش محو و خط‌چین تازه با سنجاق تازه پیدا می‌شود
                for ((shape, geo, a) in listOf(Triple(dashes[0], stage.pinGeo, stage.pinSeen), Triple(dashes[1], stage.gone?.geo, stage.goneSeen))) {
                    if (geo == null || a <= .01f) continue
                    shape.set(you, v.project(geo, w, h), MIN_LIFT.toPx(), top)
                    drawPath(
                        shape.path, K.Gold.copy(alpha = .38f * pend * a),
                        style = Stroke(sw, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(sw * 2.4f, sw * 3.6f), -(clock.value / 1.8f % 1f) * sw * 6f)),
                    )
                }
            }
            val to = m.to
            if (m.alpha <= 0f || to == null) return@drawBehind
            val end = v.project(stage.pinGeo?.takeIf { stage.scene.pin?.iso == to.iso } ?: to.geo, w, h)
            val sec = packets()
            sec?.let { arrivalWave(it) }?.let { p -> drawCircle(K.Gold.copy(alpha = (1 - p) * (1 - p) * .55f * m.alpha), (3f + 15f * p).dp.toPx(), end, style = Stroke((1.5f - .9f * p).dp.toPx())) }
            if (you == null) return@drawBehind
            arc.set(you, end, MIN_LIFT.toPx(), top)
            route(arc, m.trace, m.alpha, you, end)
            if (sec != null) for (k in 0 until PACKETS) packetAt(k, sec)?.let { packet(arc, it, packetAlpha(it) * m.alpha) }
        },
    )
}

/** کمان تا [trace] از راه، با یک سر نورانی تا به سرور برسد */
private fun DrawScope.route(arc: ArcShape, trace: Float, alpha: Float, a: Offset, b: Offset) {
    val sw = 1.5.dp.toPx()
    val c = K.Gold
    val line = if (trace >= 1f) arc.path else arc.part.also { it.rewind(); arc.measure.getSegment(0f, arc.measure.length * trace, it, true) }
    fun beam(k: Float) = Brush.linearGradient(listOf(K.Gold2.copy(alpha = k * .35f), lerp(K.Gold2, c, .5f).copy(alpha = k * .75f), c.copy(alpha = k)), a, b)
    for ((m, k) in listOf(4.5f to .07f, 2.4f to .15f, 1f to .65f)) drawPath(line, beam(k * alpha), style = Stroke(sw * m, cap = StrokeCap.Round))
    val tip = alpha * ((1f - trace) / .12f).coerceIn(0f, 1f) * (trace / .06f).coerceIn(0f, 1f)
    if (tip > 0f) glowDot(arc.at(trace), sw * 5.5f, sw * 1.05f, tip)
}

/** یک بسته‌ی نور در جای [q] از کمان، با دنباله‌ی کوتاهی که از خود «شما» عقب‌تر نمی‌رود */
private fun DrawScope.packet(arc: ArcShape, q: Float, alpha: Float) {
    if (alpha <= 0f) return
    val sw = 1.5.dp.toPx()
    val n = 8
    for (i in 0 until n) {
        val f = q - PACKET_TAIL * (1f - i / n.toFloat())
        if (f < 0f) continue
        val k = (i + 1f) / n
        drawLine(lerp(K.Gold, Color.White, .55f * k).copy(alpha = .85f * k * alpha), arc.at(f), arc.at(f + PACKET_TAIL / n), sw * (.7f + 1.1f * k), StrokeCap.Round)
    }
    glowDot(arc.at(q), sw * 6f, sw * 1.15f, alpha)
}

/** بلندی دنباله‌ی هر بسته (سهم از کمان) */
private const val PACKET_TAIL = .14f

private fun DrawScope.glowDot(o: Offset, halo: Float, core: Float, alpha: Float) {
    drawCircle(Brush.radialGradient(listOf(K.Gold.copy(alpha = .55f * alpha), Color.Transparent), o, halo), halo, o)
    drawCircle(Color.White.copy(alpha = alpha), core, o)
}

// ------------------------------------------------------------------ لایه‌ی نشان‌ها: سنجاق سرور، سرورهای دیگر و «شما»

@Composable
private fun MarkLayer(stage: MapStage, cover: Float, tm: TextMeasurer, font: FontFamily, label: TextLayoutResult) {
    Spacer(
        Modifier.fillMaxSize().graphicsLayer { }.drawBehind {
            val w = size.width
            val h = size.height
            val v = stage.view
            val inset = 4.dp.toPx()
            val pole = POLE_ON.dp.toPx()
            val r = BADGE_ON.dp.toPx() / 2
            val server = stage.pinGeo?.let { v.project(it, w, h) }
            // سرورهای دیگر فقط یک نقطه‌ی کوچک کم‌رنگ‌اند، بی پرچم و میله؛ نزدیک لبه، زیر هشدار و زیر سنجاق سرور فعال محو می‌شوند
            val dot = DOT.dp.toPx()
            val before = stage.from.dots
            val now = stage.scene.dots
            for (p in if (before == now) now else (now + before).distinct()) {
                val g = v.project(p, w, h)
                val m = inset + dot
                val room = minOf(minOf(g.x, w - g.x), minOf(g.y - cover, h - g.y)) - m
                if (room <= 0f) continue
                if (server != null && abs(g.x - server.x) < r * 1.3f && g.y in server.y - pole - r * 2..server.y + r) continue
                val a = (room / 10.dp.toPx()).coerceIn(0f, 1f) * stage.seen(p in before, p in now)
                drawCircle(K.Gold.copy(alpha = .16f * a), dot * 2f, g)
                drawCircle(K.Gold.copy(alpha = .60f * a), dot, g)
            }
            // سرور که عوض شود سنجاق قبلی سر جای خودش محو و سنجاق تازه سر جای خودش پیدا می‌شود
            val name = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 10.5.dp.toSp(), color = K.Text)
            fun pin(p: MapPin?, geo: Geo?, a: Float) {
                if (p == null || geo == null || a <= 0f) return
                val foot = v.project(geo, w, h)
                val k = PIN_SMALL + (1f - PIN_SMALL) * a
                withTransform({ scale(k, k, pivot = foot) }) {
                    pinBase(foot, pole, a)
                    pinFace(foot.y - pole - r, foot.x, r, a) { flag(tm, p.iso, r, a) }
                    nameTag(tm, name, p.iso, foot.x, foot.y - pole - r * 2 - 5.dp.toPx(), cover + inset, inset, a)
                }
            }
            pin(stage.gone, stage.gone?.geo, stage.goneSeen)
            pin(stage.scene.pin, stage.pinGeo, stage.pinSeen)
            // شما: نقطه‌ی نورانی روی زمین و نوشته‌ی «شما» کنارش، دور از کمان و همیشه داخل قاب
            stage.you?.let { v.project(it, w, h) }?.let { o ->
                val a = stage.seen(stage.from.you != null, stage.scene.you != null)
                neonDot(K.UserCountry.copy(alpha = a), o, 2.6.dp.toPx())
                val at = o + stage.tag
                val x = at.x.coerceIn(inset, (w - label.size.width - inset).coerceAtLeast(inset))
                drawText(label, K.Sub, Offset(x, at.y.coerceAtMost(h - label.size.height - inset)), alpha = a)
            }
        },
    )
}

/** برچسب شیشه‌ای نام کشور سرور فعال، بالای پرچم و همیشه داخل قاب */
private fun DrawScope.nameTag(tm: TextMeasurer, style: TextStyle, iso: String?, x: Float, bottom: Float, minTop: Float, inset: Float, alpha: Float) {
    val name = countryName(iso) ?: iso ?: return
    if (alpha <= 0f) return
    val text = tm.measure(name, style)
    val tag = Size(text.size.width + 14.dp.toPx(), text.size.height + 5.dp.toPx())
    val cx = x.coerceIn(tag.width / 2 + inset, (size.width - tag.width / 2 - inset).coerceAtLeast(tag.width / 2 + inset))
    val at = Offset(cx - tag.width / 2, (bottom - tag.height).coerceAtLeast(minTop))
    val round = CornerRadius(tag.height / 2)
    drawRoundRect(Color.Black.copy(alpha = .62f * alpha), at, tag, round)
    drawRoundRect(K.Gold.copy(alpha = .55f * alpha), at, tag, round, style = Stroke(.8.dp.toPx()))
    drawText(text, topLeft = Offset(cx - text.size.width / 2f, at.y + (tag.height - text.size.height) / 2f), alpha = alpha)
}

/** پای سنجاق: نقطه‌ی زمینی درخشان درست روی مختصات با هاله‌ی نرم، و میله‌ی باریک فلزی که به رنگ تم می‌رسد */
private fun DrawScope.pinBase(ground: Offset, pole: Float, alpha: Float) {
    val c = K.Gold
    val halo = 10.dp.toPx()
    drawOval(Brush.radialGradient(listOf(c.copy(alpha = .45f * alpha), Color.Transparent), ground, halo), Offset(ground.x - halo, ground.y - halo * .45f), Size(halo * 2, halo * .9f))
    val top = Offset(ground.x, ground.y - pole)
    drawLine(Brush.verticalGradient(listOf(lerp(Color.White, c, .35f), c.copy(alpha = .9f)), startY = top.y, endY = ground.y), top, ground, 1.6.dp.toPx(), StrokeCap.Round, alpha = alpha)
    neonDot(c.copy(alpha = alpha), ground, 2.4.dp.toPx())
}

/** سر سنجاق: دایره‌ی تیره با لبه‌ی نازک سفید و رنگ تم، و پرچم داخلش */
private inline fun DrawScope.pinFace(y: Float, x: Float, r: Float, alpha: Float, crossinline flag: DrawScope.() -> Unit) {
    val o = Offset(x, y)
    drawCircle(Color.Black.copy(alpha = .5f * alpha), r * 1.12f, o + Offset(0f, r * .12f))
    drawCircle(lerp(K.BgMid, Color.White, .04f), r, o, alpha = alpha)
    clipPath(Path().apply { addOval(Rect(o, r)) }) { withTransform({ translate(o.x, o.y) }) { flag() } }
    drawCircle(Color.White.copy(alpha = .9f * alpha), r, o, style = Stroke(.9.dp.toPx()))
    drawCircle(K.Gold.copy(alpha = alpha), r + 1.6.dp.toPx(), o, style = Stroke(1.2.dp.toPx()))
}

private fun DrawScope.flag(tm: TextMeasurer, iso: String?, r: Float, alpha: Float) {
    if (alpha <= 0f) return
    val text = tm.measure(flagEmoji(iso) ?: return, TextStyle(fontSize = (r * 1.75f).toSp(), color = Color.White))
    drawText(text, topLeft = Offset(-text.size.width / 2f, -text.size.height / 2f), alpha = alpha)
}

private fun DrawScope.neonDot(c: Color, o: Offset, r: Float) {
    drawCircle(c.copy(alpha = .15f * c.alpha), r * 3.2f, o)
    drawCircle(c.copy(alpha = .35f * c.alpha), r * 1.9f, o)
    drawCircle(c, r, o)
    drawCircle(Color.White.copy(alpha = c.alpha), r * .45f, o)
}
