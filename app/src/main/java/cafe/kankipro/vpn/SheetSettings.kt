package cafe.kankipro.vpn

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// نمای تنظیمات پنل‌های گیمینگ و ضد فیلتر (چرخ‌دنده‌ی سربرگ)

/** خواندن و نوشتن اندازه‌ی بسته‌ی دلخواه هر پروتکل؛ [panel]: بزرگ‌ترین مقداری که پنل برای کانفیگ‌های آن گذاشته (null: هنوز خوانده نشده) */
class MtuStore(val get: (String) -> String = { "" }, val set: (String, String) -> Unit = { _, _ -> }, val panel: (String) -> Int? = { null })

/** نمای تنظیمات گیمینگ: «انتخاب بازی‌ها» و MTU */
@Composable
internal fun GameSettings(gameCount: Int, onPickGames: () -> Unit, families: List<GameFamilyUi>, mtu: MtuStore) = SettingsPage {
    SettingLink(
        "انتخاب بازی‌ها",
        if (AppGate.supported) trf("لیست برنامه‌های مجاز در حالت گیمینگ · %d بازی", gameCount)
        else tr("لیست برنامه‌های مجاز در حالت گیمینگ · بستن بقیه‌ی برنامه‌ها روی اندروید 10 به بالا"),
        onPickGames,
    )
    MtuFields(families, mtu)
}

/** نمای تنظیمات ضد فیلتر: پروتکل‌هایی که اتصال خودکار از بینشان می‌گردد، و MTU */
@Composable
internal fun FilterSettings(useX: Boolean, useAwg: Boolean, onTicks: (Boolean, Boolean) -> Unit, families: List<GameFamilyUi>, mtu: MtuStore) = SettingsPage {
    SetLabel("اتصال خودکار از بین این‌ها می‌گردد")
    TickRow("Xray", tr("پروتکل‌های VLESS · Trojan · Shadowsocks برای سخت‌ترین محدودیت‌ها"), useX, enabled = useAwg || !useX) { onTicks(it, useAwg) }
    TickRow("Amnezia · Hysteria2", tr("مستقیم و تانل؛ سریع‌تر روی شبکه‌ی کم‌محدود"), useAwg, enabled = useX || !useAwg) { onTicks(useX, it) }
    MtuFields(families, mtu)
}

/** اسکرول دارد تا با کیبورد باز هم خانه‌ی در حال نوشتن بالای آن بماند */
@Composable
private fun SettingsPage(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        content()
        Spacer(Modifier.height(D.S4))
    }
}

@Composable
private fun TickRow(title: String, sub: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(title, size = 13.sp, color = K.Text, weight = FontWeight.Bold)
            T(sub, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
        }
        Spacer(Modifier.width(D.S2))
        KankiSwitch(on, onChange, enabled = enabled)
    }
}

/** یک ردیف تنظیمات با آیکون و فلش (مثل «انتخاب بازی‌ها») */
@Composable
private fun SettingLink(title: String, sub: String, onClick: () -> Unit) {
    val c = modeColor(KMode.GAME)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).softGlass(RoundedCornerShape(D.RM)).pressable(onClick = onClick).padding(horizontal = D.S3, vertical = D.S2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).softGlass(CircleShape, selected = true, tint = c), contentAlignment = Alignment.Center) { ModeIcon(KMode.GAME, c, 17.dp) }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(title, size = 13.5.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1)
            T(sub, size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
        }
        Canvas(Modifier.size(11.dp).graphicsLayer { rotationZ = 180f }) { backArrow(K.Sub) }
    }
}

/** عنوان کوچک یک بخش تنظیمات */
@Composable
private fun SetLabel(text: String) =
    T(text, size = 13.sp, color = K.Text, weight = FontWeight.Black, modifier = Modifier.padding(top = D.S4, bottom = D.S1))

