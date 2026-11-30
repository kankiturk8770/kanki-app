package cafe.kankipro.vpn

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaDrm
import android.provider.Settings
import java.security.MessageDigest
import java.util.UUID

/**
 * شناسه‌ی پایدار این گوشی برای «یک تست رایگان برای هر دستگاه»: SHA-256 از ANDROID_ID و شناسه‌ی یکتای Widevine (MediaDrm،
 * اگر گوشی دارد). هیچ‌کدام خام از گوشی بیرون نمی‌رود؛ با پاک کردن و نصب دوباره‌ی برنامه هم همان می‌ماند (Widevine به نصب
 * وابسته نیست). پنل از همین مقدار هم فقط هش کلیددار نگه می‌دارد.
 */
object DeviceId {
    /** UUID سیستم Widevine */
    private val WIDEVINE = UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L)

    @Volatile private var cached: String? = null

    fun of(ctx: Context): String = cached ?: compute(androidId(ctx), widevineId()).also { cached = it }

    /** 64 حرف هگز؛ دو ورودی با جداکننده (هیچ دو جفتی یک خروجی نمی‌دهند) */
    fun compute(androidId: String?, widevine: ByteArray?): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("kanki-device-v1".toByteArray())
        md.update(0)
        md.update((androidId ?: "").toByteArray())
        md.update(0)
        md.update(widevine ?: ByteArray(0))
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    @SuppressLint("HardwareIds")
    private fun androidId(ctx: Context): String? =
        runCatching { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** شناسه‌ی یکتای Widevine (null اگر گوشی ندارد)؛ MediaDrm همیشه بسته می‌شود */
    private fun widevineId(): ByteArray? = runCatching {
        if (!MediaDrm.isCryptoSchemeSupported(WIDEVINE)) return@runCatching null
        val drm = MediaDrm(WIDEVINE)
        try {
            drm.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID)
        } finally {
            if (android.os.Build.VERSION.SDK_INT >= 28) drm.close() else @Suppress("DEPRECATION") drm.release()
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }
}
