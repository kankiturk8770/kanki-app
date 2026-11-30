package cafe.kankipro.vpn

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The TON order status watcher behind `onResume` and «Check payment status»: the 3 s tick is set to a minute here, so every
 * read seen within the test came from a return to the app or from the button, never from the tick.
 */
class PayWatchTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clock = AtomicLong(1_000_000)
    private val reads = Channel<Boolean>(Channel.UNLIMITED)
    private val inFlight = AtomicInteger(0)
    private val maxInFlight = AtomicInteger(0)
    @Volatile private var answer: AppApi.Status? = AppApi.Status("pending", null)
    private val finals = Channel<AppApi.Status>(Channel.UNLIMITED)

    private fun watch(lifetimeMs: Long = 30 * 60_000L) = PayWatch(
        scope,
        fetch = { woken ->
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet()) { a, b -> maxOf(a, b) }
            try { reads.send(woken); answer } finally { inFlight.decrementAndGet() }
        },
        onFinal = { finals.send(it) },
        tickMs = 60_000, lifetimeMs = lifetimeMs, debounceMs = 2000, clock = { clock.get() },
    )

    @After fun down() = scope.cancel()

    @Test
    fun returning_to_the_app_reads_the_status_at_once_and_paid_ends_the_watch() = runBlocking<Unit> {
        val w = watch()
        assertTrue(w.wake())
        assertEquals("onResume read without waiting for the tick", true, withTimeout(2000) { reads.receive() })
        assertNull("pending is not final", withTimeoutOrNull(200) { finals.receive() })
        // a network error (null) is not final either; the next return tries again
        answer = null
        assertTrue(w.wake())
        assertEquals(true, withTimeout(2000) { reads.receive() })
        answer = AppApi.Status("paid", "kanki-7-123456789012345678901234567890123456789")
        assertTrue(w.wake())
        assertEquals(true, withTimeout(2000) { reads.receive() })
        assertEquals("paid", withTimeout(2000) { finals.receive() }.status)
        withTimeout(2000) { w.job.join() }
        assertFalse("a finished watch ignores later returns", w.wake())
        assertNull(withTimeoutOrNull(200) { reads.receive() })
        assertNull("paid is delivered once", withTimeoutOrNull(200) { finals.receive() })
    }

    @Test
    fun rapid_taps_on_check_status_are_one_read_and_reads_never_overlap() = runBlocking<Unit> {
        val w = watch()
        val accepted = (1..20).count { w.manual() }
        assertEquals(1, accepted)
        assertEquals(true, withTimeout(2000) { reads.receive() })
        assertNull("the other 19 taps sent nothing", withTimeoutOrNull(300) { reads.receive() })
        clock.addAndGet(2000)
        assertTrue("after the debounce a tap counts again", w.manual())
        assertEquals(true, withTimeout(2000) { reads.receive() })
        // returns from Tonkeeper racing on many threads: wakes are coalesced and reads run one at a time
        val threads = (1..8).map { Thread { repeat(50) { w.wake() } } }
        threads.forEach { it.start() }; threads.forEach { it.join() }
        assertEquals(true, withTimeout(2000) { reads.receive() })
        assertEquals(1, maxInFlight.get())
        w.cancel()
    }

    @Test
    fun an_expired_order_ends_the_watch_and_the_lifetime_is_bounded() = runBlocking<Unit> {
        answer = AppApi.Status("expired", null)
        val w = watch()
        assertTrue(w.wake())
        assertEquals(true, withTimeout(2000) { reads.receive() })
        assertEquals("expired", withTimeout(2000) { finals.receive() }.status)
        withTimeout(2000) { w.job.join() }
        // past its 30 minutes the watch stops without reading
        clock.set(1_000_000)
        val old = watch(lifetimeMs = 1000)
        clock.addAndGet(5000)
        old.wake()
        withTimeout(2000) { old.job.join() }
        reads.tryReceive().getOrNull()?.let { assertTrue("at most the read already woken", it) }
    }
}
