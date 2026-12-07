package cafe.kankipro.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/*
 * حالت DNS کانکی («رفع تحریم»)
 * ----------------------------
 * VPN نیست: فقط DNS گوشی عوض می‌شود. اسم سایت‌های تحریمی IP سرور کانکی را جواب می‌گیرند و سرور
 * اتصال‌شان را رد می‌کند؛ بقیه‌ی اینترنت مستقیم و با سرعت کامل خود گوشی می‌رود.
 *
 * سرور فقط به IPهای ثبت‌شده جواب می‌دهد، پس اول IP گوشی با آدرس ثبت (register) ثبت می‌شود و هر بار که
 * شبکه عوض شد (یا سرور REFUSED داد) دوباره ثبت می‌شود. اول ریلی داخل ایران امتحان می‌شود، اگر جواب
 * نداد سرور خارج.
 *
 * پشت دکمه‌ی اتصال یک VPN خیلی کوچک بالا می‌آید که فقط یک آدرس DNS ساختگی (10.111.0.53) را می‌گیرد:
 * سؤال‌های DNS به سرور کانکی فرستاده می‌شوند و هیچ ترافیک دیگری از VPN رد نمی‌شود.
 * راه دیگر بدون برنامه: Private DNS اندروید با آدرس اختصاصی کاربر (DoT).
 */
object KankiDns {
    const val FAKE = "10.111.0.53"
    private const val TUN_IP = "10.111.0.2"

    fun isDns(text: String) = text.lines().any { it.trim().equals("[KankiDNS]", ignoreCase = true) }

