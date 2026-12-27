package cafe.kankipro.vpn

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ردیف زنده‌ی پایین صفحه‌ی خانه: پینگ و سرعت

/**
 * سه خانه‌ی کم‌ارتفاع پینگ (با ضربان زنده)، دانلود و آپلود. تا وصل نیست کم‌رنگ است و هیچ عدد یا نموداری ندارد؛ سرعت هم تا اولین سنجش واقعی «--»
 * است، نه صفر. عددها و نمودارها با همان [Swap] و در همان فریمی عوض می‌شوند که نوشته‌ی دکمه و وضعیت کارت سرور ([conn])، و تا محو شوند آخرین مقدارشان
 * را نگه می‌دارند.
 */
@Composable
internal fun StatsCard(now: LiveUi, conn: UiConnState) {
    val on = conn.live
    val lit by animateFloatAsState(if (on) 1f else .66f, conn.lights(), label = "stats")
    // ۱.۳۴: تاریخچه‌ی کوتاه سرعت دانلود و آپلود (هر ثانیه یک نقطه، ۲۴ نقطه‌ی آخر) برای نمودار کوچک زنده
    val rxHist = remember { mutableStateListOf<Long>() }
    val txHist = remember { mutableStateListOf<Long>() }
    val live by rememberUpdatedState(now)
    val shown = LocalShown.current
    // هر اتصال تاریخچه‌ی خودش را دارد؛ مال قبلی تا اتصال بعدی می‌ماند، چون با قطع شدن هنوز دارد محو می‌شود
    LaunchedEffect(on) { if (on) { rxHist.clear(); txHist.clear() } }
    LaunchedEffect(on, shown) {
        while (on && shown) {
            live.rx()?.let { rxHist.add(it.coerceAtLeast(0)) }
            live.tx()?.let { txHist.add(it.coerceAtLeast(0)) }
            if (rxHist.size > 24) rxHist.removeAt(0)
            if (txHist.size > 24) txHist.removeAt(0)
            kotlinx.coroutines.delay(1000)
        }
    }
    Row(
        Modifier.fillMaxWidth().height(if (LocalCompact.current) D.StatRowS else D.StatRow).softGlass(RoundedCornerShape(D.RL))
            .guideTarget("stats").padding(horizontal = D.S1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val cell = Modifier.weight(1f).graphicsLayer { alpha = lit }.padding(horizontal = 3.dp)
        PingCell(now, on, cell)
        StatDivider()
        SpeedCell("down", "دانلود", on, now.rx, rxHist, cell)
        StatDivider()
        SpeedCell("up", "آپلود", on, now.tx, txHist, cell)
    }
}

/** آنچه خانه‌ی پینگ نشان می‌دهد: «--» (وصل نیست)، نوار نور (وصل، تا رسیدن اولین عدد)، یا خود عدد */
private enum class PingFace { NONE, WAITING, VALUE }

/** پینگ با ضربان زنده ([PingFace])؛ نشانش مثل خود عدد رنگ کیفیت پینگ را می‌گیرد و بی‌عدد مثل دو خانه‌ی دیگر به رنگ تم است */
@Composable
private fun PingCell(live: LiveUi, on: Boolean, modifier: Modifier) {
    val p = if (on) live.ping() else null
    val icon by animateColorAsState(if (p != null) pingColor(p) else K.Gold, stateTween(), label = "pingIcon")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MiniIcon("gauge", icon, 13.dp)
            Spacer(Modifier.width(D.S1))
            T("پینگ", size = 11.sp, color = K.Sub, weight = FontWeight.Bold)
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // روی گوشی باریک یا فونت بزرگ نمودار هر خانه کوتاه‌تر می‌شود، نه عدد و واحدش
                Swap(on, Modifier.weight(1f, fill = false).widthIn(max = 30.dp).fillMaxWidth().height(16.dp), "pulse") { beats ->
                    val hist = if (beats) rememberLast(if (on) live.pingHist() else null).orEmpty() else emptyList()
                    PingPulse(hist, if (beats) rememberLast(p) else null, Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(5.dp))
                NumSlot("000") {
                    Swap(if (!on) PingFace.NONE else if (p == null) PingFace.WAITING else PingFace.VALUE, Modifier.testTag("stat_ping"), "ping", Alignment.CenterEnd) { face ->
                        when (face) {
                            PingFace.NONE -> NumT("--", 14.sp, K.Sub)
                            PingFace.WAITING -> Waiting()
                            PingFace.VALUE -> rememberLast(p)?.let { NumT("$it", 14.sp, animateColorAsState(pingColor(it), stateTween(), label = "pingInk").value) }
                        }
                    }
                }
                Spacer(Modifier.width(3.dp))
                T("ms", size = 9.5.sp, color = K.Sub, font = Poppins, weight = FontWeight.SemiBold, ltr = true)
            }
        }
    }
}

