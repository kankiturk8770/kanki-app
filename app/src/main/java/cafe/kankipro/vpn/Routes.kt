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
