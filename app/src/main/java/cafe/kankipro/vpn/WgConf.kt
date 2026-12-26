package cafe.kankipro.vpn

import java.net.InetAddress
import java.util.Base64

/**
 * کانفیگ WireGuard / AmneziaWG (نسل ۱، ۲ و ۳٫۱) که پنل می‌سازد: یک [Interface] و یک [Peer].
 * هم اتصال (تنظیم هسته، [uapi]) و هم پینگ واقعی ([WgHello]) از همین می‌خوانند، پس هر دو یک چیز می‌فهمند. مقدار خراب یا
 * پارامتری که این نسخه نمی‌شناسد خطاست: سروری که پارامترش جا مانده باشد هیچ جوابی نمی‌دهد و کاربر دلیلش را نمی‌فهمید.
 */
class WgConf private constructor(private val iface: Map<String, String>, private val peer: Map<String, String>) {
    /** آدرس و طول پیشوند */
    data class Net(val ip: InetAddress, val len: Int)

    val privateKey: ByteArray = key(iface, "privatekey") ?: bad("no private key")
    val publicKey: ByteArray = key(peer, "publickey") ?: bad("no public key")
    val presharedKey: ByteArray? = key(peer, "presharedkey")
    /** کلید پوشاندن سرآیند بسته‌ها (AmneziaWG 3)؛ null یعنی سرور ندارد */
    val headerKey: ByteArray? = key(iface, "headerprotectionkey")
    val host: String
    val port: Int
    val addresses: List<Net> = nets(iface["address"])
    private val allowed: List<Net> = nets(peer["allowedips"])
    /** فقط آی‌پی‌ها (نام دامنه در DNS یعنی دامنه‌ی جستجو، که گوشی لازم ندارد) */
    val dns: List<String> = list(iface["dns"]).filter { literal(it) != null }
    val mtu: Int? = iface["mtu"]?.let { it.toIntOrNull() ?: bad("MTU") }
    private val packets: Map<Int, List<Tag>> = (1..5).mapNotNull { n -> iface["i$n"]?.let { v -> n to tags("I$n", v) } }.toMap()

    init {
        val e = peer["endpoint"] ?: bad("no server address")
        val h = e.substringBeforeLast(':', "")
        host = if (h.startsWith("[") && h.endsWith("]")) h.substring(1, h.length - 1) else h
        port = e.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: bad("server port")
        if (host.isEmpty() || host.any { it.isWhitespace() || it.isISOControl() || it in "/@#[]" }) bad("server address")
        // every parameter is read once here, so a broken one is an error at the start and not in the middle
        params()
    }

    /** یک عدد (Jc، S1 …)؛ نبودنش صفر */
    fun num(key: String): Int = iface[key]?.let { it.toIntOrNull()?.takeIf { n -> n in 0..0xffff } ?: bad(key) } ?: 0

    /** «x» یا «x-y» در ۳۲ بیت (H1 تا H4 …)؛ null اگر نیامده */
    fun range(key: String): LongRange? = iface[key]?.let { v ->
        val p = v.split("-").map { it.trim().toLongOrNull()?.takeIf { n -> n in 0..U32 } ?: bad(key) }
        if (p.size > 2 || p.first() > p.last()) bad(key)
        p.first()..p.last()
    }

    fun flag(key: String): Boolean = when (iface[key]?.lowercase()) {
        null, "off", "false", "0" -> false
        "on", "true", "1" -> true
        else -> bad(key)
    }

    /** برچسب‌های یک بسته‌ی امضا (I1 تا I5) به ترتیب؛ خالی اگر نیامده */
    fun packet(n: Int): List<Tag> = packets[n].orEmpty()

    /** یک برچسب بسته‌ی امضا: بایت‌های ثابت ([data]، نوع b) یا [size] بایتی که هنگام فرستادن ساخته می‌شوند */
    class Tag internal constructor(val kind: String, val data: ByteArray? = null, val size: Int? = null) {
        /** به زبان هسته، که فقط هگز بی‌فاصله با رقم‌های زوج و «0x» کوچک را می‌پذیرد */
        override fun toString(): String = (data?.let { "0x" + it.hex() } ?: size?.toString()).let { if (it == null) "<$kind>" else "<$kind $it>" }
    }

