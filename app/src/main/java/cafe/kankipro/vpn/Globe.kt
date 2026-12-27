package cafe.kankipro.vpn

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp

/** به‌جای پرچم، وقتی کشوری در کار نیست (انتخاب خودکار، سرور ناشناخته). در اپ [Globe] کشیده می‌شود؛ خود نویسه فقط در متن اعلان سیستم دیده می‌شود */
const val NO_FLAG = "🌐"

/**
 * کره‌ی زمین به رنگ تم، تا لبه‌ی کادرش: دریای تیره، خشکی‌های روشن (اروپا، آفریقا و غرب آسیا) و نوری که از بالا می‌تابد. ایموجی [NO_FLAG] رنگ خود
 * گوشی را داشت و به هیچ تمی نمی‌خورد.
 */
@Composable
fun Globe(modifier: Modifier = Modifier) = Spacer(
    modifier.drawWithCache {
        val r = size.minDimension / 2
        val o = Offset(size.width / 2, size.height / 2)
        val sea = Brush.radialGradient(listOf(lerp(K.BgMid, K.Gold, .52f), lerp(K.BgMid, K.Gold, .14f)), o - Offset(r * .32f, r * .44f), r * 1.6f)
        val land = Brush.linearGradient(listOf(K.GoldLight, K.Gold), Offset(4f, 3f), Offset(20f, 21f))
        val shade = Brush.radialGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(alpha = .60f), center = o - Offset(r * .28f, r * .40f), radius = r * 1.56f)
        val line = K.GoldLight.copy(alpha = .20f)
        val shape = svgPath(LAND)
        onDrawBehind {
            drawCircle(sea, r, o)
            withTransform({ translate(o.x - r, o.y - r); scale(r / 12f, r / 12f, Offset.Zero) }) {
                // یک نصف‌النهار و استوا پشت خشکی‌ها: همین‌قدر که گرد دیده شود
                drawOval(line, Offset(5.6f, 0f), Size(12.8f, 24f), style = Stroke(.5f))
                drawOval(line, Offset(0f, 8.2f), Size(24f, 7.6f), style = Stroke(.5f))
                drawPath(shape, land)
            }
            drawCircle(shade, r, o)
        }
    },
)

