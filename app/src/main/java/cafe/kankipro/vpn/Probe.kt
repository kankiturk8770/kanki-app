package cafe.kankipro.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/*
 * پینگ واقعی هر کانفیگ، بیرون از VPN.
 *
 * قبلاً فقط آدرس سرور پینگ (ICMP) می‌شد: برای کانفیگ‌های تانل آن آدرس سرور ایران است و همیشه جواب
 * می‌دهد، حتی وقتی کانفیگ از سرور پاک شده یا سرور خارج خاموش است (پینگ «الکی»). حالا با خود کانفیگ:
 *   AmneziaWG / WireGuard  اولین بسته‌ی دست‌دادن با کلید همین کانفیگ (WgHello)
 *   Hysteria2               بسته‌ی اول QUIC (با رمز obfs همین کانفیگ) که سرور باید جواب بدهد (QuicPing)
 *   Xray (TCP)              اتصال TCP به پورت همان اینباند
 * WireGuard و AmneziaWG فقط وقتی جواب می‌دهند که سرور این کاربر را بشناسد؛ جواب Hysteria2 و Xray یعنی خود سرور و پورتش زنده است.
 *
 * وقتی VPN وصل است، این بسته‌ها از داخل تونل رد نمی‌شوند (پینگ بقیه‌ی سرورها بالا نشان داده نمی‌شود):
 * سوکت‌ها به شبکه‌ی واقعی گوشی (وای‌فای / دیتا) بسته می‌شوند. برنامه صاحب VPN است و اندروید این اجازه
 * را فقط به صاحب VPN می‌دهد؛ اگر نشد، همان مسیر عادی (جواب درست، فقط پینگ کمی بیشتر).
 */
object Probe {
    /** یک بار انتظار برای جواب؛ سرور سالم در کمتر از این جواب می‌دهد (دو تلاش: حداکثر ۲٫۵ ثانیه برای هر سرور) */
    private const val WAIT_MS = 1250
    private const val TRIES = 2