    /** پارامترهای AmneziaWG به زبان هسته، فقط آن‌هایی که در کانفیگ هستند */
    private fun params(): List<String> = PARAMS.mapNotNull { (key, p) ->
        if (key !in iface) return@mapNotNull null
        p.uapi + "=" + when (p.kind) {
            Kind.NUM -> num(key).toString()
            Kind.RANGE -> range(key)?.let { if (it.first == it.last) "${it.first}" else "${it.first}-${it.last}" }
            Kind.PACKET -> packet(key.drop(1).toInt()).joinToString("").ifEmpty { return@mapNotNull null }   // a line without one tag sends nothing
            Kind.KEY -> headerKey?.hex()
            Kind.SWITCH -> flag(key).toString()
        }
    }

    /** تنظیم هسته‌ی libawg.so (UAPI)؛ آدرس سرور از پیش آی‌پی شده، چون هسته DNS نمی‌پرسد */
    fun uapi(server: InetAddress): String {
        val l = mutableListOf("private_key=${privateKey.hex()}")
        iface["listenport"]?.let { l += "listen_port=" + (it.toIntOrNull()?.takeIf { p -> p in 0..65535 } ?: bad("ListenPort")) }
        l += params()
        l += "replace_peers=true"
        l += "public_key=${publicKey.hex()}"
        presharedKey?.let { l += "preshared_key=${it.hex()}" }
        val ip = server.hostAddress ?: bad("server address")
        l += "endpoint=" + (if (':' in ip) "[$ip]" else ip) + ":" + port
        peer["persistentkeepalive"]?.takeIf { !it.equals("off", ignoreCase = true) }?.let {
            l += "persistent_keepalive_interval=" + (it.toIntOrNull()?.takeIf { s -> s in 0..65535 } ?: bad("PersistentKeepalive"))
        }
        if (allowed.isEmpty()) bad("no AllowedIPs")
        l += "replace_allowed_ips=true"
        allowed.forEach { l += "allowed_ip=${it.ip.hostAddress}/${it.len}" }
        return l.joinToString("\n", postfix = "\n")
    }

    private enum class Kind { NUM, RANGE, PACKET, KEY, SWITCH }
    private class Param(val uapi: String, val kind: Kind)

    companion object {
        private const val U32 = 0xffffffffL

        /** پارامترهای AmneziaWG: نام در کانفیگ (حروف کوچک) و نام و نوعش در هسته */
        private val PARAMS: Map<String, Param> = buildMap {
            for (k in listOf("jc", "jmin", "jmax", "s1", "s2", "s3", "s4")) put(k, Param(k, Kind.NUM))
            for (n in 1..4) put("h$n", Param("h$n", Kind.RANGE))
            for (n in 1..5) put("i$n", Param("i$n", Kind.PACKET))
            put("headerprotectionkey", Param("header_protection_key", Kind.KEY))
            put("randomtrailers", Param("random_trailers", Kind.SWITCH))
            put("disablecookies", Param("disable_cookies", Kind.SWITCH))
            put("contentpaddingaddition", Param("content_padding_addition", Kind.RANGE))
            put("rekeyaftertime", Param("rekey_after_time", Kind.RANGE))
            put("rekeytimeout", Param("rekey_timeout", Kind.RANGE))
            put("rejectaftertime", Param("reject_after_time", Kind.RANGE))
            put("keepalivetimeout", Param("keepalive_timeout", Kind.RANGE))
            put("maxhandshakeattempts", Param("max_handshake_attempts", Kind.RANGE))
        }
        private val LISTS = setOf("address", "dns", "allowedips")
        private val IFACE = PARAMS.keys + setOf("privatekey", "address", "dns", "mtu", "listenport")
        private val PEER = setOf("publickey", "presharedkey", "endpoint", "allowedips", "persistentkeepalive")
        /** خط‌های خود برنامه (Tunnel.kt) و دستورهای wg-quick که روی گوشی معنا ندارند */
        private val SKIPPED = setOf("gameonly", "includedapplications", "excludedapplications",
            "table", "fwmark", "preup", "postup", "predown", "postdown", "saveconfig")

        private fun bad(what: String): Nothing = error("wireguard: bad config: $what")

        /** این متن AmneziaWG است (دست‌کم یک پارامترش را دارد)، نه WireGuard ساده */
        fun isAmnezia(text: String): Boolean = text.lineSequence().any { '=' in it && it.substringBefore('=').trim().lowercase() in PARAMS }

        fun parse(text: String): WgConf {
            val iface = HashMap<String, String>()
            val peer = HashMap<String, String>()
            var at: HashMap<String, String>? = null
            var peers = 0
            for (raw in text.lines()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                if (line.startsWith("[")) {
                    at = when (line.lowercase()) {
                        "[interface]" -> iface
                        "[peer]" -> peer.also { if (++peers > 1) bad("more than one server") }
                        else -> bad("section $line")
                    }
                    continue
                }
                val k = line.substringBefore('=').trim()
                val key = k.lowercase()
                val v = line.substringAfter('=', "").trim()
                val into = at ?: bad("a line before [Interface]")
                if (key in SKIPPED) continue
                if (key !in (if (into === iface) IFACE else PEER)) error("wireguard: this app does not know «${k.take(40)}» (update the app)")
                if (v.isEmpty()) continue
                into[key] = if (key in LISTS && key in into) into[key] + "," + v else v
            }
            return WgConf(iface, peer)
        }

        private fun list(v: String?): List<String> = v.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }

