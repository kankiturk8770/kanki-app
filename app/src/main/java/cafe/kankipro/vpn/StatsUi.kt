package cafe.kankipro.vpn

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.delay

// ردیف زنده‌ی پایین صفحه‌ی خانه: پینگ و سرعت، و پیام کوتاه خانه در همان قاب

/**
 * قاب شیشه‌ای پایین خانه با سه خانه‌ی کاملاً یکسان: پینگ، دانلود و آپلود. هر خانه سه ردیف ثابت دارد: نشان و اسم، عدد با واحدش، و جای موج که همیشه هست؛ پس
 * عدد هیچ‌وقت به موج نمی‌خورد و وصل و قطع شدن چیزی را جابه‌جا نمی‌کند. هر سه موج از همان فریم وصل شدن با خط صاف کنار هم پیدا می‌شوند و با رسیدن داده موج
 * می‌گیرند. عددها در همان فریمی عوض می‌شوند که نوشته‌ی دکمه و وضعیت کارت سرور ([conn])؛ عدد هر ثانیه بی هیچ حرکتی سر جایش تازه می‌شود. پیام کوتاه
 * ([notice]) جای هر سه خانه را در همین قاب می‌گیرد و بعد پس می‌دهد.
 */
@Composable
internal fun StatsCard(now: LiveUi, conn: UiConnState, notice: String?) {
    val told by animateFloatAsState(if (notice != null) 1f else 0f, stateTween(), label = "notice")
    val waves = rememberWaves(now, conn.live)
    Swap(notice, Modifier.fillMaxWidth().height(if (LocalCompact.current) D.StatRowS else D.StatRow).softGlass(RoundedCornerShape(D.RL), told).guideTarget("stats"), label = "stats") { said ->
        if (said != null) Notice(said, Modifier.fillMaxSize().padding(horizontal = D.S4))
        else {
            FixedRowFont { StatCells(now, conn, waves, Modifier.fillMaxSize().padding(horizontal = D.S1)) }
        }
    }
}

/** تاریخچه‌ی سرعت یک اتصال: [SAMPLES] نقطه‌ی آخر، هر ثانیه یکی. از همان اول با خط پایه پر است، پس موجش هیچ‌وقت منتظر جمع شدن نمونه نمی‌ماند */
@Stable
private class Waves {
    val down = mutableStateOf(List(SAMPLES) { 0L })
    val up = mutableStateOf(List(SAMPLES) { 0L })

    fun add(to: MutableState<List<Long>>, rate: Long?) { if (rate != null) to.value = to.value.drop(1) + rate.coerceAtLeast(0) }
}

private const val SAMPLES = 17

/** هر اتصال موج‌های خودش را دارد؛ مال قبلی تا اتصال بعدی می‌ماند، چون با قطع شدن هنوز دارد محو می‌شود */
@Composable
private fun rememberWaves(now: LiveUi, on: Boolean): Waves {
    val held = remember { arrayOf(Waves()) }
    val waves = remember(on) { (if (on) Waves() else held[0]).also { held[0] = it } }
    val live by rememberUpdatedState(now)
    val shown = LocalShown.current
    LaunchedEffect(waves, on, shown) {
        while (on && shown) {
            waves.add(waves.down, live.rx())
            waves.add(waves.up, live.tx())
            delay(1000)
        }
    }
    return waves
}

