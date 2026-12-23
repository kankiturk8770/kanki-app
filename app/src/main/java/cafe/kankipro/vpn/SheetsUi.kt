package cafe.kankipro.vpn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// پنل‌های پایین گیمینگ و ضد فیلتر: پروتکل‌ها، سرورها و تنظیمات هر حالت

/**
 * پاپ‌آپ شناور گیمینگ و ضد فیلتر: کارت شیشه‌ای تیره با فاصله‌ی ۲۰dp از پایین و دو لبه و گوشه‌ی ۲۴dp. ارتفاعش درست به
 * اندازه‌ی محتواست (بی جای خالی پایین) و با عوض شدن پروتکل یا رفتن به تنظیمات نرم عوض می‌شود؛ فهرست بلند تا [SHEET_MAX] صفحه، و
 * بعدش داخل خودش اسکرول می‌خورد.
 * سربرگ یک خط: آیکون و عنوان، و آن طرف چرخ‌دنده و ✕. در نمای تنظیمات به‌جای چرخ‌دنده «بازگشت به سرورها».
 * با لمس بیرون هم بسته می‌شود.
 */
@Composable
fun ModeSheet(
    visible: Boolean, mode: KMode, title: String, onClose: () -> Unit,
    inSettings: Boolean = false, onSettings: (() -> Unit)? = null, onBack: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val mc = modeColor(mode)
    AnimatedVisibility(visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Box(
            Modifier.fillMaxSize().background(Color(0x99000000))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        )
    }
    val maxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * SHEET_MAX).dp
    Box(Modifier.fillMaxSize().padding(SHEET_GAP), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible,
            enter = slideInVertically(tween(280)) { it / 3 } + fadeIn(tween(240)),
            exit = slideOutVertically(tween(220)) { it / 3 } + fadeOut(tween(180)),
        ) {
            val shape = RoundedCornerShape(SHEET_R)
            Column(
                Modifier.fillMaxWidth().heightIn(max = maxH)
                    .drawBehind { liftShadow(shape.createOutline(size, layoutDirection, this), 14.dp.toPx(), .7f, mc) }
                    .clip(shape)
                    .background(Brush.verticalGradient(listOf(lerp(K.BgMid, Color.Black, .25f).copy(alpha = .97f), lerp(K.BgMid, Color.Black, .55f).copy(alpha = .98f))))
                    .background(Brush.linearGradient(listOf(Color.White.copy(alpha = .07f), Color.Transparent, mc.copy(alpha = .05f))))
                    .border(1.dp, Brush.verticalGradient(listOf(mc.copy(alpha = .55f), mc.copy(alpha = .18f), Color.White.copy(alpha = .06f))), shape)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                    .animateContentSize(tween(220))
                    .padding(start = D.S4, end = D.S4, top = D.S3),
            ) {
                // سربرگ یک‌خطی
                Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).goldFill(CircleShape), contentAlignment = Alignment.Center) { ModeIcon(mode, K.OnGold, 18.dp) }
                    Spacer(Modifier.width(D.S2))
                    T(if (inSettings) trf("تنظیمات %s", tr(title)) else title, size = 17.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, modifier = Modifier.weight(1f))
                    if (inSettings) {
                        // بازگشت به فهرست سرورها: دکمه‌ی گرد کوچک با فلش، کنار ✕ (عنوان کامل دیده شود)
                        RoundIcon(D.IconBox, mc, onClick = onBack) { Canvas(Modifier.size(14.dp)) { backArrow(K.Text) } }
                    } else if (onSettings != null) {
                        Box(Modifier.guideTarget(if (mode == KMode.GAME) "game_only" else "filter_set")) {
                            RoundIcon(D.IconBox, mc, onClick = onSettings) { Canvas(Modifier.size(18.dp)) { gearIcon(K.Text) } }
                        }
                    }
                    Spacer(Modifier.width(D.S2))
                    RoundIcon(D.IconBox, K.Sub, onClick = onClose) {
                        Canvas(Modifier.size(13.dp)) {
                            val w = size.width
                            drawLine(K.Text, Offset(0f, 0f), Offset(w, w), w * .17f, StrokeCap.Round)
                            drawLine(K.Text, Offset(w, 0f), Offset(0f, w), w * .17f, StrokeCap.Round)
                        }
                    }
                }
                Spacer(Modifier.height(D.S2))
                Column(Modifier.weight(1f, fill = false).fillMaxWidth()) { content() }
            }
        }
    }
}

