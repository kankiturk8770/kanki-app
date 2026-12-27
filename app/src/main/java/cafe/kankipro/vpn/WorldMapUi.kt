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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

// رسم نقشه در سه لایه‌ی جدا، تا انیمیشن هیچ‌وقت مرز کشورها را دوباره نکشد: خشکی‌ها (عکس آماده، MapLand.kt)، مسیر و موج‌ها (هر فریم)، سنجاق و نام‌ها.
// قاب، دوربین و جای هر چیز را MapCamera.kt حساب می‌کند.

/** شعاع نقطه‌ی سرورهای دیگر (dp) */
private const val DOT = 1.7f

/** مسیر اتصال: کمی بعد از راه افتادن دوربین کشیده یا روشن می‌شود (بسته‌های نور و موج‌های رادار فقط بعد از آن راه می‌افتند)، و با قطع محو می‌شود */
private const val TRACE_AT_MS = 50
private const val TRACE_MS = 400
private const val ROUTE_OUT_MS = 250

/** سنجاقی که می‌رود یا می‌آید، سر جای خودش تا این اندازه کوچک است */
private const val PIN_SMALL = .84f

/** مدار نور دور پرچم سرور نزدیک (dp)، و سرعت نقطه‌ی روی آن (دور بر ثانیه) */
private const val ORBIT = 21f
private const val ORBIT_TURN = .28f

/**
 * نقشه‌ی جهان (فقط نمایش، لمس نمی‌شود)، برای کاربر و سرور هر جای دنیا که باشند. زمینه‌اش کاملاً شفاف است. قطع: زوم منطقه‌ای روی خود کاربر؛ در حال اتصال:
 * دوربین نرم می‌رود جایی که هر دو سر پیدا باشند، با خط‌چین محو؛ وصل: کمانی که از پای شما تا پای میله‌ی سرور کشیده می‌شود و بعد نورهایی که رویش به
 * سرور می‌روند. سرور هم‌شهر یا خیلی نزدیک هیچ خطی ندارد: دوربین روی همان می‌رود، «شما» محو می‌شود و موج‌های رادار از خود پرچم باز می‌شوند.
 * [topInset]: نوار بالای نقشه که زیر یک هشدار است، و [corner]: گوشه‌ی شروع خط که چیپ موقعیت گرفته؛ هیچ نشانی زیر این دو نمی‌افتد.
 */
@Composable
fun WorldMap(
    countries: List<Country>?, pins: List<MapPin>, user: Geo?, userIso: String?, route: RouteMode, modifier: Modifier = Modifier,
    topInset: Dp = 0.dp, corner: DpSize = DpSize.Zero,
) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val size = IntSize(constraints.maxWidth, constraints.maxHeight)
        if (size.width < 2 || size.height < 2) return@BoxWithConstraints
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val frame = remember(size, density, topInset, corner, rtl) {
            val chip = with(density) { Size(corner.width.toPx(), corner.height.toPx()) }
            MapFrame(size, density, with(density) { topInset.toPx() }.coerceIn(0f, size.height * .5f), Rect(Offset(if (rtl) size.width - chip.width else 0f, 0f), chip))
        }
        val tm = rememberTextMeasurer(cacheSize = 24)
        val font = if (LangState.en) Poppins else Vazir
        // اندازه‌ی متن‌های نقشه با dp است، نه فونت گوشی؛ نقشه یک تصویر است
        val label = remember(tm, font, density, LangState.en) { tm.measure(tr("شما"), TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = with(density) { 10.dp.toSp() })) }
        val pill = with(density) { tagSize(label) }
        // نقطه‌ی برچسب کشورها با خود نقشه خوانده می‌شود: کاربری که فقط کشورش معلوم است، تا آن موقع جایی ندارد
        val next = remember(frame, pins, user, userIso, route, pill, countries) {
            mapScene(frame, pins, user, userIso, route, IntSize(pill.width.roundToInt(), pill.height.roundToInt()))
        }
        val stage = remember { MapStage(next, size) }
        val settled = LocalSettled.current
        LaunchedEffect(next.shot, size) { stage.move(next.shot, size, settled()) }
        LaunchedEffect(next.marks) { stage.show(next.marks) }

        // نقشه‌ای که هنوز خوانده نشده: خشکی‌ها، سنجاق‌ها و «شما» یک‌جا و با هم پیدا می‌شوند، نه سنجاق‌ها تنها روی سیاهی
        val shown by animateFloatAsState(if (countries != null) 1f else 0f, tween(400, easing = LinearOutSlowInEasing), label = "map")
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
            LandLayer(countries, stage, userIso)
            RouteLayer(stage, route, next, frame.cover)
            MarkLayer(stage, frame.cover, tm, font, label)
        }
    }
}

