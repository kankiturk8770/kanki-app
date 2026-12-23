package cafe.kankipro.vpn

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// قاب همه‌ی صفحه‌ها: سربرگ بالا و نوار سه تب پایین

/** سه تب، به ترتیب چیده شدن از شروع خط: در فارسی تنظیمات راست، خانه وسط، اشتراک چپ (انگلیسی آینه‌ی آن) */
enum class KTab(val title: String, val guide: String) {
    SETTINGS("تنظیمات", "nav_settings"), HOME("خانه", "nav_home"), SUB("اشتراک من", "nav_sub")
}

/** قاب همه‌ی تب‌ها: سربرگ بالا، محتوا، نوار تب‌ها پایین */
@Composable
fun MainFrame(tab: KTab, onTab: (KTab) -> Unit, onRobot: () -> Unit, onStore: () -> Unit = {}, content: @Composable BoxScope.() -> Unit) {
    ThemeState.animate() // گذر نرم بین تم‌ها
    // ورود محو + لغزش ملایم محتوا هنگام تعویض تب (سبک و ۶۰فریمی)
    val enter = remember { Animatable(1f) }
    LaunchedEffect(tab) {
        enter.snapTo(0f)
        enter.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
    }
    Box(Modifier.fillMaxSize()) {
        // خانه بی‌اسکرول است و بالای موج تمام می‌شود؛ دو تب دیگر تا لبه‌ی خود نوار می‌آیند و زیر موج و دکمه‌ی خانه اسکرول می‌خورند
        Column(Modifier.fillMaxSize().padding(bottom = BAR_BODY + D.S2 + if (tab == KTab.HOME) NAV_RISE else 0.dp)) {
            AppHeader(onRobot, onStore)
            Box(
                Modifier.weight(1f).graphicsLayer {
                    alpha = enter.value
                    translationY = (1f - enter.value) * 14.dp.toPx()
                },
                content = content,
            )
        }
        Box(Modifier.align(Alignment.BottomCenter)) { BottomBar(tab, onTab) }
    }
}

/** سربرگ: لوگوی گرد K و KANKI VPN در یک طرف، دو دکمه‌ی گرد هم‌اندازه (تمدید و خرید در ربات تلگرام، ربات راهنما) در طرف دیگر */
@Composable
fun AppHeader(onRobot: () -> Unit, onStore: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = D.PagePad, end = D.PagePad, top = D.S2, bottom = D.S2), verticalAlignment = Alignment.CenterVertically) {
        Logo3D(34.dp)
        Spacer(Modifier.width(D.S2))
        BrandTitle(15.sp)
        Spacer(Modifier.weight(1f))
        HeaderIcon("تمدید و خرید", "store", onStore) { storeIcon(it) }
        Spacer(Modifier.width(D.S2 + 2.dp))
        HeaderIcon("راهنمای برنامه", "robot", onRobot) { robotHeadIcon(it) }
    }
}

/**
 * دکمه‌ی گرد شیشه‌ای سربرگ، همه یک اندازه: شیشه‌ی تیره با ته‌رنگ تم، لبه‌ی روشن و پیوسته‌ی رنگ تم (نه محو) و آیکون روشن‌تر از خود
 * رنگ تم، تا روی هر زمینه‌ای واضح باشد
 */
@Composable
private fun HeaderIcon(label: String, guide: String, onClick: () -> Unit, draw: DrawScope.(Color) -> Unit) {
    val c = K.Gold
    Box(
        Modifier.size(HEADER_BTN).guideTarget(guide)
            .drawBehind {
                drawCircle(Brush.radialGradient(listOf(c.copy(alpha = .30f), Color.Transparent), center, size.minDimension * .68f), size.minDimension * .68f)
            }
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(lerp(lerp(K.BgMid, Color.White, .10f), c, .20f), lerp(lerp(K.BgMid, Color.Black, .45f), c, .08f))))
            .drawBehind {
                drawOval(
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = .20f), Color.Transparent), endY = size.height * .42f),
                    Offset(size.width * .18f, size.height * .04f), Size(size.width * .64f, size.height * .40f),
                )
            }
            .border(1.4.dp, Brush.verticalGradient(listOf(lerp(c, Color.White, .55f), c.copy(alpha = .85f), c.copy(alpha = .60f))), CircleShape)
            .semantics { contentDescription = tr(label) }
            .pressable(scale = .9f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Canvas(Modifier.size(24.dp)) { draw(lerp(c, Color.White, .22f)) } }
}

private val HEADER_BTN = 42.dp

/** کیف خرید (فروشگاه و تمدید): بدنه‌ی پر با گرادیان، دسته‌ی روشن؛ هم‌وزن سر ربات کنارش */
private fun DrawScope.storeIcon(c: Color) {
    iconPath("M8.2 10.4V7a3.8 3.8 0 0 1 7.6 0v3.4", lerp(c, Color.White, .45f), 2.1f)
    iconPath(
        "M4.4 8.6h15.2l-1.2 11a2 2 0 0 1-2 1.8H7.6a2 2 0 0 1-2-1.8z", c, 1.6f,
        Brush.verticalGradient(listOf(lerp(c, Color.White, .30f), c, lerp(c, Color.Black, .35f)), startY = 8f, endY = 21.5f),
    )
    iconPath("M9 12.6a3 3 0 0 0 6 0", Color.Black.copy(alpha = .75f), 1.9f)
}

