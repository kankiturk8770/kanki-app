package cafe.kankipro.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.ui.graphics.Path
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** داده‌ی نقشه از فایل countries.bin (Natural Earth، که tools/packmap.py موقع ساخت برنامه آن را فشرده کرده؛ شکل فایل هم همان‌جاست) */
object MapData {
    @Volatile
    var countries: List<Country>? = null
        private set

    /** عکس کل جهان زیر حرکت دوربین ([worldSheet])؛ همراه [countries] آماده می‌شود */
    @Volatile
    internal var world: LandSheet? = null
        private set

    /** نقطه‌ی برچسب هر کشور (LABEL_Y / LABEL_X در Natural Earth؛ داخل خاک اصلی کشور، نه وسط جعبه‌اش) */
    private val labels = java.util.concurrent.ConcurrentHashMap<String, Geo>()

    /** مختصات کشوری که در جدول شهرها نیست (هر کشور جهان)؛ null تا داده‌ی نقشه خوانده نشده یا کد ناشناخته است */
    fun label(iso: String?): Geo? = iso?.uppercase()?.let { labels[it] }

    /** یک بار از فایل خوانده می‌شود؛ صفحه‌ی شروع آن را پیش از رسیدن به خانه آماده می‌کند و دومی منتظر همان می‌ماند. رشته‌ی پس‌زمینه */
    @Synchronized
    fun load(ctx: Context): List<Country> {
        countries?.let { return it }
        val out = try {
            read(ctx.assets.open("countries.bin").use { it.readBytes() })
        } catch (e: java.io.IOException) {
            // a build without the map file: the app works, its map is empty
            android.util.Log.w("KankiMap", "map data: ${e.javaClass.simpleName}")
            emptyList()
        }
        world = worldSheet(out)
        countries = out
        return out
    }

    /** the whole file or an [java.io.IOException]: a damaged one gives no half of a map */
    internal fun read(file: ByteArray): List<Country> {
        val b = java.nio.ByteBuffer.wrap(file).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val found = HashMap<String, Geo>()
        val out = ArrayList<Country>()
        try {
            if (text(b, MAGIC.length) != MAGIC) throw java.io.IOException("not a map file")
            repeat(b.getInt()) {
                val iso = text(b, 2).takeIf { it != NO_ISO }.orEmpty()
                val lon = b.getDouble()
                val lat = b.getDouble()
                if (iso.isNotEmpty() && !lon.isNaN() && !lat.isNaN()) found[iso] = Geo(lat, lon)
                out.add(country(iso, b))
            }
        } catch (e: java.nio.BufferUnderflowException) {
            throw java.io.IOException("the map file is cut", e)
        }
        labels.putAll(found)
        return out
    }

    private fun text(b: java.nio.ByteBuffer, n: Int) = String(ByteArray(n).also { b.get(it) }, Charsets.US_ASCII)

    private fun country(iso: String, b: java.nio.ByteBuffer): Country {
        val path = Path()
        val border = Path()
        var mnX = 999f; var mxX = -999f; var mnY = 999f; var mxY = -999f
        repeat(b.getShort().toInt() and 0xFFFF) {
            var px = 0f; var py = 0f
            repeat(b.getShort().toInt() and 0xFFFF) { k ->
                val x = b.getShort() / 100f; val y = b.getShort() / 100f
                if (k == 0) {
                    path.moveTo(x, -y); border.moveTo(x, -y)
                } else {
                    path.lineTo(x, -y)
                    if (seam(px, py, x, y)) border.moveTo(x, -y) else border.lineTo(x, -y)
                }
                px = x; py = y
                mnX = minOf(mnX, x); mxX = maxOf(mxX, x); mnY = minOf(mnY, y); mxY = maxOf(mxY, y)
            }
            path.close()
        }
        return Country(iso, path, border, mnX, mxX, mnY, mxY)
    }

    private const val MAGIC = "KMAP2"
    /** کشوری که در داده کد دوحرفی ندارد */
    private const val NO_ISO = "--"

    /** پاره‌خطی که مرز واقعی نیست، فقط جای بریدن داده روی خط ۱۸۰ درجه یا خود قطب است */
    private fun seam(x0: Float, y0: Float, x1: Float, y1: Float): Boolean =
        (kotlin.math.abs(x0) > 179.99f && kotlin.math.abs(x1) > 179.99f) || (y0 < -89.9f && y1 < -89.9f)
}

/** موقعیت یک IP: مختصات، کد کشور و شهر */
data class GeoHit(val geo: Geo, val iso: String, val city: String)

