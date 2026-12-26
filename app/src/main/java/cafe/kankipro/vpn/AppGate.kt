package cafe.kankipro.vpn

import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetSocketAddress

/*
 * دروازه‌ی گیمینگ («فقط بازی‌ها اینترنت داشته باشند»)
 * -----------------------------------------------------------------------------
 * همه‌ی برنامه‌ها وارد VPN می‌شوند. این کلاس هر بسته را از کارت شبکه‌ی VPN می‌خواند، صاحب اتصال را
 * با ConnectivityManager.getConnectionOwnerUid (اندروید ۱۰ به بالا) پیدا می‌کند و:
 *   بازی‌ها و سرویس‌های گوگل ← بسته به هسته‌ی WireGuard/AmneziaWG (libawg.so) می‌رود
 *   هر برنامه‌ی دیگر        ← بسته دور ریخته می‌شود (آن برنامه اینترنت ندارد)
 * بین این کلاس و هسته یک جفت سوکت SEQPACKET است که مرز بسته‌ها را مثل کارت شبکه نگه می‌دارد؛ هسته به‌جای کارت شبکه سر دیگر همین
 * جفت را می‌گیرد. سؤال‌های DNS به سرورهای DNS خود VPN همیشه رد می‌شوند، چون از طرف سرویس DNS خود اندروید فرستاده می‌شوند.
 *
 * بی‌اثر روی پینگ بازی:
 *   - صاحب هر اتصال فقط بار اول پرسیده می‌شود و در حافظه می‌ماند (بسته‌های بعدی بازی فقط یک جست‌وجوی جدول‌اند). پرسش از سیستم
 *     هیچ‌وقت روی رشته‌ی بسته‌ها نیست ([GateRules])، پس بازی پشت اتصال تازه‌ی برنامه‌های دیگر یا پرسش دوباره‌ی خودش نمی‌ماند؛
 *     اتصالی که صاحبش معلوم نشد تا ۲۵۰ میلی‌ثانیه دوباره پرسیده نمی‌شود. The answer is kept only for a while (UDP 30 s,
 *     TCP 60 s, and a TCP connection's entry goes with its FIN/RST): a local port the system hands to another app later is
 *     asked again, so a closed app never rides on a game's old entry and a game is never refused for a closed app's.
 *   - بسته‌ی برنامه‌ی بسته‌شده همان‌جا دور ریخته می‌شود و به هسته نمی‌رسد.
 *   - به TCP برنامه‌ی بسته‌شده (فقط وقتی صاحبش معلوم است) فوری RST و به UDP آن «پورت در دسترس نیست» (ICMP) برمی‌گردد، تا برنامه
 *     بفهمد اینترنت ندارد و پشت سر هم دوباره نفرستد (پردازنده و صف کارت شبکه برای بازی خالی می‌ماند).
 *   - راه هسته ([CorePipe]) هیچ‌وقت نگه نمی‌دارد: هسته‌ای که لحظه‌ای نمی‌خواند (بار زیاد، اجرای دوباره پس از عوض شدن شبکه) فقط بسته‌ی
 *     اضافه را از دست می‌دهد و دروازه برای بسته‌ی بعدی بازی آزاد می‌ماند.
 *   - رشته‌های دروازه اولویت بالا دارند.
 */
