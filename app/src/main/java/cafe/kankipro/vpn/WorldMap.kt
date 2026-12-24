package cafe.kankipro.vpn

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path

// نقشه‌ی جهان: داده‌های جغرافیایی، قاب نقشه و هندسه‌ی کمان (رسم: WorldMapUi.kt؛ خواندن فایل نقشه: MapView.kt)

/** یک نقطه‌ی جغرافیایی */
data class Geo(val lat: Double, val lon: Double)

/** یک کشور: کد ISO و مسیر مرزهایش (در فضای طول/عرض جغرافیایی: x = lon , y = -lat) */
class Country(val iso: String, val path: Path, val minLon: Float, val maxLon: Float, val minLat: Float, val maxLat: Float)

/** پرچم ایموجی از روی کد ISO (DE → 🇩🇪) */
fun flagEmoji(iso: String?): String? {
    if (iso == null || iso.length != 2) return null
    // only two Latin letters make a flag: anything else would give a code point outside the regional indicators (or none)
    val c0 = iso[0].uppercaseChar()
    val c1 = iso[1].uppercaseChar()
    if (c0 !in 'A'..'Z' || c1 !in 'A'..'Z') return null
    val a = Character.toChars(0x1F1E6 + (c0 - 'A'))
    val b = Character.toChars(0x1F1E6 + (c1 - 'A'))
    return String(a) + String(b)
}

/** کد ISO دوحرفی از روی پرچم ایموجی (🇩🇪 → DE) */
fun isoOfFlag(flag: String): String? {
    val cps = flag.codePoints().toArray()
    if (cps.size < 2) return null
    val a = cps[0] - 0x1F1E6; val b = cps[1] - 0x1F1E6
    if (a !in 0..25 || b !in 0..25) return null
    return "${'A' + a}${'A' + b}"
}

/**
 * مختصات یک کشور: شهر مرکز داده‌ی معمولش (جدول زیر)، وگرنه نقطه‌ی برچسب همان کشور در داده‌ی Natural Earth (همه‌ی کشورهای جهان،
 * از جمله ایران، ترکیه و امارات). null فقط وقتی کد کشور اصلاً شناخته‌شده نیست.
 */
fun geoOfIso(iso: String?): Geo? = knownGeo(iso) ?: MapData.label(iso)

