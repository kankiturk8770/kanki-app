package cafe.kankipro.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// بخشی از AppState (وضعیت در AppState.kt): نام، مکان و راه (تانل یا مستقیم) هر سرور

internal fun AppState.nodeName(n: String) = placeName(n)

// پنل ۳.۹.۴ به بعد (وقتی ادمین تیک «این سرور تانل دارد» را بزند) برای هر سرور کانفیگ دوم از راه تانل ایران هم می‌دهد:
// وایرگارد، امنزیا و هیستریا.
// همه به شکل یک سرور جدا با شناسه‌ی «<شناسه‌ی سرور>@tunnel». کشور و شهرش همان سرور اصلی است؛ فقط برچسبش فرق دارد.
/** شناسه‌ی سرور اصلیِ کانفیگ تانل (برای بقیه همان شناسه) */
/** سرور یک کانفیگ: «n2@tunnel» و ورودی‌های دیگر تانل «n2~3@tunnel» (پنل ۳.۶۷) هر دو مال «n2»‌اند */
fun AppState.parentOf(id: String) = nodeParent(id)

fun AppState.isTunnelTwin(id: String?) = id?.endsWith(TUNNEL_TWIN) == true

private fun AppState.hasTwin(id: String) = account?.configs?.any { it.node == id + TUNNEL_TWIN } == true

/**
 * برچسب کانفیگ‌های یک سرور: کانفیگ تانل «تانل» (یا اسمی که ادمین در پنل برایش گذاشته)، کانفیگ اصلیِ
 * سروری که تانل هم دارد «مستقیم»؛ null اگر آن سرور فقط یکی دارد.
 */
