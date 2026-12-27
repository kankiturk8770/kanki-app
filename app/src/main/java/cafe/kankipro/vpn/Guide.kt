package cafe.kankipro.vpn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ربات راهنما: آموزش قدم‌به‌قدم برنامه برای کاربر تازه + هشدارهای ربات روی صفحه‌ی اتصال

// ------------------------------------------------------------------ آموزش قدم‌به‌قدم

/**
 * یک قدم آموزش: کدام بخش روشن شود، ربات چه بگوید (فارسی و انگلیسی) و کجا باشد (تب، پنل گیمینگ / ضد فیلتر).
 * points: چند خط کوتاه «اسم: توضیح» زیر متن (مثل حالت‌ها یا پروتکل‌ها)، هر کدام جدا تا متن یکجا شلوغ نشود.
 */
class GuideStep(
    val target: String?,
    val title: String,
    val text: String,
    val titleEn: String,
    val textEn: String,
    val points: List<Pair<String, String>> = emptyList(),
    val pointsEn: List<Pair<String, String>> = emptyList(),
    val tab: KTab = KTab.HOME,
    val sheet: String? = null,
    /** بخش دوم همان قدم (دو دکمه‌ی حالت، دو طرف دکمه‌ی اتصال) */
    val also: String? = null,
)

/** شش قدم کوتاه، فقط کنترل‌های اصلی صفحه‌ی خانه (اتصال، حالت‌ها، سرور، تمدید و خرید) */
val guideSteps = listOf(
    GuideStep(null, "سلام، من کانکی‌ام", "یه دور کوتاه می‌زنیم؛ هر جای صفحه رو بزنی، می‌ریم قدم بعد.",
        "Hi, I'm Kanki", "A quick tour; tap anywhere for the next step."),
    GuideStep("connect", "دکمه‌ی اتصال", "وصل شدن فقط با همین دکمه‌ست: یه بار بزن تا بهترین سرور حالت روشن رو پیدا کنم و وصل شی. موقع اتصال دوباره بزنی لغو می‌شه، وقتی وصلی قطع می‌شه.",
        "Connect button", "This is the only button that connects: tap once and I find the best server of the lit mode. Tap again while connecting to cancel, or while connected to disconnect."),
    GuideStep("mode_filter", "حالت‌های اتصال", "یه بار بزن تا انتخاب بشه؛ دوباره بزن تا سرورها و تنظیماتش باز بشه.",
        "Connection modes", "Tap once to select; tap again to open its servers and settings.",
        points = listOf(
            "ضد فیلتر" to "حالت اصلی، برای همه‌ی برنامه‌ها.",
            "گیمینگ" to "کمترین پینگ، فقط برای بازی‌هات.",
        ),
        pointsEn = listOf(
            "Anti-filter" to "The main mode, for every app.",
            "Gaming" to "Lowest ping, only for your games.",
        ), also = "mode_game"),
    GuideStep("server_card", "سرور", "پیش از اتصال، سرور انتخابی اینجاست؛ حالت خودکار «ضد فیلتر» ممکنه سرور بهتری پیدا کنه. وقتی وصلی، سرور واقعی رو با برچسب «مستقیم» یا «تانل» می‌بینی. بزنش تا سرور دیگه‌ای با همین پروتکل انتخاب کنی.",
        "Server", "Before connecting, this is the chosen server; automatic Anti-filter may find a better one. Once connected it shows the real server, tagged Direct or Tunnel. Tap it to pick another server with the same protocol."),
    GuideStep("store", "تمدید و خرید", "با این دکمه مستقیم می‌ری توی ربات تلگرام و اشتراکت رو تمدید می‌کنی؛ برگشتی، خودم تمدید رو اینجا نشونت می‌دم. حجم و روزهای باقی‌مونده توی تب «اشتراک من» هست.",
        "Renew and buy", "This button takes you straight to the Telegram bot to renew your plan; when you come back, I'll show the renewal here. Data and days left are in the «My Subscription» tab."),
    GuideStep("robot", "من همین‌جام", "هر وقت سؤال داشتی روی من بزن تا این راهنما دوباره باز بشه.",
        "I'm right here", "Tap me whenever you have a question and this guide opens again."),
)