/** مختصات شهر مرکز داده‌ی رایج هر کشور */
private fun knownGeo(iso: String?): Geo? = when (iso?.uppercase()) {
    "DE" -> Geo(50.1, 8.7); "TR" -> Geo(41.0, 29.0); "IR" -> Geo(35.7, 51.4)
    "NL" -> Geo(52.4, 4.9); "FI" -> Geo(60.2, 24.9); "FR" -> Geo(48.9, 2.35)
    "GB" -> Geo(51.5, -0.1); "US" -> Geo(39.0, -77.0); "AE" -> Geo(25.2, 55.3)
    "RU" -> Geo(55.8, 37.6); "SE" -> Geo(59.3, 18.1); "CA" -> Geo(43.7, -79.4)
    "PL" -> Geo(52.2, 21.0); "AT" -> Geo(48.2, 16.4); "AM" -> Geo(40.2, 44.5)
    "SG" -> Geo(1.35, 103.8); "JP" -> Geo(35.7, 139.7); "IT" -> Geo(45.5, 9.2)
    "ES" -> Geo(40.4, -3.7); "CH" -> Geo(47.4, 8.5); "BE" -> Geo(50.8, 4.35)
    "CZ" -> Geo(50.1, 14.4); "RO" -> Geo(44.4, 26.1); "BG" -> Geo(42.7, 23.3)
    "UA" -> Geo(50.45, 30.5); "KZ" -> Geo(43.2, 76.9); "GE" -> Geo(41.7, 44.8)
    "AZ" -> Geo(40.4, 49.9); "IN" -> Geo(19.1, 72.9); "KR" -> Geo(37.6, 127.0)
    "HK" -> Geo(22.3, 114.2); "AU" -> Geo(-33.9, 151.2); "BR" -> Geo(-23.5, -46.6)
    "IE" -> Geo(53.35, -6.26); "NO" -> Geo(59.9, 10.75); "DK" -> Geo(55.7, 12.6)
    "LT" -> Geo(54.7, 25.3); "LV" -> Geo(56.95, 24.1); "EE" -> Geo(59.4, 24.75)
    "PT" -> Geo(38.7, -9.1); "GR" -> Geo(37.98, 23.7); "HU" -> Geo(47.5, 19.04)
    "RS" -> Geo(44.8, 20.5); "SA" -> Geo(24.7, 46.7); "QA" -> Geo(25.3, 51.5)
    "KW" -> Geo(29.4, 48.0); "IQ" -> Geo(33.3, 44.4); "TH" -> Geo(13.75, 100.5)
    "VN" -> Geo(21.0, 105.8); "ID" -> Geo(-6.2, 106.8); "MY" -> Geo(3.1, 101.7)
    "MD" -> Geo(47.0, 28.85); "LU" -> Geo(49.6, 6.13); "CY" -> Geo(35.17, 33.36)
    "SK" -> Geo(48.15, 17.1); "SI" -> Geo(46.05, 14.5); "HR" -> Geo(45.8, 15.98)
    "BA" -> Geo(43.86, 18.4); "AL" -> Geo(41.33, 19.8); "MK" -> Geo(42.0, 21.43)
    "ME" -> Geo(42.44, 19.26); "XK" -> Geo(42.66, 21.17); "IS" -> Geo(64.15, -21.94)
    "MT" -> Geo(35.9, 14.5); "BY" -> Geo(53.9, 27.56); "MC" -> Geo(43.74, 7.42)
    "LI" -> Geo(47.14, 9.52); "AD" -> Geo(42.5, 1.52); "OM" -> Geo(23.6, 58.4)
    "BH" -> Geo(26.2, 50.6); "JO" -> Geo(31.95, 35.9); "EG" -> Geo(30.04, 31.24)
    "PK" -> Geo(24.86, 67.0); "TW" -> Geo(25.03, 121.56); "ZA" -> Geo(-26.2, 28.05)
    "MX" -> Geo(19.43, -99.13); "AR" -> Geo(-34.6, -58.38); "CL" -> Geo(-33.45, -70.67)
    "NZ" -> Geo(-36.85, 174.76); "UZ" -> Geo(41.3, 69.24); "TM" -> Geo(37.95, 58.38)
    "TJ" -> Geo(38.56, 68.79); "KG" -> Geo(42.87, 74.59)
    else -> null
}

data class MapPin(val geo: Geo, val iso: String?, val selected: Boolean)

/** پنجره‌ی نقشه در فضای طول/عرض جغرافیایی: لبه‌ی چپ و راست (lon0, lon1)، بالا و پایین (lat0 > lat1) */
data class MapView(val lon0: Double, val lon1: Double, val lat0: Double, val lat1: Double) {
    /** جای یک نقطه روی قابی به اندازه‌ی w × h (پیکسل) */
    fun project(g: Geo, w: Float, h: Float): Offset =
        Offset(((g.lon - lon0) / (lon1 - lon0) * w).toFloat(), ((lat0 - g.lat) / (lat0 - lat1) * h).toFloat())

    fun lerp(o: MapView, t: Float) = MapView(lon0 + (o.lon0 - lon0) * t, lon1 + (o.lon1 - lon1) * t, lat0 + (o.lat0 - lat0) * t, lat1 + (o.lat1 - lat1) * t)
}

/**
 * حاشیه‌ی امن قاب نقشه (سهم از ارتفاع/پهنا): بالا ۲۸٪ برای میله، پرچم و برچسب سرور، کناره‌ها و پایین ۱۸٪، تا هیچ پرچم، میله یا
 * برچسبی به لبه‌ی کارت نرسد.
 */
const val SAFE_TOP = .28
const val SAFE_SIDE = .18
const val SAFE_BOTTOM = .18