// ------------------------------------------------------------------ لایه‌ی زنده: مسیر اتصال، بسته‌های نور و موج‌ها

/**
 * مسیر اتصال به سرور [to]: کمان، یا وقتی سرور نزدیک است ([local]) رادار دور خود آن. [trace] چقدرش کشیده یا باز شده، [alpha] پیدا بودنش؛ تا پایان محو
 * شدن همان مسیر می‌ماند. [gen] نسل مسیر است: هر شروع و هر پایان نسل تازه‌ای است، و بسته‌های نور و موج‌ها فقط با ساعت نسلی راه می‌روند که مسیرش همین
 * حالا کامل شده ([whole])، از ثانیه‌ی صفر.
 */
@Stable
internal class RouteMotion {
    var trace by mutableFloatStateOf(0f)
        private set
    var alpha by mutableFloatStateOf(0f)
        private set
    var to by mutableStateOf<MapPin?>(null)
        private set
    var local by mutableStateOf(false)
        private set
    var gen by mutableIntStateOf(0)
        private set
    private var drawn by mutableIntStateOf(-1)

    val whole: Boolean get() = drawn == gen

    /** جای دقیق‌تر همان سرور (کشورش همان است): مسیر با سنجاق می‌رود، از نو کشیده نمی‌شود */
    fun follow(pin: MapPin?) { if (pin != null && pin.iso == to?.iso) to = pin }

    suspend fun draw(pin: MapPin, near: Boolean) {
        gen++
        trace = 0f
        to = pin
        local = near
        alpha = 1f
        animate(0f, 1f, animationSpec = tween(TRACE_MS, TRACE_AT_MS, FastOutSlowInEasing)) { v, _ -> trace = v }
        drawn = gen
    }