@Composable
private fun StatCells(now: LiveUi, conn: UiConnState, waves: Waves, modifier: Modifier) {
    val on = conn.live
    val lit by animateFloatAsState(if (on) 1f else .66f, conn.lights(), label = "stats")
    val seen = animateFloatAsState(if (on) 1f else 0f, tween(WAVE_MS), label = "waves")
    val ping = if (on) now.ping() else null
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val cell = Modifier.weight(1f).graphicsLayer { alpha = lit }.padding(horizontal = 3.dp)
        val color by animateColorAsState(semanticPingColor(ping), stateTween(), label = "pingColor")
        StatCell("ping", "gauge", "پینگ", color, seen, cell, wave = { PingPulse(rememberLast(if (on) now.pingHist() else null).orEmpty(), ping, color, on, it) }) {
            TextFade(ping != null, label = "ping", align = Alignment.Center) { has ->
                val last = if (has) rememberLast(ping) else null
                if (last != null) Reading("$last", "ms", animateColorAsState(semanticPingColor(last), stateTween(), label = "pingInk").value)
                else Reading("---", "ms", K.Sub, if (on) Modifier.testTag("ping_wait").glint() else Modifier)
            }
        }
        StatDivider()
        StatCell("down", "down", "دانلود", K.Gold, seen, cell, wave = { Sparkline(waves.down.value, it) }) { Speed(if (on) now.rx() else null) }
        StatDivider()
        StatCell("up", "up", "آپلود", K.Gold, seen, cell, wave = { Sparkline(waves.up.value, it) }) { Speed(if (on) now.tx() else null) }
    }
}

/** کارت سرور و قاب این سه ردیف بلندی ثابت دارند: با فونت بزرگ‌تر گوشی هم نوشته‌ها فقط تا این اندازه بزرگ می‌شوند، تا هیچ ردیفی از قاب بیرون نزند */
private const val FIXED_ROW_FONT = 1.15f

@Composable
internal fun FixedRowFont(content: @Composable () -> Unit) {
    val here = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(here.density, here.fontScale.coerceAtMost(FIXED_ROW_FONT)), content = content)
}

/** پیدا و محو شدن هر سه موج با هم */
private const val WAVE_MS = 200

/** جای ثابت موج زیر هر عدد */
private val WAVE_W = 52.dp
private val WAVE_H = 11.dp

/** یک خانه‌ی [StatsCard]: نشان و اسم، عدد، و موجش در جای خودش زیر عدد. [seen]: پیدا بودن موج؛ بی اتصال فقط یک خط پایه‌ی خیلی محو همان‌جاست */
@Composable
private fun StatCell(tag: String, icon: String, label: String, tint: Color, seen: State<Float>, modifier: Modifier, wave: @Composable (Modifier) -> Unit, value: @Composable () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(15.dp).background(tint.copy(alpha = .12f), CircleShape).border(1.dp, tint.copy(alpha = .8f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { MiniIcon(icon, tint, 9.dp) }
            Spacer(Modifier.width(D.S1))
            T(label, size = 11.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 1)
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.testTag("stat_$tag"), contentAlignment = Alignment.Center) { value() }
            Box(
                Modifier.testTag("wave_$tag").size(WAVE_W, WAVE_H).clipToBounds()
                    .drawBehind { drawLine(K.Sub.copy(alpha = .22f * (1f - seen.value)), Offset(0f, floor()), Offset(size.width, floor()), 1.2.dp.toPx(), StrokeCap.Round) },
            ) { wave(Modifier.fillMaxSize().graphicsLayer { alpha = seen.value }) }
        }
    }
}

/** خط پایه‌ی هر سه موج، یک اندازه بالاتر از ته جایشان */
private fun DrawScope.floor() = size.height - 2.dp.toPx()

@Composable
private fun Speed(bytesPerSec: Long?) = TextFade(bytesPerSec != null, label = "rate", align = Alignment.Center) { live ->
    val (v, unit) = (if (live) rememberLast(bytesPerSec) else null)?.let { rateParts(it) } ?: ("--" to "KB/s")
    Reading(v, unit, if (live) K.Text else K.Sub)
}

