package cafe.kankipro.vpn

import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.drawText

// نقشه‌ی جهان (فقط رسم؛ خواندن فایل نقشه در MapView.kt است)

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

/** اندازه‌های سنجاق پرچم‌دار (dp): پرچم فعال ۲۱، غیرفعال ۱۵؛ میله‌ی فعال ۱۵، غیرفعال ۱۱ */
private const val BADGE_ON = 21f
private const val BADGE_OFF = 15f
private const val POLE_ON = 15f
private const val POLE_OFF = 11f

/**
 * نقشه‌ی جهان (فقط نمایش، لمس نمی‌شود). تمام کشورهای جهان از داده‌ی Natural Earth؛ کشور شما به رنگ userCountry تم و کشور سرور
 * به رنگ لهجه. هر سرور یک سنجاق «پرچم روی میله» است: نقطه‌ی زمینی درخشان درست روی مختصات کشور، میله‌ی باریک فلزی/زمردی رو به
 * بالا و پرچم گرد کوچک با لبه‌ی نازک سرِ میله؛ فقط سرور فعال برچسب شیشه‌ای دارد. «شما» یک نقطه‌ی راداری روی زمین است (اگر هم‌کشور
 * سرور باشد کمی کنار می‌رود). قطع: نمای کلی دور شما و سرورها؛ وصل: زوم متعادل روی جعبه‌ی شما و سرور، با کمان نورانی برجسته از
 * پای شما تا پای میله‌ی سرور و سایه‌ی تیره‌ی زیرش.
 */
