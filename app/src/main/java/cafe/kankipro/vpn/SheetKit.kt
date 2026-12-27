package cafe.kankipro.vpn

import kotlin.math.sin
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// بدنه‌ی مشترک همه‌ی پنل‌های پایین صفحه: گیمینگ، ضد فیلتر و فهرست سریع سرورها

/** فاصله‌ی بالای پنل تا لبه‌ی امن بالای صفحه، وقتی کیبورد جایش را تنگ کرده */
private val SHEET_GAP = 12.dp
private val SHEET_R = 26.dp

/** سایه‌ی دور پنل تا این فاصله */
private val SHEET_LIFT = 14.dp

/** سهم پنل از بلندی صفحه: هیچ‌وقت کوتاه‌تر یا بلندتر از این نمی‌شود */
const val SHEET_MIN = .56f
const val SHEET_MAX = .76f

/** کشیدن پنل به پایین: با رد شدن از این سهم بلندی‌اش یا با این سرعت (dp بر ثانیه) بسته می‌شود، وگرنه با فنر برمی‌گردد */
private const val DISMISS_AT = .28f
private val DISMISS_SPEED = 900.dp

/** بلندی پنل برای محتوایی به بلندی [want] در صفحه‌ی [full] */
fun sheetHeight(full: Dp, want: Dp): Dp = want.coerceIn(full * SHEET_MIN, full * SHEET_MAX)

/** جابه‌جایی پنل زیر انگشت (پیکسل، فقط رو به پایین) */
@Stable
private class SheetDrag(private val scope: CoroutineScope, private val fling: Float) {
    var y by mutableFloatStateOf(0f)
        private set
    var height = 0f
    private var back: Job? = null

    /** چقدر از [d] واقعاً به کار رفت */
    fun by(d: Float): Float {
        back?.cancel()
        val next = (y + d).coerceAtLeast(0f)
        return (next - y).also { y = next }
    }

    fun release(speed: Float, dismiss: () -> Unit) {
        if (y > 0f && (speed > fling || y > height * DISMISS_AT && speed > -fling)) dismiss() else home(speed)
    }

    fun home(speed: Float = 0f) {
        back?.cancel()
        if (y > 0f) back = scope.launch { animate(y, 0f, speed, spring(dampingRatio = .86f, stiffness = 420f)) { v, _ -> y = v.coerceAtLeast(0f) } }
    }
}

