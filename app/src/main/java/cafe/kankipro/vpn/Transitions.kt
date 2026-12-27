package cafe.kankipro.vpn

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.flow.first

// گذرهای مشترک برنامه. بین صفحه‌های اصلی گذر پیوسته است و هیچ فریمی خالی نیست؛ یک نوشته هم با یک حرکت پیوسته جایش را می‌دهد ([Roll]).

/** گذر پیوسته بین صفحه‌های اصلی (ورود، فعال شدن، خانه) روی زمینه‌ی مشترک تم */
const val STAGE_MS = 280

/** صفحه‌ای که با محو شدن کمی کوچک می‌شود، تا این اندازه */
private const val STAGE_SHRINK = .96f

/** صفحه کامل پیدا شده و گذری در جریان نیست؛ کارهای سنگین پشت صحنه تا آن موقع صبر می‌کنند تا گذر نلرزد */
val LocalSettled = compositionLocalOf<() -> Boolean> { { true } }

/** محو شدن صفحه‌ی شروع از روی صفحه‌ی آماده */
private const val CURTAIN_MS = 270

/**
 * صفحه‌ی مات [cover] روی [content] که از همان فریم اول زیرش ساخته و کشیده شده: با تمام شدن کارش ([down] = false) فقط خودش محو می‌شود، پس هیچ فریم
 * خالی بین دو صفحه نیست. تا وقتی پایین است صفحه‌ی زیرش نه انیمیشن دارد ([LocalShown])، نه لمس، نه خوانده می‌شود (صفحه‌خوان)؛ کارهای سنگینش هم
 * تا رفتن کامل پرده صبر می‌کنند ([LocalSettled]).
 */
@Composable
fun Curtain(down: Boolean, cover: @Composable () -> Unit, content: @Composable () -> Unit) {
    val seen = remember { Animatable(if (down) 1f else 0f) }
    LaunchedEffect(down) { seen.animateTo(if (down) 1f else 0f, tween(CURTAIN_MS, easing = FastOutSlowInEasing)) }
    val gone by remember { derivedStateOf { seen.value <= 0f } }
    val settled = remember { { seen.value <= 0f } }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalSettled provides settled, LocalShown provides !down) {
            Box(Modifier.fillMaxSize().readable(!down)) { content() }
        }
        if (!gone) Box(Modifier.fillMaxSize().touchable(false).graphicsLayer { alpha = seen.value }) { cover() }
    }
}

/** یک صفحه‌ی [StageFade]؛ [seen]: چقدرش الان دیده می‌شود، [from]: این مقدار در شروع گذر جاری */
private class StageLayer<S>(val stage: S, at: Float) {
    var seen by mutableFloatStateOf(at)
    var from = at
}

/**
 * گذر پیوسته بین صفحه‌های اصلی: صفحه‌ی تازه اول نادیدنی ساخته می‌شود و صفحه‌ی قبلی تا آن موقع کامل سر جایش است (پس ساختن صفحه‌ی سنگین خانه گذر را
 * نمی‌لرزاند)؛ بعد یکی به همان اندازه پیدا می‌شود که دیگری محو. هیچ فریمی خالی نیست. مقصد که وسط راه عوض شود، گذر از همان‌جا که هست ادامه می‌یابد.
 * [shrinks]: صفحه‌ای که با گذر کمی کوچک هم می‌شود.
 */
@Composable
fun <S> StageFade(target: S, shrinks: (S) -> Boolean = { false }, content: @Composable (S) -> Unit) {
    val layers = remember { mutableStateListOf(StageLayer(target, 1f)) }
    if (layers.none { it.stage == target }) layers.add(StageLayer(target, 0f))
    LaunchedEffect(target) {
        val top = layers.first { it.stage == target }
        if (top.seen < 1f) {
            repeat(2) { withFrameNanos { } }
            layers.forEach { it.from = it.seen }
            animate(0f, 1f, animationSpec = tween(STAGE_MS, easing = FastOutSlowInEasing)) { k, _ ->
                layers.forEach { it.seen = if (it === top) it.from + (1f - it.from) * k else it.from * (1f - k) }
            }
        }
        layers.removeAll { it !== top }
    }
    val outer = LocalSettled.current
    for (l in layers) key(l.stage) {
        val here = l.stage == target
        val settled = remember(outer, l) { { outer() && l.seen >= 1f } }
        Box(
            Modifier.fillMaxSize().touchable(here).readable(here).graphicsLayer {
                alpha = l.seen
                if (shrinks(l.stage)) {
                    scaleX = STAGE_SHRINK + (1f - STAGE_SHRINK) * l.seen
                    scaleY = scaleX
                }
            },
        ) { CompositionLocalProvider(LocalSettled provides settled) { content(l.stage) } }
    }
}

