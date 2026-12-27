package cafe.kankipro.vpn

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// دکمه‌ی بزرگ اتصال

/** بیرونی‌ترین حلقه و هاله‌ی دکمه‌ی اتصال، نسبت به شعاعش: هیچ چیزی از دکمه بیرون از این کشیده نمی‌شود */
internal const val RING_REACH = 1.10f

/** حلقه و هاله‌ی دکمه‌ای به قطر [orb] تا این اندازه از لبه‌ی خودش بیرون می‌زند */
internal fun orbReach(orb: Dp): Dp = orb / 2 * (RING_REACH - 1f)

/** لمس: دکمه نرم به داخل می‌رود و برمی‌گردد. هیچ‌وقت از اندازه‌ی خودش بزرگ‌تر نمی‌شود، پس حلقه‌ها به دو حالت کناری نزدیک نمی‌شوند */
private const val PRESSED = .965f
private val pressSpring = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow, visibilityThreshold = .0005f)

/** نشان وسط از پاور به دسته‌ی بازی؛ کمتر از کوتاه‌ترین «در حال اتصال» ([UiConnState.leastMs]) */
private const val PAD_MS = 220

/**
 * سهم دسته‌ی بازی در نشان وسط (۰: پاور). در گیمینگ با شروع اتصال نرم جای پاور را می‌گیرد و پیش از پایان کوتاه‌ترین «در حال اتصال» کامل است؛ اگر تونل بی
 * این گذر زنده شود همان فریم. پس بالای زمان اتصال هیچ‌وقت پاور دیده نمی‌شود.
 */
@Composable
internal fun padShare(mode: KMode, conn: UiConnState): State<Float> {
    val game = mode == KMode.GAME
    val soft = animateFloatAsState(if (game && conn != UiConnState.Disconnected) 1f else 0f, tween(PAD_MS, easing = FastOutSlowInEasing), label = "pad")
    val whole = rememberUpdatedState(game && conn.live)
    return remember(soft) { derivedStateOf { if (whole.value) 1f else soft.value } }
}

/** خط‌های ریز شیار خاموش؛ هر چهارمی بلندتر */
private const val TICKS = 48

/** سرعت چرخش حلقه‌ها (درجه بر ثانیه): دنباله‌ی «در حال اتصال»، کمان نازک برعکس داخلش، سه کمان وصل، و سه نور گیمینگ */
private const val SPIN_CONNECTING = 210f
private const val SPIN_INNER = 140f
private const val SPIN_ON = 9f
private const val SPIN_GAME = 70f

/**
 * چرخش حلقه‌ها: زاویه‌ها فریم‌به‌فریم جمع می‌شوند، نه از روی ساعت ضرب در سرعت. پس سرعت هرچه بشود زاویه هیچ‌وقت نمی‌پرد: دنباله‌ی تند اتصال
 * همان‌جا که هست آرام می‌گیرد و کمان‌های وصل از همان زاویه ادامه می‌دهند. [time]: ثانیه، برای نفس کشیدن هاله.
 */
@Stable
internal class OrbSpin {
    var time by mutableFloatStateOf(0f)
        private set
    var ring by mutableFloatStateOf(0f)
        private set
    var inner by mutableFloatStateOf(0f)
        private set

    fun step(dt: Float, on: Float, connecting: Float, game: Float) {
        time = (time + dt) % 3600f
        ring = (ring + dt * (SPIN_CONNECTING * connecting + (SPIN_ON + (SPIN_GAME - SPIN_ON) * game) * on)) % 360f
        inner = (inner + dt * SPIN_INNER * connecting) % 360f
    }
}

/**
 * دکمه‌ی اتصال: چند حلقه‌ی نازک هم‌مرکز روی شیشه‌ی تیره، یک شیار که وضعیت رویش دیده می‌شود، و وسطش گنبد گود با نشان پاور، اسم حالت و
 * زمان اتصال. خاموش: درجه‌های ریز شیار و لبه‌ی نئونی آرام دور دکمه و گنبد، ثابت و بی هیچ دوباره کشیدن؛ در حال اتصال: دنباله‌ای با سر روشن دور
 * شیار می‌چرخد و یک کمان نازک داخلش برعکس؛ وصل: سه کمان آرام (گیمینگ: سه نور با دنباله) و هاله‌ی باریکی که نرم نفس می‌کشد، و وسطش زمان اتصال و
 * «لمس برای قطع»؛ در حال قطع: همه خاموش می‌شوند. خود گنبد هیچ‌وقت رنگی و پر نمی‌شود. وضعیتش فقط [conn] است، همان که بقیه‌ی خانه دارد.
 */
