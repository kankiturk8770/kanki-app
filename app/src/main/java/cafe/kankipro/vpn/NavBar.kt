package cafe.kankipro.vpn

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// قاب همه‌ی صفحه‌ها: سربرگ بالا و نوار سه تب پایین

/** سه تب، به ترتیب چیده شدن از شروع خط: در فارسی تنظیمات راست، خانه وسط، اشتراک چپ (انگلیسی آینه‌ی آن) */
enum class KTab(val title: String, val guide: String) {
    SETTINGS("تنظیمات", "nav_settings"), HOME("خانه", "nav_home"), SUB("اشتراک من", "nav_sub")
}

/** کل گذر بین دو تب: با شتاب نرمش تب قبلی در حدود ۵۵ میلی‌ثانیه می‌رود و تب تازه در بقیه‌ی آن می‌آید */
private const val TAB_MS = 160

/**
 * پیدایی یک تب از روی سهم آن ([TabMotion.share]): فقط تبی دیده می‌شود که بیش از نیمی از سهم را دارد. جمع سهم‌ها همیشه یک است، پس هیچ‌وقت دو
 * تب با هم دیده نمی‌شوند، حتی اگر وسط راه تب دیگری زده شود.
 */
internal fun tabAlpha(share: Float): Float = ((share - .5f) * 2f).coerceIn(0f, 1f)

/** یک ساعت برای همه‌ی گذر تب‌ها: جای نشانگر ([pos]، از ۰ تا ۲) و سهم هر تب ([share]، صفر تا یک). محتوا و نوار پایین هر دو همین را می‌خوانند */
@Stable
class TabMotion(val pos: State<Float>, val share: List<State<Float>>)

/**
 * قاب همه‌ی تب‌ها: سربرگ بالا، محتوا، نوار تب‌ها پایین. هر سه تب ساخته و زنده می‌مانند (نقشه، جای اسکرول، عددها)، پس عوض کردن تب
 * چیزی را از نو نمی‌سازد: یکی محو می‌شود و بعد دیگری درست سر جای آن پیدا می‌شود ([tabAlpha])، با همان ساعت نشانگر نوار. سربرگ بیرون از
 * این گذر است و هیچ‌وقت تکان نمی‌خورد. زمینه‌ی پشت قاب تا لبه‌ی نمایشگر می‌رود؛ سربرگ، نوار پایین و ته صفحه‌ها در لبه‌های امن‌اند ([safeEdges]).
 */
