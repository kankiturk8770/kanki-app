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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
    val setLang: (String) -> Unit = {},
)

/**
 * صفحه‌ی ورود (۱.۳۲.۶): ظاهر شیشه‌ای ۱.۳۲ با همان متن‌ها و دکمه‌های ۱.۳۱. متن‌هایی مثل «کد را از ربات تلگرام بگیر و این‌جا بگذار» و آیکون کلید
 * احتمالاً Play Protect را به یاد صفحه‌های دزدیدن کد تلگرام می‌انداخت (۱.۳۲.۰ تا ۱.۳۲.۵ «مضر»)؛ برنگردند: نشان کادر یک کارت اشتراک است.
 * ۱.۴۱: همه‌چیز وسط صفحه؛ صفحه‌ی کوتاه یا کیبورد باز: اسکرول.
 */
@Composable
fun LoginContent(code: TextFieldState, error: String?, loading: Boolean, act: LoginActions) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 52.dp, bottom = 20.dp), // بالا: هاله‌ی لوگو و دکمه‌ی زبان
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            KankiLogo(96.dp, halo = { 1f }, rings = { 1f }, spin = true)
            Spacer(Modifier.height(18.dp))
            BrandTitle(22.sp)
            Spacer(Modifier.height(20.dp))

            KCard(Modifier.fillMaxWidth(), padding = 18.dp, radius = D.RX) {
                T("ورود به حساب", size = 21.sp, weight = FontWeight.Black, modifier = Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(6.dp))
                T("لذت اینترنتی ایمن، سریع و آزاد", size = 13.sp, color = K.Sub, weight = FontWeight.Normal, modifier = Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(16.dp))
                CodeField(code, act.read)
                val why = rememberLast(error)
                Unfold(error != null) { T(why.orEmpty(), size = 13.sp, color = K.Red, modifier = Modifier.padding(top = 10.dp)) }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GoldButton("ورود", Modifier.weight(1f), loading = loading, onClick = act.login)
                    LineButton("جای‌گذاری", Modifier.weight(1f), onClick = act.paste)
                }
            }

            Spacer(Modifier.height(14.dp))
            // تست رایگان و خرید فقط در ربات تلگرام؛ متن زیر دکمه‌ها عمداً فقط «کد فعال‌سازی» است (یادداشت Play Protect بالا)
            LineButton("دریافت تست رایگان در ربات", Modifier.fillMaxWidth(), onClick = act.trial)
            Spacer(Modifier.height(10.dp))
            LineButton("خرید اشتراک", Modifier.fillMaxWidth(), strong = true, onClick = act.buy)
            Spacer(Modifier.height(14.dp))
            T("کد فعال‌سازی را از ربات بگیرید و در کادر بالا وارد کنید.", size = 12.sp, color = K.Sub, weight = FontWeight.Normal)
            Spacer(Modifier.height(12.dp))
        }
        LangSwitch(Modifier.align(Alignment.TopEnd).padding(horizontal = D.PagePad, vertical = D.S3), act.setLang)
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
                val on = LangState.lang == key
                Box(
                    Modifier.width(34.dp).fillMaxHeight().clip(shape).background(if (on) K.Gold.copy(alpha = .20f) else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) { T(name, size = 11.sp, color = if (on) lerp(K.Gold, Color.White, .45f) else K.Sub, font = Poppins, weight = FontWeight.Bold, ltr = true, maxLines = 1) }
            }
        }
    }
}

/** جای نشان کارت و دکمه‌ی پاک کردن در دو طرف کادر، هم‌اندازه تا کد درست وسط بماند */
private val FIELD_SIDE = 44.dp

/**
 * کادر کد اشتراک: نشان کارت در شروع، «×» در پایان وقتی چیزی نوشته شده، و کد وسط آن‌ها. کد بلند زیر لبه‌ها نرم محو می‌شود، فقط از سمتی که
 * هنوز ادامه دارد.
 */
@Composable
private fun CodeField(code: TextFieldState, read: (String) -> String) {
    val shape = RoundedCornerShape(16.dp)
    val touch = remember { MutableInteractionSource() }
    val focused by touch.collectIsFocusedAsState()
    val scroll = rememberScrollState()
    val style = TextStyle(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = K.Text, textAlign = TextAlign.Center)
    val empty = code.text.isEmpty()
    val reader by rememberUpdatedState(read)
    Row(
        Modifier.fillMaxWidth().height(56.dp).goldGlass(shape).background(Color(0x33000000))
            .border(1.dp, if (focused) K.Gold.copy(alpha = .8f) else K.Rim.copy(alpha = .10f), shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(FIELD_SIDE), contentAlignment = Alignment.Center) { Canvas(Modifier.size(20.dp)) { passIcon(if (focused) K.Gold else K.Sub) } }
        // کد بلند هیچ‌وقت زیر دو ستون کناری نمی‌رود: بین آن‌ها بریده می‌شود، با لبه‌ی محو و کمی فاصله
        Box(Modifier.weight(1f).padding(horizontal = D.S2), contentAlignment = Alignment.Center) {
            if (empty) T("کد اشتراک را وارد کنید", size = 14.sp, color = K.Sub, weight = FontWeight.Medium, maxLines = 1, fit = true)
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
                    textStyle = style,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    interactionSource = touch,
                    cursorBrush = SolidColor(K.Gold),
                    scrollState = scroll,
                )
            }
        }
        Box(Modifier.width(FIELD_SIDE), contentAlignment = Alignment.Center) {
            if (!empty) Box(
                Modifier.size(32.dp).clip(CircleShape).semantics { contentDescription = tr("پاک کردن"); role = Role.Button }
                    .pressable(scale = .9f) { reader(""); code.clearText() },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(20.dp).background(K.Rim.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) { Canvas(Modifier.size(8.dp)) { crossIcon(K.Text) } }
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
