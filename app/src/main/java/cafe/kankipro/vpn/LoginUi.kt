package cafe.kankipro.vpn

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// صفحه‌ی ورود (فقط ظاهر؛ خواندن کد و ورود در Screens.kt)

/** کارهایی که از صفحه‌ی ورود انجام می‌شود */
class LoginActions(
    /** آنچه نوشته یا چسبانده شد ← آنچه در کادر می‌ماند (از لینک کامل فقط کدش) */
    val read: (String) -> String = { it },
    val login: () -> Unit = {},
    val paste: () -> Unit = {},
    val trial: () -> Unit = {},
    val buy: () -> Unit = {},
    val support: () -> Unit = {},
    val setLang: (String) -> Unit = {},
)

/**
 * صفحه‌ی ورود در سه بخش: سربرگ (لوگو، نام و یک خط) و کارت کد اشتراک با یک دکمه، با هم وسط فضای آزاد؛ و لینک‌های سبک پایین صفحه. صفحه‌ی کوتاه یا
 * کیبورد باز: اسکرول.
 *
 * متن‌هایی مثل «کد را از ربات تلگرام بگیر و این‌جا بگذار» و آیکون کلید احتمالاً Play Protect را به یاد صفحه‌های دزدیدن کد تلگرام می‌انداخت (۱.۳۲.۰ تا ۱.۳۲.۵
 * «مضر»)؛ برنگردند: نشان کادر یک کارت اشتراک است.
 */
@Composable
fun LoginContent(code: TextFieldState, error: String?, loading: Boolean, act: LoginActions, supportCode: String? = null) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = room).padding(horizontal = D.S5).padding(top = 56.dp, bottom = D.S5),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Spacer(Modifier)
            Column(Modifier.fillMaxWidth().padding(vertical = D.S4), horizontalAlignment = Alignment.CenterHorizontally) {
                LoginHeader(if (room < 600.dp) 80.dp else 108.dp)
                Spacer(Modifier.height(if (room < 600.dp) D.S6 else 40.dp))
                CodeCard(code, error?.let { Told(it, supportCode) }, loading, act)
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    FootLink("خرید اشتراک", Modifier.weight(1f), act.buy) { settingIcon("cart", it) }
                    Box(Modifier.size(1.dp, 18.dp).background(K.Gold.copy(alpha = .22f)))
                    FootLink("پشتیبانی", Modifier.weight(1f), act.support) { settingIcon("support", it) }
                }
                FootLink("دریافت تست رایگان در ربات", Modifier, act.trial) { miniIcon("spark", it) }
            }
        }
        LangSwitch(Modifier.align(Alignment.TopEnd).padding(horizontal = D.PagePad, vertical = D.S3), act.setLang)
    }
}

/** کارت وسط صفحه‌ی ورود: کادر کد، خطایش و دکمه‌ی «ورود» */
@Composable
private fun CodeCard(code: TextFieldState, error: Told?, loading: Boolean, act: LoginActions) = KCard(Modifier.fillMaxWidth(), padding = 18.dp, radius = D.RX) {
    T("کد اشتراک", size = 13.sp, color = K.Accent, weight = FontWeight.Bold, modifier = Modifier.padding(start = D.S1, bottom = D.S2))
    CodeField(code, act.read, act.paste)
    val why = rememberLast(error)
    Unfold(error != null) {
        Column(Modifier.padding(top = 10.dp)) {
            T(why?.text.orEmpty(), size = 13.sp, color = K.Red)
            why?.code?.let { CodeMark(it) }
        }
    }
    Spacer(Modifier.height(14.dp))
    GoldButton("ورود", Modifier.fillMaxWidth(), loading = loading, icon = { enterIcon(it) }, onClick = act.login)
}