@Composable
fun MainFrame(tab: KTab, onTab: (KTab) -> Unit, onRobot: () -> Unit, onStore: () -> Unit = {}, content: @Composable (KTab) -> Unit) {
    ThemeState.animate() // گذر نرم بین تم‌ها
    val move = updateTransition(tab, label = "tab")
    val pos = move.animateFloat({ tween(TAB_MS, easing = FastOutSlowInEasing) }, label = "pos") { it.ordinal.toFloat() }
    val share = KTab.entries.map { t -> move.animateFloat({ tween(TAB_MS, easing = FastOutSlowInEasing) }, label = t.name) { if (it == t) 1f else 0f } }
    // اول تب جلوی چشم؛ دو تب دیگر بعد از کشیده شدن آن و پایان گذر صفحه ساخته می‌شوند، تا باز شدن خانه کند نشود و نلرزد
    var all by remember { mutableStateOf(false) }
    val settled = LocalSettled.current
    LaunchedEffect(settled) { snapshotFlow(settled).first { it }; repeat(2) { withFrameNanos { } }; all = true }
    Box(Modifier.fillMaxSize().safeEdges()) {
        Column(Modifier.fillMaxSize()) {
            AppHeader(onRobot, onStore, helpOn = tab == KTab.HOME) { share[KTab.HOME.ordinal].value }
            // هیچ صفحه‌ای موقع اسکرول از خط سربرگ رد نمی‌شود و زیر لوگو نمی‌رود
            Box(Modifier.weight(1f).clipToBounds()) {
                KTab.entries.forEach { t ->
                    key(t) { if (all || t == tab) TabPage(t == tab, share[t.ordinal]) { content(t) } }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter)) { BottomBar(tab, remember(pos, share) { TabMotion(pos, share) }, onTab) }
    }
}

/** یک تب زنده: تا سهمی از صفحه دارد چیده و کشیده می‌شود؛ پنهان: نه دیده می‌شود، نه لمس، نه خوانده (صفحه‌خوان) و انیمیشن‌هایش می‌ایستند */
@Composable
private fun TabPage(current: Boolean, share: State<Float>, content: @Composable () -> Unit) {
    val now by rememberUpdatedState(current)
    val shown by remember(share) { derivedStateOf { now || tabAlpha(share.value) > 0f } }
    Box(
        Modifier.fillMaxSize().zIndex(if (current) 1f else 0f)
            .layout { m, c ->
                val p = m.measure(c)
                layout(p.width, p.height) { if (shown) p.placeWithLayer(0, 0) { alpha = tabAlpha(share.value) } }
            }
            .readable(current).touchable(current)
            // هر سه تب بالای موج و دکمه‌ی خانه تمام می‌شوند؛ هیچ کارتی پشت آن‌ها نمی‌رود
            .padding(bottom = NAV_ROOM),
    ) { CompositionLocalProvider(LocalShown provides (LocalShown.current && shown), content = content) }
}

/**
 * سربرگ: لوگوی گرد K و KANKI VPN در یک طرف، و فقط در خانه دو دکمه‌ی گرد هم‌اندازه (تمدید و خرید در ربات تلگرام، ربات راهنما) در طرف دیگر. در دو تب
 * دیگر هر دو محو و خاموش‌اند ([help] پیدایی آن‌ها)، ولی جایشان می‌ماند تا چیزی جابه‌جا نشود.
 */
@Composable
fun AppHeader(onRobot: () -> Unit, onStore: () -> Unit = {}, helpOn: Boolean = true, help: () -> Float = { 1f }) {
    Row(Modifier.fillMaxWidth().padding(start = D.PagePad, end = D.PagePad, top = D.S2, bottom = D.S2), verticalAlignment = Alignment.CenterVertically) {
        KankiLogo(34.dp)
        Spacer(Modifier.width(D.S2))
        BrandTitle(15.sp)
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.graphicsLayer { alpha = help() }.readable(helpOn),
            horizontalArrangement = Arrangement.spacedBy(D.S2 + 2.dp),
        ) {
            HeaderIcon("تمدید و خرید", "store", onStore, helpOn) { storeIcon(it) }
            HeaderIcon("راهنمای برنامه", "robot", onRobot, helpOn) { robotHeadIcon(it) }
        }
    }
}

/** دکمه‌ی گرد سربرگ: شیشه‌ی مات تم ([softGlass]) و آیکون خطی روشن */
@Composable
private fun HeaderIcon(label: String, guide: String, onClick: () -> Unit, enabled: Boolean, draw: DrawScope.(Color) -> Unit) {
    Box(
        Modifier.size(HEADER_BTN).guideTarget(guide)
            .softGlass(CircleShape)
            .semantics { contentDescription = tr(label) }
            .pressable(enabled = enabled, scale = .9f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Canvas(Modifier.size(20.dp)) { draw(lerp(K.Frost, Color.White, .45f)) } }
}

private val HEADER_BTN = 38.dp

/** بلندی سربرگ */
internal val HEADER_H = HEADER_BTN + D.S2 * 2

/** کیف خرید (فروشگاه و تمدید)، خطی */
private fun DrawScope.storeIcon(c: Color) {
    iconPath("M8.4 9.6V7a3.6 3.6 0 0 1 7.2 0v2.6", c, 1.8f)
    iconPath("M4.8 8.4h14.4l-1.1 10.6a2 2 0 0 1-2 1.8H7.9a2 2 0 0 1-2-1.8z", c, 1.8f)
    iconPath("M9.2 13a2.8 2.8 0 0 0 5.6 0", c, 1.8f)
}

/** سر ربات راهنما: سر گرد خطی، دو گوش، لبخند؛ چشم‌ها و چراغ آنتن به رنگ تم */
private fun DrawScope.robotHeadIcon(c: Color) {
    val u = size.width / 24f
    iconPath("M8.4 7.4h7.2a3.8 3.8 0 0 1 3.8 3.8v5a3.8 3.8 0 0 1-3.8 3.8H8.4a3.8 3.8 0 0 1-3.8-3.8v-5a3.8 3.8 0 0 1 3.8-3.8z", c, 1.7f)
    iconPath("M12 7.2V5M2 12.2v3M22 12.2v3", c, 1.7f)
    iconPath("M9.6 16.4q2.4 1.5 4.8 0", c, 1.5f)
    drawCircle(K.Accent, 1.7f * u, Offset(12f * u, 3.4f * u))
    for (x in listOf(9f, 15f)) drawCircle(K.Accent, 1.6f * u, Offset(x * u, 12.6f * u))
}

// ================================================================== نوار پایین

/** اندازه‌های نوار پایین: بدنه، بلندی موج وسط، بیرون‌زدگی دکمه‌ی خانه از قله‌ی موج و قطر خود دکمه */
private val BAR_BODY = 58.dp
private val BAR_WAVE = 20.dp
private val BAR_FLOAT = 6.dp
private val HOME_BTN = 54.dp

/** گوشه‌ی نوار، و فاصله‌ی قرص تب فعال تا لبه‌ی آن از هر طرف */
private val BAR_R = 26.dp
private val PILL_PAD = 6.dp

/** موج و دکمه‌ی خانه تا این ارتفاع بالاتر از خود نوارند؛ محتوای هر سه تب بالای آن تمام می‌شود */
private val NAV_RISE = BAR_WAVE + BAR_FLOAT

/** همه‌ی جای نوار تب‌ها از پایین صفحه، با موج و دکمه‌ی خانه */
internal val NAV_ROOM = BAR_BODY + D.S2 + NAV_RISE

/** لبه‌ی بالای نوار: خط صاف با یک موج نرم رو به بالا درست وسط؛ گوشه‌ها گرد */
private object WaveShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val rise = BAR_WAVE.toPx()
        val r = BAR_R.toPx()
        val c = size.width / 2
        // نیم‌پهنای موج: از پای شیب تا قله
        val half = 74.dp.toPx().coerceAtMost(c - r)
        Outline.Generic(Path().apply {
            moveTo(r, rise)
            lineTo(c - half, rise)
            cubicTo(c - half * .52f, rise, c - half * .50f, 0f, c, 0f)
            cubicTo(c + half * .50f, 0f, c + half * .52f, rise, c + half, rise)
            lineTo(size.width - r, rise)
            arcTo(Rect(size.width - 2 * r, rise, size.width, rise + 2 * r), -90f, 90f, false)
            arcTo(Rect(size.width - 2 * r, size.height - 2 * r, size.width, size.height), 0f, 90f, false)
            arcTo(Rect(0f, size.height - 2 * r, 2 * r, size.height), 90f, 90f, false)
            arcTo(Rect(0f, rise, 2 * r, rise + 2 * r), 180f, 90f, false)
            close()
        })
    }
}

