package cafe.kankipro.vpn

import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * قانون دروازه‌ی گیمینگ ([AppGate]) برای هر بسته‌ی IPv4 که از یک برنامه می‌آید: به هسته برود، بی‌صدا دور ریخته شود، یا «اینترنت نیست»
 * جواب بگیرد.
 *
 * صاحب هر اتصال را فقط خود سیستم می‌داند ([ownerOf]) و پرسیدنش یک رفت‌وبرگشت به آن است که زیر بار طول می‌کشد. پس هیچ پرسشی روی رشته‌ی
 * بسته‌ها نیست: بسته‌ی اتصالی که صاحبش معلوم نیست (و فقط همان) روی یک رشته‌ی جدا منتظر جواب می‌ماند و از همان‌جا می‌رود یا رد می‌شود، و
 * بازی پشت اتصال‌های تازه‌ی برنامه‌های دیگر صف نمی‌کشد. تا جواب نیامده هیچ بسته‌ای رد نمی‌شود؛ صف پر یعنی دور ریختن.
 */
internal class GateRules(
    private val allowed: Set<Int>,
    /** سرورهای DNS خود VPN: فقط DNS به این‌ها بی‌پرسیدن صاحب رد می‌شود */
    private val dns: Set<Long>,
    /** uid صاحب اتصال؛ منفی اگر معلوم نشد */
    private val ownerOf: (proto: Int, local: InetSocketAddress, remote: InetSocketAddress) -> Int,
    private val send: (packet: ByteArray, size: Int) -> Unit,
    private val reply: (packet: ByteArray) -> Unit,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) : java.io.Closeable {
    private enum class Verdict { PASS, DROP, REFUSE, ASK }

    private val tcpOwners = OwnerCache(TCP_TTL_MS)
    private val udpOwners = OwnerCache(UDP_TTL_MS)
    /** اتصال‌هایی که صاحبشان معلوم نشد ← زمانی که دوباره پرسیده شوند */
    private val unknown = ConcurrentHashMap<Long, Long>()
    /** later fragments of datagrams whose first fragment passed */
    private val frags = Fragments()
    private val asker = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(WAITING), { r -> Thread({ urgent(); r.run() }, "kanki-gate-ask").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )

    /** یک بسته‌ی یک برنامه ([n] بایت اول [p])؛ هرگز منتظر سیستم نمی‌ماند */
    fun packet(p: ByteArray, n: Int) = act(p, n, judge(p, n, mayAsk = false))

    override fun close() { asker.shutdownNow() }

    private fun act(p: ByteArray, n: Int, v: Verdict) {
        when (v) {
            Verdict.PASS -> {
                if (Fragments.offset(p) == 0 && Fragments.more(p)) frags.first(p, clock())
                send(p, n)
            }
            Verdict.REFUSE -> refusal(p, n)?.let(reply)
            Verdict.ASK -> p.copyOf(n).let { own -> asker.execute { act(own, n, judge(own, n, mayAsk = true)) } }
            Verdict.DROP -> Unit
        }
    }

    private fun judge(p: ByteArray, n: Int, mayAsk: Boolean): Verdict {
        if (n < 20 || (b(p, 0) shr 4) != 4) return Verdict.DROP      // IPv6 روی این کارت آدرس ندارد
        val proto = b(p, 9)
        if (proto != TCP && proto != UDP) return Verdict.DROP
        val now = clock()
        if (Fragments.offset(p) != 0) return laterFragment(p, now, mayAsk)
        val hl = (b(p, 0) and 0xf) * 4
        if (hl < 20 || n < hl + 4) return Verdict.DROP
        val sport = get16(p, hl)
        val dport = get16(p, hl + 2)
        val dst = get32(p, 16)
        val dnsPort = dport == 53 || dport == 853
        if (dnsPort && dst in dns) return Verdict.PASS
        val key = (dst shl 32) or (dport.toLong() shl 16) or sport.toLong()
        val owners = if (proto == TCP) tcpOwners else udpOwners
        val uid = owners.serve(key, now) { done -> p.copyOf(20).let { h -> asker.execute { done(owner(h, sport, dport), clock()) } } } ?: run {
            val retry = unknown[key]
            if (retry != null && now < retry) return if (dnsPort) Verdict.PASS else Verdict.DROP
            if (!mayAsk) return Verdict.ASK
            owner(p, sport, dport).also { u ->
                if (u >= 0) {
                    owners.put(key, u, now)
                    unknown.remove(key)
                } else {
                    if (unknown.size > 4096) unknown.clear()
                    unknown[key] = clock() + ASK_AGAIN_MS
                }
            }
        }
        // the connection ends with this segment: its local port may go to another app next
        if (proto == TCP && n >= hl + 14 && (b(p, hl + 13) and 0x05) != 0) owners.remove(key)
        // سرویس‌های خود اندروید (uid زیر ۱۰۰۰۰: شبکه، زمان، دانلود سیستم): فقط DNS آن‌ها رد می‌شود
        val system = uid in 0 until android.os.Process.FIRST_APPLICATION_UID
        return when {
            uid in allowed || (system && dport == 53) || (uid < 0 && dnsPort) -> Verdict.PASS
            // فقط برنامه‌ای که صاحبش معلوم است و مجاز نیست جواب «اینترنت نیست» می‌گیرد؛ اتصالی که صاحبش (لحظه‌ای) معلوم نشد بی‌صدا
            // دور ریخته می‌شود، تا بازی با یک جواب اشتباه قطع نشود
            uid >= 0 -> Verdict.REFUSE
            else -> Verdict.DROP
        }
    }

    /**
     * later fragments of a big datagram carry no ports: they follow the verdict of their own first fragment, also when that one still
     * waits for its owner (looked at before [frags], so a first fragment that passes in this very moment is never missed)
     */
    private fun laterFragment(p: ByteArray, now: Long, mayAsk: Boolean): Verdict {
        val waiting = !mayAsk && (asker.activeCount > 0 || asker.queue.isNotEmpty())
        return if (frags.later(p, now)) Verdict.PASS else if (waiting) Verdict.ASK else Verdict.DROP
    }

    private fun owner(p: ByteArray, sport: Int, dport: Int): Int = ownerOf(
        b(p, 9), InetSocketAddress(InetAddress.getByAddress(p.copyOfRange(12, 16)), sport), InetSocketAddress(InetAddress.getByAddress(p.copyOfRange(16, 20)), dport),
    )

    companion object {
        const val UDP_TTL_MS = 30_000L
        const val TCP_TTL_MS = 60_000L
        /** اتصالی که صاحبش معلوم نشد تا این مدت دوباره پرسیده نمی‌شود */
        const val ASK_AGAIN_MS = 250L
        /** بسته‌هایی که هم‌زمان منتظر صاحبشان می‌مانند؛ بیشتر از آن دور ریخته می‌شود */
        const val WAITING = 256
        private const val TCP = 6
        private const val UDP = 17

        /** رشته‌های دروازه پشت کارهای دیگر گوشی نمی‌مانند */
        fun urgent() {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) }
                .onFailure { android.util.Log.i("KankiGate", "thread priority: ${it.javaClass.simpleName}") }
        }

        private fun b(p: ByteArray, i: Int) = p[i].toInt() and 0xff
        private fun get16(p: ByteArray, i: Int) = (b(p, i) shl 8) or b(p, i + 1)
        private fun get32(p: ByteArray, i: Int): Long = (get16(p, i).toLong() shl 16) or get16(p, i + 2).toLong()
        private fun put16(p: ByteArray, i: Int, v: Int) { p[i] = (v shr 8).toByte(); p[i + 1] = v.toByte() }
        private fun put32(p: ByteArray, i: Int, v: Long) { put16(p, i, (v shr 16).toInt() and 0xffff); put16(p, i + 2, (v and 0xffff).toInt()) }

        /** جمع متمم یک (چک‌سام IP، TCP و ICMP) */
        private fun sum(p: ByteArray, from: Int, len: Int, start: Long = 0): Long {
            var s = start
            var i = from
            while (i + 1 < from + len) { s += get16(p, i).toLong(); i += 2 }
            if (i < from + len) s += (b(p, i) shl 8).toLong()
            return s
        }

        private fun fold(s0: Long): Int {
            var s = s0
            while (s shr 16 != 0L) s = (s and 0xffff) + (s shr 16)
            return (s.inv() and 0xffff).toInt()
        }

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

        /** جواب «اینترنت نیست» به بسته‌ی برنامه‌ی بسته‌شده: RST برای TCP، ICMP «پورت در دسترس نیست» برای UDP؛ null: جوابی ندارد */
        fun refusal(p: ByteArray, n: Int): ByteArray? {
            if (n < 20 || (b(p, 0) shr 4) != 4) return null
            val hl = (b(p, 0) and 0xf) * 4
            if (hl < 20 || n < hl + 8) return null
            return when (b(p, 9)) {
                TCP -> reset(p, n, hl)
                UDP -> {
                    val copy = minOf(n, hl + 8)
                    val o = ByteArray(28 + copy)
                    ipHeader(o, p, 1)
                    o[20] = 3; o[21] = 3                                 // مقصد در دسترس نیست / پورت
                    System.arraycopy(p, 0, o, 28, copy)
                    put16(o, 22, fold(sum(o, 20, 8 + copy)))
                    o
                }
                else -> null
            }
        }

        private fun reset(p: ByteArray, n: Int, hl: Int): ByteArray? {
            if (n < hl + 20) return null
            val flags = b(p, hl + 13)
            if (flags and 0x04 != 0) return null                         // به RST جواب داده نمی‌شود
            val dataOff = (b(p, hl + 12) shr 4) * 4
            if (dataOff < 20) return null
            val segLen = (get16(p, 2) - hl - dataOff).coerceAtLeast(0) + (if (flags and 0x02 != 0) 1 else 0) + (if (flags and 0x01 != 0) 1 else 0)
            val o = ByteArray(40)
            ipHeader(o, p, TCP)
            System.arraycopy(p, hl + 2, o, 20, 2)                        // پورت مبدأ = پورت مقصد بسته
            System.arraycopy(p, hl, o, 22, 2)
            if (flags and 0x10 != 0) {
                put32(o, 24, get32(p, hl + 8))                           // seq = ack بسته
                o[33] = 0x04                                             // RST
            } else {
                put32(o, 28, (get32(p, hl + 4) + segLen) and 0xffffffffL)
                o[33] = 0x14                                             // RST + ACK
            }
            o[32] = 0x50
            put16(o, 36, fold(sum(o, 20, 20, sum(o, 12, 8) + TCP + 20)))
            return o
        }
    }
}