/** سربرگ صفحه‌ی ورود: سپر کانکی با نور نرم تم پشتش، نام و یک خط کوتاه */
@Composable
private fun LoginHeader(logo: Dp) {
    val light = K.Gold
    Column(
        Modifier.drawBehind {
            val c = Offset(center.x, logo.toPx() / 2)
            val r = logo.toPx() * 1.35f
            drawCircle(Brush.radialGradient(listOf(light.copy(alpha = .20f), light.copy(alpha = .06f), Color.Transparent), c, r), r, c)
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        KankiLogo(logo, halo = { 1f }, rings = { 1f }, spin = true)
        Spacer(Modifier.height(D.S4))
        BrandTitle(24.sp)
        Spacer(Modifier.height(D.S2))
        T("لذت اینترنتی ایمن، سریع و آزاد", size = 13.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1, fit = true)
    }
}

/** یک کار کمکی پایین صفحه‌ی ورود: آیکون و نوشته، بی کارت و قاب */
@Composable
private fun FootLink(text: String, modifier: Modifier, onClick: () -> Unit, icon: DrawScope.(Color) -> Unit) {
    val ink = K.GoldLight
    Row(
        modifier.height(D.BtnH).clip(RoundedCornerShape(D.RM)).semantics { role = Role.Button }.pressable(onClick = onClick).padding(horizontal = D.S3),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(17.dp)) { icon(ink) }
        Spacer(Modifier.width(D.S2))
        T(text, size = 13.sp, color = lerp(K.Sub, Color.White, .35f), weight = FontWeight.Bold, maxLines = 1, fit = true)
    }
}

/** کلید کوچک زبان گوشه‌ی بالا: FA / EN؛ زبان فعلی روشن است و لمس، زبان دیگر را می‌آورد */
@Composable
private fun LangSwitch(modifier: Modifier, onSet: (String) -> Unit) {
    val shape = RoundedCornerShape(50)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.height(32.dp).clip(shape).background(K.Gold.copy(alpha = .06f)).border(1.dp, K.Gold.copy(alpha = .22f), shape)
                .semantics { contentDescription = tr("زبان"); role = Role.Button }
                .pressable(scale = .95f) { onSet(if (LangState.en) "fa" else "en") }.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for ((key, name) in listOf("fa" to "FA", "en" to "EN")) {
                val lit = picked((LangState.next ?: LangState.lang) == key)
                Box(
                    Modifier.width(34.dp).fillMaxHeight().clip(shape).background(K.Gold.copy(alpha = .20f * lit.value)),
                    contentAlignment = Alignment.Center,
                ) { T(name, size = 11.sp, color = lerp(K.Sub, lerp(K.Gold, Color.White, .45f), lit.value), font = Poppins, weight = FontWeight.Bold, ltr = true, maxLines = 1) }
            }
        }
    }
}

/** جای نشان کارت و دکمه‌ی پاک کردن */
private val FIELD_SIDE = 42.dp

/** اندازه‌ی نوشته‌ی کد؛ کد بلند در کادر باریک یا با قلم بزرگ گوشی یکی از این سهم‌ها را می‌گیرد تا همه‌ی رقم‌هایش دیده شوند */
private val CODE_SIZE = 13.5.sp
private val CODE_STEPS = listOf(1f, .96f, .92f, .88f, .84f, .80f, .76f, .72f, .68f, .64f)

/**
 * کادر کد اشتراک. خالی: نشان کارت در شروع، راهنما و دکمه‌ی «جای‌گذاری» در پایان؛ پر: فقط کد و «×»، تا همه‌ی پهنای کادر مال کد باشد. این دو چهره روی هم‌اند و
 * نرم جایشان را می‌دهند، و جای خود کد همیشه یکی است: با نوشتن یا چسباندن نمی‌پرد. کدی که باز هم جا نشود زیر لبه‌ها نرم محو می‌شود، فقط از سمتی که هنوز ادامه
 * دارد.
 */