@Composable
fun OrbButton(ui: HomeUi, enabled: Boolean, diameter: Dp = OrbBase, conn: UiConnState = UiConnState.of(ui.vstate), onClick: () -> Unit) {
    // هر عوض شدن وضعیت یک گذار نرم است: حلقه‌ها، هاله و نشان همه با هم ([lights]) از یک شکل به شکل بعدی می‌رسند
    val onA by animateFloatAsState(if (conn.live) 1f else 0f, conn.lights(), label = "on")
    val conA by animateFloatAsState(if (conn == UiConnState.Connecting) 1f else 0f, conn.lights(), label = "con")
    val ac = K.Gold
    val s = diameter / OrbBase
    val haptic = LocalHapticFeedback.current
    val press = remember { Animatable(1f) }
    val touch = remember { MutableInteractionSource() }
    LaunchedEffect(touch) {
        touch.interactions.filterIsInstance<PressInteraction>().collectLatest { i ->
            // لمس کوتاه هم تا ته می‌رود و بعد برمی‌گردد
            if (i !is PressInteraction.Cancel) press.animateTo(PRESSED, pressSpring)
            if (i !is PressInteraction.Press) press.animateTo(1f, pressSpring)
        }
    }
    // ۱.۳۴: گذار نرم بین حالت عادی و گیمینگ (نور، ضربان و نشان وسط تدریجی عوض می‌شوند) و موج شیشه‌ای لمس
    val gameA by animateFloatAsState(if (ui.mode == KMode.GAME) 1f else 0f, tween(700, easing = FastOutSlowInEasing), label = "gameMorph")
    val pad = padShare(ui.mode, conn)
    // چرخش فقط تا وقتی نوری روشن است پیش می‌رود؛ خاموش هیچ فریمی خواسته نمی‌شود
    val spin = remember { OrbSpin() }
    val lit by remember { derivedStateOf { onA > 0f || conA > 0f } }
    val seen = LocalShown.current
    LaunchedEffect(lit, seen) {
        if (!lit || !seen) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            if (now - last < Motion.frameNs) return@withFrameNanos
            // برگشتن از پس‌زمینه یا یک فریم خیلی دیر، حلقه را یک‌باره جلو نمی‌اندازد
            spin.step(((now - last) / 1e9f).coerceAtMost(.1f), onA, conA, gameA)
            last = now
        }
    }
    val ripple = remember { Animatable(1f) }
    val waves = rememberCoroutineScope()
    val awake by animateFloatAsState(if (enabled) 1f else .55f, stateTween(), label = "awake")
    Box(
        Modifier.size(diameter).graphicsLayer { alpha = awake; scaleX = press.value; scaleY = press.value }
            .clickable(
                enabled = enabled,
                interactionSource = touch, indication = null,
                onClick = {
                    // لمس دکمه: لرزش کوتاه خود گوشی (بازخورد لمسی کامپوز، بی مجوز VIBRATE) و موج نور از گنبد تا لبه
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    waves.launch { ripple.snapTo(0f); ripple.animateTo(1f, tween(750, easing = LinearOutSlowInEasing)) }
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // خاموش هیچ‌چیز نمی‌چرخد، پس [spin] هم خوانده نمی‌شود و دکمه دوباره کشیده نمی‌شود
            val moving = onA > 0f || conA > 0f
            val t = if (moving) spin.time else 0f
            val turn = if (moving) spin.ring else 0f
            val idle = 1f - (onA + conA).coerceAtMost(1f)
            val r = size.minDimension / 2
            val c = center
            val u = 1.dp.toPx()
            // ---- هاله‌ی پشت دکمه: خاموش آرام و ثابت، تا دکمه در نگاه اول مرکز صفحه باشد؛ وصل نفس می‌کشد (گیمینگ تندتر، با گذار نرم بین دو)
            val breathe = (.5f + .5f * sin(t * 1.7f)) * (1f - gameA) + (.5f + .5f * sin(t * 3.4f)) * gameA
            val haloA = .42f * idle + .36f * conA + onA * (.54f + .30f * breathe)
            val reach = r * RING_REACH
            drawCircle(
                Brush.radialGradient(.88f to ac.copy(alpha = .50f * haloA), .95f to ac.copy(alpha = .16f * haloA), 1f to Color.Transparent, center = c, radius = reach),
                reach, c,
            )
            // ---- سایه‌ی عمیق زیر دکمه
            val sc = c + Offset(0f, r * .06f)
            drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .65f), Color.Transparent), sc, r * 1.04f), r * 1.04f, sc)
            // ---- صفحه‌ی شیشه‌ای تیره و حلقه‌های نازک هم‌مرکز
            drawCircle(Brush.verticalGradient(listOf(lerp(K.BgMid, K.Frost, .15f), lerp(K.BgMid, Color.Black, .42f)), startY = c.y - r, endY = c.y + r), r, c)
            drawCircle(Brush.verticalGradient(listOf(K.Rim.copy(alpha = .30f), K.Rim.copy(alpha = .05f)), startY = c.y - r, endY = c.y + r), r - .5f * u, c, style = Stroke(u))
            // خاموش: لبه‌ی دکمه یک حلقه‌ی نئونی آرام از دو رنگ تم است
            if (idle > .01f) {
                drawCircle(ac.copy(alpha = .10f * idle), r - 2.5f * u, c, style = Stroke(5f * u))
                drawCircle(Brush.verticalGradient(listOf(ac.copy(alpha = .85f), K.Gold2.copy(alpha = .40f)), startY = c.y - r, endY = c.y + r), r - .8f * u, c, alpha = idle, style = Stroke(1.6f * u))
            }
            drawCircle(K.Rim.copy(alpha = .06f), r * .925f, c, style = Stroke(u))
            drawCircle(Color.Black.copy(alpha = .35f), r * .735f, c, style = Stroke(u))
            drawCircle(K.Rim.copy(alpha = .07f), r * .72f, c, style = Stroke(u))
            // ---- شیار وضعیت
            val sr = r * .82f
            val sw = r * .078f
            val tl = Offset(c.x - sr, c.y - sr)
            val sz = Size(sr * 2, sr * 2)
            drawCircle(Color.Black.copy(alpha = .38f), sr, c, style = Stroke(sw * 1.1f))
            drawCircle(K.Rim.copy(alpha = .05f), sr + sw * .55f, c, style = Stroke(.8f * u))
            // لبه‌ی داخلی شیار: پخ نازکی که از پایین نور می‌گیرد
            drawCircle(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .30f), K.Rim.copy(alpha = .16f)), startY = c.y - sr, endY = c.y + sr), sr - sw * .55f, c, style = Stroke(.8f * u))
            val ac2 = K.Gold2
            val inner = r * .74f
            // ---- خاموش: درجه‌های ریز یک صفحه‌ی دقیق؛ با جان گرفتن حلقه‌ها محو می‌شوند و با قطع برمی‌گردند
            if (idle > .01f) for (i in 0 until TICKS) {
                val main = i % 4 == 0
                val a = 2 * PI.toFloat() * i / TICKS
                val dir = Offset(sin(a), -cos(a))
                val half = sw * if (main) .34f else .20f
                drawLine((if (main) lerp(K.Rim, ac, .55f) else K.Rim).copy(alpha = (if (main) .42f else .20f) * idle), c + dir * (sr - half), c + dir * (sr + half), (if (main) 1.3f else 1f) * u, StrokeCap.Round)
            }
            // ---- در حال اتصال: دنباله‌ای که تا سر روشنش پهن می‌شود دور شیار، و یک کمان نازک که داخلش برعکس می‌چرخد
            if (conA > .01f) {
                val hot = lerp(ac, Color.White, .55f)
                rotate(turn - 90f, c) {
                    val span = 60f + 230f * conA
                    tails(1, sr, sw * (.4f + .5f * conA), span, ac2, ac, .26f * conA, layers = 1)
                    tails(1, sr, sw * .40f * conA, span, ac2, hot, conA)
                    val tip = Offset(c.x + sr, c.y)
                    drawCircle(Brush.radialGradient(listOf(ac.copy(alpha = .55f * conA), Color.Transparent), tip, sw * 1.5f), sw * 1.5f, tip)
                    drawCircle(hot.copy(alpha = conA), sw * .36f * conA, tip)
                }
                withTransform({ rotate(90f - spin.inner, c); scale(1f, -1f, c) }) {
                    tails(1, inner, sw * .13f, 40f + 90f * conA, ac2, lerp(ac, Color.White, .3f), .9f * conA, layers = 1)
                    drawCircle(hot.copy(alpha = conA), sw * .15f, Offset(c.x + inner, c.y))
                }
            }
            // ---- وصل (عادی): سه کمان جدا (هر کدام ۶۵ درجه، فاصله‌ی برابر)، نئونی دورنگ (رنگ اصلی تا رنگ دوم تم)، خیلی آرام می‌چرخند
            val arcA = onA * (1f - gameA)
            if (arcA > .01f) {
                val arcBrush = Brush.sweepGradient(listOf(lerp(ac, Color.White, .12f), ac2, lerp(ac, Color.White, .12f)), c)
                // کمان‌ها از وسط خودشان باز می‌شوند و جان می‌گیرند، و با قطع همان‌جا جمع می‌شوند
                val span = 65f * arcA
                for (k in 0 until 3) {
                    val st = turn + k * 120f - 90f + (65f - span) / 2
                    drawArc(ac.copy(alpha = (.12f + .12f * breathe) * arcA), st, span, false, tl, sz, style = Stroke(sw * (.5f + .85f * arcA), cap = StrokeCap.Round))
                    drawArc(arcBrush, st, span, false, tl, sz, alpha = arcA, style = Stroke(sw * (.20f + .28f * arcA), cap = StrokeCap.Round))
                    // مغز روشن کمان، کوتاه‌تر از خودش: مثل لوله‌ی نئون
                    drawArc(lerp(ac, Color.White, .65f).copy(alpha = (.35f + .30f * breathe) * arcA), st + span * .12f, span * .76f, false, tl, sz, style = Stroke(sw * .13f, cap = StrokeCap.Round))
                }
            }
            // ---- وصل (گیمینگ): سه نقطه‌ی نور با دنباله (دنباله از رنگ دوم به رنگ اصلی)، روی همان حلقه می‌چرخند
            val cometA = onA * gameA
            if (cometA > .01f) {
                val tw = sw * .46f
                val hp = Offset(c.x + sr, c.y)
                rotate(turn - 90f, c) {
                    tails(3, sr, tw, 20f + 38f * cometA, ac2, lerp(ac, Color.White, .1f), cometA)
                    for (k in 0 until 3) rotate(k * 120f, c) {
                        drawCircle(Brush.radialGradient(listOf(ac.copy(alpha = (.34f + .16f * breathe) * cometA), Color.Transparent), hp, tw * 3f), tw * 3f, hp)
                        drawCircle(Color.Black.copy(alpha = .55f * cometA), tw * 1.25f, hp)
                        drawCircle(lerp(ac, Color.White, .15f).copy(alpha = cometA), tw * 1.08f, hp)
                        drawCircle(Color.White.copy(alpha = cometA), tw * .54f, hp)
                    }
                }
                // حلقه‌ی نازک داخلی با همان ضربان هاله
                drawCircle(ac2.copy(alpha = (.10f + .22f * breathe) * cometA), inner, c, style = Stroke(1.2f * u))
            }
            // ---- گنبد گود وسط: وسطش عمق دارد و به رنگ خود تم زنده است، نه خاکستری؛ بالا تیره (سایه‌ی لبه رویش)، پایین کمی روشن
            val dr = r * DOME
            drawCircle(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.Black, .55f), lerp(K.BgMid, K.Frost, .09f)), startY = c.y - dr, endY = c.y + dr), dr, c)
            drawCircle(Brush.radialGradient(0f to ac.copy(alpha = .17f), .55f to ac.copy(alpha = .07f), 1f to Color.Transparent, center = c - Offset(0f, dr * .18f), radius = dr), dr, c)
            drawCircle(Brush.radialGradient(.62f to Color.Transparent, 1f to Color.Black.copy(alpha = .42f), center = c + Offset(0f, dr * .10f), radius = dr * 1.08f), dr, c)
            drawCircle(Brush.radialGradient(listOf(ac.copy(alpha = .10f * idle + .10f * onA + .11f * conA), Color.Transparent), Offset(c.x, c.y + dr * .9f), dr * 1.2f), dr, c)
            drawCircle(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .5f), K.Rim.copy(alpha = .22f)), startY = c.y - dr, endY = c.y + dr), dr, c, style = Stroke(1.1f * u))
            // خاموش: لبه‌ی گنبد هم همان نئون آرام دور دکمه را دارد
            if (idle > .01f) {
                drawCircle(ac.copy(alpha = .06f * idle), dr + 2f * u, c, style = Stroke(4f * u))
                drawCircle(Brush.verticalGradient(listOf(K.Gold2.copy(alpha = .30f), ac.copy(alpha = .55f)), startY = c.y - dr, endY = c.y + dr), dr, c, alpha = idle, style = Stroke(1.2f * u))
            }
            // وصل: فقط لبه‌ی گنبد نئونی می‌شود و با هاله نفس می‌کشد؛ درخشش همیشه بیرون گنبد می‌ماند، نه روی نوشته‌ها
            if (onA > .01f) {
                drawCircle(ac.copy(alpha = (.06f + .08f * breathe) * onA), dr + 2f * u, c, style = Stroke(4f * u))
                drawCircle(ac.copy(alpha = (.40f + .25f * breathe) * onA), dr, c, style = Stroke(1.3f * u))
            }
            // ---- موج شیشه‌ای لمس: یک حلقه‌ی نور سفید و رنگ تم از لبه‌ی گنبد تا لبه‌ی هاله باز و محو می‌شود، و گنبد یک لحظه برق می‌زند
            val rp = ripple.value
            if (rp < 1f) {
                val fade = 1f - rp
                val rw = (8f * fade + 2f) * u
                val rr = dr + (reach - rw / 2 - dr) * rp
                // برق گنبد نرم بالا می‌آید و می‌رود؛ شروع یک‌باره‌اش پشت نوشته مثل پلک زدن دیده می‌شد
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .40f * rp * fade), Color.Transparent), c, dr), dr, c)
                drawCircle(ac.copy(alpha = .14f * fade), rr, c, style = Stroke(rw))
                drawCircle(lerp(ac, Color.White, .4f).copy(alpha = .5f * fade), rr, c, style = Stroke((1.4f * fade + .6f) * u))
            }
        }
        // ---- وسط گنبد: نشان پاور و اسم حالت؛ وصل: زمان اتصال و «لمس برای قطع». همه داخل گنبد، دور از لبه‌ی نورانی‌اش
        val k = s.coerceAtMost(1.1f)
        // کمی بالاتر از مرکز: گنبد پایین نوشته‌ها باریک می‌شود و دو سر «لمس برای قطع» به لبه‌اش نزدیک می‌شد
        Column(Modifier.offset(y = -(2.dp * s)).width(diameter * TEXT_W), horizontalAlignment = Alignment.CenterHorizontally) {
            PowerEmblem(ac, 36.dp * s, { onA }, { conA }, { pad.value })
            Spacer(Modifier.height(3.dp * s))
            AnimatedContent(OrbWords.of(conn, ui.mode), transitionSpec = { orbSwap() }, contentAlignment = Alignment.TopCenter, label = "orbWords") { w ->
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (w.title == null) OrbClock(ui.live, (19f * k).coerceAtLeast(13f).sp)
                    else T(
                        w.title, size = ((if (w.busy) 15f else 20f) * k).coerceAtLeast(11f).sp, color = if (w.lit) ac else K.Text, weight = FontWeight.Black,
                        shadow = if (w.lit) glow(ac, 10f) else null, maxLines = 1, fit = true,
                    )
                    // گنبد این‌جا از کنار زمان اتصال باریک‌تر است
                    OrbHint(w.hint, k, Modifier.widthIn(max = diameter * HINT_W))
                }
            }
        }
    }
}

