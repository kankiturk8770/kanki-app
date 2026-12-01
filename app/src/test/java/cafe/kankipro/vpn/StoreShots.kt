package cafe.kankipro.vpn

import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * ۱.۴۷: فروشگاه دو مرحله‌ای روی صفحه‌ی ورود (همان LoginScreen واقعی با لوگوی K پشتش) روی گوشی کوتاه (۳۶۰×۶۴۰dp) و
 * معمولی (۳۶۰×۸۰۰dp): پنجره دقیقاً وسط صفحه، کاملاً داخل صفحه، و دکمه‌ی پایینش همیشه دیده می‌شود. عکس‌ها در
 * app/build/shots با پیشوند store-.
 */
abstract class StoreShotsBase : ShotsBase() {
    private val plans = listOf(
        AppApi.Plan(1, "VIP", 50.0, 30, 1, 190_000, ""),
        AppApi.Plan(2, "VIP", 100.0, 30, 2, 270_000, "پرفروش"),
        AppApi.Plan(3, "VIP", 200.0, 60, 2, 470_000, ""),
        AppApi.Plan(4, "VIP", 300.0, 90, 3, 680_000, "ویژه"),
    )

    /** step 1 = plans; step 2 = the price card (null quote = still reading) and the two payment cards */
    protected fun store(name: String, step: Int, quote: AppApi.Quote?, msg: String? = null) {
        lateinit var st: AppState
        shot(name, "kanki") {
            st = AppState.from(androidx.compose.ui.platform.LocalContext.current)
            st.catalog = AppApi.Catalog("KankiBot", tonEnabled = true, tomanEnabled = true, plans = plans, apkUrl = "", trialOn = true)
            st.storePlan = plans[1]
            st.storeStep = step
            st.quote = quote
            st.quoteBusy = quote == null && msg == null
            st.quoteMsg = msg
            st.storeOpen = true
            LoginScreen(st)
        }
        val root = rule.onRoot().getBoundsInRoot()
        val box = rule.onNodeWithTag("kdialog", useUnmergedTree = true).getBoundsInRoot()
        val near = { a: Dp, b: Dp -> kotlin.math.abs(a.value - b.value) <= 2f }
        assertTrue("$name: inside the screen $box in $root", box.top >= root.top && box.bottom <= root.bottom && box.left >= root.left && box.right <= root.right)
        assertTrue("$name: vertically centred $box in $root", near((box.top + box.bottom) / 2, (root.top + root.bottom) / 2))
        assertTrue("$name: horizontally centred $box in $root", near((box.left + box.right) / 2, (root.left + root.right) / 2))
        assertTrue("$name: clear of the screen edges", box.top - root.top >= 16.dp && root.bottom - box.bottom >= 16.dp)
        if (step == 1) {
            val f = rule.onNodeWithTag("kdialog-footer", useUnmergedTree = true).getBoundsInRoot()
            assertTrue("$name: the continue button is inside the dialog $f in $box", f.top >= box.top && f.bottom <= box.bottom && f.bottom > f.top)
        }
    }

    protected val quote = AppApi.Quote(270_000, 2.70, 100_000, 3.457, "0.781", tonEnabled = true, discountPct = 0)
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
class StoreShotsSmall : StoreShotsBase() {
    @Test fun s1() = store("store-640-1-plans", 1, null)
    @Test fun s2() = store("store-640-2-pay", 2, quote)
    @Test fun s3() = store("store-640-2-loading", 2, null)
    @Test fun s4() = store("store-640-2-error", 2, null, msg = "پرداخت با TON الان در دسترس نیست؛ کمی بعد دوباره امتحان کنید.")
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class StoreShotsTall : StoreShotsBase() {
    @Test fun t1() = store("store-800-1-plans", 1, null)
    @Test fun t2() = store("store-800-2-pay", 2, quote)
}
