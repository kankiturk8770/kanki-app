package cafe.kankipro.vpn

import java.security.SecureRandom

/*
 * پینگ واقعی WireGuard / AmneziaWG: همان اولین بسته‌ی دست‌دادن (handshake initiation) که خود برنامه
 * موقع اتصال می‌فرستد، با کلید همین کانفیگ. سرور فقط وقتی جواب می‌دهد که این کاربر (کلید عمومی‌اش) را
 * واقعاً داشته باشد؛ پس کانفیگی که از سرور پاک شده، یا سروری که خاموش است، یا مسیری که فیلتر شده،
 * «بدون پینگ» دیده می‌شود (نه مثل پینگ ICMP که فقط زنده بودن آدرس را می‌گوید، که برای تانل‌ها سرور
 * ایران است). زمان رفت و برگشت همین بسته پینگ واقعی تا سروری است که ترافیک از آن خارج می‌شود.
 *
 * AmneziaWG: بسته‌های امضا (I1 تا I5) و Jc بسته‌ی بی‌معنی (Jmin تا Jmax بایت) قبل از دست‌دادن، S1 بایت تصادفی جلوی
 * بسته‌ی دست‌دادن، S2 جلوی جواب، S3 جلوی کوکی، و نوع پیام‌ها H1 تا H3 (عدد یا بازه‌ی «a-b» در نسل ۲). در نسل ۳ خود پیام با
 * HeaderProtectionKey پوشیده است (ChaCha20، nonce همان ۱۲ بایت اول S) و با RandomTrailers دنباله‌ی تصادفی دارد.
 * این‌جا فقط ساختن و سنجیدن بسته‌هاست (بدون شبکه و اندروید)؛ فرستادن در Probe.kt است.
 */
class WgHello(private val conf: WgConf) {
    private val priv = conf.privateKey
    private val pub = KCrypto.publicKey(priv)
    private val serverPub = conf.publicKey
    private val psk = conf.presharedKey ?: ByteArray(32)
    val host get() = conf.host
    val port get() = conf.port
    // AmneziaWG (در WireGuard ساده همه صفر و نوع‌ها ۱ تا ۳)
    private val s1 = conf.num("s1")
    private val s2 = conf.num("s2")
    private val s3 = conf.num("s3")
    private val h1 = conf.range("h1") ?: 1L..1L
    private val h2 = conf.range("h2") ?: 2L..2L
    private val h3 = conf.range("h3") ?: 3L..3L
    private val headerKey = conf.headerKey
    private val trailers = conf.flag("randomtrailers")

    init {
        require(headerKey == null || minOf(s1, s2, s3) >= NONCE) { "wireguard: bad config: S1-S3 with a header key" }
    }

    /** وضعیت یک دست‌دادن فرستاده‌شده تا جوابش سنجیده شود */
    class Sent internal constructor(
        val junk: List<ByteArray>,
        val packet: ByteArray,
        internal val sender: Int,
        internal val ePriv: ByteArray,
        internal val ck: ByteArray,
        internal val h: ByteArray,
    )

    private val rnd = SecureRandom()

    fun hello(nowMs: Long = System.currentTimeMillis()): Sent {
        var ck = KCrypto.hash(CONSTRUCTION)
        var h = KCrypto.hash(ck, IDENTIFIER)
        h = KCrypto.hash(h, serverPub)
        val ePriv = ByteArray(32).also { rnd.nextBytes(it) }
        val ePub = KCrypto.publicKey(ePriv)
        ck = kdf(ck, ePub, 1)[0]
        h = KCrypto.hash(h, ePub)
        var k: ByteArray
        kdf(ck, KCrypto.x25519(ePriv, serverPub), 2).let { ck = it[0]; k = it[1] }
        val encStatic = KCrypto.seal(k, KCrypto.wgNonce(0), pub, h)
        h = KCrypto.hash(h, encStatic)
        kdf(ck, KCrypto.x25519(priv, serverPub), 2).let { ck = it[0]; k = it[1] }
        val encTime = KCrypto.seal(k, KCrypto.wgNonce(0), tai64n(nowMs), h)
        h = KCrypto.hash(h, encTime)

        val sender = rnd.nextInt()
        val msg = ByteArray(INIT_LEN)
        putLe32(msg, 0, pick(h1))
        putLe32(msg, 4, sender.toLong())
        ePub.copyInto(msg, 8)
        encStatic.copyInto(msg, 40)
        encTime.copyInto(msg, 88)
        val mac1 = KCrypto.blake2s(msg.copyOf(116), 16, KCrypto.hash(LABEL_MAC1, serverPub))
        mac1.copyInto(msg, 116)
        // mac2 صفر می‌ماند (فقط وقتی سرور زیر فشار کوکی خواسته باشد لازم است)
        val pad = random(s1)
        val room = MAX_PACKET - s1 - INIT_LEN
        val tail = random(if (trailers && room > 0) rnd.nextInt(room) else 0)
        val (jmin, jmax) = conf.num("jmin") to conf.num("jmax")
        val junk = List(conf.num("jc").coerceAtMost(MAX_JUNK)) {
            random((jmin + (if (jmax > jmin) rnd.nextInt(jmax - jmin + 1) else 0)).coerceIn(1, MAX_PACKET))
        }
        val signs = (1..5).mapNotNull { conf.packet(it) }.mapNotNull { signature(it, nowMs) }
        return Sent(signs + junk, pad + hide(pad, msg) + tail, sender, ePriv, ck, h)
    }

