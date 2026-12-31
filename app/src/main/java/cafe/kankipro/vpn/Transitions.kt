package cafe.kankipro.vpn

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first

// همه‌ی گذرهای برنامه فقط همین‌جا هستند و هر کدام هم آمدن نرم دارد هم رفتن نرم؛ هیچ صفحه‌ای گذر خودش را نمی‌سازد (TransitionsTest):
//   صفحه‌های اصلی [Curtain]، [StageFade] · پنل پایین [SheetVeil]، [SheetRise] و ورق خوردنش [PageTurn] · روی همه‌ی صفحه [Overlay]، [cardPop]، [turnover]
//   نوشته سر جای خودش [TextFade]، [PickText] · یک بخش کامل [Swap] · فهرست تازه [Renew]، [renewed]، [rememberRows] · چیزی که گاهی هست [Appear]، [Unfold]، [Hover]، [Banner]
// در هیچ گذری نوشته بریده نمی‌شود، و گوشی که وسط راه یک فریم دیر برسد گذر را جا نمی‌اندازد ([softly]).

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
 * تا رفتن کامل پرده صبر می‌کنند ([LocalSettled]). برنامه‌ای که از جلوی چشم رفته (پس‌زمینه، صفحه‌ی خاموش) هم همین‌طور هیچ انیمیشنی ندارد.
 */
@Composable
fun Curtain(down: Boolean, cover: @Composable () -> Unit, content: @Composable () -> Unit) {
    val seen = remember { Animatable(if (down) 1f else 0f) }
    LaunchedEffect(down) { seen.animateTo(if (down) 1f else 0f, tween(CURTAIN_MS, easing = FastOutSlowInEasing)) }
    val gone by remember { derivedStateOf { seen.value <= 0f } }
    val settled = remember { { seen.value <= 0f } }
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalSettled provides settled, LocalShown provides (!down && life.isAtLeast(Lifecycle.State.STARTED))) {
            Box(Modifier.fillMaxSize().readable(!down)) { content() }
        }
        if (!gone) Box(Modifier.fillMaxSize().touchable(false).graphicsLayer { alpha = seen.value }) { cover() }
    }
}

/** فریمی که از این دیرتر برسد، همین اندازه جلو می‌برد */
private const val LATE_FRAME_MS = 34f

/**
 * ساعت گذرهای بزرگ (دوربین نقشه، عوض شدن صفحه): [step] از ۰ تا ۱ در [ms] میلی‌ثانیه. اگر گوشی وسط راه مکث کند، گذر از همان‌جا که دیده شده ادامه می‌یابد؛
 * انیمیشن معمولی زمان مکث را هم حساب می‌کند و کل راه را در یک فریم می‌پرد.
 */
