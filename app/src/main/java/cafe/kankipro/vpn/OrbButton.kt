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

/** بیرونی‌ترین حلقه و هاله‌ی دکمه‌ی اتصال، نسبت به شعاعش: هیچ چیزی از دکمه بیرون از این کشیده نمی‌شود */
internal const val RING_REACH = 1.10f

/** حلقه و هاله‌ی دکمه‌ای به قطر [orb] تا این اندازه از لبه‌ی خودش بیرون می‌زند */
internal fun orbReach(orb: Dp): Dp = orb / 2 * (RING_REACH - 1f)

/** تکان لمس دکمه (dp): کمتر از آن که حلقه‌ها به دو حالت کناری نزدیک شوند */
private const val SHAKE = 2f

/**
 * دکمه‌ی اتصال: چند حلقه‌ی نازک هم‌مرکز روی شیشه‌ی تیره، یک شیار که وضعیت رویش دیده می‌شود، و وسطش گنبد گود با نشان پاور، اسم حالت و
 * زمان اتصال. خاموش: شیار خالی و دکمه بی‌نور؛ در حال اتصال: یک گرادیان مخروطی دور شیار می‌چرخد؛ وصل: سه کمان آرام (گیمینگ: سه نور با
 * دنباله) و هاله‌ی باریکی که نرم نفس می‌کشد، و وسطش زمان اتصال و «لمس برای قطع»؛ در حال قطع: همه خاموش می‌شوند. خود گنبد هیچ‌وقت رنگی و پر نمی‌شود.
 */
