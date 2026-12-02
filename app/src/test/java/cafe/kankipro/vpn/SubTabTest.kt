package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** تب «اشتراک»: صفحه‌ی اشتراک واقعی پنل → Account → عددهای دو حلقه، تاریخ و اتصال همزمان (رقم لاتین) */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SubTabTest {
    private val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()
    private val day = 86_400_000L

    @Test
    fun the_panel_page_fills_both_rings() {
        val a = SubscriptionApi.parse(html, "https://panel.example.com")
        // پنل created_ts را می‌دهد: دوره‌ی ۳۰ روزه
        assertEquals(1793958432000L, a.createdAt)
        val exp = a.expiresAt!!
        val ui = subTabUi(a, exp - 6 * day - 3 * 3_600_000L)
        assertTrue(ui.active)
        assertEquals("7.5", ui.gbLeft)
        assertEquals("2.5", ui.gbUsed)
        assertEquals(.75f, ui.gbFrac!!, .0001f)
        assertEquals("6", ui.timeLeft)
        assertEquals("روز", ui.timeUnit)
        assertEquals((6 * day + 3 * 3_600_000L).toFloat() / (30 * day), ui.timeFrac!!, .0001f)
        assertEquals("0 / 1", ui.connections)
        val date = ui.expiry!!
        assertTrue(date, date.matches(Regex("""\d{4}/\d{2}/\d{2}""")))

        // کمتر از یک روز: ساعت (رو به بالا)؛ گذشته: صفر روز و حلقه‌ی خالی
        val soon = subTabUi(a, exp - 90 * 60_000L)
        assertEquals("2", soon.timeLeft)
        assertEquals("ساعت", soon.timeUnit)
        val over = subTabUi(a, exp + day)
        assertEquals("0", over.timeLeft)
        assertEquals(0f, over.timeFrac!!, 0f)
    }

    @Test
    fun unlimited_and_old_panels_never_show_zero() {
        val base = SubscriptionApi.parse(html, "https://panel.example.com")
        // حجم صفر در پنل یعنی بی‌سقف؛ بدون انقضا یعنی نامحدود
        val free = subTabUi(base.copy(limitGb = 0.0, expiresAt = null, status = "Expired"), 0L)
        assertEquals("∞", free.gbLeft)
        assertNull(free.gbFrac)
        assertEquals("∞", free.timeLeft)
        assertNull(free.timeFrac)
        assertNull(free.expiry)
        assertTrue(!free.active)
        // پنل قدیمی بدون created_ts: سهم زمان از ۳۰ روز، هرگز بیشتر از حلقه‌ی پر
        val old = base.copy(createdAt = null)
        assertEquals(.5f, subTabUi(old, old.expiresAt!! - 15 * day).timeFrac!!, .0001f)
        assertEquals(1f, subTabUi(old, old.expiresAt!! - 90 * day).timeFrac!!, 0f)
        // نام خالی: KANKI
        assertEquals("KANKI", subTabUi(base.copy(username = ""), 0L).name)
    }
}