/** پیام کوتاه خانه در جای پینگ و سرعت */
@Composable
private fun Notice(text: String, modifier: Modifier) {
    Row(modifier.testTag("notice"), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Dot(K.Gold, 7.dp)
        Spacer(Modifier.width(D.S2))
        T(text, size = 12.5.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
    }
}

/**
 * عدد زنده با واحدش، یک نوشته‌ی یک‌تکه («86 ms»، «3.2 KB/s») که با هم می‌آید و با هم می‌رود؛ بی‌عدد هم خط تیره دارد («--- ms»)، پس واحد هیچ‌وقت تنها
 * نیست. رقم‌ها هم‌عرض‌اند ([NumT]).
 */
@Composable
private fun Reading(value: String, unit: String, color: Color, modifier: Modifier = Modifier) = Text(
    buildAnnotatedString {
        append(value)
        withStyle(SpanStyle(color = K.Sub.copy(alpha = K.Sub.alpha * color.alpha), fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 9.5.sp)) { append(" $unit") }
    },
    modifier, maxLines = 1, softWrap = false,
    style = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = color, fontFeatureSettings = "tnum", textDirection = TextDirection.Ltr),
)

/** «هنوز در راه است»: برقی آرام از روی خود نوشته رد می‌شود */
@Composable
private fun Modifier.glint(): Modifier {
    val clock = motionTime()
    return graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        drawRect(glintBrush(clock.value, Color.Transparent, K.Text), blendMode = BlendMode.SrcAtop)
    }
}

/**
 * نوار نئونی باریک (۶dp): شیار تو رفته، پرشده با گرادیان رنگ تم و یک نقطه‌ی نورانی سرِ آن.
 * fraction: سهم پر (۰ تا ۱)، از سمت شروع صفحه. warn: رنگ هشدار (حجم رو به پایان).
 */
@Composable
fun NeonBar(fraction: Float, modifier: Modifier = Modifier, warn: Boolean = false, color: Color = K.Gold) {
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(600), label = "neon")
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val c = if (warn) K.Warn else color
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val h = size.height
        val w = size.width
        val cr = CornerRadius(h / 2)
        drawRoundRect(Color.Black.copy(alpha = .45f), Offset.Zero, size, cr)
        drawRoundRect(c.copy(alpha = .12f), Offset.Zero, size, cr)
        val fw = (w * f).coerceAtLeast(h)
        val x0 = if (rtl) w - fw else 0f
        val tip = if (rtl) x0 + h / 2 else fw - h / 2
        val stops = listOf(if (warn) lerp(c, Color.Black, .45f) else lerp(K.Gold2, Color.Black, .2f), c, lerp(c, Color.White, .4f))
        drawRoundRect(c.copy(alpha = .28f), Offset(x0, -h * .35f), Size(fw, h * 1.7f), CornerRadius(h))
        drawRoundRect(
            Brush.horizontalGradient(if (rtl) stops.reversed() else stops, startX = x0, endX = x0 + fw),
            Offset(x0, h * .12f), Size(fw, h * .76f), cr,
        )
        drawCircle(c.copy(alpha = .5f), h * 1.1f, Offset(tip, h / 2))
        drawCircle(Color.White, h * .62f, Offset(tip, h / 2))
    }
}

/** خط مویی تم بین سه خانه؛ دو سرش در شیشه محو می‌شود */
@Composable
private fun StatDivider() =
    Box(Modifier.width(1.dp).height(36.dp).background(Brush.verticalGradient(listOf(Color.Transparent, lerp(K.Rim, K.Gold, .5f).copy(alpha = .24f), Color.Transparent))))

/**
 * سرعت لحظه‌ای با واحد مناسب، مثل شمارنده‌ی سرعت گوشی: زیر ۱ مگابایت بر ثانیه به کیلوبایت (۸۵۰ KB/s)، بالاتر به
 * مگابایت (۲.۴ MB/s)؛ پس دانلود کم «0.0» نشان داده نمی‌شود
 */
fun rateParts(bytesPerSec: Long): Pair<String, String> {
    val b = bytesPerSec.coerceAtLeast(0)
    return when {
        // از همان‌جا که به «1000 KB/s» گرد می‌شد: هیچ عددی بیشتر از سه رقم ندارد
        b >= 999_500 -> String.format(java.util.Locale.US, if (b >= 100_000_000) "%.0f" else "%.1f", b / 1_000_000.0) to "MB/s"
        b >= 10_000 -> String.format(java.util.Locale.US, "%.0f", b / 1_000.0) to "KB/s"
        else -> String.format(java.util.Locale.US, "%.1f", b / 1_000.0) to "KB/s"
    }
}

