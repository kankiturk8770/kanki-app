package cafe.kankipro.vpn

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// اتصال سه پنل سرور (گیمینگ، ضد فیلتر، فهرست سریع کارت «سرور انتخابی») به وضعیت برنامه؛ ظاهرشان در SheetsUi و SheetKit

/** یک کانفیگ به شکل ردیف پنل‌ها: پرچم و اسم از روی مکان واقعی خروجی‌اش، نوع، پینگ، راه و پایداری */
fun AppState.serverRow(id: String, p: String): SheetServer =
    SheetServer(id, p, flagEmoji(isoOfNode(id)) ?: "🌐", placeName(id), rowKind(id, p), protoPing(id, p), cfgSide(id, p), gameQ["$id/$p"], if (p == "xray") xrayGroup(id) else "")

/** نوع یک ردیف: برای Xray همان که پنل نوشته («VLESS XHTTP»، «Trojan · CDN») اگر واقعاً نوع لینک است، وگرنه پروتکل خود لینک */
private fun AppState.rowKind(id: String, p: String): String {
    if (p != "xray") return protoLabel(p)
    val url = account?.configs?.firstOrNull { it.node == id && it.protocol == "xray" }?.url ?: return protoLabel(p)
    val name = XrayCfg.protoName(url.removePrefix("xray:"))
    return xrayKind(id, p)?.takeIf { name in it } ?: name
}

/** ردیف‌های یک یا چند پروتکل، بهترین پینگ اول */
private fun AppState.serverRows(protos: List<String>): List<SheetServer> =
    account?.configs.orEmpty().map { it.node to it.protocol }.distinct().filter { (n, p) -> p in protos && hasCfg(n, p) }
        .map { (n, p) -> serverRow(n, p) }.sortedBy { it.ping?.takeIf { v -> v > 0 } ?: 99_999L }

private fun AppState.mtuStore() = MtuStore(
    get = { mtuFor(it) }, set = { p, v -> setMtu(p, v) },
    panel = { p -> account?.configs.orEmpty().filter { it.protocol == p }.mapNotNull { infos["${it.node}/$p"]?.mtu?.toIntOrNull() }.maxOrNull() },
)