internal suspend fun softly(ms: Int, easing: Easing = FastOutSlowInEasing, step: (Float) -> Unit) {
    val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
    val whole = ms * scale
    var gone = 0f
    var last = if (whole > 0f) withFrameNanos { it } else 0L
    while (gone < whole) withFrameNanos { now ->
        gone += ((now - last) / 1e6f).coerceIn(0f, LATE_FRAME_MS)
        last = now
        if (gone < whole) step(easing.transform(gone / whole))
    }
    step(1f)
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
            softly(STAGE_MS) { k ->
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

/**
 * چیزی که کل صفحه را یک‌جا عوض می‌کند (زبان، با جهت و اندازه‌ی همه‌ی نوشته‌ها): صفحه نرم محو می‌شود، [apply] خواسته را اعمال می‌کند و صفحه با شکل تازه‌اش پیدا
 * می‌شود. [next]: خواسته‌ای که هنوز اعمال نشده؛ null: هیچ.
 */
@Composable
fun <S : Any> Modifier.turnover(next: S?, apply: (S) -> Unit): Modifier {
    val seen = remember { Animatable(1f) }
    val act by rememberUpdatedState(apply)
    LaunchedEffect(next) {
        if (next == null) { seen.animateTo(1f, tween(OVERLAY_IN_MS, easing = LinearOutSlowInEasing)); return@LaunchedEffect }
        seen.animateTo(0f, tween(PAGE_OUT_MS, easing = FastOutLinearInEasing))
        act(next)
    }
    return graphicsLayer { alpha = seen.value }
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
 * تنها راه عوض شدن یک نوشته سر جای خودش (کپسول IP، وضعیت و اسم سرور، دکمه‌ی وسط، کلمه‌ی دکمه‌ها): قبلی محو و تازه هم‌زمان پیدا می‌شود، بی لغزش و بی لحظه‌ی
 * خالی. قبلی زودتر می‌رود و تازه آرام‌تر شروع می‌کند، پس هیچ‌وقت دو نوشته‌ی خوانا روی هم نیستند. هیچ‌کدام در قاب بریده نمی‌شوند؛ خود قاب هم در [SIZE_MS] به
 * اندازه‌ی نوشته‌ی تازه می‌رسد: باز شدنش زودتر از پیدا شدن نوشته است و جمع شدنش دیرتر از محو شدن آن. [align]: لبه‌ای که هر دو به آن چسبیده‌اند، تا هیچ‌کدام با
 * بزرگ و کوچک شدن قاب کنار نرود.
 */
@Composable
fun <S> TextFade(target: S, modifier: Modifier = Modifier, label: String, align: Alignment = startEdge(), content: @Composable (S) -> Unit) =
    AnimatedContent(target, modifier, transitionSpec = { textFade() }, contentAlignment = align, label = label) { content(it) }

/**
 * لبه‌ی شروع یک نوشته، برای [TextFade]: آن جای محتوا را همیشه چپ‌به‌راست حساب می‌کند و با CenterStart نوشته‌ی قبلی، وقتی پهنای بعدی فرق دارد، در فارسی
 * یک‌باره به چپ می‌پرد.
 */
@Composable
internal fun startEdge(): Alignment = if (LocalLayoutDirection.current == LayoutDirection.Rtl) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft

private fun textFade() = ContentTransform(
    fadeIn(tween(TEXT_MS, easing = FastOutLinearInEasing)), fadeOut(tween(TEXT_OUT_MS, easing = LinearEasing)),
    sizeTransform = SizeTransform(clip = false) { from, to -> tween(SIZE_MS, easing = if (to.width > from.width) OpenEasing else FastOutSlowInEasing) },
)

internal const val TEXT_MS = 140
private const val TEXT_OUT_MS = 70
private const val SIZE_MS = 180

/** باز شدن قاب یک نوشته‌ی بلندتر: بیشتر راه را همان اول می‌رود */
private val OpenEasing = CubicBezierEasing(.05f, .75f, .1f, 1f)

/**
 * اسم یک گزینه که با انتخاب شدن پررنگ می‌شود ([lit] از ۰ تا ۱): وزن معمولی و وزن درشت روی هم‌اند و یکی به همان اندازه پیدا می‌شود که دیگری محو، پس نه وزن
 * حرف‌ها می‌پرد نه پهنای قاب. [text] همان نوشته را با وزن خواسته‌شده می‌کشد.
 */
@Composable
fun PickText(lit: () -> Float, modifier: Modifier = Modifier, text: @Composable (bold: Boolean) -> Unit) = Box(modifier, contentAlignment = Alignment.Center) {
    Box(Modifier.graphicsLayer { alpha = 1f - lit().coerceIn(0f, 1f) }) { text(false) }
    Box(Modifier.graphicsLayer { alpha = lit().coerceIn(0f, 1f) }.clearAndSetSemantics { }) { text(true) }
}

/** انتخاب بودن یک گزینه، از ۰ تا ۱، همیشه با گذر نرم؛ فقط هنگام کشیدن خوانده شود */
@Composable
fun picked(on: Boolean): State<Float> = animateFloatAsState(if (on) 1f else 0f, stateTween(), label = "picked")

/** یک بخش کامل (پینگ و سرعت، یا پیام کوتاه به‌جایش) در قاب ثابت خودش جایش را به بخش دیگری می‌دهد: دومی وقتی پیدا می‌شود که اولی تقریباً رفته */
@Composable
fun <S> Swap(target: S, modifier: Modifier = Modifier, label: String, content: @Composable (S) -> Unit) =
    AnimatedContent(
        target, modifier, transitionSpec = { ContentTransform(fadeIn(tween(TEXT_MS, SWAP_GAP_MS)), fadeOut(tween(SWAP_OUT_MS, easing = LinearEasing)), sizeTransform = null) },
        contentAlignment = Alignment.TopStart, label = label,
    ) { content(it) }

private const val SWAP_OUT_MS = 90
private const val SWAP_GAP_MS = 45

/**
 * فهرست [target] به‌جای فهرست قبلی: قبلی در همان فریم کامل رفته (هیچ شبح کم‌رنگی پشت تازه نمی‌ماند)، و تازه با همه‌ی عددها و شمارنده‌هایش یک‌جا و نرم جان می‌گیرد.
 */
@Composable
fun <S> Renew(target: S, modifier: Modifier = Modifier, content: @Composable (S) -> Unit) =
    Box(modifier.renewed(target)) { key(target) { content(target) } }

/** نوشته یا عددی که با [value] عوض می‌شود: تازه‌اش نرم روشن می‌شود، بی این که چیز دیگری جابه‌جا شود. سبک‌تر از [TextFade]، برای ردیف‌های یک فهرست بلند */
@Composable
fun Modifier.renewed(value: Any?): Modifier {
    val turns = remember { intArrayOf(0) }
    val seen = remember(value) { Animatable(if (turns[0]++ == 0) 1f else RENEW_FROM) }
    LaunchedEffect(seen) { seen.animateTo(1f, tween(RENEW_MS, easing = LinearOutSlowInEasing)) }
    return graphicsLayer { alpha = seen.value }
}

/** ردیف‌های یک فهرست که با جستجو یا فیلتر عوض می‌شود؛ [stays]: این ردیف می‌ماند، وگرنه دارد محو می‌شود */
@Immutable
class Rows<T>(val all: List<T>, private val leaving: Set<T>) {
    fun stays(row: T) = row !in leaving
}

/**
 * ردیف‌هایی که در [target] نیستند اول سر جای خودشان محو می‌شوند ([going]) و بعد از فهرست می‌روند؛ بقیه همان موقع با `animateItem` نرم جایشان را پر می‌کنند.
 * خود `animateItem` ردیف حذف‌شده را در یک فریم برمی‌داشت.
 */
@Composable
fun <T> rememberRows(target: List<T>): Rows<T> {
    var shown by remember { mutableStateOf(target) }
    val leaving = shown.toSet() - target.toSet()
    LaunchedEffect(target) {
        if (leaving.isNotEmpty()) softly(ROW_OUT_MS) { }
        shown = target
    }
    return Rows(shown, leaving)
}

/** یک ردیف از [rememberRows]: وقتی نمی‌ماند نرم محو می‌شود و دیگر لمس نمی‌شود */
@Composable
fun Modifier.going(stays: Boolean): Modifier {
    val seen = animateFloatAsState(if (stays) 1f else 0f, tween(ROW_OUT_MS, easing = LinearEasing), label = "row")
    return touchable(stays).graphicsLayer { alpha = seen.value }
}

private const val ROW_OUT_MS = 120

/** فهرست تازه از همان فریم اول خواناست */
internal const val RENEW_FROM = .35f
private const val RENEW_MS = 140

/**
 * ورق خوردن بین صفحه‌های یک پنل (شماره‌ی کوچک‌تر، صفحه‌ی اول‌تر): قبلی با لغزش کوتاه می‌رود و محو می‌شود و بعدی از طرف مقابل می‌آید؛ در «بازگشت» برعکس. جهت با
 * زبان برمی‌گردد.
 */
@Composable
fun PageTurn(page: Int, modifier: Modifier = Modifier, content: @Composable (Int) -> Unit) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    AnimatedContent(page, modifier, transitionSpec = { pageTurn(rtl) }, label = "page") { content(it) }
}

private fun AnimatedContentTransitionScope<Int>.pageTurn(rtl: Boolean): ContentTransform {
    val way = (if (targetState > initialState) 1 else -1) * (if (rtl) -1 else 1)
    return ContentTransform(
        fadeIn(tween(PAGE_IN_MS, PAGE_GAP_MS, LinearOutSlowInEasing)) + slideInHorizontally(tween(PAGE_IN_MS, PAGE_GAP_MS, LinearOutSlowInEasing)) { it / 10 * way },
        fadeOut(tween(PAGE_OUT_MS, easing = FastOutLinearInEasing)) + slideOutHorizontally(tween(PAGE_OUT_MS, easing = FastOutLinearInEasing)) { -it / 10 * way },
        sizeTransform = null,
    )
}

private const val PAGE_OUT_MS = 110
private const val PAGE_GAP_MS = 80
private const val PAGE_IN_MS = 220

/** پرده‌ی پشت یک پنل پایین صفحه */
@Composable
fun SheetVeil(sheet: Transition<Boolean>, content: @Composable () -> Unit) =
    sheet.AnimatedVisibility({ it }, enter = fadeIn(tween(SHEET_IN_MS, easing = LinearOutSlowInEasing)), exit = fadeOut(tween(SHEET_OUT_MS, easing = FastOutLinearInEasing))) { content() }

/** خود پنل: مات از پایین بالا می‌آید و با سر خوردن کامل می‌رود. [away]: راهی که باید برود تا هیچ چیزش در صفحه نماند */
@Composable
fun SheetRise(sheet: Transition<Boolean>, away: (Int) -> Int, content: @Composable () -> Unit) = sheet.AnimatedVisibility(
    { it }, enter = slideInVertically(tween(SHEET_IN_MS, easing = FastOutSlowInEasing), away), exit = slideOutVertically(tween(SHEET_OUT_MS, easing = FastOutLinearInEasing), away),
) { content() }

private const val SHEET_IN_MS = 300
private const val SHEET_OUT_MS = 240

/** چیز کوچک شناوری که از پایین کمی بالا می‌آید و از همان راه می‌رود (پیام کوتاه) */
@Composable
fun Hover(visible: Boolean, content: @Composable () -> Unit) = AnimatedVisibility(
    visible,
    enter = fadeIn(tween(OVERLAY_IN_MS, 60)) + slideInVertically(tween(260, 60, LinearOutSlowInEasing)) { it / 2 },
    exit = fadeOut(tween(180)) + slideOutVertically(tween(OVERLAY_IN_MS, easing = FastOutLinearInEasing)) { it / 2 },
) { content() }

/**
 * هشدار بالای نقشه: کارت کامل از بالا سر می‌خورد و پیدا می‌شود و از همان راه می‌رود، هیچ‌وقت بریده. هشدار تازه وقتی می‌آید که قبلی رفته، پس نوشته‌ها روی هم
 * نمی‌افتند. [key]: دو هشدار با یک کلید همان یکی‌اند.
 */
@Composable
fun <S : Any> Banner(target: S?, key: (S) -> Any, modifier: Modifier, content: @Composable (S) -> Unit) = AnimatedContent(
    target, modifier, transitionSpec = { bannerSwap() }, contentAlignment = Alignment.TopCenter, contentKey = { it?.let(key) }, label = "banner",
) { if (it != null) content(it) else Spacer(Modifier.fillMaxWidth()) }

private fun bannerSwap() = ContentTransform(
    slideInVertically(tween(280, BANNER_OUT_MS, LinearOutSlowInEasing)) { -it } + fadeIn(tween(200, BANNER_OUT_MS + 80, LinearOutSlowInEasing)),
    slideOutVertically(tween(BANNER_OUT_MS + 80, easing = FastOutLinearInEasing)) { -it } + fadeOut(tween(BANNER_OUT_MS, easing = LinearEasing)),
    sizeTransform = SizeTransform(clip = false),
)

private const val BANNER_OUT_MS = 120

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