/** وضعیت آموزش و جای بخش‌هایی که باید روشن شوند */
object Guide {
    /** قدم فعلی؛ ‎-1 یعنی آموزش بسته است */
    var step by mutableIntStateOf(-1)
    /** بار اول بعد از ورود: ربات اول می‌پرسد آموزش بدهد یا نه */
    var asking by mutableStateOf(false)
    val targets = mutableStateMapOf<String, Rect>()
    val active get() = step >= 0
    /** from = 1: بعد از سؤال اول، که سلام کرده، از دکمه‌ی اتصال شروع می‌شود */
    fun start(from: Int = 0) { asking = false; step = from }
    fun next() { step = if (step + 1 >= guideSteps.size) -1 else step + 1 }
    fun back() { if (step > 0) step-- }
    fun stop() { step = -1 }
    val current: GuideStep? get() = guideSteps.getOrNull(step)
}

/** این بخش را برای آموزش علامت می‌زند (جایش روی صفحه ثبت می‌شود) */
fun Modifier.guideTarget(id: String): Modifier = onGloballyPositioned { Guide.targets[id] = it.boundsInRoot() }

/** سؤال اول ربات، پیش از قدم‌ها */
private const val ASK = -1

/**
 * گذر آموزش از یک قدم به قدم بعدی با یک ساعت ([p]) برای هر سه: نور، کارت و نوک کارت. نیمه‌ی اول هر سه سر جای خودشان محو می‌شوند، نیمه‌ی دوم قدم
 * بعدی درست روی بخش خودش پیدا می‌شود؛ هیچ نوری از روی صفحه رد نمی‌شود. فقط نور دو بخش کنار هم ([slides]، مثل دو دکمه‌ی سربرگ) روشن می‌ماند و
 * نوک کارت را با خودش از یکی به دیگری می‌برد. قدمی که وسط راه بیاید از همان چیزی که روی صفحه است شروع می‌کند.
 */
@Stable
private class TourMotion(first: Int) {
    /** قدمی که کارتش روی صفحه است */
    var shown by mutableIntStateOf(first)
        private set
    private var goal by mutableIntStateOf(first)
    private var p by mutableFloatStateOf(1f)
    private var slides by mutableStateOf(false)
    private var before by mutableStateOf<List<Rect>>(emptyList())
    private var cardFrom = 1f
    private var spotFrom = 1f

    private fun through(from: Float): Float = if (p < .5f) from * (1f - 2f * p) else 2f * p - 1f

    val card: Float get() = through(cardFrom)
    val spot: Float get() = if (slides) spotFrom + (1f - spotFrom) * p else through(spotFrom)

    fun spots(of: (Int) -> List<Rect>): List<Rect> = when {
        slides -> before.zip(of(goal)) { a, b -> lerp(a, b, FastOutSlowInEasing.transform(p)) }
        p < .5f -> before
        else -> of(goal)
    }

    suspend fun go(next: Int, reach: Float, of: (Int) -> List<Rect>) {
        if (next == goal) return
        val now = spots(of)
        val to = of(next)
        cardFrom = card
        spotFrom = spot
        before = now
        goal = next
        slides = now.size == 1 && to.size == 1 && now[0].inflate(reach).overlaps(to[0])
        p = 0f
        animate(0f, 1f, animationSpec = tween(STEP_MS, easing = LinearEasing)) { v, _ ->
            p = v
            if (v >= .5f) shown = next
        }
    }
}

/**
 * پرده‌ی آموزش: همه‌جا تیره، بخش مورد نظر روشن با قاب طلایی، و حباب ربات کنارش.
 * onAnswer: جواب سؤال اول (Guide.asking): true «نشونم بده»، false «بعداً».
 */
