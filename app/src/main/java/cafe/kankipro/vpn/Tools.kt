package cafe.kankipro.vpn

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * تست پینگ سرورها.
 * AmneziaWG، WireGuard و Hysteria2 روی UDP کار می‌کنند و پورتشان به اتصال TCP جواب نمی‌دهد؛
 * پس برای آن‌ها اول پینگ ICMP، بعد isReachable و در آخر اتصال TCP به یک پورت TCP شناخته‌شده‌ی
 * همان سرور سنجیده می‌شود. Xray (روی TCP) با زمان اتصال TCP به پورت خودش سنجیده می‌شود.
 */
object Pinger {
    private fun pingBin(): String =
        listOf("/system/bin/ping", "/system/xbin/ping").firstOrNull { java.io.File(it).exists() } ?: "ping"

    /** زمان‌های پاسخ ICMP (میلی‌ثانیه) */
    private fun icmpTimes(host: String, count: Int): List<Double> = runCatching {
        // آدرس از پنل می‌آید؛ چیزی که با «-» شروع شود را ping گزینه می‌خواند
        if (host.isEmpty() || host.startsWith("-") || host.any { it.isWhitespace() }) return@runCatching emptyList<Double>()
        val args = mutableListOf(pingBin(), "-c", count.toString(), "-W", "2")
        if (count > 1) { args.add("-i"); args.add("0.3") }
        args.add(host)
        val p = ProcessBuilder(args).redirectErrorStream(true).start()
        // the output is drained while ping runs (a full pipe would stall it); a ping past its time is killed
        val buf = StringBuilder()
        val reader = Thread {
            runCatching { p.inputStream.bufferedReader().forEachLine { l -> synchronized(buf) { if (buf.length < 16_384) buf.append(l).append('\n') } } }
                .onFailure { android.util.Log.w("KankiPing", "ping output: ${it.javaClass.simpleName}") }
        }.apply { isDaemon = true; start() }
        val done = try { p.waitFor(4L + count * 2L, TimeUnit.SECONDS) } finally { if (p.isAlive) p.destroyForcibly() }
        reader.join(500)
        if (!done) return@runCatching emptyList<Double>()
        val out = synchronized(buf) { buf.toString() }
        Regex("""time[=<]\s*([\d.]+)""").findAll(out).mapNotNull { it.groupValues[1].toDoubleOrNull() }.toList()
    }.getOrDefault(emptyList())

    /** پینگ ICMP؛ میانگین به میلی‌ثانیه یا null */
    fun icmp(host: String, count: Int = 2): Long? {
        val t = icmpTimes(host, count)
        return if (t.isEmpty()) null else t.average().toLong().coerceAtLeast(1)
    }
}

/** پینگ واقعی مثل v2rayNG: زمان پاسخ HTTP از مسیر فعلی (وقتی تونل بالاست، از داخل تونل) */
object RealPing {
    private const val URL_204 = "http://www.gstatic.com/generate_204"
    private const val URL_CF = "http://cp.cloudflare.com/generate_204"

    /** برای نظارت بر سلامت تونل: اگر یکی از دو آدرس جواب داد، تونل زنده است */
    fun alive(): Boolean = once(URL_204) != null || once(URL_CF) != null

    /** یک درخواست کوتاه برای بررسی اتصال تازه: دو آدرس به نوبت، هر کدام با مهلت کوتاه */
    fun quick(attempt: Int): Long? = once(if (attempt % 2 == 0) URL_204 else URL_CF, 3000)

