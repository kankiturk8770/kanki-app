package cafe.kankipro.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 1.53: buying and renewing happen only in the bot: the snapshot diff that says a renewal landed on the account, and the
 * pending renewal kept on the phone.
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

    /**
     * 1.53: the renewal started in the bot, kept on the phone: it survives saving, belongs only to the account it was
     * made for, lasts a day, and nothing tampered (a code that is not a code, a time in the future, junk) is read back.
     */
    @Test
    fun a_pending_renewal_is_the_signed_in_accounts_own_and_lasts_a_day() {
        val now = 1_800_000_000_000L
        val before = SubSnapshot(5.0, now + 2 * day, true)
        val p = PendingRenew(now, code, before)
        assertEquals(p, PendingRenew.parse(p.toJson(), now + 3_600_000L))
        assertEquals(p.copy(before = null), PendingRenew.parse(p.copy(before = null).toJson(), now))
        assertTrue(p.validFor(code, now + 60_000L))
        assertFalse("another account", p.validFor(other, now))
        assertFalse("signed out", p.validFor(null, now))
        assertFalse("a day later", p.validFor(code, now + PendingRenew.TTL_MS))
        assertNull(PendingRenew.parse(p.toJson(), now + PendingRenew.TTL_MS))
        assertNull("a time in the future", PendingRenew.parse(p.toJson(), now - 120_000L))
        assertNull(PendingRenew.parse(p.toJson().replace(code, "javascript:alert(1)"), now))
        assertNull(PendingRenew.parse("{not json", now))
        assertNull(PendingRenew.parse(null, now))
        assertNull(PendingRenew.parse("x".repeat(5000), now))
    }
}
