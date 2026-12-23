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
    private fun cfg(link: String) = JSONObject(XrayCfg.config(link, "203.0.113.9", 10808, auth))
    private fun out(link: String): JSONObject = cfg(link).getJSONArray("outbounds").getJSONObject(0)
    private fun b64(s: String) = java.util.Base64.getEncoder().encodeToString(s.toByteArray())

    @Test
    fun hysteria2_runs_through_xray() {
        val c = cfg("hysteria2://pa%3Ass@de.example.com:8443/?sni=x.example&obfs=salamander&obfs-password=ob%2Bfs&insecure=1#🇩🇪 DE")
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
        assertEquals("""[{"type":"udphop","settings":{"mode":"intervalRemote","remotePorts":"5000-6000"}}]""", p.getJSONObject("finalmask").getJSONArray("udp").toString())
        assertFalse(out("hy2://k@de.example.com/").getJSONObject("streamSettings").getJSONObject("finalmask").has("udp"))
        assertNull(XrayCfg.fragment("hy2://k@de.example.com/?fragment=tlshello,1-2,3-4"))
        // gecko is the salamander mask with a packet size; as plain salamander such a server never answers
        val g = out("hy2://k@de.example.com:443/?insecure=1&pinSHA256=$pin&obfs=gecko&obfs-password=p").getJSONObject("streamSettings")
        assertEquals("""[{"type":"salamander","settings":{"password":"p","packetSize":"512-1200"}}]""", g.getJSONObject("finalmask").getJSONArray("udp").toString())
    }

    /** the panel's inbounds as its links tell them (4.4: `into_link` and `link_with`): each of these left out means no connection */
    @Test
    fun what_both_sides_must_know_reaches_the_core() {
        fun st(link: String) = out(link).getJSONObject("streamSettings")
        fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        val u = "11111111-2222-3333-4444-555555555555@de.example.com:443"
        // mKCP of a server of today has no cipher and no header around it
        assertFalse(st("vless://$u?type=kcp&security=none&encryption=x").has("finalmask"))
        // the inbound's own disguise, as it is
        val mask = """{"udp":[{"type":"salamander","settings":{"password":"ma sk"}}]}"""
        assertEquals(mask, st("vless://$u?type=kcp&headerType=dtls&fm=${enc(mask)}").getJSONObject("finalmask").toString())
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

    /** allowInsecure, the header/seed of kcpSettings and the vnext/servers lists make Xray 26 refuse the whole config: they are never in it */
    @Test
    fun nothing_removed_from_xray_is_ever_sent() {
        val pin = "cd".repeat(32)
        val vmess = b64("""{"add":"de.example.com","port":"443","id":"11111111-2222-3333-4444-555555555555","net":"kcp","type":"wechat-video","path":"sEEd","tls":"tls","allowInsecure":"1"}""")
        val links = listOf(
            "trojan://p@de.example.com:443?security=tls&allowInsecure=1&insecure=1&sni=x.example",
            "vless://11111111-2222-3333-4444-555555555555@de.example.com:443?type=kcp&headerType=dtls&seed=sEEd",
            "vmess://$vmess", "hy2://k@de.example.com/?insecure=1",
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