/**
 * [n] دنباله‌ی هم‌فاصله روی دایره‌ی [r] دور مرکز؛ هر کدام [span] درجه پیش از سرش (زاویه‌ی صفر و …) از هیچ شروع می‌شود و تا سر به پهنای [w] و از رنگ
 * [from] به [to] می‌رسد. باریک شدنش از چند حلقه‌ی تودرتوست که پهن‌ترها دیرتر پیدا می‌شوند: دایره‌ی ساده را خود کارت گرافیک می‌کشد، ولی شکلی که
 * هر فریم از نو ساخته شود را پردازنده.
 */
private fun DrawScope.tails(n: Int, r: Float, w: Float, span: Float, from: Color, to: Color, alpha: Float, layers: Int = 4) {
    val part = 1f / n
    val len = span / 360f
    for (k in 1..layers) {
        val start = part - len * (1f - .7f * (k - 1) / layers)
        val stops = Array(n * 4) { i ->
            val at = i / 4 * part
            when (i % 4) {
                0 -> at to Color.Transparent
                1 -> at + start to Color.Transparent
                2 -> at + start + (part - start) * .5f to lerp(from, to, .35f).copy(alpha = .45f)
                else -> at + part to to
            }
        }
        drawCircle(Brush.sweepGradient(*stops), r, alpha = alpha, style = Stroke(w * k / layers))
    }
}