/**
 * نوار سه تبی: شیشه‌ی مات تیره با یک موج نرم رو به بالا در وسط و دکمه‌ی گرد «خانه» روی قله‌ی آن. نشانگر تب فعال (قرص شیشه‌ای کم‌رنگ و خط
 * نئونی زیرش) با همان ساعت محتوا ([TabMotion]) می‌لغزد و در خانه جایش را به روشن شدن خود دکمه می‌دهد؛ تب دیگری که فعال است دکمه‌ی خانه
 * تخت و بی‌نور است. ترتیب با جهت زبان برمی‌گردد ([KTab]).
 */
@Composable
fun BottomBar(current: KTab, motion: TabMotion, onSelect: (KTab) -> Unit) {
    val ac = K.Gold
    val home = motion.share[KTab.HOME.ordinal]
    val haptic = LocalHapticFeedback.current
    val tap: (KTab) -> Unit = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSelect(it) }
    Box(Modifier.fillMaxWidth().padding(start = D.S3, end = D.S3, bottom = D.S2).height(BAR_BODY + BAR_WAVE + BAR_FLOAT)) {
        Box(
            Modifier.fillMaxWidth().height(BAR_BODY + BAR_WAVE).align(Alignment.BottomCenter)
                .drawBehind { liftShadow(WaveShape.createOutline(size, layoutDirection, this), 8.dp.toPx(), .55f) }
                .clip(WaveShape)
                .drawBehind {
                    // شیشه‌ی مات: تیره و نیمه‌شفاف، بالا کمی روشن‌تر؛ نور رنگ تم زیر دکمه‌ی خانه فقط وقتی خانه فعال است
                    drawRect(Brush.verticalGradient(listOf(lerp(K.BgMid, K.Frost, .13f).copy(alpha = .94f), lerp(K.BgMid, Color.Black, .5f).copy(alpha = .95f))))
                    drawRect(Brush.radialGradient(listOf(ac.copy(alpha = .10f), Color.Transparent), Offset(size.width / 2, BAR_WAVE.toPx()), 92.dp.toPx()), alpha = home.value.coerceIn(0f, 1f))
                    indicator(motion.pos.value, 1f - home.value.coerceIn(0f, 1f), ac)
                    // خط ظریف نور روی شیشه‌ی لبه‌ی بالا: روی قله‌ی موج روشن‌تر، تا دو سر نوار محو
                    val crest = Brush.horizontalGradient(0f to Color.Transparent, .24f to K.Rim.copy(alpha = .12f), .5f to K.Rim.copy(alpha = .46f), .76f to K.Rim.copy(alpha = .12f), 1f to Color.Transparent)
                    clipRect(bottom = BAR_WAVE.toPx() + 3.dp.toPx()) { drawOutline(WaveShape.createOutline(size, layoutDirection, this), crest, style = Stroke(3.6.dp.toPx())) }
                }
                .border(1.dp, Brush.verticalGradient(listOf(K.Frost.copy(alpha = .34f), K.Gold.copy(alpha = .14f))), WaveShape),
        )
        Row(Modifier.fillMaxSize().selectableGroup()) {
            KTab.entries.forEach { t ->
                if (t == KTab.HOME) HomeTabButton(current == t, home, Modifier.weight(1f)) { tap(t) }
                else SideTab(t, current == t, motion.share[t.ordinal], Modifier.weight(1f)) { tap(t) }
            }
        }
    }
}

