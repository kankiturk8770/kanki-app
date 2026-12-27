package cafe.kankipro.vpn

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

// دو دکمه‌ی حالت کنار دکمه‌ی اتصال (پنل‌هایشان: SheetsUi.kt)

/** آیکون هر حالت (کشیده‌شده، بدون فایل تصویر) */
@Composable
fun ModeIcon(m: KMode, color: Color, size: Dp = D.Icon) {
    Canvas(Modifier.size(size)) { modeLogo(m, color) }
}

fun DrawScope.modeLogo(m: KMode, c: Color) {
    val w = size.width
    val sw = w * .085f
    val st = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (m) {
        KMode.GAME -> {
            // دسته‌ی بازی
            val body = Path().apply {
                moveTo(w * .28f, w * .28f); lineTo(w * .72f, w * .28f)
                cubicTo(w * .92f, w * .28f, w * .98f, w * .62f, w * .9f, w * .76f)
                cubicTo(w * .84f, w * .86f, w * .72f, w * .82f, w * .66f, w * .68f)
                lineTo(w * .34f, w * .68f)
                cubicTo(w * .28f, w * .82f, w * .16f, w * .86f, w * .1f, w * .76f)
                cubicTo(w * .02f, w * .62f, w * .08f, w * .28f, w * .28f, w * .28f); close()
            }
            drawPath(body, c, style = st)
            drawLine(c, Offset(w * .3f, w * .40f), Offset(w * .3f, w * .56f), sw, StrokeCap.Round)
            drawLine(c, Offset(w * .22f, w * .48f), Offset(w * .38f, w * .48f), sw, StrokeCap.Round)
            drawCircle(c, w * .05f, Offset(w * .66f, w * .42f))
            drawCircle(c, w * .05f, Offset(w * .76f, w * .53f))
        }
        KMode.FILTER -> {
            // سپر با یک موشک کوچک داخلش (پایدار روی شبکه‌ی محدود)
            val sh = Path().apply {
                moveTo(w * .5f, w * .05f); lineTo(w * .88f, w * .19f); lineTo(w * .88f, w * .48f)
                cubicTo(w * .88f, w * .72f, w * .72f, w * .88f, w * .5f, w * .96f)
                cubicTo(w * .28f, w * .88f, w * .12f, w * .72f, w * .12f, w * .48f); lineTo(w * .12f, w * .19f); close()
            }
            drawPath(sh, c, style = st)
            rotate(45f, Offset(w * .5f, w * .5f)) {
                val cx = w * .5f
                val rocket = Path().apply {
                    moveTo(cx, w * .25f)
                    quadraticTo(cx + w * .10f, w * .34f, cx + w * .08f, w * .58f)
                    lineTo(cx - w * .08f, w * .58f)
                    quadraticTo(cx - w * .10f, w * .34f, cx, w * .25f)
                    close()
                }
                drawPath(rocket, c)
                val finL = Path().apply { moveTo(cx - w * .08f, w * .48f); lineTo(cx - w * .15f, w * .62f); lineTo(cx - w * .08f, w * .58f); close() }
                val finR = Path().apply { moveTo(cx + w * .08f, w * .48f); lineTo(cx + w * .15f, w * .62f); lineTo(cx + w * .08f, w * .58f); close() }
                drawPath(finL, c)
                drawPath(finR, c)
                drawLine(c.copy(alpha = .7f), Offset(cx, w * .64f), Offset(cx, w * .72f), sw * .8f, StrokeCap.Round)
                drawCircle(Color.Black.copy(alpha = .55f), w * .035f, Offset(cx, w * .40f))
            }
        }
    }
}

/**
 * یک حالت کنار دکمه‌ی اتصال: مرکز دایره دقیقاً وسط قاب (هم‌تراز با مرکز دکمه‌ی اتصال) و اسمش با فاصله‌ی [LABEL_GAP] زیر دایره، بی آن‌که
 * دایره را جابه‌جا کند. پهنایش هیچ‌وقت از جایی که ردیف می‌دهد بیشتر نمی‌شود (اسم بلند کمی کوچک می‌شود). off: پلن این حالت را ندارد (کم‌رنگ؛
 * لمسش فقط پیام می‌دهد). guide: اسم این دکمه برای نور آموزش.
 *
 * live / connecting: تونل وصل است یا دارد وصل می‌شود. حالت همان تونل زنده دیده می‌شود (حلقه‌ی نور [liveRing] و نقطه‌ای که کنار اسمش می‌تپد) و
 * حالت دیگر، که تا قطع شدن قفل است، نرم کم‌رنگ می‌شود. هیچ‌کدام اندازه یا جای چیزی را عوض نمی‌کند.
 */
