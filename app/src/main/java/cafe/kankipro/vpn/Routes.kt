package cafe.kankipro.vpn

import java.net.InetAddress

// مسیرهای کارت VPN: همه‌ی آدرس‌ها به‌جز آی‌پی خود سرور (تا سوکت هسته دور خودش نچرخد)

/** همه‌ی آدرس‌های یک خانواده به‌جز یکی (۳۲ مسیر برای IPv4، ۱۲۸ برای IPv6 که روی‌هم همه‌چیز را می‌پوشانند) */
internal fun routesExcluding(ip: ByteArray): List<Pair<String, Int>> {
    val bits = ip.size * 8
    val x = java.math.BigInteger(1, ip)
    val all = java.math.BigInteger.ONE.shiftLeft(bits).subtract(java.math.BigInteger.ONE)
    return (1..bits).map { len ->
        val mask = all.shiftRight(bits - len).shiftLeft(bits - len)
        val net = x.xor(java.math.BigInteger.ONE.shiftLeft(bits - len)).and(mask)
        val raw = net.toByteArray().let { a -> ByteArray(ip.size) { i -> a.getOrElse(a.size - ip.size + i) { 0 } } }
        (InetAddress.getByAddress(raw).hostAddress ?: error("bad address")) to len
    }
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
