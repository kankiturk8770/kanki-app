package cafe.kankipro.vpn

import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * پینگ ICMP خود سرور؛ فقط برای ترتیب امتحان AmneziaWG و WireGuard پیش از وصل شدن ([preScore])، که بی کلید هیچ جوابی نمی‌دهند. پینگی که
 * به کاربر نشان داده می‌شود همیشه با خود کانفیگ است ([Probe]، [XrayProbe])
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
    const val URL_204 = "http://www.gstatic.com/generate_204"
    const val URL_CF = "http://cp.cloudflare.com/generate_204"

    /** یک مهلت برای کل یک سنجش (نام، وصل شدن، جواب): هیچ مرحله‌ای بیشتر از باقی‌مانده‌ی همان وقت نمی‌گیرد */
    private class Deadline(timeoutMs: Int) {
        private val end = System.nanoTime() + timeoutMs * 1_000_000L
        fun leftOrNull(): Int? = ((end - System.nanoTime()) / 1_000_000L).toInt().takeIf { it > 0 }
        fun left(): Int = leftOrNull() ?: throw java.net.SocketTimeoutException("deadline")
    }

    private fun port(u: URL) = if (u.port > 0) u.port else 80

    private fun head(u: URL, keep: Boolean) =
        "HEAD ${u.path.ifEmpty { "/" }} HTTP/1.1\r\nHost: ${u.host}\r\nConnection: ${if (keep) "keep-alive" else "close"}\r\n\r\n".toByteArray()

    /** مهلت این‌که معلوم شود تونلی که وصل است هنوز جواب می‌دهد */
    const val ALIVE_MS = 8_000L
    /** … و حداکثر با این تعداد درخواست: تونلی که همه را همان لحظه رد می‌کند تا آخر مهلت منتظر نمی‌ماند */
    const val ALIVE_TRIES = 4
    /** درخواستی که تا این مدت جواب نداد یک همراه می‌گیرد؛ درخواستی که همان لحظه رد شد بعد از [RETRY_MS] تکرار می‌شود */
    private const val NEXT_MS = 2_000L
    private const val RETRY_MS = 400L
    /** [first] هر چند وقت یک بار «دیگر لازم نیست» را می‌بیند */
    private const val LOOK_MS = 200L
    private const val NOTHING = -1L

    private val askers = Executors.newCachedThreadPool { r -> Thread(r, "kanki-ask").apply { isDaemon = true } }

    /** تونل فعلی تا [limitMs] واقعاً جوابی از اینترنت آورد؟ (تأیید اتصال تازه و نظارت بر سلامت آن) */
    fun alive(limitMs: Long = ALIVE_MS, tries: Int = ALIVE_TRIES, stop: () -> Boolean = { false }): Boolean =
        first(limitMs, tries, stop, ::answer) != null

    /**
     * اولین جواب [ask]، از دو آدرس به نوبت، تا [limitMs]؛ null: جوابی نیامد (یا هر [tries] درخواست رد شد، یا [stop]).
     * درخواستی که دیر کرده هرگز بریده نمی‌شود: تا آخر مهلت زنده می‌ماند و بعدی کنارش می‌رود. روی اینترنت کند یا پرافت، فقط باز شدن راه
     * تا سرور چند ثانیه است؛ با بریدن و از صفر شروع کردن، سرور سالم هیچ‌وقت به جواب نمی‌رسید.
     */
    fun first(limitMs: Long, tries: Int = Int.MAX_VALUE, stop: () -> Boolean = { false }, ask: (url: String, leftMs: Int) -> Long?): Long? {
        val end = System.nanoTime() + limitMs * 1_000_000L
        val answers = LinkedBlockingQueue<Long>()
        var next = System.nanoTime()
        var sent = 0
        var failed = 0
        while (failed < tries && !stop()) {
            val now = System.nanoTime()
            val left = (end - now) / 1_000_000L
            if (left <= 0) return null
            if (sent < tries && now - next >= 0) {
                val url = if (sent++ % 2 == 0) URL_204 else URL_CF
                askers.execute { answers.add(ask(url, left.toInt()) ?: NOTHING) }
                next = now + NEXT_MS * 1_000_000L
            }
            val ms = answers.poll(minOf(left, LOOK_MS), TimeUnit.MILLISECONDS) ?: continue
            if (ms != NOTHING) return ms
            failed++
            next = minOf(next, System.nanoTime() + RETRY_MS * 1_000_000L)
        }
        return null
    }

    /**
     * یک جواب از سرور کافی است. Xray و Hysteria2: از پراکسی محلی هسته، پس نام را سرور پیدا می‌کند و هیچ رشته‌ی [Lookup] گرفته
     * نمی‌شود؛ WireGuard و AmneziaWG پراکسی ندارند: از خود تونل.
     */
    private fun answer(url: String, timeoutMs: Int): Long? {
        val via = HyEngine.socks ?: return once(url, timeoutMs)
        return proxied(url, timeoutMs, via, single = true)
    }

    /** آدرسی که بار پیش به پینگ زنده جواب داد */
    @Volatile private var answering = URL_204

    /**
     * پینگ زنده‌ی اتصال فعلی، با روش درست همان تونل: پراکسی محلی هسته هست (Xray، Hysteria2) یا نیست (WireGuard، AmneziaWG: [once]،
     * که عددش همان یک رفت‌وبرگشت وصل شدن است ولی فقط با جواب درست صفحه). اگر یکی از دو آدرس ([pages]) از کشور سرور بسته باشد
     * دیگری پرسیده می‌شود، و همان برای دفعه‌ی بعد می‌ماند.
     */
    fun live(pages: List<String> = listOf(URL_204, URL_CF)): Long? {
        for (url in pages.sortedByDescending { it == answering }) {
            val ms = if (HyEngine.socks != null) proxied(url) else once(url)
            if (ms != null) { answering = url; return ms }
        }
        return null
    }

    /**
     * یک پینگ از داخل تونل، در کل حداکثر [timeoutMs] (نام هم: [Lookup]). زمان DNS در عدد پینگ حساب نمی‌شود (قبلاً حساب می‌شد و
     * DNS کند داخل تونل پینگ را ۶۰۰۰ تا ۸۰۰۰ نشان می‌داد). وصل شدن TCP خودش یک رفت‌وبرگشت است (WireGuard، AmneziaWG)؛
     * وقتی خود گوشی جوابش را می‌دهد (tun2socks: Hysteria2، Xray، زیر ۳ میلی‌ثانیه) زمان جواب HTTP حساب می‌شود.
     */
    fun once(url: String = URL_204, timeoutMs: Int = 5000): Long? = runCatching {
        val u = URL(url)
        val end = Deadline(timeoutMs)
        val ip = Lookup.one(u.host, end.left().toLong()) ?: return@runCatching null
        Socket().use { s ->
            val t0 = System.nanoTime()
            s.connect(InetSocketAddress(ip, port(u)), end.left())
            val connectMs = (System.nanoTime() - t0) / 1_000_000
            val t1 = System.nanoTime()
            s.getOutputStream().apply { write(head(u, keep = false)); flush() }
            if (answered(s, end) != Reply.OK) return@runCatching null
            val replyMs = (System.nanoTime() - t1) / 1_000_000
            (if (connectMs >= 3) connectMs else replyMs).coerceAtLeast(1)
        }
    }.getOrNull()

    /**
     * پینگ وقتی خود گوشی اتصال TCP را جواب می‌دهد (Xray و Hysteria2 با tun2socks): زمان وصل شدن چند میلی‌ثانیه‌ی
     * محلی است (همان «۳ms» غلط) و اولین جواب HTTP چند رفت‌وبرگشت دارد (باز کردن راه تا سرور + وصل شدن سرور به
     * مقصد؛ همان «۴۰۰ms» غلط). پس روی یک اتصال زنده دو درخواست پشت‌سرهم: دومی فقط یک رفت‌وبرگشت است.
     * اتصال مستقیم از پراکسی محلی هسته ([via]) باز می‌شود و نام مقصد همان‌طور به آن داده می‌شود (SOCKS5، نوع ۳): سرور خودش آن را
     * پیدا می‌کند و گوشی هیچ DNSی نمی‌پرسد که مهلت نداشته باشد. null: پراکسی‌ای در کار نیست یا جوابی نیامد.
     * [single]: فقط زنده بودن مهم است، نه عدد پینگ؛ همان جواب اول بس است.
     * جواب اول درست بود ولی آن طرف اتصال را نگه نداشت (keep-alive ندارد): سرور سالم است و زمان همان جواب اول داده می‌شود.
     */
    fun proxied(url: String = URL_204, timeoutMs: Int = 5000, via: LocalSocks? = HyEngine.socks, single: Boolean = false): Long? = runCatching {
        if (via == null) return@runCatching null
        val u = URL(url)
        // one deadline for the whole exchange: a server that trickles one byte at a time never holds it past timeoutMs
        val end = Deadline(timeoutMs)
        Socket().use { s ->
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(via.auth.host, via.port), end.left())
            socksConnect(s, via.auth, u.host, port(u), end)
            val out = s.getOutputStream()
            var ms = 0L
            // درخواست آخر می‌گوید «تمام شد»: آن طرف همان لحظه می‌بندد و راه تا سرور هم با آن، نه وقتی کسی از بی‌کاری خسته شد
            fun ask(last: Boolean): Reply {
                val req = head(u, keep = !last)
                val t0 = System.nanoTime()
                out.write(req); out.flush()
                return answered(s, end).also { ms = ((System.nanoTime() - t0) / 1_000_000).coerceAtLeast(1) }
            }
            if (ask(last = single) != Reply.OK) return@runCatching null
            if (single) return@runCatching ms
            val first = ms
            val again = try { ask(last = true) } catch (e: java.net.SocketException) { Reply.CLOSED }   // reset or broken pipe: closed after the first answer
            when (again) { Reply.OK -> ms; Reply.CLOSED -> first; Reply.BAD -> null }
        }
    }.getOrNull()

    /** جواب یک درخواست: سالم (204 یا 200)، اتصال بسته شد پیش از هر جوابی، یا چیز دیگری (نیمه‌کاره، کد دیگر، تمام شدن مهلت) */
    private enum class Reply { OK, CLOSED, BAD }

    /** سرآیندهای یک جواب HTTP را تا خط خالی می‌خواند */
    private fun answered(s: Socket, end: Deadline): Reply {
        val inp = s.getInputStream()
        val sb = StringBuilder()
        while (!sb.endsWith("\r\n\r\n")) {
            if (sb.length > 8192) return Reply.BAD
            s.soTimeout = end.leftOrNull() ?: return Reply.BAD
            val c = inp.read()
            if (c < 0) return if (sb.isEmpty()) Reply.CLOSED else Reply.BAD
            sb.append(c.toChar())
        }
        val first = sb.lineSequence().firstOrNull().orEmpty()
        return if (first.startsWith("HTTP/") && (" 204" in first || " 200" in first)) Reply.OK else Reply.BAD
    }

    /** SOCKS5 CONNECT (RFC 1928) با نام و رمز (RFC 1929) و خود نام مقصد؛ هر جوابی جز «باشد» خطاست */
    private fun socksConnect(s: Socket, auth: SocksAuth, host: String, port: Int, end: Deadline) {
        val inp = s.getInputStream()
        val out = s.getOutputStream()
        fun take(n: Int): ByteArray {
            val b = ByteArray(n)
            var at = 0
            while (at < n) {
                s.soTimeout = end.left()
                val r = inp.read(b, at, n - at)
                if (r < 0) throw java.io.EOFException("socks")
                at += r
            }
            return b
        }
        fun need(ok: Boolean, what: String) { if (!ok) throw java.io.IOException("socks: $what") }
        val (user, pass, name) = listOf(auth.user, auth.pass, host).map { it.toByteArray(Charsets.US_ASCII).also { b -> need(b.size in 1..255, "length") } }
        out.write(byteArrayOf(5, 1, 2)); out.flush()
        need(take(2).contentEquals(byteArrayOf(5, 2)), "method")
        out.write(byteArrayOf(1, user.size.toByte()) + user + byteArrayOf(pass.size.toByte()) + pass); out.flush()
        need(take(2)[1] == 0.toByte(), "password")
        out.write(byteArrayOf(5, 1, 0, 3, name.size.toByte()) + name + byteArrayOf((port shr 8).toByte(), port.toByte())); out.flush()
        val r = take(4)
        need(r[0] == 5.toByte() && r[1] == 0.toByte(), "refused")
        take(when (r[3].toInt()) { 1 -> 4; 4 -> 16; 3 -> take(1)[0].toInt() and 0xff; else -> throw java.io.IOException("socks: address") } + 2)
    }
}