private val SHEET_GAP = 20.dp
private const val SHEET_MAX = .74f
private val SHEET_R = 24.dp

/** چرخ‌دنده‌ی تنظیمات (بی متن) */
fun DrawScope.gearIcon(c: Color) {
    val w = size.minDimension
    val ctr = center
    val teeth = 8
    for (i in 0 until teeth) {
        rotate(i * 360f / teeth, ctr) {
            drawRoundRect(c, Offset(ctr.x - w * .09f, ctr.y - w * .5f), Size(w * .18f, w * .26f), CornerRadius(w * .04f))
        }
    }
    drawCircle(c, w * .33f, ctr)
    drawCircle(Color.Black.copy(alpha = .55f), w * .14f, ctr)
}

/** فلش «بازگشت»: رو به جهت خواندن (در فارسی به راست) */
fun DrawScope.backArrow(c: Color) {
    val w = size.minDimension
    val rtl = layoutDirection == LayoutDirection.Rtl
    val tip = if (rtl) w * .85f else w * .15f
    val tail = if (rtl) w * .15f else w * .85f
    val k = w * .17f
    drawLine(c, Offset(tail, w / 2), Offset(tip, w / 2), k, StrokeCap.Round)
    drawLine(c, Offset(tip, w / 2), Offset((tip + tail) / 2, w * .18f), k, StrokeCap.Round)
    drawLine(c, Offset(tip, w / 2), Offset((tip + tail) / 2, w * .82f), k, StrokeCap.Round)
}

/**
 * برچسب راه («مستقیم»، «تانل»، «آفلاین»): هم‌عرض و هم‌ارتفاع همه‌جا، متن دقیقاً وسط (بی فاصله‌ی اضافه‌ی بالا و پایین فونت)،
 * تا در گیمینگ و ضد فیلتر یک خط منظم بسازند.
 */
@Composable
fun SideTag(text: String, c: Color) {
    val sh = RoundedCornerShape(50)
    Box(
        Modifier.width(50.dp).height(19.dp).clip(sh).background(c.copy(alpha = .16f)).border(1.dp, c.copy(alpha = .45f), sh),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Text(
            tr(text), maxLines = 1,
            style = androidx.compose.ui.text.TextStyle(
                fontFamily = Vazir, fontWeight = FontWeight.Black, fontSize = 10.sp, color = c, lineHeight = 10.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                    androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
                ),
            ),
        )
    }
}

@Composable
private fun SwitchRow(title: String, sub: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = D.S1), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(title, size = 13.sp, color = K.Text, weight = FontWeight.Bold)
            sub?.let { T(it, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal) }
        }
        GlassSwitch(on, onChange, enabled)
    }
}

/** یک سرور در پنل گیمینگ / ضد فیلتر: پرچم، اسم، برچسب (تانل، مستقیم، …)، پینگ و راهش (tunnel / direct) */
data class SheetServer(val node: String, val proto: String, val flag: String, val name: String, val tag: String?, val ping: Long?, val side: String = "direct", val q: Modes.GameQ? = null, val group: String = "")

/** یک خانواده‌ی پروتکل در پنل گیمینگ یا ضد فیلتر (Amnezia، Xray، …) با سرورهای خودش */
data class GameFamilyUi(val key: String, val title: String, val sub: String, val servers: List<SheetServer>) {
    val best: Long? get() = servers.mapNotNull { it.ping }.filter { it > 0 }.minOrNull()
}