    /**
     * جواب سرور برای همین دست‌دادن است؟ (نوع، شماره‌ی ما، و برچسب رمز که فقط سروری که کلید خصوصی
     * خودش و کلید این کاربر را دارد می‌تواند درست بسازد). جواب «کوکی» (سرور زیر فشار) هم یعنی سرور
     * زنده است و بسته را خوانده.
     */
    fun answers(packet: ByteArray, s: Sent): Boolean {
        message(packet, s2, RESP_LEN, h2)?.let { m ->
            if (getLe32(m, 8).toInt() != s.sender) return false
            val eR = m.copyOfRange(12, 44)
            var ck = kdf(s.ck, eR, 1)[0]
            var h = KCrypto.hash(s.h, eR)
            ck = kdf(ck, KCrypto.x25519(s.ePriv, eR), 1)[0]
            ck = kdf(ck, KCrypto.x25519(priv, eR), 1)[0]
            val t = kdf(ck, psk, 3)
            h = KCrypto.hash(h, t[1])
            return KCrypto.open(t[2], KCrypto.wgNonce(0), m.copyOfRange(44, 60), h) != null
        }
        // پیام کوکی: [نوع][شماره‌ی ما][۲۴ nonce][۳۲ کوکی رمزشده]
        return message(packet, s3, COOKIE_LEN, h3)?.let { getLe32(it, 4).toInt() == s.sender } == true
    }

    /** پیامی به طول len پس از pad بایت پیشوند، باز شده، اگر نوعش همین است؛ وگرنه null */
    private fun message(packet: ByteArray, pad: Int, len: Int, type: LongRange): ByteArray? {
        if (packet.size != pad + len && !(trailers && packet.size > pad + len)) return null
        return hide(packet, packet.copyOfRange(pad, pad + len)).takeIf { getLe32(it, 0) in type }
    }

    /** پوشاندن و باز کردن سرآیند (نسل ۳) یکی است؛ بی کلید خود پیام */
    private fun hide(pad: ByteArray, msg: ByteArray): ByteArray =
        if (headerKey == null) msg else KCrypto.chachaXor(headerKey, 0, pad.copyOf(NONCE), msg)

    private fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }

    /** بسته‌ی امضا از برچسب‌هایش، مثل هسته: b بایت‌های ثابت، r تصادفی، rc حرف، rd رقم، t زمان؛ null اگر چیزی نمی‌ماند */
    private fun signature(spec: String, nowMs: Long): ByteArray? {
        val out = TAG.findAll(spec).fold(ByteArray(0)) { a, m ->
            val v = m.groupValues[2].trim()
            val n = (v.toIntOrNull() ?: 0).coerceIn(0, MAX_PACKET)
            a + when (m.groupValues[1]) {
                "b" -> v.removePrefix("0x").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                "r" -> random(n)
                "rc" -> ByteArray(n) { LETTERS[rnd.nextInt(LETTERS.length)].code.toByte() }
                "rd" -> ByteArray(n) { ('0' + rnd.nextInt(10)).code.toByte() }
                "t" -> ByteArray(4) { (nowMs / 1000 ushr (24 - 8 * it)).toByte() }
                else -> ByteArray(0)
            }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    private fun pick(r: LongRange): Long = if (r.first == r.last) r.first else r.first + (rnd.nextLong() and Long.MAX_VALUE) % (r.last - r.first + 1)

    companion object {
        private val CONSTRUCTION = "Noise_IKpsk2_25519_ChaChaPoly_BLAKE2s".toByteArray()
        private val IDENTIFIER = "WireGuard v1 zx2c4 Jason@zx2c4.com".toByteArray()
        private val LABEL_MAC1 = "mac1----".toByteArray()
        const val INIT_LEN = 148
        const val RESP_LEN = 92
        const val COOKIE_LEN = 64
        /** nonce پوشش سرآیند: اول پیشوند تصادفی هر پیام */
        private const val NONCE = 12
        private const val MAX_PACKET = 1280
        private const val MAX_JUNK = 16
        private const val LETTERS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private val TAG = Regex("<([a-z]+)([^>]*)>")

        /** KDF وایرگارد با HMAC-BLAKE2s: n کلید ۳۲ بایتی */
        internal fun kdf(key: ByteArray, input: ByteArray, n: Int): List<ByteArray> {
            val t0 = KCrypto.hmac(key, input)
            val out = ArrayList<ByteArray>(n)
            var prev = ByteArray(0)
            for (i in 1..n) {
                prev = KCrypto.hmac(t0, prev + byteArrayOf(i.toByte()))
                out.add(prev)
            }
            return out
        }

        /** TAI64N: ۸ بایت ثانیه (از 2^62 + 10) و ۴ بایت نانوثانیه، big-endian */
        internal fun tai64n(ms: Long): ByteArray {
            val sec = 0x400000000000000aL + ms / 1000
            val nano = (ms % 1000) * 1_000_000
            val b = ByteArray(12)
            for (i in 0 until 8) b[i] = (sec ushr (56 - 8 * i)).toByte()
            for (i in 0 until 4) b[8 + i] = (nano ushr (24 - 8 * i)).toByte()
            return b
        }

        private fun putLe32(b: ByteArray, o: Int, v: Long) {
            for (i in 0 until 4) b[o + i] = (v ushr (8 * i)).toByte()
        }

        private fun getLe32(b: ByteArray, o: Int): Long {
            var v = 0L
            for (i in 0 until 4) v = v or ((b[o + i].toLong() and 0xff) shl (8 * i))
            return v
        }

        /** از متن کانفیگ WireGuard / AmneziaWG؛ null اگر چیزی که لازم است نبود یا خراب بود */
        fun of(cfg: String): WgHello? = try {
            WgHello(WgConf.parse(cfg))
        } catch (e: RuntimeException) {
            android.util.Log.w("KankiPing", e.message ?: e.javaClass.simpleName)
            null
        }
    }
}
