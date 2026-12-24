package cafe.kankipro.vpn

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// پنل‌های پایین گیمینگ و ضد فیلتر: پروتکل‌ها، سرورها و تنظیمات هر حالت

/**
 * پنل گیمینگ یا ضد فیلتر روی بدنه‌ی مشترک [GlassSheet]. دکمه‌های سربرگ: پینگ دوباره و چرخ‌دنده؛ در نمای تنظیمات به‌جای آن دو
 * «بازگشت به سرورها».
 */
@Composable
fun ModeSheet(
    shown: MutableTransitionState<Boolean>, mode: KMode, title: String, want: Dp, onClose: () -> Unit,
    inSettings: Boolean, onSettings: () -> Unit, onBack: () -> Unit,
    pinging: Boolean, onRefresh: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassSheet(
        shown, K.Gold, if (inSettings) trf("تنظیمات %s", tr(title)) else tr(title), want, onClose,
        icon = { ModeIcon(mode, K.Gold, 18.dp) },
        actions = {
            if (inSettings) RoundIcon("بازگشت", SHEET_BTN, onClick = onBack) { Canvas(Modifier.size(13.dp)) { backArrow(K.Text) } }
            else {
                RefreshPings(pinging, onRefresh)
                Box(Modifier.guideTarget(if (mode == KMode.GAME) "game_only" else "filter_set")) { SettingsButton(onSettings) }
            }
        },
        content = content,
    )
}

/** چرخ‌دنده‌ی سربرگ پنل‌ها */
@Composable
fun SettingsButton(onClick: () -> Unit) = RoundIcon("تنظیمات", SHEET_BTN, onClick = onClick) { Canvas(Modifier.size(17.dp)) { gearIcon(K.Text) } }

/**
 * برچسب راه («مستقیم» یا «تانل») با دو رنگ مکمل در هر تم، تا با یک نگاه از هم جدا باشند؛ هم‌عرض و هم‌ارتفاع همه‌جا و متن دقیقاً وسط (بی
 * فاصله‌ی اضافه‌ی بالا و پایین فونت)، تا در گیمینگ و ضد فیلتر یک خط منظم بسازند.
 */