/** راه هر سرور برای فیلتر سه‌حالته‌ی بالای فهرست */
fun sideOf(sv: SheetServer): String = if (sv.side == "tunnel") "tunnel" else "direct"

/** یک سرور برای کنار هم گذاشتن مستقیم و تانلش: Xray با «group» پنل (یا اسم ردیف)، بقیه با شناسه‌ی سرور بی پسوند تانل */
fun serverKey(sv: SheetServer): String = if (sv.proto == "xray") "x:" + sv.group.ifBlank { sv.name } else nodeParent(sv.node)

/** فهرست یک پروتکل با فیلتر «همه / مستقیم / تانل» */
fun filterSide(list: List<SheetServer>, side: String): List<SheetServer> = if (side == "all") list else list.filter { sideOf(it) == side }

/** کپسول یک پروتکل در نوار افقی بالای پاپ‌آپ */
@Composable
private fun ProtoPill(title: String, c: Color, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val selA by animateFloatAsState(if (selected) 1f else 0f, tween(260), label = "pill")
    Box(
        Modifier.height(32.dp)
            .goldGlass(CircleShape, selected = selected, tint = c)
            .alpha(if (enabled) 1f else .4f)
            .then(if (enabled) Modifier.pressable(scale = .95f, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        T(title, size = 12.sp, color = lerp(K.Text, Color.White, selA), weight = FontWeight.Bold, maxLines = 1, ltr = true)
    }
}

/** نوار افقی و اسکرولی پروتکل‌ها (یک ردیف) */
@Composable
private fun ProtoBar(families: List<GameFamilyUi>, sel: String, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(D.S2),
    ) {
        families.forEach { f -> ProtoPill(f.title, familyColor(f.key), f.key == sel, f.servers.isNotEmpty()) { onPick(f.key) } }
    }
}

/** سوییچ کپسولی سه‌حالته‌ی یکپارچه: همه | مستقیم | تانل (یک قاب، سه خانه‌ی هم‌عرض، متن وسط، جداکننده‌ی نازک بین خانه‌های خاموش) */
@Composable
private fun SideSwitch(sel: String, c: Color, counts: Map<String, Int>, onPick: (String) -> Unit) {
    val sh = RoundedCornerShape(50)
    val opts = listOf("all" to "همه", "direct" to "مستقیم", "tunnel" to "تانل")
    Row(
        Modifier.fillMaxWidth().height(36.dp).clip(sh).background(Color.Black.copy(alpha = .30f))
            .border(1.dp, Brush.horizontalGradient(listOf(c.copy(alpha = .45f), Color.White.copy(alpha = .12f), c.copy(alpha = .45f))), sh).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        opts.forEachIndexed { i, (k, name) ->
            val on = k == sel
            val n = counts[k] ?: 0
            val bg by animateColorAsState(if (on) c.copy(alpha = .85f) else Color.Transparent, tween(200), label = "side")
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(sh).background(bg)
                    .alpha(if (n > 0 || k == "all") 1f else .45f)
                    .pressable(scale = .97f) { onPick(k) },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    T(name, size = 12.sp, color = if (on) K.OnGold else K.Text, weight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.width(5.dp))
                    NumT("$n", 11.sp, if (on) K.OnGold.copy(alpha = .75f) else K.Sub)
                }
            }
            // جداکننده فقط بین دو خانه‌ی خاموش
            if (i < opts.lastIndex && !on && opts[i + 1].first != sel) Box(Modifier.width(1.dp).height(16.dp).background(Color.White.copy(alpha = .12f)))
            else if (i < opts.lastIndex) Spacer(Modifier.width(1.dp))
        }
    }
}

/**
 * کارت افقی یک کانفیگ (۱.۴۱): پرچم، اسم و برچسب رنگی «مستقیم» یا «تانل» (و برای گیمینگ خط پایداری) در یک طرف، پینگ با رنگ
 * وضعیت در طرف دیگر. سروری که جواب نداد کم‌رنگ و با برچسب «آفلاین»، و لمس نمی‌شود.
 */
