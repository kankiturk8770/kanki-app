package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** تب «اشتراک من»: صفحه‌ی اشتراک واقعی پنل → Account → حجم مانده از کل، زمان، دستگاه‌ها و تاریخ (رقم لاتین) */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SubTabTest {
    private val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()
    private val day = 86_400_000L

    @Test
    fun the_panel_page_fills_the_cards() {
        val a = SubscriptionApi.parse(html, "https://panel.example.com")
        val exp = a.expiresAt!!
        val ui = subTabUi(a, exp - 6 * day - 3 * 3_600_000L)
        assertTrue(ui.active)
        assertEquals("7.5", ui.gbLeft)
        assertEquals("10", ui.gbLimit)
        assertEquals("2.5", ui.gbUsed)
        assertEquals(.75f, ui.gbFrac!!, .0001f)
        assertEquals("6", ui.timeLeft)
        assertEquals("روز", ui.timeUnit)
        assertTrue(!ui.timeLow)
        assertEquals("0" to "1", ui.devices)
        val date = ui.expiry!!
        assertTrue(date, date.matches(Regex("""\d{4}/\d{2}/\d{2}""")))

        // کمتر از یک روز: ساعت (رو به بالا)؛ گذشته: صفر روز
        val soon = subTabUi(a, exp - 90 * 60_000L)
        assertEquals("2", soon.timeLeft)
        assertEquals("ساعت", soon.timeUnit)
        assertTrue(soon.timeLow)
        val over = subTabUi(a, exp + day)
        assertEquals("0", over.timeLeft)
        assertEquals("روز", over.timeUnit)
    }

    @Test
    fun unlimited_and_old_panels_never_show_zero() {
        val base = SubscriptionApi.parse(html, "https://panel.example.com")
        // حجم صفر در پنل یعنی بی‌سقف؛ بدون انقضا یعنی نامحدود
        val free = subTabUi(base.copy(limitGb = 0.0, expiresAt = null, status = "Expired"), 0L)
        assertEquals("∞", free.gbLeft)
        assertNull(free.gbFrac)
        assertNull(free.gbLimit)
        assertEquals("∞", free.timeLeft)
        assertTrue(!free.timeLow)
        assertNull(free.expiry)
        assertTrue(!free.active)
        // پنل قدیمی: کل حجم و تعداد دستگاه را نمی‌دهد
        val old = subTabUi(base.copy(limitGb = null, usedGb = null, dataRemaining = "7.50 GB", connections = "", username = ""), 0L)
        assertEquals("7.5", old.gbLeft)
        assertNull(old.gbLimit)
        assertNull(old.gbFrac)
        assertNull(old.devices)
        assertEquals("", old.name)
        assertEquals("∞", subTabUi(base.copy(connections = "2 / ∞"), 0L).devices?.second)
    }

    /** the code never reaches the screen, even from a panel that prints it as the account's name */
    @Test
    fun the_code_is_never_the_account_name() {
        val base = SubscriptionApi.parse(html, "https://panel.example.com")
        val code = "kanki-1-75693f2a9c1e"
        assertEquals("", subTabUi(base.copy(username = code), 0L, code).name)
        assertEquals("", subTabUi(base.copy(username = "KANKI " + code.uppercase()), 0L, code).name)
        assertEquals("mahtab87", subTabUi(base.copy(username = "mahtab87"), 0L, code).name)
        assertEquals("mahtab87", subTabUi(base.copy(username = "mahtab87"), 0L, "").name)
    }
}
