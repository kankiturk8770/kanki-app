package cafe.kankipro.vpn

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * MTU, the apps left out, the games and the DNS are the user's choices of this moment: a connection from the account and the last one brought
 * back by the tile or Always-On get the same ones, read from the text the engine is started with
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChoicesFlowTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var s: AppState

    private val key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() })
    private fun wg(more: String = "", mtu: Int = 1320) = "[Interface]\nPrivateKey = $key\nAddress = 10.8.0.2/32\nDNS = 10.8.0.1\nMTU = $mtu\n$more\n" +
        "[Peer]\nPublicKey = $key\nEndpoint = 203.0.113.5:51820\nAllowedIPs = 0.0.0.0/0\n"
    private val awg = wg("Jc = 4\nJmin = 40\nJmax = 70\nS1 = 20\nS2 = 80\nH1 = 11\nH2 = 22\nH3 = 33\nH4 = 44\n")
    private val hy2 = HyUri.wrap("hysteria2://secret@203.0.113.7:443/?sni=a.example#x")
    private val xray = XrayCfg.wrap("trojan://pw@203.0.113.9:443?security=tls#x")

    @Before fun up() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        s = AppState.from(app)
    }

    @After fun down() { HyEngine.down(app) }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (!done()) {
            assertTrue("waited too long: $what", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idleFor(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L)
        }
    }

    private fun onMain(block: suspend () -> Unit) {
        val job = CoroutineScope(Dispatchers.Main).launch { block() }
        until("the action ends") { job.isCompleted }
    }

    /** the values of one key in the text the engine got, null when it has no such line */
    private fun String.line(key: String): String? = lines().map { it.trim() }.filter { it.startsWith(key, ignoreCase = true) }.also { assertTrue("$key twice", it.size < 2) }
        .firstOrNull()?.substringAfter("=")?.trim()

    /** what the engine is started with when the tile brings the last connection back */
    private fun again(): String {
        s.tileToggle(false, LastConfig.cfg(app))
        until("the engine starts") { HyEngine.state == HyEngine.STARTING }
        val text = HyEngine.pending.orEmpty()
        onMain { s.userDisconnect().join() }
        until("it is off") { s.vstate == VState.OFF }
        return text
    }

    @Test
    fun the_last_connection_comes_back_with_everything_chosen_now() {
        LastConfig.save(app, awg, "x", KMode.FILTER)
        assertEquals("amneziawg", LastConfig.proto(app))
        assertEquals("1320", again().line("MTU"))
        s.setMtu("amneziawg", "1290")
        s.setMtu("wireguard", "1300")
        s.toggleExcluded("com.bank.app")
        s.dns = "9.9.9.9"; s.save()
        again().let { t ->
            assertEquals(listOf("1290", "com.bank.app", "9.9.9.9", "25"), listOf("MTU", "ExcludedApplications", "DNS", "PersistentKeepalive").map { t.line(it) })
            assertNull("no gate in anti-filter", t.line("GameOnly"))
        }
        // taken back: the server's own again, nothing of the day before stays
        s.setMtu("amneziawg", "")
        s.toggleExcluded("com.bank.app")
        s.dns = ""; s.save()
        again().let { t -> assertEquals(listOf("1320", null, "10.8.0.1"), listOf("MTU", "ExcludedApplications", "DNS").map { t.line(it) }) }
        assertEquals("the kept config is the server's", awg, LastConfig.cfg(app))
    }

    /** a config kept by 1.57.0 and older: no protocol beside it, and the choices of that day written into it */
    @Test
    fun a_config_kept_by_an_older_version_follows_the_choices_too() {
        fun old(cfg: String, mode: KMode) = SecurePrefs.get(app).edit().putString("lastcfg", cfg).putString("lasttitle", "x").putString("lastmode", mode.key).remove("lastproto").commit()
        s.toggleExcluded("com.new.app")
        for ((cfg, proto) in listOf(hy2 to "hysteria2", xray to "xray", awg to "amneziawg", wg() to "wireguard")) {
            old(applyExcluded(applyMtu(cfg, "1281"), setOf("com.old.app")), KMode.FILTER)
            assertEquals(proto, LastConfig.proto(app))
            assertEquals("com.new.app", again().line("ExcludedApplications"))
        }
        // a link has no size of its own: the line was the user's, who has taken it back since
        old(applyMtu(hy2, "1281"), KMode.FILTER)
        assertNull(again().line("MTU"))
        s.setMtu("hysteria2", "1350")
        assertEquals("1350", again().line("MTU"))
        // gaming: the gate of today's games
        s.setGameApps(listOf("com.game.b"))
        old(applyGameOnly(wg(), setOf("com.game.a")), KMode.GAME)
        assertEquals("com.game.b, com.google.android.gms, com.google.android.gsf", again().line("GameOnly"))
        // signing out takes all of it away
        LastConfig.save(app, wg(), "x", KMode.GAME, "wireguard")
        LastConfig.clear(app)
        assertTrue(SecurePrefs.get(app).all.keys.none { it.startsWith("last") && it != "last_sync" })
    }

    /** only Play Store and Chrome chosen: the gate closes both, so no app at all would have had internet behind a «connected» button */
    @Test
    fun gaming_without_one_allowed_game_is_said_and_never_connects() {
        val starts = { generateSequence { shadowOf(app).nextStartedService }.count { it.action == KankiHyService.START } }
        s.setGameApps(GameApps.NEVER.toList())
        LastConfig.save(app, wg(), "x", KMode.GAME)
        s.tileToggle(false, LastConfig.cfg(app))
        until("it is said") { s.error != null && s.vstate == VState.OFF }
        assertEquals(connectError(GAME_NONE), s.error)
        assertNull("nothing technical to show", s.errorDetail)
        assertEquals("K-108", s.supportCode)
        assertTrue("only the user can change that: no further try", !s.wantTry)

        // the same from the account
        s.error = null
        val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()
        s.account = augment(SubscriptionApi.parse(html, "https://panel.example.com")).copy(configs = listOf(ConfigLink("wireguard", "a", "a", "https://panel.example.com/a")))
        SecurePrefs.get(app).edit().putString("cfg_a_wireguard", wg()).commit()
        s.changeMode(KMode.GAME)
        s.node = "a"; s.proto = "wireguard"
        onMain { s.connect() }
        assertEquals(connectError(GAME_NONE) to "K-108", s.error to s.supportCode)
        assertEquals("the engine was never started", 0, starts())

        // a real game beside them: only it, and the kept text is the server's own with its protocol
        s.setGameApps(GameApps.NEVER.toList() + "com.game.a")
        s.setMtu("wireguard", "1300")
        FakeSocks(SocksAuth("u", "p", "127.4.5.9"), delayMs = 5).use { px ->
            val job = CoroutineScope(Dispatchers.Main).launch { s.connect() }
            until("the engine starts") { HyEngine.state == HyEngine.STARTING }
            val t = HyEngine.pending.orEmpty()
            assertEquals("com.game.a, com.google.android.gms, com.google.android.gsf" to "1300", t.line("GameOnly") to t.line("MTU"))
            HyEngine.socks = px.socks
            HyEngine.gated = true
            HyEngine.state = HyEngine.UP
            until("it is on") { s.vstate == VState.ON && job.isCompleted }
            assertEquals(wg() to "wireguard", LastConfig.cfg(app) to LastConfig.proto(app))
            HyEngine.socks = null
            HyEngine.gated = false
            onMain { s.userDisconnect().join() }
        }
    }

    @Test
    fun the_games_that_get_the_internet() {
        assertEquals(setOf("a.b"), GameApps.allowed(setOf("a.b", "com.android.chrome")) { error("asked") })
        assertEquals("nothing chosen: what the phone has", setOf("c.d"), GameApps.allowed(emptySet()) { listOf("c.d", "com.android.vending") })
        assertEquals(emptySet<String>(), GameApps.allowed(GameApps.NEVER) { listOf("c.d") })
    }
}
