package cafe.kankipro.vpn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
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
        Spacer(Modifier.height(D.S4))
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
    Column(Modifier.padding(bottom = 6.dp)) {
        DnsOptions.list.forEach { (value, title) ->
            DnsRow(title, value.ifBlank { "از کانفیگ سرور" }, !customMode && current == value) { customMode = false; onSet(value) }
        }
        DnsRow("DNS دلخواه", "آدرس را خودتان وارد کنید", customMode) { customMode = true }
        if (customMode) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = custom,
                    onValueChange = { custom = it; onSet(it.trim()) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { T("1.1.1.1, 8.8.8.8", size = 14.sp, color = K.Sub, font = Poppins, ltr = true) },
                    textStyle = TextStyle(fontFamily = Poppins, fontSize = 14.sp, color = K.Text),
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = K.Gold, unfocusedBorderColor = K.Line, cursorColor = K.Gold),
                )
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

/**
 * انتخاب تم (۱.۳۲): شش تم شیشه‌ای در دو ردیف سه‌تایی. هر خانه یک دایره از زمینه و رنگ نئونی همان تم و نامش؛
 * انتخاب‌شده حلقه‌ی نئونی می‌گیرد.
 */
@Composable
fun ThemePicker(onSet: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingIcon("palette", K.Accent)
            Spacer(Modifier.width(D.S3))
            T("تم برنامه", size = D.TxtTitle)
        }
        Spacer(Modifier.height(D.S3))
        Themes.chunked(3).forEachIndexed { ri, rowItems ->
            if (ri > 0) Spacer(Modifier.height(D.S2))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.S2)) {
                rowItems.forEach { p ->
                    val sel = ThemeState.targetId == p.id
                    ThemePreview(p, sel, Modifier.weight(1f)) { onSet(p.id) }
                }
            }
        }
    }
}

/**
 * ۱.۴۵.۱: هر تم یک پیش‌نمایش واقعی از صفحه‌ی خودش، فقط با رنگ‌های همان تم (نه تم فعلی): زمینه‌ی گرادیان، نور رنگ
 * اصلی، دکمه‌ی پاور، چهار نقطه‌ی رنگ حالت‌ها، یک خط متن و زیرمتن به رنگ متن همان تم (تا کنتراستش دیده شود) و نوار تب‌ها.
 * انتخاب‌شده: قاب دولایه‌ی رنگ همان تم و تیک در گوشه‌ی شروع (راست در فارسی). کل کارت یک گزینه‌ی رادیویی است.
 */
@Composable
private fun ThemePreview(p: Palette, sel: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(D.RM)
    Column(
        modifier.clip(shape).selectable(selected = sel, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick).padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().height(88.dp)
                .border(if (sel) 2.dp else 0.dp, if (sel) p.gold.copy(alpha = .45f) else Color.Transparent, RoundedCornerShape(D.RM + 2.dp))
                .padding(if (sel) 3.dp else 0.dp)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(p.bgTop, p.bgMid, p.bgBottom)))
                .border(if (sel) 2.dp else 1.dp, if (sel) p.gold else p.sub.copy(alpha = .30f), shape)
                .drawBehind {
                    val c = androidx.compose.ui.geometry.Offset(size.width / 2, size.height * .40f)
                    // نور رنگ اصلی تم پشت دکمه
                    drawCircle(Brush.radialGradient(listOf(p.gold.copy(alpha = .42f), Color.Transparent), center = c, radius = size.minDimension * .5f), size.minDimension * .5f, c)
                    // دکمه‌ی پاور کوچک: حلقه‌ی رنگ تم و نشان پاور
                    val r = size.minDimension * .2f
                    drawCircle(p.bgMid, r, c)
                    drawCircle(p.gold, r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    val ir = r * .5f
                    drawArc(p.power, -60f, 300f, false, topLeft = c - androidx.compose.ui.geometry.Offset(ir, ir),
                        size = androidx.compose.ui.geometry.Size(ir * 2, ir * 2), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    drawLine(p.power, c - androidx.compose.ui.geometry.Offset(0f, ir * 1.15f), c - androidx.compose.ui.geometry.Offset(0f, ir * .2f), 1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    // چهار حالت دور دکمه، به رنگ‌های همان تم
                    val dr = 2.6.dp.toPx()
                    listOf(p.modeSmart to (-1f to -1f), p.modeGame to (-1f to 1f), p.modeAnti to (1f to -1f), p.modeDns to (1f to 1f)).forEach { (col, xy) ->
                        drawCircle(col, dr, c + androidx.compose.ui.geometry.Offset(xy.first * r * 1.9f, xy.second * r * .9f))
                    }
                    // نوار پایین (مثل نوار تب‌ها)
                    drawRoundRect(Brush.verticalGradient(listOf(p.navTop, p.navBottom)), topLeft = androidx.compose.ui.geometry.Offset(size.width * .2f, size.height * .88f),
                        size = androidx.compose.ui.geometry.Size(size.width * .6f, size.height * .06f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f))
                },
        ) {
            // متن نمونه به رنگ متن همان تم روی زمینه‌ی همان تم
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                T("Kanki", size = 9.sp, color = p.text, font = Poppins, weight = FontWeight.Bold, ltr = true, maxLines = 1)
                T("متصل", size = 7.5.sp, color = p.sub, weight = FontWeight.Bold, maxLines = 1)
            }
            if (sel) Box(Modifier.align(Alignment.TopStart).padding(5.dp)) { CheckMark(true, 16.dp, p.gold) }
        }
        Spacer(Modifier.height(5.dp))
        T(ThemeNames[p.id] ?: p.id, size = 10.5.sp, color = if (sel) K.Text else K.Sub, font = Poppins, weight = if (sel) FontWeight.Bold else FontWeight.SemiBold, ltr = true, maxLines = 1)
    }
}

