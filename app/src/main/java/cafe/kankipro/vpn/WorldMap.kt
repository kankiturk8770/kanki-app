package cafe.kankipro.vpn

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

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

/** پاره‌خط کوتاه تا این اندازه شیب‌دار (عمود آن کمتر از این رو به بالا یا پایین) «ایستاده» است */
private const val STEEP = .35f

/**
 * نقطه‌ی کنترل کمان اتصال از شما ([a]) به سرور ([b]): وسط دو سر، عمود بر خط بینشان و رو به بالا. دو کشور نزدیک هم (ایران و ترکیه) هم
 * دست‌کم [minLift] خم می‌شوند تا کمان خط صاف نباشد؛ و اگر سرور نزدیک درست بالا یا پایین شماست (هر دو در یک کشور) خم همیشه به چپ است، پس
 * کمان از کنار رد می‌شود، نه از روی پرچم سرور یا نوشته‌ی «شما». هیچ‌وقت بالاتر از [top] نمی‌رود.
 */
internal fun arcControl(a: Offset, b: Offset, minLift: Float, top: Float): Offset {
    val d = b - a
    val len = d.getDistance()
    val mid = (a + b) / 2f
    if (len < 1f) return Offset(mid.x, (mid.y - minLift).coerceAtLeast(top))
    val n = Offset(d.y, -d.x) / len
    val aside = len * ARC_LIFT < minLift && abs(n.y) < STEEP
    val way = if (if (aside) n.x > 0f else n.y > 0f) -n else n
    val c = mid + way * maxOf(len * ARC_LIFT, minLift)
    return Offset(c.x, c.y.coerceAtLeast(top))
}

/** فاصله‌ی نوشته‌ی «شما» از نقطه‌اش: بیرون بزرگ‌ترین موج دور آن (dp) */
internal const val YOU_GAP = 12f

/** موج دور «شما» تا این شعاع باز می‌شود (dp)؛ همیشه کمتر از [YOU_GAP] */
internal const val YOU_WAVE = 11f

/**
 * گوشه‌ی بالا-چپ نوشته‌ی «شما» به اندازه‌ی [label] کنار نقطه‌ی [you]: درست در جهت مخالف [leave] (راهی که کمان از شما بیرون می‌رود؛ بی کمان: زیر
 * نقطه)، با فاصله‌ی [gap] از آن. اگر آن طرف در قاب جا نشد، نزدیک‌ترین جهتی که جا می‌شود و هنوز روی کمان نیست.
 */
internal fun youLabel(you: Offset, leave: Offset, label: Size, gap: Float, frame: Size, inset: Float): Offset {
    val far = leave.getDistance()
    val away = if (far < .001f) Offset(0f, 1f) else -leave / far
    fun at(u: Offset): Offset {
        // مرکز نوشته آن‌قدر دور که نزدیک‌ترین گوشه‌اش هم [gap] از نقطه فاصله داشته باشد
        val c = you + u * (gap + abs(u.x) * label.width / 2 + abs(u.y) * label.height / 2)
        return Offset(c.x - label.width / 2, c.y - label.height / 2)
    }
    fun fits(o: Offset) = o.x >= inset && o.y >= inset && o.x + label.width <= frame.width - inset && o.y + label.height <= frame.height - inset
    for (turn in listOf(0f, 25f, -25f, 50f, -50f, 75f, -75f, 90f, -90f)) {
        val r = turn * PI.toFloat() / 180f
        val o = at(Offset(away.x * cos(r) - away.y * sin(r), away.x * sin(r) + away.y * cos(r)))
        if (fits(o)) return o
    }
    val o = at(away)
    return Offset(
        o.x.coerceIn(inset, (frame.width - label.width - inset).coerceAtLeast(inset)),
        o.y.coerceIn(inset, (frame.height - label.height - inset).coerceAtLeast(inset)),
    )
}

/** دو گوشه‌ی امن ایران (شمال غرب و جنوب شرق): برای کاربر داخل ایران همیشه در قاب‌اند، تا «شما» هیچ‌جای کشور لب نقشه نیفتد */
private val IRAN = listOf(Geo(39.0, 45.0), Geo(25.8, 61.2))

/** نقطه‌هایی که با «شما» ([you]) باید در قاب باشند */
internal fun safePoints(you: Geo?, userIso: String?): List<Geo> {
    val inside = if (userIso != null) userIso.equals("IR", ignoreCase = true) else you != null && you.lat in 25.0..39.8 && you.lon in 44.0..63.4
    return if (you != null && inside) IRAN else emptyList()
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

/** موج پای سرور (۰ تا ۱)، [sec] ثانیه پس از کامل شدن کمان: یکی درست با رسیدن خود کمان، و بعد یکی با رسیدن هر بسته؛ null: موجی نیست */
internal fun arrivalWave(sec: Float): Float? = when {
    sec < PACKET_GAP -> sec / PACKET_GAP
    sec < PACKET_TRIP -> null
    else -> (sec - PACKET_TRIP) / PACKET_GAP % 1f
}