/** چیزی که دارد می‌رود ([on] = false) دیگر لمس نمی‌شود */
fun Modifier.touchable(on: Boolean): Modifier = if (on) this else pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}

/**
 * چیزی که دیده نمی‌شود یا دارد می‌رود ([on] = false) برای صفحه‌خوان هم نیست. همیشه با همین تابع، نه با `if` وسط چیدمان: زیر یک `key` همان شرط کل محتوا
 * را از نو می‌ساخت، و مثلاً صفحه‌ی ورودی که داشت محو می‌شد کد نوشته‌شده‌اش را از دست می‌داد.
 */
fun Modifier.readable(on: Boolean): Modifier = if (on) this else clearAndSetSemantics { }

/** پیدا، یا هنوز وسط پیدا یا محو شدن */
private val MutableTransitionState<Boolean>.here: Boolean get() = currentState || targetState || !isIdle

@Composable
private fun rememberVisible(visible: Boolean): MutableTransitionState<Boolean> =
    remember { MutableTransitionState(false) }.also { it.targetState = visible }

/** پنل باز یا در حال بسته شدن: تا پایان انیمیشن بسته شدن ساخته می‌ماند و بعد از آن هیچ چیزش محاسبه نمی‌شود */
@Composable
fun Lingering(visible: Boolean, content: @Composable (MutableTransitionState<Boolean>) -> Unit) {
    val shown = rememberVisible(visible)
    if (shown.here) content(shown)
}

/**
 * چیزی که روی همه‌ی صفحه می‌آید (پرسش، کارت، فهرست برنامه‌ها): نرم پیدا و محو می‌شود، نه در یک فریم، و وقتی دارد می‌رود دیگر لمس نمی‌شود.
 * [onGone]: بعد از پایان کامل محو شدنش.
 */
@Composable
fun Overlay(visible: Boolean, onGone: () -> Unit = {}, content: @Composable AnimatedVisibilityScope.() -> Unit) {
    val shown = rememberVisible(visible)
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(visible) {
        if (visible) return@LaunchedEffect
        snapshotFlow { shown.here }.first { !it }
        gone()
    }
    if (shown.here) AnimatedVisibility(
        shown, enter = fadeIn(tween(OVERLAY_IN_MS, easing = LinearOutSlowInEasing)), exit = fadeOut(tween(OVERLAY_OUT_MS, easing = FastOutLinearInEasing)),
    ) { Box(Modifier.fillMaxSize().touchable(visible)) { content() } }
}

/** کارت وسط یک [Overlay]: از کمی کوچک‌تر نرم به اندازه‌اش می‌رسد و موقع رفتن کمی جمع می‌شود؛ زمینه‌ی تیره‌ی پشتش فقط پیدا و محو می‌شود */
@Composable
fun Modifier.cardPop(scope: AnimatedVisibilityScope): Modifier = with(scope) {
    this@cardPop.animateEnterExit(
        enter = scaleIn(tween(CARD_IN_MS, easing = FastOutSlowInEasing), initialScale = .94f) + fadeIn(tween(CARD_IN_MS - 40)),
        exit = scaleOut(tween(OVERLAY_OUT_MS, easing = FastOutLinearInEasing), targetScale = .95f) + fadeOut(tween(OVERLAY_OUT_MS)),
    )
}

private const val CARD_IN_MS = 220

private const val OVERLAY_IN_MS = 200
private const val OVERLAY_OUT_MS = 160

/** آخرین مقداری که واقعاً بود: چیزی که دارد محو می‌شود وسط راه خالی نمی‌شود */
@Composable
fun <T : Any> rememberLast(now: T?): T? {
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    return now ?: last
}

