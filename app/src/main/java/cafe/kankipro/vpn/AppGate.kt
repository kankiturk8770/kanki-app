package cafe.kankipro.vpn

import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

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
 *   - صاحب هر اتصال فقط بار اول پرسیده می‌شود و در حافظه می‌ماند (بسته‌های بعدی بازی فقط یک جست‌وجوی جدول‌اند)؛
 *     اتصالی که صاحبش معلوم نشد تا ۲۵۰ میلی‌ثانیه دوباره پرسیده نمی‌شود. The answer is kept only for a while (UDP 30 s,
 *     TCP 60 s, and a TCP connection's entry goes with its FIN/RST): a local port the system hands to another app later is
 *     asked again, so a closed app never rides on a game's old entry and a game is never refused for a closed app's.
 *   - بسته‌ی برنامه‌ی بسته‌شده همان‌جا دور ریخته می‌شود و به هسته نمی‌رسد.
 *   - به TCP برنامه‌ی بسته‌شده (فقط وقتی صاحبش معلوم است) فوری RST و به UDP آن «پورت در دسترس نیست» (ICMP) برمی‌گردد، تا برنامه
 *     بفهمد اینترنت ندارد و پشت سر هم دوباره نفرستد (پردازنده و صف کارت شبکه برای بازی خالی می‌ماند).
 *   - دو رشته‌ی دروازه اولویت بالا دارند.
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
        const val UDP_TTL_MS = 30_000L
        const val TCP_TTL_MS = 60_000L

        /** شناختن صاحب هر اتصال از اندروید ۱۰ ممکن است */
        val supported: Boolean get() = Build.VERSION.SDK_INT >= 29

        /** شناسه‌ی کاربری (uid) برنامه‌ها از روی اسم بسته */
        fun uidsOf(svc: VpnService, pkgs: Collection<String>): Set<Int> {
            val pm = svc.packageManager
            return pkgs.mapNotNull { p -> runCatching { pm.getApplicationInfo(p, 0).uid }.getOrNull() }.toSet()
        }
    }

    private val allowed: Set<Int> = allowedUids
    private val pair: Array<ParcelFileDescriptor> = ParcelFileDescriptor.createReliableSocketPair()

    /** سر دیگر جفت سوکت؛ به‌جای کارت شبکه به هسته‌ی libawg داده می‌شود */
    val inner: ParcelFileDescriptor get() = pair[1]

    private val cm: ConnectivityManager? = svc.getSystemService(ConnectivityManager::class.java)
    private val tcpOwners = OwnerCache(TCP_TTL_MS)
    private val udpOwners = OwnerCache(UDP_TTL_MS)
    /** اتصال‌هایی که صاحبشان معلوم نشد ← زمانی که دوباره پرسیده شوند */
    private val unknown = ConcurrentHashMap<Long, Long>()
    private val tunOut = FileOutputStream(tun.fileDescriptor)
    @Volatile private var running = true

    fun start() {
        Thread({ urgent(); outbound() }, "kanki-gate-out").start()
        Thread({ urgent(); inbound() }, "kanki-gate-in").start()
    }

    private fun urgent() {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
    }

    /** بعد از خاموش شدن hev صدا زده شود */
    fun stop() {
        running = false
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
        val out = FileOutputStream(pair[0].fileDescriptor)
        val buf = ByteArray(65535)
        while (running) {
            val n = try { inp.read(buf) } catch (e: java.io.IOException) { ended("read", e); break }
            if (n < 0) break
            if (n == 0) { awaitPacket(); continue }
            if (!pass(buf, n)) {
                // فقط برنامه‌ای که صاحبش معلوم است و مجاز نیست جواب «اینترنت نیست» می‌گیرد؛ اتصالی که صاحبش
                // (لحظه‌ای) معلوم نشد بی‌صدا دور ریخته می‌شود، تا بازی با یک جواب اشتباه قطع نشود
                if (refusable) runCatching { refuse(buf, n) }
                continue
            }
            try { out.write(buf, 0, n) } catch (e: java.io.IOException) { if (!running) break }
        }
    }

    /**
     * the VPN card is non-blocking: reading an empty one gives 0 bytes at once, and going straight back to it kept a core at 100 %
     * whenever no packet was on its way. The thread sleeps in the system until the next packet instead (it wakes at once), and looks
     * up now and then so a closed gate always ends.
     */
    private fun awaitPacket() {
        val poll = StructPollfd().apply { fd = tun.fileDescriptor; events = OsConstants.POLLIN.toShort() }
        try {
            Os.poll(arrayOf(poll), IDLE_MS)
        } catch (e: ErrnoException) {
            ended("poll", e)   // a closed card: the next read ends the loop
        }
    }

    /** اینترنت ← برنامه‌ها */
    private fun inbound() {
        val inp = FileInputStream(pair[0].fileDescriptor)
        val buf = ByteArray(65535)
        while (running) {
            val n = try { inp.read(buf) } catch (e: java.io.IOException) { ended("read", e); break }
            if (n < 0) break
            if (n == 0) continue
            try { synchronized(tunOut) { tunOut.write(buf, 0, n) } } catch (e: java.io.IOException) { if (!running) break }
        }
    }

    private fun b(p: ByteArray, i: Int) = p[i].toInt() and 0xff

    /** آخرین بسته‌ی ردشده مال برنامه‌ای بود که صاحبش معلوم است (فقط روی رشته‌ی خروجی خوانده و نوشته می‌شود) */
    private var refusable = false

    /** later fragments of datagrams whose first fragment passed (outbound thread only) */
    private val frags = Fragments()

    /** این بسته از برنامه‌ی مجاز است؟ */
    private fun pass(p: ByteArray, n: Int): Boolean {
        refusable = false
        val ok = decide(p, n)
        if (ok && n >= 20 && Fragments.offset(p) == 0 && Fragments.more(p)) frags.first(p, System.nanoTime() / 1_000_000L)
        return ok
    }

    private fun decide(p: ByteArray, n: Int): Boolean {
        if (n < 20 || (b(p, 0) shr 4) != 4) return false      // IPv6 روی این کارت آدرس ندارد
        val proto = b(p, 9)
        if (proto != 6 && proto != 17) return false
        val now = System.nanoTime() / 1_000_000L
        // later fragments of a big datagram carry no ports: they follow the verdict of their own first fragment
        if (Fragments.offset(p) != 0) return frags.later(p, now)
        val hl = (b(p, 0) and 0xf) * 4
        if (hl < 20 || n < hl + 4) return false
        val sport = (b(p, hl) shl 8) or b(p, hl + 1)
        val dport = (b(p, hl + 2) shl 8) or b(p, hl + 3)
        val dst = (b(p, 16).toLong() shl 24) or (b(p, 17).toLong() shl 16) or (b(p, 18).toLong() shl 8) or b(p, 19).toLong()
        val dnsPort = dport == 53 || dport == 853
        if (dnsPort && dst in dnsDst) return true
        val key = (dst shl 32) or (dport.toLong() shl 16) or sport.toLong()
        val map = if (proto == 6) tcpOwners else udpOwners
        val uid = map.get(key, now) ?: run {
            val retry = unknown[key]
            if (retry != null && now < retry) return dnsPort
            owner(proto, p, sport, dport).also { u ->
                if (u >= 0) {
                    map.put(key, u, now)
                    unknown.remove(key)
                } else {
                    if (unknown.size > 4096) unknown.clear()
                    unknown[key] = now + 250
                }
            }
        }
        // سرویس‌های خود اندروید (uid زیر ۱۰۰۰۰: شبکه، زمان، دانلود سیستم): فقط DNS آن‌ها رد می‌شود
        val system = uid in 0 until android.os.Process.FIRST_APPLICATION_UID
        val allow = uid in allowed || (system && dport == 53) || (uid < 0 && dnsPort)
        refusable = !allow && uid >= 0
        // the connection ends with this segment: its local port may go to another app next
        if (proto == 6 && n >= hl + 14 && (b(p, hl + 13) and 0x05) != 0) map.remove(key)
        return allow
    }

    /** جمع متمم یک (چک‌سام IP، TCP و ICMP) */
    private fun sum(p: ByteArray, from: Int, len: Int, start: Long = 0): Long {
        var s = start
        var i = from
        while (i + 1 < from + len) { s += (b(p, i) shl 8 or b(p, i + 1)).toLong(); i += 2 }
        if (i < from + len) s += (b(p, i) shl 8).toLong()
        return s
    }

    private fun fold(s0: Long): Int {
        var s = s0
        while (s shr 16 != 0L) s = (s and 0xffff) + (s shr 16)
        return (s.inv() and 0xffff).toInt()
    }

    private fun put16(p: ByteArray, i: Int, v: Int) { p[i] = (v shr 8).toByte(); p[i + 1] = v.toByte() }
    private fun put32(p: ByteArray, i: Int, v: Long) { put16(p, i, (v shr 16).toInt() and 0xffff); put16(p, i + 2, (v and 0xffff).toInt()) }
    private fun get32(p: ByteArray, i: Int): Long = (b(p, i).toLong() shl 24) or (b(p, i + 1).toLong() shl 16) or (b(p, i + 2).toLong() shl 8) or b(p, i + 3).toLong()

    /** سرآیند IPv4 بسته‌ی جواب: مبدأ و مقصد جابه‌جا */
    private fun ipHeader(out: ByteArray, orig: ByteArray, proto: Int) {
        out[0] = 0x45
        put16(out, 2, out.size)
        out[6] = 0x40          // تکه نشود
        out[8] = 64
        out[9] = proto.toByte()
        System.arraycopy(orig, 16, out, 12, 4)
        System.arraycopy(orig, 12, out, 16, 4)
        put16(out, 10, fold(sum(out, 0, 20)))
    }

    /** جواب «اینترنت نیست» به بسته‌ی برنامه‌ی بسته‌شده: RST برای TCP، ICMP «پورت در دسترس نیست» برای UDP */
    private fun refuse(p: ByteArray, n: Int) {
        if (n < 20 || (b(p, 0) shr 4) != 4) return
        val hl = (b(p, 0) and 0xf) * 4
        if (hl < 20 || n < hl + 8) return
        val out: ByteArray = when (b(p, 9)) {
            6 -> {
                if (n < hl + 20) return
                val flags = b(p, hl + 13)
                if (flags and 0x04 != 0) return                     // به RST جواب داده نمی‌شود
                val dataOff = (b(p, hl + 12) shr 4) * 4
                if (dataOff < 20) return
                val total = (b(p, 2) shl 8) or b(p, 3)
                val segLen = (total - hl - dataOff).coerceAtLeast(0) + (if (flags and 0x02 != 0) 1 else 0) + (if (flags and 0x01 != 0) 1 else 0)
                val o = ByteArray(40)
                ipHeader(o, p, 6)
                System.arraycopy(p, hl + 2, o, 20, 2)               // پورت مبدأ = پورت مقصد بسته
                System.arraycopy(p, hl, o, 22, 2)
                if (flags and 0x10 != 0) {
                    put32(o, 24, get32(p, hl + 8))                  // seq = ack بسته
                    o[33] = 0x04                                     // RST
                } else {
                    put32(o, 28, (get32(p, hl + 4) + segLen) and 0xffffffffL)
                    o[33] = 0x14                                     // RST + ACK
                }
                o[32] = 0x50
                val pseudo = sum(o, 12, 8) + 6 + 20
                put16(o, 36, fold(sum(o, 20, 20, pseudo)))
                o
            }
            17 -> {
                val copy = minOf(n, hl + 8)
                val o = ByteArray(28 + copy)
                ipHeader(o, p, 1)
                o[20] = 3; o[21] = 3                                 // مقصد در دسترس نیست / پورت
                System.arraycopy(p, 0, o, 28, copy)
                put16(o, 22, fold(sum(o, 20, 8 + copy)))
                o
            }
            else -> return
        }
        synchronized(tunOut) { tunOut.write(out) }
    }

    /** صاحب اتصال؛ -1 اگر معلوم نشد */
    private fun owner(proto: Int, p: ByteArray, sport: Int, dport: Int): Int {
        val c = cm ?: return -1
        return try {
            val src = InetSocketAddress(InetAddress.getByAddress(p.copyOfRange(12, 16)), sport)
            val dst = InetSocketAddress(InetAddress.getByAddress(p.copyOfRange(16, 20)), dport)
            if (Build.VERSION.SDK_INT >= 29) c.getConnectionOwnerUid(proto, src, dst) else -1
        } catch (e: Exception) {
            -1
        }
    }
}