/**
 * پنل پایین صفحه: شیشه‌ی تیره با دستگیره، سربرگ یک‌خطی ([icon]، عنوان، [actions] و ✕) و محتوا. زمینه‌اش یک‌تکه تا لبه‌ی واقعی نمایشگر، زیر دکمه‌های
 * گوشی، می‌رود و فقط محتوایش بالای آن‌ها می‌ایستد.
 * - صفحه‌ای که راه برگشت دارد ([back]) به‌جای نشان پنل، در شروع سربرگ «بازگشت» می‌گیرد و در پایان فقط ✕.
 * - صفحه‌ی دیگر همان پنل ([page]، مثل تنظیمات) سربرگ و محتوا را با هم ورق می‌زند ([pageTurn])؛ خود پنل مات سر جایش می‌ماند.
 * - با سر خوردن کامل به پایین بسته می‌شود، مات و بی محو شدن.
 * - بلندی‌اش از روی [want] (بلندترین فهرست پنل) یک بار معلوم می‌شود، پس با عوض کردن پروتکل یا فیلتر نمی‌پرد.
 * - با کشیدن دستگیره یا فهرستی که سر جای اولش است، لمس بیرون یا ✕ بسته می‌شود.
 * - با کیبورد بالا می‌آید و کوتاه می‌شود (محتوا خودش اسکرول دارد)؛ تا کیبورد باز است لمس بیرون فقط آن را می‌بندد و کشیدن خاموش است.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun GlassSheet(
    shown: MutableTransitionState<Boolean>, accent: Color, title: (page: Int) -> String, want: Dp, onClose: () -> Unit,
    icon: @Composable () -> Unit,
    actions: @Composable RowScope.(page: Int) -> Unit,
    page: Int = 0,
    back: (page: Int) -> (() -> Unit)? = { null },
    content: @Composable ColumnScope.(page: Int) -> Unit,
) {
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val ime = WindowInsets.ime
    val typing by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    val drag = remember { SheetDrag(scope, with(density) { DISMISS_SPEED.toPx() }) }
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(shown.targetState) { if (shown.targetState) drag.home() }
    // فهرست که به بالایش رسید، ادامه‌ی همان کشیدن خود پنل را پایین می‌برد
    val nested = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (drag.y > 0f && available.y < 0f && source == NestedScrollSource.UserInput) Offset(0f, drag.by(available.y)) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (available.y > 0f && source == NestedScrollSource.UserInput && !typing) Offset(0f, drag.by(available.y)) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (drag.y <= 0f) return Velocity.Zero
                drag.release(available.y) { close() }
                return available
            }
        }
    }
    val move = rememberTransition(shown, label = "sheet")
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val bars = SafeEdges
    // راهی که پنل می‌رود تا کامل از صفحه بیرون برود: بلندی خودش با سایه‌اش، و کیبورد اگر زیرش است
    val away: (Int) -> Int = { it + with(density) { SHEET_LIFT.roundToPx() } + ime.getBottom(density) }
    // پرده تا لبه‌ی نمایشگر می‌رود، پشت نوارهای سیستم هم؛ بلندی محتوای پنل سهمی از فضای بین همان نوارهاست
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val full = maxHeight - with(density) { (bars.getTop(this) + bars.getBottom(this)).toDp() }
        move.AnimatedVisibility({ it }, enter = fadeIn(tween(200)), exit = fadeOut(tween(220))) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { alpha = 1f - .75f * (drag.y / drag.height.coerceAtLeast(1f)).coerceIn(0f, 1f) }
                    .background(K.Veil.copy(alpha = .60f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { if (typing) focus.clearFocus() else onClose() },
            )
        }
        val under = D.S2 + with(density) { bars.getBottom(this).toDp() }
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(bars.only(WindowInsetsSides.Top)).imePadding().padding(top = SHEET_GAP), contentAlignment = Alignment.BottomCenter) {
            val room = maxHeight
            val h by animateDpAsState(sheetHeight(full, want), tween(260, easing = FastOutSlowInEasing), label = "sheetH")
            move.AnimatedVisibility(
                { it },
                enter = slideInVertically(tween(300, easing = FastOutSlowInEasing), away),
                exit = slideOutVertically(tween(240, easing = FastOutLinearInEasing), away),
            ) {
                val shape = RoundedCornerShape(topStart = SHEET_R, topEnd = SHEET_R)
                Column(
                    Modifier.testTag("sheet").fillMaxWidth().height(minOf(h + under, room))
                        .onSizeChanged { drag.height = it.height.toFloat() }
                        .graphicsLayer { translationY = drag.y }
                        .drawBehind { liftShadow(shape.createOutline(size, layoutDirection, this), SHEET_LIFT.toPx(), .7f) }
                        .clip(shape)
                        // پایینش هم ته‌رنگ خود تم است، نه سیاه: زیر دکمه‌های گوشی نوار جدایی دیده نمی‌شود
                        .background(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.Black, .22f).copy(alpha = .97f), K.BgBottom)))
                        .background(Brush.verticalGradient(listOf(accent.copy(alpha = .07f), Color.Transparent)))
                        .border(1.dp, Brush.verticalGradient(listOf(K.Frost.copy(alpha = .30f), K.Gold.copy(alpha = .10f), Color.Transparent)), shape)
                        // لمس جای خالی پنل به زیرش نمی‌رسد و کیبورد باز را می‌بندد (نه clickable: همه‌ی پنل را برای صفحه‌خوان یک تکه می‌کرد)
                        .pointerInput(Unit) { detectTapGestures { focus.clearFocus() } }
                        .nestedScroll(nested)
                        .windowInsetsPadding(bars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(start = D.PagePad, end = D.PagePad, bottom = D.S2),
                ) {
                    val grip = Modifier.fillMaxWidth().draggable(
                        rememberDraggableState { drag.by(it) }, Orientation.Vertical, enabled = !typing,
                        onDragStopped = { drag.release(it) { close() } },
                    )
                    Box(grip.height(18.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(38.dp, 4.dp).clip(CircleShape).background(K.Frost.copy(alpha = .34f)))
                    }
                    AnimatedContent(page, Modifier.weight(1f).fillMaxWidth(), transitionSpec = { pageTurn(rtl) }, label = "sheetPage") { p ->
                        Column(Modifier.fillMaxSize()) {
                            Row(grip.height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                                val goBack = back(p)
                                if (goBack != null) RoundIcon("بازگشت", SHEET_BTN, onClick = goBack) { Canvas(Modifier.size(13.dp)) { backArrow(K.Text) } }
                                else Box(Modifier.size(SHEET_BTN).softGlass(CircleShape, selected = true, tint = accent), contentAlignment = Alignment.Center) { icon() }
                                Spacer(Modifier.width(D.S2))
                                T(title(p), size = 16.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true, modifier = Modifier.weight(1f))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    actions(p)
                                    // «بستن» کمی جدا، پشت یک خط مویی: موقع زدن پینگ یا تنظیمات پنل ناخواسته بسته نمی‌شود
                                    if (goBack == null) Box(Modifier.padding(horizontal = D.S1).size(1.dp, 18.dp).background(K.Rim.copy(alpha = .16f)))
                                    RoundIcon("بستن", SHEET_BTN, onClick = onClose) { Canvas(Modifier.size(12.dp)) { crossIcon(K.Text) } }
                                }
                            }
                            Spacer(Modifier.height(D.S2))
                            content(p)
                        }
                    }
                }
            }
        }
    }
}

/** دکمه‌های سربرگ پنل */
val SHEET_BTN = 34.dp

