package cafe.kankipro.vpn

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import java.net.URLConnection
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/** 1.57.10: the user's own place is asked outside the VPN, the exit inside it, and two services are asked at once */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)   // Conscrypt reads the insides of the JDK, which newer ones do not allow: the TLS here is the JDK's own
class GeoLookupTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val long = 60_000L

    // ------------------------------------------------------------------ the race

    private fun <T : Any> race(head: Long, limit: Long, first: suspend () -> T?, second: suspend () -> T?): T? = runBlocking { GeoLookup.race(head, limit, first, second) }

    @Test
    fun a_quick_first_answer_leaves_the_second_unasked() {
        assertEquals("a", race(long, long, { "a" }, { error("asked") }))
    }

    @Test
    fun a_first_that_fails_does_not_hold_the_second_for_its_head_start() {
        val t0 = System.nanoTime()
        assertEquals("b", race(long, long, { null }, { "b" }))
        assertTrue((System.nanoTime() - t0) / 1_000_000 < long / 4)
        assertNull("neither knows", race<String>(long, long, { null }, { null }))
    }

    @Test
    fun a_slow_first_is_overtaken_and_let_go() {
        var ended = false
        assertEquals("b", race(1, long, { try { awaitCancellation() } finally { ended = true } }, { "b" }))
        assertTrue("the slower one goes on for nothing", ended)
    }

    @Test
    fun a_second_that_fails_leaves_the_first_its_time() {
        val failed = CompletableDeferred<Unit>()
        assertEquals("a", race(1, long, { failed.await(); "a" }, { failed.complete(Unit); null }))
    }

    @Test
    fun nobody_waits_past_the_deadline() {
        assertNull(race<String>(1, 60, { awaitCancellation() }, { awaitCancellation() }))
    }

    /** a connect that hangs in the system: the caller goes on at once, the thread behind it is woken and its connection closed */
    @Test
    fun a_stuck_request_never_holds_its_caller() = runBlocking {
        val began = CountDownLatch(1)
        val woken = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val job = launch(Dispatchers.Default) {
            GeoLookup.blocking({ stopped.countDown() }) {
                began.countDown()
                try { CountDownLatch(1).await() } catch (e: InterruptedException) { woken.countDown() }
            }
        }
        assertTrue(began.await(10, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertTrue(woken.await(10, TimeUnit.SECONDS) && stopped.await(10, TimeUnit.SECONDS))
    }

    // ------------------------------------------------------------------ which network, which sockets

    /** the lookup services as every network of the phone reaches them */
    @Implements(Network::class)
    class Services : ShadowNetwork() {
        @Implementation
        @Suppress("unused")
        fun openConnection(url: URL): URLConnection = Answer(url).also { asked.add(netId to it) }

        class Answer(url: URL) : HttpsURLConnection(url) {
            override fun getResponseCode() = if (url.host in down) 503 else 200
            override fun getInputStream() = (if (url.host == "ipinfo.io") """{"loc":"50.1,8.7","country":"DE","city":"A"}""" else """{"latitude":"41","longitude":"29","country_code":"TR","city":"B"}""").byteInputStream()
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getCipherSuite() = ""
            override fun getLocalCertificates() = null
            override fun getServerCertificates() = emptyArray<java.security.cert.Certificate>()
        }

        companion object {
            val asked = CopyOnWriteArrayList<Pair<Int, Answer>>()
            @Volatile var down = emptySet<String>()
        }
    }

    /** the phone's networks are exactly these, in the order the system lists them */
    private fun networks(vararg nets: Triple<Int, Int, Boolean>) {
        val cm = shadowOf(app.getSystemService(ConnectivityManager::class.java))
        cm.clearAllNetworks()
        for ((id, transport, validated) in nets) {
            val net = ShadowNetwork.newInstance(id)
            val caps = ShadowNetworkCapabilities.newInstance()
            shadowOf(caps).run {
                addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                if (validated) addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                addTransportType(transport)
            }
            @Suppress("DEPRECATION")
            val info = org.robolectric.shadows.ShadowNetworkInfo.newInstance(android.net.NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true, true)
            cm.addNetwork(net, info)
            cm.setNetworkCapabilities(net, caps)
        }
        Services.asked.clear()
        Services.down = emptySet()
    }

    private fun <T> withVpnUp(block: () -> T): T {
        val svc = Robolectric.buildService(KankiHyService::class.java).create().get()
        val tun = KankiHyService::class.java.getDeclaredField("tun").apply { isAccessible = true }
        val pipe = ParcelFileDescriptor.createPipe()
        tun.set(svc, pipe[0])
        try { return block() } finally { tun.set(svc, null); pipe.forEach { it.close() } }
    }

    private val cell = Triple(101, NetworkCapabilities.TRANSPORT_CELLULAR, true)
    private val wifi = Triple(102, NetworkCapabilities.TRANSPORT_WIFI, true)
    private val vpn = Triple(103, NetworkCapabilities.TRANSPORT_VPN, true)

    /** mobile data stays on beside Wi-Fi: the first of the list is not the one the phone uses */
    @Test
    @Config(shadows = [Services::class])
    fun the_users_place_is_asked_over_the_network_the_phone_uses_and_outside_our_vpn() {
        networks(cell, wifi, vpn)
        val hit = withVpnUp { runBlocking { GeoLookup.lookupSelf(app) } }
        assertEquals(GeoHit(Geo(50.1, 8.7), "DE", "A"), hit)
        val (net, c) = Services.asked.first()
        assertEquals(102 to "ipinfo.io", net to c.url.host)
        assertTrue("its sockets are kept out of the VPN", c.sslSocketFactory is OutsideSockets)
        // Wi-Fi without internet: mobile data carries everything, so the question goes there too
        networks(wifi.copy(third = false), cell)
        runBlocking { GeoLookup.lookupSelf(app) }
        assertEquals(101, Services.asked.first().first)
        assertFalse("no VPN, nothing to stay out of", Services.asked.first().second.sslSocketFactory is OutsideSockets)
        // only our VPN is left: a plain question would tell the country of the server, not of the user
        networks(vpn)
        assertNull(runBlocking { GeoLookup.lookupSelf(app) })
        assertEquals(0, Services.asked.size)
    }

    /** the exit has to go through the VPN: a socket kept out of it would show the user's own country as the server's */
    @Test
    @Config(shadows = [Services::class])
    fun the_exit_is_asked_inside_the_vpn_and_the_other_service_steps_in() {
        networks(cell, wifi, vpn)
        Services.down = setOf("ipinfo.io")
        assertEquals("TR", withVpnUp { runBlocking { GeoLookup.lookupExit(app) } }?.iso)
        assertEquals(listOf(103 to "ipinfo.io", 103 to "get.geojs.io"), Services.asked.map { (n, c) -> n to c.url.host })
        assertTrue(Services.asked.none { (_, c) -> c.sslSocketFactory is OutsideSockets })
        networks(cell, wifi)
        assertNull("no VPN, no exit", runBlocking { GeoLookup.lookupExit(app) })
    }

    // ------------------------------------------------------------------ the TLS sockets

    /** a certificate for [name] that nobody but [trusting] knows, made by the JDK the tests run on */
    private class Site(dir: File, name: String) : java.io.Closeable {
        private val pass = "changeit"
        private val keys: KeyStore
        val trusting: SSLSocketFactory
        private val srv: javax.net.ssl.SSLServerSocket
        val url: URL

        init {
            val file = File(dir, "$name.p12")
            val p = ProcessBuilder(
                File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-alias", "a", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=$name",
                "-ext", "san=dns:$name", "-validity", "2", "-storetype", "PKCS12", "-keystore", file.path, "-storepass", pass,
            ).redirectErrorStream(true).start()
            val said = p.inputStream.bufferedReader().readText()
            assertEquals(said, 0, p.waitFor())
            keys = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, pass.toCharArray()) } }
            val own = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, pass.toCharArray()) }
            val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
            val tls = SSLContext.getInstance("TLS").apply { init(own.keyManagers, trust.trustManagers, null) }
            trusting = tls.socketFactory
            srv = tls.serverSocketFactory.createServerSocket(0, 5, InetAddress.getByName("127.0.0.1")) as javax.net.ssl.SSLServerSocket
            url = URL("https://localhost:${srv.localPort}/")
            thread(isDaemon = true) {
                while (!srv.isClosed) {
                    val s = try { srv.accept() } catch (e: IOException) { break }
                    try {
                        s.use {
                            val lines = it.getInputStream().bufferedReader()
                            while (lines.readLine().orEmpty().isNotEmpty()) Unit
                            it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nhi".toByteArray())
                        }
                    } catch (e: IOException) {
                        // the client refused the certificate: this exchange is over
                        Thread.interrupted()
                    }
                }
            }
        }

        override fun close() = srv.close()
    }

    /** a real HTTPS request: every socket passes first, unconnected ones before they connect, and the system's own checks all stay */
    @Test
    fun a_request_outside_the_vpn_is_still_a_checked_one() {
        val dir = kotlin.io.path.createTempDirectory("kanki").toFile()
        try {
            val passed = mutableListOf<Socket>()
            fun ask(site: Site, factory: SSLSocketFactory, pass: (Socket) -> Unit = { passed.add(it) }) =
                GeoLookup.body((site.url.openConnection(java.net.Proxy.NO_PROXY) as HttpsURLConnection).apply { sslSocketFactory = OutsideSockets(factory, pass) })
            Site(dir, "localhost").use { site ->
                assertEquals("hi", ask(site, site.trusting))
                assertTrue(passed.isNotEmpty())
                assertThrows("a certificate the system does not know", SSLException::class.java) { ask(site, SSLContext.getDefault().socketFactory) }
                assertThrows("a socket that cannot leave the VPN is not used", IOException::class.java) { ask(site, site.trusting) { throw IOException("refused") } }
            }
            Site(dir, "other.example").use { site -> assertThrows("a certificate of another name", IOException::class.java) { ask(site, site.trusting) } }
        } finally {
            dir.deleteRecursively()
        }
    }

    /** whichever way the HTTP client asks for its socket, it passes before it connects; one that is refused is closed */
    @Test
    fun no_way_to_a_socket_goes_around_the_check() {
        class Plain : SSLSocketFactory() {
            val made = mutableListOf<Socket>()
            override fun createSocket(): Socket = Socket().also { made.add(it) }
            override fun createSocket(s: Socket, host: String?, port: Int, autoClose: Boolean): Socket = s
            override fun createSocket(host: String?, port: Int): Socket = error("connected before it passed")
            override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = error("connected before it passed")
            override fun createSocket(host: InetAddress?, port: Int): Socket = error("connected before it passed")
            override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = error("connected before it passed")
            override fun getDefaultCipherSuites() = emptyArray<String>()
            override fun getSupportedCipherSuites() = emptyArray<String>()
        }
        val lo = InetAddress.getByName("127.0.0.1")
        java.net.ServerSocket(0, 20, lo).use { srv ->
            val ways: List<Pair<Boolean, (SSLSocketFactory) -> Socket>> = listOf(
                false to { f -> f.createSocket() },
                true to { f -> f.createSocket("127.0.0.1", srv.localPort) },
                true to { f -> f.createSocket(lo, srv.localPort) },
                true to { f -> f.createSocket("127.0.0.1", srv.localPort, lo, 0) },
                true to { f -> f.createSocket(lo, srv.localPort, lo, 0) },
                true to { f -> f.createSocket(Socket(lo, srv.localPort), "x.example", 443, true) },
            )
            for ((n, way) in ways.withIndex()) {
                val before = mutableListOf<Boolean>()
                way.second(OutsideSockets(Plain()) { before.add(it.isConnected) }).use { assertEquals("way $n", way.first, it.isConnected) }
                assertEquals("way $n", listOf(n == ways.lastIndex), before)
                val plain = Plain()
                assertThrows("way $n", IOException::class.java) { way.second(OutsideSockets(plain) { throw IOException("refused") }) }
                assertTrue("way $n", plain.made.all { it.isClosed })
            }
        }
    }
}
