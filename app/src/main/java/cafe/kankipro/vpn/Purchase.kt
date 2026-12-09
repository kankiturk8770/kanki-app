package cafe.kankipro.vpn

import org.json.JSONObject

// ۱.۵۳: خرید و تمدید فقط در ربات تلگرام؛ برنامه با برگشتن کاربر اشتراک را دوباره می‌خواند و تمدید نشسته را نشان می‌دهد.

/** عکس اشتراک پیش از تمدید، برای فهمیدن این‌که خرید واقعاً روی حساب نشست. remainingGb / expiresAt: null یعنی نامحدود */
data class SubSnapshot(val remainingGb: Double?, val expiresAt: Long?, val active: Boolean) {
    fun toJson(): JSONObject = JSONObject().put("active", active).apply {
        remainingGb?.let { put("gb", it) }
        expiresAt?.let { put("exp", it) }
    }

    companion object {
        fun of(a: Account): SubSnapshot {
            val gb = when {
                a.limitGb != null && a.limitGb <= 0.0 -> null
                a.limitGb != null && a.usedGb != null -> (a.limitGb - a.usedGb).coerceAtLeast(0.0)
                else -> parseSize(a.dataRemaining)?.let { it / 1073741824.0 } ?: 0.0
            }
            return SubSnapshot(gb, a.expiresAt, isActive(a.status))
        }

        fun parse(o: JSONObject?): SubSnapshot? {
            if (o == null) return null
            val gb = if (o.has("gb")) o.optDouble("gb").takeIf { it.isFinite() && it >= 0 } else null
            val exp = if (o.has("exp")) o.optLong("exp").takeIf { it > 0 } else null
            return SubSnapshot(gb, exp, o.optBoolean("active", false))
        }
    }
}

/** چه شد: اشتراک فعال شد (تازه یا تمام‌شده) یا تمدید شد */
enum class PurchaseChange { ACTIVATED, RENEWED }

object PurchaseDiff {
    /**
     * اشتراک تازه‌خوانده‌شده در مقایسه با عکس پیش از خرید: فعال شد (پیش‌تر نبود یا غیرفعال بود)، یا حجم مانده بیشتر یا
     * نامحدود شد، یا انقضا جلوتر رفت (بیش از یک دقیقه، نه لرزش ساعت). null یعنی هنوز چیزی عوض نشده.
     */
    fun changed(before: SubSnapshot?, after: SubSnapshot): PurchaseChange? {
        if (after.active && (before == null || !before.active)) return PurchaseChange.ACTIVATED
        if (before == null || !after.active) return null
        val more = when {
            before.remainingGb == null -> false
            after.remainingGb == null -> true
            else -> after.remainingGb > before.remainingGb + 0.01
        }
        val later = when {
            before.expiresAt == null -> false
            after.expiresAt == null -> true
            else -> after.expiresAt > before.expiresAt + 60_000L
        }
        return if (more || later) PurchaseChange.RENEWED else null
    }
}

/**
 * ۱.۵۳: یک تمدید که در ربات شروع شد، ذخیره روی گوشی (رمزشده) تا [TTL_MS]: کد حسابی که تمدیدش رفت و عکس اشتراک پیش از
 * آن. برنامه هیچ پرداختی را نمی‌بیند؛ فقط با برگشتن به برنامه اشتراک را دوباره می‌خواند و اگر حجم یا زمانش بیشتر شده
 * بود ([PurchaseDiff]) تأیید را نشان می‌دهد. تأیید رسید در ربات دستی است و ممکن است ساعت‌ها طول بکشد.
 */
data class PendingRenew(val at: Long, val code: String, val before: SubSnapshot?) {
    fun toJson(): String = JSONObject().put("at", at).put("code", code).apply {
        before?.let { put("before", it.toJson()) }
    }.toString()

    /** مال همین حساب واردشده و هنوز در مهلت */
    fun validFor(current: String?, now: Long): Boolean = current == code && now - at in 0 until TTL_MS

    companion object {
        const val KEY = "renew_pending"
        const val TTL_MS = 24 * 3_600_000L

        /** null: نبود، خراب، کد نامعتبر، یا گذشته از [TTL_MS] (یا زمانی در آینده) */
        fun parse(s: String?, now: Long): PendingRenew? = runCatching {
            if (s.isNullOrBlank() || s.length > 2048) return null
            val o = JSONObject(s)
            val at = o.optLong("at")
            val code = o.optString("code").takeIf { it.length <= 120 && PanelLink.parse(it) is PanelLink.Input.Code } ?: return null
            if (at <= 0 || at > now + 60_000L || now - at >= TTL_MS) return null
            PendingRenew(at, code, SubSnapshot.parse(o.optJSONObject("before")))
        }.getOrNull()
    }
}
