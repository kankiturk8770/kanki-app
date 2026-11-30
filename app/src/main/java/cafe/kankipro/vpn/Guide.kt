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

val guideSteps = listOf(
    GuideStep(null, "سلام، من کانکی‌ام", "یه دور کوتاه توی برنامه می‌زنیم تا بدونی هر چیزی کجاست. هر جای صفحه رو بزنی، می‌ریم قدم بعد.",
        "Hi, I'm Kanki", "Let's take a short tour so you know where everything is. Tap anywhere to go to the next step."),
    GuideStep("connect", "دکمه‌ی اتصال", "قلب برنامه همین دکمه‌ست. یه بار بزن تا با حالتی که کنارش روشنه وصل شی:",
        "Connect button", "This button is the heart of the app. Tap once to connect with the mode that's lit next to it:",
        points = listOf(
            "اتصال" to "یعنی آماده‌ای؛ اسم حالت انتخابی زیرش نوشته شده.",
            "در حال اتصال" to "حلقه‌ی دور دکمه تکه‌تکه روشن می‌شه و من بهترین راه رو امتحان می‌کنم. اگه نخواستی، همین موقع دوباره بزن تا لغو بشه.",
            "متصل" to "کل حلقه و نشان پاور روشن می‌شن و زمان اتصال وسط دکمه می‌شمره. برای قطع، یه بار دیگه بزن.",
        ),
        pointsEn = listOf(
            "Connect" to "means you're ready; the selected mode is written under it.",
            "Connecting" to "the ring around the button lights up piece by piece while I try the best way. Changed your mind? Tap again to cancel.",
            "Connected" to "the whole ring and the power mark light up and the connection time counts in the middle. Tap once more to disconnect.",
        )),
    GuideStep("map", "نقشه", "می‌بینی کجایی و به کدوم کشور وصلی. هر پرچم گرد یه سروره؛ نقطه‌ی «شما» جای خودته. وقتی وصلی یه پرتو نورانی از تو تا سرور کشیده می‌شه و بسته‌ها روش جریان دارن، و بالای نقشه «IP شما» کشور تازه‌ت رو می‌گه.",
        "Map", "Shows where you are and which country you're connected to. Each round flag is a server; the You dot is you. When you're connected a glowing beam runs from you to the server with packets flowing on it, and Your IP at the top shows your new country."),
    GuideStep("protocols", "حالت‌های اتصال", "دور دکمه‌ی اتصال چهار دکمه‌ی گرد روی یه مداره، دو تا هر طرف؛ هر حالت برای یه کاره. حالتی که باهاش وصلی، یه نور دورش می‌چرخه:",
        "Connection modes", "Round buttons sit on an orbit around the connect button, two on each side, one job each. The mode you're connected with has a light circling it:",
        points = listOf(
            "هوشمند" to "فقط سرورهای ضد فیلتر (Xray، Amnezia، WireGuard، Hysteria2) رو بی‌صدا می‌سنجه و به کم‌پینگ‌ترین و پایدارترین وصل می‌شه.",
            "گیمینگ" to "برای بازی؛ پنلش باز می‌شه و پروتکل و سرور رو خودت انتخاب می‌کنی.",
            "ضد فیلتر" to "وقتی محدودیت شبکه شدیده؛ مثل گیمینگ پنلش باز می‌شه: Xray، Amnezia، WireGuard و Hysteria2، مستقیم یا تانل.",
            "DNS" to "اگه اشتراکت داشته باشه پایین سمت ضد فیلتر میاد. VPN نیست؛ فقط سایت‌ها و بازی‌های تحریمی رو باز می‌کنه و بقیه مستقیم می‌رن.",
        ),
        pointsEn = listOf(
            "Smart" to "Quietly measures only the anti-filter servers (Xray, Amnezia, WireGuard, Hysteria2) and connects the lowest-ping, steadiest one.",
            "Gaming" to "For games; its panel opens and you pick the protocol and the server.",
            "Anti-filter" to "For heavy network restrictions; like Gaming, its panel opens: Xray, Amnezia, WireGuard and Hysteria2, direct or tunnel.",
            "DNS" to "Shows under Anti-filter if your subscription has it. Not a VPN; it only unblocks sanctioned sites and games, everything else goes direct.",
        )),
    GuideStep("stats", "پینگ، دانلود و آپلود", "وقتی وصلی، اینجا زنده عوض می‌شن: پینگ (با نوار ضربان کنارش)، سرعت دانلود و آپلود همین لحظه. پینگ سبز یعنی عالی، زرد متوسط، قرمز بد.",
        "Ping, download and upload", "While you're connected these update live: ping (with its heartbeat line), and your download and upload speed right now. A good ping uses the theme colour, yellow is so-so, red is bad."),
    GuideStep("game_fams", "پروتکل‌های گیمینگ", "همه روی UDP‌ان، مثل خود بازی. فقط اونایی که توی اشتراکت هست دیده می‌شن:",
        "Gaming protocols", "All run on UDP, like the game itself. Only the ones in your subscription are shown:",
        points = listOf(
            "KANKI MIX" to "پروتکل خود کانکی؛ کمترین لگ و پکت‌لاس. اگه وای‌فای افت کنه، دیتای گوشی هم کمک می‌کنه و پورت رو بی‌قطعی عوض می‌کنه.",
            "WireGuard" to "سبک و سریع، با کمترین پینگ وقتی مسیر باز باشه.",
            "AmneziaWG" to "مثل WireGuard، ولی روی شبکه‌ی محدود هم وصل می‌مونه.",
        ),
        pointsEn = listOf(
            "KANKI MIX" to "Kanki's own protocol, the lowest lag and packet loss. If Wi-Fi drops packets, mobile data helps and the port changes without a cut.",
            "WireGuard" to "Light and fast, the lowest ping when the route is open.",
            "AmneziaWG" to "Like WireGuard, but it stays connected on restricted networks too.",
        ), sheet = "game"),
    GuideStep("game_only", "بازی‌ها و تنظیمات", "چرخ‌دنده ← «انتخاب بازی‌ها» و تنظیمات هر هسته. در گیمینگ با هر پروتکلی که وصل شوی فقط بازی‌های این فهرست اینترنت دارن و بقیه‌ی برنامه‌ها تا قطع بسته‌اند، پس پینگ پایدارتر می‌مونه. سرویس‌های گوگل (برای ورود به بازی) باز می‌مونن؛ پلی‌استور و کروم بسته‌ان تا دانلودشون جای بازی رو نگیره. بازی‌های نصب‌شده خودشون میان؛ با «افزودن بازی» هر برنامه‌ی دیگه رو هم اضافه کن. اندروید ۱۰ به بالا.",
        "Games and settings", "Gear → Choose games, plus each core's settings. In gaming, whatever protocol you connect with, only the games on this list get internet and other apps are closed until you disconnect, so your ping stays steadier. Google services stay open for game login; Play Store and Chrome stay closed so their downloads never take the game's line. Installed games come by themselves; add any other app with Add a game. Android 10 and later.", sheet = "game"),
    GuideStep("game_list", "تانل یا مستقیم", "هر کانفیگ یه کارته با برچسب «مستقیم» یا «تانل»؛ با «همه / مستقیم / تانل» بالای فهرست فقط همون‌ها رو ببین. «تانل» از سرور ایران رد می‌شه و وقتی محدودیت زیاده بهتره؛ «مستقیم» معمولاً پینگ کمتری داره. «بهترین سرور» خودش پایدارترین رو وصل می‌کنه.",
        "Tunnel or direct", "Each config is a card tagged Direct or Tunnel; use All / Direct / Tunnel above the list to see just those. Tunnel goes through the Iran server and is better when restrictions are heavy; Direct usually has a lower ping. Best server connects the steadiest by itself.", sheet = "game"),
    GuideStep(null, "اگه پینگ بالا رفت", "گاهی توی ایران UDP محدود می‌شه و پینگ یه کم بالا می‌ره. اون موقع تانل یا یه پروتکل دیگه رو امتحان کن.",
        "If your ping goes up", "Sometimes UDP is restricted in Iran and your ping rises a little. Then try the tunnel or another protocol.", sheet = "game"),
    GuideStep("filter_list", "پنل ضد فیلتر", "یه لمس روی کاشی ضد فیلتر همین پنل رو باز می‌کنه: Xray، Amnezia، WireGuard و Hysteria2، مستقیم یا تانل. «اتصال خودکار» خودش بهترین راه رو پیدا و وصل می‌کنه.",
        "Anti-filter panel", "One tap on the Anti-filter tile opens this panel: Xray, Amnezia, WireGuard and Hysteria2, direct or through the tunnel. Automatic connect finds and connects the best way by itself.", sheet = "filter"),
    GuideStep("sub", "اشتراک تو", "حجم و روزهای باقی‌مونده اینجاست. وقتی کم بشه همین‌جا خبرت می‌کنم.",
        "Your subscription", "Your remaining data and days are here. When they run low, I'll tell you right here."),
    GuideStep("ping_all", "تب سرورها", "همه‌ی کشورها اینجان. «تست پینگ همه» پینگ واقعی همه‌ی کانفیگ‌ها رو با هم می‌گیره.",
        "Servers tab", "Every country is here. Ping all measures the real ping of every config at once.", tab = KTab.SERVERS),
    GuideStep("country", "کانفیگ‌های هر کشور", "روی کشور بزن تا باز بشه: تانل و مستقیم کنار هم، با میله‌های سیگنال و پینگ. یه لمس وصل می‌کنه؛ نگه داری، جزئیات و MTU رو می‌بینی.",
        "Each country's configs", "Tap a country to open it: tunnel and direct side by side, with signal bars and ping. One tap connects; hold for details and MTU.", tab = KTab.SERVERS),
    GuideStep("speed", "تست سرعت", "پینگ بی‌بار و زیر بار، جیتر، پکت‌لاس، دانلود و آپلود با نمودار و امتیاز بازی و تماس. «اینترنت من» هم اینترنت خود گوشیت رو بیرون از VPN کامل بررسی می‌کنه.",
        "Speed test", "Idle and loaded ping, jitter, packet loss, download and upload with charts and scores for gaming and calls. \"My internet\" fully checks your phone's own internet outside the VPN.", tab = KTab.TEST),
    GuideStep("settings", "تنظیمات", "DNS، اتصال خودکار، کیل‌سوییچ، تونل‌زنی انتخابی (مثلاً برای بانک)، تم، زبان و صداهای اپ.",
        "Settings", "DNS, auto connect, kill switch, split tunneling (for your bank, say), theme, language and app sounds.", tab = KTab.SETTINGS),
    GuideStep("account", "لینک اشتراک", "اطلاعات اشتراک، کپی لینک و تمدید.",
        "Subscription link", "Your subscription details, copying your link and renewing."),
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
            GuideBody("برنامه رو قدم‌به‌قدم نشونت بدم؟ اتصال، حالت‌ها، گیمینگ، سرورها، تست سرعت و تنظیمات؛ کمتر از یه دقیقه.")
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
fun robotAlertFor(a: Account?, now: Long, error: String?, errorDetail: String?, closedNotice: String? = null): RobotAlert? {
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
