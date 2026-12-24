package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.concurrent.thread

/** 1.54: the one VPN service's parts: ending a core for certain, the network under the VPN */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EngineTest {
    @Test
    fun a_core_that_ignores_the_polite_stop_is_killed_and_the_next_one_waits_for_it() {
        val polite = ProcessBuilder("sleep", "30").start()
        assertTrue(Cores.end(polite))
        assertFalse(polite.isAlive)
        // a shell that ignores SIGTERM, like a core stuck in a syscall loop
        val stuck = ProcessBuilder("sh", "-c", "trap '' TERM; echo up; while :; do sleep 0.1; done").start()
        assertEquals("up", stuck.inputStream.bufferedReader().readLine())
        val t0 = System.nanoTime()
        Cores.stop(stuck)
        assertTrue("stop never holds the caller (the main thread)", (System.nanoTime() - t0) / 1_000_000 < 200)
        Cores.awaitGone()
        assertFalse("no core is left holding the port or the VPN card", stuck.isAlive)
        assertTrue((System.nanoTime() - t0) / 1_000_000 < Cores.GRACE_MS * 3)
    }

    /** two cores stopped one after the other: the wait covers both, not only the last one told to go */
    @Test
    fun every_core_told_to_stop_is_gone_before_the_next_starts() {
        val stuck = (1..2).map { ProcessBuilder("sh", "-c", "trap '' TERM; echo up; while :; do sleep 0.1; done").start() }
        stuck.forEach { assertEquals("up", it.inputStream.bufferedReader().readLine()) }
        stuck.forEach { Cores.stop(it) }
        Cores.awaitGone()
        assertTrue(stuck.none { it.isAlive })
        Cores.awaitGone()   // nothing left to wait for
    }

    /** a process no signal can end (stuck in the kernel) is never passed over: no second core on the same port and card */
    @Test
    fun a_core_that_cannot_be_killed_stops_the_next_one() {
        val gone = java.util.concurrent.CountDownLatch(1)
        val zombie = object : Process() {
            override fun getOutputStream() = java.io.ByteArrayOutputStream()
            override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int { gone.await(); return 0 }
            override fun waitFor(t: Long, u: java.util.concurrent.TimeUnit) = gone.await(t, u)
            override fun exitValue(): Int = if (gone.count == 0L) 0 else throw IllegalThreadStateException()
            override fun destroy() {}
            override fun destroyForcibly(): Process = this
            override fun isAlive() = gone.count > 0L
        }
        Cores.stop(zombie)
        try {
            Cores.awaitGone()
            org.junit.Assert.fail("a second core would have started")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("still running"))
        }
        gone.countDown()
        Cores.awaitGone()
    }

    /** the core before leaves in the very moment the next one looks whether it is gone: that never fails the new connection */
    @Test
    fun a_core_leaving_at_that_very_moment_never_fails_the_next_one() {
        class Quick : Process() {
            private val gone = java.util.concurrent.CountDownLatch(1)
            override fun getOutputStream() = java.io.ByteArrayOutputStream()
            override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int { gone.await(); return 0 }
            override fun waitFor(t: Long, u: java.util.concurrent.TimeUnit) = gone.await(t, u)
            override fun exitValue(): Int = if (gone.count == 0L) 0 else throw IllegalThreadStateException()
            override fun destroy() = gone.countDown()
            override fun isAlive() = gone.count > 0L
        }
        repeat(20_000) {
            Cores.stop(Quick())
            Cores.awaitGone()
        }
    }

    @Test
    fun the_vpn_sits_on_the_network_that_really_has_internet() {
        val wifi = NetFacts(true, 1)
        val data = NetFacts(true, 2)
        assertNull(bestNet(emptyMap<String, NetFacts>()))
        assertEquals("data", bestNet(linkedMapOf("data" to data)))
        assertEquals("wifi", bestNet(linkedMapOf("wifi" to wifi, "data" to data)))
        assertEquals("wifi", bestNet(linkedMapOf("data" to data, "wifi" to wifi)))
        // a Wi-Fi with no internet (a login page, a router with no line) never takes the VPN from mobile data
        assertEquals("data", bestNet(linkedMapOf("data" to data, "wifi" to wifi.copy(validated = false))))
        assertEquals("lan", bestNet(linkedMapOf("wifi" to wifi, "lan" to NetFacts(true, 0))))
        // two Wi-Fis: the newer one (Android is moving to it)
        assertEquals("new", bestNet(linkedMapOf("old" to wifi, "new" to wifi)))
    }

    /** a core that dies is brought back behind the same VPN card, but never in an endless loop */
    @Test
    fun a_dying_core_is_restarted_only_a_few_times() {
        val b = RestartBudget(max = 3, calmMs = 60_000)
        assertEquals(listOf(true, true, true, false), (0 until 4).map { b.allow(1_000L * it) })
        assertFalse("still falling", b.allow(30_000))
        // it ran for a minute without falling: a new budget
        assertTrue(b.allow(2_000 + 60_000))
        // the user's own connect starts clean
        repeat(5) { b.allow(70_000) }
        assertFalse(b.allow(70_000))
        b.reset()
        assertTrue(b.allow(70_000))
    }

    @Test
    fun waits_between_tries_grow_and_stay_bounded() {
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L), (0..6).map { Backoff.ms(it, .5) })
        assertEquals(60_000L, Backoff.ms(1_000, .5))
        assertEquals(1_500L, Backoff.ms(0, .0))
        assertEquals(2_500L, Backoff.ms(0, 1.0))
        assertTrue((0..40).all { Backoff.ms(it) in 1_500L..75_000L })
    }

    /** the words of the cores (Xray 26.12.22's own message is quoted from its output) and what the user reads */
    @Test
    fun a_config_that_can_never_work_says_so() {
        val plain = "xray: Failed to start: main: failed to load config files: [stdin:] > infra/conf: failed to build outbound config with tag proxy > " +
            "VLESS without encryption is prohibited unless the server address is a private IP or domain"
        assertTrue("رمزنگاری ندارد" in connectError(plain))
        assertTrue("به‌روز کنید" in connectError("hysteria2: obfs=new is not supported (update the app)"))
        assertTrue("بازی" in connectError(GAME_NONE))
        for (w in listOf(null, "timeout (server did not answer)", "the core failed", "tls: first record does not look like a TLS handshake")) assertEquals(CONNECT_FAILED, connectError(w))
        // the server's certificate, or a phone whose clock is years off: in the words of Go's TLS and of Xray itself
        for (w in listOf(
            "tls: failed to verify certificate: x509: certificate has expired or is not yet valid: current time 2019-01-01T00:00:00Z is before 2026-01-01T00:00:00Z",
            "x509: certificate signed by unknown authority", "peer cert is unrecognized (against pinnedPeerCertSha256)", "remote error: tls: bad certificate",
        )) assertEquals(CERT_FAILED, connectError(w))
        try {
            LangState.lang = "en"
            for (w in listOf(null, plain, "(update the app)", GAME_NONE, "x509: x")) assertFalse(w, tr(connectError(w)).any { it in '\u0600'..'\u06FF' })
        } finally {
            LangState.lang = "fa"
        }
    }

    @Test
    fun only_wireguard_configs_go_to_the_wireguard_core() {
        assertTrue(HyEngine.isWg("[Interface]\nPrivateKey = k\n[Peer]\nEndpoint = 203.0.113.5:51820\n"))
        assertFalse(HyEngine.isWg(HyUri.wrap("hy2://k@203.0.113.5:443/")))
        assertFalse(HyEngine.isWg(XrayCfg.wrap("trojan://p@203.0.113.5:443")))
    }
}
