package cafe.kankipro.vpn

import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// بخشی از AppState (وضعیت در AppState.kt): نام، مکان و راه (تانل یا مستقیم) هر سرور

// پنل ۳.۹.۴ به بعد (وقتی ادمین تیک «این سرور تانل دارد» را بزند) برای هر سرور کانفیگ دوم از راه تانل ایران هم می‌دهد:
// وایرگارد، امنزیا و هیستریا.
// همه به شکل یک سرور جدا با شناسه‌ی «<شناسه‌ی سرور>@tunnel». کشور و شهرش همان سرور اصلی است؛ فقط برچسبش فرق دارد.
/** شناسه‌ی سرور اصلیِ کانفیگ تانل ([nodeParent])؛ برای بقیه همان شناسه */
fun AppState.parentOf(id: String) = nodeParent(id)

fun AppState.isTunnelTwin(id: String?) = id?.endsWith(TUNNEL_TWIN) == true

private fun AppState.hasTwin(id: String) = account?.configs?.any { it.node == id + TUNNEL_TWIN } == true

/**
 * برچسب کانفیگ‌های یک سرور: کانفیگ تانل «تانل» (یا اسمی که ادمین در پنل برایش گذاشته)، کانفیگ اصلیِ
 * سروری که تانل هم دارد «مستقیم»؛ null اگر آن سرور فقط یکی دارد.
 */
fun AppState.tunnelTag(id: String): String? = when {
    isTunnelTwin(id) -> {
        // اسم‌هایی که خود پنل داده (placeName کشور است و برای هر دو یکی است)
        fun panelName(x: String) = account?.configs?.firstOrNull { it.node == x }?.nodeName?.trim().orEmpty()
        val n = panelName(id)
        val p = panelName(parentOf(id))
        // اسم فنی تانل (مثل Game-FEC یا KCP) به کاربر نشان داده نمی‌شود
        n.takeIf { it.isNotBlank() && it != id && it != p && it != "$p (تانل)" && !TECH_NAME.containsMatchIn(it) } ?: tr("تانل")
    }
    hasTwin(id) -> tr("مستقیم")
    else -> null
}

/**
 * برچسب یک کانفیگ: امنزیای سروری که تانل جدا ندارد از روی Endpoint خودش «تانل» یا «مستقیم» است؛ کانفیگ اصلی
 * پروتکل‌های دیگر که پنل گفته به آدرس ایران می‌رود «تانل»؛ بقیه برچسب tunnelTag را می‌گیرند.
 */
fun AppState.cfgTag(id: String, p: String): String? = when {
    p == "amneziawg-direct" -> tr("مستقیم")
    p == "amneziawg" && !isTunnelTwin(id) -> tr("تانل")
    isTunnelTwin(id) -> tunnelTag(id)
    // پنل ۳.۹.۵ به بعد می‌گوید کانفیگ اصلی هر پروتکل به آدرس ایران می‌رود یا به خود سرور
    account?.viaProto?.get(id)?.get(p) == "tunnel" -> tr("تانل")
    // WireGuard مستقیم پنل ۳.۵۷ (با بسته‌های Jc قبل از دست دادن؛ فقط اپ کانکی)
    p == "wireguard" && account?.viaProto?.get(id)?.get(p) == "direct" -> tr("مستقیم")
    else -> tunnelTag(id)
}

/**
 * نوع یک لینک Xray («XHTTP · Reality»، «Trojan · CDN»)؛ null برای پروتکل‌های دیگر. از خود لینک و راهش می‌آید ([XrayCfg.kindLabel])؛ اسم
 * پنل پیش از ۴.۵ فقط وقتی به کار می‌آید که همان را کامل‌تر بگوید.
 */
fun AppState.xrayKind(id: String, p: String): String? {
    val x = (if (p == "xray") account?.xrayById?.get(id) else null) ?: return null
    val said = xrayKindOf(x.name)
    // پنل قدیمی راه را نمی‌گفت (via خالی)، فقط در اسم می‌نوشت
    val label = XrayCfg.kindLabel(x.link, x.via.ifBlank { if (said?.endsWith("CDN") == true) "cdn" else "" })
    fun words(t: String) = t.split(' ', '·').filter { it.isNotEmpty() }.toSet()
    return said?.takeIf { words(it).size > words(label).size && words(it).containsAll(words(label)) } ?: label
}