    /**
     * یک پینگ از داخل تونل. زمان DNS حساب نمی‌شود (قبلاً حساب می‌شد و DNS کند داخل تونل پینگ را ۶۰۰۰ تا ۸۰۰۰ نشان می‌داد):
     * آدرس جدا گرفته می‌شود، بعد فقط رفت‌وبرگشت. وصل شدن TCP خودش یک رفت‌وبرگشت است (WireGuard، AmneziaWG)؛
     * وقتی خود گوشی جوابش را می‌دهد (tun2socks: Hysteria2، Xray، زیر ۳ میلی‌ثانیه) زمان جواب HTTP حساب می‌شود.
     */
    fun once(url: String = URL_204, timeoutMs: Int = 5000): Long? = runCatching {
        val u = URL(url)
        val ip = java.net.InetAddress.getByName(u.host)
        java.net.Socket().use { s ->
            s.soTimeout = timeoutMs
            val t0 = System.nanoTime()
            s.connect(java.net.InetSocketAddress(ip, if (u.port > 0) u.port else 80), timeoutMs)
            val connectMs = (System.nanoTime() - t0) / 1_000_000
            val t1 = System.nanoTime()
            s.getOutputStream().apply {
                write("HEAD ${u.path.ifEmpty { "/" }} HTTP/1.1\r\nHost: ${u.host}\r\nConnection: close\r\n\r\n".toByteArray())
                flush()
            }
            val line = s.getInputStream().bufferedReader().readLine() ?: return@runCatching null
            val replyMs = (System.nanoTime() - t1) / 1_000_000
            if (!line.startsWith("HTTP/") || (" 204" !in line && " 200" !in line)) return@runCatching null
            (if (connectMs >= 3) connectMs else replyMs).coerceAtLeast(1)
        }
    }.getOrNull()

    /**
     * پینگ لایه‌ی ۳ (WireGuard، AmneziaWG): بسته‌ی وصل شدن TCP واقعاً تا سرور می‌رود و برمی‌گردد،
     * پس زمان وصل شدن خودش یک رفت‌وبرگشت است. DNS جدا و بیرون از زمان.
     */
    fun l3(url: String = URL_204, timeoutMs: Int = 5000): Long? = runCatching {
        val u = URL(url)
        val ip = java.net.InetAddress.getByName(u.host)
        java.net.Socket().use { s ->
            val t0 = System.nanoTime()
            s.connect(java.net.InetSocketAddress(ip, if (u.port > 0) u.port else 80), timeoutMs)
            ((System.nanoTime() - t0) / 1_000_000).coerceAtLeast(1)
        }
    }.getOrNull()

    /**
     * پینگ وقتی خود گوشی اتصال TCP را جواب می‌دهد (Xray و Hysteria2 با tun2socks): زمان وصل شدن چند میلی‌ثانیه‌ی
     * محلی است (همان «۳ms» غلط) و اولین جواب HTTP چند رفت‌وبرگشت دارد (باز کردن راه تا سرور + وصل شدن سرور به
     * مقصد؛ همان «۴۰۰ms» غلط). پس روی یک اتصال زنده دو درخواست پشت‌سرهم: دومی فقط یک رفت‌وبرگشت است.
     */
    fun proxied(url: String = URL_204, timeoutMs: Int = 5000): Long? = runCatching {
        val u = URL(url)
        val ip = java.net.InetAddress.getByName(u.host)
        // one deadline for the whole exchange: a server that trickles one byte at a time never holds it past timeoutMs
        val end = System.nanoTime() + timeoutMs * 1_000_000L
        fun left(): Int = ((end - System.nanoTime()) / 1_000_000L).toInt()
        java.net.Socket().use { s ->
            s.soTimeout = timeoutMs
            s.tcpNoDelay = true
            s.connect(java.net.InetSocketAddress(ip, if (u.port > 0) u.port else 80), left().coerceAtLeast(1))
            val out = s.getOutputStream()
            val inp = s.getInputStream()
            val req = "HEAD ${u.path.ifEmpty { "/" }} HTTP/1.1\r\nHost: ${u.host}\r\nConnection: keep-alive\r\n\r\n".toByteArray()
            /** سرآیندهای یک جواب را تا خط خالی می‌خواند؛ false اگر جواب سالم نبود */
            fun answer(): Boolean {
                val sb = StringBuilder()
                while (true) {
                    val l = left()
                    if (l <= 0) return false
                    s.soTimeout = l
                    val c = inp.read()
                    if (c < 0) return false
                    sb.append(c.toChar())
                    if (sb.endsWith("\r\n\r\n")) break
                    if (sb.length > 8192) return false
                }
                val first = sb.lineSequence().firstOrNull().orEmpty()
                return first.startsWith("HTTP/") && (" 204" in first || " 200" in first)
            }
            out.write(req); out.flush()
            if (!answer()) return@runCatching null
            val t0 = System.nanoTime()
            out.write(req); out.flush()
            if (!answer()) return@runCatching null
            ((System.nanoTime() - t0) / 1_000_000).coerceAtLeast(1)
        }
    }.getOrNull()

}