/**
 * موج سرعت زیر عدد: خط گرادیان از رنگ دوم تم به رنگ اصلی، سایه‌ی نرم زیرش و نقطه‌ی روشن سر خط. هر نمونه‌ی تازه خط را نرم به چپ می‌سُراند و از سمت راست
 * می‌آید، بلندی هم با همان حرکت به اندازه‌ی تازه می‌رسد؛ هیچ‌وقت یک‌باره نمی‌پرد.
 */
@Composable
private fun Sparkline(values: List<Long>, modifier: Modifier) {
    val peak = values.max().coerceAtLeast(1L).toFloat()
    val was = remember { floatArrayOf(peak, peak) }
    val step = remember { Animatable(1f) }
    val top = remember(values) { was[0] = was[0] + (was[1] - was[0]) * step.value; was[1] = peak; Pair(was[0], peak) }
    // همان فریمی که نمونه رسیده هنوز شکل قبلی کشیده می‌شود
    var drawn by remember { mutableStateOf(values) }
    LaunchedEffect(values) {
        if (values === drawn) return@LaunchedEffect
        step.snapTo(0f)
        drawn = values
        step.animateTo(1f, tween(SLIDE_MS))
    }
    Canvas(modifier) {
        val s = if (values === drawn) step.value else 0f
        val room = 3.dp.toPx()
        val w = size.width - room
        val hi = top.first + (top.second - top.first) * s
        val gap = w / (values.size - 2)
        val pts = values.mapIndexed { i, v -> Offset(gap * (i - s), floor() - (v / hi).coerceAtMost(1f) * (floor() - room)) }
        val at = pts[pts.size - 2].y + (pts.last().y - pts[pts.size - 2].y) * s
        val line = Path().apply { pts.dropLast(1).forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }; lineTo(w, at) }
        val area = Path().apply { addPath(line); lineTo(w, size.height); lineTo(0f, size.height); close() }
        drawPath(area, Brush.verticalGradient(listOf(K.Gold.copy(alpha = .22f), Color.Transparent)))
        drawPath(line, Brush.horizontalGradient(listOf(K.Gold2.copy(alpha = .7f), K.Gold)), style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(K.Gold.copy(alpha = .4f), room * .9f, Offset(w, at))
        drawCircle(Color.White, 1.3.dp.toPx(), Offset(w, at))
    }
}

/** رسیدن موج به شکل تازه‌اش */
private const val SLIDE_MS = 450

/** شکل یک ضربان نوار قلب (u = ۰..۱ از دوره، خروجی نسبت به خط پایه): برآمدگی کوچک، جهش بلند، فرورفتگی، موج آرام */
private val ecgBeat: List<Pair<Float, Float>> = buildList {
    for (i in 0..4) add(i * .025f to .12f * sin(i / 4f * PI).toFloat())
    add(.13f to -.12f); add(.16f to 1f); add(.20f to -.35f); add(.24f to 0f); add(.30f to 0f)
    for (i in 1..7) add(.30f + i * .02f to .22f * sin(i / 7f * PI).toFloat())
    add(1f to 0f)
}

/**
 * ضربان زنده‌ی پینگ زیر عددش: نوار قلبی که از راست می‌آید و به چپ می‌رود، با ریتم پینگ (پینگ کم آرام، پینگ بالا تند) و به رنگ کیفیت همان پینگ
 * ([col]). خط پایه‌اش همان پینگ‌های اخیر است و با هر نمونه‌ی تازه سر نمودار یک لحظه روشن‌تر می‌شود. وصل ولی هنوز بی‌عدد ([ping] null): خط صاف، مثل دو موج
 * دیگر، که با رسیدن اولین عدد نرم ضربان می‌گیرد.
 */
