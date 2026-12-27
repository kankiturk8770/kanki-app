package cafe.kankipro.vpn

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// تنظیمات و پنل حساب با طراحی جدید (فقط ظاهر)

data class SettingsUi(
    val dns: String,
    val autoConnect: Boolean,
    val sounds: Boolean,
    val lang: String,
    val excludedCount: Int,
    val version: String,
)

class SettingsActions(
    val setDns: (String) -> Unit = {},
    val setAuto: (Boolean) -> Unit = {},
    val setSounds: (Boolean) -> Unit = {},
    val setTheme: (String) -> Unit = {},
    val setLang: (String) -> Unit = {},
    val openSplit: () -> Unit = {},
    val openKill: () -> Unit = {},
    val guide: () -> Unit = {},
    val buy: () -> Unit = {},
    val support: () -> Unit = {},
    val share: () -> Unit = {},
    val logout: () -> Unit = {},
)

@Composable
fun SettingsContent(ui: SettingsUi, tip: RobotAlert?, act: SettingsActions, onCloseTip: () -> Unit) {
    var dnsOpen by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().edgeFade(scroll).verticalScroll(scroll).padding(horizontal = D.PagePad)) {
        Spacer(Modifier.height(D.S1))
        Heading("تنظیمات")
        val said = rememberLast(tip)
        Unfold(tip != null) { said?.let { RobotBanner(it, Modifier.padding(top = D.S3), onClose = onCloseTip) } }

        Group("اتصال", Modifier.guideTarget("settings")) {
            MenuRow("dns", "DNS", dnsTitle(ui.dns), dnsOpen, tint = K.Accent) { dnsOpen = !dnsOpen }
            Unfold(dnsOpen) { DnsPicker(ui.dns, act.setDns) }
            HDivider()
            SwitchRow("auto", "اتصال خودکار", "با باز کردن اپ، خودکار وصل شود", ui.autoConnect, act.setAuto)
            HDivider()
            MenuRow("kill", "کیل‌سوییچ و همیشه‌روشن", "جلوگیری از نشت اینترنت هنگام قطعی", false, arrow = true, tint = K.Gold, onClick = act.openKill)
            HDivider()
            MenuRow(
                "split", "تونل‌زنی انتخابی",
                if (ui.excludedCount == 0) "همه‌ی برنامه‌ها از VPN رد می‌شوند" else trf("%d برنامه بدون VPN", ui.excludedCount),
                false, arrow = true, tint = K.Accent, onClick = act.openSplit,
            )
        }

        Group("ظاهر و زبان") {
            ThemePicker(act.setTheme)
            HDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = D.RowH), verticalAlignment = Alignment.CenterVertically) {
                SettingIcon("lang", K.Gold)
                Spacer(Modifier.width(D.S3))
                T("زبان", size = D.TxtTitle, modifier = Modifier.weight(1f))
                Segmented(
                    listOf(SegItem("fa", "فارسی"), SegItem("en", "English")), ui.lang,
                    Modifier.width(170.dp), onSelect = act.setLang,
                )
            }
            HDivider()
            SwitchRow("sound", "صداهای اپ", "صدای ورود و دکمه‌ها", ui.sounds, act.setSounds)
        }

        Group("حساب و پشتیبانی") {
            Row(
                Modifier.fillMaxWidth().heightIn(min = D.RowH).clip(RoundedCornerShape(D.RS)).clickable(onClick = act.guide),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(D.IconBox), contentAlignment = Alignment.Center) { RobotFace(D.IconBox) }
                Spacer(Modifier.width(D.S3))
                Column(Modifier.weight(1f)) {
                    T("راهنمای برنامه", size = D.TxtTitle, maxLines = 1, fit = true)
                    T("ربات کانکی همه‌جای برنامه را نشانت می‌دهد", size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
                }
                Box(Modifier.width(TrailW), contentAlignment = Alignment.Center) { Chevron(K.Gold) }
            }
            HDivider()
            MenuRow("cart", "خرید و تمدید اشتراک", "از طریق ربات تلگرام", false, arrow = true, onClick = act.buy)
            HDivider()
            MenuRow("support", "پشتیبانی", "@KANKI_VPN_ADMIN", false, arrow = true, onClick = act.support)
            HDivider()
            MenuRow("share", "معرفی به دوستان", "ارسال لینک ربات کانکی", false, arrow = true, onClick = act.share)
        }

        Spacer(Modifier.height(D.S6))
        LogoutCard(act.logout)

        Spacer(Modifier.height(D.S6))
        T("Kanki VPN · v${ui.version}", size = 12.sp, color = K.Sub, font = Poppins, ltr = true, modifier = Modifier.align(Alignment.CenterHorizontally))
        Spacer(Modifier.height(32.dp))
    }
}