/** چیزی که جایش همیشه هست ولی خودش گاهی نیست: نرم پیدا و محو می‌شود و چیز دیگری را جابه‌جا نمی‌کند */
@Composable
fun Appear(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    AnimatedVisibility(visible, modifier, enter = fadeIn(stateTween()), exit = fadeOut(stateTween())) { content() }

/**
 * تنها راه عوض شدن یک نوشته‌ی یک‌خطی سر جای خودش (کپسول IP، وضعیت و اسم سرور، دکمه‌ی وسط، عددهای زنده، پیام کوتاه خانه): تازه از لبه‌ی پایین قاب بالا
 * می‌آید و قبلی را از بالای آن بیرون می‌برد. هر دو با یک ساعت و درست به اندازه‌ی بلندی قاب می‌روند، پس در هر فریم زیر هم‌اند، نه روی هم، و قاب
 * هیچ لحظه‌ای خالی نیست. اندازه‌ی قاب هم در همان زمان به نوشته‌ی تازه می‌رسد. [align]: لبه‌ای که هر دو به آن چسبیده‌اند.
 */
@Composable
fun <S> Roll(target: S, modifier: Modifier = Modifier, label: String, align: Alignment = Alignment.TopStart, content: @Composable (S) -> Unit) =
    AnimatedContent(target, modifier, transitionSpec = { roll() }, contentAlignment = align, label = label) { content(it) }

/** هر دو یک خط کامل می‌روند: با راه کوتاه‌تر (مثلاً یک‌سوم خط) تازه و قبلی چند فریم روی هم خوانده می‌شوند */
private fun roll(): ContentTransform = ContentTransform(
    fadeIn(tween(ROLL_MS, easing = FastOutSlowInEasing)) + slideInVertically(tween(ROLL_MS, easing = FastOutSlowInEasing)) { it },
    fadeOut(tween(ROLL_OUT_MS)) + slideOutVertically(tween(ROLL_MS, easing = FastOutSlowInEasing)) { -it },
    sizeTransform = SizeTransform(clip = true) { _, _ -> tween(ROLL_MS, easing = FastOutSlowInEasing) },
)

internal const val ROLL_MS = 150
private const val ROLL_OUT_MS = 100

/** یک بخش کامل (فهرست، جای پینگ و سرعت) در قاب ثابت خودش جایش را به بخش دیگری می‌دهد: اولی محو می‌شود، بعد دومی می‌آید */
@Composable
fun <S> Swap(target: S, modifier: Modifier = Modifier, label: String, content: @Composable (S) -> Unit) =
    AnimatedContent(
        target, modifier, transitionSpec = { ContentTransform(fadeIn(tween(SWAP_IN_MS, SWAP_OUT_MS)), fadeOut(tween(SWAP_OUT_MS)), sizeTransform = null) },
        contentAlignment = Alignment.TopStart, label = label,
    ) { content(it) }

private const val SWAP_OUT_MS = 80
private const val SWAP_IN_MS = 140

/**
 * ورق خوردن بین صفحه‌های یک پنل (شماره‌ی کوچک‌تر، صفحه‌ی اول‌تر): قبلی با لغزش کوتاه می‌رود و محو می‌شود، بعد بعدی از طرف مقابل می‌آید؛ در
 * «بازگشت» برعکس. جهت با زبان برمی‌گردد ([rtl]).
 */
fun AnimatedContentTransitionScope<Int>.pageTurn(rtl: Boolean): ContentTransform {
    val way = (if (targetState > initialState) 1 else -1) * (if (rtl) -1 else 1)
    return ContentTransform(
        fadeIn(tween(PAGE_IN_MS, PAGE_OUT_MS, LinearOutSlowInEasing)) + slideInHorizontally(tween(PAGE_IN_MS, PAGE_OUT_MS, LinearOutSlowInEasing)) { it / 10 * way },
        fadeOut(tween(PAGE_OUT_MS, easing = FastOutLinearInEasing)) + slideOutHorizontally(tween(PAGE_OUT_MS, easing = FastOutLinearInEasing)) { -it / 10 * way },
        sizeTransform = null,
    )
}

private const val PAGE_OUT_MS = 110
private const val PAGE_IN_MS = 220

/** بخشی که زیر ردیف خودش باز و جمع می‌شود: از بالا، و همیشه بریده در قاب خودش؛ هیچ ردیفی روی سربرگ بالایش نمی‌آید */
@Composable
fun Unfold(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) = Box(modifier.clipToBounds()) {
    AnimatedVisibility(
        visible,
        enter = expandVertically(tween(UNFOLD_MS, easing = FastOutSlowInEasing), expandFrom = Alignment.Top) + fadeIn(tween(UNFOLD_MS - 60, 60)),
        exit = shrinkVertically(tween(UNFOLD_MS, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Top) + fadeOut(tween(UNFOLD_MS - 80)),
    ) { content() }
}

private const val UNFOLD_MS = 260