/** بلندی بخش ثابت پنل: دستگیره، سربرگ و فاصله‌ها */
val SHEET_HEAD = 18.dp + 44.dp + D.S2

/** پینگ گرفتن دوباره‌ی همه‌ی سرورها: یک سرعت‌سنج که تا تمام شدن سنجش عقربه‌اش نرم می‌رود و برمی‌گردد، بعد سر جایش می‌نشیند */
@Composable
fun RefreshPings(busy: Boolean, onClick: () -> Unit) {
    val sweep by animateFloatAsState(if (busy) 1f else 0f, tween(350), label = "gauge")
    val clock = if (busy) motionTime() else null
    val last = remember { floatArrayOf(GAUGE_REST) }
    RoundIcon("پینگ دوباره", SHEET_BTN, onClick = { if (!busy) onClick() }) {
        Canvas(Modifier.size(19.dp)) {
            clock?.let { last[0] = .5f + .42f * sin(it.value * 4.2f) }
            gaugeIcon(lerp(K.Text, K.Gold, sweep), GAUGE_REST + (last[0] - GAUGE_REST) * sweep)
        }
    }
}

// ------------------------------------------------------------------ آیکون‌های سربرگ پنل

/** ✕ */
fun DrawScope.crossIcon(c: Color) {
    val w = size.width
    drawLine(c, Offset(0f, 0f), Offset(w, w), w * .16f, StrokeCap.Round)
    drawLine(c, Offset(w, 0f), Offset(0f, w), w * .16f, StrokeCap.Round)
}

/** چرخ‌دنده‌ی تنظیمات (بی متن) */
fun DrawScope.gearIcon(c: Color) {
    val w = size.minDimension
    val ctr = center
    val teeth = 8
    for (i in 0 until teeth) {
        rotate(i * 360f / teeth, ctr) {
            drawRoundRect(c, Offset(ctr.x - w * .09f, ctr.y - w * .5f), Size(w * .18f, w * .26f), CornerRadius(w * .04f))
        }
    }
    drawCircle(c, w * .33f, ctr)
    drawCircle(Color.Black.copy(alpha = .55f), w * .14f, ctr)
}

/** فلش «بازگشت»: رو به جهت خواندن (در فارسی به راست) */
fun DrawScope.backArrow(c: Color) {
    val w = size.minDimension
    val rtl = layoutDirection == LayoutDirection.Rtl
    val tip = if (rtl) w * .85f else w * .15f
    val tail = if (rtl) w * .15f else w * .85f
    val k = w * .17f
    drawLine(c, Offset(tail, w / 2), Offset(tip, w / 2), k, StrokeCap.Round)
    drawLine(c, Offset(tip, w / 2), Offset((tip + tail) / 2, w * .18f), k, StrokeCap.Round)
    drawLine(c, Offset(tip, w / 2), Offset((tip + tail) / 2, w * .82f), k, StrokeCap.Round)
}