@Composable
private fun ServerCard(sv: SheetServer, selected: Boolean, color: Color, enabled: Boolean, gaming: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    val off = sv.ping != null && sv.ping < 0
    Row(
        Modifier.fillMaxWidth().padding(bottom = D.S2).height(if (gaming) 58.dp else 52.dp)
            .goldGlass(shape, selected = selected, tint = color)
            .alpha(if (off) .45f else if (enabled) 1f else .6f)
            .then(if (enabled && !off) Modifier.pressable(onClick = onClick) else Modifier)
            .padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(Color.Black.copy(alpha = .4f)).border(1.2.dp, Color.White.copy(alpha = .35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) { T(sv.flag, size = 17.sp, weight = FontWeight.Normal) }
        Spacer(Modifier.width(D.S2))
        Column(Modifier.weight(1f)) {
            AutoText(sv.name, size = 13.sp, color = K.Text)
            if (gaming && !off) StabilityLine(sv.q, sv.ping)
        }
        Spacer(Modifier.width(D.S2))
        // برچسب راه در یک ستون ثابت کنار پینگ: در همه‌ی کارت‌ها دقیقاً زیر هم
        val tun = sideOf(sv) == "tunnel"
        if (off) SideTag("آفلاین", K.Sub) else SideTag(if (tun) "تانل" else "مستقیم", if (tun) K.Gold2 else K.Gold)
        Spacer(Modifier.width(D.S2))
        PingSlot(sv.ping, 12.5.sp, 54.dp)
    }
}

/** خط دوم هر کارت گیمینگ: نقطه‌ی رنگی و «پایدار / متوسط / ضعیف · افت ٪»؛ تا سنجش برسد «در حال سنجش…» */
@Composable
private fun StabilityLine(q: Modes.GameQ?, ping: Long?) {
    val (txt, col) = when {
        ping != null && ping < 0 -> tr("بدون جواب") to K.Sub
        // پینگ رسیده ولی سنجش پایداری بازی هنوز نه: «آماده اتصال»، نه «در حال سنجش»
        q == null && ping != null && ping > 0 -> tr("آماده اتصال") to K.Good
        q == null -> tr("در حال سنجش…") to K.Sub
        else -> {
            val lv = Modes.stability(q)
            val name = when (lv) { 0 -> tr("پایدار"); 1 -> tr("متوسط"); else -> tr("ضعیف") }
            val c = when (lv) { 0 -> K.Good; 1 -> K.Warn; else -> K.Red }
            // درصد افت فقط وقتی سنجش به‌اندازه‌ی کافی بسته داشت
            (if (q.n >= Modes.LOSS_MIN_SAMPLES) name + " · " + trf("افت %d٪", q.loss) else name) to c
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(col))
        Spacer(Modifier.width(D.S1))
        T(txt, size = 10.sp, color = col, weight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * جای ثابت عدد پینگ: «…» تا جواب بیاید، بعد عدد یا ✕. عرضش ثابت است تا با رسیدن پینگ اسم کنارش جابه‌جا نشود.
 */
@Composable
private fun PingSlot(p: Long?, size: androidx.compose.ui.unit.TextUnit, width: androidx.compose.ui.unit.Dp = 50.dp) {
    Box(Modifier.width(width), contentAlignment = Alignment.CenterEnd) {
        if (p == null) T("…", size = size, color = K.Sub, font = Poppins, ltr = true, maxLines = 1)
        else NumT(if (p < 0) "✕" else "$p ms", size, pingColor(p))
    }
}

/**
 * ردیف «بهترین سرور» (۱.۳۲): قاب ویژه با لبه‌ی گرادیان نئونی، آیکون صاعقه در دکمه‌ی گرد پر، برچسب «پایدار» و
 * پینگ؛ انتخاب خودکار: موقع اتصال بهترین سرور همین پروتکل پیدا می‌شود.
 */
@Composable
private fun FastestRow(
    selected: Boolean, color: Color, best: Long?, enabled: Boolean,
    title: String = "بهترین سرور برای بازی", sub: String = "انتخاب خودکار پایدارترین سرور",
    steady: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(D.RM)
    Row(
        Modifier.fillMaxWidth().padding(bottom = D.S2).height(D.RowH)
            .drawBehind {
                val o = shape.createOutline(size, layoutDirection, this)
                for ((m, a) in listOf(8f to .05f, 4f to .12f)) drawOutline(o, color.copy(alpha = a * (if (selected) 1.6f else .5f)), style = Stroke(m.dp.toPx()))
            }
            .clip(shape)
            .background(Brush.linearGradient(listOf(lerp(K.BgMid, color, if (selected) .30f else .08f), lerp(K.BgMid, Color.Black, .45f))))
            .border(1.5.dp, Brush.linearGradient(listOf(lerp(color, Color.White, .5f), color, Color.Transparent, color.copy(alpha = .5f), lerp(color, Color.White, .5f)).map { it.copy(alpha = it.alpha * if (selected) 1f else .45f) }), shape)
            .alpha(if (enabled) 1f else .5f)
            .then(if (enabled) Modifier.pressable(onClick = onClick) else Modifier)
            .padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).goldFill(CircleShape), contentAlignment = Alignment.Center) { MiniIcon("bolt", K.OnGold, 15.dp) }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(title, size = D.TxtTitle, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true)
            // ۱.۴۶: کوتاه و یک‌خطی، بی «…» حتی روی صفحه‌ی ۳۶۰dp (اندازه با جای خالی کوچک می‌شود)
            T(sub, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal, maxLines = 1, fit = true)
        }
        Spacer(Modifier.width(D.S2))
        val sh = RoundedCornerShape(50)
        if (steady) Row(
            Modifier.clip(sh).background(K.Good.copy(alpha = .15f)).border(1.dp, K.Good.copy(alpha = .4f), sh).padding(horizontal = D.S2, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(K.Good, 5.dp)
            Spacer(Modifier.width(4.dp))
            T("پایدار", size = 10.sp, color = K.Good, weight = FontWeight.Black, maxLines = 1)
        }
        Box(Modifier.width(52.dp), contentAlignment = Alignment.CenterEnd) {
            best?.let { NumT("$it ms", 12.sp, pingColor(it)) }
        }
    }
}

/**
 * نمای فهرست مشترک هر دو پاپ‌آپ: نوار پروتکل‌ها، فیلتر سه‌حالته و زیرش (اسکرولی) «بهترین سرور» و کارت‌ها.
 * ترتیب کارت‌ها با باز شدن پنل (یا عوض شدن پروتکل) یک بار ثابت می‌شود: پینگ‌هایی که بعد می‌رسند فقط عددها را عوض
 * می‌کنند، نه جای کارت‌ها (وگرنه کارت زیر انگشت کاربر جابه‌جا می‌شد).
 */
@Composable
private fun ColumnScope.SheetList(
    visible: Boolean, families: List<GameFamilyUi>, fam: String, onFam: (String) -> Unit,
    side: String, onSide: (String) -> Unit, current: String?, auto: Boolean, busy: Boolean, gaming: Boolean,
    listTarget: String, fastest: @Composable (GameFamilyUi) -> Unit, onPick: (String, String) -> Unit,
) {
    val f = families.firstOrNull { it.key == fam }
    val c = familyColor(fam)
    ProtoBar(families, fam, Modifier.guideTarget(if (gaming) "game_fams" else "filter_list"), onFam)
    Spacer(Modifier.height(D.S2))
    val all = f?.servers ?: emptyList()
    SideSwitch(side, c, mapOf("all" to all.size, "direct" to all.count { sideOf(it) == "direct" }, "tunnel" to all.count { sideOf(it) == "tunnel" }), onSide)
    Spacer(Modifier.height(D.S2))
    Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).guideTarget(listTarget)) {
        if (f == null || all.isEmpty()) {
            Spacer(Modifier.height(D.S4))
            T("این پروتکل در اشتراک شما نیست.", size = 12.sp, color = K.Warn, weight = FontWeight.Normal, modifier = Modifier.align(Alignment.CenterHorizontally))
        } else {
            fastest(f)
            val shown = filterSide(all, side)
            // هر سرور (کشور) با هم: اول مستقیمش، زیرش تانلش (نبود = فقط همان یکی)؛ سرورها به ترتیب بهترین پینگ، که با باز شدن پنل یک بار ثابت می‌شود
            val order = remember(visible, fam) { mutableListOf<String>() }
            all.groupBy { serverKey(it) }.entries.sortedBy { e -> e.value.mapNotNull { it.ping }.filter { it > 0 }.minOrNull() ?: 99_999L }
                .forEach { if (it.key !in order) order.add(it.key) }
            if (shown.isEmpty()) T(if (side == "tunnel") "این پروتکل کانفیگ تانل ندارد." else "این پروتکل کانفیگ مستقیم ندارد.", size = 12.sp, color = K.Sub, weight = FontWeight.Normal, modifier = Modifier.padding(D.S2))
            shown.sortedWith(compareBy({ order.indexOf(serverKey(it)) }, { if (sideOf(it) == "direct") 0 else 1 }, { it.ping?.takeIf { v -> v > 0 } ?: 99_999L })).forEach { sv ->
                key(sv.node + "|" + sv.proto + "|" + sv.name) {
                    ServerCard(sv, !auto && current == sv.node + "|" + sv.proto, c, !busy, gaming) { onPick(sv.node, sv.proto) }
                }
            }
        }
        Spacer(Modifier.height(D.S4))
    }
}

