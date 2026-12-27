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

/** داده‌ی نقشه از فایل countries.geojson (Natural Earth) */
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
        val out = ArrayList<Country>()
        try {
            val txt = ctx.assets.open("countries.geojson").bufferedReader().use { it.readText() }
            val feats = JSONObject(txt).optJSONArray("features") ?: JSONArray()
            for (i in 0 until feats.length()) {
                val f = feats.optJSONObject(i) ?: continue
                val pr = f.optJSONObject("properties") ?: JSONObject()
                var iso = pr.optString("ISO_A2_EH", "")
                if (iso.length != 2) iso = pr.optString("ISO_A2", "")
                if (iso.length != 2) iso = pr.optString("iso_a2", "")
                val lx = pr.optDouble("LABEL_X", Double.NaN)
                val ly = pr.optDouble("LABEL_Y", Double.NaN)
                if (iso.length == 2 && !lx.isNaN() && !ly.isNaN()) labels[iso.uppercase()] = Geo(ly, lx)
                val g = f.optJSONObject("geometry") ?: continue
                val coords = g.optJSONArray("coordinates") ?: continue
                val path = Path()
                val border = Path()
                var mnX = 999f; var mxX = -999f; var mnY = 999f; var mxY = -999f
                // نقشه‌ی دقیق (50m) است؛ نقطه‌هایی که کمتر از ۰٫۰۶ درجه با قبلی فاصله دارند حذف می‌شوند تا رسم سبک بماند
                fun addRing(r: JSONArray) {
                    var px = 0f; var py = 0f
                    for (k in 0 until r.length()) {
                        val pt = r.optJSONArray(k) ?: continue
                        val x = pt.optDouble(0).toFloat(); val y = pt.optDouble(1).toFloat()
                        when {
                            k == 0 -> { path.moveTo(x, -y); border.moveTo(x, -y) }
                            k == r.length() - 1 || kotlin.math.abs(x - px) + kotlin.math.abs(y - py) > .06f -> {
                                path.lineTo(x, -y)
                                if (seam(px, py, x, y)) border.moveTo(x, -y) else border.lineTo(x, -y)
                            }
                            else -> continue
                        }
                        px = x; py = y
                        mnX = minOf(mnX, x); mxX = maxOf(mxX, x); mnY = minOf(mnY, y); mxY = maxOf(mxY, y)
                    }
                    path.close()
                }
                when (g.optString("type")) {
                    "Polygon" -> for (r in 0 until coords.length()) coords.optJSONArray(r)?.let { addRing(it) }
                    "MultiPolygon" -> for (pIdx in 0 until coords.length()) {
                        val poly = coords.optJSONArray(pIdx) ?: continue
                        for (r in 0 until poly.length()) poly.optJSONArray(r)?.let { addRing(it) }
                    }
                }
                out.add(Country(iso.uppercase(), path, border, mnX, mxX, mnY, mxY))
            }
        } catch (e: java.io.IOException) {
            android.util.Log.w("KankiMap", "map data: ${e.javaClass.simpleName}")
        } catch (e: org.json.JSONException) {
            android.util.Log.w("KankiMap", "map data: ${e.javaClass.simpleName}")
        }
        world = worldSheet(out)
        countries = out
        return out
    }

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
 * اول با HTTPS (ipinfo.io)؛ اگر جواب نداد، با ip-api.com که فقط HTTP دارد.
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

    private fun lookup(net: Network?): GeoHit? = viaIpinfo(net) ?: viaIpApi(net)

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

    /** ipinfo.io: {"loc":"lat,lon","country":"DE","city":"…"} */
    internal fun parseIpinfo(body: String?): GeoHit? {
        val j = json(body) ?: return null
        val loc = j.optString("loc").split(",")
        if (loc.size != 2) return null
        val geo = geoOf(loc[0].trim().toDoubleOrNull() ?: return null, loc[1].trim().toDoubleOrNull() ?: return null) ?: return null
        return GeoHit(geo, isoOf(j.optString("country")) ?: return null, j.optString("city").take(80))
    }

    /** ip-api.com: {"status":"success","lat":…,"lon":…,"countryCode":"DE","city":"…"} */
    internal fun parseIpApi(body: String?): GeoHit? {
        val j = json(body) ?: return null
        if (j.optString("status") != "success") return null
        val geo = geoOf(j.optDouble("lat"), j.optDouble("lon")) ?: return null
        return GeoHit(geo, isoOf(j.optString("countryCode")) ?: return null, j.optString("city").take(80))
    }

    private fun viaIpinfo(net: Network?): GeoHit? = parseIpinfo(get(net, "https://ipinfo.io/json", 5000))

    private fun viaIpApi(net: Network?): GeoHit? = parseIpApi(get(net, "http://ip-api.com/json/?fields=status,lat,lon,countryCode,city", 6000))
}
