package cafe.kankipro.vpn

import java.net.Inet4Address
import java.net.InetAddress

// مسیرهای کارت VPN: همه‌ی آدرس‌ها به‌جز آی‌پی سرورهای همان اتصال (تا سوکت هسته دور خودش نچرخد)

/** یک سرور اتصال: نامش در کانفیگ، و آی‌پی‌ای که اتصال با آن ساخته شده */
internal class TunServer(val host: String, val ip: InetAddress)

/**
 * همه‌ی آدرس‌های یک خانواده به‌جز [ips]، با کمترین مسیر و بی هم‌پوشانی: برای هر آی‌پی و هر طول، بلوک روبه‌رویش، اگر هیچ آی‌پی دیگری در آن نیست (بلوک‌های
 * ریزترش از خود همان آی‌پی می‌آیند). یک آی‌پی: ۳۲ مسیر برای IPv4 و ۱۲۸ برای IPv6.
 */
internal fun routesExcluding(ips: Collection<ByteArray>): List<Pair<String, Int>> {
    val size = ips.first().size
    require(ips.all { it.size == size }) { "addresses of two families" }
    val bits = size * 8
    val out = ips.map { java.math.BigInteger(1, it) }
    return out.flatMap { x -> (1..bits).map { len -> x.shiftRight(bits - len).flipBit(0) to len } }
        .filter { (net, len) -> out.none { it.shiftRight(bits - len) == net } }
        .distinct()
        .map { (net, len) ->
            val raw = net.shiftLeft(bits - len).toByteArray().let { a -> ByteArray(size) { i -> a.getOrElse(a.size - size + i) { 0 } } }
            (InetAddress.getByAddress(raw).hostAddress ?: error("bad address")) to len
        }
}

/**
 * همه‌ی مسیرهای کارت VPN: هر دو خانواده کامل، به‌جز آی‌پی سرورها. خانواده‌ای که سروری در آن نیست یک مسیر پیش‌فرض دارد (::/0 همیشه هست، تا IPv6 برنامه‌ها
 * بیرون نرود). شبکه‌ی خود گوشی (127.0.0.0/8، مسیر روبه‌روی سرورهای 126.x) هیچ‌وقت به کارت VPN نمی‌رسد و اندروید کل کارت را با آن رد می‌کند.
 */
internal fun vpnRoutes(servers: Collection<InetAddress>): List<Pair<String, Int>> {
    val (v4, v6) = servers.partition { it is Inet4Address }
    fun family(of: List<InetAddress>, all: String) = if (of.isEmpty()) listOf(all to 0) else routesExcluding(of.map { it.address })
    return family(v4, "0.0.0.0").filter { (net, _) -> !net.startsWith("127.") } + family(v6, "::")
}

/** آدرسی که خودش آی‌پی است و هیچ‌وقت از نو پرسیده نمی‌شود */
internal fun isIpLiteral(host: String): Boolean = ':' in host || (host.isNotEmpty() && host.all { it.isDigit() || it == '.' })

/**
 * سرور جابه‌جا شده؟ [used]: آی‌پی‌ای که اتصال با آن ساخته شده؛ [now]: جواب DNS روی شبکه‌ی تازه. تا وقتی [used] هنوز بین جواب‌هاست (چند
 * آی‌پی برای یک نام عادی است) همان می‌ماند (null). جواب خصوصی یا محلی برای سروری که آی‌پی عمومی داشت، صفحه‌ی فیلتر یا ورود وای‌فای
 * است، نه سرور: نادیده گرفته می‌شود.
 */
internal fun movedAddress(used: InetAddress, now: List<InetAddress>): InetAddress? {
    fun local(a: InetAddress) = a.isSiteLocalAddress || a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isMulticastAddress
    if (used in now) return null
    return now.filter { local(used) || !local(it) }.takeIf { it.isNotEmpty() }?.let { Lookup.best(it) }
}

/**
 * آی‌پی تازه‌ی سرورهای یک اتصال ([used]) روی شبکه‌ی فعلی گوشی، به همان ترتیب؛ null یعنی همه همان قبلی (عوض نشده‌اند، خود کانفیگ آی‌پی است، یا جوابی
 * نیامد). [lookup]: همه‌ی آی‌پی‌های یک نام؛ null: بی‌جواب.
 */
internal fun movedServers(used: List<TunServer>, lookup: (String) -> List<InetAddress>?): List<InetAddress>? {
    val moved = used.map { s -> if (isIpLiteral(s.host)) null else lookup(s.host)?.let { movedAddress(s.ip, it) } }
    return if (moved.all { it == null }) null else used.zip(moved) { s, now -> now ?: s.ip }
}