// ================================================================== پنل حساب

class AccountActions(
    val close: () -> Unit = {},
    val refresh: () -> Unit = {},
    val copy: () -> Unit = {},
    val renew: () -> Unit = {},
    val support: () -> Unit = {},
)

@Composable
fun AccountSheet(visible: Boolean, a: Account?, act: AccountActions) {
    AnimatedVisibility(visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Box(
            Modifier.fillMaxSize().background(Color(0xCC000000))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = act.close),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(visible, enter = scaleIn(initialScale = .92f) + fadeIn(), exit = scaleOut(targetScale = .95f) + fadeOut()) {
                KCard(
                    Modifier.padding(D.PagePad).fillMaxWidth()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
                    padding = D.S4, border = K.Gold.copy(alpha = .5f),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RoundIcon(D.IconBox + D.S2, filled = true, onClick = {}) { androidx.compose.foundation.Canvas(Modifier.size(D.Icon)) { accountIcon(K.Gold) } }
                        Spacer(Modifier.width(D.S3))
                        Column(Modifier.weight(1f)) {
                            AutoText(a?.username?.ifBlank { "—" } ?: "—", size = 17.sp)
                            T("اطلاعات حساب", size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
                        }
                        if (a != null) Pill(faStatus(a.status), color = if (isActive(a.status)) K.Good else K.Red)
                    }
                    if (a != null) {
                        Spacer(Modifier.height(D.S4))
                        val f = a.limitGb?.let { l -> a.usedGb?.let { u -> if (l > 0) ((l - u) / l).toFloat() else null } }
                        if (f != null) {
                            Row {
                                T("حجم باقی‌مانده", size = 12.sp, color = K.Sub, weight = FontWeight.Normal)
                                Spacer(Modifier.weight(1f))
                                AutoText(a.dataRemaining, size = 13.sp)
                            }
                            Spacer(Modifier.height(D.S2))
                            ProgressLine(f, if (f < .1f) K.Red else if (f < .25f) K.Warn else K.Good)
                            Spacer(Modifier.height(D.S2))
                        } else if (a.limitGb != null && a.limitGb <= 0.0) {
                            InfoRow("حجم باقی‌مانده", SubscriptionApi.UNLIMITED)
                        }
                        InfoRow("مصرف‌شده", a.used)
                        InfoRow("زمان باقی‌مانده", PanelTime.remainingShown(a.expiresAt))
                        // زمانِ نامحدود: «تاریخ انقضا: بدون محدودیت» تکرار همان خط بالاست و نشان داده نمی‌شود
                        if (a.expiresAt != null) InfoRow("تاریخ انقضا", PanelTime.dateShown(a.expiresAt))
                        InfoRow("اتصال همزمان", a.connections)
                    }
                    Spacer(Modifier.height(D.S4))
                    GoldButton("تمدید سرویس", Modifier.fillMaxWidth(), onClick = act.renew)
                    Spacer(Modifier.height(D.S2))
                    Row(horizontalArrangement = Arrangement.spacedBy(D.S2)) {
                        SmallLine("بروزرسانی", Modifier.weight(1f), onClick = act.refresh)
                        SmallLine("کپی سابلینک", Modifier.weight(1f), onClick = act.copy)
                        SmallLine("پشتیبانی", Modifier.weight(1f), onClick = act.support)
                    }
                    Spacer(Modifier.height(D.S1))
                    T("بستن", size = 13.sp, color = K.Sub, modifier = Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(D.RT)).clickable(onClick = act.close).padding(D.S2))
                }
            }
        }
    }
}