/**
 * «🇩🇪 Germany · Trojan» ← «Trojan»، «🇩🇪 Germany · Trojan · CDN» ← «Trojan · CDN»؛ null اگر اسم چنین چیزی نمی‌گوید: پنل ۴.۵ به بعد فقط
 * شماره و یادداشت می‌نویسد («🇸🇪 Sweden · 2 (CDN)»)
 */
fun xrayKindOf(name: String): String? {
    if (PANEL_NUMBER.containsMatchIn(name)) return null
    val parts = name.split(NAME_PARTS).map { it.trim().removeSuffix("(تانل)").trim() }
    val kind = if (parts.last() == "CDN" && parts.size > 2) parts.takeLast(2) else parts.takeLast(1)
    if (kind.any { CONFIG_NUMBER.matches(it) }) return null
    return kind.joinToString(" · ").takeIf { it.isNotEmpty() && it.length <= 24 && it.none { c -> c in '\u0600'..'\u06FF' } }
}

/** «Germany · VLESS» و «Germany · VLESS - Reality»: جداکننده‌ی اسم هر کدام که باشد، در برنامه فقط «·» نشان داده می‌شود */
private val NAME_PARTS = Regex("·|\\s[-–—]\\s")

/**
 * راه یک کانفیگ: «tunnel» (از آدرس ایران) یا «direct» (مستقیم به خود سرور). کانفیگ دوم هر سرور
 * (@tunnel) و AmneziaWG تانل همیشه تانل‌اند؛ بقیه را پنل ۳.۹.۵ با via_proto می‌گوید. پنل قدیمی: وایرگارد تانل
 * (مستقیم در ایران وصل نمی‌شود)، بقیه مستقیم.
 */
fun AppState.cfgSide(id: String, p: String): String = when {
    isTunnelTwin(id) -> "tunnel"
    p == "amneziawg-direct" -> "direct"
    p == "amneziawg" -> "tunnel"
    p == "xray" -> account?.xrayById?.get(id)?.let { xraySide(it) } ?: "direct"
    else -> account?.viaProto?.get(id)?.get(p) ?: if (p == "wireguard") "tunnel" else "direct"
}

/**
 * راه یک لینک Xray: همان چیزی که پنل گفته (via؛ «cdn» هم از تانل ایران رد نمی‌شود، پس خانه‌ی مستقیم). پنل قدیمی: کپی تانل اسمش
 * «🇮🇷→…» (۳.۳۹) یا «… (تانل)» (قدیمی‌تر) است
 */
fun xraySide(x: XrayLink): String = when (x.via) {
    "tunnel" -> "tunnel"
    "direct", "cdn" -> "direct"
    else -> if (xrayTunnelName(x.name)) "tunnel" else "direct"
}

/**
 * شناسه‌ی هر لینک Xray از متن خودش است؛ وقتی مدیر اینباند را عوض می‌کند (پورت، دامنه، اسم) همان اینباند لینک و شناسه‌ی تازه می‌گیرد.
 * شناسه‌ی تازه‌ی همان انتخاب: همان group و همان راه (پنل بی group: همان اسم)، اول هم‌اسم؛ null اگر دیگر نیست.
 */
fun movedXray(old: Map<String, XrayLink>, now: Map<String, XrayLink>, id: String): String? {
    if (id in now) return id
    val was = old[id] ?: return null
    val same = now.filterValues { x -> x.via == was.via && if (was.group.isBlank()) x.name == was.name else x.group == was.group }
    return (same.entries.firstOrNull { it.value.name == was.name } ?: same.entries.firstOrNull())?.key
}

/** نشانه‌ی کوتاه یک لینک Xray برای کارت خانه («Reality»، «CDN»، «gRPC»)؛ null برای پروتکل‌های دیگر، که اسم خودشان همه‌چیز را می‌گوید */
fun AppState.xrayRoute(id: String, p: String): String? = xrayKind(id, p)?.let { XrayCfg.routeLabel(it) }