@Composable
fun GuideOverlay(onAnswer: (Boolean) -> Unit = {}, onFinish: () -> Unit) {
    val now = if (Guide.step >= 0) Guide.step else if (Guide.asking) ASK else null
    // آخرین قدم معتبر نگه داشته می‌شود تا هنگام محو شدن پرده کارت دیگری چشمک نزند
    var idx by remember { mutableIntStateOf(now ?: ASK) }
    if (now != null) idx = now
    // the phone's back ends the tour like «skip» (it never reaches the screen behind the overlay)
    androidx.activity.compose.BackHandler(enabled = Guide.active) { Guide.stop(); onFinish() }
    val edges = SafeEdges
    AnimatedVisibility(visible = now != null, enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) {
        val density = LocalDensity.current
        val tour = remember { TourMotion(idx) }
        var origin by remember { mutableStateOf(Offset.Zero) }
        var box by remember { mutableStateOf(Size.Zero) }
        val of: (Int) -> List<Rect> = remember(density) {
            { step ->
                val s = guideSteps.getOrNull(step)
                listOfNotNull(s?.target, s?.also).mapNotNull { Guide.targets[it] }.filter { it.width > 2f && it.height > 2f }
                    .map { spotOf(it.translate(-origin.x, -origin.y), box, density.density) }
            }
        }
        LaunchedEffect(idx) { tour.go(idx, with(density) { NEAR.toPx() }, of) }
        val spots by remember(tour, of) { derivedStateOf { tour.spots(of) } }
        val pulse by rememberInfiniteTransition(label = "gp").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "p")
        fun next() { if (idx == guideSteps.lastIndex) { Guide.stop(); onFinish() } else Guide.next() }

        Box(
            Modifier.fillMaxSize().touchable(now != null)
                .onGloballyPositioned { origin = it.positionInRoot(); box = Size(it.size.width.toFloat(), it.size.height.toFloat()) }
                .pointerInput(Unit) { detectTapGestures { if (idx != ASK) next() } },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val seen = tour.spot
                // نوری که تازه می‌آید از کمی بزرگ‌تر روی بخش خودش می‌نشیند
                val lit = spots.map { it.inflate((1f - seen) * SPOT_PULSE.toPx()) }
                // پرده با سوراخ واقعی (بی لایه‌ی جدا): خود بخش زیرش دیده می‌شود؛ سوراخ نیمه‌پیدا به همان اندازه تیره است
                var veil = Path().apply { addRect(Rect(Offset.Zero, size)) }
                lit.forEach { s -> veil = Path.combine(PathOperation.Difference, veil, Path().apply { addRoundRect(RoundRect(s, spotCorner(s))) }) }
                drawPath(veil, VEIL)
                for (s in lit) {
                    val cr = spotCorner(s)
                    if (seen < 1f) drawRoundRect(VEIL.copy(alpha = VEIL.alpha * (1f - seen)), s.topLeft, s.size, cr)
                    // قاب نئونی تپنده دور بخش روشن، با درخشش نرم
                    // موج و درخشش دکمه‌های کوچک سربرگ کوتاه‌تر است: نه به دکمه‌ی کناری می‌رسد، نه از لبه‌ی صفحه بیرون می‌زند
                    val small = s.minDimension < SMALL_SPOT.toPx()
                    val grow = pulse * (if (small) SMALL_PULSE else SPOT_PULSE).toPx()
                    drawRoundRect(K.Gold.copy(alpha = .45f * (1f - pulse) * seen), Offset(s.left - grow, s.top - grow), Size(s.width + grow * 2, s.height + grow * 2), CornerRadius(cr.x + grow), style = Stroke(2.dp.toPx()))
                    for ((w, a) in if (small) listOf(5f to .16f) else listOf(12f to .08f, 6f to .18f)) drawRoundRect(K.Gold.copy(alpha = a * seen), s.topLeft, s.size, cr, style = Stroke(w.dp.toPx()))
                    drawRoundRect(K.GoldLight.copy(alpha = seen), s.topLeft, s.size, cr, style = Stroke(2.dp.toPx()))
                }
            }

            // حباب ربات جایی می‌رود که جای بیشتری دارد (بالا یا پایین بخش‌های روشن)، همیشه بیرون موج قاب نور؛ حاشیه‌ی نوارهای سیستم
            // فقط در همان لبه‌ای که حباب به آن می‌رسد کم می‌شود، تا روی گوشی کوچک جای متن هدر نرود
            val top = spots.minOfOrNull { it.top } ?: 0f
            val bottom = spots.maxOfOrNull { it.bottom } ?: 0f
            val over = edges.getTop(density).toFloat()
            val under = edges.getBottom(density).toFloat()
            val below = box.height - under - bottom >= top - over
            val place = when {
                spots.isEmpty() -> Modifier.align(Alignment.Center).safeEdges().padding(vertical = D.S2)
                below -> Modifier.align(Alignment.TopCenter).windowInsetsPadding(edges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(top = with(density) { bottom.coerceAtLeast(0f).toDp() } + BUBBLE_GAP, bottom = D.S2)
                else -> Modifier.align(Alignment.BottomCenter).windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(bottom = with(density) { (box.height - top).coerceAtLeast(0f).toDp() } + BUBBLE_GAP, top = D.S2)
            }.padding(horizontal = D.PagePad).graphicsLayer { alpha = tour.card; compositingStrategy = CompositingStrategy.ModulateAlpha }
            val step = tour.shown
            if (step == ASK) WelcomeAsk(place, onAnswer)
            else GuideBubble(guideSteps[step], step, step == guideSteps.lastIndex, tight = box.height - over - under < with(density) { SHORT.toPx() }, place, onNext = ::next, onBack = { Guide.back() }, onSkip = { Guide.stop(); onFinish() })
            // نوک حباب: از لبه‌ی کارت درست به هر بخش روشن
            Canvas(Modifier.fillMaxSize()) {
                val half = minOf(BUBBLE_MAX.toPx() / 2, size.width / 2 - D.PagePad.toPx()) - 34.dp.toPx()
                for (s in spots) {
                    val x = s.center.x.coerceIn(center.x - half, center.x + half)
                    val base = if (below) bottom.coerceAtLeast(0f) + BUBBLE_GAP.toPx() else top - BUBBLE_GAP.toPx()
                    pointer(Offset(x, base), if (below) -1f else 1f, tour.card)
                }
            }
        }
    }
}