/** یک ردیف تنظیمات با آیکون و فلش (مثل «انتخاب بازی‌ها») */
@Composable
private fun SettingLink(title: String, sub: String, c: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).goldGlass(shape, tint = c).pressable(onClick = onClick).padding(horizontal = D.S3, vertical = D.S2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).goldFill(CircleShape), contentAlignment = Alignment.Center) { ModeIcon(KMode.GAME, K.OnGold, 16.dp) }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(title, size = 13.5.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1)
            T(sub, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
        }
        Canvas(Modifier.size(12.dp).graphicsLayer { rotationZ = 180f }) { backArrow(K.Sub) }
    }
}

/** عنوان کوچک یک بخش تنظیمات */
@Composable
private fun SetLabel(text: String) {
    T(text, size = 12.sp, color = K.Sub, weight = FontWeight.Bold, modifier = Modifier.padding(top = D.S4, bottom = D.S2, start = D.S1))
}

/**
 * پنل گیمینگ: نوار پروتکل‌ها (Amnezia، WireGuard؛ فقط آن‌هایی که در اشتراک هست)، فیلتر
 * «همه / مستقیم / تانل» و کارت هر کانفیگ؛ لمس کارت = انتخاب همان (اتصال زنده به آن منتقل می‌شود). چرخ‌دنده: انتخاب بازی‌ها (در
 * گیمینگ فقط همین‌ها اینترنت دارند؛ فایروال همیشه روشن است) و MTU.
 */