/** حالت خودکار وسط اتصال است ولی هنوز سروری انتخاب نکرده */
val AppState.searching: Boolean get() = vstate == VState.CONNECTING && choosing && (if (mode == KMode.GAME) gameAuto else filterAuto)

/**
 * سرور و پروتکلی که صفحه‌ی اول نشان می‌دهد. وصل یا در حال اتصال: همان اتصال. قطع، یا تا وقتی حالت خودکار هنوز اولین کانفیگ را انتخاب نکرده
 * (وگرنه سنجاق نقشه یک لحظه روی سرور قبلی می‌پرید و برمی‌گشت): انتخاب دستی همین حالت؛ در حالت خودکار آخرین
 * سروری که همین حالت روی همین اینترنت با آن وصل شد، بعد آخرین سرور اگر پروتکلش فقط مال همین حالت است (Amnezia در هر دو هست: آخرین
 * سرور گیمینگ سرور ضد فیلتر نیست)، وگرنه کم‌پینگ‌ترین کانفیگ همین حالت. سروری که همین تازگی جواب نداده ([isSilent]) هیچ‌وقت به‌جای سروری
 * که پینگ دارد گفته نمی‌شود: اتصال خودکار هم سراغ آن نمی‌رود.
 */
fun AppState.shownPick(): Pair<String?, String> {
    val last = node to proto
    if (vstate != VState.OFF && !(vstate == VState.CONNECTING && choosing)) return last
    if (mode == KMode.GAME && !gameAuto) return gameNode to gameProto
    if (mode == KMode.FILTER && !filterAuto) return if (filterProto.startsWith("xray-")) filterProto to "xray" else filterNode to filterProto.ifBlank { "amneziawg" }
    val pool = if (mode == KMode.GAME) gameConfigs(Modes.familyOf(gameProto) ?: "amnezia") else filterPool()
    lastGood(mode, pool)?.takeUnless { isSilent(it) }?.let { return it }
    val both = if (mode == KMode.GAME) FILTER_PROTOS else Modes.GAME_FAMILIES.flatMap { it.second }
    if (last in pool && proto !in both && !isSilent(node.orEmpty() to proto)) return last
    return pool.minByOrNull { (n, p) -> protoPing(n, p)?.takeIf { it > 0 } ?: Long.MAX_VALUE } ?: last
}

/** شهر خروجی سرور (کانفیگ تانل: شهر سرور اصلی) */
fun AppState.cityOf(id: String): String? = nodeCity[id] ?: nodeCity[parentOf(id)]

/**
 * بعد از اتصال: IP عمومی خروجی از داخل خود تونل (همان IP که سایت‌ها می‌بینند) = مکان واقعی مقصد.
 * برای دفعه‌های بعد هم ذخیره می‌شود (برای پنل‌های قدیمی که exit_cc نمی‌دهند). [look]: خود پرسش
 */
suspend fun AppState.locateExit(look: suspend () -> GeoHit? = { GeoLookup.lookupExit(ctx) }) {
    // نسخه‌ی ذخیره‌شده‌ی آخرین اتصال (activeKey ندارد) سرور هیچ انتخابی نیست: فقط پرچم خروجی، بی ثبت برای یک سرور
    val n = node?.takeIf { activeKey != null }
    val cut = newAttempt()
    exitIso = null
    kotlinx.coroutines.delay(800)
    val hit = withContext(Dispatchers.IO) { look() }
        ?: run { kotlinx.coroutines.delay(1500); withContext(Dispatchers.IO) { look() } } ?: return
    if (vstate != VState.ON || cut() || n != null && node != n) return
    exitIso = hit.iso
    if (n == null) return
    // IP ایران از داخل تونل یعنی خروجی هنوز درست نیست (مثلاً فقط تا سرور ایران رسیده)؛ ذخیره نمی‌شود
    if (hit.iso == "IR") return
    nodeGeo[n] = hit.geo
    nodeIso[n] = hit.iso
    if (hit.city.isNotBlank()) nodeCity[n] = hit.city
    prefs.edit { putString("ngeo_$n", "${hit.geo.lat},${hit.geo.lon}").putString("niso_$n", hit.iso).putString("ncity_$n", hit.city) }
}