/** ایراد یک مقدار MTU برای کاربر؛ null یعنی درست است. خالی یعنی پیش‌فرض پنل؛ مقدار پنل یا بیشتر از آن هیچ اثری ندارد ([applyMtu]) */
internal fun mtuError(v: String, panel: Int?): String? {
    if (v.isBlank()) return null
    val n = v.toIntOrNull()
    return when {
        // چیزی کمتر از مقدار پنل ممکن نیست: دو پیام بعدی هیچ عددی را قبول نمی‌کردند
        panel != null && panel <= MTU_RANGE.first -> trf("مقدار پنل (%d) کمترین اندازه است؛ این خانه را خالی بگذارید.", panel)
        n == null || n !in MTU_RANGE -> trf("عددی بین %d تا %d بنویسید، یا خالی بگذارید.", MTU_RANGE.first, MTU_RANGE.last)
        panel != null && n >= panel -> trf("باید کمتر از مقدار پنل (%d) باشد.", panel)
        else -> null
    }
}

/** فقط رقم (فارسی هم)، حداکثر چهار تا */
internal fun mtuDigits(t: String): String = t.mapNotNull { it.digitToIntOrNull()?.digitToChar() }.joinToString("").take(4)

/**
 * MTU دلخواه پروتکل‌های WireGuard؛ اندازه‌ی بسته‌ی بقیه را هسته‌شان یا پنل تعیین می‌کند. فقط پروتکل‌هایی که در همین پنل هستند؛
 * AmneziaWG مستقیم و تانل یک عدد دارند. تا «ذخیره تغییرات» زده نشود چیزی عوض نمی‌شود و عدد نادرست ذخیره نمی‌شود.
 */
@Composable
private fun MtuFields(families: List<GameFamilyUi>, store: MtuStore) {
    val mine = Modes.GAME_FAMILIES.filter { (k, _) -> families.any { it.key == k && it.servers.isNotEmpty() } }
    if (mine.isEmpty()) return
    val focus = LocalFocusManager.current
    fun stored() = mine.associate { (k, protos) -> k to protos.firstNotNullOfOrNull { p -> store.get(p).ifBlank { null } }.orEmpty() }
    val keys = mine.map { it.first }
    var saved by remember(keys) { mutableStateOf(stored()) }
    var text by remember(keys) { mutableStateOf(saved) }
    var done by remember(keys) { mutableStateOf(false) }
    val errors = mine.associate { (k, protos) -> k to mtuError(text[k].orEmpty(), protos.mapNotNull { store.panel(it) }.maxOrNull()) }
    val error = errors.values.firstOrNull { it != null }

    SetLabel("اندازه بسته (MTU)")
    T("اگر سایت‌ها نیمه‌کاره باز می‌شوند عدد کمتری امتحان کنید (مثلاً 1280). خالی یعنی پیش‌فرض پنل.", size = D.TxtSub, color = K.Sub, weight = FontWeight.Normal)
    Spacer(Modifier.height(D.S2))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.S2)) {
        mine.forEach { (k, protos) ->
            Column(Modifier.weight(1f)) {
                T(protoLabel(protos.first()), size = 12.sp, color = K.Sub, weight = FontWeight.Bold, ltr = true, maxLines = 1, modifier = Modifier.padding(start = D.S1, bottom = D.S1))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        value = text[k].orEmpty(),
                        onValueChange = { text = text + (k to mtuDigits(it)); done = false },
                        modifier = Modifier.fillMaxWidth().testTag("mtu_$k"), singleLine = true, isError = errors[k] != null,
                        placeholder = { T("پیش‌فرض پنل", size = 12.sp, color = K.Sub.copy(alpha = .75f), weight = FontWeight.Normal, maxLines = 1, fit = true) },
                        textStyle = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = K.Text, fontFeatureSettings = "tnum"),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                        shape = RoundedCornerShape(D.RS),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = K.Gold, unfocusedBorderColor = K.Sub.copy(alpha = .35f), errorBorderColor = K.Red, cursorColor = K.Gold, errorCursorColor = K.Red,
                        ),
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    val (note, c) = when {
        error != null -> error to K.Red
        done -> tr("ذخیره شد؛ از اتصال بعدی اعمال می‌شود.") to K.Good
        else -> tr("تغییرات از اتصال بعدی اعمال می‌شود") to K.Sub
    }
    T(note, size = D.TxtSub, color = c, weight = FontWeight.Medium)
    Spacer(Modifier.height(D.S3))
    GoldButton("ذخیره تغییرات", Modifier.fillMaxWidth(), enabled = error == null && text != saved) {
        mine.forEach { (k, protos) -> protos.forEach { store.set(it, text[k].orEmpty()) } }
        saved = text
        done = true
        focus.clearFocus()
    }
}