private val VEIL = Color(0xD9000000)

/** زمان رفتن از یک قدم به قدم بعدی */
private const val STEP_MS = 360

/** دو بخش نزدیک‌تر از این کنار هم‌اند و نور بینشان می‌لغزد */
private val NEAR = 24.dp

/** قاب تپنده تا این فاصله از لبه‌ی بخش روشن بیرون می‌زند */
private val SPOT_PULSE = 10.dp

/** صفحه‌ی کوتاه‌تر از این: کارت راهنما جمع‌وجورتر است تا متنش بی اسکرول جا شود */
private val SHORT = 720.dp

/** فاصله‌ی کارت راهنما از بخش روشن: همیشه بیرون موج قاب نور */
private val BUBBLE_GAP = SPOT_PULSE + D.S3

/** نور کوچک‌تر از این یکی از دکمه‌های گرد سربرگ است، و موجش فقط تا این فاصله می‌رود */
private val SMALL_SPOT = 60.dp
internal val SMALL_PULSE = 4.dp

/**
 * نور دور یک بخش ([target]، در مختصات خود پرده): همان بخش که از هر چهار طرف یک اندازه بزرگ شده، پس همیشه هم‌مرکز با آن است. دکمه‌های کوچک
 * سربرگ حاشیه‌ی کمتری می‌گیرند تا نورشان به دکمه‌ی کناری نرسد، و هر بخشی که به لبه‌ی صفحه نزدیک است فقط تا جایی که کامل در صفحه بماند.
 */
internal fun spotOf(target: Rect, box: Size, density: Float): Rect {
    val want = (if (target.minDimension <= 44f * density) 4f else 8f) * density
    val edge = 4f * density
    val room = minOf(target.left, target.top, minOf(box.width - target.right, box.height - target.bottom)) - edge
    return target.inflate(if (box == Size.Zero) want else minOf(want, room).coerceAtLeast(0f))
}

/** پهنای بیشینه‌ی کارت راهنما */
private val BUBBLE_MAX = 440.dp

