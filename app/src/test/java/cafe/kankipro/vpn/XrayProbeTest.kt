package cafe.kankipro.vpn

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/** 1.56: the real ping of Xray and Hysteria2 through a core of its own, with a process that behaves like the core ([FakeCore]) */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class XrayProbeTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val uuid = "11111111-2222-3333-4444-555555555555"
    private fun b64(s: String) = java.util.Base64.getEncoder().encodeToString(s.toByteArray())
    private var core: FakeCore? = null

    @After fun down() { core?.close(); HyEngine.down(app) }

    private fun core(page: (String) -> Page = { Page.ANSWERS }) = FakeCore(app, page).also { core = it }

    private fun vless(host: String) = "vless://$uuid@$host:443?security=tls&type=tcp#x"
    private fun trojan(host: String, pass: String = "secret-pw") = "trojan://$pass@$host:443?security=tls#x"

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done()) { assertTrue("waited too long: $what", System.nanoTime() < end); Thread.sleep(5) }
    }

    /** every result of a run, as it came; the names ip-N.test are 203.0.113.N and nothing else is known */
    private fun measure(targets: List<Pair<String, String>>, stop: () -> Boolean = { false }): Map<String, Long?> {
        val got = LinkedHashMap<String, Long?>()
        runBlocking {
            XrayProbe.run(app, targets.map { XrayProbe.Target(it.first, it.second) }, stop, gapMs = 1, lookup = { h ->
                Regex("ip-(\\d+)\\.test").matchEntire(h)?.let { InetAddress.getByName("203.0.113.${it.groupValues[1]}") }
            }) { k, ms -> synchronized(got) { assertFalse("$k twice", k in got); got[k] = ms } }
        }
        return got
    }

    private fun everything(): Set<String> = app.dataDir.walkTopDown().filter { it.isFile }.map { it.path }.toSet()

    @Test
    fun one_core_measures_every_protocol_and_a_bad_link_only_loses_itself() {
        val c = core { if (it.endsWith(".6")) Page.SILENT else Page.ANSWERS }
        val before = everything()
        val got = measure(
            listOf(
                "vless" to vless("ip-1.test"),
                "vmess" to "vmess://" + b64("""{"v":"2","add":"ip-2.test","port":"443","id":"$uuid","aid":"0","net":"tcp","type":"none","tls":"tls"}"""),
                "trojan" to trojan("ip-3.test"),
                "ss" to "ss://" + b64("aes-256-gcm:secret-pw") + "@ip-4.test:8388#x",
                "hy2" to "hysteria2://secret-pw@ip-5.test:443/?sni=a.example&obfs=salamander&obfs-password=ob",
                "nonsense" to "vless://@:0",
                "nowhere" to vless("no-such-name.test"),
            ),
        )
        assertEquals(setOf("vless", "vmess", "trojan", "ss", "hy2", "nonsense", "nowhere"), got.keys)
        for (k in listOf("vless", "vmess", "trojan", "ss", "hy2")) assertTrue("$k ${got[k]}", (got[k] ?: 0L) >= 20L)
        assertNull(got["nonsense"])
        assertNull("a name that does not resolve", got["nowhere"])
        // one core, one random address and login, one port and one way out for each config, nothing sniffed or logged
        assertEquals(1, c.configs.size)
        assertEquals("the config is never an argument", listOf("run -c stdin:"), c.starts.map { it.substringAfter(" ") })
        val j = c.configs.single()
        assertEquals("the core refuses a config with any other part", setOf("log", "inbounds", "outbounds", "routing"), j.keys().asSequence().toSet())
        assertEquals("none", j.getJSONObject("log").getString("access"))
        assertEquals("error", j.getJSONObject("log").getString("loglevel"))
        val ins = j.getJSONArray("inbounds").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        assertEquals((0..4).map { "in-$it" }, ins.map { it.getString("tag") })
        val host = ins.map { it.getString("listen") }.distinct().single()
        assertTrue(host, host.startsWith("127.") && host != "127.0.0.1")
        assertEquals(5, ins.map { it.getInt("port") }.distinct().size)
        for (i in ins) {
            assertEquals("password", i.getJSONObject("settings").getString("auth"))
            assertFalse(i.getJSONObject("settings").getBoolean("udp"))
            assertFalse(i.getJSONObject("sniffing").getBoolean("enabled"))
        }
        val outs = j.getJSONArray("outbounds").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        assertEquals((0..4).map { "out-$it" }, outs.map { it.getString("tag") })
        assertEquals(listOf("vless", "vmess", "trojan", "shadowsocks", "hysteria"), outs.map { it.getString("protocol") })
        outs.forEachIndexed { n, o -> assertTrue("the address, not the name: $o", "203.0.113.${n + 1}" in o.toString()) }
        val rules = j.getJSONObject("routing").getJSONArray("rules")
        assertEquals((0..4).map { "in-$it>out-$it" }, (0 until rules.length()).map { rules.getJSONObject(it) }.map { it.getJSONArray("inboundTag").getString(0) + ">" + it.getString("outboundTag") })
        // nothing stays: no file of the app, no core
        assertEquals(before, everything())
        waitFor("the core is gone") { c.pids.none { FakeCore.alive(it) } }
        // the next measurement has another address and login
        measure(listOf("vless" to vless("ip-1.test")))
        val again = c.configs.last().getJSONArray("inbounds").getJSONObject(0)
        assertNotEquals(host, again.getString("listen"))
        assertNotEquals(login(ins[0]), login(again))
    }

    /** a split link needs the addresses of both its servers; with one of them unknown it has no ping, and holds no other server */
    @Test
    fun a_link_of_two_servers_is_measured_with_both_addresses() {
        fun split(down: String) = "vless://$uuid@ip-1.test:443?type=xhttp&security=tls&extra=" +
            java.net.URLEncoder.encode("""{"downloadSettings":{"address":"$down","port":443,"network":"xhttp","security":"tls"}}""", "UTF-8")
        val c = core()
        val got = measure(listOf("split" to split("ip-2.test"), "lost" to split("no-such-name.test"), "plain" to vless("ip-3.test")))
        assertEquals(setOf("split", "lost", "plain"), got.keys)
        assertTrue("$got", (got["split"] ?: 0L) >= 20L && (got["plain"] ?: 0L) >= 20L)
        assertNull(got["lost"])
        val out = c.configs.single().getJSONArray("outbounds").getJSONObject(0)
        val down = out.getJSONObject("streamSettings").getJSONObject("xhttpSettings").getJSONObject("extra").getJSONObject("downloadSettings")
        assertEquals("203.0.113.1" to "203.0.113.2", out.getJSONObject("settings").getString("address") to down.getString("address"))
        assertEquals("ip-2.test", down.getJSONObject("tlsSettings").getString("serverName"))
    }

    private fun login(inbound: JSONObject) = inbound.getJSONObject("settings").getJSONArray("accounts").getJSONObject(0).toString()

    /** Xray does not start at all with one config it refuses: the others still get their ping */
    @Test
    fun a_config_the_core_refuses_is_found_and_the_rest_are_measured() {
        val c = core()
        val got = measure((1..5).map { "s$it" to trojan("ip-$it.test", if (it == 4) FakeCore.REFUSED else "secret-pw") })
        assertEquals((1..5).map { "s$it" }.toSet(), got.keys)
        assertEquals("only the bad one has no ping", setOf("s4"), got.filterValues { it == null }.keys)
        // 5 → 3 + 2 → 1 + 1: five starts, two of them refused on the way and one for the bad config itself
        assertEquals(5, c.starts.size)
        assertEquals(listOf(3, 1), c.configs.map { it.getJSONArray("inbounds").length() })
    }

    /** one name whose DNS is late: the servers whose address is known are measured at once, and the late one after them */
    @Test
    fun a_slow_name_holds_no_other_server() {
        val c = core()
        val healthy = setOf("a", "b")
        val measured = java.util.concurrent.CountDownLatch(healthy.size)
        val got = ConcurrentHashMap<String, Long>()
        runBlocking {
            val targets = listOf("late" to "ip-3.test", "a" to "ip-1.test", "b" to "ip-2.test").map { XrayProbe.Target(it.first, vless(it.second)) }
            XrayProbe.run(app, targets, { false }, gapMs = 1, lookup = { h ->
                // the late answer comes only when the others have their ping: waiting for it first would never get one
                val known = h != "ip-3.test" || measured.await(10, java.util.concurrent.TimeUnit.SECONDS)
                if (known) InetAddress.getByName("203.0.113." + h.filter { it.isDigit() }) else null
            }) { k, ms -> got[k] = ms ?: -1L; if (k in healthy) measured.countDown() }
        }
        assertEquals(setOf("a", "b", "late"), got.keys)
        for ((k, ms) in got) assertTrue("$k $ms", ms >= 20L)
        assertEquals("the late one in a round of its own", 2, c.configs.size)
    }

    /** connect or disconnect: the core of the measurement goes at once, and nothing is said about a server not measured to its end */
    @Test
    fun a_new_attempt_ends_the_core_at_once_and_reports_nothing_unfinished() {
        val c = core { if (it.endsWith(".1")) Page.ANSWERS else Page.SILENT }
        val stop = java.util.concurrent.atomic.AtomicBoolean()
        val got = ConcurrentHashMap<String, String>()
        runBlocking {
            val job = async(Dispatchers.IO) {
                XrayProbe.run(app, (1..4).map { XrayProbe.Target("s$it", trojan("203.0.113.$it")) }, stop::get, gapMs = 1) { k, ms -> got[k] = "$ms" }
            }
            waitFor("the servers are asked") { got.size == 1 && c.asked >= 4 }
            val t0 = System.nanoTime()
            stop.set(true)
            XrayProbe.cancelAll()
            job.await()
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertTrue("$ms ms", ms < 2_000)
        }
        assertEquals(setOf("s1"), got.keys.toSet())
        waitFor("no orphan") { c.pids.none { FakeCore.alive(it) } }
        // a run asked for after the new attempt began starts nothing
        val starts = c.starts.size
        assertEquals(emptyMap<String, Long?>(), measure(listOf("s1" to trojan("ip-1.test"))) { true })
        assertEquals(starts, c.starts.size)
    }

    /** the caller's own cancellation (the first good server is enough) ends the core too */
    @Test
    fun a_cancelled_measurement_leaves_no_core() {
        val c = core { Page.SILENT }
        runBlocking {
            val job = async(Dispatchers.IO) { XrayProbe.run(app, listOf(XrayProbe.Target("s", trojan("203.0.113.1"))), { false }) { _, _ -> } }
            waitFor("the server is asked") { c.asked == 1 }
            val t0 = System.nanoTime()
            job.cancel(); job.join()
            assertTrue((System.nanoTime() - t0) / 1_000_000 < 2_000)
        }
        waitFor("no orphan") { c.pids.none { FakeCore.alive(it) } }
    }

    /** through the VPN that is on, every server would get the ping of the connected one */
    @Test
    fun it_never_runs_while_the_vpn_is_on() {
        val c = core()
        HyEngine.state = HyEngine.UP
        assertEquals(emptyMap<String, Long?>(), measure(listOf("s1" to trojan("ip-1.test"))))
        assertTrue(c.starts.isEmpty())
    }

    /** a phone without the core (or a core that cannot start) says nothing about the servers */
    @Test
    fun a_missing_core_marks_no_server() {
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path
        assertEquals(emptyMap<String, Long?>(), measure(listOf("s1" to trojan("ip-1.test"))))
    }
}