@Composable
fun OrbButton(ui: HomeUi, color: Color, enabled: Boolean, diameter: Dp = OrbBase, onClick: () -> Unit) {
    val on = ui.vstate == VState.ON
    val connecting = ui.vstate == VState.CONNECTING
    val clock = motionTime()
    val onA by animateFloatAsState(if (on) 1f else 0f, tween(600), label = "on")
    val conA by animateFloatAsState(if (connecting) 1f else 0f, tween(300), label = "con")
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
                            SHAKE at 40; -SHAKE at 100; SHAKE * .6f at 160; -SHAKE * .4f at 220; SHAKE * .2f at 270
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
            // ---- هاله‌ی پشت دکمه: خاموش تقریباً هیچ؛ وصل آرام نفس می‌کشد (گیمینگ تندتر، با گذار نرم بین دو)
            val breathe = (.5f + .5f * sin(t * 1.7f)) * (1f - gameA) + (.5f + .5f * sin(t * 3.4f)) * gameA
            val haloA = .12f + .20f * conA + onA * (.42f + .30f * breathe)
            val reach = r * RING_REACH
            drawCircle(
                Brush.radialGradient(.88f to ac.copy(alpha = .50f * haloA), .95f to ac.copy(alpha = .16f * haloA), 1f to Color.Transparent, center = c, radius = reach),
                reach, c,
            )
            // ---- سایه‌ی عمیق زیر دکمه
            val sc = c + Offset(0f, r * .06f)
            drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .65f), Color.Transparent), sc, r * 1.04f), r * 1.04f, sc)
            // ---- صفحه‌ی شیشه‌ای تیره و حلقه‌های نازک هم‌مرکز
            drawCircle(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.White, .10f), lerp(K.BgMid, Color.Black, .42f)), startY = c.y - r, endY = c.y + r), r, c)
            drawCircle(Brush.verticalGradient(listOf(K.Rim.copy(alpha = .30f), K.Rim.copy(alpha = .05f)), startY = c.y - r, endY = c.y + r), r - .5f * u, c, style = Stroke(u))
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
            val ac2 = K.Gold2
            // ---- در حال اتصال: گرادیان مخروطی با یک سر روشن که نرم دور شیار می‌چرخد
            if (conA > .01f) rotate(t * 210f % 360f - 90f, c) {
                val sweep = Brush.sweepGradient(0f to Color.Transparent, .30f to ac2.copy(alpha = .10f), .75f to ac.copy(alpha = .75f), 1f to lerp(ac, Color.White, .55f), center = c)
                drawCircle(sweep, sr, c, alpha = .28f * conA, style = Stroke(sw * 1.5f))
                drawCircle(sweep, sr, c, alpha = conA, style = Stroke(sw * .62f))
                drawCircle(lerp(ac, Color.White, .55f).copy(alpha = conA), sw * .31f, Offset(c.x + sr, c.y))
            }
            // ---- وصل (عادی): سه کمان جدا (هر کدام ۶۵ درجه، فاصله‌ی برابر)، نئونی دورنگ (رنگ اصلی تا رنگ دوم تم)، خیلی آرام می‌چرخند
            val arcA = onA * (1f - gameA)
            if (arcA > .01f) {
                val arcBrush = Brush.sweepGradient(listOf(lerp(ac, Color.White, .12f), ac2, lerp(ac, Color.White, .12f)), c)
                for (k in 0 until 3) {
                    val st = t * 9f + k * 120f - 90f
                    drawArc(ac.copy(alpha = (.12f + .12f * breathe) * arcA), st, 65f, false, tl, sz, style = Stroke(sw * 1.35f, cap = StrokeCap.Round))
                    drawArc(arcBrush, st, 65f, false, tl, sz, alpha = arcA, style = Stroke(sw * .48f, cap = StrokeCap.Round))
                }
            }
            // ---- وصل (گیمینگ): سه نقطه‌ی نور با دنباله (دنباله از رنگ دوم به رنگ اصلی)، روی همان حلقه می‌چرخند
            val cometA = onA * gameA
            if (cometA > .01f) {
                val rot = t * 70f % 360f
                val tw = sw * .46f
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
            // ---- گنبد گود وسط: بالا تیره (سایه‌ی لبه رویش)، پایین کمی روشن
            val dr = r * DOME
            drawCircle(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.Black, .62f), lerp(K.BgMid, Color.White, .055f)), startY = c.y - dr, endY = c.y + dr), dr, c)
            drawCircle(Brush.radialGradient(.62f to Color.Transparent, 1f to Color.Black.copy(alpha = .42f), center = c + Offset(0f, dr * .10f), radius = dr * 1.08f), dr, c)
            drawCircle(Brush.radialGradient(listOf(ac.copy(alpha = .05f + .05f * onA + .06f * conA), Color.Transparent), Offset(c.x, c.y + dr * .9f), dr * 1.2f), dr, c)
            drawCircle(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .5f), K.Rim.copy(alpha = .22f)), startY = c.y - dr, endY = c.y + dr), dr, c, style = Stroke(1.1f * u))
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
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .10f * fade), Color.Transparent), c, dr), dr, c)
                drawCircle(ac.copy(alpha = .14f * fade), rr, c, style = Stroke(rw))
                drawCircle(lerp(ac, Color.White, .4f).copy(alpha = .5f * fade), rr, c, style = Stroke((1.4f * fade + .6f) * u))
            }
        }
        // ---- وسط گنبد: نشان پاور و اسم حالت؛ وصل: زمان اتصال و «لمس برای قطع». همه داخل گنبد، دور از لبه‌ی نورانی‌اش
        val k = s.coerceAtMost(1.1f)
        Column(Modifier.width(diameter * TEXT_W), horizontalAlignment = Alignment.CenterHorizontally) {
            PowerEmblem(ui.vstate, ac, 32.dp * s, gameA)
            Spacer(Modifier.height(4.dp * s))
            if (on) {
                ClockT(ui.elapsedSec ?: 0L, (19f * k).coerceAtLeast(13f).sp, K.Text)
                OrbHint("لمس برای قطع", k)
            } else {
                val (title, sub) = when (ui.vstate) {
                    VState.CONNECTING -> ui.link.pill to "لمس برای لغو"
                    VState.DISCONNECTING -> ui.link.pill to "لحظه‌ای صبر کنید"
                    else -> (if (LangState.en) "Connect" else "اتصال") to ui.mode.title
                }
                T(title, size = ((if (ui.busy) 15f else 20f) * k).coerceAtLeast(11f).sp, color = if (connecting) ac else K.Text, weight = FontWeight.Black, shadow = if (connecting) glow(ac, 10f) else null, maxLines = 1, fit = true)
                OrbHint(sub, k)
            }
        }
    }
}