@Composable
private fun CodeField(code: TextFieldState, read: (String) -> String, paste: () -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    val touch = remember { MutableInteractionSource() }
    val focused by touch.collectIsFocusedAsState()
    val scroll = rememberScrollState()
    val empty = code.text.isEmpty()
    val reader by rememberUpdatedState(read)
    val ruler = rememberTextMeasurer()
    val lit = picked(focused)
    Box(
        Modifier.fillMaxWidth().height(56.dp).clip(shape).background(lerp(lerp(K.BgMid, Color.Black, .45f), K.Gold, .05f))
            .border(1.dp, K.Gold.copy(alpha = .28f + .52f * lit.value), shape),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = D.S3, end = FIELD_SIDE), contentAlignment = Alignment.Center) {
            val style = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = CODE_SIZE, color = K.Text, textAlign = TextAlign.Center)
            val room = constraints.maxWidth - with(LocalDensity.current) { D.S1.roundToPx() } // جای مکان‌نما
            // یک پله یک پله: پهنای رقم‌ها با اندازه‌ی قلم خطی کم نمی‌شود (گرد شدن به پیکسل)
            val fit = if (empty) 1f else remember(code.text.length, room, ruler) {
                val line = "0".repeat(code.text.length)
                CODE_STEPS.firstOrNull { ruler.measure(line, style.copy(fontSize = CODE_SIZE * it), softWrap = false, maxLines = 1).size.width <= room } ?: CODE_STEPS.last()
            }
            // خود کد همیشه چپ‌به‌راست است
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                BasicTextField(
                    state = code,
                    modifier = Modifier.fillMaxWidth().testTag("code").clipToBounds().sideFade(scroll),
                    inputTransformation = remember {
                        InputTransformation {
                            val raw = asCharSequence().toString()
                            val kept = reader(raw)
                            if (kept != raw) replace(0, length, kept)
                        }
                    },
                    textStyle = style.copy(fontSize = CODE_SIZE * fit),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    interactionSource = touch,
                    cursorBrush = SolidColor(K.Gold),
                    scrollState = scroll,
                )
            }
        }
        TextFade(empty, Modifier.fillMaxWidth(), "field", Alignment.Center) { blank ->
            if (blank) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(FIELD_SIDE).testTag("card"), contentAlignment = Alignment.Center) { Canvas(Modifier.size(20.dp)) { passIcon(lerp(K.GoldLight, K.Gold, lit.value)) } }
                T("کد اشتراک را وارد کنید", modifier = Modifier.weight(1f), size = 13.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1, fit = true)
                Box(Modifier.touchable(empty).padding(horizontal = D.S2)) { SmallLine("جای‌گذاری", onClick = paste) }
            } else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Box(Modifier.touchable(!empty).width(FIELD_SIDE), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).semantics { contentDescription = tr("پاک کردن"); role = Role.Button }
                            .pressable(scale = .9f) { reader(""); code.clearText() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(20.dp).background(K.Gold.copy(alpha = .20f), CircleShape), contentAlignment = Alignment.Center) { Canvas(Modifier.size(8.dp)) { crossIcon(K.Text) } }
                    }
                }
            }
        }
    }
}

/** دو لبه‌ی یک خط اسکرولی: فقط از سمتی که نوشته هنوز ادامه دارد نرم محو می‌شود */
private fun Modifier.sideFade(scroll: ScrollState, w: Dp = 22.dp): Modifier = drawWithContent {
    val edge = w.toPx()
    val left = (scroll.value / edge).coerceIn(0f, 1f)
    val right = ((scroll.maxValue - scroll.value) / edge).coerceIn(0f, 1f)
    if (left <= 0f && right <= 0f) { drawContent(); return@drawWithContent }
    drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint()) }
    drawContent()
    fun fade(k: Float, x: Float, from: Float, to: Float) =
        drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 1f - k), Color.Black), from, to), Offset(x, 0f), Size(edge, size.height), blendMode = BlendMode.DstIn)
    fade(left, 0f, 0f, edge)
    fade(right, size.width - edge, size.width, size.width - edge)
    drawIntoCanvas { it.restore() }
}

/** کارت اشتراک، خطی: کارت گرد با دو خط */
private fun DrawScope.passIcon(c: Color) {
    iconPath("M5.4 5.5h13.2a2.4 2.4 0 0 1 2.4 2.4v8.2a2.4 2.4 0 0 1-2.4 2.4H5.4A2.4 2.4 0 0 1 3 16.1V7.9a2.4 2.4 0 0 1 2.4-2.4z", c, 1.8f)
    iconPath("M3.2 9.8h17.6M6.8 14.6h4.4", c, 1.8f)
}

/** ورود: فلش به سمت خواندن، داخل یک در */
private fun DrawScope.enterIcon(c: Color) {
    scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
        iconPath("M14 4.4h3.6a2 2 0 0 1 2 2v11.2a2 2 0 0 1-2 2H14", c, 2.1f)
        iconPath("M4.4 12h10M10.8 8.2l3.8 3.8l-3.8 3.8", c, 2.1f)
    }
}
