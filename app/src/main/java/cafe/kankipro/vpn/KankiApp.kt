package cafe.kankipro.vpn

import android.app.Application
import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

/** کلاس برنامه: قبل از هر صفحه یا سرویسی اجرا می‌شود */
class KankiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Motion.init(this)
        Seal.init(this)
    }
}

/**
 * «همیشه‌روشن» اندروید: وقتی خود سیستم سرویس VPN را بالا می‌آورد (مثلاً بعد از روشن شدن گوشی)،
 * با آخرین کانفیگ وصل‌شده دوباره وصل می‌شویم. بدون این، با کیل‌سوییچ روشن اینترنت کاربر کامل قطع می‌ماند.
 */
object AlwaysOn {
    private val busy = AtomicBoolean(false)

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (!busy.compareAndSet(false, true)) return
        // اتصال روی رشته‌ی اصلی ممنوع است (HyEngine.up روی آن خطا می‌دهد)
        Thread({
            try {
                val cfg = LastConfig.cfg(app)
                if (cfg != null && !VpnEngine.isUp()) {
                    try {
                        VpnEngine.upBlocking(app, cfg)
                        KankiNotif.show(app, LastConfig.title(app), tr("متصل"))
                    } catch (e: Exception) {
                        android.util.Log.w("KankiVPN", "always-on: ${e.javaClass.simpleName}")
                    }
                    KankiTileService.requestRefresh(app)
                }
            } finally {
                busy.set(false)
            }
        }, "kanki-always-on").start()
    }
}