@Composable
fun WorldMap(
    countries: List<Country>?, pins: List<MapPin>, user: Geo?, userIso: String?, connected: Boolean, modifier: Modifier = Modifier,
    /** رنگ سرور انتخابی و خط پیش‌نمایش پیش از اتصال */
    accent: Color = K.Gold,
    /** حالت DNS: آی‌پی عوض نمی‌شود و ترافیک به هیچ سروری نمی‌رود؛ وقتی وصل است، سپر DNS دور خود شما */
    dns: Boolean = false,
) {
    val tm = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 24)
    val sel = if (dns) null else pins.firstOrNull { it.selected }
    val zoom by animateFloatAsState(if (connected) 1f else 0f, tween(1100, easing = FastOutSlowInEasing), label = "z")
    val draw by animateFloatAsState(if (connected) 1f else 0f, tween(if (connected) 1100 else 150, delayMillis = if (connected) 500 else 0), label = "d")
    val clock by motionTime()
    val landA by animateFloatAsState(if (countries != null) 1f else 0f, tween(700, easing = FastOutSlowInEasing), label = "land")
    val cache = remember { MapCache() }
    androidx.compose.foundation.layout.Spacer(modifier.drawBehind {
        val flow = clock / 1.8f % 1f
        val pulse = clock / 2f % 1f
        val w = size.width
        val h = size.height
        if (w < 2f || h < 2f) return@drawBehind
        val aspect = (w / h).toDouble()
        // حاشیه‌ی امن: دست‌کم ۲۸٪ / ۱۸٪، و روی کارت کوتاه به اندازه‌ی واقعی میله، پرچم و برچسب (dp)، تا هیچ‌کدام بریده نشود
        val topF = maxOf(SAFE_TOP, ((POLE_ON + BADGE_ON + 34f).dp.toPx() / h).toDouble()).coerceAtMost(.6)
        val sideF = maxOf(SAFE_SIDE, (52.dp.toPx() / w).toDouble()).coerceAtMost(.4)
        val bottomF = maxOf(SAFE_BOTTOM, (24.dp.toPx() / h).toDouble()).coerceAtMost(.9 - topF)
        // قطع: نمای کلی دور شما و سرورها؛ وصل: زوم متعادل روی شما و سرور وصل‌شده
        val far = frameView(pins.map { it.geo } + listOfNotNull(user), aspect, 30.0, topF, sideF, bottomF)
        val near = frameView(listOfNotNull(user, sel?.geo).ifEmpty { pins.map { it.geo } + listOfNotNull(user) }, aspect, if (dns) 20.0 else 16.0, topF, sideF, bottomF)
        val v = far.lerp(near, zoom)
        fun proj(g: Geo) = v.project(g, w, h)

        val selIso = sel?.iso
        val selColor = if (connected) K.Gold else accent
        val youColor = if (dns && connected) accent else K.UserCountry
        // لایه‌ی ثابت (خشکی‌ها) یک بار در یک عکس کشیده می‌شود؛ وسط زوم همان عکس جابه‌جا و بزرگ می‌شود
        val still = zoom == 0f || zoom == 1f
        val bv = if (still) v else far
        val bsx = (w / (bv.lon1 - bv.lon0)).toFloat()
        val bsy = (h / (bv.lat0 - bv.lat1)).toFloat()
        val key = listOf(size, if (still) zoom else -1f, pins, user, userIso, connected, accent, dns, countries?.size, ThemeState.current.id)
        val old = cache.bmp
        val redraw = cache.key != key || old == null || old.width != w.toInt() || old.height != h.toInt()
        val bmp = old?.takeIf { !redraw } ?: ImageBitmap(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
        if (redraw) {
            cache.key = key
            cache.bmp = bmp
            val border = 1f / bsx
            androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(bmp), size) {
                clipRect {
                    val depth = 2.4.dp.toPx()
                    fun visible(c: Country) = !(c.maxLon < bv.lon0 || c.minLon > bv.lon1 || c.maxLat < bv.lat1 || c.minLat > bv.lat0)
                    withTransform({
                        translate((-bv.lon0 * bsx).toFloat(), (bv.lat0 * bsy).toFloat() + depth)
                        scale(bsx, bsy, pivot = Offset.Zero)
                    }) {
                        countries?.forEach { c ->
                            if (!visible(c)) return@forEach
                            drawPath(c.path, Color.Black.copy(alpha = .75f))
                            drawPath(c.path, K.GoldDeep.copy(alpha = .22f), style = Stroke(border * 2.2f))
                        }
                    }
                    withTransform({
                        translate((-bv.lon0 * bsx).toFloat(), (bv.lat0 * bsy).toFloat())
                        scale(bsx, bsy, pivot = Offset.Zero)
                    }) {
                        countries?.forEach { c ->
                            if (!visible(c)) return@forEach
                            drawPath(c.path, lerp(K.Panel.copy(alpha = 1f), K.Gold, .07f).copy(alpha = .9f))
                            when (c.iso) {
                                selIso -> {
                                    drawPath(c.path, selColor.copy(alpha = .26f))
                                    drawPath(c.path, selColor.copy(alpha = .28f), style = Stroke(border * 4f))
                                    drawPath(c.path, selColor, style = Stroke(border * 1.6f))
                                }
                                userIso -> {
                                    drawPath(c.path, youColor.copy(alpha = .16f))
                                    drawPath(c.path, youColor.copy(alpha = .25f), style = Stroke(border * 4f))
                                    drawPath(c.path, youColor.copy(alpha = .75f), style = Stroke(border * 1.4f))
                                }
                                else -> {
                                    drawPath(c.path, K.Gold.copy(alpha = .10f), style = Stroke(border * 3f))
                                    drawPath(c.path, K.Gold.copy(alpha = .38f), style = Stroke(border))
                                }
                            }
                        }
                    }
                }
                drawRect(edgeMaskV, blendMode = BlendMode.DstIn)
                drawRect(edgeMaskH, blendMode = BlendMode.DstIn)
            }
        }
        if (still) drawImage(bmp, alpha = landA) else {
            val sx = (w / (v.lon1 - v.lon0)).toFloat()
            val sy = (h / (v.lat0 - v.lat1)).toFloat()
            drawIntoCanvas { it.saveLayer(Rect(0f, 0f, w, h), Paint()) }
            withTransform({
                translate(((bv.lon0 - v.lon0) * sx).toFloat(), ((v.lat0 - bv.lat0) * sy).toFloat())
                scale(sx / bsx, sy / bsy, pivot = Offset.Zero)
            }) { drawImage(bmp, alpha = landA) }
            drawRect(edgeMaskV, blendMode = BlendMode.DstIn)
            drawRect(edgeMaskH, blendMode = BlendMode.DstIn)
            drawIntoCanvas { it.restore() }
        }

        val inset = 4.dp.toPx()
        val poleOn = POLE_ON.dp.toPx(); val poleOff = POLE_OFF.dp.toPx()
        val rOn = BADGE_ON.dp.toPx() / 2; val rOff = BADGE_OFF.dp.toPx() / 2
        val serverPt = sel?.let { proj(it.geo) }
        // شما: روی زمین، همیشه داخل کشور خودتان. اگر روی پای میله‌ی سرور می‌افتد (هم‌شهر یا خیلی نزدیک)، به نقطه‌ی داخلی
        // کشورتان (نقطه‌ی برچسب Natural Earth) می‌رود؛ اگر آن هم نزدیک است، کمی پایین‌تر از پای میله (هرگز به کشور دیگر)
        val nearPx = 18.dp.toPx()
        val youPt = user?.let { u ->
            val o = proj(u)
            val sp = serverPt ?: return@let o
            if ((o - sp).getDistance() >= nearPx) return@let o
            val inner = MapData.label(userIso)?.let { proj(it) }
            if (inner != null && (inner - sp).getDistance() >= nearPx) inner else Offset(sp.x, sp.y + nearPx)
        }

        // کمان پیش‌نمایش (قطع): خط‌چین کم‌رنگ از پای شما تا پای میله‌ی سرور
        if (youPt != null && serverPt != null && draw < 1f) {
            val path = arcPath(youPt, serverPt, .30f, h)
            val sw = 1.4.dp.toPx()
            drawPath(path, accent.copy(alpha = .55f * (1f - draw)),
                style = Stroke(sw, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(sw * 3f, sw * 3f), flow * sw * 6f)))
        }
        // کمان اتصال: سایه‌ی تیره روی زمین، بعد کمان برجسته‌ی نورانی، بسته‌ها و سرِ نورانی
        if (youPt != null && serverPt != null && draw > 0f) {
            val a = youPt; val b = serverPt
            val sw = 1.5.dp.toPx()
            val shadow = arcPath(a, b, .10f, h)
            drawPath(shadow, Color.Black.copy(alpha = .55f * draw), style = Stroke(sw * 2.6f, cap = StrokeCap.Round))
            val lift = .32f
            val mid = arcControl(a, b, lift, h)
            fun bez(q: Float) = Offset(
                (1 - q) * (1 - q) * a.x + 2 * (1 - q) * q * mid.x + q * q * b.x,
                (1 - q) * (1 - q) * a.y + 2 * (1 - q) * q * mid.y + q * q * b.y,
            )
            val steps = 48
            val path = Path().apply {
                moveTo(a.x, a.y)
                for (i in 1..(steps * draw).toInt().coerceAtLeast(1)) { val o = bez(i / steps.toFloat()); lineTo(o.x, o.y) }
            }
            val c = K.Gold
            fun beam(al: Float) = Brush.linearGradient(listOf(K.Gold2.copy(alpha = al * .25f), lerp(K.Gold2, c, .5f).copy(alpha = al * .7f), c.copy(alpha = al)), start = a, end = b)
            for ((m, al) in listOf(4.5f to .08f, 2.6f to .2f, 1.3f to .95f)) drawPath(path, beam(al), style = Stroke(sw * m, cap = StrokeCap.Round))
            drawPath(path, Color.White.copy(alpha = .5f), style = Stroke(sw * .35f, cap = StrokeCap.Round))
            if (draw >= 1f) {
                drawPath(path, Color.White.copy(alpha = .85f), style = Stroke(sw * .8f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(sw * 1.4f, sw * 5f), -flow * sw * 13f)))
                val q = (clock / 1.8f) % 1f
                drawCircle(c.copy(alpha = .35f), sw * 3.2f, bez(q))
                drawCircle(Color.White, sw * 1.1f, bez(q))
            }
        }

        // سنجاق‌ها: اول غیرفعال‌ها (کم‌رنگ)، بعد فعال؛ سنجاقی که کامل داخل قاب جا نمی‌شود کشیده نمی‌شود (هیچ‌وقت نصفه یا چسبیده به لبه)
        val pinAlpha = if (dns) 1f - .5f * draw else 1f
        val taken = ArrayList<Rect>()
        if (serverPt != null) {
            taken.add(Rect(Offset(serverPt.x, serverPt.y - poleOn - rOn), rOn * 1.3f))
            // جای برچسب بالای پرچم
            taken.add(Rect(serverPt.x - 46.dp.toPx(), serverPt.y - poleOn - rOn * 2 - 26.dp.toPx(), serverPt.x + 46.dp.toPx(), serverPt.y - poleOn - rOn * 2))
        }
        for (p in pins) {
            if (p.selected && sel != null) continue
            val g = proj(p.geo)
            val top = g.y - poleOff - rOff * 2
            if (g.x - rOff < inset || g.x + rOff > w - inset || top < inset || g.y + 3.dp.toPx() > h - inset) continue
            val badge = Rect(Offset(g.x, g.y - poleOff - rOff), rOff * 1.15f)
            val crowded = taken.any { it.overlaps(badge) }
            if (crowded) {
                // جای پرچم نیست: فقط نقطه‌ی زمینی، بی‌میله و بی‌پرچم
                drawCircle(K.Gold.copy(alpha = .7f * pinAlpha), 1.8.dp.toPx(), g)
                continue
            }
            taken.add(badge)
            flagPin(tm, g, p.iso, K.Gold, poleOff, rOff, false, pinAlpha * .85f, pulse)
        }
        if (sel != null && serverPt != null) {
            flagPin(tm, serverPt, sel.iso, selColor, poleOn, rOn, true, pinAlpha, pulse, connected && !dns)
            // برچسب شیشه‌ای فقط برای سرور فعال، بالای پرچم و همیشه داخل قاب
            val name = countryName(sel.iso) ?: sel.iso
            if (name != null && !dns) {
                val lay = tm.measure(name, androidx.compose.ui.text.TextStyle(fontFamily = Vazir, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 10.5.dp.toSp(), color = K.Text))
                val pw = lay.size.width + 14.dp.toPx()
                val ph = lay.size.height + 5.dp.toPx()
                val cx = serverPt.x.coerceIn(pw / 2 + inset, w - pw / 2 - inset)
                val top = (serverPt.y - poleOn - rOn * 2 - 5.dp.toPx() - ph).coerceAtLeast(inset)
                val rr = androidx.compose.ui.geometry.CornerRadius(ph / 2)
                drawRoundRect(Color.Black.copy(alpha = .62f), Offset(cx - pw / 2, top), Size(pw, ph), rr)
                drawRoundRect(selColor.copy(alpha = .55f), Offset(cx - pw / 2, top), Size(pw, ph), rr, style = Stroke(.8.dp.toPx()))
                drawText(lay, topLeft = Offset(cx - lay.size.width / 2f, top + (ph - lay.size.height) / 2f))
            }
        }

        // DNS وصل: سپر دور شما
        if (dns && youPt != null && draw > 0f) {
            val o = youPt
            val r = (minOf(w, h) / 3.2f) * eased(draw)
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = .22f * draw), accent.copy(alpha = .06f * draw), Color.Transparent), o, r * 1.2f), r * 1.2f, o)
            for (k in 0 until 3) {
                val q = (pulse + k / 3f) % 1f
                drawCircle(accent.copy(alpha = (1 - q) * .6f * draw), r * (.22f + q * .8f), o, style = Stroke(1.dp.toPx()))
            }
            val orbit = r * .6f
            val sw = 1.dp.toPx()
            drawCircle(accent.copy(alpha = .45f * draw), orbit, o, style = Stroke(sw, pathEffect = PathEffect.dashPathEffect(floatArrayOf(sw * 5f, sw * 5f), -flow * sw * 10f)))
            for (k in 0 until 3) {
                val ang = (flow + k / 3f) * 2f * Math.PI.toFloat()
                neonDot(accent.copy(alpha = draw), Offset(o.x + orbit * kotlin.math.cos(ang), o.y + orbit * kotlin.math.sin(ang)), 1.6.dp.toPx())
            }
        }
        // شما: نقطه‌ی راداری روی زمین با «شما» زیرش (همیشه داخل قاب)
        youPt?.let { o ->
            val ring = 4.dp.toPx()
            for (k in 0 until 2) {
                val ph = (pulse + k * .5f) % 1f
                drawCircle(youColor.copy(alpha = (1 - ph) * .6f), ring * (1f + ph * 2.2f), o, style = Stroke(1.dp.toPx()))
            }
            neonDot(youColor, o, 2.6.dp.toPx())
            val layout = tm.measure(tr("شما"), androidx.compose.ui.text.TextStyle(fontFamily = Vazir, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 10.dp.toSp(), color = K.Sub))
            val lx = (o.x - layout.size.width / 2f).coerceIn(inset, w - layout.size.width - inset)
            val ly = (o.y + 7.dp.toPx()).coerceAtMost(h - layout.size.height - inset)
            drawText(layout, topLeft = Offset(lx, ly))
        }
    })
}