/**
 * نمایی که همه‌ی `pts` را داخل ناحیه‌ی امن نشان می‌دهد، کاملاً از روی خود نقاط (مکان واقعی شما و سرور؛ هیچ کشور یا منطقه‌ی
 * ثابتی): مرکز = وسط جعبه‌ی نقاط، بزرگ‌نمایی = تا جایی که جعبه با حاشیه‌ها جا شود و هیچ‌وقت تنگ‌تر از `minSpan` درجه (زوم
 * متعادل، بی بزرگ‌نمایی بیش از حد). نسبت پهنا به ارتفاع همان قاب است، پس درجه‌ها در هر دو جهت هم‌اندازه می‌مانند.
 */
fun frameView(pts: List<Geo>, aspect: Double, minSpan: Double, top: Double = SAFE_TOP, side: Double = SAFE_SIDE, bottom: Double = SAFE_BOTTOM): MapView {
    val list = pts.ifEmpty { listOf(Geo(30.0, 40.0)) }
    val lonMin = list.minOf { it.lon }; val lonMax = list.maxOf { it.lon }
    val latMin = list.minOf { it.lat }; val latMax = list.maxOf { it.lat }
    val fx = 1.0 - 2 * side
    val fy = 1.0 - top - bottom
    var w = maxOf(lonMax - lonMin, minSpan) / fx
    var h = maxOf(latMax - latMin, minSpan / aspect) / fy
    if (w / h < aspect) w = h * aspect else h = w / aspect
    // جهان بیشتر از ۳۶۰ در ۱۸۰ درجه نیست
    if (w > 360.0) { w = 360.0; h = w / aspect }
    val cx = (lonMin + lonMax) / 2
    // جعبه‌ی نقاط درست وسط نوار امن (بین ۲۸٪ بالا و ۱۸٪ پایین) می‌نشیند
    val cy = (latMin + latMax) / 2
    val lat0 = cy + h * (top + fy / 2)
    return MapView(cx - w / 2, cx + w / 2, lat0, lat0 - h)
}

/** بلندی کمان نسبت به فاصله‌ی دو سر */
private const val ARC_LIFT = .32f

/**
 * نقطه‌ی کنترل کمان اتصال از شما ([a]) به سرور ([b]): وسط دو سر، عمود بر خط بینشان و رو به بالا. دو کشور نزدیک هم (ایران و ترکیه) هم
 * دست‌کم [minLift] خم می‌شوند تا کمان خط صاف نباشد؛ و خیلی نزدیک، خم به طرف شما می‌رود تا نور از روی پرچم سرور (بالای پای میله) رد نشود.
 * هیچ‌وقت بالاتر از [top] نمی‌رود.
 */
internal fun arcControl(a: Offset, b: Offset, minLift: Float, top: Float): Offset {
    val d = b - a
    val len = d.getDistance()
    val mid = (a + b) / 2f
    if (len < 1f) return Offset(mid.x, (mid.y - minLift).coerceAtLeast(top))
    val n = Offset(d.y, -d.x) / len
    val up = if (n.y > 0f) -n else n
    val c = mid + up * maxOf(len * ARC_LIFT, minLift) - d / len * (minLift - len).coerceAtLeast(0f)
    return Offset(c.x, c.y.coerceAtLeast(top))
}

/** بسته‌های نور روی کمان: چند تا، فاصله‌ی راه افتادنشان و زمان یک سفر (ثانیه) */
internal const val PACKETS = 3
internal const val PACKET_GAP = .6f
internal const val PACKET_TRIP = PACKETS * PACKET_GAP

/** جای بسته‌ی [k] روی کمان (۰ پای شما، ۱ پای سرور)، [sec] ثانیه پس از کامل شدن کمان؛ null: هنوز راه نیفتاده */
internal fun packetAt(k: Int, sec: Float): Float? {
    val s = sec - k * PACKET_GAP
    return if (s < 0f) null else s / PACKET_TRIP % 1f
}

/** پیدا شدن نرم بسته در ۱۰٪ اول راه و محو شدنش در ۱۰٪ آخر */
internal fun packetAlpha(q: Float): Float = smooth((minOf(q, 1f - q) / .10f).coerceIn(0f, 1f))

/** موج پای سرور با رسیدن هر بسته (۰ تا ۱)؛ null: هنوز هیچ بسته‌ای نرسیده */
internal fun arrivalWave(sec: Float): Float? = if (sec < PACKET_TRIP) null else (sec - PACKET_TRIP) / PACKET_GAP % 1f