@Composable
private fun PingPulse(values: List<Long>, ping: Long?, col: Color, on: Boolean, modifier: Modifier) {
    val live = on && ping != null
    val tall by animateFloatAsState(if (live) 1f else 0f, tween(400), label = "beat")
    val period by rememberUpdatedState(beatPeriod(ping))
    var beat by remember { mutableFloatStateOf(0f) }
    var time by remember { mutableFloatStateOf(0f) }
    var shotAt by remember { mutableFloatStateOf(-9f) }
    // خط پایه با هر نمونه‌ی تازه نرم به شکل تازه می‌رود
    var from by remember { mutableStateOf(values) }
    var to by remember { mutableStateOf(values) }
    val morph = remember { Animatable(1f) }
    LaunchedEffect(values) {
        if (values == to) return@LaunchedEffect
        from = to; to = values
        shotAt = time
        morph.snapTo(0f)
        morph.animateTo(1f, tween(700))
    }
    val shown = LocalShown.current
    LaunchedEffect(live, shown) {
        if (!live || !shown) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                // فقط سر فاصله‌ی Motion.frameNs جلو می‌رود (گوشی ضعیف ۳۰ فریم، بقیه ۶۰)
                if (last != 0L && now - last < Motion.frameNs) return@withFrameNanos
                if (last != 0L) {
                    val dt = ((now - last) / 1e9f).coerceAtMost(.1f)
                    time += dt
                    beat += dt / period
                }
                last = now
            }
        }
    }
    Canvas(modifier) {
        val room = 3.dp.toPx()
        val w = size.width - room
        val h = size.height
        // خط پایه از پینگ‌های اخیر (کم‌دامنه تا ضربان خوانا بماند)
        fun base(vs: List<Long>, f: Float): Float {
            if (vs.size < 2) return 0f
            val lo = vs.min().toFloat()
            val span = (vs.max() - lo).coerceAtLeast(10f)
            val pos = f * (vs.size - 1)
            val i = pos.toInt().coerceAtMost(vs.size - 2)
            val v = vs[i] + (vs[i + 1] - vs[i]) * (pos - i)
            return ((v - lo) / span) * h * .16f
        }
        val m = morph.value
        // بلندترین جهش با خط پایه‌اش هم داخل جای موج می‌ماند
        fun yAt(x: Float, v: Float): Float {
            val f = (x / w).coerceIn(0f, 1f)
            return floor() - tall * (h * .12f + base(from, f) * (1f - m) + base(to, f) * m + h * .42f * v)
        }
        // فاز در هر x: دو ضربان در پهنای نمودار؛ لبه‌ی راست «الان» است
        val beats = 2f
        val p0 = beat
        val path = Path()
        var first = true
        var k = kotlin.math.floor(p0).toInt()
        while (k <= p0 + beats + 1) {
            for ((u, v) in ecgBeat) {
                val x = ((k + u - p0) / beats * w).coerceIn(0f, w)
                val y = yAt(x, if (x == 0f || x == w) ecgAt((p0 + x / w * beats) % 1f) else v)
                if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
            }
            k++
        }
        drawPath(path, Brush.horizontalGradient(listOf(col.copy(alpha = .25f), col), 0f, w), style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // سرِ نمودار (لبه‌ی راست، الان)؛ با هر نمونه‌ی تازه‌ی پینگ یک لحظه روشن‌تر
        val head = Offset(w, yAt(w, ecgAt((p0 + beats) % 1f)))
        val shot = (1f - (time - shotAt) / .7f).coerceIn(0f, 1f)
        drawCircle(col.copy(alpha = .4f + .5f * shot), room * .9f, head)
        drawCircle(Color.White, 1.3.dp.toPx(), head)
    }
}

/** مقدار نوار قلب در فاز u (بین نقطه‌های ecgBeat خطی) */
private fun ecgAt(u: Float): Float {
    for (i in 1 until ecgBeat.size) {
        val (u1, v1) = ecgBeat[i]
        if (u <= u1) {
            val (u0, v0) = ecgBeat[i - 1]
            return v0 + (v1 - v0) * ((u - u0) / (u1 - u0).coerceAtLeast(1e-4f))
        }
    }
    return 0f
}