/**
 * عوض شدن نوشته‌ی وسط، سر جای خودش: اول قبلی کامل محو می‌شود و تازه بعد نوشته‌ی بعدی، کمی کوچک‌تر، همان‌جا نرم پیدا می‌شود؛ پس زمان اتصال هیچ‌وقت روی
 * «در حال قطع» نمی‌افتد. هیچ نوشته‌ای بالا یا پایین نمی‌رود و از گنبد بیرون نمی‌زند.
 */
private fun orbSwap(): ContentTransform = ContentTransform(
    fadeIn(tween(WORDS_IN_MS, WORDS_OUT_MS, LinearOutSlowInEasing)) + scaleIn(tween(WORDS_IN_MS, WORDS_OUT_MS, FastOutSlowInEasing), initialScale = .95f),
    fadeOut(tween(WORDS_OUT_MS)),
    sizeTransform = SizeTransform(clip = false) { _, _ -> tween(WORDS_IN_MS, WORDS_OUT_MS, FastOutSlowInEasing) },
)

private const val WORDS_OUT_MS = 110
private const val WORDS_IN_MS = 180

/** نوشته‌های وسط دکمه: اسم وضعیت (null: وصل است و زمان اتصال جایش می‌آید) و خط کوچک زیرش */
private data class OrbWords(val title: String?, val hint: String, val busy: Boolean, val lit: Boolean) {
    companion object {
        fun of(conn: UiConnState, mode: KMode) = when (conn) {
            UiConnState.Connected -> OrbWords(null, "لمس برای قطع", busy = false, lit = false)
            UiConnState.Connecting -> OrbWords(conn.pill, "لمس برای لغو", busy = true, lit = true)
            UiConnState.Disconnecting -> OrbWords(conn.pill, "لحظه‌ای صبر کنید", busy = true, lit = false)
            UiConnState.Disconnected -> OrbWords(if (LangState.en) "Connect" else "اتصال", mode.title, busy = false, lit = false)
        }
    }
}

