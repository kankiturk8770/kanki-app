package cafe.kankipro.vpn

import android.app.Application

/** کلاس برنامه: قبل از هر صفحه یا سرویسی اجرا می‌شود */
class KankiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Motion.init(this)
        Seal.init(this)
    }
}