/** جای ثابت یک عدد زنده به پهنای [widest]، چسبیده به واحدش: با کم و زیاد شدن رقم‌ها نه واحد تکان می‌خورد نه نمودار کنارش */
@Composable
private fun NumSlot(widest: String, content: @Composable () -> Unit) = Box(contentAlignment = Alignment.CenterEnd) {
    NumT(widest, 14.sp, Color.Transparent, Modifier.clearAndSetSemantics { })
    content()
}

/** «هنوز در راه است»: نوار باریکی به رنگ تم که برقی آرام از رویش رد می‌شود */
@Composable
private fun Waiting() {
    val clock = motionTime()
    Canvas(Modifier.testTag("ping_wait").size(20.dp, 7.dp)) {
        val at = size.width * (-.6f + 2.2f * (clock.value / 1.1f % 1f))
        val glint = Brush.horizontalGradient(listOf(K.Gold.copy(alpha = .18f), K.Gold.copy(alpha = .75f), K.Gold.copy(alpha = .18f)), at - size.width * .6f, at + size.width * .6f)
        drawRoundRect(glint, cornerRadius = CornerRadius(size.height / 2))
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

/** خط مویی تم بین سه خانه */
@Composable
private fun StatDivider() = Box(Modifier.width(1.dp).height(28.dp).background(K.Gold.copy(alpha = .16f)))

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
 * نمودار خطی کوچک زنده (۱.۳۴) برای سرعت دانلود/آپلود، کنار عدد، مثل نوار ضربان پینگ: خط گرادیان از رنگ دوم تم به رنگ اصلی،
 * سایه‌ی نرم زیرش و نقطه‌ی روشن سر خط. تا دو نقطه نرسیده یک خط کم‌رنگ صاف.
 */
@Composable
private fun Sparkline(values: List<Long>, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (values.size < 2) {
            drawLine(K.Gold.copy(alpha = .25f), Offset(0f, h * .75f), Offset(w, h * .75f), 1.2.dp.toPx(), StrokeCap.Round)
            return@Canvas
        }
        val hi = values.max().coerceAtLeast(1L).toFloat()
        val pts = values.mapIndexed { i, v -> Offset(w * i / (values.size - 1), h - 1.5.dp.toPx() - (v / hi) * (h - 3.dp.toPx())) }
        val line = Path().apply { pts.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
        val area = Path().apply { addPath(line); lineTo(w, h); lineTo(0f, h); close() }
        drawPath(area, Brush.verticalGradient(listOf(K.Gold.copy(alpha = .22f), Color.Transparent)))
        drawPath(line, Brush.horizontalGradient(listOf(K.Gold2.copy(alpha = .7f), K.Gold)), style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(K.Gold.copy(alpha = .4f), 3.dp.toPx(), pts.last())
        drawCircle(Color.White, 1.4.dp.toPx(), pts.last())
    }
}

@Composable
private fun SpeedCell(icon: String, label: String, on: Boolean, rate: () -> Long?, hist: List<Long>, modifier: Modifier) {
    val tint = K.Gold
    val bytesPerSec = if (on) rate() else null
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(16.dp).clip(CircleShape).background(tint.copy(alpha = .12f)).border(1.dp, tint.copy(alpha = .8f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { MiniIcon(icon, tint, 9.dp) }
            Spacer(Modifier.width(D.S1))
            T(label, size = 11.sp, color = K.Text, weight = FontWeight.Bold)
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Swap(on, Modifier.weight(1f, fill = false).widthIn(max = 30.dp).fillMaxWidth().height(14.dp), "spark") {
                    Sparkline(if (it) hist else emptyList(), Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(5.dp))
                // عدد با واحد خودش عوض می‌شود: «7.5 MB/s» هیچ لحظه‌ای «7.5 KB/s» خوانده نمی‌شود
                Swap(bytesPerSec != null, Modifier.testTag("stat_$icon"), "rate", Alignment.CenterEnd) { live ->
                    val (v, unit) = (if (live) rememberLast(bytesPerSec) else null)?.let { rateParts(it) } ?: ("--" to "KB/s")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NumSlot("00.0") { NumT(v, 14.sp, if (live) K.Text else K.Sub) }
                        Spacer(Modifier.width(3.dp))
                        Box(Modifier.padding(bottom = 2.dp)) {
                            RateUnit("MB/s", Modifier.alpha(0f).clearAndSetSemantics { })
                            RateUnit(unit)
                        }
                    }
                }
            }
        }
    }
}

/** واحد سرعت؛ جایش همیشه به اندازه‌ی واحد پهن‌تر است */
@Composable
private fun RateUnit(text: String, modifier: Modifier = Modifier) =
    T(text, size = 9.5.sp, color = K.Sub, font = Poppins, weight = FontWeight.SemiBold, ltr = true, maxLines = 1, modifier = modifier)

/** شکل یک ضربان نوار قلب (u = ۰..۱ از دوره، خروجی نسبت به خط پایه): برآمدگی کوچک، جهش بلند، فرورفتگی، موج آرام */
private val ecgBeat: List<Pair<Float, Float>> = buildList {
    for (i in 0..4) add(i * .025f to .12f * sin(i / 4f * PI).toFloat())
    add(.13f to -.12f); add(.16f to 1f); add(.20f to -.35f); add(.24f to 0f); add(.30f to 0f)
    for (i in 1..7) add(.30f + i * .02f to .22f * sin(i / 7f * PI).toFloat())
    add(1f to 0f)
}

/**
 * ضربان زنده‌ی پینگ (کنار عدد پینگ): نوار قلبی که از راست می‌آید و به چپ می‌رود، با ریتم پینگ (پینگ کم آرام،
 * پینگ بالا تند) و به رنگ کیفیت پینگ. با هر ضربان یک هاله از قله‌اش بیرون می‌زند و با هر نمونه‌ی تازه‌ی پینگ
 * (هر چند ثانیه) سرِ نمودار یک «شلیک» کوچک می‌کند. خط پایه همان پینگ‌های اخیر است (بالا و پایین رفتن پینگ).
 * وقتی وصل نیست: یک ضربان ثابت کم‌رنگ، بدون انیمیشن.
 */
@Composable
private fun PingPulse(values: List<Long>, ping: Long?, modifier: Modifier) {
    val live = values.size >= 2
    // خود ضربان به رنگ تم؛ فقط عدد و نشان پینگ رنگ کیفیت می‌گیرند
    val col = K.Gold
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
        if (live) shotAt = time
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
        val w = size.width
        val h = size.height
        val y0 = h * .74f
        val amp = h * .62f
        if (!live) {
            val path = Path()
            ecgBeat.forEachIndexed { i, (u, v) -> val x = w * (.1f + .8f * u); val y = y0 - amp * v; if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            drawPath(path, K.Gold.copy(alpha = .25f), style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            return@Canvas
        }
        // خط پایه از پینگ‌های اخیر (کم‌دامنه تا ضربان خوانا بماند)
        fun base(vs: List<Long>, f: Float): Float {
            if (vs.size < 2) return 0f
            val lo = vs.min().toFloat()
            val span = (vs.max() - lo).coerceAtLeast(10f)
            val pos = f * (vs.size - 1)
            val i = pos.toInt().coerceAtMost(vs.size - 2)
            val v = vs[i] + (vs[i + 1] - vs[i]) * (pos - i)
            return ((v - lo) / span - .5f) * h * .2f
        }
        val m = morph.value
        fun yAt(x: Float, v: Float): Float {
            val f = (x / w).coerceIn(0f, 1f)
            return y0 - (base(from, f) * (1f - m) + base(to, f) * m) - amp * v
        }
        // فاز در هر x: دو ضربان در پهنای نمودار؛ لبه‌ی راست «الان» است
        val beats = 2f
        val p0 = beat
        val path = Path()
        var first = true
        var k = kotlin.math.floor(p0).toInt()
        while (k <= p0 + beats + 1) {
            for ((u, v) in ecgBeat) {
                val ph = k + u
                if (ph < p0 - .05f || ph > p0 + beats + .05f) continue
                val x = (ph - p0) / beats * w
                val y = yAt(x, v)
                if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
            }
            k++
        }
        val trace = Brush.horizontalGradient(listOf(Color.Transparent, col.copy(alpha = .55f), col), 0f, w)
        clipRect(0f, -h, w, h * 2) {
            drawPath(path, Brush.horizontalGradient(listOf(Color.Transparent, col.copy(alpha = .22f)), 0f, w), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, trace, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // سرِ نمودار (لبه‌ی راست، الان)
        val uh = (p0 + beats) % 1f
        val vh = ecgAt(uh)
        val head = Offset(w, yAt(w, vh))
        drawCircle(col.copy(alpha = .25f), 4.dp.toPx(), head)
        drawCircle(Color.White.copy(alpha = .9f), 1.5.dp.toPx(), head)
        // هاله‌ی هر ضربان: از قله بیرون می‌زند و با آن به چپ می‌رود
        val since = ((uh - .16f) % 1f + 1f) % 1f
        if (since < .6f) {
            val q = since / .6f
            val x = w - since / beats * w
            drawCircle(col.copy(alpha = (1f - q) * .7f), (2f + 9f * q).dp.toPx(), Offset(x, yAt(x, 1f)), style = Stroke((1.4f - .8f * q).dp.toPx()))
        }
        // «شلیک» با هر نمونه‌ی تازه‌ی پینگ: حلقه‌ی بزرگ‌تر از سرِ نمودار و یک گلوله‌ی نور که به راست می‌پرد
        val st = time - shotAt
        if (st in 0f..0.7f) {
            val q = st / .7f
            drawCircle(col.copy(alpha = (1f - q) * .8f), (3f + 13f * q).dp.toPx(), head, style = Stroke((1.8f - 1.2f * q).dp.toPx()))
            val b = Offset(head.x + 14.dp.toPx() * smooth(q), head.y)
            drawCircle(col.copy(alpha = (1f - q) * .35f), 3.dp.toPx(), b)
            drawCircle(Color.White.copy(alpha = 1f - q), 1.2.dp.toPx(), b)
        }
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