@Composable
fun ModeSlot(
    m: KMode, selected: Boolean, enabled: Boolean, size: Dp, off: Boolean, guide: String, onTap: (KMode) -> Unit, onLong: (KMode) -> Unit,
    live: Boolean = false, connecting: Boolean = false,
) {
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLong)
    val alive = animateFloatAsState(if (selected && (live || connecting)) 1f else 0f, lights(live || connecting), label = "modeLive")
    val lit by remember { derivedStateOf { alive.value > 0f } }
    // ساعت فقط تا وقتی حلقه دیده می‌شود هست؛ قطع: هیچ چیز این‌جا هر فریم دوباره کشیده نمی‌شود
    val clock = if (lit) motionTime() else null
    val shown = animateFloatAsState(if (selected) 1f else if (live) MODE_ASIDE else if (enabled) 1f else .5f, lights(live || connecting), label = "modeAside")
    val under = LABEL_GAP + LABEL_H
    Box(Modifier.fillMaxWidth().height(size + under * 2), contentAlignment = Alignment.Center) {
        // قاب نور آموزش: خود دکمه و اسم زیرش
        Box(Modifier.offset(y = under / 2).requiredSize(size + GLOW * 2, size + under).guideTarget(guide))
        Box(Modifier.graphicsLayer { alpha = if (off) minOf(.4f, shown.value) else shown.value }) {
            ModeOrb(m, selected, enabled, size, if (clock == null) Modifier else Modifier.liveRing(size, { alive.value }, clock), { tap(it) }, { long(it) })
        }
        // حالت فعال: اسمش در یک کپسول شیشه‌ای ظریف با فلش رو به پایین است، یعنی «دوباره بزن: سرورهایش باز می‌شود». جای کپسول و فلش در هر دو طرف
        // اسم همیشه هست، تا با انتخاب یا اتصال هیچ چیز جابه‌جا نشود و اسم درست زیر دایره بماند
        val open by animateFloatAsState(if (selected) 1f else 0f, tween(STATE_MS), label = "modeArrow")
        val ink = lerp(K.Sub, lerp(K.Gold, Color.White, .35f), open)
        Row(
            Modifier.align(Alignment.BottomCenter).height(LABEL_H).testTag("label_$guide")
                .then(if (selected) Modifier.pressable(enabled = enabled, onClick = { tap(m) }) else Modifier)
                .drawBehind { labelPill(open) }.padding(horizontal = LABEL_PAD),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(ARROW + ARROW_GAP).padding(start = 1.dp), contentAlignment = Alignment.CenterStart) {
                // خاموش: نقطه‌ی کم‌رنگ ثابت، مثل نقطه‌ی کپسول‌های وضعیت؛ زنده: به رنگ تم درمی‌آید و می‌تپد
                LiveDot(K.Sub, 4.dp) { open * .6f * (1f - alive.value) }
                if (clock != null) LiveDot(K.Gold, 4.dp) { alive.value * (.74f + .26f * sin(clock.value * 2.4f)) }
            }
            T(
                m.title, size = 11.5.sp, color = ink, weight = if (selected) FontWeight.Black else FontWeight.Bold, maxLines = 1, fit = true,
                // اسم حالت کنار رفته کمتر از دایره‌اش کم‌رنگ می‌شود، تا باز هم خوانده شود
                modifier = Modifier.weight(1f, fill = false).graphicsLayer { alpha = .5f + .5f * shown.value },
            )
            Spacer(Modifier.width(ARROW_GAP))
            Canvas(Modifier.size(ARROW).graphicsLayer { alpha = open }) { iconPath("M4 8.5l8 8 8-8", ink, 3.4f) }
        }
    }
}

/** اسم زیر دایره: فاصله‌اش از لبه‌ی دایره (بیرون از درخشش آن) و بلندی خودش؛ همان اندازه بالای دایره هم خالی است تا مرکزش وسط بماند */
private val LABEL_GAP = 10.dp
private val LABEL_H = 20.dp

/** جای خالی دو سر کپسول اسم */
private val LABEL_PAD = 4.dp