/** زمان اتصال؛ فقط همین خانه هر ثانیه دوباره چیده می‌شود. با قطع شدن، تا محو شود همان عدد آخر می‌ماند */
@Composable
private fun OrbClock(live: LiveUi, size: TextUnit) {
    val last = remember { longArrayOf(0L) }
    live.elapsedSec()?.let { last[0] = it }
    ClockT(last[0], size, K.Text)
}

/** خط کوچک زیر اسم حالت یا زمان: نقره‌ای خوانا روی گنبد تیره، روی گوشی کوچک هم ریز نمی‌شود؛ اگر جا نشد کمی کوچک می‌شود، بیرون نمی‌زند */
@Composable
private fun OrbHint(text: String, k: Float, modifier: Modifier) =
    T(text, modifier = modifier, size = (12f * k).coerceAtLeast(9.5f).sp, color = lerp(K.Sub, Color.White, .35f), weight = FontWeight.Bold, maxLines = 1, fit = true)

/** شعاع گنبد وسط و پهنای نوشته‌های داخلش، نسبت به شعاع و قطر دکمه: نوشته در پایین گنبد هم از لبه‌ی گرد آن دور می‌ماند */
internal const val DOME = .66f
private const val TEXT_W = .50f
private const val HINT_W = TEXT_W - .05f

