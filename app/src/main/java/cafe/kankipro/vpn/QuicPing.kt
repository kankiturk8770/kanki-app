package cafe.kankipro.vpn

import java.security.SecureRandom

/**
 * پینگ یک سرور Hysteria2 (QUIC) بی اجرای هسته: بسته‌ی اول QUIC با نسخه‌ای که هیچ سروری ندارد. سرور به آن، طبق استاندارد QUIC
 * (RFC 9000 بخش 6)، فوری با «فهرست نسخه‌ها» جواب می‌دهد و شناسه‌های همین بسته را برمی‌گرداند؛ پس زمانش یک رفت‌وبرگشت تا همان پورت است
 * و جواب سرور دیگری قبول نمی‌شود. با obfs=salamander بسته و جوابش با رمز کانفیگ پوشیده‌اند (رمز غلط: جوابی نمی‌آید).
 */
internal class QuicPing(obfsPassword: String?, rnd: SecureRandom = SecureRandom()) {
    private val key = obfsPassword?.toByteArray()
    private val dcid = ByteArray(CID).also { rnd.nextBytes(it) }
    private val scid = ByteArray(CID).also { rnd.nextBytes(it) }
    val packet: ByteArray

    init {
        // a server answers only a full-size first packet (1200 bytes at least)
        val p = ByteArray(SIZE).also { rnd.nextBytes(it) }
        p[0] = (0xC0 or (p[0].toInt() and 0x0F)).toByte()
        VERSION.copyInto(p, 1)
        p[5] = CID.toByte(); dcid.copyInto(p, 6)
        p[6 + CID] = CID.toByte(); scid.copyInto(p, 7 + CID)
        packet = if (key == null) p else ByteArray(SALT).also { rnd.nextBytes(it) }.let { it + mask(key, it, p) }
    }

    /** جواب همین بسته: Version Negotiation (نسخه‌ی صفر) با شناسه‌های جابه‌جاشده‌ی ما */
    fun answers(raw: ByteArray): Boolean {
        val b = if (key == null) raw else {
            if (raw.size <= SALT) return false
            mask(key, raw.copyOf(SALT), raw.copyOfRange(SALT, raw.size))
        }
        return b.size >= 7 + CID * 2 && b[0] < 0 && (1..4).all { b[it].toInt() == 0 } &&
            b[5].toInt() == CID && b.copyOfRange(6, 6 + CID).contentEquals(scid) &&
            b[6 + CID].toInt() == CID && b.copyOfRange(7 + CID, 7 + CID * 2).contentEquals(dcid)
    }

    private fun mask(key: ByteArray, salt: ByteArray, data: ByteArray): ByteArray {
        val k = KCrypto.blake2b256(key + salt)
        return ByteArray(data.size) { i -> (data[i].toInt() xor k[i % k.size].toInt()).toByte() }
    }

    private companion object {
        const val SIZE = 1200
        const val CID = 8
        const val SALT = 8
        /** a reserved version (?a?a?a?a) that only ever asks for the version list */
        val VERSION = byteArrayOf(0x1a, 0x2a, 0x3a, 0x4a)
    }
}
