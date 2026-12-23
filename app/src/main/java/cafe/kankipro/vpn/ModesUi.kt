package cafe.kankipro.vpn

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// دو دکمه‌ی حالت کنار دکمه‌ی اتصال و رنگ هر حالت و پروتکل (پنل‌هایشان: SheetsUi.kt)

/** رنگ اختصاصی هر حالت برای حلقه و نور دکمه‌ی اتصال؛ از تم  */
fun modeColor(m: KMode): Color = when (m) {
    KMode.GAME -> ThemeState.current.modeGame
    KMode.FILTER -> ThemeState.current.modeAnti
}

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
 * یک حالت کنار دکمه‌ی اتصال: مرکز دایره دقیقاً وسط قاب (هم‌تراز با مرکز دکمه‌ی اتصال) و اسمش زیر دایره، بی آن‌که دایره را
 * جابه‌جا کند. off: پلن این حالت را ندارد (کم‌رنگ؛ لمسش فقط پیام می‌دهد). guide: اسم این دکمه برای نور آموزش.
 */
@Composable
fun ModeSlot(m: KMode, selected: Boolean, enabled: Boolean, size: Dp, off: Boolean, guide: String, onTap: (KMode) -> Unit, onLong: (KMode) -> Unit) {
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLong)
    Box(Modifier.size(width = MODE_LABEL_W, height = size + MODE_LABEL_ROOM * 2), contentAlignment = Alignment.Center) {
        // قاب نور آموزش: دایره‌ای دور خود دکمه و اسم زیرش (لبه‌اش از روی اسم رد نشود)
        Box(Modifier.offset(y = 9.dp).requiredSize(size + 32.dp).guideTarget(guide))
        Box(Modifier.alpha(if (off) .4f else 1f)) { ModeOrb(m, selected, enabled, size, { tap(it) }, { long(it) }) }
        // حالت فعال: اسمش یک قرص کوچک با نشان فهرست است، یعنی «دوباره بزن: سرورهایش باز می‌شود»
        Row(
            Modifier.align(Alignment.BottomCenter).height(22.dp)
                .then(if (selected) Modifier.softGlass(CircleShape, selected = true).pressable(enabled = enabled, onClick = { tap(m) }).padding(horizontal = D.S2) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            T(m.title, size = 11.5.sp, color = if (selected) lerp(K.Gold, Color.White, .35f) else K.Sub, weight = if (selected) FontWeight.Black else FontWeight.Bold, maxLines = 1, fit = true, modifier = Modifier.weight(1f, fill = false))
            if (selected) { Spacer(Modifier.width(4.dp)); Canvas(Modifier.size(11.dp)) { listGlyph(lerp(K.Gold, Color.White, .35f)) } }
        }
    }
}

/** فهرست سرورها: سه خط و فلش رو به پایین */
private fun DrawScope.listGlyph(c: Color) {
    iconPath("M3 5.5h18M3 11.5h9M3 17.5h9", c, 2.6f)
    iconPath("M14.6 13.6 18 17l3.4-3.4", c, 2.6f)
}

/** پهنای خانه‌ی هر حالت و جای اسم زیر دایره (همان اندازه بالای دایره هم، تا مرکز دایره وسط بماند) */
private val MODE_LABEL_W = 88.dp
private val MODE_LABEL_ROOM = 28.dp

/**
 * دکمه‌ی گرد یک حالت: شیشه‌ی تمیز و تاریک (حالت فعال هم هیچ ته‌رنگی روی دکمه نمی‌گیرد) با آیکون به رنگ تم. حالت فعال: دو
 * نقطه‌ی نور با دنباله‌ی ظریف، ۱۸۰ درجه از هم، کمی بیرون از لبه آرام دورش می‌چرخند. زدن: انتخاب، و وقتی انتخاب شده پنلش؛ نگه‌داشتن همیشه پنلش.
 */
@Composable
private fun ModeOrb(m: KMode, sel: Boolean, enabled: Boolean, d: Dp, tap: (KMode) -> Unit, long: (KMode) -> Unit) {
    val ac = K.Gold
    val selA by animateFloatAsState(if (sel) 1f else 0f, tween(300), label = "sel")
    val press = remember { Animatable(1f) }
    val clock = motionTime()
    Box(
        Modifier.size(d + 24.dp).alpha(if (enabled) 1f else .5f)
            .graphicsLayer { scaleX = press.value; scaleY = press.value }
            .pointerInput(m, enabled) {
                if (enabled) detectTapGestures(
                    onPress = { press.animateTo(.92f, tween(80)); tryAwaitRelease(); press.animateTo(1f, spring(Spring.DampingRatioMediumBouncy)) },
                    onTap = { tap(m) },
                    onLongPress = { long(m) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (selA > .01f) Canvas(Modifier.fillMaxSize()) {
            // ۴dp فاصله از لبه‌ی دکمه تا لبه‌ی دنباله
            val tw = 2.2.dp.toPx()
            val r = d.toPx() / 2 + 4.dp.toPx() + tw / 2
            val tl = Offset(center.x - r, center.y - r)
            val sz = Size(r * 2, r * 2)
            drawCircle(ac.copy(alpha = .22f * selA), r, center, style = Stroke(1.dp.toPx()))
            val rot = clock.value * 42f % 360f
            for (k in 0 until 2) {
                val headDeg = rot + k * 180f
                // دنباله: چند تکه‌ی باریک که رو به سر پررنگ می‌شوند (بدون محو پهن)
                val n = 10
                for (i in 0 until n) {
                    val f = (i + 1f) / n
                    drawArc(lerp(ac, Color.White, .1f).copy(alpha = selA * (.35f + .65f * f)), headDeg - 70f + 70f * i / n, 70f / n + .5f, false, tl, sz, style = Stroke(tw * (.5f + .5f * f), cap = StrokeCap.Round))
                }
                val rad = Math.toRadians(headDeg.toDouble())
                val hp = Offset(center.x + r * kotlin.math.cos(rad).toFloat(), center.y + r * kotlin.math.sin(rad).toFloat())
                drawCircle(Color.Black.copy(alpha = .55f * selA), 4.dp.toPx(), hp)
                drawCircle(lerp(ac, Color.White, .15f).copy(alpha = selA), 3.2.dp.toPx(), hp)
                drawCircle(Color.White.copy(alpha = selA), 1.5.dp.toPx(), hp)
            }
        }
        Box(Modifier.size(d).raisedCircle(ac, 0f), contentAlignment = Alignment.Center) {
            // ۱.۴۶: آیکون خاموش هم کامل و روشن (نه کم‌رنگ و شسته)
            ModeIcon(m, if (sel) ac else lerp(ac, Color.White, .22f), d * .46f)
        }
    }
}

/** رنگ هر پروتکل (حلقه و هاله‌ی دکمه‌ی اتصال، کارت‌ها)؛ همه از تُن‌های همان تم، تا کنار هم یکدست بمانند */
fun protoColor(p: String?): Color = when (p) {
    "amneziawg", "amneziawg-direct" -> ThemeState.current.modeAnti
    "wireguard" -> ThemeState.current.protoWg
    "hysteria2" -> ThemeState.current.connected
    "xray" -> K.Gold
    else -> K.Gold
}

fun familyColor(f: String): Color = when (f) {
    "hysteria2" -> protoColor("hysteria2")
    "amnezia" -> protoColor("amneziawg")
    "xray" -> protoColor("xray")
    else -> protoColor("wireguard")
}
