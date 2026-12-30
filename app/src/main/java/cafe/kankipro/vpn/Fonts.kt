package cafe.kankipro.vpn

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

// ------------------------------------------------------------------ فونت‌ها
// فونت فارسی (وزیرمتن، یک فایل متغیر با همه‌ی وزن‌ها) داخل خود مخزن است: app/src/main/res/font/vazirmatn.ttf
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

/** چند وزن از یک فایل متغیر: هر وزن همان محور wght فونت است، نه پررنگ‌کردن مصنوعی گوشی */
@OptIn(ExperimentalTextApi::class)
private fun variableFamily(name: String, vararg weights: FontWeight): FontFamily {
    val id = fontRes(name)
    if (id == 0) return FontFamily.Default
    return FontFamily(weights.map { Font(id, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) })
}

val Vazir: FontFamily = variableFamily(
    "vazirmatn", FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold, FontWeight.Black,
)

val Poppins: FontFamily = fontFamilyOf(
    "poppins_semibold" to FontWeight.SemiBold,
    "poppins_bold" to FontWeight.Bold,
)

val Orbitron: FontFamily = variableFamily("orbitron", FontWeight.Black)