@Composable
fun SideTag(tunnel: Boolean) {
    val c = if (tunnel) K.RouteTunnel else K.RouteDirect
    Box(
        Modifier.width(48.dp).height(19.dp).softGlass(RoundedCornerShape(50), selected = true, tint = c),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Text(
            tr(if (tunnel) "تانل" else "مستقیم"), maxLines = 1,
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

/** یک سرور در پنل‌ها: پرچم، اسم (کشور · شهر)، نوع («VLESS XHTTP»، «Amnezia»)، پینگ و راهش (tunnel / direct) */
data class SheetServer(val node: String, val proto: String, val flag: String, val name: String, val kind: String, val ping: Long?, val side: String = "direct", val q: Modes.GameQ? = null, val group: String = "")

/** یک خانواده‌ی پروتکل در پنل گیمینگ یا ضد فیلتر (Amnezia، Xray، …) با سرورهای خودش */
data class GameFamilyUi(val key: String, val title: String, val servers: List<SheetServer>)

/** راه هر سرور برای فیلتر سه‌حالته‌ی بالای فهرست */
fun sideOf(sv: SheetServer): String = if (sv.side == "tunnel") "tunnel" else "direct"

/** یک سرور برای کنار هم گذاشتن مستقیم و تانلش: Xray با «group» پنل (یا اسم ردیف)، بقیه با شناسه‌ی سرور بی پسوند تانل */
fun serverKey(sv: SheetServer): String = if (sv.proto == "xray") "x:" + sv.group.ifBlank { sv.name + "|" + sv.kind } else nodeParent(sv.node)

/** فهرست یک پروتکل با فیلتر «همه / مستقیم / تانل» */
fun filterSide(list: List<SheetServer>, side: String): List<SheetServer> = if (side == "all") list else list.filter { sideOf(it) == side }

/** بهترین پینگ همان سرورهایی که با این فیلتر دیده می‌شوند (ردیف انتخاب خودکار بالای فهرست)؛ null: هیچ کدام جواب نداده‌اند */
fun bestPing(list: List<SheetServer>, side: String): Long? = filterSide(list, side).mapNotNull { it.ping }.filter { it > 0 }.minOrNull()

/**
 * اسم سرورهایی که همه‌ی نوشته‌های کارتشان یکی است (دو سرور یک شهر با همان پروتکل و راه) شماره می‌گیرد: «سوئد · استکهلم 1»، «… 2». مستقیم و تانل
 * یک سرور یک شماره دارند، و شماره از خود شناسه‌ی سرور می‌آید، نه از ترتیب پینگ؛ پس هر بار همان است. کلید: «node|proto».
 */
internal fun numberedNames(all: List<SheetServer>): Map<String, String> = buildMap {
    fun id(sv: SheetServer) = sv.node + "|" + sv.proto
    for ((_, same) in all.groupBy { it.name to it.kind }) {
        if (same.groupBy { sideOf(it) }.values.none { it.size > 1 }) continue
        // سروری که پنل اسم گروهش را نداده مستقیم و تانلش از هم شناخته نمی‌شود: هر ردیف شماره‌ی خودش را دارد
        val paired = same.distinctBy { sideOf(it) + serverKey(it) }.size == same.size
        val key: (SheetServer) -> String = if (paired) ::serverKey else ::id
        val order = same.map(key).distinct().sortedWith(compareBy({ it.length }, { it }))
        for (sv in same) put(id(sv), sv.name + " " + (order.indexOf(key(sv)) + 1))
    }
}

/** کپسول یک پروتکل در نوار بالای پنل */
@Composable
private fun ProtoPill(title: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = K.Gold
    Box(
        modifier.height(D.PillH).softGlass(CircleShape, selected = selected, tint = c)
            .alpha(if (enabled) 1f else .4f)
            .then(if (enabled) Modifier.pressable(scale = .95f, onClick = onClick) else Modifier)
            .padding(horizontal = D.S2),
        contentAlignment = Alignment.Center,
    ) {
        T(title, size = 12.sp, color = if (selected) lerp(c, Color.White, .45f) else K.Sub, weight = if (selected) FontWeight.Black else FontWeight.Bold, maxLines = 1, ltr = true, fit = true)
    }
}

/** پروتکل‌ها در یک ردیف هم‌عرض، تمام پهنای پنل؛ هم‌راستا با فیلتر راه زیرشان */
@Composable
private fun ProtoBar(families: List<GameFamilyUi>, sel: String, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.S2)) {
        families.forEach { f -> ProtoPill(f.title, f.key == sel, f.servers.isNotEmpty(), Modifier.weight(1f)) { onPick(f.key) } }
    }
}

/** سوییچ کپسولی سه‌حالته‌ی یکپارچه: همه | مستقیم | تانل، با شمار هر کدام */
@Composable
private fun SideSwitch(sel: String, counts: Map<String, Int>, onPick: (String) -> Unit) {
    val c = K.Gold
    val sh = RoundedCornerShape(50)
    Row(
        Modifier.fillMaxWidth().height(D.SideH).clip(sh).background(Color.Black.copy(alpha = .28f)).border(1.dp, K.Rim.copy(alpha = .10f), sh).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf("all" to "همه", "direct" to "مستقیم", "tunnel" to "تانل").forEach { (k, name) ->
            val on = k == sel
            val n = counts[k] ?: 0
            Row(
                Modifier.weight(1f).fillMaxHeight()
                    .then(if (on) Modifier.softGlass(sh, selected = true, tint = c) else Modifier)
                    .alpha(if (n > 0 || k == "all" || on) 1f else .45f)
                    .pressable(scale = .97f) { onPick(k) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
            ) {
                T(name, size = 12.sp, color = if (on) K.Text else K.Sub, weight = if (on) FontWeight.Black else FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.width(5.dp))
                NumT("$n", 11.sp, if (on) lerp(c, Color.White, .45f) else K.Sub)
            }
        }
    }
}

/** سه میله‌ی قدرت سیگنال از روی پینگ ([signalLevel])، به همان رنگ عدد؛ بی پینگ هر سه خاموش */
@Composable
fun SignalBars(ping: Long?, modifier: Modifier = Modifier) {
    val on = signalLevel(ping)
    val c = if (ping == null) K.Sub else pingColor(ping)
    Canvas(modifier.size(15.dp, 11.dp)) {
        val w = size.width * .24f
        for (i in 0..2) {
            val h = size.height * (.42f + .29f * i)
            drawRoundRect(if (i < on) c else Color.White.copy(alpha = .16f), Offset(i * (size.width - w) / 2, size.height - h), Size(w, h), CornerRadius(w * .4f))
        }
    }
}

/** ستون ثابت آخر هر ردیف: میله‌های سیگنال و زیرش پینگ («…» تا جواب بیاید)؛ عرضش ثابت است تا با رسیدن پینگ چیزی جابه‌جا نشود */
@Composable
private fun PingColumn(ping: Long?) {
    Column(Modifier.width(48.dp), horizontalAlignment = Alignment.End) {
        SignalBars(ping)
        Spacer(Modifier.height(3.dp))
        when {
            ping == null -> T("…", size = 11.5.sp, color = K.Sub, maxLines = 1)
            ping < 0 -> T("—", size = 11.5.sp, color = K.Sub, maxLines = 1)
            else -> NumT("$ping ms", 11.5.sp, pingColor(ping))
        }
    }
}

/**
 * کارت یک سرور، یکسان در هر سه پنل: پرچم، «کشور · شهر» در یک خط، زیرش «نوع · وضعیت»، برچسب راه در ستون ثابت و سیگنال و پینگ.
 * انتخاب‌شده: ته‌رنگ کم و تیک روی پرچم. سروری که جواب نداد کم‌رنگ است و لمس نمی‌شود.
 */
@Composable
fun ServerCard(sv: SheetServer, name: String, selected: Boolean, enabled: Boolean, gaming: Boolean, onClick: () -> Unit) {
    val color = K.Gold
    val off = sv.ping != null && sv.ping < 0
    Row(
        Modifier.fillMaxWidth().padding(bottom = D.S2).height(CARD_H)
            .softGlass(RoundedCornerShape(D.RM), selected = selected, tint = color)
            .alpha(if (off) .45f else if (enabled) 1f else .6f)
            .semantics { this.selected = selected }
            .then(if (enabled && !off) Modifier.pressable(onClick = onClick) else Modifier)
            .padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            FlagBadge(sv.flag, 30.dp, Color.White.copy(alpha = .22f))
            if (selected) Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp)) { CheckMark(true, 14.dp, color) }
        }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            AutoText(name, size = 13.sp, color = K.Text, maxLines = 1, fit = true)
            Spacer(Modifier.height(2.dp))
            StatusLine(sv, gaming)
        }
        Spacer(Modifier.width(D.S2))
        SideTag(sideOf(sv) == "tunnel")
        Spacer(Modifier.width(D.S2))
        PingColumn(sv.ping)
    }
}

