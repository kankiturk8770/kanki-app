package cafe.kankipro.vpn

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

// ------------------------------------------------------------------ فونت‌ها
// فونت فارسی (وزیرمتن) داخل خود مخزن است، هر وزن یک فایل: app/src/main/res/font/vazir_*.ttf
// یک فایل متغیر برای همه‌ی وزن‌ها کوچک‌تر است، ولی Compose 1.7 وزنش را گاهی بی‌صدا جا می‌اندازد و نوشته نازک می‌شود (FontWeightTest).
// بقیه را تسک fetchAssets (app/build.gradle.kts) پیش از ساخت آماده می‌کند. اگر روی کامپیوتر شخصی دانلود نشده باشند،
// برنامه به‌جای خطا یا بسته‌شدن از فونت پیش‌فرض اندروید استفاده می‌کند.

/**
 * شناسه‌ی فونت با اسمش (بازتاب روی R$font، پس proguard-rules.pro آن را با همین اسم‌ها نگه می‌دارد)؛ صفر اگر فایلش در این ساخت نیست. همان در logcat
 * هم گفته می‌شود: تست نسخه‌ی نهایی (.github/live/android.sh) آن را خطا می‌گیرد.
 */
private fun fontRes(name: String): Int = try {
    Class.forName("cafe.kankipro.vpn.R\$font").getField(name).getInt(null)
} catch (e: ReflectiveOperationException) {
    android.util.Log.w("KankiFonts", "no font $name in this build: ${e.javaClass.simpleName}")
    0
}

private fun fontFamilyOf(vararg parts: Pair<String, FontWeight>): FontFamily {
    val fonts = parts.mapNotNull { (name, weight) ->
        fontRes(name).takeIf { it != 0 }?.let { Font(it, weight) }
    }
    return if (fonts.isEmpty()) FontFamily.Default else FontFamily(fonts)
}

val Vazir: FontFamily = fontFamilyOf(
    "vazir_regular" to FontWeight.Normal,
    "vazir_medium" to FontWeight.Medium,
    "vazir_semibold" to FontWeight.SemiBold,
    "vazir_bold" to FontWeight.Bold,
    "vazir_extrabold" to FontWeight.ExtraBold,
    "vazir_black" to FontWeight.Black,
)

val Poppins: FontFamily = fontFamilyOf(
    "poppins_semibold" to FontWeight.SemiBold,
    "poppins_bold" to FontWeight.Bold,
)

@OptIn(ExperimentalTextApi::class)
val Orbitron: FontFamily = fontRes("orbitron").takeIf { it != 0 }?.let { id ->
    FontFamily(Font(id, FontWeight.Black, variationSettings = FontVariation.Settings(FontVariation.weight(900))))
} ?: FontFamily.Default
