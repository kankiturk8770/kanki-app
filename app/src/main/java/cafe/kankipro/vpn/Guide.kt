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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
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
)

/** ۱.۴۷: هفت قدم کوتاه، فقط کنترل‌های اصلی صفحه‌ی خانه (اتصال، حالت‌ها، سرور، DNS، فروشگاه و اشتراک) */
val guideSteps = listOf(
    GuideStep(null, "سلام، من کانکی‌ام", "یه دور کوتاه می‌زنیم؛ هر جای صفحه رو بزنی، می‌ریم قدم بعد.",
        "Hi, I'm Kanki", "A quick tour; tap anywhere for the next step."),
    GuideStep("connect", "دکمه‌ی اتصال", "یه بار بزن تا با حالت روشن وصل شی؛ موقع اتصال دوباره بزنی لغو می‌شه، وقتی وصلی دوباره بزنی قطع می‌شه.",
        "Connect button", "Tap once to connect with the lit mode; tap again while connecting to cancel, or while connected to disconnect."),
    GuideStep("protocols", "حالت‌های اتصال", "دکمه‌های گرد دور اتصال، هر کدوم برای یه کار:",
        "Connection modes", "The round buttons around Connect, one job each:",
        points = listOf(
            "هوشمند" to "خودش کم‌پینگ‌ترین و پایدارترین سرور رو وصل می‌کنه.",
            "گیمینگ" to "پروتکل و سرور بازی رو خودت انتخاب می‌کنی.",
            "ضد فیلتر" to "برای محدودیت شدید: Xray، Amnezia، WireGuard و Hysteria2.",
        ),
        pointsEn = listOf(
            "Smart" to "Connects the lowest-ping, steadiest server by itself.",
            "Gaming" to "You pick the game protocol and server.",
            "Anti-filter" to "For heavy restrictions: Xray, Amnezia, WireGuard and Hysteria2.",
        )),
    GuideStep("server_card", "انتخاب سرور", "کشور و پروتکل فعال اینجاست، با برچسب «مستقیم» یا «تانل». بزنش تا کشور دیگه‌ای با همین پروتکل انتخاب کنی.",
        "Server picker", "Your country and active protocol, tagged Direct or Tunnel. Tap it to pick another country with the same protocol."),
    GuideStep("dns_bar", "DNS کانکی", "اگه اشتراکت داشته باشه: VPN نیست، فقط سایت‌ها و بازی‌های تحریمی رو باز می‌کنه و بقیه مستقیم می‌رن.",
        "Kanki DNS", "If your subscription has it: not a VPN, it only unblocks sanctioned sites and games; everything else goes direct."),
    GuideStep("store", "تمدید و خرید", "با این دکمه مستقیم می‌ری توی ربات تلگرام و اشتراکت رو تمدید می‌کنی؛ برگشتی، خودم تمدید رو اینجا نشونت می‌دم. حجم و روزهای باقی‌مونده توی تب «اشتراک» هست.",
        "Renew and buy", "This button takes you straight to the Telegram bot to renew your plan; when you come back, I'll show the renewal here. Data and days left are in the «Plan» tab."),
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

/**
 * پرده‌ی آموزش: همه‌جا تیره، بخش مورد نظر روشن با قاب طلایی، و حباب ربات کنارش.
 * onAnswer: جواب سؤال اول (Guide.asking): true «نشونم بده»، false «بعداً».
 */
@Composable
fun GuideOverlay(onAnswer: (Boolean) -> Unit = {}, onFinish: () -> Unit) {
    // آخرین قدم معتبر نگه داشته می‌شود تا هنگام محو شدن پرده، متن قدم اول چشمک نزند
    var idx by remember { mutableIntStateOf(0) }
    if (Guide.step >= 0) idx = Guide.step
    // سؤال اول یا قدم‌ها: همان که آخر نشان داده شد می‌ماند تا هنگام محو شدن، کارت دیگری چشمک نزند
    var showAsk by remember { mutableStateOf(false) }
    if (Guide.step >= 0) showAsk = false else if (Guide.asking) showAsk = true
    // the phone's back ends the tour like «skip» (it never reaches the screen behind the overlay)
    androidx.activity.compose.BackHandler(enabled = Guide.active) { Guide.stop(); onFinish() }
    AnimatedVisibility(visible = Guide.step >= 0 || Guide.asking, enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) {
        if (showAsk) {
            WelcomeAsk(onAnswer)
            return@AnimatedVisibility
        }
        val step = guideSteps[idx.coerceIn(0, guideSteps.lastIndex)]
        val last = idx == guideSteps.lastIndex
        val density = LocalDensity.current
        var origin by remember { mutableStateOf(Offset.Zero) }
        var box by remember { mutableStateOf(Size.Zero) }
        val pad = with(density) { 8.dp.toPx() }
        val raw = step.target?.let { Guide.targets[it] }?.takeIf { it.width > 2f && it.height > 2f }
        val hole = raw?.let { Rect(it.left - origin.x - pad, it.top - origin.y - pad, it.right - origin.x + pad, it.bottom - origin.y + pad) }
        val cx = box.width / 2; val cy = box.height / 2
        val spec = tween<Float>(380, easing = FastOutSlowInEasing)
        val l by animateFloatAsState(hole?.left ?: cx, spec, label = "l")
        val t by animateFloatAsState(hole?.top ?: cy, spec, label = "t")
        val r by animateFloatAsState(hole?.right ?: cx, spec, label = "r")
        val b by animateFloatAsState(hole?.bottom ?: cy, spec, label = "b")
        val holeAlpha by animateFloatAsState(if (hole != null) 1f else 0f, tween(250), label = "ha")
        val pulse by rememberInfiniteTransition(label = "gp").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "p")
        fun next() { if (last) { Guide.stop(); onFinish() } else Guide.next() }

        Box(
            Modifier.fillMaxSize()
                .onGloballyPositioned { origin = it.positionInRoot(); box = Size(it.size.width.toFloat(), it.size.height.toFloat()) }
                .pointerInput(idx) { detectTapGestures { next() } },
        ) {
            Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
                drawRect(Color(0xD9000000))
                if (holeAlpha > 0f) {
                    // هدف گرد (دکمه‌ی اتصال، دکمه‌های گرد): سوراخ گرد؛ بقیه گوشه‌گرد
                    val round = kotlin.math.abs((r - l) - (b - t)) < 24.dp.toPx()
                    val cr = CornerRadius(if (round) minOf(r - l, b - t) / 2 else 20.dp.toPx())
                    val tl = Offset(l, t); val sz = Size(r - l, b - t)
                    drawRoundRect(Color.Black, tl, sz, cr, blendMode = BlendMode.Clear, alpha = holeAlpha)
                    // قاب نئونی تپنده دور بخش روشن، با درخشش نرم
                    val grow = pulse * 10.dp.toPx()
                    drawRoundRect(K.Gold.copy(alpha = .45f * (1f - pulse) * holeAlpha), Offset(l - grow, t - grow), Size(sz.width + grow * 2, sz.height + grow * 2), CornerRadius(cr.x + grow), style = Stroke(2.dp.toPx()))
                    for ((w, a) in listOf(12f to .08f, 6f to .18f)) drawRoundRect(K.Gold.copy(alpha = a * holeAlpha), tl, sz, cr, style = Stroke(w.dp.toPx()))
                    drawRoundRect(K.GoldLight.copy(alpha = holeAlpha), tl, sz, cr, style = Stroke(2.dp.toPx()))
                }
            }

            // حباب ربات: اگر بخش روشن بالای صفحه است، زیرش؛ وگرنه بالایش
            // حباب جایی می‌رود که جای بیشتری دارد (قبلاً همیشه زیر بخش بالایی می‌رفت و دکمه‌ها از پایین صفحه بیرون می‌زدند)
            val placeBelow = hole != null && (box.height - hole.bottom) >= hole.top
            val bubbleMod = when {
                hole == null -> Modifier.align(Alignment.Center)
                placeBelow -> Modifier.align(Alignment.TopCenter).padding(top = with(density) { (hole.bottom + 14.dp.toPx()).coerceAtLeast(0f).toDp() })
                else -> Modifier.align(Alignment.BottomCenter).padding(bottom = with(density) { (box.height - hole.top + 14.dp.toPx()).coerceAtLeast(0f).toDp() })
            }
            GuideBubble(
                step, idx, last, bubbleMod.systemBarsPadding().padding(horizontal = D.PagePad, vertical = D.S2),
                onNext = { next() }, onBack = { Guide.back() }, onSkip = { Guide.stop(); onFinish() },
            )
        }
    }
}