/**
 * the owner (uid) of each connection key, each answer kept [ttlMs] from when the system gave it (never refreshed by traffic:
 * a long flow is simply asked again). At [cap] entries the expired ones go first, then all.
 */
internal class OwnerCache(private val ttlMs: Long, private val cap: Int = 4096) {
    private class Seen(val uid: Int, val at: Long) { val asked = AtomicBoolean(false) }
    private val m = ConcurrentHashMap<Long, Seen>()

    fun get(key: Long, now: Long): Int? {
        val s = m[key] ?: return null
        if (now - s.at >= ttlMs || now < s.at) { m.remove(key, s); return null }
        return s.uid
    }

    /**
     * like [get], for a flow that is running: an answer just past its time still serves (at most [GRACE_MS]) while [again], called
     * once, asks for the new one beside the traffic and hands it over. The new answer takes the place of exactly the old one: an
     * entry removed meanwhile (FIN/RST) stays removed, and an owner that is not known any more ends it.
     */
    fun serve(key: Long, now: Long, again: (done: (uid: Int, at: Long) -> Unit) -> Unit): Int? {
        val s = m[key] ?: return null
        if (now - s.at !in ttlMs until ttlMs + GRACE_MS) return get(key, now)
        if (s.asked.compareAndSet(false, true)) again { uid, at -> if (uid >= 0) m.replace(key, s, Seen(uid, at)) else m.remove(key, s) }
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

    companion object { const val GRACE_MS = 5_000L }
}

/**
 * IPv4 fragments of datagrams the gate let through. Only the first fragment carries ports, so the owner can be found for it alone;
 * each later fragment (same source, destination, protocol and IP id) passes only while its first fragment's pass is fresh
 * ([ttlMs]), and the last one closes the entry. A later fragment with no passed first fragment is dropped (fail-closed).
 * At [cap] entries the expired ones go first, then all. Used by the packets' thread and by the one that waits for owners.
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
    @Synchronized
    fun first(p: ByteArray, now: Long) {
        if (m.size >= cap) {
            m.entries.removeIf { now - it.value >= ttlMs || now < it.value }
            if (m.size >= cap) m.clear()
        }
        m[key(p)] = now
    }

    /** whether a later fragment (offset > 0) belongs to a passed datagram */
    @Synchronized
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
