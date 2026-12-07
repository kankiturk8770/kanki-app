package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException

/** 1.51: every link, config and answer the app reads from outside, at its edges (malformed, oversized, injected) */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ParserHardeningTest {
    private fun <T> refused(what: String, block: () -> T) {
        try { block(); fail("$what was accepted") } catch (e: IllegalArgumentException) { } catch (e: IllegalStateException) { } catch (e: IOException) { }
    }

    @Test
    fun hysteria2_links_keep_their_label_and_plus_signs() {
        val h = HyUri.parse("hysteria2://pa+ss%40word@de.example.com:8443/?sni=x.example&obfs=salamander&obfs-password=a%2Bb+c#🇩🇪 GERMANY | fast (تانل)")
        assertEquals("pa+ss@word", h.auth)
        assertEquals("de.example.com", h.host)
        assertEquals(8443, h.port)
        assertEquals("x.example", h.sni)
        assertEquals("a+b+c", h.obfsPassword)
        // no port: 443; no sni: the host
        val d = HyUri.parse("hy2://k@203.0.113.5/#x")
        assertEquals(443, d.port)
        assertEquals("203.0.113.5", d.sni)
        // an IPv6 server is bracketed in the stored text
        val v6 = HyUri.wrap("hysteria2://k@[2001:db8::1]:443/?#v6")
        assertTrue(v6, v6.contains("Endpoint = [2001:db8::1]:443\n"))
        // a line break would add its own lines to the stored config
        refused("CRLF in a hysteria2 link") { HyUri.parse("hysteria2://k@a.example:443/?sni=a\r\nDNS = 6.6.6.6") }
        refused("not hysteria2") { HyUri.parse("vless://k@a.example:443") }
        refused("no host") { HyUri.parse("hysteria2://k@:443/") }
    }

    @Test
    fun xray_addresses_are_checked_at_the_edge() {
        assertEquals("a.example" to 443, XrayCfg.hostPort("a.example:443"))
        assertEquals("2001:db8::1" to 8443, XrayCfg.hostPort("[2001:db8::1]:8443/"))
        for (bad in listOf("[2001:db8::1]", "[]:443", "[2001:db8::1]443", "a.example", ":443", "a.example:0", "a.example:65536",
            "a.example:-1", "a b.example:443", "a\u0000b:443", "a.example:x"))
            refused("address «$bad»") { XrayCfg.hostPort(bad) }
        // an «@» in the path or query is never taken for the user part
        val l = "vless://11111111-2222-3333-4444-555555555555@de.example.com:443?security=tls&path=%2Fa%40b&spx=%2F@x#n"
        assertEquals("de.example.com" to 443, XrayCfg.endpoint(l))
        // IPv6 bracketed in the stored text; a line break refused
        val w = XrayCfg.wrap("trojan://p@[2001:db8::7]:443?security=tls#x")
        assertTrue(w, w.contains("Endpoint = [2001:db8::7]:443\n"))
        refused("CRLF in an xray link") { XrayCfg.wrap("trojan://p@a.example:443?x=1\nEndpoint = 6.6.6.6:1#x") }
        // a vmess link with a bad port or an address with spaces
        val vm = android.util.Base64.encodeToString("""{"add":"a b","port":"443","id":"x"}""".toByteArray(), android.util.Base64.NO_WRAP)
        refused("vmess with a bad address") { XrayCfg.endpoint("vmess://$vm") }
        val vp = android.util.Base64.encodeToString("""{"add":"a.example","port":"70000","id":"x"}""".toByteArray(), android.util.Base64.NO_WRAP)
        refused("vmess with a bad port") { XrayCfg.endpoint("vmess://$vp") }
    }

    @Test
    fun wireguard_hello_ranges_stay_inside_32_bits() {
        assertEquals(1L..1L, WgHello.range(null, 1))
        assertEquals(5L..9L, WgHello.range("5-9", 1))
        assertEquals(0xffffffffL..0xffffffffL, WgHello.range("99999999999", 1))
        assertEquals(0L..0xffffffffL, WgHello.range("0-99999999999999", 1))
        // reversed or garbage: the plain WireGuard type
        assertEquals(3L..3L, WgHello.range("9-5", 3))
        assertEquals(3L..3L, WgHello.range("a-b-c", 3))
        // a config with absurd junk sizes and header spans still gives a hello (sizes clamped, no division by zero)
        val k = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
        val cfg = "[Interface]\nPrivateKey = $k\nJc = 9999\nJmin = 5000\nJmax = 99999999\nS1 = 99999\nS2 = -5\nH1 = 0-99999999999999\nH2 = 4294967295\n" +
            "H3 = 1-4294967296\n[Peer]\nPublicKey = $k\nEndpoint = 203.0.113.5:51820\n"
        assertNotNull(WgHello.of(cfg))
        assertNull(WgHello.of(cfg.replace(":51820", ":70000")))
    }

    @Test
    fun plain_http_refuses_injection_and_oversized_answers() {
        val head = String(PlainHttp.requestHead("GET", "/kdns/r/tok", "dns.example", mapOf("User-Agent" to "KankiVPN-Android"), null))
        assertEquals("GET /kdns/r/tok HTTP/1.1\r\nHost: dns.example\r\nUser-Agent: KankiVPN-Android\r\nConnection: close\r\n\r\n", head)
        refused("CRLF in a header value") { PlainHttp.requestHead("GET", "/", "h", mapOf("X" to "a\r\nEvil: 1"), null) }
        refused("CRLF in the path") { PlainHttp.requestHead("GET", "/a\r\nEvil: 1", "h", emptyMap(), null) }
        refused("a space in the path") { PlainHttp.requestHead("GET", "/a HTTP/1.0", "h", emptyMap(), null) }
        refused("CRLF in the host") { PlainHttp.requestHead("GET", "/", "h\r\nX: y", emptyMap(), null) }
        refused("a header name with a colon") { PlainHttp.requestHead("GET", "/", "h", mapOf("A:B" to "c"), null) }
        refused("a lower-case method") { PlainHttp.requestHead("get", "/", "h", emptyMap(), null) }

        fun read(s: String) = PlainHttp.readResponse(ByteArrayInputStream(s.toByteArray(Charsets.ISO_8859_1)))
        assertEquals(200 to "ok", read("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok").let { it.first to String(it.second) })
        assertEquals(200 to "hello", read("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nhel\r\n2\r\nlo\r\n0\r\n\r\n").let { it.first to String(it.second) })
        refused("a negative chunk size") { read("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n-1\r\nx\r\n0\r\n\r\n") }
        refused("a signed chunk size") { read("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n+5\r\nhello\r\n0\r\n\r\n") }
        refused("a huge chunk") { read("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n7fffffff\r\nx") }
        refused("chunks past the body budget") {
            val c = Integer.toHexString(PlainHttp.MAX_BODY / 2 + 1)
            read("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n$c\r\n" + "a".repeat(PlainHttp.MAX_BODY / 2 + 1) + "\r\n$c\r\n" + "b".repeat(PlainHttp.MAX_BODY / 2 + 1) + "\r\n0\r\n\r\n")
        }
        refused("a negative length") { read("HTTP/1.1 200 OK\r\nContent-Length: -5\r\n\r\n") }
        refused("a length past the budget") { read("HTTP/1.1 200 OK\r\nContent-Length: ${PlainHttp.MAX_BODY + 1}\r\n\r\n") }
        refused("too many headers") { read("HTTP/1.1 200 OK\r\n" + "X: y\r\n".repeat(PlainHttp.MAX_HEADERS + 1) + "\r\n") }
        refused("a header line past 8 KiB") { read("HTTP/1.1 200 OK\r\nX: " + "y".repeat(9000) + "\r\n\r\n") }
        refused("a body cut short") { read("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nabc") }
        refused("a body until close past the budget") { read("HTTP/1.1 200 OK\r\n\r\n" + "z".repeat(PlainHttp.MAX_BODY + 1)) }
    }

    @Test
    fun yaml_strings_cannot_break_out_of_their_quotes() {
        assertEquals("\"pa\\\"ss\\\\w\\nord\\r\\t\"", yamlQ("pa\"ss\\w\nord\r\t"))
        // the whole value stays one quoted scalar on one line
        val y = "auth: ${yamlQ("x\"\nsocks5:\n  listen: 0.0.0.0:1080")}"
        assertEquals(1, y.lines().size)
    }

    @Test
    fun a_direct_endpoint_is_one_checked_address() {
        val cfg = "[Interface]\nPrivateKey = k\n[Peer]\nEndpoint = ir.example.com:51820\nAllowedIPs = 0.0.0.0/0\n"
        assertEquals(cfg.replace("ir.example.com", "de.example.com"), directEndpoint(cfg, "de.example.com"))
        assertTrue(directEndpoint(cfg, "2001:db8::5").contains("Endpoint = [2001:db8::5]:51820"))
        assertTrue(directEndpoint(cfg, "[2001:db8::5]").contains("Endpoint = [2001:db8::5]:51820"))
        for (bad in listOf("", "a b", "de.example.com\nDNS = 6.6.6.6", "a/b", "u@h", "h#x", "x".repeat(254)))
            refused("host «$bad»") { directEndpoint(cfg, bad) }
        refused("a config with a bad port") { directEndpoint(cfg.replace(":51820", ":0"), "de.example.com") }
    }

    @Test
    fun a_retired_protocol_falls_back_to_amnezia() {
        assertEquals("amneziawg", retiredProto("kankimix"))
        assertEquals("amneziawg", retiredProto("kankimix", gaming = true))
        assertEquals("amneziawg", retiredProto(null))
        assertEquals("amneziawg", retiredProto("hysteria2", gaming = true))
        assertEquals("hysteria2", retiredProto("hysteria2"))
        assertEquals("wireguard", retiredProto("wireguard", gaming = true))
        assertFalse("kankimix" in Modes.GAME_FAMILIES.map { it.first })
    }

    @Test
    fun sign_out_finds_every_core_file_with_secrets() {
        val dir = kotlin.io.path.createTempDirectory("kanki").toFile()
        try {
            for (n in listOf("hy2.yaml", "xray.json", "xray-direct.json", "hev.yaml", "awg-1.uapi", "awg-1.sock", "awg-notes.txt", "prefs.xml"))
                java.io.File(dir, n).writeText("x")
            val names = coreFiles(dir).filter { it.exists() }.map { it.name }.toSet()
            assertEquals(setOf("hy2.yaml", "xray.json", "xray-direct.json", "hev.yaml", "awg-1.uapi", "awg-1.sock"), names)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun the_pages_own_code_wins_over_a_code_quoted_in_it() {
        val mine = "kanki-7-aaaaaaaaaaaaaaaa"
        val other = "kanki-9-bbbbbbbbbbbbbbbb"
        // a message on the page quoting another account comes first in the text, but the page's own token is taken
        val page = "<p>gift: $other</p><div data-token=\"$mine\"></div><script id=\"data\">{\"sub\":\"$other\"}</script>"
        assertEquals(mine, PanelLink.codeInPage(page))
        // no token: the page data's sub
        assertEquals(mine, PanelLink.codeInPage("<p>$other</p><script type=\"application/json\" id=\"data\">{\"sub\":\"$mine\"}</script>"))
        // neither: the first code in the text that ends with what was typed
        assertEquals(mine, PanelLink.codeInPage("<p>$other</p><a href=\"/sub/$mine/app/\">", endsWith = "aaaaaaaaaaaaaaaa"))
        // a token that is not a code is skipped
        assertEquals(mine, PanelLink.codeInPage("<div data-token=\"javascript:x\"></div><script id=\"data\">{\"sub\":\"$mine\"}</script>"))
    }

    @Test
    fun the_sub_page_reads_its_node_and_sub_base_strictly() {
        val known = "https://panel.example.com:2053"
        val was = SubscriptionApi.CONFIGURED
        SubscriptionApi.CONFIGURED = listOf(known)
        try {
            SubscriptionApi.panelSubBase = null
            // the base as typed with a trailing slash is still the known host
            SubscriptionApi.parse("<script id=\"data\">{\"sub_base\":\"https://sub.example\"}</script>", "$known/")
            assertEquals("https://sub.example", SubscriptionApi.panelSubBase)
            for (bad in listOf("https://sub.example/path", "http://sub.example", "https://sub.example:99999", "https://sub.example?x=1", "https://a b.example")) {
                SubscriptionApi.panelSubBase = null
                SubscriptionApi.parse("<script id=\"data\">{\"sub_base\":\"$bad\"}</script>", known)
                assertEquals(bad, null, SubscriptionApi.panelSubBase)
            }
            // the node of a config link is URL-decoded; a control character in it is refused (falls back to local)
            val link = "<a href=\"/api/config/1/wireguard?sub=x&amp;node=de%40tunnel\">x</a><a href=\"/api/config/1/amneziawg?sub=x&amp;node=de%0Abad\">y</a>"
            val a = SubscriptionApi.parse(link, known)
            assertEquals(listOf("de@tunnel", "local"), a.configs.map { it.node })
            // a KANKI MIX link from an older panel is not offered
            assertTrue(SubscriptionApi.parse("<a href=\"/api/config/1/kankimix?sub=x&amp;node=de\">k</a>", known).configs.isEmpty())
        } finally {
            SubscriptionApi.CONFIGURED = was
            SubscriptionApi.panelSubBase = null
        }
    }
}
