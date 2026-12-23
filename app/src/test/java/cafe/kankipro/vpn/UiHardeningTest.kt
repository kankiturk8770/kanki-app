package cafe.kankipro.vpn

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

/** 1.52: what the UI takes from outside (flags, location services, typed DNS, links) and what it shows for an account */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class UiHardeningTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun only_two_latin_letters_make_a_flag() {
        assertEquals("🇩🇪", flagEmoji("DE"))
        assertEquals("🇩🇪", flagEmoji("de"))
        for (bad in listOf(null, "", "D", "DEU", "1A", "A1", "ئا", "É1", "ÉÈ", "  ", "D\n", "@["))
            assertNull("«$bad»", flagEmoji(bad))
        assertEquals("DE", isoOfFlag(flagEmoji("DE")!!))
    }

    @Test
    fun a_location_answer_is_a_real_point_of_bounded_size() {
        val hit = GeoLookup.parseIpinfo("""{"loc":"50.11,8.68","country":"de","city":"Frankfurt"}""")!!
        assertEquals(GeoHit(Geo(50.11, 8.68), "DE", "Frankfurt"), hit)
        assertEquals(GeoHit(Geo(-33.9, 151.2), "AU", "Sydney"),
            GeoLookup.parseIpApi("""{"status":"success","lat":-33.9,"lon":151.2,"countryCode":"AU","city":"Sydney"}"""))
        for (bad in listOf(
            """{"loc":"NaN,8.68","country":"DE"}""", """{"loc":"91,8","country":"DE"}""", """{"loc":"50,181","country":"DE"}""",
            """{"loc":"Infinity,0","country":"DE"}""", """{"loc":"50","country":"DE"}""", """{"loc":"50,8","country":"D1"}""",
            """{"loc":"50,8","country":"DEU"}""", "not json", "",
        )) assertNull(bad, GeoLookup.parseIpinfo(bad))
        assertNull(GeoLookup.parseIpinfo(null))
        for (bad in listOf(
            """{"status":"success","lat":"NaN","lon":1,"countryCode":"DE"}""", """{"status":"success","countryCode":"DE"}""",
            """{"status":"fail","lat":1,"lon":1,"countryCode":"DE"}""", """{"status":"success","lat":-90.5,"lon":1,"countryCode":"DE"}""",
        )) assertNull(bad, GeoLookup.parseIpApi(bad))
        assertNull(GeoLookup.geoOf(Double.NaN, 0.0))
        assertEquals(Geo(90.0, -180.0), GeoLookup.geoOf(90.0, -180.0))
        // the body budget: exactly the cap is read, one byte more is refused
        val cap = GeoLookup.MAX_BODY
        assertEquals(cap, GeoLookup.readCapped(ByteArrayInputStream(ByteArray(cap) { 'a'.code.toByte() }), cap)!!.length)
        assertNull(GeoLookup.readCapped(ByteArrayInputStream(ByteArray(cap + 1)), cap))
    }

    @Test
    fun custom_dns_is_ip_addresses_only() {
        assertEquals("1.1.1.1, 8.8.8.8", DnsOptions.normalize(" 1.1.1.1 ,8.8.8.8 "))
        // the VPN card is IPv4 only: an IPv6 server would leave every name without an answer. A value from before 1.55 keeps its IPv4 part
        for (six in listOf("2606:4700::1111", "2606:4700::1111,9.9.9.9", "::1", "::ffff:1.1.1.1")) {
            assertNull(six, DnsOptions.normalize(six))
            assertTrue(six, DnsOptions.looksIpv6(six))
        }
        assertFalse(DnsOptions.looksIpv6("1.1.1.1, dns.google"))
        assertEquals("9.9.9.9", DnsOptions.saved("2606:4700::1111, 9.9.9.9"))
        assertEquals("", DnsOptions.saved("2606:4700::1111"))
        assertEquals("1.1.1.1", DnsOptions.saved("1.1.1.1"))
        assertEquals("", DnsOptions.saved("dns.google"))
        assertEquals("", DnsOptions.normalize("   "))
        for (bad in listOf(
            "1.1.1.1\nPostUp = rm -rf /", "1.1.1.1\r", "1.1.1.1\u0000", "dns.google", "1.1.1", "1.1.1.256", "1.1.1.1,", ",1.1.1.1",
            "1.1.1.1;8.8.8.8", "1.1.1.1 8.8.8.8", "::g", "1:2:3:4:5:6:7:8:9", "1.1.1.1, 1.0.0.1, 8.8.8.8, 8.8.4.4, 9.9.9.9", "0x01.1.1.1",
        )) assertNull("«$bad»", DnsOptions.normalize(bad))
        // never a name: nothing is looked up for any entry
        assertFalse(DnsOptions.isIp("localhost"))
        // a config only ever gets a checked line; a bad value saved by an older version leaves the server's DNS
        val cfg = "[Interface]\nPrivateKey = k\nDNS = 10.0.0.1\n[Peer]\n"
        assertEquals("[Interface]\nPrivateKey = k\nDNS = 1.1.1.1, 1.0.0.1\n[Peer]\n", DnsOptions.apply(cfg, "1.1.1.1,1.0.0.1"))
        assertEquals(cfg, DnsOptions.apply(cfg, "1.1.1.1\nPostUp = x"))
        assertEquals(cfg, DnsOptions.apply(cfg, ""))
        // every built-in choice passes its own check
        for ((v, _) in DnsOptions.list) assertEquals(v, DnsOptions.normalize(v))
    }

    @Test
    fun only_web_links_open_in_the_browser() {
        val sh = shadowOf(app)
        sh.clearNextStartedActivities()
        for (bad in listOf("javascript:alert(1)", "intent://x#Intent;scheme=http;end", "file:///sdcard/x", "content://a/b",
            "tg://resolve?domain=x", "https://", "https://a b.example", "https://a.example/\n", "", "ton://transfer/x")) {
            assertFalse(bad, isWebUrl(bad))
            assertFalse(bad, openUrl(app, bad))
        }
        assertNull("nothing was started for a refused link", sh.nextStartedActivity)
        assertTrue(isWebUrl("https://t.me/kanki_test_bot?start=rn_x"))
        assertTrue(isWebUrl("HTTP://example.com/a"))
        openUrl(app, "https://t.me/kanki")
        assertEquals("https://t.me/kanki", sh.nextStartedActivity?.data?.toString())
    }

    @Test
    fun the_status_pill_says_what_the_panel_says() {
        val now = 1_900_000_000_000L
        fun ui(status: String) = subTabUi(
            Account("u", status, "", "", "", emptyList(), expiresAt = now + 86_400_000L, limitGb = 2.0, usedGb = 1.0), now,
        )
        assertEquals("فعال", ui("Active").statusText)
        assertEquals("حجم تمام شده", ui("Limited").statusText)
        assertEquals("غیرفعال", ui("disabled").statusText)
        assertEquals("متوقف", ui("Frozen").statusText)
        assertEquals("منقضی شده", ui("Expired").statusText)
        assertEquals("منقضی شده", ui("").statusText)
        assertFalse(ui("Limited").active)
    }

    /** the code is copied whole, marked sensitive (Android 13+ hides it in its own preview) and named by no message */
    @Test
    fun the_subscription_code_goes_to_the_clipboard_only() {
        val cm = app.getSystemService(android.content.ClipboardManager::class.java)
        copyCode(app, "kanki-1-75693f2a9c1e")
        assertEquals("kanki-1-75693f2a9c1e", cm.primaryClip!!.getItemAt(0).text.toString())
        assertTrue(cm.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertEquals("کد اشتراک کپی شد", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        copyCode(app, " ")
        assertEquals("nothing to copy: the clipboard stays", "kanki-1-75693f2a9c1e", cm.primaryClip!!.getItemAt(0).text.toString())
        assertEquals("کدی برای کپی نیست", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    /** the home row on every phone and window: both mode buttons beside Connect inside the width, the map and row inside the height */
    @Test
    fun the_home_row_and_the_map_fit_every_screen() {
        for (w in listOf(288, 328, 361, 379, 560)) for (h in listOf(230, 260, 300, 340, 420, 520, 640)) {
            val s = homeSizes(w.dp, h.dp)
            val at = "$w×$h $s"
            assertTrue(at, s.orb.value + 2 * s.mode.value <= w)
            assertTrue(at, s.map.value + s.orb.value + s.space.value <= h + .5f)
            assertTrue(at, s.map.value >= 80f && s.mode.value >= 48f && s.space.value >= 0f)
        }
        // 5 to 10 % smaller than the four-button layout's button, by whichever of width and height limits it
        for ((w, h) in listOf(361 to 460, 328 to 300, 379 to 380)) {
            val before = minOf((h * .63f - 70f) / 1.06f, (w / 2f - 36f) / .698f)
            assertTrue("$w×$h", homeSizes(w.dp, h.dp).orb.value / before in 0.895f..0.935f)
        }
    }
}