    suspend fun hide() {
        if (alpha <= 0f) return
        // نورهایش هم با خود مسیر محو می‌شوند، و با رفتنش نسل تمام است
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

/**
 * مسیر اتصال به [server] تا [live] است. فقط اتصال تازه، کشور دیگر، یا خطی که جایش را به رادار می‌دهد ([local]) آن را از نو می‌کشد، نه جای دقیق‌تر خروجی که
 * کمی بعد از وصل شدن می‌رسد.
 */
@Composable
internal fun rememberRoute(live: Boolean, server: MapPin?, local: Boolean = false): RouteMotion {
    val m = remember { RouteMotion() }
    LaunchedEffect(live, server?.iso, local) {
        m.hide()
        if (live && server != null) m.draw(server, local)
    }
    LaunchedEffect(server) { m.follow(server) }
    return m
}

/**
 * ثانیه‌های گذشته از کامل شدن همین نسل مسیر (null: هنوز کامل نیست). هر نسل ساعت خودش را دارد که از صفر راه می‌افتد: اولین نور همیشه از «شما»
 * بیرون می‌آید، هیچ‌وقت از وسط راه. [whole] موقع کشیدن هم پرسیده می‌شود، تا نور نسل قبلی حتی یک فریم روی مسیر تازه نماند.
 */
@Composable
internal fun RouteMotion.seconds(): () -> Float? {
    val clock = if (whole) key(gen) { motionTime() } else null
    return { clock?.value?.takeIf { whole } }
}

@Composable
private fun RouteLayer(stage: MapStage, route: RouteMode, next: MapScene, cover: Float) {
    val local = next.shot.focus == MapFocus.LOCAL
    val m = rememberRoute(route == RouteMode.LIVE && next.shot.focus != MapFocus.USER, next.marks.pin, local)
    // خط‌چین محو فقط وقتی واقعاً در حال وصل شدن است؛ قطع هیچ خطی نیست که اتصال به نظر بیاید
    val pend by animateFloatAsState(if (route == RouteMode.PENDING) 1f else 0f, tween(if (route == RouteMode.PENDING) 350 else ROUTE_OUT_MS), label = "pend")
    val clock = motionTime()
    val packets = m.seconds()
    val arc = remember { ArcShape() }
    val dashes = remember { listOf(ArcShape(), ArcShape()) }
    Spacer(
        // وسط حرکت دوربین سر دور مسیر از قاب بیرون می‌رود: از لبه‌های نقشه بیرون نمی‌زند
        Modifier.fillMaxSize().clipToBounds().graphicsLayer { }.drawBehind {
            val w = size.width
            val h = size.height
            val v = stage.view
            val top = arcTop(h, cover)
            val seen = stage.youSeen
            val you = stage.you?.takeIf { seen > 0f }?.let { v.project(it, w, h) }
            if (you != null) {
                val ring = 4.dp.toPx()
                val room = YOU_WAVE.dp.toPx() - ring
                for (k in 0 until 2) {
                    val p = (clock.value / 2f + k * .5f) % 1f
                    drawCircle(K.UserCountry.copy(alpha = (1 - p) * .6f * seen), ring + room * p, you, style = Stroke(1.dp.toPx()))
                }
            }
            if (pend > .01f) {
                val sw = 1.3.dp.toPx()
                val dash = PathEffect.dashPathEffect(floatArrayOf(sw * 2.4f, sw * 3.6f), -(clock.value / 1.8f % 1f) * sw * 6f)
                // سرور که وسط اتصال پیدا یا عوض شود، خط‌چین قبلی با سنجاقش محو و خط‌چین تازه با سنجاق تازه پیدا می‌شود
                for ((shape, geo, a) in listOf(Triple(dashes[0], stage.pinGeo, stage.pinSeen), Triple(dashes[1], stage.gone?.geo, stage.goneSeen))) {
                    if (geo == null || a <= .01f) continue
                    val end = v.project(geo, w, h)
                    val c = K.Gold.copy(alpha = .38f * pend * a)
                    if (you != null) {
                        shape.set(you, end, MIN_LIFT.toPx(), top)
                        drawPath(shape.path, c.copy(alpha = c.alpha * seen), style = Stroke(sw, cap = StrokeCap.Round, pathEffect = dash))
                    }
                    if (stage.landed > 0f) drawCircle(c.copy(alpha = c.alpha * stage.landed * 1.6f), ORBIT.dp.toPx(), end, style = Stroke(sw, cap = StrokeCap.Round, pathEffect = dash))
                }
            }
            val to = m.to
            if (m.alpha <= 0f || to == null) return@drawBehind
            val end = v.project(stage.pinGeo?.takeIf { stage.marks.pin?.iso == to.iso } ?: to.geo, w, h)
            val sec = packets()
            if (m.local) { radar(end, m.trace, sec, m.alpha); return@drawBehind }
            sec?.let { arrivalWave(it) }?.let { p -> drawCircle(K.Gold.copy(alpha = (1 - p) * (1 - p) * .55f * m.alpha), (3f + 15f * p).dp.toPx(), end, style = Stroke((1.5f - .9f * p).dp.toPx())) }
            if (you == null) return@drawBehind
            arc.set(you, end, MIN_LIFT.toPx(), top)
            route(arc, m.trace, m.alpha * seen, you, end)
            if (sec != null) for (k in 0 until PACKETS) packetAt(k, sec)?.let { packet(arc, it, packetAlpha(it) * m.alpha * seen) }
        },
    )
}

/**
 * رادار اتصال نزدیک، دقیقاً هم‌مرکز با پرچم سرور ([o]): هاله‌ی گرد، مداری که با [trace] باز می‌شود و نقطه‌ی نوری که رویش می‌گردد، و [sec] ثانیه پس از باز
 * شدنش حلقه‌هایی که یکی پس از دیگری از لبه‌ی پرچم تا [RADAR] باز و محو می‌شوند. همه‌ی اندازه‌ها از قاب کوچک‌ترند.
 */
private fun DrawScope.radar(o: Offset, trace: Float, sec: Float?, alpha: Float) {
    val badge = (BADGE_ON / 2 + 2f).dp.toPx()
    val far = RADAR.dp.toPx()
    val c = K.Gold
    drawCircle(Brush.radialGradient(0f to c.copy(alpha = .34f), .45f to c.copy(alpha = .12f), 1f to Color.Transparent, center = o, radius = far), far * trace.coerceAtLeast(.01f), o, alpha = alpha * trace)
    val orbit = badge + (ORBIT.dp.toPx() - badge) * trace
    val line = 1.dp.toPx()
    drawCircle(c.copy(alpha = .16f * trace * alpha), orbit, o, style = Stroke(line * 4f))
    drawCircle(Brush.sweepGradient(listOf(c, K.Gold2, c), o), orbit, o, alpha = .75f * trace * alpha, style = Stroke(line * 1.2f))
    if (sec == null) return
    for (k in 0 until PACKETS) packetAt(k, sec)?.let { p ->
        drawCircle(c.copy(alpha = (1f - p) * (1f - p) * .60f * alpha), orbit + (far - orbit) * p, o, style = Stroke(line * (1.8f - p)))
    }
    val a = 2f * PI.toFloat() * (sec * ORBIT_TURN)
    val on = (sec / .25f).coerceAtMost(1f) * alpha
    glowDot(o + Offset(sin(a), -cos(a)) * orbit, line * 7f, line * 1.7f, on)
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
            val inset = MAP_INSET.dp.toPx()
            // سرور نزدیک: پرچم از بالای میله روی خود زمین می‌نشیند و مرکز رادار می‌شود
            val pole = POLE_ON.dp.toPx() * (1f - stage.landed)
            val r = BADGE_ON.dp.toPx() / 2
            val pinAt = stage.pinGeo?.let { v.project(it, w, h) }
            val pinSeen = if (pinAt == null) 0f else stage.pinSeen * inside(pinAt - Offset(0f, pole + r), r)
            // سرورهای دیگر فقط یک نقطه‌ی کوچک کم‌رنگ‌اند، بی پرچم و میله؛ نزدیک لبه، زیر هشدار و زیر سنجاق سرور فعال محو می‌شوند
            val dot = DOT.dp.toPx()
            for (p in stage.dots) {
                val g = v.project(p, w, h)
                val room = minOf(minOf(g.x, w - g.x), minOf(g.y - cover, h - g.y)) - inset - dot
                if (room <= 0f) continue
                val under = if (pinAt != null && abs(g.x - pinAt.x) < r * 1.3f && g.y in pinAt.y - pole - r * 2..pinAt.y + r) 1f - pinSeen else 1f
                val a = (room / 10.dp.toPx()).coerceIn(0f, 1f) * stage.dotSeen(p) * under
                drawCircle(K.Gold.copy(alpha = .16f * a), dot * 2f, g)
                drawCircle(K.Gold.copy(alpha = .60f * a), dot, g)
            }
            // سرور که عوض شود سنجاق قبلی سر جای خودش محو و سنجاق تازه سر جای خودش پیدا می‌شود
            val name = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 10.5.dp.toSp(), color = K.Text)
            fun pin(iso: String?, foot: Offset, a: Float) {
                if (a <= 0f) return
                val k = PIN_SMALL + (1f - PIN_SMALL) * a
                withTransform({ scale(k, k, pivot = foot) }) {
                    pinBase(foot, pole, a * (1f - stage.landed))
                    pinFace(foot.y - pole - r * (1f - stage.landed), foot.x, r, a) { flag(tm, iso, r, a) }
                    nameTag(tm, name, iso, foot.x, foot.y - pole - r * (2f - stage.landed) - 5.dp.toPx(), cover + inset, inset, a)
                }
            }
            stage.gone?.let { g -> v.project(g.geo, w, h).let { pin(g.iso, it, stage.goneSeen * inside(it - Offset(0f, pole + r), r)) } }
            pinAt?.let { pin(stage.marks.pin?.iso, it, pinSeen) }
            // شما: نقطه‌ی نورانی روی زمین و برچسب شیشه‌ای «شما» کنارش، دور از کمان و همیشه داخل قاب
            stage.you?.let { v.project(it, w, h) }?.let { o ->
                val a = stage.youSeen
                if (a <= 0f) return@let
                neonDot(K.UserCountry.copy(alpha = a), o, 2.6.dp.toPx())
                val tag = tagSize(label)
                val at = o + stage.tag
                glassTag(label, Offset(at.x.coerceIn(inset, (w - tag.width - inset).coerceAtLeast(inset)), at.y.coerceAtMost(h - tag.height - inset)), a)
            }
        },
    )
}