/** سؤال اول ربات بعد از ورود: «برنامه رو نشونت بدم؟» */
@Composable
private fun WelcomeAsk(onAnswer: (Boolean) -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0xD9000000)).pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        KCard(Modifier.padding(horizontal = D.PagePad).widthIn(max = 420.dp).fillMaxWidth(), padding = D.S5, border = K.Gold.copy(alpha = .7f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RobotFace(52.dp)
                Spacer(Modifier.width(D.S3))
                T("سلام، من کانکی‌ام", size = 20.sp, color = K.Gold, weight = FontWeight.Black, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(D.S3))
            GuideBody("برنامه رو قدم‌به‌قدم نشونت بدم؟ اتصال، حالت‌ها، گیمینگ، سرورها، اشتراک و تنظیمات؛ کمتر از یه دقیقه.")
            Spacer(Modifier.height(D.S5))
            GoldButton("آره، نشونم بده", Modifier.fillMaxWidth()) { onAnswer(true) }
            Spacer(Modifier.height(D.S1))
            T("بعداً", size = 13.sp, color = K.Sub,
                modifier = Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(D.RS)).clickable { onAnswer(false) }
                    .padding(horizontal = D.S4, vertical = D.S3))
        }
    }
}

/**
 * حباب هر قدم: بالا نوار پیشرفت (یک تکه برای هر قدم)، بعد ربات کوچک و عنوان با «۵ از ۱۷»؛ متن تمام‌عرض زیرش
 * (نه فشرده کنار ربات) و نکته‌ها هر کدام یک خط جدا با نوار طلایی کنارش؛ پایین «رد کردن»، «قبلی» و «بعدی».
 */