/** بلندی کارت هر سرور و «بهترین سرور» */
private val CARD_H = 56.dp

/** خط دوم هر کارت، در همه‌ی فهرست‌ها به یک شکل: «نوع · وضعیت»؛ در گیمینگ وضعیت از روی پایداری واقعی و درصد افت */
@Composable
private fun StatusLine(sv: SheetServer, gaming: Boolean) {
    val (txt, col) = serverStatus(sv.ping, sv.q.takeIf { gaming })
    Row(verticalAlignment = Alignment.CenterVertically) {
        T(sv.kind, size = 10.5.sp, color = K.Sub, weight = FontWeight.SemiBold, maxLines = 1, ltr = true)
        Box(Modifier.padding(horizontal = 5.dp).size(5.dp).clip(CircleShape).background(col))
        T(txt, size = 10.5.sp, color = col, weight = FontWeight.SemiBold, maxLines = 1, fit = true, modifier = Modifier.weight(1f, fill = false))
    }
}

private fun serverStatus(ping: Long?, q: Modes.GameQ?): Pair<String, Color> = when {
    ping != null && ping < 0 -> tr("بدون جواب") to K.Sub
    q != null -> {
        val lv = Modes.stability(q)
        val name = when (lv) { 0 -> tr("پایدار"); 1 -> tr("متوسط"); else -> tr("ضعیف") }
        // درصد افت فقط وقتی سنجش به‌اندازه‌ی کافی بسته داشت
        (if (q.n >= Modes.LOSS_MIN_SAMPLES) name + " · " + trf("افت %d%%", q.loss) else name) to when (lv) { 0 -> K.Good; 1 -> K.Warn; else -> K.Red }
    }
    ping != null -> tr("آماده اتصال") to K.Gold
    else -> tr("در حال سنجش…") to K.Sub
}

