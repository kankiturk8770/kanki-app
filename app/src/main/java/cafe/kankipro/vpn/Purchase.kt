package cafe.kankipro.vpn

import org.json.JSONObject

// ۱.۵۰: خرید تومانی از راه ربات، بدون لینک بازگشت: برنامه با توکن همان خرید (فقط همین گوشی دارد) وضعیتش را از پنل
// می‌خواند؛ وقتی ادمین در ربات تأیید کرد، اشتراک تازه و کانفیگ‌ها بی‌کش خوانده می‌شوند و تأیید نشان داده می‌شود.

/** عکس اشتراک پیش از خرید، برای فهمیدن این‌که خرید واقعاً روی حساب نشست. remainingGb / expiresAt: null یعنی نامحدود */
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

/** کاری که برنامه با «پرداخت شد» می‌کند؛ هیچ کد بیرونی هرگز جای حساب واردشده را نمی‌گیرد */
sealed class PurchaseAction {
    /** همین حساب واردشده تازه خوانده شود */
    object Refresh : PurchaseAction()
    /** کسی وارد نیست: کد خریدِ همین گوشی وارد و فعال شود */
    data class Login(val code: String) : PurchaseAction()
    /** کاربر وارد حساب دیگری است: حسابش عوض نمی‌شود؛ فقط گفته می‌شود کد تازه در ربات است */
    object OtherAccount : PurchaseAction()
    object Nothing : PurchaseAction()

    companion object {
        /** loggedIn / current: حساب فعلی؛ renewing: کدی که خرید برای تمدیدش بود؛ paid: کدی که پنل برای این خرید داد */
        fun of(loggedIn: Boolean, current: String?, renewing: String?, paid: String?): PurchaseAction {
            val valid = paid?.takeIf { it.length <= 120 && PanelLink.parse(it) is PanelLink.Input.Code }
            if (!loggedIn) return valid?.let { Login(it) } ?: Nothing
            return when {
                paid != null && valid == null -> Nothing
                valid == null || valid == current -> Refresh
                renewing != null && renewing == current -> Refresh
                else -> OtherAccount
            }
        }
    }
}

/**
 * یک خرید تومانی در انتظار تأیید ربات، ذخیره روی گوشی (بستن برنامه پاکش نمی‌کند) تا [TTL_MS]: توکن همان خرید، زمان
 * شروع، کدی که برای تمدیدش بود و عکس اشتراک پیش از خرید
 */
data class PendingToman(val token: String, val at: Long, val renewing: String?, val before: SubSnapshot?) {
    fun toJson(): String = JSONObject().put("t", token).put("at", at).apply {
        renewing?.let { put("renew", it) }
        before?.let { put("before", it.toJson()) }
    }.toString()

    fun left(now: Long): Long = at + TTL_MS - now

    companion object {
        const val KEY = "toman_pending"
        /** تأیید رسید دستی است و ممکن است ساعت‌ها طول بکشد؛ پنل هم توکن را یک روز نگه می‌دارد */
        const val TTL_MS = 24 * 3_600_000L
        private val TOKEN = Regex("^[A-Za-z0-9]{22}$")

        fun validToken(t: String) = TOKEN.matches(t)

        /** null: نبود، خراب، یا گذشته از [TTL_MS] (یا زمانی در آینده) */
        fun parse(s: String?, now: Long): PendingToman? = runCatching {
            if (s.isNullOrBlank() || s.length > 2048) return null
            val o = JSONObject(s)
            val t = o.optString("t")
            val at = o.optLong("at")
            if (!validToken(t) || at <= 0 || at > now + 60_000L || now - at >= TTL_MS) return null
            val renew = o.optString("renew").takeIf { it.isNotEmpty() && PanelLink.parse(it) is PanelLink.Input.Code }
            PendingToman(t, at, renew, SubSnapshot.parse(o.optJSONObject("before")))
        }.getOrNull()
    }
}

/**
 * ۱.۵۱: سفارش TON در انتظار تأیید روی شبکه، ذخیره روی گوشی (رمزشده، مثل [PendingToman]): کاربری که در Tonkeeper پرداخت
 * می‌کند و اندروید در این فاصله برنامه را می‌بندد، با باز کردن دوباره همان سفارش را می‌بیند. فقط تا [TTL_MS] (مهلت قیمت
 * سفارش در پنل)، و هر چیزی که خوانده می‌شود همان شکل‌هایی است که AppApi.tonOrder از پنل می‌پذیرد.
 */
data class PendingTon(val order: AppApi.TonOrder, val at: Long, val renewing: String?, val before: SubSnapshot?) {
    fun toJson(): String = JSONObject().put("id", order.orderId).put("ton", order.tonAmount).put("nano", order.tonNano)
        .put("wallet", order.wallet).put("memo", order.memo).put("at", at).apply {
            renewing?.let { put("renew", it) }
            before?.let { put("before", it.toJson()) }
        }.toString()

    fun left(now: Long): Long = at + TTL_MS - now

    companion object {
        const val KEY = "ton_pending"
        /** the panel's price lifetime of an order (PRICE_TTL, 2 h): past it the order is expired there too */
        const val TTL_MS = 2 * 3_600_000L

        fun validOrderId(id: String) = id.length == 24 && id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }

        /** null: نبود، خراب، یا گذشته از [TTL_MS] (یا زمانی در آینده) */
        fun parse(s: String?, now: Long): PendingTon? = runCatching {
            if (s.isNullOrBlank() || s.length > 4096) return null
            val o = JSONObject(s)
            val id = o.optString("id")
            val nano = o.optString("nano")
            val wallet = o.optString("wallet")
            val memo = o.optString("memo")
            val ton = o.optString("ton")
            val at = o.optLong("at")
            if (!validOrderId(id) || at <= 0 || at > now + 60_000L || now - at >= TTL_MS) return null
            if (nano.isEmpty() || nano.length > 24 || !nano.all { it.isDigit() }) return null
            if (wallet.length !in 48..80 || !wallet.all { it.isLetterOrDigit() || it in "-_:" }) return null
            if (memo.length !in 6..40 || !memo.all { it.isLetterOrDigit() || it == '-' }) return null
            val amount = ton.takeIf { t -> t.length in 1..24 && t.all { it.isDigit() || it == '.' } } ?: nano
            val renew = o.optString("renew").takeIf { it.isNotEmpty() && PanelLink.parse(it) is PanelLink.Input.Code }
            val order = AppApi.TonOrder(id, amount, nano, wallet, memo, AppApi.tonUri(wallet, nano, memo))
            PendingTon(order, at, renew, SubSnapshot.parse(o.optJSONObject("before")))
        }.getOrNull()
    }
}