/** نقطه‌ی کنترل کمان: وسط دو سر، به اندازه‌ی `lift` از فاصله بالاتر؛ هیچ‌وقت بالاتر از ۸٪ ارتفاع قاب */
private fun arcControl(a: Offset, b: Offset, lift: Float, h: Float): Offset {
    val d = (b - a).getDistance()
    return Offset((a.x + b.x) / 2, ((a.y + b.y) / 2 - d * lift).coerceAtLeast(h * .08f))
}

private fun arcPath(a: Offset, b: Offset, lift: Float, h: Float): Path {
    val m = arcControl(a, b, lift, h)
    return Path().apply { moveTo(a.x, a.y); quadraticTo(m.x, m.y, b.x, b.y) }
}

/**
 * سنجاق «پرچم روی میله»: نقطه‌ی زمینی درخشان درست روی مختصات (فعال: با هاله‌ی نرم و موج)، میله‌ی باریک فلزی که به رنگ لهجه
 * می‌رسد، و پرچم گرد کوچک با لبه‌ی نازک سرِ میله.
 */
private fun DrawScope.flagPin(
    tm: androidx.compose.ui.text.TextMeasurer, ground: Offset, iso: String?, c: Color, pole: Float, r: Float, active: Boolean, alpha: Float, pulse: Float, waves: Boolean = false,
) {
    if (active) {
        val halo = 10.dp.toPx()
        drawOval(Brush.radialGradient(listOf(c.copy(alpha = .45f * alpha), Color.Transparent), ground, halo), Offset(ground.x - halo, ground.y - halo * .45f), Size(halo * 2, halo * .9f))
        if (waves) drawCircle(c.copy(alpha = (1 - pulse) * .6f * alpha), 3.dp.toPx() + pulse * 9.dp.toPx(), ground, style = Stroke(1.dp.toPx()))
    }
    val top = Offset(ground.x, ground.y - pole)
    drawLine(Brush.verticalGradient(listOf(lerp(Color.White, c, .35f).copy(alpha = alpha), c.copy(alpha = .9f * alpha)), startY = top.y, endY = ground.y),
        top, ground, (if (active) 1.6f else 1.2f).dp.toPx(), cap = StrokeCap.Round)
    neonDot(c.copy(alpha = alpha), ground, (if (active) 2.4f else 1.7f).dp.toPx())
    val o = Offset(ground.x, top.y - r)
    drawCircle(Color.Black.copy(alpha = .5f * alpha), r * 1.12f, o + Offset(0f, r * .12f))
    drawCircle(Color(0xFF151A17).copy(alpha = alpha), r, o)
    flagEmoji(iso)?.let { f ->
        val layout = tm.measure(f, androidx.compose.ui.text.TextStyle(fontSize = (r * 1.75f).toSp()))
        clipPath(Path().apply { addOval(Rect(o, r)) }) {
            drawText(layout, topLeft = Offset(o.x - layout.size.width / 2f, o.y - layout.size.height / 2f), alpha = alpha)
        }
    }
    drawCircle(Color.White.copy(alpha = (if (active) .9f else .5f) * alpha), r, o, style = Stroke(.9.dp.toPx()))
    if (active) drawCircle(c.copy(alpha = alpha), r + 1.6.dp.toPx(), o, style = Stroke(1.2.dp.toPx()))
}

