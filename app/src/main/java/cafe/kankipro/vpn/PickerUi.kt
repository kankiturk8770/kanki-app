package cafe.kankipro.vpn

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// اتصال سه پنل سرور (گیمینگ، ضد فیلتر، فهرست سریع کارت سرور خانه) به وضعیت برنامه؛ ظاهرشان در SheetsUi و SheetKit

/** کانفیگ‌های یک خانواده‌ی پروتکل به شکل ردیف پنل‌ها: پرچم، کشور، شهر و شماره، نوع، پینگ، راه، پایداری و کار تونل با آن */
private fun AppState.serverRows(configs: List<Pair<String, String>>): List<SheetServer> {
    val numbers = configNumbers(configs.firstOrNull()?.second ?: return emptyList())
    val link = when (vstate) {
        VState.ON -> ServerLink.CONNECTED
        VState.CONNECTING -> ServerLink.CONNECTING.takeUnless { choosing } // تا انتخاب نشده، سرور قبلی «در حال اتصال» نیست
        else -> null
    }
    return configs.map { (n, p) ->
        SheetServer(n, p, flagEmoji(isoOfNode(n)) ?: NO_FLAG, placeName(n), xrayKind(n, p) ?: protoLabel(p), protoPing(n, p), cfgSide(n, p), gameQ["$n/$p"], placeCity(n), numbers[n to p] ?: 0, link.takeIf { n == node && p == proto })
    }
}

/** کانفیگ‌هایی از [protos] (یک خانواده) که در این اشتراک هستند */
private fun AppState.configsOf(vararg protos: String): List<Pair<String, String>> =
    account?.configs.orEmpty().map { it.node to it.protocol }.distinct().filter { (n, p) -> p in protos && hasCfg(n, p) }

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
        val families = Modes.GAME_FAMILIES.map { (key, protos) -> GameFamilyUi(key, state.familyTitle(key), state.serverRows(state.configsOf(*protos.toTypedArray()))) }.filter { it.servers.isNotEmpty() }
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
            GameFamilyUi("xray", "Xray", state.serverRows(state.configsOf("xray"))),
            GameFamilyUi("amnezia", "Amnezia", state.serverRows(state.configsOf("amneziawg-direct", "amneziawg"))),
            GameFamilyUi("hysteria2", "Hysteria2", state.serverRows(state.configsOf("hysteria2"))),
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
 * کارت سرور خانه ← سرورهای همان پروتکل، با همان سربرگ، فیلتر و کارت‌های دو پنل دیگر. لمس یکی = همان پروتکل روی آن سرور؛
 * چرخ‌دنده تنظیمات پنل همین حالت را باز می‌کند.
 */
@Composable
fun ServerPickerSheet(state: AppState) = Lingering(state.pickerOpen) { shown ->
    if (state.account == null) return@Lingering
    val proto = state.pickerProto.ifEmpty { state.proto }
    val rows = state.serverRows(state.pickerRows(proto))
    val now by remember(state) { derivedStateOf { state.shownPick() } }
    val gaming = state.mode == KMode.GAME
    var side by remember { mutableStateOf("all") }
    LaunchedEffect(Unit) { state.startPingAll() }
    GlassSheet(
        shown, K.Gold, { trf("سرورهای %s", protoLabel(proto)) }, listHeight(rows.size, bars = false), onClose = { state.pickerOpen = false },
        icon = { MiniIcon("dns", K.Gold, 16.dp) },
        actions = {
            RefreshPings(state.pingingAll) { state.startPingAll(force = true) }
            SettingsButton {
                state.pickerOpen = false
                state.sheetSettings = true
                if (gaming) state.gameSheet = true else state.filterSheet = true
            }
        },
    ) {
        ServerList(rows, side, { side = it }, now.first?.let { it + "|" + now.second }, state.busy, gaming) { n, p -> state.pickServer(n, p) }
        Spacer(Modifier.height(4.dp))
    }
}