/** «خروج از حساب»: کارت جدا از بقیه‌ی ردیف‌ها، توخالی با لبه و نشان قرمز هشدار؛ در تم قرمز هم با دکمه‌های پر تم یکی نمی‌شود */
@Composable
private fun LogoutCard(onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RL)
    Row(
        Modifier.fillMaxWidth().heightIn(min = D.RowH + D.S2).clip(shape).background(K.Red.copy(alpha = .12f)).border(1.dp, K.Red.copy(alpha = .45f), shape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(D.IconBox).background(K.Red, CircleShape), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(20.dp)) {
                iconPath("M13.5 4.5H7a2 2 0 0 0-2 2v11a2 2 0 0 0 2 2h6.5", K.Ink, 2.2f)
                iconPath("M10.5 12h9.2M16.4 8.4 20 12l-3.6 3.6", K.Ink, 2.2f)
            }
        }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T("خروج از حساب", size = D.TxtTitle, color = lerp(K.Red, Color.White, .35f), weight = FontWeight.Black, maxLines = 1, fit = true)
            T("حذف اشتراک از این گوشی", size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
        }
    }
}

@Composable
private fun Group(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Spacer(Modifier.height(D.S4))
    T(title, size = 13.sp, color = K.Accent, weight = FontWeight.Black, modifier = Modifier.padding(start = D.S1, bottom = D.S2))
    KCard(modifier.fillMaxWidth(), padding = D.CardPad, content = content)
}

/** جای ثابت انتهای هر ردیف تنظیمات: کلید و فلش‌ها در یک راستا */
private val TrailW = 48.dp

@Composable
fun SwitchRow(icon: String, title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = D.RowH), verticalAlignment = Alignment.CenterVertically) {
        SettingIcon(icon, K.Gold)
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(title, size = D.TxtTitle, maxLines = 1, fit = true)
            T(sub, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
        }
        Box(Modifier.width(TrailW), contentAlignment = Alignment.Center) { KankiSwitch(checked, onChange) }
    }
}

@Composable
fun MenuRow(
    icon: String, title: String, sub: String, expanded: Boolean,
    arrow: Boolean = false, tint: Color = K.Gold, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = D.RowH).clip(RoundedCornerShape(D.RS)).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(icon, tint)
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(title, size = D.TxtTitle, maxLines = 1, fit = true)
            TextFade(sub, Modifier.fillMaxWidth(), "sub") { T(it, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal) }
        }
        Box(Modifier.width(TrailW), contentAlignment = Alignment.Center) {
            if (arrow) Chevron(K.Gold) else ChevronDown(expanded, K.Gold)
        }
    }
}

@Composable
fun DnsPicker(current: String, onSet: (String) -> Unit) {
    val keys = DnsOptions.list.map { it.first }
    var custom by remember { mutableStateOf(if (current !in keys) current else "") }
    var customMode by remember { mutableStateOf(current !in keys) }
    // only a list of IP addresses is ever saved; anything else stays in the box with a hint until it is fixed
    val customOk = DnsOptions.normalize(custom)?.takeIf { it.isNotEmpty() }
    val customBad = custom.isNotBlank() && customOk == null
    Column(Modifier.padding(bottom = 6.dp)) {
        DnsOptions.list.forEach { (value, title) ->
            DnsRow(title, value.ifBlank { "تنظیم پیشنهادی" }, !customMode && current == value) { customMode = false; onSet(value) }
        }
        DnsRow("DNS دلخواه", "آدرس را خودتان وارد کنید", customMode) { customMode = true; customOk?.let(onSet) }
        Unfold(customMode) {
            Column {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        value = custom,
                        onValueChange = { v ->
                            custom = v.take(200)
                            DnsOptions.normalize(custom)?.takeIf { it.isNotEmpty() }?.let(onSet)
                        },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, isError = customBad,
                        placeholder = { T("1.1.1.1, 8.8.8.8", size = 14.sp, color = K.Sub, font = Poppins, ltr = true) },
                        textStyle = TextStyle(fontFamily = Poppins, fontSize = 14.sp, color = K.Text),
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = K.Gold, unfocusedBorderColor = K.Line, cursorColor = K.Gold),
                    )
                }
                val hint = if (DnsOptions.looksIpv6(custom)) tr("DNS از نوع IPv6 پشتیبانی نمی‌شود؛ فقط آدرس IPv4 وارد کنید")
                    else if (DnsOptions.looksLocal(custom)) tr("آدرس شبکه‌ی داخلی از داخل VPN جواب نمی‌دهد؛ یک DNS عمومی وارد کنید")
                    else trf("فقط آدرس IPv4، با ویرگول جدا (حداکثر %d تا)", DnsOptions.MAX_SERVERS)
                Unfold(customBad) { TextFade(hint, Modifier.fillMaxWidth().padding(top = 4.dp), "hint") { T(it, size = 11.sp, color = K.Red, weight = FontWeight.Normal) } }
            }
        }
        T("تغییر DNS از اتصال بعدی اعمال می‌شود", size = 11.sp, color = K.Sub, weight = FontWeight.Normal, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun DnsRow(title: String, sub: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(D.RowS).clip(RoundedCornerShape(D.RS)).clickable(onClick = onClick).padding(horizontal = D.S1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckMark(selected, D.Icon)
        Spacer(Modifier.width(D.S3))
        Column {
            T(title, size = 13.sp, maxLines = 1)
            AutoText(sub, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
        }
    }
}

/** انتخاب تم: چهار پیش‌نمایش کوچک صفحه‌ی خانه در یک ردیف، هر کدام با رنگ‌های خود همان تم و نامش زیر آن */
@Composable
fun ThemePicker(onSet: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = D.S2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingIcon("palette", K.Accent)
            Spacer(Modifier.width(D.S3))
            T("تم برنامه", size = D.TxtTitle)
        }
        Spacer(Modifier.height(D.S3))
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(D.S2)) {
            Themes.forEach { p -> ThemeCard(p, ThemeState.targetId == p.id, Modifier.weight(1f)) { onSet(p.id) } }
        }
    }
}

