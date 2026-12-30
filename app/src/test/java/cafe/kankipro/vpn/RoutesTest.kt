package cafe.kankipro.vpn

import java.math.BigInteger
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** مسیرهای VPN همه‌ی آدرس‌ها را می‌پوشانند به‌جز خود سرور یا سرورها (IPv4 و IPv6) */
class RoutesTest {
    private fun inRoute(a: ByteArray, net: String, len: Int): Boolean {
        val n = InetAddress.getByName(net).address
        val bits = a.size * 8
        val x = BigInteger(1, a).shiftRight(bits - len)
        return n.size == a.size && x == BigInteger(1, n).shiftRight(bits - len)
    }

    private fun ip(s: String) = InetAddress.getByName(s)
    private fun raw(vararg s: String) = s.map { ip(it).address }

    /** the first and the last address of a route, as numbers */
    private fun span(net: String, len: Int): Pair<BigInteger, BigInteger> {
        val a = ip(net).address
        val from = BigInteger(1, a)
        return from to from + BigInteger.ONE.shiftLeft(a.size * 8 - len) - BigInteger.ONE
    }

    /** the routes side by side: nothing twice, and what no route has is exactly the servers */
    private fun missing(routes: List<Pair<String, Int>>, bits: Int): List<BigInteger> {
        val left = ArrayList<BigInteger>()
        var next = BigInteger.ZERO
        for ((from, to) in routes.map { (n, l) -> span(n, l) }.sortedBy { it.first }) {
            assertTrue("two routes cover $from", from >= next)
            while (next < from) { left.add(next); next += BigInteger.ONE; assertTrue("more than the servers is left out", left.size < 10) }
            next = to + BigInteger.ONE
        }
        while (next < BigInteger.ONE.shiftLeft(bits)) { left.add(next); next += BigInteger.ONE; assertTrue("more than the servers is left out", left.size < 10) }
        return left
    }

    private fun check(server: String, others: List<String>) {
        val s = InetAddress.getByName(server).address
        val r = routesExcluding(listOf(s))
        assertEquals(s.size * 8, r.size)
        assertFalse(r.any { (n, l) -> inRoute(s, n, l) })
        for (o in others) {
            val a = InetAddress.getByName(o).address
            assertEquals(o, 1, r.count { (n, l) -> inRoute(a, n, l) })
        }
        assertEquals(listOf(BigInteger(1, s)), missing(r, s.size * 8))
    }

    /** one server: the very same routes, in the same order, as the version before had (/1 to /32, the block across at every length) */
    @Test fun one_server_has_the_routes_it_always_had() {
        val before = (1..32).map { len ->
            val x = 0xCB007109L xor (1L shl (32 - len)) and (0xFFFFFFFFL shl (32 - len) and 0xFFFFFFFFL)
            listOf(24, 16, 8, 0).joinToString(".") { (x shr it and 255).toString() } to len
        }
        assertEquals(before, routesExcluding(raw("203.0.113.9")))
        assertEquals(before + ("0:0:0:0:0:0:0:0" to 0), vpnRoutes(listOf(ip("203.0.113.9"))).map { (n, l) -> (if (n == "::") "0:0:0:0:0:0:0:0" else n) to l })
    }

    @Test fun two_servers_are_left_out_and_nothing_else() {
        // far apart, in one /24, beside each other in one /31, one named twice, three of them, the ends of the space
        for (servers in listOf(
            raw("203.0.113.9", "198.51.100.7"), raw("203.0.113.9", "203.0.113.200"), raw("203.0.113.8", "203.0.113.9"), raw("203.0.113.9", "203.0.113.9"),
            raw("203.0.113.9", "198.51.100.7", "1.2.3.4"), raw("0.0.0.0", "255.255.255.255"), raw("2001:db8::9", "2606:4700::1"),
        )) {
            val r = routesExcluding(servers)
            val bits = servers[0].size * 8
            for (s in servers) assertFalse(r.any { (n, l) -> inRoute(s, n, l) })
            assertEquals(servers.map { BigInteger(1, it) }.distinct().sorted(), missing(r, bits))
            assertTrue("${r.size} routes", r.size < bits * servers.size)
        }
        assertEquals("the pair of one /31 needs no route of its own", 31, routesExcluding(raw("203.0.113.8", "203.0.113.9")).size)
        try { routesExcluding(raw("203.0.113.9", "2001:db8::9")); fail("two families in one table") } catch (e: IllegalArgumentException) { }
    }

    /** the card's routes: both families always whole, whichever family the servers are of */
    @Test fun the_card_takes_everything_but_its_servers() {
        fun parts(vararg s: String) = vpnRoutes(s.map { ip(it) }).partition { ':' !in it.first }
        val all6 = listOf("::" to 0)
        for (two in listOf(false, true)) {
            val (v4, v6) = if (two) parts("203.0.113.9", "198.51.100.7") else parts("203.0.113.9")
            assertEquals(listOfNotNull("203.0.113.9", "198.51.100.7".takeIf { two }).map { BigInteger(1, ip(it).address) }.sorted(), missing(v4, 32))
            assertEquals("no IPv6 beside the VPN", all6, v6)
        }
        parts("203.0.113.9", "2001:db8::9").let { (v4, v6) ->
            assertEquals(listOf(BigInteger(1, ip("203.0.113.9").address)), missing(v4, 32))
            assertEquals(listOf(BigInteger(1, ip("2001:db8::9").address)), missing(v6, 128))
        }
        parts("2001:db8::9").let { (v4, v6) -> assertEquals(listOf("0.0.0.0" to 0) to 128, v4 to v6.size) }
        // across from a server in 126.0.0.0/8 lies the phone's own 127.0.0.0/8: Android refuses the whole card with it
        parts("126.1.2.3").let { (v4, _) -> assertTrue(v4.none { it.first.startsWith("127.") }); assertEquals(31, v4.size) }
    }

    @Test fun v4() = check("203.0.113.9", listOf("203.0.113.8", "1.1.1.1", "0.0.0.0", "255.255.255.255"))
    @Test fun v6() = check("2001:db8::9", listOf("2001:db8::8", "2606:4700::1111", "::", "ffff::1"))

    @Test fun wireguard_keeps_ipv6_inside_the_tunnel() {
        val c = stripIpv6("[Interface]\nAddress = 10.0.0.2/32, fd00::2/128\nDNS = 1.1.1.1, 2606:4700::1111\n[Peer]\nAllowedIPs = 0.0.0.0/0, ::/0\n")
        assertEquals(true, c.contains("AllowedIPs = 0.0.0.0/0, ::/0"))
        assertEquals(false, c.contains("fd00::2") || c.contains("2606:4700"))
        // a split tunnel gets no IPv6 route
        assertEquals(true, stripIpv6("[Peer]\nAllowedIPs = 10.0.0.0/8\n").contains("AllowedIPs = 10.0.0.0/8\n"))
    }
}