/** خشکی‌ها از داده‌ی همان نقشه‌ی اپ (Natural Earth)، از فضا بالای 27 درجه‌ی شمالی و 38 درجه‌ی شرقی، ساده‌شده روی شبکه‌ی ۲۴×۲۴ */
private const val LAND =
    "M15.4 0.3Q15.5 0 15.9 0Q16.4 0 16.5 0.5Q16.6 0.9 16.8 1.1Q17 1.3 17.2 1.3Q17.4 1.3 17.6 1.1Q17.8 0.8 18.1 1Q18.5 1.1 18.6 1.3Q18.7 1.5 18.6 1.6" +
    "Q18.5 1.8 18.2 1.8Q18 1.9 18 2Q18.1 2.2 18.4 2.4Q18.6 2.6 19.1 2.8Q19.6 3 20.1 3.5Q20.6 4.1 21 4.7Q21.3 5.3 21.3 5.6Q21.3 6 21.8 6.6Q22.3 7.2 22.5 7.7" +
    "Q22.8 8.2 22.7 9.3Q22.6 10.3 22.8 10.7Q23 11.1 23.1 11.4Q23.1 11.7 23 11.9Q22.9 12.2 22.6 12.2Q22.3 12.2 21.7 11.7Q21.1 11.2 20.9 11.2" +
    "Q20.7 11.2 20.3 12.1Q19.9 13 19.9 13.7Q19.9 14.5 19.6 14.4Q19.2 14.3 18.8 13.4Q18.4 12.6 17.9 12.2Q17.3 11.9 16.4 12Q15.6 12.1 15.8 12.4" +
    "Q16 12.7 15.9 13.1Q15.7 13.4 15.1 13.9Q14.6 14.3 13.9 14.7Q13.2 15.1 13.3 15.2Q13.5 15.3 14 15.2Q14.5 15.2 14.5 15.3Q14.6 15.5 14.3 16.1" +
    "Q13.9 16.7 13.1 17.5Q12.3 18.3 12.4 19.2Q12.4 20.1 12 20.4Q11.6 20.6 11.5 21Q11.4 21.4 10.9 21.8Q10.5 22.2 10 22.3Q9.5 22.4 9.1 22.3Q8.6 22.1 8.2 21.7" +
    "Q7.8 21.3 7.4 20.6Q7 19.9 7 19.3Q7.1 18.7 6.7 17.9Q6.2 17.1 6.2 16.6Q6.2 16.1 5.7 15.7Q5.2 15.3 4.8 15.2Q4.4 15.2 3.9 15Q3.4 14.8 3.1 14.4" +
    "Q2.8 14 2.6 13.2Q2.5 12.4 2.8 11.6Q3 10.8 4.2 9.8Q5.3 8.9 5.2 8.6Q5.1 8.3 5.3 8Q5.5 7.6 5.6 7.5Q5.8 7.5 6 7.5Q6.3 7.6 6.5 7.5Q6.7 7.3 6.7 7.1" +
    "Q6.7 6.9 6.9 6.7Q7 6.5 7 6Q6.9 5.6 7.2 5.4Q7.6 5.3 7.6 5.7Q7.7 6.2 7.9 6.2Q8.1 6.2 8.5 6Q8.9 5.7 8.9 5.5Q8.8 5.2 8.8 5Q8.9 4.8 9.7 4.3" +
    "Q10.5 3.8 10.8 3.7Q11.2 3.7 11.9 3.9Q12.5 4.2 13.1 4Q13.7 3.7 14 3.3Q14.3 2.9 14.4 2.5Q14.4 2.2 14.9 2.1Q15.3 2 15.4 1.9Q15.6 1.7 15.4 1.2" +
    "Q15.2 0.7 15.4 0.3ZM7.5 8.1Q7.2 8 6.5 8.6Q5.8 9.1 6.5 9.2Q7.3 9.4 7.4 9.8Q7.5 10.2 8 10.5Q8.4 10.9 8.8 10.8Q9.2 10.7 9.7 10.8Q10.1 11 10.4 11" +
    "Q10.7 11.1 11 11Q11.4 10.9 11.4 10.6Q11.5 10.2 10.9 10.1Q10.4 9.9 10.2 9.6Q10 9.3 9.7 9.4Q9.4 9.6 9 9Q8.7 8.3 8.6 8.6Q8.4 8.8 8.1 8.4Q7.8 8.1 7.5 8.1Z" +
    "M7.6 0.3Q7.6 0 9.4 0Q11.3 0 10.8 0.3Q10.3 0.6 10.4 1Q10.6 1.5 10.5 1.7Q10.4 1.9 9.2 2.4Q8 2.9 7.3 2.9Q6.5 2.9 6.5 2.8Q6.5 2.7 6.9 2.3Q7.3 2 8.1 1.8" +
    "Q8.9 1.5 9.2 1.2Q9.4 0.9 9.3 0.9Q9.2 0.8 8.8 1.1Q8.3 1.2 8.1 1.2Q7.9 1.2 7.7 0.9Q7.5 0.6 7.6 0.3ZM5.6 1.4Q5.7 1.1 5.9 1.2Q6 1.2 6.2 1.5Q6.3 1.7 6.1 2" +
    "Q5.9 2.2 5.4 2.7Q4.8 3.2 4.3 3.4Q3.7 3.5 3.5 3.3Q3.3 3.1 3.4 2.8Q3.5 2.5 4.1 2.1Q4.8 1.6 5.2 1.6Q5.5 1.7 5.6 1.4ZM11.4 8.1Q11 8.1 10.8 8.2" +
    "Q10.7 8.3 10.6 8.6Q10.6 8.9 11.2 8.9Q11.9 9 12.1 9Q12.3 9 12.3 8.8Q12.3 8.6 12.1 8.4Q11.8 8.2 11.4 8.1ZM13.7 20.1Q14.2 19.7 14.3 19.8" +
    "Q14.4 19.9 14.3 20.1Q14.3 20.4 14.1 20.8Q13.8 21.2 13.6 21.3Q13.4 21.4 13.2 21.3Q13.1 21.1 13.2 20.8Q13.2 20.4 13.7 20.1ZM12.1 13Q11.5 12.1 11.8 12.9" +
    "Q12 13.8 12.3 14.1Q12.5 14.5 12.7 14.5Q12.8 14.6 12.8 14.2Q12.8 13.9 12.1 13ZM0 14.5Q0 13.3 0.3 14Q0.6 14.8 0.6 15.1Q0.6 15.3 0.5 15.5" +
    "Q0.5 15.6 0.2 15.7Q0 15.8 0 14.5ZM14.1 8.6Q13.8 8 13.6 8.1Q13.5 8.2 13.5 8.3Q13.4 8.5 13.7 9.1Q13.9 9.6 14 9.7Q14.2 9.8 14.3 9.7Q14.5 9.7 14.5 9.5" +
    "Q14.5 9.3 14.1 8.6ZM22.5 13.9Q22.7 13.8 22.9 14.3Q23.1 14.8 23.1 14.9Q23.1 15 23 15Q22.9 15 22.6 14.6Q22.3 14.2 22.3 14.1Q22.4 14 22.5 13.9ZM10.3 5.2" +
    "Q10.2 5 9.8 5.5Q9.4 6 9.5 6.1Q9.6 6.2 9.8 6.2Q9.9 6.1 10.2 5.9Q10.4 5.7 10.4 5.5Q10.4 5.3 10.3 5.2Z"
