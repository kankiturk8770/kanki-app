package cafe.kankipro.vpn

import android.content.Context
import java.io.File

/**
 * فایل تنظیمات hev-socks5-tunnel (tun2socks). کتابخانه تنظیمش را فقط از فایل می‌خواند، روی رشته‌ی خودش و کمی بعد از شروع؛ پس هر
 * اجرا فایل خودش را با نام تصادفی دارد (در noBackupFilesDir، فقط برای همین برنامه)، و وقتی خواندنش قطعی شد یا تونل پایین آمد پاک
 * می‌شود. در آن فقط آدرس و رمز تصادفی پراکسی محلی همین اتصال است، نه کلید یا رمز کاربر.
 */
internal object HevConfig {
    const val PREFIX = "hev-"
    const val SUFFIX = ".yaml"
    /** نسخه‌های پیش از ۱.۵۵: یک نام ثابت در filesDir */
    private const val OLD = "hev.yaml"

    /**
     * pipeline: سه پیام دست‌دادن با پراکسی محلی یک‌جا می‌روند. بدون آن hev دو پیام اول را با MSG_MORE می‌فرستد و منتظر جواب
     * می‌ماند؛ سیستم‌عامل هر کدام را ۲۰۰ms نگه می‌دارد و هر اتصال تازه (سایت، DNS، بازی) ۴۰۰ms دیرتر شروع می‌شود.
     */
    fun text(mtu: Int, socks: LocalSocks): String =
        "tunnel:\n  mtu: $mtu\n  ipv4: 198.18.0.1\nsocks5:\n  port: ${socks.port}\n  address: ${socks.auth.host}\n  udp: 'udp'\n  pipeline: true\n" +
            "  username: '${socks.auth.user}'\n  password: '${socks.auth.pass}'\n" +
            "misc:\n  task-stack-size: 81920\n"

    /** فایل تازه‌ی همین اجرا؛ مانده‌های قبلی اول پاک می‌شوند */
    fun write(ctx: Context, mtu: Int, socks: LocalSocks): File {
        clear(ctx)
        return File.createTempFile(PREFIX, SUFFIX, ctx.noBackupFilesDir).apply { writeText(text(mtu, socks)) }
    }

    fun clear(ctx: Context) {
        (files(ctx.noBackupFilesDir) + File(ctx.filesDir, OLD)).forEach { remove(it) }
    }

    fun files(dir: File): List<File> = dir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }.orEmpty().toList()

    fun remove(f: File) {
        if (f.exists() && !f.delete()) android.util.Log.w("KankiVPN", "${f.name} not removed")
    }
}
