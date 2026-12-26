package cafe.kankipro.vpn

/**
 * انتخاب‌های فعلی کاربر که هنگام هر وصل شدن روی کانفیگ خود سرور می‌نشینند؛ برای اتصال از حساب ([connect]) و برای آخرین کانفیگ (کاشی و
 * «همیشه روشن») یکی، پس هیچ تنظیمی از روز قبل نمی‌ماند.
 *
 * [gated]: از دروازه‌ی بازی‌ها می‌گذرد (گیمینگ)؛ [games]: بازی‌هایی که کاربر روشن کرده (خالی: بازی‌های پیداشده‌ی گوشی).
 */
internal class TunnelChoices(val mtu: String, val excluded: Set<String>, val gated: Boolean, val games: Set<String>, val dns: String) {
    /** [server]: کانفیگ خود سرور؛ [detect]: بازی‌های نصب‌شده. گیمینگ بی هیچ بازی مجاز خطاست ([GAME_NONE])، نه تونلی بی دروازه */
    fun on(server: String, detect: () -> Collection<String>): String {
        val wg = HyEngine.isWg(server)
        // کانفیگی که ۱.۵۷.۰ و قبل‌تر نگه داشته انتخاب‌های همان روز را در خود دارد. MTU لینک‌های Xray و Hysteria2 هم فقط از همان‌جاست
        var cfg = server.lines().filterNot { l -> '=' in l && l.substringBefore('=').trim().lowercase().let { it in CHOSEN || (!wg && it == "mtu") } }.joinToString("\n")
        cfg = applyKeepalive(applyMtu(cfg, mtu), KEEPALIVE_S)
        if (wg) cfg = stripIpv6(cfg)
        cfg = applyExcluded(cfg, excluded)
        if (gated) {
            // گیمینگ با هر پروتکلی: فقط بازی‌های همان یک فهرست («بازی‌ها») اینترنت دارند؛ بقیه‌ی برنامه‌ها تا قطع بسته‌اند
            val open = GameApps.allowed(games, detect)
            if (open.isEmpty()) throw IllegalStateException(GAME_NONE)
            cfg = applyGameOnly(cfg, open)
        }
        return DnsOptions.apply(cfg, dns)
    }

    private companion object {
        const val KEEPALIVE_S = 25
        val CHOSEN = setOf("excludedapplications", "gameonly")
    }
}

/** نگه‌داشتن مسیر NAT برای اتصال و پینگ پایدار */
fun applyKeepalive(cfg: String, sec: Int = 15): String {
    if (cfg.lines().any { it.trim().startsWith("PersistentKeepalive", ignoreCase = true) }) return cfg
    val lines = cfg.lines().toMutableList()
    val i = lines.indexOfFirst { it.trim().equals("[Peer]", ignoreCase = true) }
    if (i >= 0) lines.add(i + 1, "PersistentKeepalive = $sec")
    return lines.joinToString("\n")
}

/** تونل‌زنی انتخابی: این برنامه‌ها از VPN رد نمی‌شوند */
fun applyExcluded(cfg: String, pkgs: Set<String>): String {
    if (pkgs.isEmpty()) return cfg
    val lines = cfg.lines().filterNot { it.trim().startsWith("ExcludedApplications", ignoreCase = true) }.toMutableList()
    val i = lines.indexOfFirst { it.trim().equals("[Interface]", ignoreCase = true) }
    if (i >= 0) lines.add(i + 1, "ExcludedApplications = " + pkgs.sorted().joinToString(", "))
    return lines.joinToString("\n")
}

/**
 * گیمینگ با هر پروتکل (WireGuard، AmneziaWG): فقط این برنامه‌ها و پیش‌نیازهای ورود بازی
 * (سرویس‌های گوگل و پلی‌استور) اینترنت دارند؛ DNS همیشه رد می‌شود و بقیه‌ی برنامه‌ها تا قطع VPN اینترنت ندارند.
 */
fun applyGameOnly(cfg: String, games: Set<String>): String {
    if (games.isEmpty()) return cfg
    val lines = cfg.lines().filterNot { it.trim().startsWith("GameOnly", ignoreCase = true) }.toMutableList()
    val i = lines.indexOfFirst { it.trim().equals("[Interface]", ignoreCase = true) }
    // ۱.۴۵.۱: همان فهرست دروازه‌ی گیمینگ (AppGate): بازی‌ها + سرویس‌های گوگل؛ Play Store و Chrome هرگز (حتی اگر انتخاب شده‌اند)
    if (i >= 0) lines.add(i + 1, "GameOnly = " + GameApps.gatePackages(games).sorted().joinToString(", "))
    return lines.joinToString("\n")
}

/**
 * بستن کامل IPv6 در کانفیگ وایرگارد/امنزیا: آدرس، مسیر (AllowedIPs) و DNS ای‌پی‌وی‌شش حذف می‌شوند.
 * در ایران IPv6 کار نمی‌کند و برنامه‌ها پیش از برگشتن به IPv4 معطل می‌مانند (پینگ بالا و کندی).
 */
fun stripIpv6(cfg: String): String {
    fun keepV4(v: String): String =
        v.split(",").map { it.trim() }.filter { it.isNotEmpty() && !it.contains(":") }.joinToString(", ")
    return cfg.lines().mapNotNull { line ->
        val t = line.trim()
        if (!t.contains("=")) return@mapNotNull line
        val key = t.substringBefore("=").trim()
        val v = keepV4(t.substringAfter("="))
        when (key.lowercase()) {
            "address" -> if (v.isEmpty()) line else "$key = $v"
            "dns" -> if (v.isEmpty()) null else "$key = $v"
            // ۱.۳۸ (بررسی امنیتی): «::/0» می‌ماند تا IPv6 برنامه‌ها بیرون از تونل نرود؛ چون آدرس IPv6 نیست، برنامه‌ها فوری IPv4 می‌گیرند
            "allowedips" -> v.ifEmpty { "0.0.0.0/0" }.let { a ->
                "$key = " + a + if (t.contains("::/0") || a.contains("0.0.0.0/0")) ", ::/0" else ""
            }
            else -> line
        }
    }.joinToString("\n")
}