@Composable
fun GameSheet(
    visible: Boolean,
    families: List<GameFamilyUi>,
    initFamily: String,
    current: String?,
    currentAuto: Boolean,
    busy: Boolean,
    gameCount: Int,
    onPickGames: () -> Unit,
    onFamilyShown: (String) -> Unit,
    onPick: (node: String, proto: String) -> Unit,
    onFastest: (family: String) -> Unit,
    onClose: () -> Unit,
    startInSettings: Boolean = false,
    /** اندازه‌ی بسته‌ی دلخواه هر پروتکل: خواندن و نوشتن */
    mtu: (String) -> String = { "" },
    setMtu: (String, String) -> Unit = { _, _ -> },
) {
    var fam by remember(visible) {
        mutableStateOf(initFamily.takeIf { k -> families.any { it.key == k && it.servers.isNotEmpty() } }
            ?: families.firstOrNull { it.servers.isNotEmpty() }?.key ?: initFamily)
    }
    // the shown family lost its servers while the sheet is open (a refresh): the first one that still has servers
    LaunchedEffect(families, fam) {
        if (families.none { it.key == fam && it.servers.isNotEmpty() }) families.firstOrNull { it.servers.isNotEmpty() }?.key?.let { fam = it }
    }
    var side by remember(visible) { mutableStateOf("all") }
    var settings by remember(visible) { mutableStateOf(startInSettings) }
    LaunchedEffect(visible, fam) { if (visible) onFamilyShown(fam) }
    ModeSheet(visible, KMode.GAME, "گیمینگ", onClose, inSettings = settings, onSettings = { settings = true }, onBack = { settings = false }) {
        androidx.compose.animation.Crossfade(settings, animationSpec = tween(220), label = "gset", modifier = Modifier.weight(1f, fill = false)) { inSet ->
            Column(Modifier.fillMaxWidth()) {
                if (!inSet) {
                    SheetList(
                        visible, families, fam, { fam = it }, side, { side = it }, current, currentAuto, busy, gaming = true, listTarget = "game_list",
                        fastest = { f -> FastestRow(currentAuto && Modes.familyOf(current?.substringAfter("|") ?: "") == f.key, familyColor(f.key), f.best, !busy) { onFastest(f.key) } },
                        onPick = onPick,
                    )
                } else GameSettings(gameCount, onPickGames) { MtuFields(families, mtu, setMtu) }
            }
        }
    }
}

