package cafe.kankipro.vpn

import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

// دکمه‌ی بزرگ اتصال

/** تعداد تکه‌های حلقه‌ی نئونی دور دکمه‌ی اتصال */
private const val SEGS = 44

/**
 * دکمه‌ی اتصال (۱.۳۲، طرح «Kanki Glass»): بزل شیشه‌ای با برق چرخان، حلقه‌ای از ۴۴ تکه‌ی نئونی، سه نقطه‌ی نور که با
 * فاصله‌ی برابر دورش می‌چرخند، و وسطش گنبد شیشه‌ای تیره با نشان پاور، اسم حالت و زمان اتصال.
 * خاموش: تکه‌ها کم‌رنگ‌اند و یک جرقه آرام دورشان می‌گردد؛ در حال اتصال: تکه‌ها یکی‌یکی روشن می‌شوند و نور دور
 * نشان پاور تند می‌چرخد؛ وصل: همه‌ی تکه‌ها به رنگ اتصال روشن‌اند، دو جرقه‌ی سفید رویشان می‌دوند، گنبد از داخل
 * می‌درخشد و هاله‌ی پشت دکمه آرام نفس می‌کشد. خود گنبد هیچ‌وقت رنگی و پر نمی‌شود (فقط حلقه و نشان پاور).
 */