/**
 * پیدا کردن موقعیت از روی IP عمومی (فقط IP خودِ درخواست؛ هیچ‌وقت از روی IP یا اسم دامنه‌ی سرورها حدس زده نمی‌شود).
 *   lookupSelf: موقعیت واقعی کاربر، از راه شبکه‌ی اصلی گوشی (حتی وقتی VPN روشن است، بیرون از VPN)
 *   lookupExit: IP خروجی تونل، از راه خود VPN (همان IP که سایت‌ها می‌بینند = مقصد واقعی)
 * اول ipinfo.io؛ اگر جواب نداد، geojs.io. هر دو فقط با HTTPS.
 */
object GeoLookup {
    fun lookupSelf(ctx: Context): GeoHit? {
        val n = network(ctx, vpn = false)
        // شبکه‌ی اصلی پیدا نشد ولی VPN بالاست: درخواست معمولی از VPN می‌رود و کشور خروجی را می‌دهد، نه کاربر
        if (n == null && network(ctx, vpn = true) != null) return null
        return lookup(n)
    }

    /** null اگر VPN بالا نیست (تا نتیجه‌ی شبکه‌ی اصلی به‌جای خروجی تونل ذخیره نشود) */
    fun lookupExit(ctx: Context): GeoHit? {
        val n = network(ctx, vpn = true) ?: return null
        return lookup(n)
    }

    /** شبکه‌ی VPN یا شبکه‌ی اصلی (وای‌فای/دیتا) که اینترنت دارد */
    // allNetworks: the only synchronous way to see the phone's real (non-VPN) network while the app's own VPN is up
    @Suppress("DEPRECATION")
    private fun network(ctx: Context, vpn: Boolean): Network? = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return@runCatching null
        cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n)
            c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == vpn &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }.getOrNull()

    private fun lookup(net: Network?): GeoHit? = viaIpinfo(net) ?: viaGeoJs(net)

    /** the whole answer of a lookup service: a location is a few hundred bytes, anything past this is not one */
    const val MAX_BODY = 32 * 1024

    /**
     * one GET of a lookup service: no redirects (a redirect could send the request to any host, over plain HTTP), only a 200,
     * and at most [MAX_BODY] bytes read. null when the service did not answer that way.
     */
    private fun get(net: Network?, url: String, timeout: Int): String? {
        val u = URL(url)
        val c = (net?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
        return try {
            c.connectTimeout = timeout; c.readTimeout = timeout; c.useCaches = false
            c.instanceFollowRedirects = false
            if (c.responseCode != 200) null else c.inputStream.use { readCapped(it, MAX_BODY) }
        } catch (e: java.io.IOException) {
            android.util.Log.w("KankiGeo", "lookup ${u.host}: ${e.javaClass.simpleName}")
            null
        } finally {
            c.disconnect()
        }
    }

    /** the stream as UTF-8 text, or null if it is longer than [max] bytes */
    internal fun readCapped(inp: java.io.InputStream, max: Int): String? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = inp.read(buf)
            if (n < 0) break
            if (out.size() + n > max) return null
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /** a real point on Earth, or null (NaN, infinite or out-of-range coordinates never reach the map or the saved location) */
    internal fun geoOf(lat: Double, lon: Double): Geo? =
        if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) Geo(lat, lon) else null

    private fun json(body: String?): JSONObject? = body?.let {
        try { JSONObject(it) } catch (e: org.json.JSONException) { null }
    }

    private fun isoOf(cc: String): String? = cc.takeIf { c -> c.length == 2 && c.all { it in 'A'..'Z' || it in 'a'..'z' } }?.uppercase()

    /** the city of an answer; "" when it names none (a JSON null reads as the word «null») */
    private fun cityOf(j: JSONObject): String = if (j.isNull("city")) "" else j.optString("city").take(80)

    /** ipinfo.io: {"loc":"lat,lon","country":"DE","city":"…"} */
    internal fun parseIpinfo(body: String?): GeoHit? {
        val j = json(body) ?: return null
        val loc = j.optString("loc").split(",")
        if (loc.size != 2) return null
        val geo = geoOf(loc[0].trim().toDoubleOrNull() ?: return null, loc[1].trim().toDoubleOrNull() ?: return null) ?: return null
        return GeoHit(geo, isoOf(j.optString("country")) ?: return null, cityOf(j))
    }

    /** geojs.io: {"latitude":"50.11","longitude":"8.68","country_code":"DE","city":"…"}; a place it does not know is "nil", a city is left out */
    internal fun parseGeoJs(body: String?): GeoHit? {
        val j = json(body) ?: return null
        val geo = geoOf(j.optDouble("latitude"), j.optDouble("longitude")) ?: return null
        return GeoHit(geo, isoOf(j.optString("country_code")) ?: return null, cityOf(j))
    }

    private fun viaIpinfo(net: Network?): GeoHit? = parseIpinfo(get(net, "https://ipinfo.io/json", 5000))

    private fun viaGeoJs(net: Network?): GeoHit? = parseGeoJs(get(net, "https://get.geojs.io/v1/ip/geo.json", 6000))
}