/** سر ربات راهنما برای دکمه‌ی سربرگ: سر گرد به رنگ تم، صفحه‌ی صورت تیره، دو چشم روشن و آنتن */
private fun DrawScope.robotHeadIcon(c: Color) {
    val u = size.width / 24f
    val eye = K.Accent
    drawLine(c, Offset(12f * u, 5.6f * u), Offset(12f * u, 2.8f * u), 1.6f * u, StrokeCap.Round)
    drawCircle(eye, 1.6f * u, Offset(12f * u, 2.4f * u))
    drawRoundRect(c, Offset(1.6f * u, 10f * u), Size(2.6f * u, 5.4f * u), CornerRadius(1.2f * u))
    drawRoundRect(c, Offset(19.8f * u, 10f * u), Size(2.6f * u, 5.4f * u), CornerRadius(1.2f * u))
    drawRoundRect(Brush.verticalGradient(listOf(lerp(c, Color.White, .35f), c, lerp(c, Color.Black, .35f)), startY = 5.5f * u, endY = 21f * u),
        Offset(3.6f * u, 5.6f * u), Size(16.8f * u, 15f * u), CornerRadius(5.2f * u))
    drawRoundRect(Color.Black.copy(alpha = .82f), Offset(5.6f * u, 9f * u), Size(12.8f * u, 8.2f * u), CornerRadius(3.6f * u))
    for (x in listOf(9.3f, 14.7f)) {
        drawCircle(eye.copy(alpha = .30f), 2.4f * u, Offset(x * u, 13.1f * u))
        drawCircle(eye, 1.5f * u, Offset(x * u, 13.1f * u))
        drawCircle(Color.White.copy(alpha = .9f), .55f * u, Offset((x - .5f) * u, 12.6f * u))
    }
    drawRoundRect(Color.White.copy(alpha = .35f), Offset(6.5f * u, 6.6f * u), Size(11f * u, 1.3f * u), CornerRadius(.7f * u))
}

// ================================================================== نوار پایین

/** اندازه‌های نوار پایین: بدنه، بلندی موج وسط، بیرون‌زدگی دکمه‌ی خانه از قله‌ی موج و قطر خود دکمه */
private val BAR_BODY = 58.dp
private val BAR_WAVE = 20.dp
private val BAR_FLOAT = 6.dp
private val HOME_BTN = 54.dp

/** موج و دکمه‌ی خانه تا این ارتفاع بالاتر از خود نوارند؛ تب‌های اسکرولی همین‌قدر آخرشان جای خالی می‌گذارند */
val NAV_RISE = BAR_WAVE + BAR_FLOAT

/** لبه‌ی بالای نوار: خط صاف با یک موج نرم رو به بالا درست وسط؛ گوشه‌ها گرد */
private object WaveShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val rise = BAR_WAVE.toPx()
        val r = 26.dp.toPx()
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
 * نوار سه تبی (۱.۵۵): شیشه‌ی مات تیره با لبه‌ی بالای باریک و روشن که وسطش یک موج نرم رو به بالا دارد؛ «خانه» یک دکمه‌ی گرد
 * شناور روی قله‌ی موج است و وقتی فعال است با رنگ تم می‌درخشد. دو تب کناری: آیکون و اسم؛ تب فعال به رنگ تم با یک خط نئونی
 * کوتاه زیرش. ترتیب با جهت زبان برمی‌گردد ([KTab]).
 */
@Composable
fun BottomBar(current: KTab, onSelect: (KTab) -> Unit) {
    val ac = K.Gold
    Box(Modifier.fillMaxWidth().padding(start = D.S3, end = D.S3, bottom = D.S2).height(BAR_BODY + BAR_WAVE + BAR_FLOAT)) {
        Box(
            Modifier.fillMaxWidth().height(BAR_BODY + BAR_WAVE).align(Alignment.BottomCenter)
                .drawBehind { liftShadow(WaveShape.createOutline(size, layoutDirection, this), 8.dp.toPx(), .55f) }
                .clip(WaveShape)
                .drawBehind {
                    // شیشه‌ی مات: تیره و نیمه‌شفاف، بالا کمی روشن‌تر؛ نور رنگ تم زیر دکمه‌ی خانه و رگه‌ی خیلی کمش پایین
                    drawRect(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.White, .10f).copy(alpha = .93f), lerp(K.BgMid, Color.Black, .5f).copy(alpha = .95f))))
                    drawRect(Brush.radialGradient(listOf(ac.copy(alpha = .16f), Color.Transparent), Offset(size.width / 2, BAR_WAVE.toPx()), 92.dp.toPx()))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, ac.copy(alpha = .05f)), startY = size.height * .5f))
                }
                .border(1.dp, Brush.verticalGradient(listOf(lerp(ac, Color.White, .55f).copy(alpha = .60f), Color.White.copy(alpha = .14f), ac.copy(alpha = .24f))), WaveShape),
        )
        Row(Modifier.fillMaxSize().selectableGroup()) {
            KTab.entries.forEach { t ->
                if (t == KTab.HOME) HomeTabButton(current == t, Modifier.weight(1f)) { onSelect(t) }
                else SideTab(t, current == t, Modifier.weight(1f)) { onSelect(t) }
            }
        }
    }
}