@Composable
fun OrbButton(ui: HomeUi, color: Color, enabled: Boolean, diameter: Dp = OrbBase, onClick: () -> Unit) {
    val on = ui.vstate == VState.ON
    val connecting = ui.vstate == VState.CONNECTING
    val clock = motionTime()
    val onA by animateFloatAsState(if (on) 1f else 0f, tween(600), label = "on")
    val conA by animateFloatAsState(if (connecting) 1f else 0f, tween(300), label = "con")
    // لحظه‌ی شروع «در حال اتصال»: حلقه از همان لحظه تکه‌تکه پر می‌شود
    var conStart by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(connecting) { if (connecting) conStart = clock.value }
    val ac = color
    val s = diameter / OrbBase
    val haptic = LocalHapticFeedback.current
    val shake = remember { Animatable(0f) }
    // ۱.۳۴: گذار نرم بین حالت عادی و گیمینگ (نور، ضربان و نشان وسط تدریجی عوض می‌شوند) و موج شیشه‌ای لمس
    val gameA by animateFloatAsState(if (ui.mode == KMode.GAME) 1f else 0f, tween(700, easing = FastOutSlowInEasing), label = "gameMorph")
    val ripple = remember { Animatable(1f) }
    val shakeScope = rememberCoroutineScope()
    Box(
        Modifier.size(diameter).alpha(if (enabled) 1f else .55f)
            .graphicsLayer { translationX = shake.value * density }
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClick = {
                    // لمس دکمه: لرزش کوتاه خود گوشی (بازخورد لمسی کامپوز، بی مجوز VIBRATE) و یک تکان نرم چپ و راست دکمه
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    shakeScope.launch {
                        launch { ripple.snapTo(0f); ripple.animateTo(1f, tween(750, easing = LinearOutSlowInEasing)) }
                        shake.snapTo(0f)
                        shake.animateTo(0f, keyframes {
                            durationMillis = 320
                            6f at 40; -5f at 100; 3.5f at 160; -2f at 220; 1f at 270
                        })
                    }
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val t = clock.value
            val r = size.minDimension / 2
            val c = center
            val u = 1.dp.toPx()
            // ---- هاله‌ی پشت دکمه (وصل: پررنگ و نفس‌کشان)
            // گیمینگ: هاله تندتر می‌زند (حال‌وهوای بازی)؛ بقیه آرام
            // نفس آرام در حالت عادی و ضربان تند در گیمینگ، با گذار نرم بین دو (نه پرش)
            val breathe = (.5f + .5f * sin(t * 1.85f)) * (1f - gameA) + (.5f + .5f * sin(t * 4.6f)) * gameA
            val haloA = .3f + .7f * onA * (.85f + .15f * breathe)
            drawCircle(
                Brush.radialGradient(0f to ac.copy(alpha = .30f * haloA), .45f to ac.copy(alpha = .08f * haloA), 1f to Color.Transparent, center = c, radius = r * 1.3f),
                r * 1.3f, c,
            )
            // ---- سایه‌ی عمیق زیر دکمه
            val sc = c + Offset(0f, r * .1f)
            drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .7f), Color.Transparent), sc, r * 1.12f), r * 1.12f, sc)
            // ---- بزل شیشه‌ای (بین ۰.۶۷ و ۱ شعاع) با برق مخروطی
            val bw = r * .33f
            val br = r - bw / 2
            drawCircle(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.White, .14f), lerp(K.BgMid, Color.Black, .45f)), startY = c.y - r, endY = c.y + r), br, c, style = Stroke(bw))
            rotate(t * 6f % 360f, c) {
                drawCircle(
                    Brush.sweepGradient(
                        listOf(
                            Color.White.copy(alpha = .20f), Color.White.copy(alpha = .03f), ac.copy(alpha = .14f), Color.White.copy(alpha = .02f),
                            Color.White.copy(alpha = .15f), Color.White.copy(alpha = .02f), Color.White.copy(alpha = .20f),
                        ),
                        c,
                    ),
                    br, c, style = Stroke(bw),
                )
            }
            drawCircle(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = .38f), Color.White.copy(alpha = .04f), Color.Black.copy(alpha = .5f)), startY = c.y - r, endY = c.y + r),
                r - .5f * u, c, style = Stroke(1.2f * u),
            )
            drawCircle(Color.Black.copy(alpha = .55f), r * .67f, c, style = Stroke(1.5f * u))
            // برق شیشه روی بزل: کمان نور سفید بالا و لبه‌ی روشن
            drawArc(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = .42f), Color.Transparent), startY = c.y - r, endY = c.y - r * .2f),
                200f, 140f, false, Offset(c.x - (r - bw * .3f), c.y - (r - bw * .3f)), Size((r - bw * .3f) * 2, (r - bw * .3f) * 2), style = Stroke(bw * .45f, cap = StrokeCap.Round),
            )
            drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = .6f), Color.White.copy(alpha = .05f), K.Gold.copy(alpha = .35f)), startY = c.y - r, endY = c.y + r), r - .6f * u, c, style = Stroke(1.3f * u))
            // ---- حلقه‌ی تکه‌تکه‌ی نئونی
            val sr = r * .82f
            val sw = r * .078f
            val step = 360f / SEGS
            val gap = 2.6f
            val litN = if (connecting) (((t - conStart) / 2.2f % 1f) * SEGS).toInt() + 1 else 0
            val tl = Offset(c.x - sr, c.y - sr)
            val sz = Size(sr * 2, sr * 2)
            for (i in 0 until SEGS) {
                val start = i * step - 90f + gap / 2
                val isLit = i < litN
                // فقط سرِ پرشونده‌ی «در حال اتصال» سفید است؛ نور تند دور حلقه دیگر نیست
                val hot = connecting && i == litN - 1
                // هاله‌ی باریک و کم‌رنگ (بدون محو پهن)، تا تکه‌ها شارپ و زنده بمانند
                if (isLit) drawArc(ac.copy(alpha = .16f), start, step - gap, false, tl, sz, style = Stroke(sw * 1.45f, cap = StrokeCap.Round))
                val col = when {
                    hot -> Color.White
                    isLit -> lerp(ac, Color.White, .12f)
                    else -> Color.White.copy(alpha = .09f)
                }
                drawArc(col, start, step - gap, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            }
            val ac2 = K.Gold2
            // ---- وصل (عادی): سه کمان جدا (هر کدام ۶۵ درجه، فاصله‌ی برابر)، نئونی دورنگ (رنگ اصلی تا رنگ دوم تم)، خیلی آرام می‌چرخند
            val arcA = onA * (1f - gameA)
            if (arcA > .01f) {
                val arcBrush = Brush.sweepGradient(listOf(lerp(ac, Color.White, .22f), lerp(ac2, Color.White, .15f), lerp(ac, Color.White, .22f)), c)
                for (k in 0 until 3) {
                    val st = t * 9f + k * 120f - 90f
                    drawArc(ac.copy(alpha = .28f * arcA), st, 65f, false, tl, sz, style = Stroke(sw * 1.3f, cap = StrokeCap.Round))
                    drawArc(arcBrush, st, 65f, false, tl, sz, alpha = arcA, style = Stroke(sw * .62f, cap = StrokeCap.Round))
                }
            }
            // ---- وصل (گیمینگ): سه نقطه‌ی نور با دنباله (دنباله از رنگ دوم به رنگ اصلی)، روی همان حلقه می‌چرخند
            val cometA = onA * gameA
            if (cometA > .01f) {
                val rot = t * 70f % 360f
                val tw = sw * .62f
                for (k in 0 until 3) {
                    val headDeg = rot + k * 120f - 90f
                    val n = 10
                    for (i in 0 until n) {
                        val f = (i + 1f) / n
                        drawArc(lerp(ac2, lerp(ac, Color.White, .1f), f).copy(alpha = cometA * (.35f + .65f * f)), headDeg - 55f + 55f * i / n, 55f / n + .5f, false, tl, sz, style = Stroke(tw * (.5f + .5f * f), cap = StrokeCap.Round))
                    }
                    val rad = Math.toRadians(headDeg.toDouble())
                    val hp = Offset(c.x + sr * cos(rad).toFloat(), c.y + sr * sin(rad).toFloat())
                    drawCircle(Color.Black.copy(alpha = .55f * cometA), tw * 1.25f, hp)
                    drawCircle(lerp(ac, Color.White, .15f).copy(alpha = cometA), tw * 1.08f, hp)
                    drawCircle(Color.White.copy(alpha = cometA), tw * .54f, hp)
                }
            }
            // ---- گنبد شیشه‌ای تیره وسط
            val dr = r * .59f
            drawCircle(Color.Black.copy(alpha = .4f), dr + 6f * u, c)
            drawCircle(lerp(Color.White.copy(alpha = .07f), ac.copy(alpha = .4f), onA), dr + 6.5f * u, c, style = Stroke(1.2f * u))
            drawCircle(
                Brush.linearGradient(listOf(lerp(K.BgMid, Color.White, .12f), lerp(K.BgMid, Color.Black, .5f)), Offset(c.x - dr, c.y - dr), Offset(c.x + dr * .3f, c.y + dr)),
                dr, c,
            )
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .16f), Color.Transparent), Offset(c.x - dr * .32f, c.y - dr * .56f), dr * .9f), dr, c)
            drawCircle(Brush.radialGradient(listOf(ac.copy(alpha = .15f), Color.Transparent), Offset(c.x, c.y + dr * 1.15f), dr * 1.2f), dr, c)
            // وصل: گنبد مشکی می‌ماند (بی سایه‌ی رنگی روی آن)؛ فقط لبه‌ی گنبد نئونی می‌شود
            if (onA > .01f) {
                drawCircle(ac.copy(alpha = .14f * onA), dr + 3f * u, c, style = Stroke(6f * u))
                drawCircle(ac.copy(alpha = .65f * onA), dr, c, style = Stroke(1.5f * u))
            }
            drawCircle(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .45f)), startY = c.y, endY = c.y + dr), dr, c)
            drawOval(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = .28f), Color.Transparent), startY = c.y - dr * .94f, endY = c.y - dr * .3f),
                Offset(c.x - dr * .6f, c.y - dr * .94f), Size(dr * 1.2f, dr * .62f),
            )
            drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = .3f), Color.Transparent), startY = c.y - dr, endY = c.y), dr, c, style = Stroke(1.2f * u))
            // ---- موج شیشه‌ای لمس: یک حلقه‌ی نور سفید و رنگ تم از لبه‌ی گنبد تا بیرون دکمه باز و محو می‌شود، و گنبد یک لحظه برق می‌زند
            val rp = ripple.value
            if (rp < 1f) {
                val fade = 1f - rp
                val rr = dr + (r * 1.3f - dr) * rp
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .10f * fade), Color.Transparent), c, dr), dr, c)
                drawCircle(ac.copy(alpha = .20f * fade), rr, c, style = Stroke((8f * fade + 2f) * u))
                drawCircle(lerp(K.Gold2, Color.White, .55f).copy(alpha = .75f * fade), rr, c, style = Stroke((1.8f * fade + .6f) * u))
            }
        }
        // ---- وسط گنبد: نشان پاور، اسم حالت و زمان اتصال
        Column(Modifier.width(diameter * .5f), horizontalAlignment = Alignment.CenterHorizontally) {
            PowerEmblem(ui.vstate, ac, 34.dp * s, gameA)
            Spacer(Modifier.height(5.dp * s))
            val (title, sub) = when (ui.vstate) {
                VState.ON -> ui.mode.title to elapsed(ui.elapsedSec)
                VState.CONNECTING -> "در حال اتصال" to "لمس برای لغو"
                VState.DISCONNECTING -> "در حال قطع" to "لحظه‌ای صبر کنید"
                VState.OFF -> (if (LangState.en) "Connect" else "اتصال") to ui.mode.title
            }
            val lit = on || connecting
            val tc = if (lit) ac else K.Text
            T(title, size = (if (connecting) 15f else 20f).sp * s.coerceAtMost(1.1f), color = tc, weight = FontWeight.Black, shadow = if (lit) glow(ac, 16f) else null, maxLines = 1)
            if (on) NumT(sub, 15.sp * s.coerceAtMost(1.1f), K.Text)
            else T(sub, size = 12.sp * s.coerceAtMost(1.1f), color = K.Sub, weight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/**
 * نشان پاور وسط دکمه‌ی اتصال (۱.۳۲، به‌جای کلید): عدسی شیشه‌ای کوچک. خاموش خاکستری؛ در حال اتصال نوری دورش تند
 * می‌چرخد و آیکون به رنگ اتصال در می‌آید؛ وصل: عدسی پر از رنگ اتصال، با برق و درخشش.
 */
@Composable
private fun PowerEmblem(state: VState, ac: Color, d: Dp, gameA: Float = 0f) {
    val clock = motionTime()
    val onA by animateFloatAsState(if (state == VState.ON) 1f else 0f, tween(450), label = "pwOn")
    val conA by animateFloatAsState(if (state == VState.CONNECTING) 1f else 0f, tween(250), label = "pwCon")
    Canvas(Modifier.size(d)) {
        val r = size.minDimension / 2
        val c = center
        val u = 1.dp.toPx()
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .6f), Color.Transparent), c + Offset(0f, r * .25f), r * 1.3f), r * 1.3f, c + Offset(0f, r * .25f))
        if (onA > .01f) drawCircle(ac.copy(alpha = .3f * onA), r + 4f * u, c, style = Stroke(5f * u))
        // عدسی همیشه شیشه‌ی تیره می‌ماند (وصل: بی رنگ پر و بی سایه روی نشان)؛ فقط خود نشان روشن و نئونی می‌شود
        drawCircle(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.White, .16f), lerp(K.BgMid, Color.Black, .5f))), r, c)
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .22f), Color.Transparent), Offset(c.x - r * .3f, c.y - r * .5f), r * .9f), r, c)
        drawCircle(Brush.verticalGradient(listOf(lerp(Color.White.copy(alpha = .35f), ac, .6f * onA), Color.White.copy(alpha = .05f))), r - .5f * u, c, style = Stroke(u))
        if (conA > .01f) {
            val rr = r + 3f * u
            drawArc(ac.copy(alpha = conA), clock.value * 400f % 360f, 110f, false, Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(2f * u, cap = StrokeCap.Round))
        }
        val ic = lerp(lerp(K.Sub, ac, conA), lerp(ac, Color.White, .18f), onA)
        val glowC = ac.copy(alpha = .35f * onA)
        // وصل در گیمینگ: دسته‌ی بازی به‌جای نشان پاور؛ وصل: نشان نئونی روشن با هاله‌ی نرم
        // پاور و دسته‌ی بازی با گذار نرم (گیمینگ: دسته‌ی بازی؛ بقیه: پاور)؛ وصل: نشان نئونی روشن با هاله‌ی نرم
        val pad = if (state == VState.ON) gameA else 0f
        if (pad < .99f) inset(size.width * .2f) {
            if (onA > .01f) iconPath("M12 3v9M17.7 6.3a8 8 0 1 1-11.4 0", glowC.copy(alpha = glowC.alpha * (1f - pad)), 4.4f)
            iconPath("M12 3v9M17.7 6.3a8 8 0 1 1-11.4 0", ic.copy(alpha = ic.alpha * (1f - pad)), 2.4f)
        }
        if (pad > .01f) inset(size.width * .17f) {
            modeLogo(KMode.GAME, glowC.copy(alpha = glowC.alpha * pad))
            modeLogo(KMode.GAME, ic.copy(alpha = ic.alpha * pad))
        }
    }
}

/** قطر دکمه‌ی اتصال در طرح اصلی؛ اندازه‌ی واقعی با diameter از همین مقیاس می‌شود */
val OrbBase = 212.dp

/** دوره‌ی هر ضربان نوار قلب پینگ (ثانیه): پینگ کم آرام، پینگ بالا تند */
internal fun beatPeriod(ping: Long?): Float = if (ping == null || ping < 0) 1.15f else (1.25f - ping / 400f).coerceIn(.55f, 1.15f)

internal fun smooth(x: Float) = x * x * (3f - 2f * x)

private fun elapsed(s: Long?): String {
    val v = s ?: 0
    return String.format(java.util.Locale.US, "%02d:%02d:%02d", v / 3600, v / 60 % 60, v % 60)
}
