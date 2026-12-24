package cafe.kankipro.vpn

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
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

    /** only a plain t.me name (and its start word) becomes a tg:// link; everything else stays a web page or nothing */
    @Test
    fun only_a_telegram_name_becomes_a_deep_link() {
        assertEquals("tg://resolve?domain=kankivpn_bot", telegramDeepLink("https://t.me/kankivpn_bot").toString())
        assertEquals("tg://resolve?domain=kankivpn_bot&start=rn_9-A", telegramDeepLink("https://T.me/kankivpn_bot?start=rn_9-A").toString())
        for (bad in listOf("https://t.me.evil.example/bot_a", "https://evil.example/kankivpn_bot", "http://t.me/kankivpn_bot", "https://t.me/", "https://t.me/a/b",
            "https://t.me/+AbCdEf", "https://t.me/ab", "https://t.me/kankivpn_bot?start=a%26domain%3Dx", "https://t.me/kankivpn_bot?x=1", "https://u@t.me/kankivpn_bot",
            "https://t.me:81/kankivpn_bot", "tg://resolve?domain=x", "javascript:alert(1)", "")) assertNull(bad, telegramDeepLink(bad))
    }

    /** the card's pill, the map's line and the live numbers come from the button's own state, all four of it */
    @Test
    fun one_state_drives_the_whole_home_screen() {
        assertEquals(listOf("آماده", "در حال اتصال", "اتصال پایدار", "در حال قطع"), VState.entries.sortedBy { listOf(VState.OFF, VState.CONNECTING, VState.ON, VState.DISCONNECTING).indexOf(it) }.map { LinkView.of(it).pill })
        for (s in VState.entries) {
            val v = LinkView.of(s)
            assertEquals("$s", s == VState.ON, v.live)
            assertEquals("$s", s == VState.ON, v.route == RouteMode.LIVE)
            assertEquals("$s", s == VState.CONNECTING, v.route == RouteMode.PENDING)
        }
    }

    /** 0.8 of 1960 GB used is 1959.2 left, not 1959; the home chip and the subscription tab say the same */
    @Test
    fun a_fraction_of_a_gigabyte_is_never_dropped() {
        val a = Account("u", "Active", "", "", "", emptyList(), expiresAt = 1_900_000_000_000L + 86_400_000L * 648, limitGb = 1960.0, usedGb = 0.8)
        val tab = subTabUi(a, 1_900_000_000_000L)
        assertEquals(listOf("1959.2", "1960", "0.8"), listOf(tab.gbLeft, tab.gbLimit, tab.gbUsed))
        val home = subUi(a, 1_900_000_000_000L)
        assertEquals("1959.2", home.gbLeft)
        assertEquals("1959.2 گیگ · 648 روز", home.quotaLine(en = false))
        assertEquals("1959.2 GB · 648 days", home.quotaLine(en = true))
        assertEquals("نامحدود", subUi(a.copy(limitGb = 0.0, expiresAt = null), 0L).quotaLine(en = false))
        assertEquals("نامحدود · 648 روز", subUi(a.copy(limitGb = 0.0), 1_900_000_000_000L).quotaLine(en = false))
        assertEquals("Unlimited · 648 days", subUi(a.copy(limitGb = 0.0), 1_900_000_000_000L).quotaLine(en = true))
        assertEquals("60", gbText(60.0))
        assertEquals("12.5", gbText(12.46))
    }

    /** the contrast of two colours (WCAG): 1 is the same colour, 21 is black on white */
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + .05f) / (lo + .05f)
    }

    /** every filled button of every theme is readable at both ends of its gradient (WCAG 4.5), with the ink of that theme */
    @Test
    fun filled_buttons_are_readable_in_every_theme() {
        for (p in Themes) for (face in listOf(p.gold, p.fill, p.fillEnd, lerp(p.fill, p.fillEnd, .5f))) {
            // vulcan's white is on the darker fill; on the bright red itself only icons and bold marks sit (WCAG 3)
            val least = if (p.id == "vulcan" && face == p.gold) 3f else 4.5f
            assertTrue("${p.id}: ${contrast(face, p.onPrimary)}", contrast(face, p.onPrimary) >= least)
        }
        val ink = Themes.associate { it.id to (it.gold to it.onPrimary) }
        assertEquals(Color(0xFF22E584) to Color(0xFF06140D), ink["kanki"])
        assertEquals(Color(0xFFF03E47) to Color(0xFFFFFFFF), ink["vulcan"])
        assertEquals(Color(0xFFD8B25C) to Color(0xFF0B0D10), ink["malt"])
        assertEquals(Color(0xFF2ED3C6) to Color(0xFF071314), ink["tiffany"])
    }

    /** «direct» and «tunnel» are two different hues in every theme, both readable on its glass */
    @Test
    fun the_two_routes_look_different_in_every_theme() {
        fun hue(c: Color): Float = FloatArray(3).also { android.graphics.Color.colorToHSV(c.toArgb(), it) }[0]
        for (p in Themes) {
            val d = kotlin.math.abs(hue(p.routeDirect) - hue(p.routeTunnel)).let { minOf(it, 360f - it) }
            assertTrue("${p.id}: $d degrees apart", d >= 25f)
            for (c in listOf(p.routeDirect, p.routeTunnel)) assertTrue("${p.id}: $c", contrast(c, p.bgMid) >= 4.5f)
        }
    }

    /** the lights of a live route: none before its turn, each from the user's own end, unseen at both ends, 0.6 s apart; the pin's wave comes with the first arrival */
    @Test
    fun every_light_starts_at_the_user_and_fades_at_both_ends() {
        for (k in 0 until PACKETS) {
            val start = k * PACKET_GAP
            assertEquals("light $k waits its turn", null, packetAt(k, start - .01f))
            assertEquals("light $k starts at the user", 0f, packetAt(k, start)!!, .001f)
            assertEquals(.5f, packetAt(k, start + PACKET_TRIP / 2)!!, .001f)
        }
        assertEquals(listOf(0f, 1f, 1f, 1f, 0f), listOf(0f, .1f, .5f, .9f, 1f).map { packetAlpha(it) })
        assertTrue(packetAlpha(.05f) in .4f..(.6f))
        assertEquals(null, arrivalWave(PACKET_TRIP - .01f))
        assertEquals(0f, arrivalWave(PACKET_TRIP)!!, .001f)
    }

    /** a near server (Turkey from Iran) still has a curve that rises, whichever side it is on; a far one keeps its own; none leaves the map */
    @Test
    fun a_short_route_is_still_a_curve() {
        val you = Offset(200f, 150f)
        fun rise(b: Offset, c: Offset): Float { val d = b - you; return kotlin.math.abs((c - you).x * d.y - (c - you).y * d.x) / d.getDistance() }
        for (b in listOf(Offset(150f, 140f), Offset(250f, 160f), Offset(170f, 170f), Offset(200f, 120f), Offset(188f, 150f))) {
            val c = arcControl(you, b, 40f, 0f)
            assertTrue("$b: ${rise(b, c)}", rise(b, c) >= 39.9f)
            if (b.x != you.x) assertTrue("$b: up", c.y < (you.y + b.y) / 2)
        }
        val far = Offset(20f, 60f)
        assertEquals((far - you).getDistance() * .32f, rise(far, arcControl(you, far, 40f, 0f)), .1f)
        assertEquals("inside the map", 12f, arcControl(Offset(0f, 20f), Offset(300f, 20f), 40f, 12f).y, 0f)
    }

    /** two servers of one city with the same words on their cards get a number that stays theirs; a direct one and its tunnel share it */
    @Test
    fun servers_that_look_the_same_are_numbered() {
        fun sv(node: String, name: String, side: String = "direct", proto: String = "wireguard", ping: Long? = null) = SheetServer(node, proto, "", name, "WireGuard", ping, side)
        val list = listOf(sv("se-10", "سوئد · استکهلم", ping = 40), sv("se-2", "سوئد · استکهلم", ping = 90), sv("de", "آلمان · فرانکفورت"), sv("de-tun", "آلمان · فرانکفورت", "tunnel"))
        val names = numberedNames(list)
        assertEquals(mapOf("se-2|wireguard" to "سوئد · استکهلم 1", "se-10|wireguard" to "سوئد · استکهلم 2"), names)
        assertEquals("the order of the pings changes nothing", names, numberedNames(list.reversed()))
    }

    @Test
    fun protocol_names_do_not_depend_on_the_panels_spelling() {
        for (p in listOf("amneziawg", "AmneziaWG", "AMNEZIAWG-DIRECT")) assertEquals(p, "Amnezia", protoLabel(p))
        assertEquals(protoLabel("wireguard"), protoLabel("WireGuard"))
        assertEquals("Iran, not its capital", "ایران", countryName("IR"))
        assertEquals(listOf(0, 3, 2, 1), listOf(null, 60L, 150L, 400L).map { signalLevel(it) })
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
        // the row's width: the window without its two narrow margins (phones of 320 to 600 dp)
        for (w in listOf(304, 344, 377, 395, 584)) for (h in listOf(230, 260, 300, 340, 420, 520, 640)) {
            val s = homeSizes(w.dp, h.dp)
            val at = "$w×$h $s"
            assertTrue(at, s.orb.value + 2 * (orbReach(s.orb).value + RING_GAP.value + s.mode.value + 12f) <= w)
            assertTrue(at, s.map.value + s.orb.value + s.space.value <= h + .5f)
            assertTrue(at, s.map.value >= 80f && s.mode.value >= 48f && s.space.value >= 0f)
        }
        // the button stays the biggest thing of its row on every phone
        for ((w, h) in listOf(344 to 300, 377 to 460, 395 to 380)) assertTrue("$w×$h", homeSizes(w.dp, h.dp).orb.value >= .3f * w)
    }
}