@Composable
private fun GuideBubble(
    step: GuideStep, idx: Int, last: Boolean, modifier: Modifier,
    onNext: () -> Unit, onBack: () -> Unit, onSkip: () -> Unit,
) {
    val en = LangState.en
    KCard(modifier.widthIn(max = 440.dp).fillMaxWidth(), padding = D.S4, border = K.Gold.copy(alpha = .7f)) {
        Row(Modifier.fillMaxWidth().height(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            guideSteps.indices.forEach { i ->
                Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(if (i <= idx) K.Gold else Color.White.copy(alpha = .12f)))
            }
        }
        Spacer(Modifier.height(D.S3))
        Row(verticalAlignment = Alignment.CenterVertically) {
            RobotFace(36.dp, animate = false)
            Spacer(Modifier.width(D.S2))
            T(if (en) step.titleEn else step.title, size = 16.sp, color = K.Gold, weight = FontWeight.Black, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(D.S2))
            // ۱.۴۵: شمارنده با پهنای ثابت («۱ از ۱۷» تا «۱۷ از ۱۷») تا عنوان با هر قدم جابه‌جا نشود
            T(guideCounter(idx, guideSteps.size, en), size = 11.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1,
                modifier = Modifier.widthIn(min = 52.dp))
        }
        Spacer(Modifier.height(D.S2))
        // متن اگر جا نشد خودش اسکرول می‌خورد؛ دکمه‌ها همیشه کامل دیده می‌شوند
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            GuideBody(if (en) step.textEn else step.text)
            val points = if (en) step.pointsEn else step.points
            if (points.isNotEmpty()) {
                Spacer(Modifier.height(D.S2))
                points.forEach { (name, what) -> GuidePoint(name, what) }
            }
        }
        Spacer(Modifier.height(D.S3))
        // ۱.۲۹: دکمه‌ها کوچک‌تر و در همه‌ی قدم‌ها یک اندازه و یک جا («قبلی» در قدم اول کم‌رنگ می‌ماند، جابه‌جا نمی‌شود)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(D.S2)) {
            if (!last) T("رد کردن", size = 13.sp, color = K.Sub, modifier = Modifier.clip(RoundedCornerShape(D.RS)).clickable(onClick = onSkip).padding(horizontal = D.S2, vertical = D.S2))
            Spacer(Modifier.weight(1f))
            GuideBtn("قبلی", primary = false, enabled = idx > 0, onClick = onBack)
            GuideBtn(if (last) "تمام" else "بعدی", primary = true, onClick = onNext)
        }
    }
}

