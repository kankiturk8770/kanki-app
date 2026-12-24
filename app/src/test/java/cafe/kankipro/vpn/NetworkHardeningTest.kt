package cafe.kankipro.vpn

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** 1.55: nothing waits past its own deadline, the server's address follows the network, and tun2socks' file never stays behind */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NetworkHardeningTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private fun ip(s: String): InetAddress = InetAddress.getByName(s)
    private fun <T> timed(block: () -> T): Pair<T, Long> { val t0 = System.nanoTime(); val r = block(); return r to (System.nanoTime() - t0) / 1_000_000 }

    /** a dead tunnel: getaddrinfo keeps its thread for half a minute whatever the caller wants */
    @Test
    fun a_lookup_that_hangs_never_holds_the_caller() {
        val hang = CountDownLatch(1)
        val held = AtomicInteger()
        try {
            val (none, ms) = timed { Lookup.all("stuck.example", 200, stuck(hang, held)) }
            assertNull(none)
            assertTrue("$ms ms", ms < 1_500)
            // more of them than there are threads: answered «no» at once, never a pile of threads
            holdEveryThread(hang, held)
            val (_, full) = timed { Lookup.all("stuck.example", 5_000, stuck(hang)) }
            assertTrue("$full ms", full < 1_500)
        } finally {
            hang.countDown()
        }
        assertNull(Lookup.all("x.example", 500) { throw java.net.UnknownHostException(it) })
        assertNull("no time left", Lookup.all("x.example", 0))
        assertEquals("203.0.113.1", Lookup.best(listOf(ip("2001:db8::1"), ip("203.0.113.1"))).hostAddress)
    }

    /** a lookup deaf to interrupts, as getaddrinfo is, until [hang] opens; [held] counts the threads it really took */
    private fun stuck(hang: CountDownLatch, held: AtomicInteger = AtomicInteger()) = { _: String ->
        held.incrementAndGet()
        while (hang.count > 0L) try { hang.await() } catch (e: InterruptedException) { Thread.interrupted() }
        arrayOf(ip("203.0.113.1"))
    }

    /** a question that ran out of time before its thread began holds nothing: on a busy machine asking [Lookup.THREADS] times is not enough */
    private fun holdEveryThread(hang: CountDownLatch, held: AtomicInteger = AtomicInteger()) {
        val end = System.nanoTime() + 10_000_000_000L
        while (held.get() < Lookup.THREADS && System.nanoTime() < end) Lookup.all("stuck.example", 5, stuck(hang, held))
        assertEquals(Lookup.THREADS, held.get())
    }

    /** four dead servers of an automatic connect leave eight lookups behind them: the fifth, healthy one must still get its answer */
    @Test
    fun dead_candidates_never_starve_the_next_healthy_one() {
        val hang = CountDownLatch(1)
        try {
            repeat(4 * 2) { Lookup.all("stuck.example", 20, stuck(hang)) }
            assertEquals(listOf(ip("203.0.113.5")), Lookup.all("healthy.example", 3_000) { arrayOf(ip("203.0.113.5")) })
        } finally {
            hang.countDown()
        }
    }

    /** the server's address before the VPN is up: a DNS that never answers holds the connect for its deadlines only, and a cancel ends it */
    @Test
    fun the_server_address_has_a_deadline_and_can_be_cancelled() {
        val hang = CountDownLatch(1)
        val asks = AtomicInteger()
        try {
            val (none, ms) = timed { Lookup.server("stuck.example", 100, { false }) { h -> asks.incrementAndGet(); stuck(hang)(h) } }
            assertNull(none)
            assertEquals("three tries", 3, asks.get())
            assertTrue("$ms ms", ms < 5_000)
            asks.set(0)
            assertNull(Lookup.server("stuck.example", 100, { asks.get() > 0 }) { h -> asks.incrementAndGet(); stuck(hang)(h) })
            assertEquals("cancelled after the first try", 1, asks.get())
        } finally {
            hang.countDown()
        }
        asks.set(0)
        val second = Lookup.server("late.example", 2_000, { false }) { h ->
            if (asks.incrementAndGet() == 1) throw java.net.UnknownHostException(h)
            arrayOf(ip("2001:db8::1"), ip("203.0.113.5"))
        }
        assertEquals("a network that has just come up answers on the second try", ip("203.0.113.5"), second)
    }

    /** the core's proxy: [answer] says which name gets its page. Returns the names asked and the HTTP requests of each connection */
    private class FakeProxy(private val answer: (String) -> Boolean) : java.io.Closeable {
        val names = java.util.concurrent.CopyOnWriteArrayList<String>()
        val requests = AtomicInteger()
        private val srv = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        val socks = LocalSocks(SocksAuth("u", "p"), srv.localPort)

        init {
            thread(isDaemon = true) {
                while (!srv.isClosed) {
                    val s = try { srv.accept() } catch (e: java.io.IOException) { break }
                    // an accept() that was already waiting still hands over one connection after close(): a proxy that is gone answers nobody
                    s.use { if (!srv.isClosed) serve(it) }
                }
            }
        }

        private fun serve(s: java.net.Socket) = try {
            val i = DataInputStream(s.getInputStream())
            val o = s.getOutputStream()
            fun str(n: Int) = String(ByteArray(n).also { i.readFully(it) })
            i.readFully(ByteArray(3)); o.write(byteArrayOf(5, 2))
            i.read(); str(i.read()); str(i.read()); o.write(byteArrayOf(1, 0))
            val type = ByteArray(4).also { i.readFully(it) }[3].toInt()
            val host = str(i.read()); i.readUnsignedShort()
            names.add("$type $host")
            if (!answer(host)) o.write(byteArrayOf(5, 4, 0, 1, 0, 0, 0, 0, 0, 0))
            else {
                o.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                val lines = i.bufferedReader()
                while (true) {
                    var line = lines.readLine() ?: break
                    requests.incrementAndGet()
                    while (line.isNotEmpty()) line = lines.readLine() ?: break
                    o.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n".toByteArray()); o.flush()
                }
            }
        } catch (e: java.io.IOException) {
            // the app closed its side: the end of this exchange
            Thread.interrupted()
        }

        override fun close() = srv.close()
    }

    private fun <T> through(p: LocalSocks?, block: () -> T): T {
        HyEngine.socks = p
        try { return block() } finally { HyEngine.socks = null }
    }

    /** Xray and Hysteria2: the short checks ask the core's proxy by name, with one request, and need no lookup thread at all */
    @Test
    fun the_health_checks_use_the_proxy_and_no_lookup() {
        val hang = CountDownLatch(1)
        FakeProxy { true }.use { px ->
            try {
                holdEveryThread(hang)
                assertNull("every lookup thread is busy", Lookup.all("x.example", 1_000) { arrayOf(ip("203.0.113.5")) })
                through(px.socks) { assertTrue(RealPing.alive()) }
                assertEquals(listOf("3 www.gstatic.com"), px.names.toList())
                assertEquals("one request is enough to know it is alive", 1, px.requests.get())
            } finally {
                hang.countDown()
            }
        }
        FakeProxy { false }.use { dead ->
            val (alive, ms) = timed { through(dead.socks) { RealPing.alive() } }
            assertFalse(alive)
            assertEquals("both pages were tried, twice", listOf("3 www.gstatic.com", "3 cp.cloudflare.com").let { it + it }, dead.names.toList())
            assertTrue("a tunnel that refuses at once is known to be dead at once: $ms", ms < RealPing.ALIVE_MS / 2)
        }
    }

    /** a slow line: opening the way to the server alone takes seconds. A request is never cut to begin again from nothing */
    @Test
    fun a_slow_answer_is_an_answer() {
        FakeSocks(SocksAuth("u", "p"), delayMs = 5_500).use { slow -> through(slow.socks) { assertTrue("a healthy tunnel called dead", RealPing.alive()) } }
        FakeSocks(SocksAuth("u", "p"), page = Page.SILENT).use { silent ->
            through(silent.socks) {
                val (dead, ms) = timed { RealPing.alive(limitMs = 900) }
                assertFalse(dead)
                assertTrue("bounded: $ms", ms in 850..2_000)
                val gone = System.nanoTime() + 300_000_000L
                val (_, stopped) = timed { RealPing.alive(stop = { System.nanoTime() > gone }) }
                assertTrue("Disconnect ends it at once: $stopped", stopped < 2_000)
            }
        }
    }

    /** a core that died has no answer: its restart begins at once, not after two pages ran out of time */
    @Test
    fun a_dead_core_is_never_asked() {
        val svc = org.robolectric.Robolectric.buildService(KankiHyService::class.java).create().get()
        val core = KankiHyService::class.java.getDeclaredField("proc").apply { isAccessible = true }
        val alive = KankiHyService::class.java.getDeclaredMethod("alive", Int::class.java).apply { isAccessible = true }
        val p = ProcessBuilder("sleep", "60").start()
        try {
            FakeProxy { true }.use { px ->
                through(px.socks) {
                    core.set(svc, p)
                    HyEngine.state = HyEngine.UP
                    assertEquals(true, alive.invoke(svc, 0))
                    assertEquals(1, px.names.size)
                    p.destroyForcibly().waitFor()
                    assertEquals(false, alive.invoke(svc, 0))
                    assertEquals("not asked again", 1, px.names.size)
                }
            }
        } finally {
            p.destroyForcibly()
            core.set(svc, null)
            HyEngine.state = HyEngine.IDLE
        }
    }

    /** traffic flows but the ping stayed «--»: one of the two pages can be closed in the server's country, and a failed sample erased the number */
    @Test
    fun the_live_ping_finds_the_page_that_answers_and_keeps_its_number() = kotlinx.coroutines.runBlocking {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val s = AppState.from(app)
        s.vstate = VState.ON
        FakeProxy { it == "cp.cloudflare.com" }.use { px ->
            HyEngine.socks = px.socks
            s.samplePing()
            assertNotNull("the second page answered", s.ping)
            px.names.clear()
            s.samplePing()
            assertEquals("and is asked first from now on", listOf("3 cp.cloudflare.com"), px.names.toList())
        }
        // the proxy is gone: no answer, and the number on the screen stays
        s.ping = 61
        s.samplePing(); s.measurePing()
        assertEquals(61L, s.ping)
        HyEngine.socks = null
        s.vstate = VState.OFF
    }

    /**
     * the live ping of Xray and Hysteria2 through the core's own proxy: the name goes to the server as it is (SOCKS5 type 3), with this
     * connection's password, and one deadline covers everything
     */
    @Test
    fun the_ping_gives_the_proxy_the_name_and_asks_no_dns() {
        val auth = SocksAuth("user1", "pass1")
        val seen = AtomicReference("")
        ServerSocket(0, 5, ip("127.0.0.1")).use { srv ->
            thread(isDaemon = true) {
                srv.accept().use { s ->
                    val i = DataInputStream(s.getInputStream())
                    val o = s.getOutputStream()
                    fun str(n: Int) = String(ByteArray(n).also { i.readFully(it) })
                    assertEquals(listOf(5, 1, 2), List(3) { i.read() })
                    o.write(byteArrayOf(5, 2))
                    i.read(); val u = str(i.read()); val p = str(i.read())
                    o.write(byteArrayOf(1, 0))
                    val head = List(4) { i.read() }
                    val host = str(i.read())
                    seen.set("$u/$p ${head.joinToString(",")} $host:${i.readUnsignedShort()}")
                    o.write(byteArrayOf(5, 0, 0, 3, 4) + "name".toByteArray() + byteArrayOf(0, 0))   // the reply's own address is a name too
                    val lines = s.getInputStream().bufferedReader()
                    repeat(2) {
                        while (lines.readLine().orEmpty().isNotEmpty()) Unit
                        Thread.sleep(if (it == 0) 5 else 60)
                        o.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n".toByteArray()); o.flush()
                    }
                }
            }
            // a name that no DNS on earth knows: asked on the phone it could never have got this far
            val ms = RealPing.proxied("http://only-the-server-knows.invalid/generate_204", 5_000, LocalSocks(auth, srv.localPort))
            assertEquals("user1/pass1 5,1,0,3 only-the-server-knows.invalid:80", seen.get())
            assertTrue("one round trip of the second request: $ms", ms != null && ms in 55..2_000)
        }
        assertNull("no proxy, no ping", RealPing.proxied(via = null))
    }

    @Test
    fun a_silent_or_refusing_proxy_ends_at_the_deadline() {
        ServerSocket(0, 5, ip("127.0.0.1")).use { silent ->
            val (r, ms) = timed { RealPing.proxied(timeoutMs = 300, via = LocalSocks(SocksAuth("u", "p"), silent.localPort)) }
            assertNull(r)
            assertTrue("$ms ms", ms in 200..1_500)
        }
        ServerSocket(0, 5, ip("127.0.0.1")).use { srv ->
            thread(isDaemon = true) {
                srv.accept().use { s -> s.getInputStream().read(ByteArray(3)); s.getOutputStream().write(byteArrayOf(5, 0xff.toByte())); s.getInputStream().read() }
            }
            assertNull(RealPing.proxied(timeoutMs = 2_000, via = LocalSocks(SocksAuth("u", "p"), srv.localPort)))
        }
    }

    /** Wi-Fi to mobile data: the server's name can lead to another address there, and the VPN's routes must leave that one out */
    @Test
    fun the_vpn_is_rebuilt_only_for_a_server_that_really_moved() {
        val used = ip("203.0.113.9")
        assertNull("the same", movedAddress(used, listOf(used)))
        assertNull("one of several, in another order", movedAddress(used, listOf(ip("198.51.100.1"), used)))
        assertEquals(ip("198.51.100.7"), movedAddress(used, listOf(ip("2001:db8::1"), ip("198.51.100.7"))))
        // a filtered name answers with a private address (10.10.34.35 …), a Wi-Fi login page with its own: that is not the server
        for (trap in listOf("10.10.34.35", "192.168.1.1", "127.0.0.1", "0.0.0.0")) assertNull(trap, movedAddress(used, listOf(ip(trap))))
        assertEquals(ip("198.51.100.7"), movedAddress(used, listOf(ip("10.10.34.35"), ip("198.51.100.7"))))
        assertEquals("a server on the user's own network", ip("192.168.1.8"), movedAddress(ip("192.168.1.7"), listOf(ip("192.168.1.8"))))
        assertNull(movedAddress(used, emptyList()))
        for (lit in listOf("203.0.113.9", "2001:db8::1")) assertTrue(lit, isIpLiteral(lit))
        for (name in listOf("de.example.com", "1.de.example.com", "")) assertFalse(name, isIpLiteral(name))
        // and the new address is outside every route of the new card
        val out = routesExcluding(ip("198.51.100.7").address)
        fun num(a: InetAddress) = a.address.fold(0L) { n, b -> (n shl 8) or (b.toLong() and 0xff) }
        fun covered(a: String) = out.any { (net, len) -> (num(ip(net)) xor num(ip(a))) shr (32 - len) == 0L }
        assertFalse(covered("198.51.100.7"))
        assertTrue(covered("203.0.113.9") && covered("198.51.100.6"))
    }

    @Test
    fun tun2socks_settings_are_one_file_per_run() {
        val socks = LocalSocks(SocksAuth("ku", "kp", "127.4.5.6"), 40123)
        java.io.File(app.filesDir, "hev.yaml").writeText("left by 1.54")
        val a = HevConfig.write(app, 8500, socks)
        assertFalse(java.io.File(app.filesDir, "hev.yaml").exists())
        for (line in listOf("mtu: 8500", "port: 40123", "address: 127.4.5.6", "username: 'ku'", "password: 'kp'")) assertTrue(line, line in a.readText())
        assertTrue("each new connection waits 2 x 200 ms on the phone itself", "\n  pipeline: true\n" in a.readText().substringAfter("socks5:").substringBefore("misc:"))
        val b = HevConfig.write(app, 8500, socks)
        assertTrue("a name of its own", a.name != b.name)
        assertEquals("the one before is gone", listOf(b), HevConfig.files(app.noBackupFilesDir))
        assertEquals(app.noBackupFilesDir, b.parentFile)
        HevConfig.clear(app)
        assertTrue(HevConfig.files(app.noBackupFilesDir).isEmpty())
    }

    /** Android (Always-On, the VPN settings) must reach the service, and no other app can: BIND_VPN_SERVICE is the system's own signature */
    @Test
    fun only_the_system_can_bind_the_vpn_service() {
        val i = app.packageManager.getServiceInfo(android.content.ComponentName(app, KankiHyService::class.java), 0)
        assertTrue(i.exported)
        assertEquals(android.Manifest.permission.BIND_VPN_SERVICE, i.permission)
    }

    /** nothing to connect (or a disconnect that is just ending): the service takes its «connecting…» notice away and stops */
    @Test
    fun always_on_with_nothing_to_connect_leaves_no_notification() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val s = AppState.from(app)
        fun start(action: String?): org.robolectric.shadows.ShadowService {
            val c = org.robolectric.Robolectric.buildService(KankiHyService::class.java, action?.let { android.content.Intent(it) }).create().startCommand(0, 1)
            return org.robolectric.Shadows.shadowOf(c.get())
        }
        fun gone(what: String, sh: org.robolectric.shadows.ShadowService) {
            assertTrue(what, sh.isStoppedBySelf)
            assertTrue(what, sh.isForegroundStopped)
            assertTrue(what, sh.notificationShouldRemoved)
        }
        gone("no config", start(android.net.VpnService.SERVICE_INTERFACE))
        LastConfig.save(app, HyUri.wrap("hysteria2://secret@203.0.113.7:443/?sni=a.example#x"), "x", KMode.FILTER)
        s.vstate = VState.DISCONNECTING
        gone("a disconnect is finishing", start(android.net.VpnService.SERVICE_INTERFACE))
        gone("taken back before it started", start(KankiHyService.START))
        gone("no known action", start(null))
        s.vstate = VState.OFF
        val waits = start(android.net.VpnService.SERVICE_INTERFACE)
        assertFalse("a connection is on its way: the notice stays", waits.isStoppedBySelf)
        assertNotNull(waits.lastForegroundNotification)
        s.userDisconnect()
        HyEngine.down(app)
    }
}