    /** شبکه‌ی واقعی گوشی وقتی یک VPN بالاست؛ null یعنی VPN نیست و مسیر عادی همان شبکه‌ی واقعی است */
    fun underlying(ctx: Context): Network? = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        if (cm.allNetworks.none { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }) return null
        UnderlyingNet.current(ctx)
    }.getOrNull()

    /** آدرس سرور، با DNS همان شبکه‌ی واقعی (نه DNS داخل VPN)؛ IPv4 اول */
    private fun resolve(net: Network?, host: String): InetAddress? = runCatching {
        val list = (if (net != null) runCatching { net.getAllByName(host) }.getOrNull() else null) ?: InetAddress.getAllByName(host)
        list.firstOrNull { it is Inet4Address } ?: list.first()
    }.getOrNull()

    /**
     * ۱.۴۵.۱: سوکت سنجش فقط وقتی به کار می‌رود که واقعاً بیرون از تونل باشد: protect شده، یا به شبکه‌ی واقعی گوشی
     * بسته شده. وقتی VPN بالاست و هیچ‌کدام نشد، سنجش انجام نمی‌شود (قبلاً بسته از داخل تونل می‌رفت و ۴ تا ۵ ثانیه‌ی
     * غلط نشان داده می‌شد) و آخرین پینگ درست همان کانفیگ می‌ماند.
     */
    private fun outside(protected: Boolean, net: Network?, bind: (Network) -> Unit) {
        val bound = net != null && try {
            bind(net); true
        } catch (e: java.io.IOException) {
            if (!protected) throw java.io.IOException("probe socket could not leave the tunnel", e)
            false
        } catch (e: SecurityException) {
            if (!protected) throw java.io.IOException("probe socket could not leave the tunnel", e)
            false
        }
        if (!protected && !bound && (net != null || KankiHyService.tunUp())) throw java.io.IOException("probe socket would go through the tunnel")
    }

    /** سوکت سنجش: بیرون از VPN خود برنامه (protect) و بسته به شبکه‌ی واقعی گوشی */
    private fun udp(net: Network?): DatagramSocket {
        val s = DatagramSocket()
        try {
            outside(KankiHyService.protectSocket(s), net) { it.bindSocket(s) }
        } catch (e: java.io.IOException) {
            s.close()
            throw e
        }
        return s
    }

    /**
     * چند بار: بسته‌ها را می‌فرستد و تا WAIT_MS منتظر جوابی می‌ماند که ok آن را قبول کند.
     * زمان رفت و برگشت (میلی‌ثانیه) یا null. [stop]: پیش از هر بار پرسیده می‌شود.
     */
    private fun exchange(s: DatagramSocket, to: InetSocketAddress, stop: () -> Boolean = { false }, make: () -> List<ByteArray>, ok: (ByteArray) -> Boolean): Long? {
        val buf = ByteArray(2048)
        repeat(TRIES) {
            if (stop()) return null
            val pkts = make()
            val t0 = System.nanoTime()
            for (p in pkts) s.send(DatagramPacket(p, p.size, to))
            val end = t0 + WAIT_MS * 1_000_000L
            while (true) {
                val left = ((end - System.nanoTime()) / 1_000_000L).toInt()
                if (left <= 0) break
                s.soTimeout = left
                val dp = DatagramPacket(buf, buf.size)
                try { s.receive(dp) } catch (e: SocketTimeoutException) { break }
                val rtt = (System.nanoTime() - t0) / 1_000_000L
                if (ok(buf.copyOf(dp.length))) return rtt.coerceAtLeast(1)
            }
        }
        return null
    }

    /**
     * AmneziaWG / WireGuard: دست‌دادن واقعی با کلید همین کانفیگ. [stop] true شد (وصل شدن تازه‌ای شروع شد): دیگر هیچ دست‌دادنی
     * نمی‌رود، چون دست‌دادن دیگری با همین کلید سرور را از خود اتصال به سوکت سنجش می‌برد.
     */
    fun wg(net: Network?, cfg: String, stop: () -> Boolean = { false }): Long? {
        val w = WgHello.of(cfg) ?: return null
        val ip = resolve(net, w.host) ?: return null
        return runCatching {
            udp(net).use { s ->
                var sent: WgHello.Sent? = null
                exchange(s, InetSocketAddress(ip, w.port), stop, { w.hello().also { sent = it }.let { it.junk + it.packet } }) { p ->
                    sent?.let { w.answers(p, it) } == true
                }
            }
        }.getOrNull()
    }

    /**
     * سری بسته‌های UDP: هر بسته فقط یک بار فرستاده می‌شود و اگر تا waitMs جواب نیامد گم‌شده حساب می‌شود (پکت‌لاس واقعی).
     * make: یک بسته‌ی تازه و تابعی که جواب همان بسته را می‌شناسد (جواب دیر بسته‌ی قبلی قاطی نمی‌شود). null: [stop] وسطش true شد.
     */
    private fun series(
        s: DatagramSocket, to: InetSocketAddress, count: Int, gapMs: Long, stop: () -> Boolean, waitMs: Int = 1000,
        make: () -> Pair<ByteArray, (ByteArray) -> Boolean>,
    ): List<Long?>? {
        val out = ArrayList<Long?>(count)
        val buf = ByteArray(2048)
        repeat(count) { i ->
            if (stop()) return null
            val (pkt, ok) = make()
            val t0 = System.nanoTime()
            s.send(DatagramPacket(pkt, pkt.size, to))
            var got: Long? = null
            val end = t0 + waitMs * 1_000_000L
            while (got == null) {
                val left = ((end - System.nanoTime()) / 1_000_000L).toInt()
                if (left <= 0) break
                s.soTimeout = left
                val dp = DatagramPacket(buf, buf.size)
                try { s.receive(dp) } catch (e: SocketTimeoutException) { break }
                // زمان رسیدن همان لحظه‌ی دریافت است، نه بعد از بررسی جواب: باز کردن جواب دست‌دادن WireGuard (دو X25519) روی گوشی
                // صدها میلی‌ثانیه طول می‌کشید و پینگ و لرزش WireGuard/AmneziaWG را غلط نشان می‌داد (۱.۴۲.۱)
                val at = System.nanoTime()
                if (ok(buf.copyOf(dp.length))) got = ((at - t0) / 1_000_000L).coerceAtLeast(1)
            }
            out.add(got)
            if (i < count - 1) Thread.sleep(gapMs)
        }
        return out
    }

    /**
     * سری دست‌دادن AmneziaWG / WireGuard برای انتخاب سرور گیمینگ: count بسته‌ی دست‌دادن با کلید همین کانفیگ،
     * هر کدام یک بار، با gapMs فاصله (سرور بیش از ۵۰ دست‌دادن در ثانیه از یک کاربر را نمی‌خواند؛ فاصله بیشتر است).
     * هر عنصر رفت‌وبرگشت یا null برای بسته‌ی بی‌جواب. [stop] مثل [wg]؛ سری نیمه‌کاره نتیجه ندارد (null).
     */
    fun wgSeries(net: Network?, cfg: String, count: Int, gapMs: Long, stop: () -> Boolean = { false }): List<Long?>? {
        val w = WgHello.of(cfg) ?: return null
        val ip = resolve(net, w.host) ?: return null
        val to = InetSocketAddress(ip, w.port)
        return runCatching {
            udp(net).use { s ->
                series(s, to, count, gapMs, stop) {
                    val h = w.hello()
                    // بسته‌های زباله‌ی Amnezia جدا و پیش از دست‌دادن می‌روند (سرور جوابشان را نمی‌دهد)
                    for (j in h.junk) runCatching { s.send(DatagramPacket(j, j.size, to)) }
                    h.packet to { p: ByteArray -> w.answers(p, h) }
                }
            }
        }.getOrNull()
    }

    /** Xray روی TCP: زمان اتصال به پورت خود اینباند (کمترین از دو بار) */
    fun tcp(net: Network?, host: String, port: Int): Long? {
        val ip = resolve(net, host) ?: return null
        return (1..TRIES).mapNotNull {
            runCatching {
                Socket().use { s ->
                    outside(KankiHyService.protectSocket(s), net) { it.bindSocket(s) }
                    val t0 = System.nanoTime()
                    s.connect(InetSocketAddress(ip, port), WAIT_MS)
                    ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1)
                }
            }.getOrNull()
        }.minOrNull()
    }

    /** Hysteria2: رفت‌وبرگشت یک بسته‌ی QUIC تا خود پورت سرور (کمترین از دو بار) */
    fun hysteria(net: Network?, cfg: String): Long? {
        val link = cfg.lines().firstOrNull { it.trim().startsWith("URI", ignoreCase = true) && it.contains("=") }?.substringAfter("=")?.trim() ?: cfg.trim()
        val u = runCatching { HyUri.parse(link) }.getOrNull() ?: return null
        val ip = resolve(net, u.host) ?: return null
        return runCatching {
            udp(net).use { s ->
                var sent: QuicPing? = null
                exchange(s, InetSocketAddress(ip, u.port), make = { QuicPing(u.obfs).also { sent = it }.packets }) { p -> sent?.answers(p) == true }
            }
        }.getOrNull()
    }
}