/** ماسک محو شدن لبه‌های خشکی‌ها (فقط زمین؛ سنجاق‌ها همیشه داخل ناحیه‌ی امن و کامل‌اند) */
private val edgeMaskV = Brush.verticalGradient(0f to Color.Transparent, .14f to Color.Black, .80f to Color.Black, 1f to Color.Transparent)
private val edgeMaskH = Brush.horizontalGradient(0f to Color.Transparent, .10f to Color.Black, .90f to Color.Black, 1f to Color.Transparent)

/** عکس لایه‌ی ثابت نقشه و چیزهایی که با آن کشیده شده (فقط وقتی این‌ها عوض شوند دوباره کشیده می‌شود) */
private class MapCache {
    var key: Any? = null
    var bmp: ImageBitmap? = null
}

private fun DrawScope.neonDot(c: Color, o: Offset, r: Float) {
    drawCircle(c.copy(alpha = .15f * c.alpha), r * 3.2f, o)
    drawCircle(c.copy(alpha = .35f * c.alpha), r * 1.9f, o)
    drawCircle(c, r, o)
    drawCircle(Color.White.copy(alpha = c.alpha), r * .45f, o)
}

/** پایان نرم (برای باز شدن سپر DNS) */
private fun eased(x: Float) = 1f - (1f - x) * (1f - x)
