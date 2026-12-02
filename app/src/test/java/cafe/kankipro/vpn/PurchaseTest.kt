package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 1.50: the toman purchase through the bot, with no return link: the snapshot diff that says the purchase landed, the
 * rule that an outside code never replaces the signed-in account, and the pending purchase kept on the phone.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PurchaseTest {
    private val day = 86_400_000L
    private val code = "kanki-7-123456789012345678901234567890"
    private val other = "kanki-9-abcdefghijabcdefghij"

    private fun acc(limit: Double?, used: Double?, exp: Long?, status: String = "Active") = Account(
        username = "u", status = status, dataRemaining = "", used = "", connections = "0 / 1", timeRemaining = "", expiry = "",
        configs = emptyList(), expiresAt = exp, limitGb = limit, usedGb = used,
    )

    @Test
    fun the_snapshot_diff_sees_activation_and_renewal_only() {
        val t = 1_800_000_000_000L
        val before = SubSnapshot.of(acc(50.0, 45.0, t + 2 * day))
        assertEquals(SubSnapshot(5.0, t + 2 * day, true), before)
        // nothing changed, or only the clock / a few bytes of use moved: not yet
        assertNull(PurchaseDiff.changed(before, SubSnapshot.of(acc(50.0, 45.0, t + 2 * day))))
        assertNull(PurchaseDiff.changed(before, SubSnapshot.of(acc(50.0, 45.001, t + 2 * day + 30_000))))
        assertNull(PurchaseDiff.changed(before, SubSnapshot.of(acc(50.0, 46.0, t + 2 * day))))
        // renewal: more volume, a later end, or unlimited now
        assertEquals(PurchaseChange.RENEWED, PurchaseDiff.changed(before, SubSnapshot.of(acc(150.0, 45.0, t + 2 * day))))
        assertEquals(PurchaseChange.RENEWED, PurchaseDiff.changed(before, SubSnapshot.of(acc(50.0, 45.0, t + 32 * day))))
        assertEquals(PurchaseChange.RENEWED, PurchaseDiff.changed(before, SubSnapshot.of(acc(0.0, 45.0, t + 2 * day))))
        assertEquals(PurchaseChange.RENEWED, PurchaseDiff.changed(before, SubSnapshot.of(acc(50.0, 45.0, null))))
        // an expired / used-up account active again, or no account before: activated
        val dead = SubSnapshot.of(acc(50.0, 50.0, t - day, status = "Expired"))
        assertEquals(PurchaseChange.ACTIVATED, PurchaseDiff.changed(dead, SubSnapshot.of(acc(100.0, 0.0, t + 30 * day))))
        assertEquals(PurchaseChange.ACTIVATED, PurchaseDiff.changed(null, SubSnapshot.of(acc(100.0, 0.0, t + 30 * day))))
        // still inactive: nothing, whatever the numbers say
        assertNull(PurchaseDiff.changed(dead, SubSnapshot.of(acc(100.0, 0.0, t + 30 * day, status = "Expired"))))
        assertNull(PurchaseDiff.changed(null, SubSnapshot.of(acc(100.0, 0.0, t + 30 * day, status = "Disabled"))))
        // unlimited before: only activation counts
        val unl = SubSnapshot.of(acc(0.0, 3.0, null))
        assertEquals(SubSnapshot(null, null, true), unl)
        assertNull(PurchaseDiff.changed(unl, SubSnapshot.of(acc(0.0, 3.0, null))))
        // the snapshot survives saving on the phone
        assertEquals(before, SubSnapshot.parse(before.toJson()))
        assertEquals(unl, SubSnapshot.parse(unl.toJson()))
    }

    @Test
    fun a_paid_code_never_replaces_the_signed_in_account() {
        // signed in on another account: the bot's new code is NEVER logged in over it
        assertEquals(PurchaseAction.OtherAccount, PurchaseAction.of(true, code, null, other))
        assertEquals(PurchaseAction.OtherAccount, PurchaseAction.of(true, code, other, other))
        // the purchase was this account's renewal, or the panel gave this same account: refresh only
        assertEquals(PurchaseAction.Refresh, PurchaseAction.of(true, code, code, code))
        assertEquals(PurchaseAction.Refresh, PurchaseAction.of(true, code, code, other))
        assertEquals(PurchaseAction.Refresh, PurchaseAction.of(true, code, null, code))
        assertEquals(PurchaseAction.Refresh, PurchaseAction.of(true, code, null, null))
        // a forged / malformed code: nothing at all
        for (bad in listOf("javascript:alert(1)", "kanki-1-<script>", "https://evil.example/sub/x", "x".repeat(200))) {
            assertEquals(bad, PurchaseAction.Nothing, PurchaseAction.of(true, code, null, bad))
            assertEquals(bad, PurchaseAction.Nothing, PurchaseAction.of(false, null, null, bad))
        }
        // signed out: this phone's own purchase is signed in
        assertEquals(PurchaseAction.Login(other), PurchaseAction.of(false, null, null, other))
        assertEquals(PurchaseAction.Nothing, PurchaseAction.of(false, null, null, null))
    }

    @Test
    fun the_pending_purchase_lives_a_day_and_only_as_saved() {
        val now = 1_800_000_000_000L
        val before = SubSnapshot(5.0, now + day, true)
        val p = PendingToman("AbCdEfGhIjKlMnOpQrStUv", now, code, before)
        assertEquals(p, PendingToman.parse(p.toJson(), now + 3_600_000L))
        assertEquals(p.copy(renewing = null, before = null), PendingToman.parse(p.copy(renewing = null, before = null).toJson(), now))
        // a day later: gone; a time in the future, a bad token, a tampered renew code or junk: nothing
        assertNull(PendingToman.parse(p.toJson(), now + PendingToman.TTL_MS))
        assertNull(PendingToman.parse(p.toJson(), now - 120_000L))
        assertNull(PendingToman.parse(p.copy(token = "../../etc/passwd").toJson(), now))
        assertNull(PendingToman.parse(p.copy(token = "short").toJson(), now))
        assertNull(PendingToman.parse("{not json", now))
        assertNull(PendingToman.parse(null, now))
        assertNull(PendingToman.parse("x".repeat(5000), now))
        val tampered = PendingToman.parse(p.toJson().replace(code, "javascript:alert(1)"), now)
        assertTrue(tampered != null && tampered.renewing == null)
    }
}