/** خط کوچک زیر اسم حالت یا زمان: نقره‌ای خوانا روی گنبد تیره، روی گوشی کوچک هم ریز نمی‌شود؛ اگر جا نشد کمی کوچک می‌شود، بیرون نمی‌زند */
@Composable
private fun OrbHint(text: String, k: Float) =
    T(text, size = (12f * k).coerceAtLeast(9.5f).sp, color = lerp(K.Sub, Color.White, .35f), weight = FontWeight.Bold, maxLines = 1, fit = true)

/** شعاع گنبد وسط و پهنای نوشته‌های داخلش، نسبت به شعاع و قطر دکمه: نوشته در پایین گنبد هم از لبه‌ی گرد آن دور می‌ماند */
internal const val DOME = .66f
private const val TEXT_W = .50f

/**
 * نشان پاور وسط دکمه‌ی اتصال (۱.۳۲، به‌جای کلید): عدسی شیشه‌ای کوچک. خاموش خاکستری؛ در حال اتصال و وصل
 * آیکون به رنگ اتصال در می‌آید.
 */
@Composable
private fun PowerEmblem(state: VState, ac: Color, d: Dp, gameA: Float = 0f) {
    val onA by animateFloatAsState(if (state == VState.ON) 1f else 0f, tween(450), label = "pwOn")
    val conA by animateFloatAsState(if (state == VState.CONNECTING) 1f else 0f, tween(250), label = "pwCon")
    Canvas(Modifier.size(d)) {
        val r = size.minDimension / 2
        val c = center
        val u = 1.dp.toPx()
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .6f), Color.Transparent), c + Offset(0f, r * .25f), r * 1.3f), r * 1.3f, c + Offset(0f, r * .25f))
        if (onA > .01f) drawCircle(ac.copy(alpha = .22f * onA), r + 1.5f * u, c, style = Stroke(3f * u))
        // عدسی همیشه شیشه‌ی تیره می‌ماند (وصل: بی رنگ پر و بی سایه روی نشان)؛ فقط خود نشان روشن و نئونی می‌شود
        drawCircle(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.White, .16f), lerp(K.BgMid, Color.Black, .5f))), r, c)
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .22f), Color.Transparent), Offset(c.x - r * .3f, c.y - r * .5f), r * .9f), r, c)
        drawCircle(Brush.verticalGradient(listOf(lerp(K.Rim.copy(alpha = .35f), ac, .6f * onA), K.Rim.copy(alpha = .05f))), r - .5f * u, c, style = Stroke(u))
        val ic = lerp(lerp(K.Sub, ac, conA), lerp(ac, Color.White, .18f), onA)
        val glowC = ac.copy(alpha = .20f * onA)
        // پاور و دسته‌ی بازی با گذار نرم (گیمینگ: دسته‌ی بازی؛ بقیه: پاور)؛ وصل: نشان نئونی روشن با هاله‌ی نرم
        val pad = if (state == VState.ON) gameA else 0f
        if (pad < .99f) inset(size.width * .19f) {
            if (onA > .01f) iconPath("M12 3v9M17.7 6.3a8 8 0 1 1-11.4 0", glowC.copy(alpha = glowC.alpha * (1f - pad)), 4.4f)
            iconPath("M12 3v9M17.7 6.3a8 8 0 1 1-11.4 0", ic.copy(alpha = ic.alpha * (1f - pad)), 2.2f)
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
