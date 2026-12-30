package cafe.kankipro.vpn

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 1.57.6: the short code of an error, for the support (docs/ERROR-CODES.md) */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ErrorCodeTest {
    @After fun down() { LangState.lang = "fa" }

    private val shape = Regex("K-[1-9][0-9]{2}")

    /** what the engine, the cores and Android say (the words of this app's own code, and of Xray 26.12.22 from its output), each with its code */
    private val said = listOf(
        "K-101" to listOf("the server address was not found"),
        "K-102" to listOf(
            "tls: failed to verify certificate: x509: certificate signed by unknown authority", "peer cert is unrecognized (against pinnedPeerCertSha256)",
            "remote error: tls: bad certificate", "hysteria2: the server's certificate cannot be verified (insecure, and no pinSHA256 or vcn in the link)",
        ),
        "K-103" to listOf(NO_ANSWER, "timeout (server did not answer)", "dial tcp 192.0.2.1:443: i/o timeout", "Timeout"),
        "K-104" to listOf(
            "xray: the core did not start. ", "xray: the core exited. dial tcp 192.0.2.1:443: i/o timeout", "xray: core is missing in this build",
            "wireguard: the core did not read its settings. ", "tun2socks did not start", "xray: tun2socks library is missing in this build",
            "core did not take the VPN (cancelled)", "the core failed",
        ),
        "K-105" to listOf("VPN permission is missing", "open the app and connect from there (ForegroundServiceStartNotAllowedException)"),
        "K-106" to listOf(
            "hysteria2: this app does not know obfs «new» (update the app)", "wireguard: this app does not know «J9» (update the app)",
            "xray: Failed to start: main: failed to load config files: [stdin:] > infra/conf: failed to build outbound config with tag proxy > " +
                "VLESS without encryption is prohibited unless the server address is a private IP or domain",
            "xray: the core exited. Failed to start: main: failed to load config files: [stdin:]",
            "wireguard: bad config: no peer", "xray: bad address", "xray: bad port", "xray: bad ss link", "xray: bad vmess link", "xray: bad extra in the link",
            "xray: bad fm in the link", "xray: no port in the link", "hysteria2: bad port", "xray: unsupported link", "the config has no link",
        ),
        "K-107" to listOf(MODE_MISMATCH),
        "K-108" to listOf(GAME_NONE),
        "K-109" to listOf("xray: read tcp: connection reset by peer", "IllegalStateException", ""),
    )

    @Test
    fun every_reason_has_its_code() {
        for ((code, words) in said) for (w in words) assertEquals(w, code, errorCode(w))
        assertNull("nothing failed", errorCode(null))
        // the code never disagrees with the words the user reads
        for ((code, words) in said) for (w in words) when (connectError(w)) {
            CERT_FAILED -> assertEquals(w, ConnCode.SECURE, code)
            connectError(GAME_NONE) -> assertEquals(w, ConnCode.NO_GAME, code)
            connectError("(update the app)"), connectError("is prohibited unless the server address") -> assertEquals(w, ConnCode.CONFIG, code)
            else -> assertTrue(w, code != ConnCode.SECURE && code != ConnCode.NO_GAME)
        }
    }

    /** the engine's own words are in its source: one that is reworded there must keep its code here */
    @Test
    fun the_words_of_the_engine_are_still_the_ones_the_codes_know() {
        val source = listOf("KankiHyService", "Xray", "HyUri", "WgConf").flatMap { f ->
            Regex("(?:error|throw IllegalStateException)\\(\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(File("src/main/java/cafe/kankipro/vpn/$f.kt").readText()).map { it.groupValues[1].replace("\$key", "extra") }
        }.filter { "cancelled" !in it || "core" in it }
        assertTrue("${source.size} texts", source.size > 25)
        assertEquals("each of them says what went wrong", emptyList<String>(), source.filter { errorCode(it) == ConnCode.OTHER })
    }

    @Test
    fun a_failed_read_of_the_subscription_has_the_code_of_its_kind() {
        assertEquals(
            listOf("NO_HOSTS", "BAD_INPUT", "DNS", "NETWORK", "TLS", "PIN", "INVALID_CODE", "RELAY", "HTTP", "SEAL", "PARSE", "BARE_UNSUPPORTED").mapIndexed { i, k -> k to "K-${201 + i}" },
            PanelError.Kind.entries.map { it.name to it.code },
        )
        for (kind in PanelError.Kind.entries) assertEquals(kind.code, PanelError(kind).code)
        // connecting reads the server's config from the subscription first: without it, no server was ever asked
        assertEquals("K-203", codeOf(java.net.UnknownHostException("x")))
        assertEquals("K-208", codeOf(java.io.IOException("x", SubscriptionApi.HttpStatus(502))))
        assertEquals("K-103", codeOf(IllegalStateException("timeout (server did not answer)")))
        assertEquals("K-109", codeOf(IllegalStateException()))
    }

    /** the support reads the same codes in the document: each once, none that the app never gives */
    @Test
    fun the_document_has_every_code_once() {
        val rows = Regex("(?m)^\\| `(K-[0-9]+)` \\|").findAll(File("../docs/ERROR-CODES.md").readText()).map { it.groupValues[1] }.toList()
        assertEquals(said.map { it.first } + PanelError.Kind.entries.map { it.code }, rows)
    }

    /** the code is all that is shown of the reason: no address, no name, no word of what lies behind the app, in either language */
    @Test
    fun nothing_but_the_code_is_shown_of_the_reason() {
        val codes = said.map { it.first } + PanelError.Kind.entries.map { it.code }
        assertEquals("one meaning each", codes.size, codes.toSet().size)
        for (c in codes) assertTrue(c, shape.matches(c))
        val behind = Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}|https?:|\\b[a-z0-9-]+\\.(com|net|org|ir|app)\\b|x509|\\b(core|panel|relay|xray|tun2socks|wireguard|hysteria|tls|tcp|exception)\\b|پنل|هسته|رله", RegexOption.IGNORE_CASE)
        val texts = said.flatMap { it.second }.map(::connectError) + PanelError.Kind.entries.map { PanelError(it).persian } + codes
        for (lang in listOf("fa", "en")) {
            LangState.lang = lang
            for (t in texts) assertTrue("$lang: ${tr(t)}", !behind.containsMatchIn(tr(t)))
            assertEquals(if (lang == "en") "Code: K-103" else "کد: K-103", trf("کد: %s", ltr("K-103")).filter { it !in '\u2066'..'\u2069' && it != '\u200E' })
        }
    }

    /** a code goes with its own message: the next one never carries it */
    @Test
    fun a_code_never_outlives_its_message() {
        AppState::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val s = AppState.from(ApplicationProvider.getApplicationContext<Application>())
        s.fail(CONNECT_FAILED, "K-103")
        assertEquals(CONNECT_FAILED to "K-103", s.error to s.supportCode)
        assertEquals("K-103", robotAlertFor(null, 0, s.error, "timeout", s.supportCode)!!.code)
        s.error = "x"
        assertNull(s.supportCode)
        s.fail(CONNECT_FAILED, "K-103"); s.error = null
        assertNull(s.supportCode)
        s.say("x", "K-204")
        assertEquals("x" to "K-204", s.toast to s.toastCode)
        s.toast = "y"
        assertEquals("y" to null, s.toast to s.toastCode)
    }
}