/** مثلث کوچک روی لبه‌ی کارت راهنما ([base])، رو به بالا (dir = ‎-1) یا پایین؛ لبه‌اش ادامه‌ی لبه‌ی کارت است */
private fun DrawScope.pointer(base: Offset, dir: Float, alpha: Float) {
    val w = 11.dp.toPx()
    val h = 12.dp.toPx() * dir
    val into = -1.5.dp.toPx() * dir
    val sides = Path().apply { moveTo(base.x - w, base.y + into); lineTo(base.x, base.y + h); lineTo(base.x + w, base.y + into) }
    drawPath(Path().apply { addPath(sides); close() }, lerp(K.BgMid, K.Gold, .16f), alpha = alpha)
    drawPath(sides, K.Gold.copy(alpha = .8f * alpha), style = Stroke(1.4.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
}

/** هدف گرد (دکمه‌ی اتصال، دکمه‌های بالا): سوراخ گرد؛ بقیه (دو حالت با اسم زیرشان، کارت‌ها) گوشه‌گرد */
private fun DrawScope.spotCorner(r: Rect): CornerRadius {
    val round = kotlin.math.abs(r.width - r.height) < 24.dp.toPx() && r.minDimension !in 72.dp.toPx()..124.dp.toPx()
    return CornerRadius(if (round) r.minDimension / 2 else 26.dp.toPx())
}

/** سؤال اول ربات بعد از ورود: «برنامه رو نشونت بدم؟» */
@Composable
private fun WelcomeAsk(modifier: Modifier, onAnswer: (Boolean) -> Unit) {
    KCard(modifier.widthIn(max = 420.dp).fillMaxWidth(), padding = D.S5, border = K.Gold.copy(alpha = .7f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RobotFace(52.dp)
            Spacer(Modifier.width(D.S3))
            T("سلام، من کانکی‌ام", size = 20.sp, color = K.Gold, weight = FontWeight.Black, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(D.S3))
        GuideBody("برنامه رو قدم‌به‌قدم نشونت بدم؟ دکمه‌ی اتصال، حالت‌ها، سرور و تمدید؛ کمتر از یه دقیقه.")
        Spacer(Modifier.height(D.S5))
        GoldButton("آره، نشونم بده", Modifier.fillMaxWidth()) { onAnswer(true) }
        Spacer(Modifier.height(D.S1))
        T("بعداً", size = 13.sp, color = K.Sub,
            modifier = Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(D.RS)).clickable { onAnswer(false) }
                .padding(horizontal = D.S4, vertical = D.S3))
    }
}

/**
 * حباب هر قدم: بالا نوار پیشرفت (یک تکه برای هر قدم)، بعد ربات کوچک و عنوان با «5 از 6»؛ متن تمام‌عرض زیرش
 * (نه فشرده کنار ربات) و نکته‌ها هر کدام یک خط جدا با نوار طلایی کنارش؛ پایین «رد کردن»، «قبلی» (از قدم دوم) و «بعدی».
 */
@Composable
private fun GuideBubble(
    step: GuideStep, idx: Int, last: Boolean, tight: Boolean, modifier: Modifier,
    onNext: () -> Unit, onBack: () -> Unit, onSkip: () -> Unit,
) {
    val en = LangState.en
    val gap = if (tight) D.S2 else D.S3
    KCard(modifier.widthIn(max = BUBBLE_MAX).fillMaxWidth(), padding = if (tight) D.S4 else D.S5, border = K.Gold.copy(alpha = .7f)) {
        Row(Modifier.fillMaxWidth().height(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            guideSteps.indices.forEach { i ->
                Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(if (i <= idx) K.Gold else Color.White.copy(alpha = .12f)))
            }
        }
        Spacer(Modifier.height(gap))
        Row(verticalAlignment = Alignment.CenterVertically) {
            RobotFace(36.dp, animate = false)
            Spacer(Modifier.width(D.S2))
            T(if (en) step.titleEn else step.title, size = 16.sp, color = K.Gold, weight = FontWeight.Black, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(D.S2))
            // ۱.۴۵: شمارنده با پهنای ثابت («1 از 6» تا «6 از 6») تا عنوان با هر قدم جابه‌جا نشود
            T(guideCounter(idx, guideSteps.size, en), size = 11.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1,
                modifier = Modifier.widthIn(min = 52.dp))
        }
        Spacer(Modifier.height(gap))
        // متن اگر جا نشد خودش اسکرول می‌خورد (لبه‌اش محو، نه بریده)؛ دکمه‌ها همیشه کامل دیده می‌شوند
        val scroll = rememberScrollState()
        Column(Modifier.weight(1f, fill = false).bottomFade(scroll).verticalScroll(scroll)) {
            GuideBody(if (en) step.textEn else step.text, tight)
            val points = if (en) step.pointsEn else step.points
            if (points.isNotEmpty()) {
                Spacer(Modifier.height(gap))
                points.forEach { (name, what) -> GuidePoint(name, what) }
            }
        }
        Spacer(Modifier.height(if (tight) D.S3 else D.S4))
        // «بعدی» در همه‌ی قدم‌ها یک اندازه و یک جا؛ قدم اول «قبلی» ندارد
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(D.S2)) {
            if (!last) T("رد کردن", size = 13.sp, color = K.Sub, modifier = Modifier.clip(RoundedCornerShape(D.RS)).clickable(onClick = onSkip).padding(horizontal = D.S2, vertical = D.S2))
            Spacer(Modifier.weight(1f))
            if (idx > 0) GuideBtn("قبلی", primary = false, onClick = onBack)
            GuideBtn(if (last) "تمام" else "بعدی", primary = true, onClick = onNext)
        }
    }
}

/** دکمه‌ی ربات: اندازه‌ی ثابت ۹۶×۴۰، برجسته (پر برای «بعدی»، خطی برای «قبلی») */
@Composable
private fun GuideBtn(text: String, primary: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    Box(
        Modifier.size(width = 96.dp, height = 40.dp)
            .then(if (primary) Modifier.goldFill(shape) else Modifier.goldGlass(shape))
            .pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { T(text, size = 14.sp, color = if (primary) K.OnPrimary else K.Text, weight = FontWeight.Black) }
}

/** متن بدنه‌ی ربات: فاصله‌ی خط بیشتر برای وزیرمتن، تا جمله‌های بلند فارسی خوانا بمانند */
@Composable
private fun GuideBody(text: String, tight: Boolean = false) {
    val s = latinDigits(tr(text))
    Text(
        s,
        style = TextStyle(
            fontFamily = Vazir, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = if (tight) 23.sp else 25.sp, color = K.Text,
            textDirection = if (s.any { it in '؀'..'ۿ' }) TextDirection.Rtl else TextDirection.Content,
        ),
    )
}

/** یک نکته: نوار طلایی باریک کنار خط، اسم پررنگ به رنگ تم و توضیحش پشت سرش */
@Composable
private fun GuidePoint(name: String, what: String) {
    val n = tr(name)
    val w = tr(what)
    Row(Modifier.fillMaxWidth().padding(vertical = D.S1).height(IntrinsicSize.Min)) {
        Box(Modifier.width(2.dp).fillMaxHeight().clip(CircleShape).background(K.Gold.copy(alpha = .7f)))
        Spacer(Modifier.width(D.S2))
        Text(
            buildAnnotatedString {
                pushStyle(androidx.compose.ui.text.SpanStyle(color = K.Gold, fontWeight = FontWeight.Bold))
                append(n)
                pop()
                append(if (LangState.en) ": " else "‏: ")
                append(w)
            },
            style = TextStyle(
                fontFamily = Vazir, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 23.sp, color = K.Text,
                textDirection = if (LangState.en) TextDirection.Ltr else TextDirection.Rtl,
            ),
        )
    }
}

// ------------------------------------------------------------------ هشدارهای ربات

/** پیام ربات روی صفحه‌ی اتصال. level: ۰ راهنما، ۱ هشدار، ۲ خطر */
data class RobotAlert(
    val id: String,
    val level: Int,
    val text: String,
    val action: String? = null,
    val actionId: String? = null,
    val detail: String? = null,
)

private const val DAY_MS = 86_400_000L

/** پیام مناسب ربات بر اساس وضعیت اشتراک و آخرین خطا (یا null اگر همه‌چیز خوب است) */
fun robotAlertFor(a: Account?, now: Long, error: String?, errorDetail: String?): RobotAlert? {
    if (error != null) {
        return when {
            errorDetail != null -> RobotAlert("err:$errorDetail", 2, error, "اتصال خودکار", "auto", errorDetail)
            else -> RobotAlert("err:$error", 2, error)
        }
    }
    a ?: return null
    when (a.status.lowercase()) {
        "expired" -> return RobotAlert("expired", 2, "اشتراکت تموم شده 😔 برای ادامه از ربات تمدیدش کن.", "تمدید", "renew")
        "limited" -> return RobotAlert("limited", 2, "حجم اشتراکت تموم شده! با تمدید دوباره وصل می‌شی 🚀", "تمدید", "renew")
        "disabled", "inactive", "frozen", "suspended" -> return RobotAlert("inactive", 2, "اشتراکت غیرفعاله. با پشتیبانی در تماس باش 💬", "پشتیبانی", "support")
    }
    val limit = a.limitGb
    val used = a.usedGb
    if (limit != null && used != null && limit > 0) {
        val left = (limit - used).coerceAtLeast(0.0)
        if (left <= maxOf(1.0, limit * .10)) {
            // فاصله‌ی نشکن بین عدد و واحد، تا «MB» به خط بعد نرود
            val txt = trf("حجمت داره تموم می‌شه! فقط %s مونده ⚠️", ltr(formatBytes((left * 1073741824.0).toLong())))
            return RobotAlert("lowdata", 1, txt, "تمدید", "renew")
        }
    }
    val exp = a.expiresAt
    if (exp != null && exp - now <= 3 * DAY_MS) {
        val days = ((exp - now + DAY_MS - 1) / DAY_MS).coerceAtLeast(0)
        val txt = if (days <= 1) tr("کمتر از یک روز از اشتراکت مونده! ⏳") else trf("فقط %d روز از اشتراکت مونده ⏳", days)
        return RobotAlert("fewdays", 1, txt, "تمدید", "renew")
    }
    return null
}

/** حباب پیام ربات (روی صفحه‌ی اتصال و راهنمای اول تنظیمات) */
@Composable
fun RobotBanner(alert: RobotAlert, modifier: Modifier = Modifier, onAction: (String) -> Unit = {}, onClose: () -> Unit) {
    val c = when (alert.level) { 2 -> K.Red; 1 -> K.Warn; else -> K.Gold }
    val shape = RoundedCornerShape(D.RM)
    var showDetail by remember(alert.id) { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().goldGlass(shape, tint = c)
            .padding(start = D.S2, end = D.S1, top = D.S2, bottom = D.S2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RobotFace(D.IconBox)
        Spacer(Modifier.width(D.S2))
        Column(Modifier.weight(1f)) {
            T(alertWords(alert.text), size = 12.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 3)
            alert.detail?.let { d ->
                T(if (showDetail) "▲ جزئیات" else "▼ جزئیات", size = 11.sp, color = K.Sub, modifier = Modifier.clickable { showDetail = !showDetail }.padding(vertical = 2.dp))
                if (showDetail) T(d, size = 10.sp, color = K.Sub, font = Poppins, weight = FontWeight.SemiBold, ltr = true)
            }
        }
        alert.action?.let { a ->
            Spacer(Modifier.width(6.dp))
            if (alert.level == 0) SmallLine(a, onClick = { onAction(alert.actionId ?: "") })
            else SmallGold(a, onClick = { onAction(alert.actionId ?: "") })
        }
        Box(
            Modifier.size(D.S6 + D.S1).clip(CircleShape).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { T("✕", size = 12.sp, color = K.Sub, font = Poppins, ltr = true) }
    }
}

private val LATIN_RUN = Regex("[A-Za-z0-9][A-Za-z0-9 .:/_-]*[A-Za-z0-9]|[A-Za-z0-9]")

/**
 * متن هشدار به زبان برنامه. جمله‌ی فارسی با اسم لاتین (WireGuard، …): جهت راست‌به‌چپ قفل و هر تکه‌ی لاتین جدا، تا «…» و کلمه‌ها جابه‌جا نشوند؛
 * جمله‌ی انگلیسی دست نخورده، چون همان قفل ترتیب کلمه‌ها و نقطه‌گذاری‌اش را به هم می‌ریخت.
 */
internal fun alertWords(text: String): String {
    val s = tr(text)
    return if (LangState.en) s else "\u200F" + s.replace(LATIN_RUN) { "\u2066" + it.value + "\u2069" }
}

/** «5 از 17» (فارسی) یا «5 of 17»؛ قدم بیرون از بازه به نزدیک‌ترین قدم می‌چسبد */
fun guideCounter(idx: Int, total: Int, en: Boolean): String {
    val n = total.coerceAtLeast(1)
    val i = idx.coerceIn(0, n - 1) + 1
    return if (en) "$i of $n" else "$i از $n"
}