class AppGate(
    private val svc: VpnService,
    private val tun: ParcelFileDescriptor,
    allowedUids: Set<Int>,
    /** سرورهای DNS همین VPN (IPv4)؛ فقط DNS به این‌ها بی‌پرسیدن صاحب رد می‌شود */
    dnsServers: Collection<String>,
) {
    /**
     * ۱.۳۷ (بررسی امنیتی): قبلاً هر بسته به پورت ۵۳ یا ۸۵۳ به هر مقصدی رد می‌شد، پس برنامه‌ی بسته‌شده با سرور خودش روی همین پورت‌ها
     * اینترنت داشت. حالا فقط مقصدهای DNS خود VPN بی‌پرسش؛ بقیه‌ی ۵۳/۸۵۳ هم صاحبشان پرسیده می‌شود (صاحب نامعلوم: مثل قبل رد می‌شود
     * تا DNS بازی هیچ‌وقت نخوابد، ولی برنامه‌ای که صاحبش معلوم و بسته است، بسته می‌ماند).
     */
    private val dnsDst: Set<Long> = dnsServers.mapNotNull { d ->
        runCatching { (java.net.InetAddress.getByName(d) as? java.net.Inet4Address)?.address }.getOrNull()?.let { a ->
            ((a[0].toLong() and 0xff) shl 24) or ((a[1].toLong() and 0xff) shl 16) or ((a[2].toLong() and 0xff) shl 8) or (a[3].toLong() and 0xff)
        }
    }.toSet()

    companion object {
        private const val IDLE_MS = 500

        /** شناختن صاحب هر اتصال از اندروید ۱۰ ممکن است */
        val supported: Boolean get() = Build.VERSION.SDK_INT >= 29

        /** شناسه‌ی کاربری (uid) برنامه‌ها از روی اسم بسته */
        fun uidsOf(svc: VpnService, pkgs: Collection<String>): Set<Int> {
            val pm = svc.packageManager
            return pkgs.mapNotNull { p -> runCatching { pm.getApplicationInfo(p, 0).uid }.getOrNull() }.toSet()
        }

        /**
         * جفت سوکت SEQPACKET که سر دروازه‌اش (اولی) منتظر نمی‌ماند (O_NONBLOCK؛ سر دیگر را خود هسته همین‌طور می‌کند). Os.fcntlInt از
         * اندروید ۱۱ عمومی است؛ روی ۱۰ جفت از همان اول با این پرچم ساخته می‌شود.
         */
        private fun packetPair(): Array<ParcelFileDescriptor> = when {
            Build.VERSION.SDK_INT >= 30 -> ParcelFileDescriptor.createReliableSocketPair().also { pair ->
                try {
                    Os.fcntlInt(pair[0].fileDescriptor, OsConstants.F_SETFL, OsConstants.O_NONBLOCK)
                } catch (e: ErrnoException) {
                    pair.forEach { it.close() }
                    throw e
                }
            }
            Build.VERSION.SDK_INT >= 29 -> {
                val gate = FileDescriptor()
                val core = FileDescriptor()
                val type = OsConstants.SOCK_SEQPACKET or OsConstants.SOCK_NONBLOCK or OsConstants.SOCK_CLOEXEC
                Os.socketpair(OsConstants.AF_UNIX, type, 0, gate, core)
                try { arrayOf(ParcelFileDescriptor.dup(gate), ParcelFileDescriptor.dup(core)) } finally { Os.close(gate); Os.close(core) }
            }
            else -> error("the games gate needs Android 10")   // «GameOnly» is ignored there (supported)
        }
    }

    private val pair: Array<ParcelFileDescriptor> = packetPair()

    /** سر دیگر جفت سوکت؛ به‌جای کارت شبکه به هسته‌ی libawg داده می‌شود */
    val inner: ParcelFileDescriptor get() = pair[1]

    private val cm: ConnectivityManager? = svc.getSystemService(ConnectivityManager::class.java)
    private val tunOut = FileOutputStream(tun.fileDescriptor)
    private val core = CorePipe({ p, n -> Os.write(pair[0].fileDescriptor, p, 0, n) }) { lost("core", it) }
    private val rules = GateRules(allowedUids, dnsDst, ::owner, core::send, ::toApp)
    @Volatile private var running = true

    fun start() {
        Thread({ GateRules.urgent(); outbound() }, "kanki-gate-out").start()
        Thread({ GateRules.urgent(); inbound() }, "kanki-gate-in").start()
    }

    /** بعد از خاموش شدن hev صدا زده شود */
    fun stop() {
        running = false
        rules.close()
        runCatching { pair[0].close() }
        runCatching { pair[1].close() }
    }

    /** a loop that ends while the gate should run leaves the games without internet: said once, and the health check brings it back */
    private fun ended(what: String, e: Exception) {
        if (running) android.util.Log.w("KankiGate", "$what: ${e.javaClass.simpleName}")
    }

    /** برنامه‌ها ← اینترنت */
    private fun outbound() {
        val inp = FileInputStream(tun.fileDescriptor)
        val buf = ByteArray(65535)
        while (running) {
            val n = try { inp.read(buf) } catch (e: java.io.IOException) { ended("read", e); break }
            if (n < 0) break
            if (n == 0) { awaitPacket(tun.fileDescriptor); continue }
            rules.packet(buf, n)
        }
    }

    /**
     * the VPN card and the gate's end of the socket pair are non-blocking: reading an empty one gives 0 bytes at once, and going
     * straight back to it kept a core at 100 % whenever no packet was on its way. The thread sleeps in the system until the next
     * packet instead (it wakes at once), and looks up now and then so a closed gate always ends.
     */
    private fun awaitPacket(from: FileDescriptor) {
        val poll = StructPollfd().apply { fd = from; events = OsConstants.POLLIN.toShort() }
        try {
            Os.poll(arrayOf(poll), IDLE_MS)
        } catch (e: ErrnoException) {
            ended("poll", e)   // a closed card or socket: the next read ends the loop
        }
    }

    /** اینترنت ← برنامه‌ها */
    private fun inbound() {
        val inp = FileInputStream(pair[0].fileDescriptor)
        val buf = ByteArray(65535)
        while (running) {
            val n = try { inp.read(buf) } catch (e: java.io.IOException) { ended("read", e); break }
            if (n < 0) break
            if (n == 0) { awaitPacket(pair[0].fileDescriptor); continue }
            toApp(buf, n)
        }
    }

    private fun toApp(p: ByteArray, n: Int = p.size) {
        try { synchronized(tunOut) { tunOut.write(p, 0, n) } } catch (e: java.io.IOException) { lost("card", e) }
    }

    @Volatile private var saidLost = false

    private fun lost(where: String, e: Exception) {
        if (!running || saidLost) return
        saidLost = true
        val why = (e as? ErrnoException)?.let { OsConstants.errnoName(it.errno) } ?: e.javaClass.simpleName
        android.util.Log.w("KankiGate", "a packet to the $where was lost: $why")
    }

    /** صاحب اتصال؛ -1 اگر معلوم نشد */
    private fun owner(proto: Int, local: InetSocketAddress, remote: InetSocketAddress): Int {
        val c = cm ?: return -1
        return try {
            if (Build.VERSION.SDK_INT >= 29) c.getConnectionOwnerUid(proto, local, remote) else -1
        } catch (e: RuntimeException) {
            -1   // the system could not say: the packet waits for the next answer, it never passes
        }
    }
}

/**
 * راه هسته: هر [write] یک بسته‌ی کامل روی سوکت SEQPACKET است، یا هیچ. دو رشته از این راه می‌فرستند (بسته‌ها و پرسیدن صاحب)، پس یکی‌یکی.
 *
 * سوکت منتظر نمی‌ماند: وقتی صفش پر است (EAGAIN) فقط همین بسته می‌رود، مثل هر بسته‌ی گم‌شده در راه، و رشته‌ی دروازه همان لحظه سراغ بسته‌ی بعدی
 * است. سوکت بسته را هم خواندن بعدی دروازه می‌بیند و حلقه تمام می‌شود؛ [lost] فقط گزارش است.
 */
internal class CorePipe(private val write: (packet: ByteArray, size: Int) -> Unit, private val lost: (Exception) -> Unit) {
    fun send(p: ByteArray, n: Int) {
        try {
            synchronized(this) { write(p, n) }
        } catch (e: ErrnoException) {
            lost(e)
        } catch (e: java.io.IOException) {
            lost(e)
        }
    }
}