/** ردیف انتخاب خودکار («بهترین سرور برای بازی»، «اتصال خودکار»): بهترین سرور موقع اتصال پیدا می‌شود */
@Composable
private fun FastestRow(selected: Boolean, best: Long?, enabled: Boolean, title: String, sub: String, onClick: () -> Unit) {
    val color = K.Gold
    Row(
        Modifier.fillMaxWidth().padding(bottom = D.S2).height(CARD_H)
            .softGlass(RoundedCornerShape(D.RM), selected = selected, tint = color)
            .alpha(if (enabled) 1f else .5f)
            .semantics { this.selected = selected }
            .then(if (enabled) Modifier.pressable(onClick = onClick) else Modifier)
            .padding(horizontal = D.S3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Box(Modifier.size(30.dp).softGlass(CircleShape, selected = true, tint = color), contentAlignment = Alignment.Center) { MiniIcon("bolt", color, 14.dp) }
            if (selected) Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp)) { CheckMark(true, 14.dp, color) }
        }
        Spacer(Modifier.width(D.S3))
        Column(Modifier.weight(1f)) {
            T(title, size = 13.sp, color = K.Text, weight = FontWeight.Black, maxLines = 1, fit = true)
            Spacer(Modifier.height(2.dp))
            T(sub, size = 10.5.sp, color = K.Sub, weight = FontWeight.Normal, maxLines = 1, fit = true)
        }
        if (best != null) { Spacer(Modifier.width(D.S2)); PingColumn(best) }
    }
}

/** فیلتر انتخاب‌شده در این پروتکل سروری ندارد: آیکون، یک جمله و دکمه‌ی «نمایش همه سرورها» وسط جای خالی فهرست */
@Composable
private fun ColumnScope.EmptyList(title: String, onAll: (() -> Unit)?) {
    Column(
        Modifier.weight(1f).fillMaxWidth().padding(horizontal = D.S4, vertical = D.S4),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(60.dp).softGlass(CircleShape), contentAlignment = Alignment.Center) { Canvas(Modifier.size(28.dp)) { noServerGlyph(K.Sub) } }
        Spacer(Modifier.height(D.S3))
        androidx.compose.material3.Text(
            tr(title), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            style = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, lineHeight = 22.sp, color = K.Text),
        )
        if (onAll != null) {
            Spacer(Modifier.height(D.S4))
            SmallLine("نمایش همه سرورها", onClick = onAll)
        }
    }
}

/** دو سرور روی هم با خط مورب: سروری نیست */
private fun DrawScope.noServerGlyph(c: Color) {
    iconPath("M5.5 4.5h13a1.8 1.8 0 0 1 1.8 1.8v2.9a1.8 1.8 0 0 1-1.8 1.8h-13a1.8 1.8 0 0 1-1.8-1.8V6.3a1.8 1.8 0 0 1 1.8-1.8zM5.5 13h13a1.8 1.8 0 0 1 1.8 1.8v2.9a1.8 1.8 0 0 1-1.8 1.8h-13a1.8 1.8 0 0 1-1.8-1.8v-2.9A1.8 1.8 0 0 1 5.5 13z", c, 1.6f)
    iconPath("M7.4 7.8h.1M7.4 16.3h.1", c, 2.2f)
    iconPath("M3 21.4 21 2.6", lerp(c, K.Warn, .6f), 1.8f)
}

/** نمای فهرست پنل‌های گیمینگ و ضد فیلتر: نوار پروتکل‌ها و زیرش فهرست همان پروتکل ([ServerList]) */
@Composable
private fun ColumnScope.SheetList(
    families: List<GameFamilyUi>, fam: String, onFam: (String) -> Unit,
    side: String, onSide: (String) -> Unit, current: String?, auto: Boolean, busy: Boolean, gaming: Boolean,
    listTarget: String, fastest: @Composable (GameFamilyUi) -> Unit, onPick: (String, String) -> Unit,
) {
    ProtoBar(families, fam, Modifier.guideTarget(if (gaming) "game_fams" else "filter_list"), onFam)
    Spacer(Modifier.height(D.S2))
    val f = families.firstOrNull { it.key == fam }
    key(fam) {
        ServerList(
            f?.servers.orEmpty(), side, onSide, current.takeUnless { auto }, busy, gaming, Modifier.guideTarget(listTarget),
            head = { f?.let { fastest(it) } }, onPick = onPick,
        )
    }
}

