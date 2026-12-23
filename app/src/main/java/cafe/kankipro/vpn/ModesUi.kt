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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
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
 * یک حالت کنار دکمه‌ی اتصال: مرکز دایره دقیقاً وسط قاب (هم‌تراز با مرکز دکمه‌ی اتصال) و اسمش با فاصله‌ی [LABEL_GAP] زیر دایره، بی آن‌که
 * دایره را جابه‌جا کند. پهنایش هیچ‌وقت از جایی که ردیف می‌دهد بیشتر نمی‌شود (اسم بلند کمی کوچک می‌شود). off: پلن این حالت را ندارد (کم‌رنگ؛
 * لمسش فقط پیام می‌دهد). guide: اسم این دکمه برای نور آموزش.
 */
@Composable
fun ModeSlot(m: KMode, selected: Boolean, enabled: Boolean, size: Dp, off: Boolean, guide: String, onTap: (KMode) -> Unit, onLong: (KMode) -> Unit) {
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLong)
    val under = LABEL_GAP + LABEL_H
    Box(Modifier.fillMaxWidth().height(size + under * 2), contentAlignment = Alignment.Center) {
        // قاب نور آموزش: خود دکمه و اسم زیرش
        Box(Modifier.offset(y = under / 2).requiredSize(size + GLOW * 2, size + under).guideTarget(guide))
        Box(Modifier.alpha(if (off) .4f else 1f)) { ModeOrb(m, selected, enabled, size, { tap(it) }, { long(it) }) }
        // حالت فعال: کنار اسمش یک فلش کوچک رو به پایین، یعنی «دوباره بزن: سرورهایش باز می‌شود»
        val ink = if (selected) lerp(K.Gold, Color.White, .35f) else K.Sub
        Row(
            Modifier.align(Alignment.BottomCenter).height(LABEL_H).testTag("label_$guide")
                .then(if (selected) Modifier.pressable(enabled = enabled, onClick = { tap(m) }) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            T(m.title, size = 11.5.sp, color = ink, weight = if (selected) FontWeight.Black else FontWeight.Bold, maxLines = 1, fit = true, modifier = Modifier.weight(1f, fill = false))
            if (selected) { Spacer(Modifier.width(3.dp)); Canvas(Modifier.size(8.dp)) { iconPath("M4 8.5l8 8 8-8", ink, 3.4f) } }
        }
    }
}

/** اسم زیر دایره: فاصله‌اش از لبه‌ی دایره (بیرون از درخشش آن) و بلندی خودش؛ همان اندازه بالای دایره هم خالی است تا مرکزش وسط بماند */
private val LABEL_GAP = 10.dp
private val LABEL_H = 20.dp

/** درخشش حالت فعال تا این فاصله از لبه‌ی دایره */
private val GLOW = 6.dp

/**
 * دکمه‌ی گرد یک حالت، ثابت و بی چرخش: فعال: آیکون روشن، لبه‌ی تمیز رنگ تم و درخشش کم ([raisedCircle])؛ غیرفعال: شیشه‌ی تیره‌ی خاموش و
 * آیکون خاکستری. زدن: انتخاب، و وقتی انتخاب شده پنلش؛ نگه‌داشتن همیشه پنلش.
 */
@Composable
private fun ModeOrb(m: KMode, sel: Boolean, enabled: Boolean, d: Dp, tap: (KMode) -> Unit, long: (KMode) -> Unit) {
    val ac = K.Gold
    val selA by animateFloatAsState(if (sel) 1f else 0f, tween(300), label = "sel")
    val press = remember { Animatable(1f) }
    Box(
        Modifier.size(d + GLOW * 2).alpha(if (enabled) 1f else .5f)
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
        Box(Modifier.size(d).raisedCircle(ac, selA), contentAlignment = Alignment.Center) {
            ModeIcon(m, lerp(K.Sub, lerp(ac, Color.White, .15f), selA), d * .46f)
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
