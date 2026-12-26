package cafe.kankipro.vpn

import java.net.URLDecoder

/**
 * لینک hysteria2://رمز@دامنه:پورت/?sni=..&insecure=1&obfs=salamander&obfs-password=..#اسم
 *
 * obfs: پوشش بسته‌ها: salamander یا gecko (همان salamander، با دست‌دادن خردشده در بسته‌های با اندازه‌ی تصادفی). پوششی که این
 * نسخه نمی‌شناسد خطاست، چون سرور پشت آن به بسته‌ی بی‌پوشش هیچ جوابی نمی‌دهد.
 * ports: پورت‌های اضافه‌ی port-hopping («5000-6000,7000»)، از خود آدرس (host:443,5000-6000) یا پارامتر mport / ports.
 * hopEvery: فاصله‌ی دو پرش به ثانیه، یک عدد یا بازه («20-40»)، از hop-interval یا mportHopInt؛ null یعنی پیش‌فرض هسته (۳۰).
 * certName: نامی که گواهی سرور باید داشته باشد (vcn یا verifyPeerCertByName؛ چند نام با ویرگول)، وقتی با sni یکی نیست.
 * pin: اثر انگشت SHA-256 گواهی سرور (pinSHA256)، ۶۴ رقم هگز. insecure: گواهی سرور معتبر نیست. هسته‌ی Xray اتصال بی‌بررسی گواهی را
 * نمی‌پذیرد، پس چنین لینکی باید pinSHA256 یا vcn داشته باشد، وگرنه [XrayCfg.outbound] همان اول خطای گواهی می‌دهد.
 */
data class HyUri(
    val auth: String,
    val host: String,
    val port: Int,
    val sni: String,
    val insecure: Boolean,
    val obfs: Obfs?,
    val ports: String? = null,
    val pin: String? = null,
    val hopEvery: String? = null,
    val certName: String? = null,
) {
    data class Obfs(val password: String, val gecko: Boolean = false)

    companion object {
        fun isLink(text: String): Boolean = text.trim().lowercase().let { it.startsWith("hysteria2://") || it.startsWith("hy2://") }

        fun parse(text: String): HyUri {
            // the #name is only a label (spaces, «|», Persian) and never reaches the parser
            val s = text.trim().substringBefore('#')
            require(isLink(s)) { "not a hysteria2 link" }
            require(s.none { it.isISOControl() || it.isWhitespace() }) { "hysteria2: bad link" }
            val rest = s.substringAfter("://")
            val main = rest.substringBefore('?')
            val (host, portSpec) = address(main.substringAfterLast('@').substringBefore('/'))
            val q = rest.substringAfter('?', "").split("&").filter { it.contains("=") }.associate {
                val p = it.split("=", limit = 2)
                p[0] to pct(p[1])
            }
            val port = if (portSpec.isEmpty()) 443 else portSpec.takeWhile { it.isDigit() }.toIntOrNull()?.takeIf { it in 1..65535 } ?: error("hysteria2: bad port")
            val hop = listOf(portSpec.takeIf { ',' in it || '-' in it }, q["mport"], q["ports"]).firstOrNull { !it.isNullOrBlank() }
            return HyUri(
                auth = pct(main.substringBeforeLast('@', "")),
                host = host,
                port = port,
                sni = q["sni"]?.takeIf { it.isNotBlank() } ?: host,
                insecure = q["insecure"] == "1" || q["insecure"] == "true",
                obfs = obfs(q["obfs"].orEmpty().lowercase(), q["obfs-password"].orEmpty()),
                ports = hop?.let { portList(it) },
                pin = q["pinSHA256"]?.takeIf { it.isNotBlank() }?.let { certPin(it) },
                hopEvery = listOf(q["hop-interval"], q["mportHopInt"]).firstOrNull { !it.isNullOrBlank() }?.let { seconds(it) },
                certName = listOf(q["vcn"], q["verifyPeerCertByName"]).firstOrNull { !it.isNullOrBlank() }?.trim(),
            )
        }

        private fun obfs(kind: String, password: String): Obfs? = when {
            kind.isEmpty() || kind == "none" || password.isEmpty() -> null
            kind == "salamander" -> Obfs(password)
            kind == "gecko" -> Obfs(password, gecko = true)
            else -> error("hysteria2: this app does not know obfs «${kind.take(20)}» (update the app)")
        }

        /** (میزبان، بخش پورت)؛ IPv6 داخل کروشه */
        private fun address(a: String): Pair<String, String> {
            val v6 = a.startsWith("[")
            val end = if (v6) a.indexOf(']') else a.indexOf(':').let { if (it < 0) a.length else it }
            require(end > if (v6) 1 else 0) { "hysteria2: no server address" }
            val tail = a.substring(if (v6) end + 1 else end)
            require(tail.isEmpty() || tail.startsWith(":")) { "hysteria2: bad address" }
            return a.substring(if (v6) 1 else 0, end) to tail.removePrefix(":")
        }

        /** فهرست پورت‌ها فقط با عدد و بازه‌ی درست؛ وگرنه خطا (نه بخشی از آن) */
        private fun portList(v: String): String {
            val parts = v.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val ok = parts.isNotEmpty() && parts.all { p ->
                val ends = p.split("-").map { it.toIntOrNull() ?: 0 }
                ends.size in 1..2 && ends.all { it in 1..65535 } && ends.first() <= ends.last()
            }
            require(ok) { "hysteria2: bad port list" }
            return parts.joinToString(",")
        }

        /** هسته پرش زیر این را رد می‌کند (با کل کانفیگ) */
        private const val MIN_HOP_S = 5
        private const val MAX_HOP_S = 86_400

        /**
         * «30»، «30s» یا «20-40»: ثانیه، هر دو سر در بازه‌ی قابل قبول هسته. مقدار خراب نادیده گرفته می‌شود: فاصله‌ی پرش فقط سمت گوشی
         * است و با پیش‌فرض هسته هم همان سرور جواب می‌دهد
         */
        private fun seconds(v: String): String? {
            val ends = v.trim().split("-").map { p -> p.trim().removeSuffix("s").toIntOrNull()?.coerceIn(MIN_HOP_S, MAX_HOP_S) ?: return null }
            return when (ends.size) {
                1 -> "${ends[0]}"
                2 -> if (ends[0] <= ends[1]) "${ends[0]}-${ends[1]}" else null
                else -> null
            }
        }

        /** اثر انگشت گواهی: هگز، با یا بی «:»؛ مقدار خراب خطاست (نادیده گرفتنش یعنی بی‌بررسی وصل شدن) */
        internal fun certPin(v: String): String {
            val h = v.trim().replace(":", "").lowercase()
            require(h.length == 64 && h.all { it in '0'..'9' || it in 'a'..'f' }) { "bad certificate pin" }
            return h
        }

        /** percent-decoding only: a «+» in a password stays «+» (URLDecoder alone would make it a space) */
        internal fun pct(v: String): String = URLDecoder.decode(v.replace("+", "%2B"), "UTF-8")

        /**
         * متنی که برنامه برای Hysteria2 نگه می‌دارد، شبیه کانفیگ وایرگارد ساخته می‌شود
         * تا تنظیمات DNS و MTU و برنامه‌های مستثنی با همان توابع قبلی روی آن اعمال شوند.
         */
        fun wrap(uri: String): String {
            val u = uri.trim()
            val h = parse(u)
            val host = if (h.host.contains(':')) "[${h.host}]" else h.host
            return "[Interface]\n[Hysteria2]\nEndpoint = $host:${h.port}\nURI = $u\n"
        }
    }
}
