package cafe.kankipro.vpn

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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

// گذرهای مشترک برنامه. یک قاعده برای همه: چیزی که می‌رود کامل محو می‌شود، بعد چیز تازه می‌آید؛ هیچ‌وقت دو صفحه روی هم دیده نمی‌شوند.

/** گذر بین صفحه‌های اصلی: محو شدن کامل صفحه‌ی قبلی روی زمینه‌ی مات تم، و بعد پیدا شدن صفحه‌ی تازه */
const val STAGE_OUT_MS = 180
const val STAGE_IN_MS = 260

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
            Box(Modifier.fillMaxSize().then(if (down) Modifier.clearAndSetSemantics { } else Modifier)) { content() }
        }
        if (!gone) Box(Modifier.fillMaxSize().touchable(false).graphicsLayer { alpha = seen.value }) { cover() }
    }
}

/**
 * یک صفحه در هر لحظه. صفحه‌ی تازه فقط وقتی ساخته می‌شود که قبلی کامل رفته، پس نه دو صفحه روی هم می‌افتند و نه ساختن صفحه‌ی سنگین
 * خانه گذر را می‌لرزاند: پیدا شدن بعد از اولین فریم خود آن شروع می‌شود. [shrinks]: صفحه‌ای که با گذر کمی کوچک هم می‌شود.
 */
@Composable
fun <S> StageFade(target: S, shrinks: (S) -> Boolean = { false }, content: @Composable (S) -> Unit) {
    var shown by remember { mutableStateOf(target) }
    val seen = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (shown != target) {
            seen.animateTo(0f, tween(STAGE_OUT_MS, easing = FastOutLinearInEasing))
            shown = target
            repeat(2) { withFrameNanos { } }
        }
        seen.animateTo(1f, tween(STAGE_IN_MS, easing = LinearOutSlowInEasing))
    }
    val outer = LocalSettled.current
    val settled = remember(outer) { { outer() && seen.value >= 1f } }
    Box(
        Modifier.fillMaxSize().touchable(shown == target).graphicsLayer {
            alpha = seen.value
            if (shrinks(shown)) {
                scaleX = STAGE_SHRINK + (1f - STAGE_SHRINK) * seen.value
                scaleY = scaleX
            }
        },
    ) { CompositionLocalProvider(LocalSettled provides settled) { key(shown) { content(shown) } } }
}

/** چیزی که دارد می‌رود ([on] = false) دیگر لمس نمی‌شود */
fun Modifier.touchable(on: Boolean): Modifier = if (on) this else pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}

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

/** جای یک محتوا در قاب ثابت خودش را به محتوای دیگری می‌دهد (پروتکل یا فیلتر دیگر): قبلی زود محو می‌شود، بعد تازه می‌آید */
@Composable
fun <S> Swap(target: S, modifier: Modifier = Modifier, label: String, content: @Composable (S) -> Unit) = AnimatedContent(
    target, modifier, label = label,
    transitionSpec = { ContentTransform(fadeIn(tween(SWAP_IN_MS, SWAP_OUT_MS, LinearOutSlowInEasing)), fadeOut(tween(SWAP_OUT_MS)), sizeTransform = null) },
) { content(it) }

private const val SWAP_OUT_MS = 70
private const val SWAP_IN_MS = 150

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