/** کشور یک سرور برای نمایش: خروجی واقعی (پنل یا ذخیره از داخل تونل)، وگرنه از اسمی که ادمین گذاشته */
fun AppState.isoOfNode(id: String): String? =
    nodeIso[id] ?: nodeIso[parentOf(id)] ?: account?.configs?.firstOrNull { it.node == id }?.let { isoOfFlag(flagOf(it.nodeName)) }

/**
 * مکان کاربر و سرورها.
 * کاربر: از راه شبکه‌ی اصلی گوشی (بیرون از VPN)، پس حتی وقتی وصل است کشور واقعی خودش است.
 * سرورها (هیچ‌وقت از روی IP یا اسم دامنه‌ی Endpoint، چون برای تانل‌ها سرور ایران است):
 *   ۱) خروجی واقعی که پنل داده (exit_cc / exit_city / exit_lat,lon)
 *   ۲) خروجی‌ای که قبلاً بعد از اتصال از داخل همان تونل گرفته و ذخیره شده
 *   ۳) فقط کشور از روی اسمی که ادمین برای سرور گذاشته (مثلاً GERMANY)
 */
suspend fun AppState.locate() {
    // اول سرورها (بدون شبکه)، تا همه‌ی سنجاق‌ها همان لحظه روی نقشه بیایند
    locateNodes()
    withContext(Dispatchers.IO) { GeoLookup.lookupSelf(ctx) }?.let { hit ->
        userGeo = hit.geo
        userIso = hit.iso
        prefs.edit { putString("ugeo", "${hit.geo.lat},${hit.geo.lon}").putString("uiso", hit.iso) }
    }
}

internal fun AppState.locateNodes() {
    val a = account ?: return
    // سرورهایی که هنوز کشورشان معلوم نشد (مثلاً یک اینباند Xray که پنل خروجی‌اش را نداده)؛ در پاس دوم
    // از روی IP خروجی به سرور هم‌خانه‌شان وصل می‌شوند تا جدا و بی‌کشور نمانند («قاطی پاتی» سرورهای Xray)
    val unresolved = mutableListOf<String>()
    for ((nodeId, links) in a.configs.groupBy { it.node }) {
        val ex = a.exits[nodeId]
        // خروجی ایران (از نسخه‌های قبل) معتبر نیست: یعنی فقط تا سرور ایران رسیده بوده
        val savedIso = prefs.getString("niso_$nodeId", null)?.takeIf { it != "IR" }
        val savedGeo = prefs.getString("ngeo_$nodeId", null)?.split(",")?.let { p ->
            runCatching { Geo(p[0].toDouble(), p[1].toDouble()) }.getOrNull()
        }
        val iso = ex?.iso ?: savedIso ?: isoOfFlag(flagOf(links.first().nodeName))
        if (iso == null) { nodeIso.remove(nodeId); nodeGeo.remove(nodeId); unresolved.add(nodeId); continue }
        nodeIso[nodeId] = iso
        val geo = ex?.geo ?: savedGeo?.takeIf { savedIso == iso } ?: geoOfIso(iso)
        if (geo != null) nodeGeo[nodeId] = geo else nodeGeo.remove(nodeId)
        val city = ex?.city?.takeIf { it.isNotBlank() } ?: prefs.getString("ncity_$nodeId", null)?.takeIf { savedIso == iso && it.isNotBlank() }
        if (city != null) nodeCity[nodeId] = city else nodeCity.remove(nodeId)
    }
    // پاس دوم: سرور بی‌کشور که IP خروجی‌اش با یک سرور شناخته‌شده یکی است، همان کشور/شهر/مکان را می‌گیرد
    // (اینباند Xray روی همان سروری که WireGuard دارد ← زیر همان کشور، نه یک کارت جدا)
    for (nodeId in unresolved) {
        val ip = a.exits[nodeId]?.ip?.takeIf { it.isNotBlank() } ?: continue
        val sibling = a.exits.entries.firstOrNull { it.key != nodeId && it.value.ip == ip && nodeIso.containsKey(it.key) }?.key ?: continue
        nodeIso[sibling]?.let { nodeIso[nodeId] = it }
        nodeGeo[sibling]?.let { nodeGeo[nodeId] = it } ?: nodeGeo.remove(nodeId)
        nodeCity[sibling]?.let { nodeCity[nodeId] = it } ?: nodeCity.remove(nodeId)
    }
}