/** سنجاقی که با حرکت دوربین از لبه‌ی نقشه بیرون می‌رود با رسیدن به لبه محو می‌شود، نه بریده */
private fun DrawScope.inside(o: Offset, r: Float): Float =
    ((minOf(minOf(o.x, size.width - o.x), minOf(o.y, size.height - o.y))) / r).coerceIn(0f, 1f)

/** برچسب شیشه‌ای نام کشور سرور فعال، بالای پرچم و همیشه داخل قاب. نقشه‌ی کوتاه که بالای پرچم جا ندارد: بی برچسب، نه روی خود پرچم (چیپ گوشه همان کشور را می‌گوید) */
private fun DrawScope.nameTag(tm: TextMeasurer, style: TextStyle, iso: String?, x: Float, bottom: Float, minTop: Float, inset: Float, alpha: Float) {
    val text = tm.measure(countryName(iso) ?: iso ?: return, style)
    val tag = tagSize(text)
    val left = (x - tag.width / 2).coerceIn(inset, (size.width - tag.width - inset).coerceAtLeast(inset))
    val top = bottom - tag.height
    val room = (1f - (minTop - top) / 4.dp.toPx()).coerceIn(0f, 1f)
    if (room > 0f) glassTag(text, Offset(left, top.coerceAtLeast(minTop)), alpha * room)
}

/** اندازه‌ی برچسب شیشه‌ای دور یک نوشته */
private fun Density.tagSize(text: TextLayoutResult): Size = Size(text.size.width + 14.dp.toPx(), text.size.height + 5.dp.toPx())

/** برچسب‌های روی نقشه، همه یک شکل («شما» و نام کشورها): قرص شیشه‌ای تیره با ته‌رنگ و لبه‌ی نازک تم */
private fun DrawScope.glassTag(text: TextLayoutResult, at: Offset, alpha: Float) {
    val tag = tagSize(text)
    val round = CornerRadius(tag.height / 2)
    drawRoundRect(lerp(Color.Black, K.Gold, .10f).copy(alpha = .72f * alpha), at, tag, round)
    drawRoundRect(K.Gold.copy(alpha = .50f * alpha), at, tag, round, style = Stroke(.8.dp.toPx()))
    drawText(text, K.Text, at + Offset((tag.width - text.size.width) / 2f, (tag.height - text.size.height) / 2f), alpha = alpha)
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