/** نمای تنظیمات گیمینگ: «انتخاب بازی‌ها» و MTU ([more]) */
@Composable
private fun ColumnScope.GameSettings(gameCount: Int, onPickGames: () -> Unit, more: @Composable () -> Unit) {
    Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())) {
        SettingLink(
            "انتخاب بازی‌ها",
            if (AppGate.supported) trf("لیست برنامه‌های مجاز در حالت گیمینگ · %d بازی", gameCount)
            else tr("لیست برنامه‌های مجاز در حالت گیمینگ · بستن بقیه‌ی برنامه‌ها روی اندروید ۱۰ به بالا"),
            modeColor(KMode.GAME), onPickGames,
        )
        more()
        Spacer(Modifier.height(D.S4))
    }
}

/**
 * MTU دلخواه پروتکل‌های WireGuard (تا ۱.۵۴ در تب سرورها بود)؛ اندازه‌ی بسته‌ی بقیه را هسته‌شان یا پنل تعیین می‌کند. فقط پروتکل‌هایی
 * که در همین پنل هستند؛ AmneziaWG مستقیم و تانل یک عدد دارند.
 */
@Composable
private fun MtuFields(families: List<GameFamilyUi>, mtu: (String) -> String, setMtu: (String, String) -> Unit) {
    val mine = Modes.GAME_FAMILIES.filter { (k, _) -> families.any { it.key == k && it.servers.isNotEmpty() } }
    if (mine.isEmpty()) return
    SetLabel(tr("اندازه‌ی بسته (MTU)؛ خالی = مقدار پنل، فقط کمتر از آن"))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.S2)) {
        mine.forEach { (_, protos) ->
            var v by remember { mutableStateOf(protos.firstNotNullOfOrNull { p -> mtu(p).ifBlank { null } }.orEmpty()) }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = v,
                    onValueChange = { t -> v = t.filter { it in '0'..'9' }.take(4); protos.forEach { setMtu(it, v) } },
                    modifier = Modifier.weight(1f), singleLine = true,
                    label = { T(protoLabel(protos.first()), size = 12.sp, color = K.Sub, weight = FontWeight.Normal, ltr = true, maxLines = 1) },
                    textStyle = TextStyle(fontFamily = Poppins, fontSize = 14.sp, color = K.Text),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(D.RS),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = K.Gold, unfocusedBorderColor = K.Line, cursorColor = K.Gold),
                )
            }
        }
    }
}

