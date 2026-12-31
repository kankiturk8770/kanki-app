package cafe.kankipro.vpn

import android.app.Application
import android.net.ConnectivityManager
import android.net.LinkProperties
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * the core this commit builds (xray-trim/build.sh), as a program of the machine the tests run on: build.yml gives its path in KANKI_XRAY. Without
 * the variable (the other workflows) there is no core to ask; a path that leads to no program is a failure, never a skip.
 */
internal object RealCore {
    val path: String? = System.getenv("KANKI_XRAY")

    fun start(vararg args: String): Process = ProcessBuilder(listOf(path!!) + args).redirectErrorStream(true).start()

    /** null: the core takes the config; otherwise its own words */
    fun refusal(config: String): String? {
        val p = start("run", "-test", "-c", "stdin:")
        p.outputStream.use { it.write(config.toByteArray()) }
        val said = p.inputStream.bufferedReader().readText()
        assertTrue("the core did not end", p.waitFor(10, TimeUnit.SECONDS))
        return if (p.exitValue() == 0 && "Configuration OK." in said) null else said.ifBlank { "exit ${p.exitValue()}" }
    }
}

/** 1.57.7: libxray.so is built with only the parts the app uses. Every config the app can write is read by that very core: a part left out of it is seen here */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class XrayCoreTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val id = "11111111-2222-3333-4444-555555555555"
    private val at = "de.example.com:443"
    private val pin = "ab".repeat(32)
    // private addresses: to a public one the core refuses VLESS without TLS, as the official one does
    private val server = "10.0.0.9"
    private val second = "10.0.0.10"
    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
    private fun b64(s: ByteArray) = java.util.Base64.getEncoder().encodeToString(s)
    private fun url64(n: Int) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(n) { (it % 251 + 1).toByte() })
    private fun vmess(vararg f: Pair<String, String>) =
        "vmess://" + b64(JSONObject(mapOf("add" to "de.example.com", "port" to "443", "id" to id, "aid" to "0") + f).toString().toByteArray())

    /** every protocol, transport, security and mask a link can ask for */
    private fun links(): Map<String, String> {
        val tls = "security=tls&sni=x.example&fp=chrome&pcs=$pin&vcn=real.example"
        val reality = "security=reality&sni=x.example&fp=chrome&pbk=${url64(32)}&sid=ab12&spx=%2F"
        val extra = """{"xPaddingBytes":"100-200","xmux":{"maxConcurrency":"4-8"},"downloadSettings":{"address":"down.example","port":443,"network":"xhttp","security":"tls","tlsSettings":{"serverName":"d.example"},"xhttpSettings":{"path":"/p"}}}"""
        val vless = linkedMapOf(
            "reality vision" to "type=tcp&flow=xtls-rprx-vision&$reality",
            "reality vision pqv" to "type=tcp&flow=xtls-rprx-vision&$reality&pqv=${url64(1952)}",
            "xhttp reality" to "type=xhttp&path=%2Fp&mode=stream-one&$reality",
            "xhttp extra two servers" to "type=xhttp&path=%2Fp&mode=packet-up&$tls&extra=${enc(extra)}",
            "xhttp h3" to "type=xhttp&path=%2Fp&alpn=h3&$tls",
            "ws" to "type=ws&path=%2Fp&host=h.example&$tls",
            "httpupgrade" to "type=httpupgrade&path=%2Fp&host=h.example&$tls",
            "grpc multi" to "type=grpc&serviceName=s&mode=multi&$reality",
            "tcp http" to "type=tcp&headerType=http&host=h.example&path=%2Fp",
            "ech by name" to "type=tcp&$tls&ech=${enc("e.example+https://dns.example/dns-query")}",
            "encryption" to "type=tcp&encryption=mlkem768x25519plus.native.0rtt.${java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(1184) { 1 })}",
            "fragment" to "type=tcp&$tls&fragment=tlshello,100-200,10-20",
        )
        for (h in listOf("none", "srtp", "utp", "wechat-video", "dtls", "wireguard", "dns")) vless["kcp $h"] = "type=kcp&headerType=$h&seed=sEEd"
        fun mask(layer: String, type: String, settings: String, net: String = if (layer == "tcp") "tcp" else "kcp") {
            vless["mask $type $layer"] = "type=$net&fm=" + enc("""{"$layer":[{"type":"$type","settings":$settings}]}""")
        }
        mask("tcp", "sudoku", """{"password":"p"}"""); mask("udp", "sudoku", """{"password":"p"}""")
        mask("tcp", "header-custom", """{"clients":[[{"packet":[1,2]}]],"servers":[[{"packet":[3]}]]}""")
        mask("udp", "header-custom", """{"client":[{"packet":[1,2]}],"server":[{"packet":[3]}]}""")
        mask("udp", "noise", """{"reset":0,"noise":[{"rand":"10-20","delay":"1-2"},{"type":"exp","packet":"<b 0x0102><t><r 8>"}]}""")
        mask("udp", "salamander", """{"password":"pass"}""")
        mask("udp", "xicmp", """{"ips":["$server"]}""")
        mask("udp", "xdns", """{"domains":[{"names":["t.example"]}],"resolvers":[{"addrs":["udp://$server:53"]}]}""")
        val all = LinkedHashMap<String, String>()
        for ((k, q) in vless) all["vless $k"] = "vless://$id@$at?$q"
        for (net in listOf("tcp", "ws", "grpc", "kcp", "xhttp", "httpupgrade")) all["vmess $net"] = vmess("net" to net, "path" to "/p", "tls" to if (net == "kcp") "" else "tls")
        for (net in listOf("tcp", "ws", "grpc")) all["trojan $net"] = "trojan://p%40ss@$at?type=$net&fragment=tlshello,100-200,10-20&$tls"
        for (m in listOf("aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305", "xchacha20-ietf-poly1305")) all["ss $m"] = "ss://${b64("$m:p".toByteArray())}@$at"
        for ((m, n) in listOf("2022-blake3-aes-128-gcm" to 16, "2022-blake3-aes-256-gcm" to 32, "2022-blake3-chacha20-poly1305" to 32)) all["ss $m"] = "ss://${b64("$m:${b64(ByteArray(n) { 7 })}".toByteArray())}@$at"
        all["hy2"] = "hy2://k@$at/?sni=x.example"
        for (o in listOf("salamander", "gecko")) all["hy2 $o"] = "hy2://k@$at/?insecure=1&pinSHA256=$pin&vcn=real.example&obfs=$o&obfs-password=pass&mport=5000-6000&hop-interval=30"
        return all
    }

    @Test
    fun the_core_of_this_build_reads_every_config_the_app_writes() {
        assumeTrue("no core in this workflow", RealCore.path != null)
        val auth = SocksAuth("u", "p", "127.9.8.7")
        val refused = links().mapValues { (_, l) -> RealCore.refusal(XrayCfg.config(l, server, 10808, auth, second)) }.filterValues { it != null }
        assertEquals(emptyMap<String, String>(), refused)
        // the ping of a whole list: all of them in one core
        val items = links().values.mapIndexed { n, l -> XrayProbe.Item("$n", n, 20000 + n, XrayCfg.outbound(l, server, second).put("tag", "out-$n")) }
        assertNull(RealCore.refusal(XrayProbe.config(items, auth)))
        // and it is no yes-man: what it does not have is refused, never left out in silence
        fun with(change: JSONObject.() -> Unit) = RealCore.refusal(JSONObject(XrayCfg.config("trojan://p@$at", server, 10808, auth)).apply(change).toString())
        assertNull(with { })
        assertTrue("an unknown part", with { put("dns", JSONObject()) }.orEmpty().contains("dns"))
        assertTrue("idle limits", with { put("policy", JSONObject("""{"levels":{"0":{"connIdle":2}}}""")) }.orEmpty().contains("policy"))
        assertTrue("a direct way out", with { getJSONArray("outbounds").put(JSONObject().put("protocol", "freedom")) }.orEmpty().contains("freedom"))
        assertTrue("an open inbound", with { getJSONArray("inbounds").getJSONObject(0).put("protocol", "http") }.orEmpty().contains("http"))
    }

    /** one core for a list ([XrayProbe]): each local port leads to its own server and to no other, the wrong password to none, and SIGTERM ends it */
    @Test
    fun each_local_port_leads_only_to_its_own_server() {
        assumeTrue("no core in this workflow", RealCore.path != null)
        val auth = SocksAuth("user", "pass", "127.9.8.7")
        val servers = List(3) { ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 5_000 } }
        val items = servers.mapIndexed { n, s ->
            XrayProbe.Item("$n", n, auth.freePort(), XrayCfg.outbound("vless://$id@127.0.0.1:${s.localPort}?type=tcp&security=none", "127.0.0.1").put("tag", "out-$n"))
        }
        val p = RealCore.start("run", "-c", "stdin:")
        try {
            p.outputStream.use { it.write(XrayProbe.config(items, auth).toByteArray()) }
            for (n in listOf(2, 0, 1)) {
                assertTrue("wrong password", socks(auth, items[n].port, "no")[1].toInt() != 0)
                val c = connect(auth, items[n].port)
                c.use {
                    assertEquals(0, socks(it, auth.pass)[1].toInt())
                    // example.com:80 by name, then the first bytes of a request: the core dials the server with them
                    it.getOutputStream().write(byteArrayOf(5, 1, 0, 3, 11) + "example.com".toByteArray() + byteArrayOf(0, 80))
                    val ok = ByteArray(10); java.io.DataInputStream(it.getInputStream()).readFully(ok)
                    assertEquals(0, ok[1].toInt())
                    it.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray())
                    servers[n].accept().use { s ->
                        s.soTimeout = 5_000
                        val head = ByteArray(17); java.io.DataInputStream(s.getInputStream()).readFully(head)
                        assertEquals("the VLESS request of this link", "00" + id.replace("-", ""), head.joinToString("") { b -> "%02x".format(b) })
                    }
                }
            }
            for (s in servers) { s.soTimeout = 1; assertTrue("one connection too many", runCatching { s.accept() }.exceptionOrNull() is java.net.SocketTimeoutException) }
            p.destroy()
            assertTrue("SIGTERM does not end it", p.waitFor(Cores.GRACE_MS, TimeUnit.MILLISECONDS))
        } finally {
            p.destroyForcibly(); servers.forEach { it.close() }
        }
    }

    private fun connect(auth: SocksAuth, port: Int): Socket {
        val end = System.nanoTime() + 10_000_000_000L
        while (true) {
            val s = Socket()
            try { s.connect(InetSocketAddress(auth.host, port), 300); s.soTimeout = 5_000; return s } catch (e: java.io.IOException) {
                s.close(); if (System.nanoTime() > end) throw e
                Thread.sleep(20)   // the port is not open yet
            }
        }
    }

    private fun socks(auth: SocksAuth, port: Int, pass: String) = connect(auth, port).use { socks(it, pass) }

    /** the answer of the SOCKS port to a name and a password */
    private fun socks(s: Socket, pass: String): ByteArray {
        val i = java.io.DataInputStream(s.getInputStream())
        s.getOutputStream().write(byteArrayOf(5, 1, 2)); i.readFully(ByteArray(2))
        s.getOutputStream().write(byteArrayOf(1, 4) + "user".toByteArray() + byteArrayOf(pass.length.toByte()) + pass.toByteArray())
        return ByteArray(2).also { i.readFully(it) }
    }

    /** a core built without cgo cannot ask Android for a name: it is given the DNS servers of the real network, never those of a VPN */
    @Test
    fun the_core_is_told_the_dns_servers_of_the_phones_network() {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val net = cm.allNetworks.first { n -> cm.getNetworkCapabilities(n) != null }
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(net, caps)
        fun servers(vararg of: InetAddress) = shadowOf(cm).setLinkProperties(net, LinkProperties().apply { setDnsServers(of.toList()) })
        fun ip(s: String) = InetAddress.getByName(s)
        servers(ip("192.0.2.1"), ip("2001:db8::1"))
        fun dns() = Cores.command(app, listOf("x")).environment()["KANKI_DNS"]
        assertEquals("192.0.2.1,2001:db8:0:0:0:0:0:1", dns())
        // Android names the network card in an address of it («…%wlan0»): the core gets the address alone, IPv4 first, and none it could not reach
        fun zoned(s: String) = java.net.Inet6Address.getByAddress(null, ip(s).address, 7)
        assertTrue(zoned("2001:db8::1").hostAddress.orEmpty().endsWith("%7"))
        servers(zoned("2001:db8::1"), zoned("fe80::1"), ip("0.0.0.0"), ip("::"), ip("192.0.2.1"), ip("224.0.0.1"), ip("192.0.2.1"))
        assertEquals("192.0.2.1,2001:db8:0:0:0:0:0:1", dns())
        shadowOf(caps).addTransportType(android.net.NetworkCapabilities.TRANSPORT_VPN)
        assertEquals("", dns())
    }

    /** the core asks the app about its sockets only in a connection of the VPN: a probe before it has nobody to ask */
    @Test
    fun only_a_connection_tells_the_core_whom_to_ask() {
        assertNull(Cores.command(app, listOf("x")).environment()["KANKI_PROTECT"])
        assertEquals("/x/protect.sock", Cores.command(app, listOf("x"), "/x/protect.sock").environment()["KANKI_PROTECT"])
    }

    /** one entry the core cannot read cost the whole connection («exit 23»); now it costs that entry */
    @Test
    fun an_odd_dns_server_never_stops_the_core() {
        assumeTrue(RealCore.path != null)
        for (dns in listOf("192.0.2.1%rmnet0,2001:db8::1", "fe80::1%wlan0", "nonsense,,192.0.2.1", "%", "0.0.0.0")) {
            val p = ProcessBuilder(RealCore.path, "run", "-test", "-c", "stdin:").redirectErrorStream(true).apply { environment()["KANKI_DNS"] = dns }.start()
            p.outputStream.use { it.write(XrayCfg.config("vless://$id@$at?security=tls&sni=x.example&type=tcp#x", server, 1080, SocksAuth("user", "pass")).toByteArray()) }
            val said = p.inputStream.bufferedReader().readText()
            assertTrue(p.waitFor(10, TimeUnit.SECONDS))
            assertEquals("«$dns»: $said", 0, p.exitValue())
        }
    }
}
