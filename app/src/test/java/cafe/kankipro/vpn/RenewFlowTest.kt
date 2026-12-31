package cafe.kankipro.vpn

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 1.54: the trial, buying and renewing are only in the Telegram bot (panel 4.4.0 has no /api/app/…). The real AppState
 * against a local host shaped like the panel: every button, with and without Telegram, signed in or not; signing in with
 * a code, and coming back from the bot after a renewal.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RenewFlowTest {
    /** One GET a connection: path → (status, body) */
    private class Mini(val handle: (String) -> Pair<Int, String>) {
        val sock = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        private val t = Thread {
            while (!sock.isClosed) {
                val c = try { sock.accept() } catch (e: java.io.IOException) { break }
                c.use { s ->
                    val r = s.getInputStream().bufferedReader()
                    val path = r.readLine().orEmpty().split(" ").getOrElse(1) { "/" }.substringBefore('?')
                    while (r.readLine()?.isNotEmpty() == true) { }
                    val (st, out) = handle(path)
                    val b = out.toByteArray()
                    s.getOutputStream().write("HTTP/1.1 $st X\r\nContent-Type: text/html\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray() + b)
                }
            }
        }.apply { isDaemon = true; start() }
    }

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val code = "kanki-1-1338159476499767303"
    private val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()
    @Volatile private var page = html
    @Volatile private var broken = false
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var panel: Mini
    private lateinit var was: List<String>

    @Before fun up() {
        panel = Mini { path -> asked.add(path); if (broken) 503 to "" else if (path.startsWith("/sub/")) 200 to page else 404 to "" }
        was = SubscriptionApi.CONFIGURED
        SubscriptionApi.CONFIGURED = listOf("https://127.0.0.1:${panel.sock.localPort}")
        SubscriptionApi.preferred = null
        SubscriptionApi.panelSubBase = null
        SubscriptionApi.opener = { u -> java.net.URL(u.replaceFirst("https://", "http://")).openConnection() as java.net.HttpURLConnection }
        // a start with nothing that opens a link is ActivityNotFoundException, as on a phone without Telegram and a browser
        shadowOf(app).checkActivities(true)
    }

    @After fun down() {
        panel.sock.close()
        SubscriptionApi.CONFIGURED = was
        SubscriptionApi.preferred = null
        SubscriptionApi.panelSubBase = null
        SubscriptionApi.opener = { PanelTls.open(it) }
    }

    /** a fresh app on this phone (the one instance of the test before belongs to its own application) */
    private fun state(): AppState {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        return AppState.from(app)
    }

    /** [own]: Telegram itself (it opens tg://); without it, a browser that knows only the t.me page */
    private fun installTelegram(own: Boolean = true) {
        val c = android.content.ComponentName("org.telegram.messenger", "org.telegram.ui.LaunchActivity")
        shadowOf(app.packageManager).addActivityIfNotPresent(c)
        shadowOf(app.packageManager).addIntentFilterForActivity(c, IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT); addCategory(Intent.CATEGORY_BROWSABLE); addDataScheme("https"); if (own) addDataScheme("tg")
        })
    }

    private fun opened(): String? = shadowOf(app).nextStartedActivity?.also { assertEquals(Intent.ACTION_VIEW, it.action) }?.dataString

    private fun saved(): PendingRenew? = PendingRenew.parse(SecurePrefs.get(app).getString(PendingRenew.KEY, null), System.currentTimeMillis())

    private fun signedIn(): AppState = state().also { s ->
        assertTrue(s.error.orEmpty(), runBlocking { s.login(code) })
        assertTrue(s.loggedIn)
    }

    /** the main looper runs until [done], at most ten seconds */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            assertTrue("waited too long: $what", System.nanoTime() < end)
            // the app's own waits (delay) run on this clock; the network runs on real threads
            shadowOf(Looper.getMainLooper()).idleFor(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L)
        }
    }

    @Test
    fun without_an_account_trial_and_buy_open_the_bot_and_renew_is_buying() {
        installTelegram()
        val s = state()
        s.trialInBot()
        assertEquals("straight to the trial of the bot", "tg://resolve?domain=kankivpn_bot&start=trial", opened())
        s.buyInBot()
        assertEquals("tg://resolve?domain=kankivpn_bot&start=buy", opened())
        s.renewInBot()
        assertEquals("nothing to renew without an account", "tg://resolve?domain=kankivpn_bot&start=buy", opened())
        assertNull(saved())
        assertNull(s.toast)
        assertTrue("no button asks the panel for anything: $asked", asked.isEmpty())
    }

    /** no Telegram on the phone, but a browser: the t.me page, and no message */
    @Test
    fun without_the_telegram_app_the_page_opens_in_the_browser() {
        installTelegram(own = false)
        val s = state()
        s.buyInBot()
        assertEquals("https://t.me/kankivpn_bot?start=buy", opened())
        assertNull(s.toast)
        s.openSupport()
        assertEquals("https://t.me/KANKI_VPN_ADMIN", opened())
        assertNull(s.toast)
    }

    @Test
    fun without_telegram_every_button_says_so() {
        val s = state()
        for (tap in listOf(s::trialInBot, s::buyInBot, s::renewInBot, s::openSupport)) {
            s.toast = null
            tap()
            assertNull(opened())
            assertEquals(tr(NO_TELEGRAM), s.toast)
        }
        // signed in: the renewal is still remembered (the user may open the bot on another phone)
        val a = signedIn()
        a.toast = null
        a.renewInBot()
        assertNull(opened())
        assertEquals(tr(NO_TELEGRAM), a.toast)
        assertEquals(code, saved()?.code)
    }

    /**
     * «my subscription» opens: what is connected and what is used are read now, not taken from hours ago. One page at most in a minute, and again at once when
     * this phone connected or disconnected; the servers stay as they are, and a page that does not come changes nothing and says nothing
     */
    @Test
    fun the_subscription_page_counts_what_is_connected_now() {
        fun now(online: Int, used: Double) { page = html.replace("\"online\":0", "\"online\":$online").replace("\"max_conn\":1", "\"max_conn\":3").replace("data-traffic-used=\"2.500000\"", "data-traffic-used=\"$used\"") }
        fun AppState.shown() = subTabUi(account!!, 0L).let { it.devices to it.gbUsed }
        now(1, 2.5)
        val s = signedIn()
        val servers = s.account!!.configs
        assertEquals(("1" to "3") to "2.5", s.shown())
        assertTrue("just read with the whole subscription", s.usageKnown())
        fun later(minutes: Long) = org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(minutes))
        later(2)
        now(0, 3.0)
        val before = asked.size
        runBlocking { s.readUsage() }
        assertEquals(("0" to "3") to "3", s.shown())
        assertEquals("the page alone, no config", listOf("/sub/me"), asked.drop(before))
        assertTrue(s.account!!.configs == servers && s.error == null && s.toast == null && !s.loading)
        // the tab is opened again within the minute: nothing is asked
        now(2, 3.0)
        runBlocking { s.readUsage() }
        assertEquals(before + 1, asked.size)
        // connected in between: again at once; in the middle of a change: not at all
        s.vstate = VState.CONNECTING
        runBlocking { s.readUsage() }
        assertEquals(before + 1, asked.size)
        s.vstate = VState.ON
        assertFalse("another state: the number is of before", s.usageKnown())
        runBlocking { s.readUsage() }
        assertEquals("2" to "3", s.shown().first)
        assertTrue(s.usageKnown())
        later(11)
        assertFalse("nor is it kept for good", s.usageKnown())
        // nobody answers: the numbers stay, and nothing is said
        broken = true
        s.vstate = VState.OFF
        runBlocking { s.readUsage() }
        assertEquals("2" to "3", s.shown().first)
        assertTrue("the last real number is all there is", s.usageKnown())
        assertTrue(s.error == null && s.toast == null)
    }

    /** «refresh» always answers whoever pressed it: done, or why not */
    @Test
    fun a_refresh_says_how_it_went() {
        val s = signedIn()
        assertEquals("اطلاعات بروز شد", runBlocking { s.refreshNow() })
        broken = true
        assertEquals("مشکلی موقتی پیش آمد. کمی بعد دوباره امتحان کنید.", runBlocking { s.refreshNow() })
        assertEquals("the server in front of the panel said 503", "K-208", s.supportCode)
        assertTrue("it can be pressed again", !s.loading)
        broken = false
        assertEquals("اطلاعات بروز شد", runBlocking { s.refreshNow() })
        assertNull("no code beside good news", s.supportCode)
    }

    @Test
    fun a_renewal_made_in_the_bot_shows_on_coming_back() {
        installTelegram()
        val s = signedIn()
        assertEquals(10.0, s.account!!.limitGb!!, 0.0001)
        s.renewInBot()
        assertEquals("tg://resolve?domain=kankivpn_bot", opened())
        assertEquals("در ربات «تمدید اشتراک» را بزنید.", s.toast)
        val p = saved()
        assertNotNull("the subscription as it was is saved before the bot opens", p)
        assertEquals(SubSnapshot.of(s.account!!), p!!.before)
        // back too early: nothing yet, still waiting
        val before = asked.size
        s.onAppResume()
        until("the page is read again") { asked.size > before }
        s.onAppPause()
        assertNull(s.purchaseDone)
        assertNotNull(saved())
        // the bot renewed it: 50 GB and another month
        page = html.replace("data-traffic-limit=\"10.000000\"", "data-traffic-limit=\"60.000000\"").replace("2026-12-06T", "2027-01-05T")
        assertTrue(page != html)
        s.onAppResume()
        until("the renewal is shown") { s.purchaseDone != null }
        assertEquals(PurchaseChange.RENEWED, s.purchaseDone!!.change)
        assertEquals(60.0, s.account!!.limitGb!!, 0.0001)
        assertNull("it is told once", saved())
        s.onAppPause()
        assertTrue("only the subscription and its configs are read: $asked", asked.all { it.startsWith("/sub/") || it.startsWith("/api/config/") })
    }

    @Test
    fun the_app_never_calls_the_removed_panel_api() {
        val src = File(System.getProperty("user.dir") ?: ".", "src/main").walk().filter { it.extension in setOf("kt", "java", "xml") }.toList()
        assertTrue("sources found", src.size > 20)
        val hits = src.filter { f -> f.readText().let { "/api/app" in it || "app_msg" in it } }.map { it.name }
        assertTrue("$hits", hits.isEmpty())
    }
}