/**
 * نشان وسط دکمه‌ی اتصال (۱.۳۲، به‌جای کلید): عدسی شیشه‌ای کوچک با لبه‌ی براق. خاموش: پاور روشن و زنده با ته‌رنگ تم؛ در حال اتصال و وصل به رنگ اصلی
 * تم در می‌آید و نور نرمی داخل عدسی بالا می‌آید. [pad]: سهم دسته‌ی بازی به‌جای پاور (گیمینگ).
 */
@Composable
private fun PowerEmblem(ac: Color, d: Dp, on: () -> Float, connecting: () -> Float, pad: () -> Float) {
    Canvas(Modifier.size(d)) {
        val onA = on()
        val conA = connecting()
        val r = size.minDimension / 2
        val c = center
        val u = 1.dp.toPx()
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .6f), Color.Transparent), c + Offset(0f, r * .25f), r * 1.3f), r * 1.3f, c + Offset(0f, r * .25f))
        // نور نشان: خاموش هیچ، در حال اتصال نیمه، وصل کامل؛ یک مقدار پیوسته
        val lit = (.55f * conA + onA).coerceAtMost(1f)
        if (lit > .01f) drawCircle(ac.copy(alpha = .22f * lit), r + 1.5f * u, c, style = Stroke(3f * u))
        // عدسی همیشه شیشه‌ی تیره می‌ماند (وصل: بی رنگ پر و بی سایه روی نشان)؛ فقط خود نشان روشن و نئونی می‌شود
        drawCircle(Brush.verticalGradient(listOf(lerp(K.BgMid, K.Frost, .24f), lerp(K.BgMid, Color.Black, .5f))), r, c)
        drawCircle(Brush.radialGradient(listOf(K.Frost.copy(alpha = .26f), Color.Transparent), Offset(c.x - r * .3f, c.y - r * .5f), r * .9f), r, c)
        if (lit > .01f) drawCircle(Brush.radialGradient(listOf(ac.copy(alpha = .20f * lit), ac.copy(alpha = .07f * lit), Color.Transparent), c, r), r, c)
        drawCircle(Brush.verticalGradient(listOf(lerp(K.Rim.copy(alpha = .35f), ac, .6f * lit), K.Rim.copy(alpha = .05f))), r - .5f * u, c, style = Stroke(u))
        // برق لبه‌ی شیشه: یک کمان روشن بالا و بازتاب کم‌رنگش پایین
        val rim = Offset(c.x - r + 1.4f * u, c.y - r + 1.4f * u)
        val box = Size((r - 1.4f * u) * 2, (r - 1.4f * u) * 2)
        drawArc(lerp(K.Rim, Color.White, .6f).copy(alpha = .38f + .22f * lit), 212f, 74f, false, rim, box, style = Stroke(1.1f * u, cap = StrokeCap.Round))
        drawArc(lerp(K.Rim, ac, .5f).copy(alpha = .14f + .22f * lit), 40f, 60f, false, rim, box, style = Stroke(u, cap = StrokeCap.Round))
        val ic = lerp(lerp(lerp(K.Frost, Color.White, .30f), ac, conA), lerp(ac, Color.White, .18f), onA)
        val glowC = ac.copy(alpha = .20f * onA)
        // پاور و دسته‌ی بازی با گذار نرم؛ وصل: نشان نئونی روشن با هاله‌ی نرم
        val game = pad()
        if (game < .99f) inset(size.width * .19f) {
            if (onA > .01f) iconPath("M12 3v9M17.7 6.3a8 8 0 1 1-11.4 0", glowC.copy(alpha = glowC.alpha * (1f - game)), 4.4f)
            iconPath("M12 3v9M17.7 6.3a8 8 0 1 1-11.4 0", ic.copy(alpha = ic.alpha * (1f - game)), 2.2f)
        }
        if (game > .01f) inset(size.width * .17f) {
            modeLogo(KMode.GAME, glowC.copy(alpha = glowC.alpha * game))
            modeLogo(KMode.GAME, ic.copy(alpha = ic.alpha * game))
        }
    }
}

/** قطر دکمه‌ی اتصال در طرح اصلی؛ اندازه‌ی واقعی با diameter از همین مقیاس می‌شود */
val OrbBase = 212.dp

/** دوره‌ی هر ضربان نوار قلب پینگ (ثانیه): پینگ کم آرام، پینگ بالا تند */
internal fun beatPeriod(ping: Long?): Float = if (ping == null || ping < 0) 1.15f else (1.25f - ping / 400f).coerceIn(.55f, 1.15f)

internal fun smooth(x: Float) = x * x * (3f - 2f * x)
