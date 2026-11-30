package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * صفحه‌ی اشتراک واقعی پنل ۳.۳۲ (یک سرور آلمان با تانل ایران و سرور خود پنل، کاربر با همه‌ی پروتکل‌ها) باید
 * همه‌ی کانفیگ‌هایش را بدهد: هیچ پروتکل، سرور یا نسخه‌ی تانلی جا نماند.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SubParseTest {
    private val base = "https://panel.example.com"
    private val html = javaClass.classLoader!!.getResource("sub-panel-3.32.html")!!.readText()

    @Test
    fun every_config_of_the_panel_page_is_read() {
        val a = SubscriptionApi.parse(html, base)
        val got = a.configs.map { it.node to it.protocol }.toSet()
        for (want in listOf(
            "de" to "amneziawg", "de@tunnel" to "amneziawg", "de@tunnel" to "wireguard",
            "de" to "hysteria2", "de@tunnel" to "hysteria2",
            "local" to "kankimix", "de" to "kankimix", "de@tunnel" to "kankimix",
        )) assertTrue("missing $want in $got", want in got)
        // راه هر کانفیگ و AmneziaWG مستقیم/تانل
        assertEquals("tunnel", a.viaProto["de@tunnel"]?.get("wireguard"))
        assertEquals("direct", a.awg["de"]?.via)
        assertEquals("tunnel", a.awg["de@tunnel"]?.via)
        // لینک کانفیگ‌ها فقط از همان پنلی که وارد شده
        assertTrue(a.configs.all { it.url.startsWith("$base/") })
        assertEquals("Active", a.status)
        // حجم و انقضا از داده‌ی صفحه (پنل ۳ دیگر data-traffic-* ندارد)
        assertEquals(10.0, a.limitGb!!, 0.0001)
        assertEquals(2.5, a.usedGb!!, 0.0001)
        assertEquals(1796550432000L, a.expiresAt)
        // دکمه‌های QR و «لینک» هر کانفیگ جدا شمرده نمی‌شوند: فقط پروتکل‌های واقعی، هر کدام یک بار
        assertTrue(a.configs.all { "/" !in it.protocol })
        assertEquals(a.configs.size, a.configs.map { it.node to it.protocol }.toSet().size)
    }

    /**
     * لینک‌های Xray همان‌طور که پنل می‌فرستد: via و group پنل (طرح تازه) خوانده می‌شود؛ پنل قدیمی بی via: کپی تانل از اسم
     * («🇮🇷→…» یا «… (تانل)»). برنامه هیچ لینک تانلی خودش نمی‌سازد.
     */
    @Test
    fun xray_links_keep_the_panels_via_and_group() {
        val vless = "vless://11111111-2222-3333-4444-555555555555@de.example.com:443?security=tls&type=tcp#x"
        val xray = """[
            {"name":"🇩🇪 Germany · VLESS","link":"$vless","via":"direct","group":"de-vless"},
            {"name":"anything","link":"${vless.replace("de.example.com", "ir.example.com")}","via":"tunnel","group":"de-vless"},
            {"name":"🇮🇷→🇩🇪 Germany · VLESS","link":"${vless.replace("de.example.com", "ir2.example.com")}"}
        ]"""
        val page = html.replace("\"xray\":null", "\"xray\":$xray")
        val a = SubscriptionApi.parse(page, base)
        assertEquals(3, a.xray.size)
        assertEquals(listOf("direct", "tunnel", ""), a.xray.map { it.via })
        assertEquals(listOf("de-vless", "de-vless", ""), a.xray.map { it.group })
        assertTrue(xrayTunnelName("🇮🇷→🇩🇪 Germany · VLESS"))
        assertTrue(xrayTunnelName("Germany (تانل)"))
        assertTrue(!xrayTunnelName("🇩🇪 Germany · VLESS"))
    }

    @Test
    fun hysteria_and_kmix_links_point_at_the_text_not_the_qr() {
        val a = SubscriptionApi.parse(html, base)
        val hy = a.configs.filter { it.protocol == "hysteria2" }
        assertTrue(hy.isNotEmpty() && hy.all { "/hysteria2?" in it.url })
        val km = a.configs.filter { it.protocol == "kankimix" }
        assertTrue(km.isNotEmpty() && km.all { "/kankimix?" in it.url })
    }

    @Test
    fun a_custom_mtu_only_lowers_the_panels() {
        val wg = "[Interface]\nPrivateKey = x\nMTU = 1320\n\n[Peer]\nEndpoint = a:1\n"
        // 1380 typed on the phone would make 1440-byte packets: the panel's 1320 stays
        assertTrue("MTU = 1320" in applyMtu(wg, "1380"))
        // lower is taken
        assertTrue("MTU = 1280" in applyMtu(wg, "1280"))
        // empty = the panel's
        assertEquals(wg, applyMtu(wg, ""))
        // KANKI MIX is never touched
        val km = "[Interface]\n[KankiMix]\nEndpoint = a:1\nURI = kanki://k@a:1\n"
        assertEquals(km, applyMtu(km, "1280"))
    }

    @Test
    fun only_a_kanki_page_may_add_a_sub_host() {
        val page = "<script id=\"data\">{\"sub_base\":\"https://evil.example:2053\"}</script>"
        val known = "https://panel.example.com:2053"
        val was = SubscriptionApi.CONFIGURED
        SubscriptionApi.CONFIGURED = listOf(known)
        try {
            SubscriptionApi.panelSubBase = null
            SubscriptionApi.parse(page, "https://other-panel.example")
            assertEquals(null, SubscriptionApi.panelSubBase)
            SubscriptionApi.parse(page, known)
            assertEquals("https://evil.example:2053", SubscriptionApi.panelSubBase)
            // a sub_base with a path or user part is never taken
            SubscriptionApi.panelSubBase = null
            SubscriptionApi.parse(page.replace("evil.example:2053", "a@evil.example"), known)
            assertEquals(null, SubscriptionApi.panelSubBase)
        } finally {
            SubscriptionApi.CONFIGURED = was
            SubscriptionApi.panelSubBase = null
        }
    }

    /** ۱.۴۶: پلنی که DNS دارد ولی پنل الان سروری برایش ندارد، «اشتراک شما DNS ندارد» نمی‌شنود */
    @Test
    fun a_plan_with_dns_but_no_dns_server_is_not_told_it_has_no_dns() {
        val none = SubscriptionApi.parse(html, base)
        assertTrue(none.dns == null && !none.dnsUnavailable)
        val off = SubscriptionApi.parse(html.replace("\"dns\":null", "\"dns\":{\"unavailable\":true,\"servers\":[]}"), base)
        assertTrue(off.dns == null && off.dnsUnavailable)
        // a server without any address is no server: still unavailable-or-none, never a broken DNS list
        val bare = SubscriptionApi.parse(html.replace("\"dns\":null", "\"dns\":{\"token\":\"t\",\"servers\":[{\"id\":\"de\"}]}"), base)
        assertTrue(bare.dns == null && !bare.dnsUnavailable)
        val ok = SubscriptionApi.parse(html.replace("\"dns\":null", "\"dns\":{\"token\":\"t\",\"servers\":[{\"id\":\"de\",\"ip\":\"198.51.100.9\"}]}"), base)
        assertEquals("198.51.100.9", ok.dns?.servers?.single()?.ip)
        assertTrue(!ok.dnsUnavailable)
    }
}