/**
 * فیلتر «همه / مستقیم / تانل» و کارت سرورها، مشترک در هر سه پنل. اگر فیلتر چیزی نداشت، ردیف انتخاب خودکار ([head]) هم نیست و فقط
 * [EmptyList] دیده می‌شود.
 * ترتیب کارت‌ها با باز شدن پنل (یا عوض شدن پروتکل) یک بار ثابت می‌شود: پینگ‌هایی که بعد می‌رسند فقط عددها را عوض
 * می‌کنند، نه جای کارت‌ها (وگرنه کارت زیر انگشت کاربر جابه‌جا می‌شد).
 */
@Composable
fun ColumnScope.ServerList(
    all: List<SheetServer>, side: String, onSide: (String) -> Unit, current: String?, busy: Boolean, gaming: Boolean,
    modifier: Modifier = Modifier, head: @Composable () -> Unit = {}, onPick: (String, String) -> Unit,
) {
    SideSwitch(side, mapOf("all" to all.size, "direct" to all.count { sideOf(it) == "direct" }, "tunnel" to all.count { sideOf(it) == "tunnel" }), onSide)
    Spacer(Modifier.height(D.S2))
    val shown = filterSide(all, side)
    if (shown.isEmpty()) {
        when {
            all.isEmpty() -> EmptyList("این پروتکل در اشتراک شما نیست.", null)
            else -> EmptyList(if (side == "tunnel") "این پروتکل کانفیگ تانل ندارد." else "این پروتکل کانفیگ مستقیم ندارد.") { onSide("all") }
        }
        return
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).then(modifier)) {
        head()
        val names = remember(all) { numberedNames(all) }
        // هر سرور (کشور) با هم: اول مستقیمش، زیرش تانلش (نبود = فقط همان یکی)؛ سرورها به ترتیب بهترین پینگ، که با باز شدن پنل یک بار ثابت می‌شود
        val order = remember { mutableListOf<String>() }
        all.groupBy { serverKey(it) }.entries.sortedBy { e -> e.value.mapNotNull { it.ping }.filter { it > 0 }.minOrNull() ?: 99_999L }
            .forEach { if (it.key !in order) order.add(it.key) }
        shown.sortedWith(compareBy({ order.indexOf(serverKey(it)) }, { if (sideOf(it) == "direct") 0 else 1 }, { it.ping?.takeIf { v -> v > 0 } ?: 99_999L })).forEach { sv ->
            key(sv.node + "|" + sv.proto + "|" + sv.name) {
                ServerCard(sv, names[sv.node + "|" + sv.proto] ?: sv.name, current == sv.node + "|" + sv.proto, !busy, gaming) { onPick(sv.node, sv.proto) }
            }
        }
        Spacer(Modifier.height(D.S2))
    }
}

/**
 * بلندی پنلی که بلندترین فهرستش [rows] سرور دارد: از روی همه‌ی پروتکل‌ها، نه فقط آن که باز است، تا عوض کردن پروتکل یا فیلتر پنل را
 * کوتاه و بلند نکند. [bars]: نوار پروتکل‌ها و ردیف انتخاب خودکار هم دارد.
 */
fun listHeight(rows: Int, bars: Boolean): Dp =
    SHEET_HEAD + D.SideH + D.S2 * 2 + (CARD_H + D.S2) * rows + if (bars) D.PillH + D.S2 + CARD_H + D.S2 else 0.dp

/** خانواده‌ای که پنل با آن باز می‌شود: همان انتخاب کاربر، یا اگر سروری ندارد اولین خانواده‌ی سروردار */
private fun firstFamily(families: List<GameFamilyUi>, init: String): String {
    val ready = families.filter { it.servers.isNotEmpty() }
    return (ready.firstOrNull { it.key == init } ?: ready.firstOrNull())?.key ?: init
}