/**
 * the owner (uid) of each connection key, each answer kept [ttlMs] from when the system gave it (never refreshed by traffic:
 * a long flow is simply asked again). At [cap] entries the expired ones go first, then all.
 */
internal class OwnerCache(private val ttlMs: Long, private val cap: Int = 4096) {
    private class Seen(val uid: Int, val at: Long)
    private val m = ConcurrentHashMap<Long, Seen>()

    fun get(key: Long, now: Long): Int? {
        val s = m[key] ?: return null
        if (now - s.at >= ttlMs || now < s.at) { m.remove(key, s); return null }
        return s.uid
    }

    fun put(key: Long, uid: Int, now: Long) {
        if (m.size >= cap) {
            m.entries.removeIf { now - it.value.at >= ttlMs }
            if (m.size >= cap) m.clear()
        }
        m[key] = Seen(uid, now)
    }

    fun remove(key: Long) { m.remove(key) }

    val size: Int get() = m.size
}

/**
 * IPv4 fragments of datagrams the gate let through. Only the first fragment carries ports, so the owner can be found for it alone;
 * each later fragment (same source, destination, protocol and IP id) passes only while its first fragment's pass is fresh
 * ([ttlMs]), and the last one closes the entry. A later fragment with no passed first fragment is dropped (fail-closed).
 * At [cap] entries the expired ones go first, then all. Used from the gate's outbound thread only.
 */