/** دکمه‌ی ربات: اندازه‌ی ثابت ۹۶×۴۰، برجسته (پر برای «بعدی»، خطی برای «قبلی») */
@Composable
private fun GuideBtn(text: String, primary: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    Box(
        Modifier.size(width = 96.dp, height = 40.dp).alpha(if (enabled) 1f else .35f)
            .then(if (primary) Modifier.goldFill(shape) else Modifier.goldGlass(shape))
            .pressable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { T(text, size = 14.sp, color = if (primary) K.OnGold else K.Text, weight = FontWeight.Black) }
}

/** متن بدنه‌ی ربات: فاصله‌ی خط بیشتر برای وزیرمتن، تا جمله‌های بلند فارسی خوانا بمانند */
@Composable
private fun GuideBody(text: String) {
    val s = tr(text)
    Text(
        s,
        style = TextStyle(
            fontFamily = Vazir, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 23.sp, color = K.Text,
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
                fontFamily = Vazir, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 21.sp, color = K.Text,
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
fun robotAlertFor(a: Account?, now: Long, error: String?, errorDetail: String?, closedNotice: String? = null, offer: AppApi.Offer? = null): RobotAlert? {
    if (error != null) {
        return when {
            // خطای DNS: پیشنهاد وصل شدن به VPN داده نمی‌شود، فقط پشتیبانی
            // ۱.۴۶: Private DNS گوشی: کار خود کاربر است، نه پشتیبانی
            errorDetail != null && errorDetail.startsWith("dns-private:") -> RobotAlert("err:dns-private", 1, error)
            errorDetail != null && errorDetail.startsWith("dns:") -> RobotAlert("err:$errorDetail", 2, error, "پشتیبانی", "support", errorDetail)
            error == "اشتراک شما DNS ندارد" -> RobotAlert("err:$error", 1, error)
            errorDetail != null -> RobotAlert("err:$errorDetail", 2, error, "انتخاب هوشمند", "smart", errorDetail)
            else -> RobotAlert("err:$error", 2, error)
        }
    }
    a ?: return null
    // پیام ادمین تا وقتی زمانش تمام نشده و کاربر نبسته‌اش
    a.notice?.let { n ->
        if (n.id != closedNotice && (n.until == 0L || n.until > now)) return RobotAlert("msg:${n.id}", 0, n.text)
    }
    offerAlert(a, now, offer)?.let { return it }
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

/**
 * ۱.۴۷: پیشنهاد تخفیف خرید اول وقتی تست رایگان رو به پایان است (نصف حجم یا بیشتر مصرف شده، کمتر از ۲۴ ساعت مانده، یا تمام
 * شده): «۱۵٪ تخفیف روی همه‌ی پلن‌ها» با زمان باقی‌مانده و دکمه‌ی «خرید با تخفیف». فقط با تخفیفی که پنل برای همین گوشی داده.
 */
fun offerAlert(a: Account, now: Long, offer: AppApi.Offer?): RobotAlert? {
    if (offer == null || !offer.activeAt(now)) return null
    val status = a.status.lowercase()
    val limit = a.limitGb
    val used = a.usedGb
    val half = limit != null && used != null && limit > 0 && used >= limit * .5
    val ending = a.expiresAt?.let { it - now <= DAY_MS } ?: false
    if (!half && !ending && status != "expired" && status != "limited") return null
    val hours = ((offer.until * 1000 - now + 3_599_999L) / 3_600_000L).coerceAtLeast(1)
    val left = if (hours <= 48) trf("فقط تا %d ساعت دیگه", hours.toInt()) else trf("فقط تا %d روز دیگه", ((hours + 23) / 24).toInt())
    return RobotAlert("offer", 0, trf("🎁 %d٪ تخفیف روی همه‌ی پلن‌ها! %s ⏳", offer.pct, left), "خرید با تخفیف", "offer")
}

/** حباب پیام ربات (روی صفحه‌ی اتصال و راهنمای اول هر تب) */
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
            // جمله‌ی فارسی با اسم لاتین (WireGuard، …): جهت راست‌به‌چپ قفل و هر تکه‌ی لاتین جدا، تا «…» و کلمه‌ها جابه‌جا نشوند
            T("\u200F" + tr(alert.text).replace(Regex("[A-Za-z0-9][A-Za-z0-9 .:/_-]*[A-Za-z0-9]|[A-Za-z0-9]")) { "\u2066" + it.value + "\u2069" }, size = 12.sp, color = K.Text, weight = FontWeight.Bold, maxLines = 3)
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

/** «۵ از ۱۷» (فارسی) یا «5 of 17»؛ قدم بیرون از بازه به نزدیک‌ترین قدم می‌چسبد */
fun guideCounter(idx: Int, total: Int, en: Boolean): String {
    val n = total.coerceAtLeast(1)
    val i = idx.coerceIn(0, n - 1) + 1
    return if (en) "$i of $n" else faDigits("$i") + " از " + faDigits("$n")
}
