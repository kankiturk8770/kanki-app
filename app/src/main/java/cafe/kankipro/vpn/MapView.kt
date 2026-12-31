package cafe.kankipro.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.ui.graphics.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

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
 * از ipinfo.io و با [HEAD_START_MS] فاصله از geojs.io هم پرسیده می‌شود و اولین جواب درست می‌ماند ([race])؛ هر دو فقط با HTTPS.
 */
object GeoLookup {
    suspend fun lookupSelf(ctx: Context): GeoHit? {
        val n = UnderlyingNet.current(ctx)
        // شبکه‌ی اصلی پیدا نشد ولی VPN بالاست: درخواست معمولی از VPN می‌رود و کشور خروجی را می‌دهد، نه کاربر
        if (n == null && vpn(ctx) != null) return null
        return lookup(n, outside = true)
    }

    /** null اگر VPN بالا نیست (تا نتیجه‌ی شبکه‌ی اصلی به‌جای خروجی تونل ذخیره نشود) */
    suspend fun lookupExit(ctx: Context): GeoHit? = vpn(ctx)?.let { lookup(it, outside = false) }

    /** شبکه‌ی خود VPN */
    // allNetworks: the only synchronous way to find it
    @Suppress("DEPRECATION")
    private fun vpn(ctx: Context): Network? = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return@runCatching null
        cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n)
            c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }.getOrNull()

    /** ipinfo.io این‌قدر جلوتر شروع می‌کند: جوابش شهر را بهتر می‌داند و بیشتر وقت‌ها همان بس است */
    private const val HEAD_START_MS = 400L
    /** مهلت کل، برای هر دو با هم */
    internal const val LIMIT_MS = 4_500

    private suspend fun lookup(net: Network?, outside: Boolean): GeoHit? = race(
        HEAD_START_MS, LIMIT_MS.toLong(),
        { parseIpinfo(get(net, "https://ipinfo.io/json", outside)) },
        { parseGeoJs(get(net, "https://get.geojs.io/v1/ip/geo.json", outside)) },
    )

    /**
     * the first answer that is one. [second] starts [headStartMs] after [first], or at once when that one already ended without an
     * answer; the slower one is cancelled, and after [limitMs] both are.
     */
    internal suspend fun <T : Any> race(headStartMs: Long, limitMs: Long, first: suspend () -> T?, second: suspend () -> T?): T? = withTimeoutOrNull(limitMs) {
        val a = async { first() }
        val b = async { withTimeoutOrNull(headStartMs) { a.await() } ?: second() }
        try {
            select {
                a.onAwait { it ?: b.await() }
                b.onAwait { it ?: a.await() }
            }
        } finally {
            a.cancel()
            b.cancel()
        }
    }

    /** a request blocks its thread, at worst (a name nobody answers for) longer than anyone waits for it: threads of its own, few of them */
    private val pool = ThreadPoolExecutor(0, 6, 5L, TimeUnit.SECONDS, SynchronousQueue()) { r -> Thread(r, "kanki-geo").apply { isDaemon = true } }

    /** [work] on [pool]. A cancelled caller goes on at once: [stop] and an interrupt end the work behind it */
    internal suspend fun <T> blocking(stop: () -> Unit, work: () -> T): T = suspendCancellableCoroutine { k ->
        val job = pool.submit { k.resumeWith(runCatching(work)) }
        k.invokeOnCancellation {
            job.cancel(true)
            // never on the thread that cancels, which can be the main one: closing a connection is network work
            Dispatchers.IO.asExecutor().execute(stop)
        }
    }

    /** the whole answer of a lookup service: a location is a few hundred bytes, anything past this is not one */
    const val MAX_BODY = 32 * 1024

    /**
     * one GET of a lookup service: no redirects (a redirect could send the request to any host, over plain HTTP), only a 200,
     * and at most [MAX_BODY] bytes read. null when the service did not answer that way. [outside]: past our own VPN, over [net].
     */
    private suspend fun get(net: Network?, url: String, outside: Boolean): String? {
        val u = URL(url)
        return try {
            val c = (net?.openConnection(u) ?: u.openConnection()) as HttpsURLConnection
            if (outside && net != null && KankiHyService.tunUp()) c.sslSocketFactory = OutsideSockets(c.sslSocketFactory) { leaveVpn(it, net) }
            blocking({ c.disconnect() }) { body(c) }
        } catch (e: java.io.IOException) {
            android.util.Log.w("KankiGeo", "lookup ${u.host}: ${e.javaClass.simpleName}")
            null
        } catch (e: RejectedExecutionException) {
            android.util.Log.w("KankiGeo", "lookup ${u.host}: every thread is stuck")
            null
        }
    }

    /**
     * [s] goes past our own VPN: protected, and bound to [net]. Android's HTTP client brings its TLS layer a socket that [net] itself
     * made, bound and connected ([Network.openConnection]); there only the protection is left to add.
     */
    private fun leaveVpn(s: Socket, net: Network) {
        val protected = KankiHyService.protectSocket(s)
        if (!s.isConnected) Probe.outside(protected, net) { it.bindSocket(s) }
    }

    internal fun body(c: HttpsURLConnection): String? = try {
        c.connectTimeout = LIMIT_MS; c.readTimeout = LIMIT_MS; c.useCaches = false
        c.instanceFollowRedirects = false
        if (c.responseCode != 200) null else c.inputStream.use { readCapped(it, MAX_BODY) }
    } finally {
        c.disconnect()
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
}

/**
 * the TLS sockets of [base], the system's own factory, so its checks of certificate and name stay as they are. Each socket passes
 * [prepare] before it is used, and an unconnected one before it connects; a socket that [prepare] refuses is closed.
 */
internal class OutsideSockets(private val base: SSLSocketFactory, private val prepare: (Socket) -> Unit) : SSLSocketFactory() {
    override fun getDefaultCipherSuites(): Array<String> = base.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = base.supportedCipherSuites

    private fun ready(s: Socket): Socket {
        try {
            prepare(s)
        } catch (e: java.io.IOException) {
            s.close()
            throw e
        }
        return s
    }

    private fun connected(to: InetSocketAddress, from: InetSocketAddress? = null): Socket {
        val s = ready(base.createSocket())
        try {
            if (from != null) s.bind(from)
            s.connect(to, GeoLookup.LIMIT_MS)
        } catch (e: java.io.IOException) {
            s.close()
            throw e
        }
        return s
    }

    override fun createSocket(): Socket = ready(base.createSocket())
    override fun createSocket(s: Socket, host: String?, port: Int, autoClose: Boolean): Socket = base.createSocket(ready(s), host, port, autoClose)
    override fun createSocket(host: String, port: Int): Socket = connected(InetSocketAddress(host, port))
    override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        connected(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))
    override fun createSocket(host: InetAddress, port: Int): Socket = connected(InetSocketAddress(host, port))
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        connected(InetSocketAddress(address, port), InetSocketAddress(localAddress, localPort))
}