/** نشانگر تب فعال در جای [pos]: خط نئونی زیر هر سه تب؛ قرص شیشه‌ای با پیدایی [pill] (زیر دکمه‌ی گرد خانه محو است) */
private fun DrawScope.indicator(pos: Float, pill: Float, ac: Color) {
    val slot = size.width / KTab.entries.size
    val x = slot * (pos + .5f).let { if (layoutDirection == LayoutDirection.Rtl) KTab.entries.size - it else it }
    val top = BAR_WAVE.toPx() + PILL_PAD.toPx()
    val w = slot - PILL_PAD.toPx() * 2
    val h = size.height - top - PILL_PAD.toPx()
    // هم‌مرکز با گوشه‌ی خود نوار: شعاع نوار منهای فاصله‌ی قرص تا لبه
    val round = CornerRadius((BAR_R - PILL_PAD).toPx())
    if (pill > .01f) {
        drawRoundRect(ac.copy(alpha = .12f * pill), Offset(x - w / 2, top), Size(w, h), round)
        drawRoundRect(ac.copy(alpha = .28f * pill), Offset(x - w / 2, top), Size(w, h), round, style = Stroke(1.dp.toPx()))
    }
    val line = 24.dp.toPx()
    drawRoundRect(
        Brush.horizontalGradient(listOf(K.Gold2, ac, K.Gold2), startX = x - line / 2, endX = x + line / 2),
        Offset(x - line / 2, size.height - 4.dp.toPx()), Size(line, 2.5.dp.toPx()), CornerRadius(1.25.dp.toPx()),
    )
}

/** جهش کوچک آیکون با هر لمس: کمی کوچک، بعد با فنر سر جای خودش */
@Composable
private fun rememberBounce(): Pair<State<Float>, () -> Unit> {
    val s = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    return s.asState() to { scope.launch { s.snapTo(.80f); s.animateTo(1f, spring(dampingRatio = .45f, stiffness = 520f)) } }
}

/** رنگ آیکون و اسم یک تب با سهم [lit] از فعال بودن */
private fun tabColor(lit: Float): Color = lerp(NavIdle, lerp(K.Gold, Color.White, .22f), lit.coerceIn(0f, 1f))

/** یک تب کناری: آیکون خطی و اسم؛ نشانگر فعال را خود نوار می‌کشد */
@Composable
private fun SideTab(t: KTab, sel: Boolean, lit: State<Float>, modifier: Modifier, onClick: () -> Unit) {
    val (bounce, hop) = rememberBounce()
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().height(BAR_BODY).padding(horizontal = D.S1).clip(RoundedCornerShape(D.RL))
                .tab(sel) { hop(); onClick() }.guideTarget(t.guide).padding(bottom = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Canvas(Modifier.size(22.dp).graphicsLayer { scaleX = bounce.value; scaleY = bounce.value }) { navIcon(t, tabColor(lit.value)) }
            Spacer(Modifier.height(3.dp))
            NavLabel(t, lit)
        }
    }
}

/**
 * «خانه»: دکمه‌ی گرد روی قله‌ی موج. همیشه شیشه‌ی تیره است و هیچ‌وقت پر نمی‌شود، تا نگاه را از دکمه‌ی اتصال نگیرد. فعال: لبه‌ی نازک نئونی، نور ملایم داخل
 * شیشه و آیکون روشن به رنگ تم؛ غیرفعال: همان شیشه بی نور، کمی کوچک‌تر و پایین‌تر.
 */
