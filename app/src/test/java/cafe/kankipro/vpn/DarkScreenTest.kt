package cafe.kankipro.vpn

import android.app.Application
import android.app.NotificationManager
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** 1.57.10: with the screen dark the app hardly wakes the phone, and nothing it shows is wrong when the screen is on again. The clock is the test's own */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DarkScreenTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var s: AppState

    init { useSoftKeys() }

    @Before fun up() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        s = AppState.from(app)
    }

    @After fun down() {
        HyEngine.awg = false; HyEngine.coreRx = 0; HyEngine.coreTx = 0
        HyEngine.down(app)
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        pass(10_000)
    }

    private fun screen(on: Boolean) = shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(on)
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** the engine as it runs: WireGuard, whose numbers are the core's own reports */
    private fun engine(on: Boolean) { HyEngine.awg = on; HyEngine.state = if (on) HyEngine.UP else HyEngine.IDLE }

    /** passes the clock, a tick at a time, until the app shows [state]; returns how long that took */
    private fun until(state: VState): Long {
        var ms = 0L
        while (s.vstate != state) { pass(100); ms += 100; assertTrue("$state never came", ms <= 10_000) }
        return ms
    }

    @Test
    fun off_and_dark_looks_seldom_and_every_other_time_as_quickly_as_before() {
        pass(100)
        engine(true); until(VState.ON)
        screen(false)
        engine(false)
        assertTrue("a connection that ended is seen at once, dark or not", until(VState.OFF) <= 2_000)
        engine(true)
        assertTrue("off in the dark: a look every five seconds", until(VState.ON) in 4_900..5_000)
        screen(true)
        engine(false); until(VState.OFF)
        engine(true)
        assertTrue("off with the screen on", until(VState.ON) in 1_900..2_000)
    }

    private fun line(): String? = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(KankiNotif.ID)?.extras?.getCharSequence("android.text")?.toString()

    @Test
    fun the_speed_is_not_counted_in_the_dark_and_never_shows_what_came_in_it() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        screen(false)
        engine(true)
        s.startNotif()
        pass(8_000)
        assertNull("nobody sees it", line())
        HyEngine.coreRx = 800_000_000
        screen(true)
        pass(4_000)
        assertTrue(line(), line().orEmpty().startsWith("↓ ${formatBytes(0)}/s"))
        HyEngine.coreRx += 4_000_000
        pass(2_000)
        assertTrue(line(), line().orEmpty().startsWith("↓ ${formatBytes(2_000_000)}/s"))
        val before = line()
        screen(false)
        pass(20_000)
        assertEquals("the notice stays as it was", before, line())
        HyEngine.coreRx += 800_000_000
        screen(true)
        var ms = 0
        while (line() == before) { pass(100); ms += 100; assertTrue("the numbers never came back", ms <= 4_000) }
        assertTrue("not the traffic of the whole dark time: ${line()}", line().orEmpty().startsWith("↓ ${formatBytes(0)}/s"))
    }
}
