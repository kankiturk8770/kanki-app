package cafe.kankipro.vpn

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

/*
 * کانفیگ Xray و Hysteria2
 * -----------------------
 * هسته‌ی رسمی Xray-core (فایل libxray.so که در واقع برنامه‌ی xray است) یک پراکسی SOCKS5 محلی باز می‌کند و
 * hev-socks5-tunnel همه‌ی ترافیک گوشی را به آن می‌فرستد. فایل‌های geo داخل برنامه نیستند (حجم کم)، پس کانفیگ
 * هیچ geosite/geoip ندارد. لینک‌های Xray از ساب پنل می‌آیند (بخش xray) و لینک Hysteria2 از آدرس کانفیگ خودش.
 * گواهی سرور: Xray از ۲۰۲۶ اتصال TLS بی‌بررسی (allowInsecure) را نمی‌پذیرد و کل کانفیگ را رد می‌کند؛ پس آن پارامتر
 * فرستاده نمی‌شود و سرور یا گواهی معتبر دارد یا لینک اثر انگشتش را (pcs / pinSHA256) یا نام گواهی را (vcn).
 */
object XrayCfg {
    /** اندازه‌ی بسته‌های gecko، پیش‌فرض خود Hysteria */
    private const val GECKO_MIN = 512
    private const val GECKO_MAX = 1200

    fun supported(link: String): Boolean {
        val l = link.trim().lowercase()
        return l.startsWith("vless://") || l.startsWith("vmess://") || l.startsWith("trojan://") || l.startsWith("ss://")
    }

    /** متنی که برنامه نگه می‌دارد (مثل Hysteria2، شبیه کانفیگ وایرگارد تا DNS و MTU و برنامه‌های مستثنی رویش اعمال شوند) */
    fun wrap(link: String): String {
        val l = link.trim()
        // one line of the stored text: a link with a line break would add its own lines (another Endpoint, DNS …)
        require(l.none { it == '\r' || it == '\n' }) { "xray: bad link" }
        val (h, p) = endpoint(l)
        val host = if (h.contains(':')) "[$h]" else h
        return "[Interface]\n[Xray]\nEndpoint = $host:$p\nURI = $l\n"
    }

    /** لینک سرور در متن نگه‌داشته‌ی Xray یا Hysteria2 (خط URI)؛ null اگر ندارد */
    fun linkOf(text: String): String? =
        text.lines().firstOrNull { it.trim().startsWith("URI", ignoreCase = true) }?.substringAfter("=")?.trim()?.ifEmpty { null }

    fun isXray(text: String) = text.lines().any { it.trim().equals("[Xray]", ignoreCase = true) }

    /** اسم پروتکل برای نمایش: VLESS، VMess، Trojan، Shadowsocks */
    fun protoName(link: String): String = when (link.trim().substringBefore("://").lowercase()) {
        "vless" -> "VLESS"; "vmess" -> "VMess"; "trojan" -> "Trojan"; else -> "Shadowsocks"
    }

    /** نام ترنسپورت در هسته از روی type لینک (در VMess: net)؛ h2 و splithttp قدیمی حالا همان XHTTP‌اند */
    private fun network(type: String): String = when (val t = type.trim().lowercase()) {
        "", "raw" -> "tcp"; "splithttp", "h2", "http" -> "xhttp"; "mkcp" -> "kcp"; else -> t
    }