        private val TAG = Regex("<([^<>]*)>")
        /** برچسب‌هایی که هسته می‌شناسد: با طول (تصادفی، حرف، رقم، اندازه‌ی داده) و بی مقدار (زمان، داده) */
        private val SIZED = setOf("r", "rc", "rd", "dz")
        private val PLAIN = setOf("t", "d", "ds")
        /** بزرگ‌ترین بسته‌ی UDP */
        private const val MAX_UDP = 0xffff

        /** یک خط I1 تا I5: «<b 0xc300><r 8><t>». چیزی که هسته نمی‌پذیرد همین‌جا خطای کانفیگ است، نه وسط وصل شدن */
        private fun tags(name: String, v: String): List<Tag> {
            if (TAG.replace(v, "").any { it == '<' || it == '>' }) bad("$name: a tag is not closed")
            val all = TAG.findAll(v).map { m ->
                val kind = m.groupValues[1].trim().takeWhile { !it.isWhitespace() }.lowercase()
                val arg = m.groupValues[1].trim().drop(kind.length).filterNot { it.isWhitespace() }
                when (kind) {
                    "b" -> Tag(kind, data = hexBytes(arg) ?: bad("$name: <b> is not hex"))
                    in SIZED -> Tag(kind, size = arg.toIntOrNull()?.takeIf { it in 0..MAX_UDP } ?: bad("$name: the length of <$kind>"))
                    in PLAIN -> Tag(kind)
                    else -> error("wireguard: this app does not know «$name <${kind.take(20)}>» (update the app)")
                }
            }.toList()
            if (all.sumOf { it.data?.size ?: it.size ?: 0 } > MAX_UDP) bad("$name is too long")
            return all
        }

        /** هگز با یا بی «0x» (هر دو شکل حرف)؛ صفر اول جاافتاده («0xc30») سر جایش می‌آید. null: خالی یا نادرست */
        private fun hexBytes(v: String): ByteArray? {
            val h = v.lowercase().removePrefix("0x")
            if (h.isEmpty() || h.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
            return h.padStart((h.length + 1) / 2 * 2, '0').chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }

        /** ۳۲ بایت base64 */
        private fun key(m: Map<String, String>, name: String): ByteArray? = m[name]?.let { v ->
            val b = try { Base64.getDecoder().decode(v) } catch (_: IllegalArgumentException) { bad(name) }
            if (b.size == 32) b else bad(name)
        }

        /** آی‌پی نوشته‌شده با رقم؛ نام دامنه null (هیچ‌وقت DNS پرسیده نمی‌شود) */
        internal fun literal(s: String): InetAddress? {
            val v4 = s.split(".").let { p -> p.size == 4 && p.all { o -> o.length in 1..3 && o.all { it in '0'..'9' } && o.toInt() <= 255 } }
            val v6 = s.count { it == ':' } >= 2 && s.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' || it == ':' || it == '.' }
            if (!v4 && !v6) return null
            return try { InetAddress.getByName(s) } catch (e: java.net.UnknownHostException) { null }
        }

        private fun nets(v: String?): List<Net> = list(v).map { n ->
            val ip = literal(n.substringBefore('/')) ?: bad("address")
            val max = ip.address.size * 8
            Net(ip, n.substringAfter('/', "$max").toIntOrNull()?.takeIf { it in 0..max } ?: bad("address"))
        }
    }
}