/**
 * پنل گیمینگ: نوار پروتکل‌ها (Amnezia، WireGuard؛ فقط آن‌هایی که در اشتراک هست)، فیلتر
 * «همه / مستقیم / تانل» و کارت هر کانفیگ؛ لمس کارت = انتخاب همان (اتصال زنده به آن منتقل می‌شود). چرخ‌دنده: انتخاب بازی‌ها (در
 * گیمینگ فقط همین‌ها اینترنت دارند؛ فایروال همیشه روشن است) و MTU.
 */
@Composable
fun GameSheet(
    shown: MutableTransitionState<Boolean>,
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
    pinging: Boolean = false,
    onRefresh: (family: String) -> Unit = {},
    startInSettings: Boolean = false,
    mtu: MtuStore = MtuStore(),
) {
    var fam by remember { mutableStateOf(firstFamily(families, initFamily)) }
    // the shown family lost its servers while the sheet is open (a refresh): the first one that still has servers
    LaunchedEffect(families, fam) {
        fam = firstFamily(families, fam)
    }
    var side by remember { mutableStateOf("all") }
    var settings by remember { mutableStateOf(startInSettings) }
    LaunchedEffect(fam) { onFamilyShown(fam) }
    ModeSheet(
        shown, KMode.GAME, "گیمینگ", listHeight(families.maxOfOrNull { it.servers.size } ?: 0, bars = true), onClose,
        inSettings = settings, onSettings = { settings = true }, onBack = { settings = false }, pinging = pinging, onRefresh = { onRefresh(fam) },
    ) {
        Crossfade(settings, animationSpec = tween(220), label = "gset", modifier = Modifier.weight(1f)) { inSet ->
            Column(Modifier.fillMaxSize()) {
                if (inSet) GameSettings(gameCount, onPickGames, families, mtu)
                else SheetList(
                    families, fam, { fam = it }, side, { side = it }, current, currentAuto, busy, gaming = true, listTarget = "game_list",
                    fastest = { f ->
                        FastestRow(
                            currentAuto && Modes.familyOf(current?.substringAfter("|") ?: "") == f.key, bestPing(f.servers, side), !busy,
                            "بهترین سرور برای بازی", "انتخاب خودکار پایدارترین سرور",
                        ) { onFastest(f.key) }
                    },
                    onPick = onPick,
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
    shown: MutableTransitionState<Boolean>,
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
    pinging: Boolean = false,
    onRefresh: (family: String) -> Unit = {},
    startInSettings: Boolean = false,
    mtu: MtuStore = MtuStore(),
) {
    LaunchedEffect(Unit) { onShown() }
    var fam by remember { mutableStateOf(firstFamily(families, initFamily)) }
    // the shown family lost its servers while the sheet is open (a refresh): the first one that still has servers
    LaunchedEffect(families, fam) {
        fam = firstFamily(families, fam)
    }
    var side by remember { mutableStateOf("all") }
    var settings by remember { mutableStateOf(startInSettings) }
    // اتصال خودکار فقط بین پروتکل‌های تیک‌خورده (Xray، و Amnezia / Hysteria2 با هم)
    val pool = families.filter { if (it.key == "xray") useX else useAwg }.flatMap { it.servers }
    ModeSheet(
        shown, KMode.FILTER, "ضد فیلتر", listHeight(families.maxOfOrNull { it.servers.size } ?: 0, bars = true), onClose,
        inSettings = settings, onSettings = { settings = true }, onBack = { settings = false }, pinging = pinging, onRefresh = { onRefresh(fam) },
    ) {
        Crossfade(settings, animationSpec = tween(220), label = "fset", modifier = Modifier.weight(1f)) { inSet ->
            Column(Modifier.fillMaxSize()) {
                if (inSet) FilterSettings(useX, useAwg, onTicks, families, mtu)
                else SheetList(
                    families, fam, { fam = it }, side, { side = it }, current, auto, busy, gaming = false, listTarget = "filter_cards",
                    fastest = {
                        FastestRow(
                            auto, bestPing(pool, side), !busy && pool.isNotEmpty(),
                            "اتصال خودکار ضد فیلتر", "انتخاب خودکار بهترین راه", onClick = onAuto,
                        )
                    },
                    onPick = onPick,
                )
            }
        }
    }
}