    /**
     * نوع کوتاه یک لینک برای کارت‌ها: پروتکل، ترنسپورت (TCP ساده گفته نمی‌شود) و حداکثر یک نشانه («VLESS WS · CDN»، «VLESS · Reality»). XHTTP راه خود
     * VLESS است و تنها گفته می‌شود («XHTTP · Reality»)، تا جای وضعیت سرور کنارش بماند.
     * [via]: راهی که پنل برای این لینک گفته. لینک خراب فقط اسم پروتکلش را دارد؛ خطایش هنگام وصل شدن گفته می‌شود.
     */
    fun kindLabel(link: String, via: String = ""): String {
        val l = link.trim()
        val (type, header, security) = if (l.startsWith("vmess://", ignoreCase = true)) {
            val j = runCatching { vmessJson(l) }.getOrNull() ?: JSONObject()
            Triple(j.optString("net"), j.optString("type"), j.optString("tls"))
        } else query(parts(l).third).let { q -> Triple(q["type"].orEmpty(), q["headerType"].orEmpty(), q["security"].orEmpty()) }
        val transport = when (network(type)) {
            "xhttp" -> "XHTTP"; "ws" -> "WS"; "grpc" -> "gRPC"; "httpupgrade" -> "HTTPUpgrade"; "kcp" -> "mKCP"
            "tcp" -> "HTTP".takeIf { header.equals("http", ignoreCase = true) }
            else -> null
        }
        val mark = if (via == "cdn") "CDN" else "Reality".takeIf { security.equals("reality", ignoreCase = true) }
        val base = protoName(l).let {
            when {
                it == "Shadowsocks" && transport != null && mark != null -> "SS"
                it == "VLESS" && transport == "XHTTP" -> null
                else -> it
            }
        }
        return listOfNotNull(listOfNotNull(base, transport).joinToString(" "), mark).joinToString(" · ")
    }

    /**
     * کوتاه‌ترین اسم گویای یک نوع ([kindLabel]) برای کارت خانه: نشانه‌اش («XHTTP · Reality» ← «Reality»، «Trojan · CDN» ← «CDN»)، وگرنه
     * ترنسپورتش («VLESS gRPC» ← «gRPC»)، وگرنه خود پروتکل («VLESS»).
     */
    fun routeLabel(kind: String): String = kind.substringAfterLast('·').trim().substringAfterLast(' ')

    private fun b64(s: String): ByteArray? {
        var t = s.trim().replace('-', '+').replace('_', '/').replace("\n", "")
        while (t.length % 4 != 0) t += "="
        return runCatching { android.util.Base64.decode(t, android.util.Base64.DEFAULT) }.getOrNull()
    }