/** پنل‌های گیمینگ و ضد فیلتر. بسته‌اند: هیچ چیز ساخته نمی‌شود (وگرنه با هر نتیجه‌ی پینگ کل صفحه‌ی خانه دوباره حساب می‌شد) */
@Composable
fun ModeSheets(state: AppState) {
    Lingering(state.gameSheet) { shown ->
        if (state.account == null) return@Lingering
        DisposableEffect(Unit) { onDispose { state.sheetSettings = false } }
        // پینگ همه‌ی کانفیگ‌ها با باز شدن پنل
        LaunchedEffect(Unit) { state.startPingAll() }
        // only the protocols this subscription really has
        val families = Modes.GAME_FAMILIES.map { (key, protos) -> GameFamilyUi(key, state.familyTitle(key), state.serverRows(protos)) }.filter { it.servers.isNotEmpty() }
        GameSheet(
            shown,
            families = families,
            initFamily = Modes.familyOf(state.gameProto) ?: "amnezia",
            current = state.gameNode?.let { it + "|" + state.gameProto } ?: ("|" + state.gameProto),
            currentAuto = state.gameAuto,
            busy = state.busy,
            gameCount = state.gameApps.size,
            onPickGames = { state.seedGameApps(); state.gameAppsOpen = true },
            // پینگ همه با باز شدن پنل یک بار (با محدودیت همزمانی) گرفته می‌شود؛ اینجا دوباره پینگ نمی‌شود
            onFamilyShown = { state.measureFamily(it) },
            onPick = { n, p ->
                state.gameSheet = false
                state.setGame(false, p, n)
                state.pickChanged()
            },
            onFastest = { f ->
                state.gameSheet = false
                state.setGame(true, Modes.familyProtos(f).firstOrNull() ?: return@GameSheet, null)
                state.pickChanged()
            },
            onClose = { state.gameSheet = false },
            pinging = state.pingingAll,
            onRefresh = { f -> state.startPingAll(force = true); state.measureFamily(f, force = true) },
            startInSettings = state.sheetSettings,
            mtu = state.mtuStore(),
        )
    }
    Lingering(state.filterSheet) { shown ->
        if (state.account == null) return@Lingering
        DisposableEffect(Unit) { onDispose { state.sheetSettings = false } }
        // هر لینک Xray درست همان‌جایی که پنل گفته: تانل در خانه‌ی تانل، مستقیم در خانه‌ی مستقیم (state.cfgSide). برنامه هیچ کپی
        // تانلی خودش نمی‌سازد
        val families = listOf(
            GameFamilyUi("xray", "Xray", state.serverRows(listOf("xray"))),
            GameFamilyUi("amnezia", "Amnezia", state.serverRows(listOf("amneziawg-direct", "amneziawg"))),
            GameFamilyUi("hysteria2", "Hysteria2", state.serverRows(listOf("hysteria2"))),
        ).filter { it.servers.isNotEmpty() }
        FilterSheet(
            shown,
            families = families,
            initFamily = when {
                state.filterProto.startsWith("amneziawg") -> "amnezia"
                state.filterProto == "hysteria2" -> "hysteria2"
                else -> "xray"
            },
            useX = state.filterUseX,
            useAwg = !state.filterXray,
            auto = state.filterAuto,
            current = when {
                state.filterProto.startsWith("xray-") -> state.filterProto + "|xray"
                state.filterNode != null -> state.filterNode + "|" + state.filterProto.ifBlank { if (state.hasCfg(state.filterNode, "amneziawg-direct")) "amneziawg-direct" else "amneziawg" }
                else -> null
            },
            busy = state.busy,
            onTicks = { x, w -> state.changeFilterTicks(x, w) },
            onShown = { state.startPingAll() },
            onAuto = {
                state.filterSheet = false
                state.setFilter(true, "", null)
                state.pickChanged()
            },
            onPick = { n, p ->
                state.filterSheet = false
                if (p == "xray") state.setFilter(false, n, null) else state.setFilter(false, p, n)
                state.pickChanged()
            },
            onClose = { state.filterSheet = false },
            pinging = state.pingingAll,
            onRefresh = { state.startPingAll(force = true) },
            startInSettings = state.sheetSettings,
            mtu = state.mtuStore(),
        )
    }
}

/**
 * کارت «سرور انتخابی» ← سرورهای همان پروتکل، با همان سربرگ، فیلتر و کارت‌های دو پنل دیگر. لمس یکی = همان پروتکل روی آن سرور؛
 * چرخ‌دنده تنظیمات پنل همین حالت را باز می‌کند.
 */
@Composable
fun ServerPickerSheet(state: AppState) = Lingering(state.pickerOpen) { shown ->
    if (state.account == null) return@Lingering
    val proto = state.pickerProto.ifEmpty { state.proto }
    val rows = state.pickerRows(proto).map { (n, p) -> state.serverRow(n, p) }
    val now by remember(state) { derivedStateOf { state.shownPick() } }
    val gaming = state.mode == KMode.GAME
    val c = familyColor(state.protoFamily(proto))
    var side by remember { mutableStateOf("all") }
    LaunchedEffect(Unit) { state.startPingAll() }
    GlassSheet(
        shown, c, trf("سرورهای %s", protoLabel(proto)), listHeight(rows.size, bars = false), onClose = { state.pickerOpen = false },
        icon = { MiniIcon("dns", c, 16.dp) },
        actions = {
            RefreshPings(state.pingingAll) { state.startPingAll(force = true) }
            SettingsButton {
                state.pickerOpen = false
                state.sheetSettings = true
                if (gaming) state.gameSheet = true else state.filterSheet = true
            }
        },
    ) {
        ServerList(rows, c, side, { side = it }, now.first?.let { it + "|" + now.second }, state.busy, gaming) { n, p -> state.pickServer(n, p) }
        Spacer(Modifier.height(4.dp))
    }
}