/** یک تب کناری: آیکون خطی، اسم و (وقتی فعال است) خط نئونی کوتاه */
@Composable
private fun SideTab(t: KTab, sel: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ac = K.Gold
    val ac2 = K.Gold2
    val c by animateColorAsState(if (sel) lerp(ac, Color.White, .12f) else NavIdle, tween(260), label = "navC")
    val lit by animateFloatAsState(if (sel) 1f else 0f, spring(dampingRatio = .6f, stiffness = 380f), label = "navL")
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().height(BAR_BODY).padding(horizontal = D.S1).clip(androidx.compose.foundation.shape.RoundedCornerShape(D.RL))
                .tab(sel, onClick).guideTarget(t.guide)
                .drawBehind {
                    if (lit < .01f) return@drawBehind
                    val w = 26.dp.toPx() * lit
                    drawRoundRect(
                        Brush.horizontalGradient(listOf(ac, ac2), startX = (size.width - w) / 2, endX = (size.width + w) / 2),
                        Offset((size.width - w) / 2, size.height - 5.dp.toPx()), Size(w, 2.5.dp.toPx()), CornerRadius(1.25.dp.toPx()),
                    )
                }.padding(bottom = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Canvas(Modifier.size(22.dp)) {
                if (lit > .01f) drawCircle(Brush.radialGradient(listOf(ac.copy(alpha = .30f * lit), Color.Transparent)), size.minDimension * 1.05f)
                navIcon(t, c)
            }
            Spacer(Modifier.height(3.dp))
            NavLabel(t, sel, c)
        }
    }
}

/** «خانه»: دکمه‌ی گرد شناور روی قله‌ی موج؛ فعال: پر از رنگ تم با هاله‌ی نئونی، غیرفعال: شیشه‌ی تیره با لبه‌ی رنگ تم */
@Composable
private fun HomeTabButton(sel: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ac = K.Gold
    val lit by animateFloatAsState(if (sel) 1f else 0f, tween(280), label = "homeL")
    val c by animateColorAsState(if (sel) lerp(ac, Color.White, .12f) else NavIdle, tween(260), label = "homeC")
    Column(modifier.fillMaxHeight().tab(sel, onClick).guideTarget(KTab.HOME.guide), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(HOME_BTN)
                .drawBehind {
                    val r = size.minDimension / 2
                    drawCircle(Color.Black.copy(alpha = .45f), r + 3.dp.toPx(), center + Offset(0f, 2.dp.toPx()))
                    for ((m, a) in listOf(9f to .10f, 6f to .16f, 3f to .30f)) drawCircle(ac.copy(alpha = a * lit), r + m.dp.toPx())
                }
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.White, .14f), lerp(K.BgMid, Color.Black, .45f))))
                .drawBehind {
                    drawCircle(Brush.linearGradient(listOf(K.GoldLight, ac, lerp(K.Gold2, K.GoldDeep, .35f))), alpha = lit)
                    drawOval(
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = .30f), Color.Transparent), endY = size.height * .46f),
                        Offset(size.width * .16f, size.height * .04f), Size(size.width * .68f, size.height * .44f),
                    )
                }
                .border(1.4.dp, Brush.verticalGradient(listOf(lerp(ac, Color.White, .7f), ac.copy(alpha = .75f), ac.copy(alpha = .55f))), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Canvas(Modifier.size(25.dp)) { navIcon(KTab.HOME, lerp(lerp(ac, Color.White, .25f), K.OnGold, lit)) } }
        Spacer(Modifier.height(4.dp))
        NavLabel(KTab.HOME, sel, c)
    }
}

@Composable
private fun NavLabel(t: KTab, sel: Boolean, c: Color) =
    T(t.title, size = 11.sp, color = if (sel) lerp(c, Color.White, .35f) else c, weight = if (sel) FontWeight.Black else FontWeight.SemiBold, maxLines = 1, fit = true)

/** لمس یک تب، بی موج لمس مستطیلی (انتخاب خودش دیده می‌شود) */
@Composable
private fun Modifier.tab(sel: Boolean, onClick: () -> Unit): Modifier =
    selectable(selected = sel, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab, onClick = onClick)

/** رنگ تب‌های انتخاب‌نشده: خاکستری سرد و نرم، یکسان در همه‌ی تم‌ها */
private val NavIdle = Color(0xFF9BA5A0)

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