internal class Fragments(private val ttlMs: Long = 5_000L, private val cap: Int = 1024) {
    private class Key(val src: Int, val dst: Int, val idProto: Int) {
        override fun equals(other: Any?) = other is Key && other.src == src && other.dst == dst && other.idProto == idProto
        override fun hashCode() = (src * 31 + dst) * 31 + idProto
    }
    private val m = HashMap<Key, Long>()

    private fun key(p: ByteArray): Key {
        fun i32(at: Int) = ((p[at].toInt() and 0xff) shl 24) or ((p[at + 1].toInt() and 0xff) shl 16) or
            ((p[at + 2].toInt() and 0xff) shl 8) or (p[at + 3].toInt() and 0xff)
        val id = ((p[4].toInt() and 0xff) shl 8) or (p[5].toInt() and 0xff)
        return Key(i32(12), i32(16), (id shl 8) or (p[9].toInt() and 0xff))
    }

    /** a passed first fragment (offset 0, more fragments follow) */
    fun first(p: ByteArray, now: Long) {
        if (m.size >= cap) {
            m.entries.removeIf { now - it.value >= ttlMs || now < it.value }
            if (m.size >= cap) m.clear()
        }
        m[key(p)] = now
    }

    /** whether a later fragment (offset > 0) belongs to a passed datagram */
    fun later(p: ByteArray, now: Long): Boolean {
        val k = key(p)
        val at = m[k] ?: return false
        if (now - at >= ttlMs || now < at) { m.remove(k); return false }
        if (!more(p)) m.remove(k)
        return true
    }

    val size: Int get() = m.size

    companion object {
        /** fragment offset (in 8-byte units) of an IPv4 packet of at least 20 bytes */
        fun offset(p: ByteArray): Int = ((p[6].toInt() and 0x1f) shl 8) or (p[7].toInt() and 0xff)
        /** the "more fragments" flag */
        fun more(p: ByteArray): Boolean = (p[6].toInt() and 0x20) != 0
    }
}