    private fun dec(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private fun query(q: String): Map<String, String> = q.split("&").filter { it.isNotEmpty() }.associate {
        val p = it.split("=", limit = 2)
        p[0] to dec(p.getOrElse(1) { "" })
    }

    internal fun hostPort(hp: String): Pair<String, Int> {
        val t = hp.trimEnd('/')
        val (host, port) = if (t.startsWith("[")) {
            val i = t.indexOf(']')
            if (i <= 1 || i + 2 > t.length || t[i + 1] != ':') error("xray: bad address")
            t.substring(1, i) to t.substring(i + 2)
        } else {
            val i = t.lastIndexOf(':')
            if (i <= 0) error("xray: no port in the link")
            t.substring(0, i) to t.substring(i + 1)
        }
        if (host.isBlank() || host.any { it.isWhitespace() || it.isISOControl() }) error("xray: bad address")
        return host to (port.toIntOrNull()?.takeIf { it in 1..65535 } ?: error("xray: bad port"))
    }

    /** the part between «://» and «#» split as (userinfo, host:port, query): the query is cut off first, so an «@» in a path or spx is never taken for the userinfo */
    private fun parts(link: String): Triple<String, String, String> {
        val rest = link.substringAfter("://").substringBefore("#")
        val main = rest.substringBefore("?")
        return Triple(main.substringBeforeLast("@", ""), main.substringAfterLast("@"), rest.substringAfter("?", ""))
    }

    /**
     * ss:// in both shapes as (method:password, host:port, query): SIP002 (ss://userinfo@host:port, the userinfo plain or base64)
     * and the old one with everything inside one base64 (ss://base64(method:password@host:port))
     */
    private fun ssParts(link: String): Triple<String, String, String> {
        val (userinfo, hp, q) = parts(link)
        if (userinfo.isEmpty()) {
            val all = String(b64(dec(hp).trimEnd('/')) ?: error("xray: bad ss link"), Charsets.UTF_8)
            val cred = all.substringBeforeLast("@", "")
            if (!cred.contains(":")) error("xray: bad ss link")
            return Triple(cred, all.substringAfterLast("@"), q)
        }
        val ui = dec(userinfo)
        val cred = if (ui.contains(":")) ui else String(b64(ui) ?: error("xray: bad ss link"), Charsets.UTF_8)
        if (!cred.contains(":")) error("xray: bad ss link")
        return Triple(cred, hp, q)
    }

    private fun vmessJson(link: String): JSONObject =
        JSONObject(String(b64(link.trim().substringAfter("://").substringBefore("#")) ?: error("xray: bad vmess link"), Charsets.UTF_8))

    /** آدرس و پورت سرور یک لینک */
    fun endpoint(link: String): Pair<String, Int> {
        val l = link.trim()
        if (HyUri.isLink(l)) return HyUri.parse(l).let { it.host to it.port }
        if (l.lowercase().startsWith("ss://")) return hostPort(ssParts(l).second)
        if (l.lowercase().startsWith("vmess://")) {
            val j = vmessJson(l)
            val host = j.optString("add").takeIf { h -> h.isNotBlank() && h.none { it.isWhitespace() || it.isISOControl() } } ?: error("xray: bad address")
            val port = (j.optString("port").toIntOrNull() ?: j.optInt("port")).takeIf { it in 1..65535 } ?: error("xray: bad port")
            return host to port
        }
        return hostPort(parts(l).second)
    }

    private fun isName(h: String) = h.any { it.isLetter() } && !h.contains(':')

    private fun csv(s: String) = JSONArray(s.split(",").map { it.trim() }.filter { it.isNotEmpty() })

    /** JSON داخل پارامتر لینک (extra، fm)؛ نیامده null. خرابش خطاست: سرور همان را انتظار دارد و بی آن هیچ‌وقت وصل نمی‌شود */
    private fun json(q: Map<String, String>, key: String): JSONObject? = q[key]?.takeIf { it.isNotBlank() }?.let {
        try { JSONObject(it) } catch (_: org.json.JSONException) { error("xray: bad $key in the link") }
    }

    /**
     * تنظیمات ترنسپورت و امنیت سمت کلاینت از پارامترهای لینک. host = آدرس سرور (برای SNI پیش‌فرض)
     * ترنسپورت‌ها: TCP (با هدر HTTP)، WebSocket، gRPC، HTTPUpgrade، XHTTP، mKCP
     * امنیت: TLS (SNI، ALPN، fingerprint، pcs، vcn، ech) و REALITY (pbk، sid، spx، pqv)
     * fm: پوشش‌های (finalmask) همان اینباند، همان‌طور که سرور دارد. seed و headerType قدیمی mKCP و fragment هم حالا پوشش‌اند و کنار
     * همان‌ها می‌نشینند؛ پوششی که خود fm دارد دوباره گذاشته نمی‌شود
     */
    private fun stream(q: Map<String, String>, host: String, defaultSecurity: String = ""): JSONObject {
        fun g(k: String) = q[k].orEmpty()
        val net = network(g("type"))
        val st = JSONObject().put("network", net)
        val fm = json(q, "fm") ?: JSONObject()
        val path = g("path").ifBlank { "/" }
        // the app connects by IP: the HTTP Host must stay the server's name (a CDN routes by it)
        val hh = g("host").ifBlank { if (isName(host)) host else "" }
        when (net) {
            "ws" -> st.put("wsSettings", JSONObject().put("path", path).put("host", hh))
            "httpupgrade" -> st.put("httpupgradeSettings", JSONObject().put("path", path).put("host", hh))
            "xhttp" -> {
                val x = JSONObject().put("path", path).put("host", hh).put("mode", g("mode").ifBlank { "auto" })
                json(q, "extra")?.let { x.put("extra", it) }
                st.put("xhttpSettings", x)
            }
            "grpc" -> {
                // بعضی پنل‌ها اسم سرویس را در path می‌گذارند
                val svc = g("serviceName").ifBlank { g("path").trim('/') }
                val gs = JSONObject().put("serviceName", svc).put("multiMode", g("mode") == "multi")
                if (g("authority").isNotBlank()) gs.put("authority", g("authority"))
                st.put("grpcSettings", gs)
            }
            "kcp" -> {
                st.put("kcpSettings", JSONObject().put("mtu", 1350).put("tti", 20).put("uplinkCapacity", 12).put("downlinkCapacity", 100))
                // a server of Xray 26 speaks mKCP as it is. The seed and header of old servers are masks now: the cipher
                // first (with no seed, mKCP's original one), then the header around it
                val head = g("headerType").lowercase().takeIf { it.isNotBlank() && it != "none" }
                if ((g("seed").isNotBlank() || head != null) && !has(fm, "udp", "mkcp-legacy")) {
                    val masks = mutableListOf(mask("mkcp-legacy", JSONObject().apply { if (g("seed").isNotBlank()) put("value", g("seed")) }))
                    head?.let { masks.add(mask("mkcp-legacy", JSONObject().put("header", it.removeSuffix("-video")))) }
                    fm.put("udp", JSONArray(masks + masks(fm, "udp")))
                }
            }
            else -> if (g("headerType") == "http") {
                val headers = JSONObject().apply { if (hh.isNotBlank()) put("Host", csv(hh)) }
                st.put("tcpSettings", JSONObject().put("header", JSONObject().put("type", "http").put("request", JSONObject().put("path", csv(path)).put("headers", headers))))
            }
        }
        val fp = g("fp").ifBlank { "chrome" }
        when (g("security").lowercase().ifBlank { defaultSecurity }) {
            "tls" -> {
                val t = JSONObject().put("serverName", g("sni").ifBlank { g("host").substringBefore(",").ifBlank { host } }).put("fingerprint", fp)
                if (g("alpn").isNotBlank()) t.put("alpn", csv(g("alpn")))
                g("pcs").takeIf { it.isNotBlank() }?.let { p -> t.put("pinnedPeerCertSha256", p.split(",").filter { it.isNotBlank() }.joinToString(",") { HyUri.certPin(it) }) }
                g("vcn").takeIf { it.isNotBlank() }?.let { t.put("verifyPeerCertByName", it) }
                g("ech").takeIf { it.isNotBlank() }?.let { t.put("echConfigList", it) }
                st.put("security", "tls").put("tlsSettings", t)
            }
            "reality" -> {
                val r = JSONObject().put("serverName", g("sni").ifBlank { if (isName(host)) host else "" }).put("fingerprint", fp)
                    .put("publicKey", g("pbk")).put("shortId", g("sid")).put("spiderX", g("spx").ifBlank { "/" })
                if (g("pqv").isNotBlank()) r.put("mldsa65Verify", g("pqv"))
                st.put("security", "reality").put("realitySettings", r)
            }
        }
        // mKCP is UDP: nothing there to cut
        val cut = if (net == "kcp" || has(fm, "tcp", "fragment")) null else fragment(q)
        cut?.let { fm.put("tcp", JSONArray(masks(fm, "tcp") + it)) }
        if (fm.length() > 0) st.put("finalmask", fm)
        return st
    }

    private fun mask(type: String, settings: JSONObject) = JSONObject().put("type", type).put("settings", settings)

    /** the masks of one layer (tcp, udp) of a finalmask. The list goes from the inside out: the last one is what the network sees */
    private fun masks(fm: JSONObject, layer: String): List<JSONObject> =
        fm.optJSONArray(layer)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()

    private fun has(fm: JSONObject, layer: String, type: String) = masks(fm, layer).any { it.optString("type").equals(type, ignoreCase = true) }

    /**
     * Hysteria2 با هسته‌ی Xray. رمز obfs فقط در finalmask.udp (gecko همان ماسک است با اندازه‌ی بسته)؛ نگه‌داشتن راه NAT هر ۱۰ ثانیه؛ سرعت
     * Brutal تعیین نمی‌شود (هسته خودش با BBR اندازه می‌گیرد). port-hopping اگر لینک پورت‌هایش را داده باشد: هم پورت سرور و هم پورت
     * خود گوشی عوض می‌شوند (وگرنه همه‌ی پرش‌ها از یک پورت گوشی یک جریان دیده می‌شد)، هر چند ثانیه که لینک گفته (وگرنه پیش‌فرض هسته).
     *
     * لینکی که می‌گوید گواهی سرور را نسنج (insecure) و نه اثر انگشتش را دارد نه نام گواهی را، همین‌جا رد می‌شود: هسته اتصال بی‌بررسی
     * نمی‌سازد و کاربر فقط پس از تمام شدن مهلت‌ها «وصل نشد» می‌دید.
     */
    private fun hysteria(h: HyUri, serverIp: String?): JSONObject {
        if (h.insecure && h.pin == null && h.certName == null) error("hysteria2: the server's certificate cannot be verified (insecure, and no pinSHA256 or vcn in the link)")
        val tls = JSONObject().put("serverName", h.sni).put("alpn", JSONArray().put("h3"))
        h.pin?.let { tls.put("pinnedPeerCertSha256", it) }
        h.certName?.let { tls.put("verifyPeerCertByName", it) }
        val masks = JSONArray()
        h.obfs?.let { o ->
            masks.put(mask("salamander", JSONObject().put("password", o.password).apply { if (o.gecko) put("packetSize", "$GECKO_MIN-$GECKO_MAX") }))
        }
        // the outermost mask: the core takes udphop only at the end of the list
        h.ports?.let { ports ->
            masks.put(mask("udphop", JSONObject().put("mode", "intervallocal,intervalremote").put("remotePorts", ports).apply { h.hopEvery?.let { put("interval", it) } }))
        }
        val fm = JSONObject().put("quicParams", JSONObject().put("keepAlivePeriod", 10))
        if (masks.length() > 0) fm.put("udp", masks)
        return JSONObject().put("protocol", "hysteria")
            .put("settings", JSONObject().put("version", 2).put("address", serverIp ?: h.host).put("port", h.port))
            .put(
                "streamSettings",
                JSONObject().put("network", "hysteria").put("hysteriaSettings", JSONObject().put("version", 2).put("auth", h.auth))
                    .put("security", "tls").put("tlsSettings", tls).put("finalmask", fm),
            )
    }

    /**
     * خروجی Xray از روی لینک. serverIp: آی‌پی که برنامه از قبل پیدا کرده (هسته‌ی Go روی اندروید
     * فایل resolv.conf ندارد و خودش دامنه را پیدا نمی‌کند)؛ اسم دامنه برای SNI و Host می‌ماند.
     * downloadIp: همان برای سرور دوم لینکی که دو سرور دارد ([downloadHost]).
     */
    fun outbound(link: String, serverIp: String? = null, downloadIp: String? = null): JSONObject {
        val out = named(link, serverIp)
        val down = downloadSettings(out) ?: return out
        val host = downloadAddress(down)
        (if (host.equals(endpoint(link).first, ignoreCase = true)) serverIp else downloadIp)?.let { dialByIp(down, host, it) }
        return out
    }

    /**
     * سرور دوم یک لینک XHTTP که راه برگشتش جداست (extra.downloadSettings.address)؛ null یعنی لینک فقط همان یک سرور خودش ([endpoint]) را دارد. هسته به
     * هر دو وصل می‌شود، پس هر دو باید از مسیرهای VPN بیرون باشند.
     */
    fun downloadHost(link: String): String? =
        downloadSettings(named(link, null))?.let { downloadAddress(it) }?.takeUnless { it.equals(endpoint(link).first, ignoreCase = true) }

    /** همه‌ی سرورهای یک لینک: خودش، و سرور دوم اگر دارد ([downloadHost]) */
    fun hosts(link: String): List<String> = listOfNotNull(endpoint(link).first, downloadHost(link))

    private fun downloadSettings(out: JSONObject): JSONObject? =
        out.optJSONObject("streamSettings")?.optJSONObject("xhttpSettings")?.optJSONObject("extra")?.optJSONObject("downloadSettings")

    /** هسته با راه برگشت بی‌آدرس اجرا می‌شود و با اولین درخواست می‌میرد: همین‌جا گفته می‌شود */
    private fun downloadAddress(down: JSONObject): String =
        down.optString("address").trim().removeSurrounding("[", "]").ifEmpty { error("xray: bad extra in the link") }

    /**
     * راه برگشت با آی‌پی ([ip]) به‌جای نام ([host]). هسته SNI و Host نگفته را از آدرس می‌سازد (Host، وگرنه serverName، وگرنه آدرس)؛ پس فقط همان جای خالی
     * نام را می‌گیرد و هر چه خود لینک گفته دست نمی‌خورد.
     */
    private fun dialByIp(down: JSONObject, host: String, ip: String) {
        down.put("address", ip)
        if (!isName(host)) return
        fun part(key: String) = down.optJSONObject(key) ?: JSONObject().also { down.put(key, it) }
        val (of, key) = when (down.optString("security").lowercase()) {
            "tls" -> part("tlsSettings") to "serverName"
            "reality" -> part("realitySettings") to "serverName"
            else -> (if (down.has("splithttpSettings") && !down.has("xhttpSettings")) part("splithttpSettings") else part("xhttpSettings")) to "host"
        }
        if (of.optString(key).isBlank()) of.put(key, host)
    }

    private fun named(link: String, serverIp: String?): JSONObject {
        val l = link.trim()
        if (HyUri.isLink(l)) return hysteria(HyUri.parse(l), serverIp)
        val scheme = l.substringBefore("://").lowercase()
        if (scheme == "vmess") {
            val j = vmessJson(l)
            fun s(k: String) = j.opt(k)?.toString().orEmpty()
            val net = s("net").lowercase()
            val q = mutableMapOf("type" to net, "security" to s("tls").lowercase().takeIf { it == "tls" || it == "reality" }.orEmpty())
            for (k in listOf("sni", "fp", "alpn", "host", "path", "mode", "pbk", "sid", "spx", "pqv", "pcs", "vcn", "ech", "extra", "fm")) q[k] = s(k)
            when (net) {
                // gRPC: the service is in path, the mode in type and the authority in host
                "grpc" -> { q["serviceName"] = s("path"); q["mode"] = s("mode").ifBlank { s("type") }; q["authority"] = s("host"); q["host"] = "" }
                // mKCP: path is the old seed; the panel leaves the «/» of the other transports there
                "kcp", "mkcp" -> { q["seed"] = s("path").takeUnless { it.startsWith("/") }.orEmpty(); q["headerType"] = s("type") }
                else -> q["headerType"] = s("type")
            }
            val set = JSONObject().put("address", serverIp ?: s("add")).put("port", s("port").toIntOrNull() ?: j.optInt("port"))
                .put("id", s("id")).put("security", s("scy").ifBlank { "auto" })
            return JSONObject().put("protocol", "vmess").put("settings", set).put("streamSettings", stream(q, s("add")))
        }
        val (userinfo, hp, qs) = if (scheme == "ss") ssParts(l) else parts(l)
        val (host, port) = hostPort(hp)
        val q = query(qs)
        // Xray 26.12: the server is written flat in settings (the old vnext / servers lists are refused)
        val set = JSONObject().put("address", serverIp ?: host).put("port", port)
        return when (scheme) {
            "vless" -> {
                set.put("id", dec(userinfo)).put("encryption", q["encryption"]?.ifBlank { null } ?: "none")
                q["flow"]?.takeIf { it.isNotBlank() }?.let { set.put("flow", it) }
                JSONObject().put("protocol", "vless").put("settings", set).put("streamSettings", stream(q, host))
            }
            "trojan" -> {
                set.put("password", dec(userinfo))
                // تروجان بدون TLS معنا ندارد: اگر لینک امنیت را نگفته، TLS
                JSONObject().put("protocol", "trojan").put("settings", set).put("streamSettings", stream(q, host, "tls"))
            }
            "ss" -> {
                set.put("method", userinfo.substringBefore(":")).put("password", userinfo.substringAfter(":"))
                val o = JSONObject().put("protocol", "shadowsocks").put("settings", set)
                // Shadowsocks روی ترنسپورت دیگر (ws، grpc …) یا با TLS
                if (listOf("type", "security", "fm", "fragment").any { q[it].orEmpty().isNotBlank() }) o.put("streamSettings", stream(q, host))
                o
            }
            else -> error("xray: unsupported link")
        }
    }

    /**
     * fragment لینک (پنل ۳.۶۵: «packets,length,interval») به شکل پوشش TCP هسته: بسته‌ی اول TLS (یا بسته‌های یک بازه) تکه‌تکه می‌رود.
     * null اگر نیست یا شکلی که Xray قبول می‌کند ندارد (تکه‌ی بی‌اندازه و بسته‌ی صفرم کل کانفیگ را رد می‌کنند)
     */
    private fun fragment(q: Map<String, String>): JSONObject? {
        val p = q["fragment"]?.split(",")?.map { it.trim() }?.takeIf { it.size == 3 } ?: return null
        fun range(x: String, min: Int): Boolean {
            val a = x.substringBefore("-")
            val b = x.substringAfter("-", a)
            return a.isNotEmpty() && b.isNotEmpty() && a.length <= 5 && b.length <= 5 && (a + b).all { it in '0'..'9' } && a.toInt() in min..b.toInt()
        }
        val (packets, length, interval) = p
        if (!(packets == "tlshello" || range(packets, 1)) || !range(length, 1) || !range(interval, 0)) return null
        return mask("fragment", JSONObject().put("packets", packets).put("lengths", JSONArray().put(length)).put("delays", JSONArray().put(interval)))
    }

    /**
     * خطی از گزارش هسته که برای پیدا کردن خرابی لازم است. هسته سطح info دارد، چون دلیل وصل نشدن به سرور (مثلاً گواهی نامعتبر) را
     * فقط آن‌جا می‌نویسد؛ خط‌های عادی همان سطح (که مقصد کاربر را هم دارند) همین‌جا دور ریخته می‌شوند و نگه داشته نمی‌شوند.
     */
    fun notable(line: String): Boolean =
        "[Info]" !in line && "[Debug]" !in line || "failed to process outbound traffic" in line

    /** کل کانفیگ Xray: یک ورودی SOCKS محلی و یک خروجی به سرور. فهرست اتصال‌های کاربر (access) هیچ‌وقت نوشته نمی‌شود */
    fun config(link: String, serverIp: String, socksPort: Int, auth: SocksAuth, downloadIp: String? = null): String {
        val out = outbound(link, serverIp, downloadIp).put("tag", "proxy")
        val socks = JSONObject().put("tag", "socks").put("listen", auth.host).put("port", socksPort).put("protocol", "socks")
            .put("settings", auth.xraySettings())
            .put("sniffing", JSONObject().put("enabled", false))
        return JSONObject()
            .put("log", JSONObject().put("access", "none").put("loglevel", "info"))
            .put("inbounds", JSONArray().put(socks))
            .put("outbounds", JSONArray().put(out).put(JSONObject().put("protocol", "blackhole").put("tag", "block")))
            .toString()
    }
}

/**
 * نام و رمز تصادفی پراکسی SOCKS محلی هر اتصال (۱.۳۵، بررسی امنیتی). پراکسی روی 127.0.0.1 است ولی هر برنامه‌ی دیگر گوشی
 * هم به 127.0.0.1 دسترسی دارد: بی رمز، یک برنامه‌ی دیگر می‌توانست از همین پراکسی رد شود (حتی برنامه‌ای که از VPN بیرون
 * گذاشته شده یا در حالت «فقط برنامه‌های انتخابی» نباید از VPN رد شود) و آدرس واقعی سرور VPN را بفهمد. حالا فقط هسته‌ی
 * tun2socks خود برنامه رمز را دارد. رمز هر اتصال تازه است.
 */
class SocksAuth(val user: String, val pass: String, val host: String = "127.0.0.1") {
    /** یک پورت آزاد روی همین آدرس (هسته کمی بعد همان را می‌گیرد) */
    fun freePort(): Int = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName(host)).use { it.localPort }

    fun xraySettings(): JSONObject = JSONObject()
        .put("auth", "password")
        .put("accounts", JSONArray().put(JSONObject().put("user", user).put("pass", pass)))
        .put("udp", true)

    companion object {
        private val rnd = java.security.SecureRandom()
        private fun hex(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }.hex()
        /**
         * ۱.۳۷ (بررسی امنیتی): رمز SOCKS فقط TCP را می‌بندد؛ Xray اجازه‌ی UDP را با IP فرستنده می‌دهد و همه‌ی برنامه‌های گوشی از
         * 127.0.0.1 می‌آیند. پس پراکسی روی یک آدرس تصادفی 127.x.y.z (حدود ۱۶ میلیون حالت × پورت تصادفی) گوش می‌دهد که برنامه‌ی
         * دیگری نه آن را می‌داند و نه با اسکن 127.0.0.1 پیدایش می‌کند (هم جلوی رد شدن UDP، هم جلوی گرفتن زودتر پورت).
         */
        fun random(): SocksAuth {
            fun b() = 1 + rnd.nextInt(254)
            return SocksAuth("k" + hex(8), hex(24), "127.${b()}.${b()}.${b()}")
        }
    }
}