/**
 * یک تم به شکل یک گوشی کوچک: زمینه‌ی آن تم با نور نرم بالایش، حلقه‌ی دکمه‌ی اتصال، دو خط متن و یک خط باریک به رنگ تم. انتخاب‌شده: لبه‌ی
 * نئونی همان تم و تیک گوشه، هر دو با گذار نرم. کارت و نام با هم یک گزینه‌ی رادیویی‌اند.
 */
@Composable
private fun ThemeCard(p: KankiThemePalette, sel: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val on by animateFloatAsState(if (sel) 1f else 0f, tween(THEME_MS), label = "theme")
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.clip(shape).selectable(selected = sel, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(
            Modifier.fillMaxWidth().height(88.dp).clip(shape)
                .background(Brush.verticalGradient(listOf(p.bgTop, p.bgMid, p.bgBottom)))
                .border((1f + .6f * on).dp, lerp(p.gold.copy(alpha = .28f), p.gold, on), shape),
        ) {
            val u = 1.dp.toPx()
            val top = Offset(center.x, 0f)
            drawCircle(Brush.radialGradient(listOf(p.gold.copy(alpha = .20f + .10f * on), Color.Transparent), top, size.width * .75f), size.width * .75f, top)
            val c = Offset(center.x, 34f * u)
            val r = 14f * u
            drawCircle(Brush.radialGradient(listOf(p.gold.copy(alpha = .16f + .20f * on), Color.Transparent), c, r * 2.1f), r * 2.1f, c)
            drawCircle(lerp(p.bgMid, Color.Black, .35f), r, c)
            drawCircle(p.gold.copy(alpha = .25f), r, c, style = Stroke(1.2f * u))
            drawArc(Brush.sweepGradient(listOf(p.gold2, p.gold, p.gold2), c), -90f, 270f, false, Offset(c.x - r, c.y - r), Size(r * 2, r * 2), style = Stroke(2.6f * u, cap = StrokeCap.Round))
            drawCircle(p.gold, 3f * u, c)
            val pad = 12f * u
            val w = size.width - pad * 2
            drawRoundRect(p.text.copy(alpha = .60f), Offset(center.x - w * .32f, 57f * u), Size(w * .64f, 3f * u), CornerRadius(1.5f * u))
            drawRoundRect(p.sub.copy(alpha = .40f), Offset(center.x - w * .20f, 64f * u), Size(w * .40f, 2.5f * u), CornerRadius(1.25f * u))
            drawRoundRect(Brush.horizontalGradient(listOf(p.fill, p.gold2), pad, pad + w), Offset(pad, 74f * u), Size(w, 4f * u), CornerRadius(2f * u))
            if (on > 0f) {
                val k = Offset(size.width - 13f * u, 13f * u)
                val s = (.6f + .4f * on) * u
                drawCircle(p.gold.copy(alpha = on), 7.5f * s, k)
                val tick = Path().apply { moveTo(k.x - 3.2f * s, k.y + .2f * s); lineTo(k.x - .8f * s, k.y + 2.6f * s); lineTo(k.x + 3.4f * s, k.y - 2.4f * s) }
                drawPath(tick, p.onPrimary.copy(alpha = on), style = Stroke(1.8f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        Spacer(Modifier.height(6.dp))
        PickText({ on }) { bold ->
            T(ThemeNames[p.id] ?: p.id, size = 10.5.sp, color = if (bold) K.Text else K.Sub, font = Poppins, weight = if (bold) FontWeight.Bold else FontWeight.SemiBold, ltr = true, maxLines = 1, fit = true)
        }
        Spacer(Modifier.height(2.dp))
    }
}