    /**
     * ۱.۴۶: «Private DNS» اندروید روی یک نام (حالت سخت‌گیر) همه‌ی سؤال‌های DNS را مستقیم به همان سرور می‌فرستد و DNS
     * کانکی دور زده می‌شود (سایت‌های تحریمی باز نمی‌شوند، بی هیچ خطایی). اسم آن سرور، یا null وقتی خاموش/خودکار است
     * یا همان DNS خصوصی خود کانکی است (آدرس DoT کاربر).
     */
    fun strictPrivateDns(ctx: Context, own: List<DnsServer>): String? {
        if (android.os.Build.VERSION.SDK_INT < 28) return null
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return null
        val net = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(net)
        // روی VPN خودمان (یک اتصال قبلی) سؤال نمی‌شود: تصمیم با شبکه‌ی واقعی است
        if (caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return null
        val name = cm.getLinkProperties(net)?.privateDnsServerName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val ours = own.any { s -> listOf(s.dot, s.host).any { h -> h.isNotBlank() && (name == h.lowercase() || name.endsWith("." + h.lowercase())) } }
        return if (ours) null else name
    }

    /** ترتیب امتحان: ریلی‌ها (داخل ایران) اول، بعد خروجی‌ها */
    fun ordered(info: DnsInfo, preferId: String? = null): List<DnsServer> =
        info.servers.sortedWith(compareBy({ if (it.id == preferId) 0 else 1 }, { if (it.role == "relay") 0 else 1 }))

    /**
     * متنی که موتور اتصال می‌گیرد: هر خط Server = <ip> <آدرس ثبت HTTP>
     * apps: فقط این برنامه‌ها اینترنت دارند (از راه DNS کانکی)؛ بقیه‌ی برنامه‌ها تا خاموش شدن DNS بی‌اینترنت‌اند.
     * خالی یعنی مثل قبل: همه‌ی برنامه‌ها از DNS کانکی استفاده می‌کنند و چیزی بسته نمی‌شود.
     */
    fun wrap(list: List<DnsServer>, apps: List<String> = emptyList(), block: Boolean = false): String = buildString {
        append("[Interface]\n[KankiDNS]\n")
        if (apps.isNotEmpty()) {
            append("IncludedApplications = ").append(apps.joinToString(", ")).append('\n')
            // بستن بقیه‌ی برنامه‌ها ترافیک برنامه‌های انتخابی را هم از tun2socks داخل گوشی رد می‌کند (پینگ بالاتر)
            if (block) append("BlockOthers = 1\n")
        }
        // ۱.۴۵.۲: Server = <ip> <ثبت https یا -> <ثبت http یا -> (https اول؛ http فقط اگر https نشد)
        list.filter { it.ip.isNotBlank() && (it.register.startsWith("https://") || it.registerHttp.startsWith("http://")) }.forEach {
            append("Server = ").append(it.ip).append(' ').append(it.register.takeIf { r -> r.startsWith("https://") } ?: "-")
                .append(' ').append(it.registerHttp.takeIf { r -> r.startsWith("http://") } ?: "-").append('\n')
        }
    }

    /**
     * IP فعلی گوشی را روی یک سرور ثبت می‌کند؛ زمان پاسخ (میلی‌ثانیه) یا null.
     * protect: وقتی VPN بالاست، سوکت باید بیرون از VPN برود.
     */
    fun register(registerHttp: String, protect: ((Socket) -> Unit)? = null): Long? {
        if (!registerHttp.startsWith("http://") && !registerHttp.startsWith("https://")) return null
        val t0 = System.currentTimeMillis()
        return runCatching {
            val (st, _) = PlainHttp.request("GET", registerHttp, mapOf("User-Agent" to "KankiVPN-Android"), null, prepare = protect, timeoutMs = 6000)
            if (st in 200..299) System.currentTimeMillis() - t0 else null
        }.getOrNull()
    }

    /**
     * ۱.۴۵.۲: ثبت روی https (نام سرور DNS، توکن رمزشده در راه)؛ http روی IP فقط وقتی سرور https ندارد یا جواب نداد
     * (پنلی که http را بسته، آدرس http را دیگر نمی‌فرستد).
     */
    fun register(s: DnsServer, protect: ((Socket) -> Unit)? = null): Long? {
        val https = s.register.takeIf { it.startsWith("https://") }
        if (https != null) register(https, protect)?.let { return it }
        return if (s.registerHttp.startsWith("http://")) register(s.registerHttp, protect) else null
    }


    // ------------------------------------------------------------------ the DNS-only VPN

    /** urls: where to register on this server, https first ("-" = nothing to register: an open server) */
    class Target(val ip: InetAddress, val urls: List<String>) {
        val open get() = urls.all { it == "-" }
    }

    /** شمارنده‌ها برای نمایش (دریافت، ارسال) */
    val rx = AtomicLong()
    val tx = AtomicLong()

    /** نام/آی‌پی سروری که الان به آن وصل است */
    @Volatile var activeIp: String? = null

    /**
     * کارت شبکه‌ی VPN را با یک مسیر (فقط DNS ساختگی) بالا می‌آورد و سؤال‌ها را جواب می‌دهد تا وقتی
     * کارت بسته شود. روی رشته‌ی پس‌زمینه صدا زده شود.
     */
    fun buildTun(svc: VpnService, excluded: List<String>, included: List<String> = emptyList()): ParcelFileDescriptor {
        val b = svc.Builder()
            .setSession("Kanki · DNS")
            .setMtu(1500)
            .addAddress(TUN_IP, 32)
            .addRoute(FAKE, 32)
            .addDnsServer(FAKE)
        // اندروید اجازه نمی‌دهد هر دو فهرست با هم باشند: «فقط این برنامه‌ها» مقدم است
        if (included.isNotEmpty()) included.forEach { pkg -> runCatching { b.addAllowedApplication(pkg) } }
        else excluded.forEach { pkg -> runCatching { b.addDisallowedApplication(pkg) } }
        if (android.os.Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        return b.establish() ?: error("VPN permission is missing")
    }

    /** آدرس داخلی کارت شبکه (برای tun2socks در حالت بستن برنامه‌ها) */
    const val GATE_IP = TUN_IP

    /**
     * حالت «فقط برنامه‌های انتخابی»: همه‌ی ترافیک (IPv4 و IPv6) همه‌ی برنامه‌ها وارد VPN می‌شود؛
     * AppGate فقط برنامه‌های مجاز را به tun2socks (و از آن‌جا مستقیم به اینترنت) می‌فرستد و بقیه را دور می‌ریزد.
     * IPv6 آدرس ندارد، پس هیچ برنامه‌ای از راه IPv6 هم بیرون نمی‌رود. خود این برنامه (و هسته‌ی Xray که
     * اتصال‌های مستقیم را برقرار می‌کند) بیرون از VPN است.
     */
    fun buildGateTun(svc: VpnService, mtu: Int): ParcelFileDescriptor {
        val b = svc.Builder()
            .setSession("Kanki · DNS")
            .setMtu(mtu)
            .addAddress(TUN_IP, 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(FAKE)
        runCatching { b.addRoute("::", 0) }
        runCatching { b.addDisallowedApplication(svc.packageName) }
        if (android.os.Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        return b.establish() ?: error("VPN permission is missing")
    }

    class Forwarder(private val svc: VpnService, private val tun: ParcelFileDescriptor, private val targets: List<Target>) {
        // ۱.۳۷ (بررسی امنیتی): صف محدود؛ برنامه‌ای که پشت سر هم بسته به DNS می‌فرستد دیگر حافظه‌ی برنامه را پر نمی‌کند
        // (سؤال‌های اضافه دور ریخته می‌شوند، مثل گم شدن یک بسته‌ی UDP)
        private val pool = java.util.concurrent.ThreadPoolExecutor(
            16, 16, 30, java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.ArrayBlockingQueue(256), java.util.concurrent.ThreadPoolExecutor.DiscardPolicy(),
        )
        private val cur = AtomicInteger(0)
        private val fails = AtomicInteger(0)
        @Volatile private var running = true
        private val out = FileOutputStream(tun.fileDescriptor)
        private val fake = InetAddress.getByName(FAKE).address

        fun stop() {
            running = false
            pool.shutdownNow()
        }

        private val regLock = Any()
        /** when the last registration round started (nanoTime); null = never */
        @Volatile private var regAt: Long? = null

        /**
         * سرور فعلی را دوباره ثبت می‌کند؛ اگر نشد، سرور بعدی. One round at a time, and none within [REG_COOLDOWN_MS] of the
         * last: on a network switch every pool thread sees REFUSED at once, and only the first registers (the rest wait for
         * it and then ask the server it chose).
         */
        fun reregister() = synchronized(regLock) {
            val now = System.nanoTime()
            val last = regAt
            if (!running || (last != null && now - last < REG_COOLDOWN_MS * 1_000_000L)) return@synchronized
            regAt = now
            for (k in targets.indices) {
                val i = (cur.get() + k) % targets.size
                val t = targets[i]
                if (t.open || t.urls.any { u -> u != "-" && register(u) { svc.protect(it) } != null }) {
                    cur.set(i)
                    activeIp = targets[i].ip.hostAddress
                    fails.set(0)
                    return@synchronized
                }
            }
        }

        fun run() {
            val inp = FileInputStream(tun.fileDescriptor)
            val buf = ByteArray(32767)
            while (running) {
                val n = try { inp.read(buf) } catch (e: java.io.IOException) {
                if (running) android.util.Log.w("KankiDns", "tun read: ${e.javaClass.simpleName}")
                break
            }
                if (n < 0) break
                handle(buf, n)
            }
        }

        /**
         * اگر این بسته سؤال DNS به آدرس ساختگی باشد، جوابش (در پس‌زمینه) داده می‌شود و true برمی‌گردد.
         * بافر بعد از برگشتن دوباره استفاده می‌شود، پس هر چه لازم است همین‌جا کپی می‌شود.
         */
        fun handle(pkt: ByteArray, n: Int): Boolean {
            if (n <= 28) return false
            val v = (pkt[0].toInt() shr 4) and 0xf
            if (v != 4 || pkt[9].toInt() != 17) return false
            val ihl = (pkt[0].toInt() and 0xf) * 4
            if (ihl < 20 || n < ihl + 8 || !(pkt[16] == fake[0] && pkt[17] == fake[1] && pkt[18] == fake[2] && pkt[19] == fake[3])) return false
            val dport = ((pkt[ihl + 2].toInt() and 0xff) shl 8) or (pkt[ihl + 3].toInt() and 0xff)
            if (dport != 53) return false
            val sport = ((pkt[ihl].toInt() and 0xff) shl 8) or (pkt[ihl + 1].toInt() and 0xff)
            val total = ((pkt[2].toInt() and 0xff) shl 8) or (pkt[3].toInt() and 0xff)
            val end = minOf(total, n)
            // a DNS message has a 12-byte header at least: anything shorter (or past 4 KiB) is dropped, never asked
            if (end - ihl - 8 < 12 || end - ihl - 8 > 4096) return true
            val query = pkt.copyOfRange(ihl + 8, end)
            val src = pkt.copyOfRange(12, 16)
            tx.addAndGet(query.size.toLong())
            // a full queue drops the query (DiscardPolicy, like a lost UDP packet); after stop() the pool refuses it
            try { pool.execute { answer(query, src, sport) } } catch (e: java.util.concurrent.RejectedExecutionException) {
                if (running) android.util.Log.w("KankiDns", "query refused: ${e.javaClass.simpleName}")
            }
            return true
        }

        private fun ask(t: Target, q: ByteArray): ByteArray? = runCatching {
            DatagramSocket().use { s ->
                svc.protect(s)
                // جواب فقط از همان سرور DNS (نه هر کسی که شماره‌ی سؤال را حدس بزند)
                s.connect(t.ip, 53)
                s.send(DatagramPacket(q, q.size, t.ip, 53))
                answerOf(q, ASK_MS) { left ->
                    s.soTimeout = left
                    val rb = ByteArray(4096)
                    val p = DatagramPacket(rb, rb.size)
                    s.receive(p)
                    rb.copyOf(p.length)
                }
            }
        }.getOrNull()

        /**
         * the answer to [q] (same id, 12 bytes at least) within [budgetMs] in all: stray datagrams never extend the wait,
         * and stop() ends it. recv(left) reads one datagram, waiting at most left ms.
         */
        internal fun answerOf(q: ByteArray, budgetMs: Int, recv: (Int) -> ByteArray): ByteArray? {
            val end = System.nanoTime() + budgetMs * 1_000_000L
            while (running) {
                val left = ((end - System.nanoTime()) / 1_000_000L).toInt()
                if (left <= 0) return null
                val r = try { recv(left) } catch (e: java.net.SocketTimeoutException) { return null }
                if (r.size >= 12 && r[0] == q[0] && r[1] == q[1]) return r
            }
            return null
        }

        private fun answer(q: ByteArray, src: ByteArray, sport: Int) {
            var r = ask(targets[cur.get()], q)
            // REFUSED (5): the server does not know this address yet (new network): register and ask again
            if (r != null && (r[3].toInt() and 0xf) == 5) {
                reregister()
                r = ask(targets[cur.get()], q)
            }
            if (r == null) {
                if (fails.incrementAndGet() >= 3) reregister()
                r = targets.indices.filter { it != cur.get() }.firstNotNullOfOrNull { ask(targets[it], q) } ?: return
            } else fails.set(0)
            rx.addAndGet(r.size.toLong())
            val pkt = udpPacket(fake, src, 53, sport, r)
            synchronized(out) {
                try { out.write(pkt) } catch (e: java.io.IOException) {
                    if (running) android.util.Log.w("KankiDns", "tun write: ${e.javaClass.simpleName}")
                }
            }
        }

        companion object {
            /** the whole wait for one DNS answer, however many stray datagrams arrive */
            const val ASK_MS = 2500
            const val REG_COOLDOWN_MS = 5000L
        }

        private fun udpPacket(from: ByteArray, to: ByteArray, sp: Int, dp: Int, data: ByteArray): ByteArray {
            val len = 28 + data.size
            val p = ByteArray(len)
            p[0] = 0x45; p[2] = (len shr 8).toByte(); p[3] = len.toByte()
            p[6] = 0x40; p[8] = 64; p[9] = 17
            System.arraycopy(from, 0, p, 12, 4); System.arraycopy(to, 0, p, 16, 4)
            var sum = 0
            for (i in 0 until 20 step 2) sum += ((p[i].toInt() and 0xff) shl 8) or (p[i + 1].toInt() and 0xff)
            while (sum shr 16 != 0) sum = (sum and 0xffff) + (sum shr 16)
            val ck = sum.inv() and 0xffff
            p[10] = (ck shr 8).toByte(); p[11] = ck.toByte()
            p[20] = (sp shr 8).toByte(); p[21] = sp.toByte(); p[22] = (dp shr 8).toByte(); p[23] = dp.toByte()
            val ul = 8 + data.size
            p[24] = (ul shr 8).toByte(); p[25] = ul.toByte()
            // UDP checksum 0 = none (allowed on IPv4)
            System.arraycopy(data, 0, p, 28, data.size)
            return p
        }
    }
}