fun AppState.tunnelTag(id: String): String? = when {
    isTunnelTwin(id) -> {
        // اسم‌هایی که خود پنل داده (nodeName حالا «کشور · شهر» است و برای هر دو یکی است)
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

/** نوع یک لینک Xray («VLESS XHTTP»، «Trojan») از اسمی که پنل داده؛ null برای پروتکل‌های دیگر */
fun AppState.xrayKind(id: String, p: String): String? {
    if (p != "xray") return null
    val n = account?.xrayById?.get(id)?.name ?: return null
    return n.substringAfterLast('·').trim().removeSuffix("(تانل)").trim().takeIf { it.isNotEmpty() && it.length <= 24 && it.none { c -> c in '\u0600'..'\u06FF' } }
}

/**
 * راه یک کانفیگ: «tunnel» (از آدرس ایران) یا «direct» (مستقیم به خود سرور). کانفیگ دوم هر سرور
 * (@tunnel) و AmneziaWG تانل همیشه تانل‌اند؛ بقیه را پنل ۳.۹.۵ با via_proto می‌گوید. پنل قدیمی: وایرگارد تانل
 * (مستقیم در ایران وصل نمی‌شود)، بقیه مستقیم.
 */
fun AppState.cfgSide(id: String, p: String): String = when {
    isTunnelTwin(id) -> "tunnel"
    p == "amneziawg-direct" -> "direct"
    p == "amneziawg" -> "tunnel"
    // Xray: همان چیزی که پنل گفته (via)؛ پنل قدیمی: کپی تانل اسمش «🇮🇷→…» (۳.۳۹) یا «… (تانل)» (قدیمی‌تر) است
    p == "xray" -> account?.xrayById?.get(id)?.let { x ->
        x.via.ifBlank { if (xrayTunnelName(x.name)) "tunnel" else "direct" }
    } ?: "direct"
    else -> account?.viaProto?.get(id)?.get(p) ?: if (p == "wireguard") "tunnel" else "direct"
}

/**
 * ردیف یک لینک Xray: «group» پنل؛ اگر پنل نداد، اسم لینک بی نشانه‌ی تانل («🇮🇷→» اول یا «(تانل)» آخر)، پس کپی تانل و
 * مستقیم همان لینک یک ردیف می‌شوند.
 */
fun AppState.xrayGroup(id: String): String {
    val x = account?.xrayById?.get(id) ?: return id
    return x.group.ifBlank {
        x.name.trim().removeSuffix("(تانل)").trim()
            .let { n -> if (n.startsWith(IR_FLAG)) n.removePrefix(IR_FLAG).trimStart('→', ' ') else n }
            .ifBlank { id }
    }
}

/** شهر خروجی سرور (کانفیگ تانل: شهر سرور اصلی) */
fun AppState.cityOf(id: String): String? = nodeCity[id] ?: nodeCity[parentOf(id)]

/**
 * بعد از اتصال: IP عمومی خروجی از داخل خود تونل (همان IP که سایت‌ها می‌بینند) = مکان واقعی مقصد.
 * برای دفعه‌های بعد هم ذخیره می‌شود (برای پنل‌های قدیمی که exit_cc نمی‌دهند).
 */
suspend fun AppState.locateExit() {
    val n = node ?: return
    exitIso = null
    kotlinx.coroutines.delay(800)
    val hit = withContext(Dispatchers.IO) { GeoLookup.lookupExit(ctx) }
        ?: run { kotlinx.coroutines.delay(1500); withContext(Dispatchers.IO) { GeoLookup.lookupExit(ctx) } } ?: return
    if (vstate != VState.ON || node != n) return
    exitIso = hit.iso
    // IP ایران از داخل تونل یعنی خروجی هنوز درست نیست (مثلاً فقط تا سرور ایران رسیده)؛ ذخیره نمی‌شود
    if (hit.iso == "IR") return
    nodeGeo[n] = hit.geo
    nodeIso[n] = hit.iso
    if (hit.city.isNotBlank()) nodeCity[n] = hit.city
    prefs.edit().putString("ngeo_$n", "${hit.geo.lat},${hit.geo.lon}").putString("niso_$n", hit.iso)
        .putString("ncity_$n", hit.city).apply()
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
        prefs.edit().putString("ugeo", "${hit.geo.lat},${hit.geo.lon}").putString("uiso", hit.iso).apply()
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

/**
 * شهر یک سرور برای نمایش. دو سرور جدا در یک شهر شماره می‌خورند (استکهلم ۲)؛ کانفیگ‌هایی که
 * از یک IP خارج می‌شوند (مثلاً WireGuard و Xray روی یک سرور) یک سرورند و یک اسم دارند.
 */
fun AppState.placeCity(id: String): String? {
    val iso = isoOfNode(id) ?: return null
    val city = exitCityName(iso, cityOf(id)) ?: return null
    val a = account ?: return city
    // کانفیگ تانل همان سرور است (همان IP خروجی): یک سرور شمرده می‌شود
    fun who(n: String) = a.exits[n]?.ip?.takeIf { it.isNotBlank() } ?: a.exits[parentOf(n)]?.ip?.takeIf { it.isNotBlank() } ?: parentOf(n)
    val same = a.configs.map { it.node }.distinct()
        .filter { isoOfNode(it) == iso && exitCityName(iso, cityOf(it)) == city }
        .map { who(it) }.distinct()
    if (same.size < 2) return city
    return city + " " + faDigits((same.indexOf(who(id)) + 1).toString())
}

/**
 * اسم یک سرور: از روی جایی که ترافیکش واقعاً به اینترنت می‌رود (کشور · شهر)، نه اسمی که
 * ادمین در پنل گذاشته (مثل TeST). اگر کشورش معلوم نیست، همان اسم پنل.
 */
fun AppState.placeName(id: String): String {
    val c = countryName(isoOfNode(id)) ?: return account?.configs?.firstOrNull { it.node == id }?.nodeName ?: id
    return placeCity(id)?.let { "$c · $it" } ?: c
}

/** خانواده‌ی یک پروتکل برای انتخاب سرور (AmneziaWG مستقیم و تانل یکی‌اند) */
fun AppState.protoFamily(p: String): String = when (p) {
    "amneziawg", "amneziawg-direct" -> "amnezia"
    else -> p
}
