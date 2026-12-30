package cafe.kankipro.vpn

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FontWeightTest {
    /** Compose's own resolver with empty caches (its hook for tests): every font is loaded from its file again */
    private fun fresh(ctx: Context): FontFamily.Resolver =
        Class.forName("androidx.compose.ui.text.font.FontFamilyResolver_androidKt")
            .getMethod("emptyCacheFontFamilyResolver", Context::class.java).invoke(null, ctx) as FontFamily.Resolver

    /** how much of the paper a Persian word covers */
    private fun ink(weight: FontWeight): Long {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val paper = Bitmap.createBitmap(700, 200, Bitmap.Config.ARGB_8888)
        val pen = Paint().apply {
            typeface = fresh(ctx).resolve(Vazir, weight).value as Typeface
            textSize = 100f
        }
        Canvas(paper).drawText("اشتراک من", 20f, 130f, pen)
        val dots = IntArray(paper.width * paper.height)
        paper.getPixels(dots, 0, paper.width, 0, 0, paper.width, paper.height)
        return dots.sumOf { (it ushr 24).toLong() }
    }

    // the first 1.57.7 had one variable file for all weights, and on a real phone the Persian texts were thin: Compose 1.7 drops the weight
    // of a variable font without a word when the last one it loaded had the same
    @Test
    fun every_persian_weight_is_its_own_however_often_it_is_loaded() {
        val weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold, FontWeight.Black)
        val first = weights.map { w -> ink(w).also { assertEquals("$w, loaded again", it, ink(w)) } }
        first.zipWithNext().forEachIndexed { i, (thin, bold) -> assertTrue("${weights[i + 1]} is not bolder than ${weights[i]}: $first", bold > thin) }
    }
}
