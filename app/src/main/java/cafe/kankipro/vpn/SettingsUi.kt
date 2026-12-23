package cafe.kankipro.vpn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = D.PagePad)) {
        Spacer(Modifier.height(D.S1))
        Heading("تنظیمات")
        tip?.let { Spacer(Modifier.height(D.S3)); RobotBanner(it, onClose = onCloseTip) }

        Group("اتصال", Modifier.guideTarget("settings")) {
            MenuRow("dns", "DNS", dnsTitle(ui.dns), dnsOpen, tint = K.Accent) { dnsOpen = !dnsOpen }
            AnimatedVisibility(visible = dnsOpen) { DnsPicker(ui.dns, act.setDns) }
            HDivider()
            SwitchRow("auto", "اتصال خودکار", "با باز کردن اپ، خودکار وصل شود", ui.autoConnect, act.setAuto)
            HDivider()
            MenuRow("kill", "کیل‌سوییچ و همیشه‌روشن", "جلوگیری از نشت اینترنت هنگام قطعی", false, arrow = true, tint = K.Green, onClick = act.openKill)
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
            Row(Modifier.fillMaxWidth().height(D.RowH), verticalAlignment = Alignment.CenterVertically) {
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
                Modifier.fillMaxWidth().height(D.RowH).clip(RoundedCornerShape(D.RS)).clickable(onClick = act.guide),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(D.IconBox), contentAlignment = Alignment.Center) { RobotFace(D.IconBox) }
                Spacer(Modifier.width(D.S3))
                Column(Modifier.weight(1f)) {
                    T("راهنمای برنامه", size = D.TxtTitle, maxLines = 1)
                    T("ربات کانکی همه‌جای برنامه را نشانت می‌دهد", size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal, maxLines = 1)
                }
                Chevron(K.Gold)
            }
            HDivider()
            MenuRow("cart", "خرید و تمدید اشتراک", "از طریق ربات تلگرام", false, arrow = true, onClick = act.buy)
            HDivider()
            MenuRow("support", "پشتیبانی", "@KANKI_VPN_ADMIN", false, arrow = true, onClick = act.support)
            HDivider()
            MenuRow("share", "معرفی به دوستان", "ارسال لینک ربات کانکی", false, arrow = true, onClick = act.share)
            HDivider()
            MenuRow("logout", "خروج از حساب", "حذف اشتراک از این گوشی", false, danger = true, onClick = act.logout)
        }

        Spacer(Modifier.height(D.S4))
        T("Kanki VPN · v${ui.version}", size = 12.sp, color = K.Sub, font = Poppins, ltr = true, modifier = Modifier.align(Alignment.CenterHorizontally))
        Spacer(Modifier.height(D.S4 + NAV_RISE))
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
    Row(Modifier.fillMaxWidth().height(D.RowH), verticalAlignment = Alignment.CenterVertically) {
        SettingIcon(icon, K.Gold)
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(title, size = D.TxtTitle, maxLines = 1)
            T(sub, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal, maxLines = 1)
        }
        Box(Modifier.width(TrailW), contentAlignment = Alignment.Center) { GlassSwitch(checked, onChange, small = true) }
    }
}

@Composable
fun MenuRow(
    icon: String, title: String, sub: String, expanded: Boolean,
    arrow: Boolean = false, danger: Boolean = false, tint: Color = K.Gold, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(D.RowH).clip(RoundedCornerShape(D.RS)).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(icon, if (danger) K.Red else tint)
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(title, size = D.TxtTitle, color = if (danger) K.Red else K.Text, maxLines = 1)
            T(sub, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal, maxLines = 1)
        }
        Box(Modifier.width(TrailW), contentAlignment = Alignment.Center) {
            when {
                danger -> {}
                arrow -> Chevron(K.Gold)
                else -> T(if (expanded) "▲" else "▼", size = 12.sp, color = K.Gold)
            }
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
            DnsRow(title, value.ifBlank { "از کانفیگ سرور" }, !customMode && current == value) { customMode = false; onSet(value) }
        }
        DnsRow("DNS دلخواه", "آدرس را خودتان وارد کنید", customMode) { customMode = true; customOk?.let(onSet) }
        if (customMode) {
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
                else trf("فقط آدرس IPv4، با ویرگول جدا (حداکثر %d تا)", DnsOptions.MAX_SERVERS)
            if (customBad) T(hint, size = 11.sp, color = K.Red, weight = FontWeight.Normal, modifier = Modifier.padding(top = 4.dp))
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

/** انتخاب تم (۱.۵۵): چهار دایره‌ی رنگ در یک ردیف، هر کدام با نام تم زیرش */
@Composable
fun ThemePicker(onSet: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = D.S2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingIcon("palette", K.Accent)
            Spacer(Modifier.width(D.S3))
            T("تم برنامه", size = D.TxtTitle)
        }
        Spacer(Modifier.height(D.S2))
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            Themes.forEach { p -> ThemeSwatch(p, ThemeState.targetId == p.id, Modifier.weight(1f)) { onSet(p.id) } }
        }
    }
}

/**
 * یک تم: دایره‌ی گرادیان دو رنگ همان تم با حلقه‌ی نئونی باریک دورش (نه رنگ تم فعلی). انتخاب‌شده: حلقه‌ی پررنگ با هاله و تیک واضح
 * وسط. دایره و نام با هم یک گزینه‌ی رادیویی‌اند.
 */
@Composable
private fun ThemeSwatch(p: Palette, sel: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val on by animateFloatAsState(if (sel) 1f else 0f, tween(240), label = "swatch")
    Column(
        modifier.clip(RoundedCornerShape(D.RM)).selectable(selected = sel, role = Role.RadioButton, onClick = onClick).padding(vertical = D.S1),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(52.dp)) {
            val ring = 20.dp.toPx()
            if (on > 0f) drawCircle(Brush.radialGradient(listOf(p.gold.copy(alpha = .55f * on), Color.Transparent), radius = 26.dp.toPx()), 26.dp.toPx())
            drawCircle(p.bgBottom, ring)
            drawCircle(p.gold.copy(alpha = .16f + .14f * on), ring, style = Stroke(4.dp.toPx()))
            drawCircle(p.gold.copy(alpha = .55f + .45f * on), ring, style = Stroke((1.2f + .8f * on).dp.toPx()))
            val dot = 15.dp.toPx()
            drawCircle(Brush.linearGradient(listOf(p.goldLight, p.gold, p.gold2), Offset(center.x - dot, center.y - dot), Offset(center.x + dot, center.y + dot)), dot)
            if (on > 0f) {
                val u = 1.dp.toPx()
                val tick = Path().apply {
                    moveTo(center.x - 6.2f * u, center.y + .4f * u)
                    lineTo(center.x - 1.8f * u, center.y + 4.8f * u)
                    lineTo(center.x + 6.6f * u, center.y - 4.6f * u)
                }
                drawPath(tick, p.onGold.copy(alpha = on), style = Stroke(2.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        Spacer(Modifier.height(2.dp))
        T(ThemeNames[p.id] ?: p.id, size = 10.5.sp, color = if (sel) K.Text else K.Sub, font = Poppins, weight = if (sel) FontWeight.Bold else FontWeight.SemiBold, ltr = true, maxLines = 1, fit = true)
    }
}