@Composable
private fun HomeTabButton(sel: Boolean, lit: State<Float>, modifier: Modifier, onClick: () -> Unit) {
    val ac = K.Gold
    val (bounce, hop) = rememberBounce()
    Column(modifier.fillMaxHeight().tab(sel) { hop(); onClick() }.guideTarget(KTab.HOME.guide), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(HOME_BTN)
                .graphicsLayer {
                    val s = .90f + .10f * lit.value
                    scaleX = s; scaleY = s
                    translationY = (1f - lit.value) * 4.dp.toPx()
                }
                .drawBehind {
                    val r = size.minDimension / 2
                    drawCircle(Color.Black.copy(alpha = .45f), r + 3.dp.toPx(), center + Offset(0f, 2.dp.toPx()))
                    val l = lit.value.coerceIn(0f, 1f)
                    for ((m, a) in listOf(6f to .05f, 3f to .10f)) drawCircle(ac.copy(alpha = a * l), r + m.dp.toPx())
                }
                .clip(CircleShape)
                .drawBehind {
                    val l = lit.value.coerceIn(0f, 1f)
                    val r = size.minDimension / 2
                    drawCircle(Brush.verticalGradient(listOf(lerp(K.BgMid, K.Frost, .15f), lerp(K.BgMid, Color.Black, .35f))))
                    drawCircle(Brush.radialGradient(listOf(ac.copy(alpha = .34f), ac.copy(alpha = .10f), Color.Transparent), Offset(center.x, size.height), size.height), alpha = l)
                    drawCircle(ac.copy(alpha = .20f * (1f - l)), r - .5.dp.toPx(), style = Stroke(1.dp.toPx()))
                    drawCircle(Brush.verticalGradient(listOf(lerp(ac, Color.White, .35f), K.Gold2.copy(alpha = .55f))), r - .7.dp.toPx(), alpha = l, style = Stroke(1.4.dp.toPx()))
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(25.dp).graphicsLayer { scaleX = bounce.value; scaleY = bounce.value }) {
                navIcon(KTab.HOME, tabColor(lit.value))
            }
        }
        Spacer(Modifier.height(4.dp))
        NavLabel(KTab.HOME, lit)
    }
}

@Composable
private fun NavLabel(t: KTab, lit: State<Float>) =
    PickText({ lit.value }) { on -> T(t.title, size = 11.sp, color = tabColor(lit.value), weight = if (on) FontWeight.Black else FontWeight.SemiBold, maxLines = 1, fit = true) }

/** لمس یک تب، بی موج لمس مستطیلی (انتخاب خودش دیده می‌شود) */
@Composable
private fun Modifier.tab(sel: Boolean, onClick: () -> Unit): Modifier =
    selectable(selected = sel, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab, onClick = onClick)

/** رنگ تب‌های انتخاب‌نشده: نوشته‌ی فرعی با کمی بیشتر از رنگ خود تم */
private val NavIdle: Color get() = lerp(K.Sub, K.Gold, .14f)

/** آیکون‌های نوار پایین: یک دسته‌ی خطی هم‌خانواده، ضخامت خط ۱.۷۵dp در هر اندازه، سر و گوشه‌ی گرد */
private fun DrawScope.navIcon(t: KTab, c: Color) {
    val w = 1.75.dp.toPx() / (size.width / 24f)
    val u = size.width / 24f
    when (t) {
        KTab.HOME -> { // سقف و بدنه‌ی گرد، در باریک
            iconPath("M4.2 10.6 12 4.2l7.8 6.4v8.2a2 2 0 0 1-2 2H6.2a2 2 0 0 1-2-2z", c, w)
            iconPath("M10 20.8v-4.6a2 2 0 0 1 4 0v4.6", c, w)
        }
        KTab.SUB -> { // تاج VIP سه‌پر با نوار پایین
            iconPath("M4.2 16.6 3.4 8.4l4.9 3.6L12 5.6l3.7 6.4 4.9-3.6-.8 8.2z", c, w)
            iconPath("M5.2 19.8h13.6", c, w)
            for (x in listOf(3.4f, 12f, 20.6f)) drawCircle(c, .95f * u, Offset(x * u, if (x == 12f) 4.4f * u else 7.4f * u))
        }
        KTab.SETTINGS -> { // سه کشویی؛ خط دور دستگیره قطع می‌شود (دستگیره فقط حلقه است)
            val r = 2.2f
            for ((y, k) in listOf(6.5f to 15f, 12f to 8.5f, 17.5f to 13f)) {
                iconPath("M4 ${y}h${k - r - 4f}M${k + r} ${y}H20", c, w)
                drawCircle(c, r * u, Offset(k * u, y * u), style = Stroke(w * u))
            }
        }
    }
}
