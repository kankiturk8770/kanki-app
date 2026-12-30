package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 1.54: the settings given to the Xray core: Hysteria2 through it, both ss:// shapes, and nothing Xray 26 refuses */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class XrayConfigTest {
    private val auth = SocksAuth("u", "p", "127.9.8.7")
    /** the app's config of a link; where the real core of this build is at hand ([RealCore]), it must take every one of them too */
    private fun cfg(link: String): JSONObject {
        val c = XrayCfg.config(link, "203.0.113.9", 10808, auth)
        // a private address for the core: to a public one it refuses VLESS and Trojan without TLS, and some links here leave TLS out to stay short
        if (RealCore.path != null) assertNull(link, RealCore.refusal(c.replace("203.0.113.9", "10.0.0.9")))
        return JSONObject(c)
    }
    private fun out(link: String): JSONObject = cfg(link).getJSONArray("outbounds").getJSONObject(0)
    private fun JSONObject.all(): Map<String, Any> = keys().asSequence().associateWith { get(it) }
    private fun b64(s: String) = java.util.Base64.getEncoder().encodeToString(s.toByteArray())

    @Test
    fun hysteria2_runs_through_xray() {
        val c = cfg("hysteria2://pa%3Ass@de.example.com:8443/?sni=x.example&obfs=salamander&obfs-password=ob%2Bfs#🇩🇪 DE")
        val o = c.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("proxy" to "hysteria", o.getString("tag") to o.getString("protocol"))
        val s = o.getJSONObject("settings")
        assertEquals(Triple(2, "203.0.113.9", 8443), Triple(s.getInt("version"), s.getString("address"), s.getInt("port")))
        val st = o.getJSONObject("streamSettings")
        assertEquals("hysteria" to "tls", st.getString("network") to st.getString("security"))
        assertEquals("pa:ss", st.getJSONObject("hysteriaSettings").getString("auth"))
        val tls = st.getJSONObject("tlsSettings")
        assertEquals("x.example" to "[\"h3\"]", tls.getString("serverName") to tls.getJSONArray("alpn").toString())
        val fm = st.getJSONObject("finalmask")
        assertEquals("""[{"type":"salamander","settings":{"password":"ob+fs"}}]""", fm.getJSONArray("udp").toString())
        assertEquals("""{"keepAlivePeriod":10}""", fm.getJSONObject("quicParams").toString())
        // only this phone's tun2socks reaches the core: a random loopback address, a password, UDP on
        val i = c.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("127.9.8.7" to "socks", i.getString("listen") to i.getString("protocol"))
        assertTrue(i.getJSONObject("settings").getBoolean("udp"))
        // no obfs, extra ports, a pinned certificate
        val pin = "ab".repeat(32)
        val p = out("hy2://k@de.example.com:443/?mport=5000-6000&pinSHA256=$pin").getJSONObject("streamSettings")
        assertEquals(pin, p.getJSONObject("tlsSettings").getString("pinnedPeerCertSha256"))
        assertEquals("de.example.com", p.getJSONObject("tlsSettings").getString("serverName"))
        assertEquals("""[{"type":"udphop","settings":{"mode":"intervallocal,intervalremote","remotePorts":"5000-6000"}}]""", p.getJSONObject("finalmask").getJSONArray("udp").toString())
        assertFalse(out("hy2://k@de.example.com/").getJSONObject("streamSettings").getJSONObject("finalmask").has("udp"))
        // QUIC is never cut like a TCP stream
        assertFalse("fragment" in out("hy2://k@de.example.com/?fragment=tlshello,1-2,3-4").toString())
        // gecko is the salamander mask with a packet size; as plain salamander such a server never answers
        val g = out("hy2://k@de.example.com:443/?insecure=1&pinSHA256=$pin&obfs=gecko&obfs-password=p").getJSONObject("streamSettings")
        assertEquals("""[{"type":"salamander","settings":{"password":"p","packetSize":"512-1200"}}]""", g.getJSONObject("finalmask").getJSONArray("udp").toString())
    }

    /**
     * XHTTP that takes its downlink from a second server (extra.downloadSettings): the core dials that one by the address found before the VPN too, and still says its name
     * where it said it by itself (checked with the real core: SNI and Host come from the address when the link names none)
     */
    @Test
    fun a_split_link_reaches_both_servers_by_address_and_keeps_their_names() {
        fun link(down: String, host: String = "up.example.com") =
            "vless://11111111-2222-3333-4444-555555555555@$host:443?type=xhttp&security=tls&sni=up.example.com&extra=" + java.net.URLEncoder.encode("""{"xPaddingBytes":"1-9","downloadSettings":$down}""", "UTF-8").replace("+", "%20")
        fun down(o: JSONObject) = o.getJSONObject("streamSettings").getJSONObject("xhttpSettings").getJSONObject("extra").getJSONObject("downloadSettings")
        fun dialed(down: String) = link(down).let { l ->
            assertEquals("down.example.com", XrayCfg.downloadHost(l))
            assertEquals(listOf("up.example.com", "down.example.com"), XrayCfg.hosts(l))
            val o = JSONObject(XrayCfg.config(l, "203.0.113.9", 10808, auth, "198.51.100.7")).getJSONArray("outbounds").getJSONObject(0)
            assertEquals("203.0.113.9" to "up.example.com", o.getJSONObject("settings").getString("address") to o.getJSONObject("streamSettings").getJSONObject("tlsSettings").getString("serverName"))
            assertEquals("the rest of extra", "1-9", o.getJSONObject("streamSettings").getJSONObject("xhttpSettings").getJSONObject("extra").getString("xPaddingBytes"))
            down(o).also { assertEquals("198.51.100.7" to 8443, it.getString("address") to it.getInt("port")) }
        }
        val at = """"address":"down.example.com","port":8443,"network":"xhttp""""
        // the names the link gives are not touched
        dialed("""{$at,"security":"tls","tlsSettings":{"serverName":"sni.example.com"},"xhttpSettings":{"path":"/d","host":"cdn.example.com"}}""").let {
            assertEquals(mapOf("serverName" to "sni.example.com") to mapOf("path" to "/d", "host" to "cdn.example.com"), it.getJSONObject("tlsSettings").all() to it.getJSONObject("xhttpSettings").all())
        }
        dialed("""{$at,"security":"reality","realitySettings":{"serverName":"front.example.com","publicKey":"k"}}""").let {
            assertEquals("front.example.com", it.getJSONObject("realitySettings").getString("serverName"))
            assertFalse(it.has("xhttpSettings"))
        }
        // the ones it leaves to the address are its name, not the number that stands there now
        assertEquals("down.example.com", dialed("""{$at,"security":"tls"}""").getJSONObject("tlsSettings").getString("serverName"))
        assertEquals("down.example.com", dialed("""{$at,"security":"TLS","tlsSettings":{"serverName":"","alpn":["h2"]}}""").getJSONObject("tlsSettings").getString("serverName"))
        assertEquals("down.example.com", dialed("""{$at,"security":"reality","realitySettings":{"publicKey":"k"}}""").getJSONObject("realitySettings").getString("serverName"))
        assertEquals("down.example.com", dialed("""{$at}""").getJSONObject("xhttpSettings").getString("host"))
        assertEquals(mapOf("path" to "/d", "host" to "down.example.com"), dialed("""{$at,"splithttpSettings":{"path":"/d"}}""").getJSONObject("splithttpSettings").all())

        // one server: the same name again takes the same address, a number is dialed as it is, and links without the split are what they were
        link("""{"address":"UP.example.com","port":443,"network":"xhttp","security":"tls"}""").let { l ->
            assertEquals(null to listOf("up.example.com"), XrayCfg.downloadHost(l) to XrayCfg.hosts(l))
            assertEquals("203.0.113.9", down(out(l)).getString("address"))
        }
        link("""{"address":"[2001:db8::7]","port":443,"network":"xhttp","security":"tls"}""").let { l ->
            assertEquals("2001:db8::7", XrayCfg.downloadHost(l))
            assertFalse("no name to say", down(XrayCfg.outbound(l, "203.0.113.9", "2001:db8::7")).has("tlsSettings"))
        }
        for (l in listOf("vless://u@h.example:443?type=xhttp&security=tls", "trojan://p@h.example:443?type=ws", "hysteria2://p@h.example:443/", "ss://" + b64("aes-256-gcm:p") + "@h.example:443"))
            assertEquals(null to listOf("h.example"), XrayCfg.downloadHost(l) to XrayCfg.hosts(l))
        // the core starts with a downlink that has no address and dies with the first request: refused before that
        for (none in listOf("""{"port":443,"network":"xhttp"}""", """{"address":" ","port":443}"""))
            try { XrayCfg.outbound(link(none)); fail("no address: $none") } catch (e: IllegalStateException) { assertEquals(ConnCode.CONFIG, errorCode(e.message)) }
    }

    /** the panel's inbounds as its links tell them (4.4: `into_link` and `link_with`): each of these left out means no connection */
    @Test
    fun what_both_sides_must_know_reaches_the_core() {
        fun st(link: String) = out(link).getJSONObject("streamSettings")
        fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        val u = "11111111-2222-3333-4444-555555555555@de.example.com:443"
        // mKCP of a server of today has no cipher and no header around it
        assertFalse(st("vless://$u?type=kcp&security=none&encryption=none").has("finalmask"))
        // the inbound's own disguise, as it is
        val mask = """{"udp":[{"type":"salamander","settings":{"password":"ma sk"}}]}"""
        assertEquals(mask, st("vless://$u?type=kcp&fm=${enc(mask)}").getJSONObject("finalmask").toString())
        assertEquals("LIST+/=", st("trojan://$u?security=tls&ech=${enc("LIST+/=")}").getJSONObject("tlsSettings").getString("echConfigList"))
        val x = st("vless://$u?type=xhttp&security=tls&mode=packet-up&path=%2Fp&extra=${enc("""{"xPaddingBytes":"50-90"}""")}").getJSONObject("xhttpSettings")
        assertEquals("packet-up" to "50-90", x.getString("mode") to x.getJSONObject("extra").getString("xPaddingBytes"))
        for (k in listOf("extra", "fm"))
            try { out("vless://$u?type=xhttp&security=tls&$k=%7Bbroken"); fail("a broken $k was left out in silence") } catch (e: IllegalStateException) { }

        fun vmess(vararg f: Pair<String, String>) = "vmess://" + b64(JSONObject(mapOf("add" to "de.example.com", "port" to "443", "id" to "11111111-2222-3333-4444-555555555555") + f).toString())
        val g = st(vmess("net" to "grpc", "type" to "multi", "host" to "front.example", "path" to "svc", "tls" to "tls", "ech" to "LIST"))
        assertEquals("""{"serviceName":"svc","multiMode":true,"authority":"front.example"}""", g.getJSONObject("grpcSettings").toString())
        assertEquals("de.example.com" to "LIST", g.getJSONObject("tlsSettings").let { it.getString("serverName") to it.getString("echConfigList") })
        // the panel leaves «/» in the path of an mKCP inbound: that is no seed
        assertFalse(st(vmess("net" to "kcp", "type" to "none", "path" to "/")).has("finalmask"))
        assertEquals(mask, st(vmess("net" to "kcp", "type" to "none", "path" to "/", "fm" to mask)).getJSONObject("finalmask").toString())
        val e = st(vmess("net" to "xhttp", "type" to "none", "path" to "/p", "mode" to "stream-up", "extra" to """{"xPaddingBytes":"1-2"}""")).getJSONObject("xhttpSettings")
        assertEquals("stream-up" to "1-2", e.getString("mode") to e.getJSONObject("extra").getString("xPaddingBytes"))
    }

    /**
     * mKCP's old seed and header are masks now and stand with the link's own (fm): the server has both, so either one left out means
     * no answer. The list goes from the inside out, and a port-hopping mask must stay the last one.
     */
    @Test
    fun old_kcp_disguise_joins_the_links_own_masks() {
        fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        fun fm(q: String) = out("vless://11111111-2222-3333-4444-555555555555@de.example.com:443?type=kcp&$q").getJSONObject("streamSettings").getJSONObject("finalmask")
        val own = """{"udp":[{"type":"salamander","settings":{"password":"x"}},{"type":"udphop","settings":{"mode":"intervalremote","remotePorts":"1-2"}}],"tcp":[{"type":"sudoku"}],"quicParams":{"keepAlivePeriod":7}}"""
        val f = fm("headerType=dtls&seed=sEEd&fm=${enc(own)}")
        assertEquals(
            listOf("mkcp-legacy", "mkcp-legacy", "salamander", "udphop"),
            f.getJSONArray("udp").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("type") } },
        )
        assertEquals("""{"value":"sEEd"}""", f.getJSONArray("udp").getJSONObject(0).getJSONObject("settings").toString())
        assertEquals("""{"header":"dtls"}""", f.getJSONArray("udp").getJSONObject(1).getJSONObject("settings").toString())
        assertEquals("the rest of fm stays" to 7, (if (f.getJSONArray("tcp").length() == 1) "the rest of fm stays" else "") to f.getJSONObject("quicParams").getInt("keepAlivePeriod"))
        // a panel that already wrote them into fm: never twice (a second cipher or header and the server hears nothing)
        val both = """{"udp":[{"type":"mkcp-legacy","settings":{"value":"sEEd"}},{"type":"mkcp-legacy","settings":{"header":"dtls"}}]}"""
        assertEquals(both, fm("headerType=dtls&seed=sEEd&fm=${enc(both)}").toString())
    }

    /** fragment is a TCP mask of the proxy itself: the old way (a second outbound with dialerProxy) is on its way out of Xray */
    @Test
    fun fragment_is_a_mask_of_the_proxy_outbound() {
        fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        val u = "vless://11111111-2222-3333-4444-555555555555@de.example.com:443?security=tls"
        val want = """{"type":"fragment","settings":{"packets":"tlshello","lengths":["100-200"],"delays":["10-20"]}}"""
        for (l in listOf("$u&fragment=tlshello,100-200,10-20", "trojan://p@de.example.com:443?fragment=tlshello%2C100-200%2C10-20", "ss://${b64("aes-256-gcm:p")}@de.example.com:443?fragment=tlshello,100-200,10-20")) {
            val c = cfg(l)
            assertEquals(l, "[$want]", c.getJSONArray("outbounds").getJSONObject(0).getJSONObject("streamSettings").getJSONObject("finalmask").getJSONArray("tcp").toString())
            assertEquals("the proxy and the block, nothing in between", 2, c.getJSONArray("outbounds").length())
            for (gone in listOf("dialerProxy", "freedom")) assertFalse(gone in c.toString())
        }
        // outside the link's own TCP masks, so it cuts what really goes out; one that is already there is not doubled
        val own = """{"tcp":[{"type":"sudoku","settings":{"password":"x"}}]}"""
        assertEquals(own.dropLast(2) + ",$want]}", out("$u&fragment=tlshello,100-200,10-20&fm=${enc(own)}").getJSONObject("streamSettings").getJSONObject("finalmask").toString())
        val cut = """{"tcp":[{"type":"fragment","settings":{"packets":"1-3","length":"5"}}]}"""
        assertEquals(cut, out("$u&fragment=tlshello,100-200,10-20&fm=${enc(cut)}").getJSONObject("streamSettings").getJSONObject("finalmask").toString())
        assertFalse("mKCP is UDP", "fragment" in out("$u&type=kcp&fragment=tlshello,100-200,10-20").toString())
        assertTrue(""""packets":"1-3"""" in out("$u&fragment=1-3,5,0").toString())
        // what the core refuses (and the whole config with it), or nonsense: the connection goes on without it
        for (bad in listOf("tlshello,0-5,1", "0-3,5,1", "tlshello,9-5,1", "tlshello,5", "a,b,c", "tlshello,5,1,1", "tlshello,123456,1", ""))
            assertFalse(bad, "finalmask" in out("$u&fragment=$bad").toString())
        assertFalse("fragment" in out("vmess://" + b64("""{"add":"de.example.com","port":"443","id":"11111111-2222-3333-4444-555555555555","net":"tcp"}""")).toString())
    }

    /** port hopping: how often (the core refuses less than 5 s), and the name the certificate must carry */
    @Test
    fun hysteria2_hop_interval_and_certificate_name() {
        fun hop(q: String) = out("hy2://k@de.example.com:443/?mport=5000-6000&$q").getJSONObject("streamSettings").getJSONObject("finalmask").getJSONArray("udp").getJSONObject(0).getJSONObject("settings")
        for ((q, want) in mapOf("hop-interval=30" to "30", "hop-interval=30s" to "30", "mportHopInt=20-40" to "20-40", "hop-interval=1" to "5", "hop-interval=2-40" to "5-40")) {
            assertEquals(q, want, hop(q).getString("interval"))
            assertEquals("intervallocal,intervalremote", hop(q).getString("mode"))
        }
        for (q in listOf("", "hop-interval=", "hop-interval=soon", "hop-interval=40-20", "hop-interval=1-2-3")) assertFalse(q, hop(q).has("interval"))
        // no extra ports: nothing to hop between
        assertFalse(out("hy2://k@de.example.com:443/?hop-interval=30").getJSONObject("streamSettings").getJSONObject("finalmask").has("udp"))
        for (k in listOf("vcn", "verifyPeerCertByName")) {
            val t = out("hy2://k@de.example.com:443/?sni=front.example&$k=real.example").getJSONObject("streamSettings").getJSONObject("tlsSettings")
            assertEquals("front.example" to "real.example", t.getString("serverName") to t.getString("verifyPeerCertByName"))
        }
        assertFalse(out("hy2://k@de.example.com:443/").getJSONObject("streamSettings").getJSONObject("tlsSettings").has("verifyPeerCertByName"))
    }

    /** the core's log is read for the reason of a failure; the sites the user opens are neither written by it nor kept by the app */
    @Test
    fun the_log_tells_failures_and_never_the_users_sites() {
        val log = cfg("trojan://p@de.example.com:443").getJSONObject("log")
        assertEquals("none", log.getString("access"))
        val cert = "2026/12/23 10:00:00.1 [Info] [77] app/proxyman/outbound: failed to process outbound traffic > proxy/trojan: failed to find an available destination > tls: failed to verify certificate: x509: certificate has expired or is not yet valid"
        assertTrue(XrayCfg.notable(cert))
        assertEquals(CERT_FAILED, connectError(cert))
        assertTrue(XrayCfg.notable("2026/12/23 10:00:00 [Warning] core: Xray 26.12.22 started"))
        assertTrue(XrayCfg.notable("Failed to start: main: failed to load config files"))
        assertFalse(XrayCfg.notable("2026/12/23 10:00:00 [Info] [77] proxy/socks: TCP Connect request to tcp:private.example:443"))
        assertFalse(XrayCfg.notable("2026/12/23 10:00:00 [Info] [77] proxy/trojan: tunneling request to tcp:private.example:443 via de.example.com:443"))
    }

    /** SIP002 (plain or base64 user part) and the old link with everything in one base64 give the same server */
    @Test
    fun both_shadowsocks_link_shapes_are_read() {
        val cred = "chacha20-ietf-poly1305:p@s:s/w"
        val links = listOf(
            "ss://${b64(cred).trimEnd('=')}@de.example.com:8388#a",
            "ss://chacha20-ietf-poly1305:p%40s%3As%2Fw@de.example.com:8388/?#a",
            "ss://${b64("$cred@de.example.com:8388")}#a",
            "ss://${b64("$cred@de.example.com:8388").trimEnd('=')}",
        )
        for (l in links) {
            assertEquals(l, "de.example.com" to 8388, XrayCfg.endpoint(l))
            val s = out(l).getJSONObject("settings")
            assertEquals(l, listOf("203.0.113.9", "8388", "chacha20-ietf-poly1305", "p@s:s/w"), listOf("address", "port", "method", "password").map { s.get(it).toString() })
        }
        for (bad in listOf("ss://${b64("nothing here")}", "ss://${b64("aes:pw@host")}", "ss://%%%@h:1", "ss://${b64("nocolon")}@h.example:1"))
            try { out(bad); fail(bad) } catch (e: IllegalStateException) { }
    }

    /**
     * «do not check the certificate» cannot be done by this core. With a fingerprint or a name the server is still checked; with neither, the
     * link is refused before the DNS and the core, in the words the user's message about certificates knows
     */
    @Test
    fun a_server_nobody_can_verify_is_refused_at_once() {
        val pin = "ab".repeat(32)
        for (blind in listOf("insecure=1", "insecure=true", "insecure=1&pinSHA256=", "sni=x.example&insecure=1&vcn=")) {
            val e = runCatching { XrayCfg.outbound("hy2://secret@de.example.com/?$blind") }.exceptionOrNull()
            assertTrue("$blind: $e", e is IllegalStateException)
            assertEquals(CERT_FAILED, connectError(e?.message))
            assertFalse("the password in the error", "secret" in e?.message.orEmpty())
        }
        fun tls(q: String) = out("hy2://k@de.example.com/?$q").getJSONObject("streamSettings").getJSONObject("tlsSettings")
        assertEquals(pin, tls("insecure=1&pinSHA256=$pin").getString("pinnedPeerCertSha256"))
        assertEquals("real.example", tls("insecure=1&vcn=real.example").getString("verifyPeerCertByName"))
        for (valid in listOf("sni=x.example", "insecure=0")) assertFalse(tls(valid).has("pinnedPeerCertSha256"))
        // it stays in the list with its address, like every config
        assertEquals("de.example.com" to 443, XrayCfg.endpoint("hy2://k@de.example.com/?insecure=1"))
    }

    /** the short kind on the cards: protocol, transport, and one mark at most */
    @Test
    fun a_link_says_its_kind_in_a_few_words() {
        val u = "11111111-2222-3333-4444-555555555555@de.example.com:443"
        fun vm(json: String) = "vmess://" + b64("""{"add":"de.example.com","port":"443","id":"x",$json}""")
        val ss = "ss://" + b64("aes-256-gcm:pw") + "@de.example.com:8388"
        for ((link, via, kind) in listOf(
            Triple("vless://$u?security=reality&type=tcp&pbk=k#🇸🇪 Sweden · 1", "direct", "VLESS · Reality"),
            Triple("vless://$u?security=tls&type=xhttp", "direct", "XHTTP"),
            Triple("vless://$u?security=reality&type=xhttp", "tunnel", "XHTTP · Reality"),
            Triple("vless://$u?security=reality&type=grpc", "", "VLESS gRPC · Reality"),
            Triple("vless://$u?security=tls&type=ws", "cdn", "VLESS WS · CDN"),
            Triple("vless://$u?security=reality&type=xhttp", "cdn", "XHTTP · CDN"),
            Triple("vless://$u", "", "VLESS"),
            Triple("vless://$u?type=raw&security=tls", "direct", "VLESS"),
            Triple("vless://$u?type=tcp&headerType=http", "", "VLESS HTTP"),
            Triple("vless://$u?type=SplitHTTP", "", "XHTTP"),
            Triple("vless://$u?type=h2", "", "XHTTP"),
            Triple("vless://$u?type=httpupgrade", "cdn", "VLESS HTTPUpgrade · CDN"),
            Triple("vless://$u?type=kcp&headerType=dtls", "", "VLESS mKCP"),
            Triple("trojan://p@de.example.com:443?type=grpc&security=tls", "", "Trojan gRPC"),
            Triple("trojan://p@de.example.com:443?security=tls", "cdn", "Trojan · CDN"),
            Triple(vm(""""net":"ws","type":"none","tls":"tls""""), "", "VMess WS"),
            Triple(vm(""""net":"tcp","type":"http","tls":"""""), "", "VMess HTTP"),
            Triple(vm(""""net":"mkcp","type":"wechat-video""""), "", "VMess mKCP"),
            Triple(vm(""""net":"xhttp","tls":"reality""""), "", "VMess XHTTP · Reality"),
            Triple(ss, "direct", "Shadowsocks"),
            Triple("$ss?type=ws&security=tls", "", "Shadowsocks WS"),
            Triple(ss, "cdn", "Shadowsocks · CDN"),
            Triple("$ss?type=ws&security=tls", "cdn", "SS WS · CDN"),
            // a broken link is still a row of the list
            Triple("vmess://%%%", "", "VMess"), Triple("vless://", "cdn", "VLESS · CDN"),
        )) {
            assertEquals("$link ($via)", kind, XrayCfg.kindLabel(link, via))
            assertTrue(kind, kind.length <= 24)
        }
    }

    /** the HTTP header of TCP: the name a CDN or a fake site routes by. An empty list there made a request without any Host */
    @Test
    fun the_http_header_of_tcp_has_a_host_or_none() {
        val u = "vless://11111111-2222-3333-4444-555555555555@"
        fun headers(link: String) = out(link).getJSONObject("streamSettings").getJSONObject("tcpSettings").getJSONObject("header").getJSONObject("request").getJSONObject("headers").toString()
        assertEquals("""{"Host":["a.example","b.example"]}""", headers(u + "de.example.com:80?headerType=http&host=a.example, b.example&path=/x"))
        assertEquals("the server's own name, as for every other transport", """{"Host":["de.example.com"]}""", headers(u + "de.example.com:80?headerType=http"))
        assertEquals("an address is no name", "{}", headers(u + "203.0.113.9:80?type=tcp&headerType=http"))
        assertEquals("{}", headers(u + "[2001:db8::1]:80?type=raw&headerType=http&host="))
        val vmess = b64("""{"add":"de.example.com","port":"80","id":"11111111-2222-3333-4444-555555555555","net":"tcp","type":"http","host":"c.example","path":"/"}""")
        assertEquals("""{"Host":["c.example"]}""", headers("vmess://$vmess"))
    }

    /** allowInsecure, the header/seed of kcpSettings and the vnext/servers lists make Xray 26 refuse the whole config: they are never in it */
    @Test
    fun nothing_removed_from_xray_is_ever_sent() {
        val pin = "cd".repeat(32)
        val vmess = b64("""{"add":"de.example.com","port":"443","id":"11111111-2222-3333-4444-555555555555","net":"kcp","type":"wechat-video","path":"sEEd","tls":"tls","allowInsecure":"1"}""")
        val links = listOf(
            "trojan://p@de.example.com:443?security=tls&allowInsecure=1&insecure=1&sni=x.example",
            "vless://11111111-2222-3333-4444-555555555555@de.example.com:443?type=kcp&headerType=dtls&seed=sEEd",
            "vmess://$vmess", "hy2://k@de.example.com/?insecure=1&pinSHA256=$pin",
        )
        for (l in links) {
            val t = cfg(l).toString()
            for (gone in listOf("allowInsecure", "\"seed\"", "\"header\":{", "\"vnext\"", "\"servers\"", "\"uot\"")) assertFalse("$gone in $t", gone in t)
        }
        // the server and the user are flat in settings
        val v = out("vless://11111111-2222-3333-4444-555555555555@de.example.com:443?type=ws&flow=xtls-rprx-vision").getJSONObject("settings")
        assertEquals("""{"address":"203.0.113.9","port":443,"id":"11111111-2222-3333-4444-555555555555","encryption":"none","flow":"xtls-rprx-vision"}""", v.toString())
        val masks = out("vmess://$vmess").getJSONObject("streamSettings").getJSONObject("finalmask").getJSONArray("udp")
        assertEquals("""[{"type":"mkcp-legacy","settings":{"value":"sEEd"}},{"type":"mkcp-legacy","settings":{"header":"wechat"}}]""", masks.toString())
        // the replacements of allowInsecure: the certificate's fingerprint, or the name it is issued to
        val t = out("trojan://p@de.example.com:443?pcs=$pin&vcn=real.example").getJSONObject("streamSettings").getJSONObject("tlsSettings")
        assertEquals(pin to "real.example", t.getString("pinnedPeerCertSha256") to t.getString("verifyPeerCertByName"))
    }
}
