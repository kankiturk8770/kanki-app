package cafe.kankipro.vpn

import java.security.SecureRandom

/**
 * پینگ یک سرور Hysteria2 (QUIC) بی اجرای هسته: بسته‌ی اول QUIC با نسخه‌ای که هیچ سروری ندارد. سرور به آن، طبق استاندارد QUIC
 * (RFC 9000 بخش 6)، فوری با «فهرست نسخه‌ها» جواب می‌دهد و شناسه‌های همین بسته را برمی‌گرداند؛ پس زمانش یک رفت‌وبرگشت تا همان پورت است
 * و جواب سرور دیگری قبول نمی‌شود. با obfs بسته و جوابش با رمز کانفیگ پوشیده‌اند (رمز غلط: جوابی نمی‌آید)؛ در gecko هر دو چند تکه‌اند.
 */
internal class QuicPing(obfs: HyUri.Obfs?, private val rnd: SecureRandom = SecureRandom()) {
    private val key = obfs?.password?.toByteArray()
    private val gecko = obfs?.gecko == true
    private val dcid = random(CID)
    private val scid = random(CID)
    /** یک بسته، یا تکه‌هایش (gecko) */
    val packets: List<ByteArray>
    /** تکه‌های رسیده‌ی هر جواب gecko: شماره‌ی پیام به تکه‌ها */
    private val parts = HashMap<Byte, Array<ByteArray?>>()

    init {
        // a server answers only a full-size first packet (1200 bytes at least)
        val p = random(SIZE)
        p[0] = (0xC0 or (p[0].toInt() and 0x0F)).toByte()
        VERSION.copyInto(p, 1)
        p[5] = CID.toByte(); dcid.copyInto(p, 6)
        p[6 + CID] = CID.toByte(); scid.copyInto(p, 7 + CID)
        packets = when {
            key == null -> listOf(p)
            gecko -> split(p).map { cover(key, it) }
            else -> listOf(cover(key, p))
        }
    }

    /** جواب همین بسته: Version Negotiation (نسخه‌ی صفر) با شناسه‌های جابه‌جاشده‌ی ما؛ در gecko با رسیدن آخرین تکه */
    fun answers(raw: ByteArray): Boolean {
        val b = when {
            key == null -> raw
            raw.size <= SALT -> return false
            else -> mask(key, raw.copyOf(SALT), raw.copyOfRange(SALT, raw.size)).let { if (gecko) join(it) else it }
        } ?: return false
        return b.size >= 7 + CID * 2 && b[0] < 0 && (1..4).all { b[it].toInt() == 0 } &&
            b[5].toInt() == CID && b.copyOfRange(6, 6 + CID).contentEquals(scid) &&
            b[6 + CID].toInt() == CID && b.copyOfRange(7 + CID, 7 + CID * 2).contentEquals(dcid)
    }

    private fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }

    private fun cover(key: ByteArray, data: ByteArray): ByteArray = random(SALT).let { it + mask(key, it, data) }

    private fun mask(key: ByteArray, salt: ByteArray, data: ByteArray): ByteArray {
        val k = KCrypto.blake2b256(key + salt)
        return ByteArray(data.size) { i -> (data[i].toInt() xor k[i % k.size].toInt()).toByte() }
    }

    /** gecko: تکه‌ها با سرآیند [0x80][شماره‌ی پیام][تکه:4|تعداد:4][طول پرکننده:16] و پرکننده‌ی تصادفی تا اندازه‌ی یک بسته‌ی معمولی */
    private fun split(p: ByteArray): List<ByteArray> {
        val n = MIN_PARTS + rnd.nextInt(MAX_PARTS - MIN_PARTS + 1)
        val id = random(1)[0]
        val step = p.size / n
        return List(n) { i ->
            val part = p.copyOfRange(i * step, if (i == n - 1) p.size else (i + 1) * step)
            val base = SALT + HEAD + part.size
            val low = maxOf(MIN_PACKET, base)
            val pad = low - base + rnd.nextInt(MAX_PACKET - low + 1)
            byteArrayOf(0x80.toByte(), id, (i shl 4 or n).toByte(), (pad shr 8).toByte(), pad.toByte()) + random(pad) + part
        }
    }

    /** یک تکه‌ی جواب؛ وقتی همه‌ی تکه‌های آن پیام رسید خود پیام، وگرنه null */
    private fun join(f: ByteArray): ByteArray? {
        if (f.size < HEAD || f[0] >= 0) return null
        val (i, n) = (f[2].toInt() shr 4 and 0x0F) to (f[2].toInt() and 0x0F)
        val from = HEAD + ((f[3].toInt() and 0xFF) shl 8 or (f[4].toInt() and 0xFF))
        if (n !in MIN_PARTS..MAX_PARTS || i >= n || from > f.size) return null
        val got = parts.getOrPut(f[1]) { arrayOfNulls(n) }
        if (got.size != n) return null
        got[i] = f.copyOfRange(from, f.size)
        return if (got.any { it == null }) null else got.fold(ByteArray(0)) { a, b -> a + (b ?: ByteArray(0)) }
    }

    companion object {
        private const val SIZE = 1200
        private const val CID = 8
        private const val SALT = 8
        private const val HEAD = 5
        private const val MIN_PARTS = 2
        private const val MAX_PARTS = 8
        /** اندازه‌ی بسته‌های gecko، پیش‌فرض خود Hysteria */
        const val MIN_PACKET = 512
        const val MAX_PACKET = 1200
        /** a reserved version (?a?a?a?a) that only ever asks for the version list */
        private val VERSION = byteArrayOf(0x1a, 0x2a, 0x3a, 0x4a)
    }
}