/**
 * پنل ضد فیلتر (لمس دوباره‌ی دکمه‌ی ضد فیلتر): نوار پروتکل‌ها (Xray، Amnezia، Hysteria2)، فیلتر «همه / مستقیم / تانل» و کارت هر
 * کانفیگ؛ «اتصال خودکار» بالای فهرست: موقع اتصال بهترین راه پیدا می‌شود. لمس‌ها انتخاب‌اند، نه اتصال؛ اتصال زنده به انتخاب تازه
 * منتقل می‌شود. چرخ‌دنده: پروتکل‌هایی که اتصال خودکار از بینشان می‌گردد، و MTU.
 */
@Composable
fun FilterSheet(
    visible: Boolean,
    families: List<GameFamilyUi>,
    initFamily: String,
    useX: Boolean,
    useAwg: Boolean,
    auto: Boolean,
    current: String?,
    busy: Boolean,
    onTicks: (Boolean, Boolean) -> Unit,
    onShown: () -> Unit,
    onAuto: () -> Unit,
    onPick: (node: String, proto: String) -> Unit,
    onClose: () -> Unit,
    startInSettings: Boolean = false,
    /** اندازه‌ی بسته‌ی دلخواه هر پروتکل: خواندن و نوشتن */
    mtu: (String) -> String = { "" },
    setMtu: (String, String) -> Unit = { _, _ -> },
) {
    val mc = modeColor(KMode.FILTER)
    LaunchedEffect(visible) { if (visible) onShown() }
    var fam by remember(visible) {
        mutableStateOf(initFamily.takeIf { k -> families.any { it.key == k && it.servers.isNotEmpty() } }
            ?: families.firstOrNull { it.servers.isNotEmpty() }?.key ?: initFamily)
    }
    // the shown family lost its servers while the sheet is open (a refresh): the first one that still has servers
    LaunchedEffect(families, fam) {
        if (families.none { it.key == fam && it.servers.isNotEmpty() }) families.firstOrNull { it.servers.isNotEmpty() }?.key?.let { fam = it }
    }
    var side by remember(visible) { mutableStateOf("all") }
    var settings by remember(visible) { mutableStateOf(startInSettings) }
    // اتصال خودکار فقط بین پروتکل‌های تیک‌خورده (Xray، و Amnezia / Hysteria2 با هم)
    val pool = families.filter { if (it.key == "xray") useX else useAwg }.flatMap { it.servers }
    ModeSheet(visible, KMode.FILTER, "ضد فیلتر", onClose, inSettings = settings, onSettings = { settings = true }, onBack = { settings = false }) {
        androidx.compose.animation.Crossfade(settings, animationSpec = tween(220), label = "fset", modifier = Modifier.weight(1f, fill = false)) { inSet ->
            Column(Modifier.fillMaxWidth()) {
                if (!inSet) {
                    SheetList(
                        visible, families, fam, { fam = it }, side, { side = it }, current, auto, busy, gaming = false, listTarget = "filter_cards",
                        fastest = {
                            FastestRow(
                                auto, mc, pool.mapNotNull { it.ping }.filter { it > 0 }.minOrNull(), !busy && pool.isNotEmpty(),
                                title = "اتصال خودکار ضد فیلتر", sub = "انتخاب خودکار بهترین راه", steady = false, onClick = onAuto,
                            )
                        },
                        onPick = onPick,
                    )
                } else Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    SetLabel(tr("اتصال خودکار از بین این‌ها می‌گردد"))
                    SwitchRow("Xray", tr("پروتکل‌های VLESS · Trojan · Shadowsocks برای سخت‌ترین محدودیت‌ها"), useX, enabled = useAwg || !useX) { onTicks(it, useAwg) }
                    SwitchRow("Amnezia · Hysteria2", tr("مستقیم و تانل؛ سریع‌تر روی شبکه‌ی کم‌محدود"), useAwg, enabled = useX || !useAwg) { onTicks(useX, it) }
                    MtuFields(families, mtu, setMtu)
                    Spacer(Modifier.height(D.S4))
                }
            }
        }
    }
}