/** کپسول شیشه‌ای دور اسم حالت انتخاب‌شده: ته‌رنگ خیلی کم و یک لبه‌ی مویی، با پیدایی [open] */
private fun DrawScope.labelPill(open: Float) {
    if (open <= 0f) return
    val hair = 1.dp.toPx()
    val r = CornerRadius(size.height / 2)
    drawRoundRect(K.Gold.copy(alpha = .09f * open), cornerRadius = r)
    drawRoundRect(K.Gold.copy(alpha = .26f * open), Offset(hair / 2, hair / 2), Size(size.width - hair, size.height - hair), r, style = Stroke(hair))
}

/** فلش کنار اسم و فاصله‌اش */
private val ARROW = 8.dp
private val ARROW_GAP = 2.dp

/** درخشش حالت فعال تا این فاصله از لبه‌ی دایره */
private val GLOW = 6.dp

/** پیدایی حالتی که انتخاب نشده، تا وقتی تونل حالت دیگر وصل است */
private const val MODE_ASIDE = .38f

/**
 * حلقه‌ی نور حالت زنده دور دایره‌ای به قطر [d]: دو دنباله‌ی روبه‌روی هم با سر روشن که یک‌نواخت می‌چرخند. همه‌اش در همان حاشیه‌ی [GLOW] کشیده
 * می‌شود. [lit]: ۰ خاموش تا ۱؛ مثل [clock] فقط هنگام کشیدن خوانده می‌شود.
 */
private fun Modifier.liveRing(d: Dp, lit: () -> Float, clock: State<Float>): Modifier = drawWithCache {
    val u = 1.dp.toPx()
    val r = d.toPx() / 2 + GLOW.toPx() / 2
    val hot = lerp(K.Gold, Color.White, .45f)
    val tail = listOf(0f to Color.Transparent, .10f to Color.Transparent, .34f to K.Gold2.copy(alpha = .45f), .5f to hot)
    val sweep = Brush.sweepGradient(*(tail + tail.map { (at, c) -> at + .5f to c }).toTypedArray())
    onDrawBehind {
        val a = lit()
        val t = clock.value
        val beat = .82f + .18f * sin(t * 2.4f)
        rotate(t * 72f % 360f - 90f) {
            drawCircle(sweep, r, alpha = .30f * a * beat, style = Stroke(4.6f * u))
            drawCircle(sweep, r, alpha = a, style = Stroke(1.6f * u))
            for (side in listOf(-r, r)) {
                drawCircle(K.Gold, 2.8f * u, center + Offset(side, 0f), alpha = .35f * a * beat)
                drawCircle(hot, 1.5f * u, center + Offset(side, 0f), alpha = a)
            }
        }
    }
}

/**
 * دکمه‌ی گرد یک حالت: فعال: آیکون روشن، لبه‌ی تمیز رنگ تم و درخشش کم ([raisedCircle])؛ غیرفعال: همان شیشه‌ی هم‌ته‌رنگ تم، بی نور.
 * [ring]: حلقه‌ی نور تونل زنده ([liveRing]). زدن: انتخاب، و وقتی انتخاب شده پنلش؛ نگه‌داشتن همیشه پنلش.
 */
@Composable
private fun ModeOrb(m: KMode, sel: Boolean, enabled: Boolean, d: Dp, ring: Modifier, tap: (KMode) -> Unit, long: (KMode) -> Unit) {
    val ac = K.Gold
    val selA by animateFloatAsState(if (sel) 1f else 0f, tween(300), label = "sel")
    val press = remember { Animatable(1f) }
    Box(
        Modifier.size(d + GLOW * 2).graphicsLayer { scaleX = press.value; scaleY = press.value }
            .pointerInput(m, enabled) {
                if (enabled) detectTapGestures(
                    onPress = { press.animateTo(.92f, tween(80)); tryAwaitRelease(); press.animateTo(1f, spring(Spring.DampingRatioMediumBouncy)) },
                    onTap = { tap(m) },
                    onLongPress = { long(m) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(d).raisedCircle(ac, selA), contentAlignment = Alignment.Center) {
            ModeIcon(m, lerp(lerp(K.Sub, K.Frost, .45f), lerp(ac, Color.White, .15f), selA), d * .46f)
        }
        Box(Modifier.matchParentSize().then(ring))
    }
}