/** شهر یک سرور برای نمایش، به زبان برنامه؛ null اگر معلوم نیست */
fun AppState.placeCity(id: String): String? = isoOfNode(id)?.let { exitCityName(it, cityOf(id)) }

/** «شماره (راه یا یادداشت)» در اسم‌های پنل ۴.۵ به بعد، و همان در آخر اسم («HEL1 · 5 (🇮🇷 Tunnel)»)؛ برنامه شماره‌ی خودش را می‌گذارد */
private val CONFIG_NUMBER = Regex("""\d+(\s*\(.*\))?""")
private val PANEL_NUMBER = Regex("""\s*·\s*$CONFIG_NUMBER\s*$""")

/**
 * کشوری که ترافیک یک سرور واقعاً از آن به اینترنت می‌رود، نه اسمی که ادمین در پنل گذاشته (مثل TeST). اگر کشورش معلوم نیست، همان اسم پنل
 * بی شماره.
 */
fun AppState.placeName(id: String): String =
    countryName(isoOfNode(id)) ?: latinDigits(account?.configs?.firstOrNull { it.node == id }?.nodeName?.replace(PANEL_NUMBER, "")?.trim()?.ifEmpty { null } ?: id)

/**
 * شماره‌ی هر کانفیگ در کشور خودش ([place])، از ۱ و بی جای خالی: اول مستقیم‌ها، بعد CDN، بعد تانل‌ها ([way])، هر کدام به ترتیب پنل. از پینگ
 * نمی‌آید، پس هر بار همان است و با آمدن و رفتن تانل، شماره‌ی مستقیم‌ها عوض نمی‌شود.
 */
internal fun <C> numberConfigs(all: List<C>, place: (C) -> String, way: (C) -> Int): Map<C, Int> = buildMap {
    for (same in all.groupBy(place).values) same.sortedBy(way).forEachIndexed { i, c -> put(c, i + 1) }
}

/** شماره‌ی همه‌ی کانفیگ‌های خانواده‌ی پروتکل [p] ([numberConfigs])؛ کلید: (شناسه‌ی سرور، پروتکل) */
fun AppState.configNumbers(p: String): Map<Pair<String, String>, Int> {
    val fam = protoFamily(p)
    val all = account?.configs.orEmpty().filter { protoFamily(it.protocol) == fam && hasCfg(it.node, it.protocol) }.map { it.node to it.protocol }.distinct()
    return numberConfigs(all, { placeName(it.first) }) { (n, x) ->
        when { cfgSide(n, x) == "tunnel" -> 2; account?.xrayById?.get(n)?.via == "cdn" -> 1; else -> 0 }
    }
}

/** اسم یک کانفیگ در همه‌ی برنامه (فهرست‌ها، کارت خانه، اعلان و پیام‌ها): «سوئد 2» */
fun AppState.configName(id: String, p: String): String = configTitle(placeName(id), configNumbers(p)[id to p] ?: 0)

/** کشور و شماره‌ی کانفیگ؛ بی شماره ([no] = ۰) فقط کشور */
internal fun configTitle(place: String, no: Int): String = if (no > 0) "$place $no" else place

/** خانواده‌ی یک پروتکل برای انتخاب سرور (AmneziaWG مستقیم و تانل یکی‌اند) */
fun AppState.protoFamily(p: String): String = when (p) {
    "amneziawg", "amneziawg-direct" -> "amnezia"
    else -> p
}
