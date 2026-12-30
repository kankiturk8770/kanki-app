package cafe.kankipro.vpn

import android.content.Context
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * پینگ واقعی سرتاسری (Real Delay) برای Xray و Hysteria2، فقط وقتی VPN خاموش است (۱.۵۶).
 *
 * باز شدن پورت یا جواب اول QUIC فقط می‌گوید رله‌ی ایران یا لبه‌ی CDN زنده است، حتی وقتی سرور خارج خاموش، TLS/REALITY بسته یا کاربر
 * نامعتبر است. این‌جا خود هسته‌ی برنامه (libxray.so) یک بار برای یک دسته کانفیگ اجرا می‌شود؛ هر کانفیگ یک پراکسی محلی جدا دارد و از
 * داخل آن صفحه‌ی generate_204 واقعاً خوانده می‌شود: TLS، رمز کاربر و اینترنت آن طرف همه سنجیده شده‌اند.
 *
 *   رمزها      کانفیگ فقط از stdin به هسته می‌رسد؛ پراکسی‌ها روی یک آدرس تصادفی 127.x.y.z با نام و رمز تصادفی همین سنجش‌اند
 *   کانفیگ خراب  Xray با یک خروجی نادرست اصلاً شروع نمی‌شود: دسته نصف می‌شود تا فقط همان یکی کنار برود
 *   لغو         با وصل یا قطع تازه ([cancelAll]) هسته‌ی سنجش همان لحظه می‌رود و نتیجه‌ی نیمه‌کاره‌ای گزارش نمی‌شود
 */
internal object XrayProbe {
    /** پروتکل‌هایی که این‌جا سنجیده می‌شوند */
    val PROTOS = setOf("xray", "hysteria2")

    /** یک کانفیگ: کلید نتیجه («سرور/پروتکل») و لینک آن */
    class Target(val key: String, val link: String)

    /** کانفیگ آماده: پورت محلی خودش و خروجی ساخته‌شده؛ [n] شماره‌اش در همان دور سنجش است (برچسب‌های «in-n» و «out-n») */
    class Item(val key: String, val n: Int, val port: Int, val out: JSONObject)

    /** مهلت یک کانفیگ برای هر دو آدرس (باز کردن راه تا سرور هم جزو همین است) */
    private const val PING_MS = 9_000L
    private const val PAGES = 2
    /** مهلت باز شدن پراکسی‌های محلی */
    private const val START_MS = 3_000L
    private const val OPEN_GAP_MS = 50L
    private const val CONNECT_MS = 300
    private const val LOOKUP_MS = 3_000L
    /** پرسش هم‌زمان نام؛ کمتر از رشته‌های [Lookup]، تا سنجش جای پرسش خود اتصال را نگیرد */
    private const val LOOKUPS = 8
    /** صبر برای رسیدن همه‌ی نام‌ها پیش از شروع سنجش آن‌ها که رسیده‌اند */
    private const val GATHER_MS = 800L

    private val alive: MutableSet<Process> = ConcurrentHashMap.newKeySet()

    /** VPN بالاست: سنجش از داخل تونل می‌رفت و عددش مال سرور وصل می‌شد، پس هرگز اجرا نمی‌شود */
    fun vpnOn(): Boolean = VpnEngine.isUp() || KankiHyService.tunUp()

    /** همه‌ی سنجش‌های در جریان همین حالا تمام (وصل یا قطع تازه)؛ بی‌انتظار. هسته‌ی اتصال تا رفتن کامل این‌ها صبر می‌کند ([Cores.awaitGone]) */
    fun cancelAll() = alive.forEach { Cores.stop(it) }

    /**
     * [targets] را می‌سنجد و هر نتیجه را همان لحظه می‌دهد: میلی‌ثانیه، یا null برای کانفیگی که واقعاً جواب نداد (یا اصلاً کانفیگ درستی
     * نیست). کانفیگی که سنجشش تمام نشد (لغو، یا هسته‌ای که شروع نشد) هیچ نتیجه‌ای ندارد. [stop]: تلاش تازه‌ای آمده؛ [parallel] و
     * [gapMs]: چند تا با هم و با چه فاصله‌ای.
     */
    suspend fun run(
        ctx: Context, targets: List<Target>, stop: () -> Boolean, parallel: Int = PING_BATCH, gapMs: Long = PING_GAP_MS,
        lookup: (String) -> InetAddress? = { h -> Lookup.all(h, LOOKUP_MS)?.let { Lookup.best(it) } },
        onResult: suspend (key: String, ms: Long?) -> Unit,
    ) {
        val run = Run(ctx.applicationContext, SocksAuth.random(), { stop() || vpnOn() }, Semaphore(parallel), gapMs, onResult)
        if (targets.isEmpty() || run.halt()) return
        withContext(Dispatchers.IO) { run.all(targets, lookup) }
    }

    /**
     * تنظیم هسته برای یک دسته: یک ورودی SOCKS برای هر کانفیگ که فقط به خروجی خودش می‌رود؛ هیچ مقصدی در گزارش نوشته نمی‌شود.
     * «policy» ندارد: هسته‌ی این برنامه آن را نمی‌پذیرد و لازم هم نیست. راه بعد از بسته شدن درخواست خودش تا یک ثانیه می‌رود، و مهلت
     * بی‌کاری کوتاه‌تر فقط جواب سروری را می‌برد که چند ثانیه طول می‌کشد.
     */
    fun config(items: List<Item>, auth: SocksAuth): String {
        val ins = JSONArray()
        val outs = JSONArray()
        val rules = JSONArray()
        for (item in items) {
            ins.put(
                JSONObject().put("tag", "in-${item.n}").put("listen", auth.host).put("port", item.port).put("protocol", "socks")
                    // فقط یک درخواست HTTP از آن رد می‌شود: UDP بسته می‌ماند
                    .put("settings", auth.xraySettings().put("udp", false)).put("sniffing", JSONObject().put("enabled", false)),
            )
            outs.put(item.out)
            rules.put(JSONObject().put("type", "field").put("inboundTag", JSONArray().put("in-${item.n}")).put("outboundTag", "out-${item.n}"))
        }
        return JSONObject()
            .put("log", JSONObject().put("access", "none").put("loglevel", "error"))
            .put("inbounds", ins).put("outbounds", outs)
            .put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rules))
            .toString()
    }

    private enum class Start { UP, REFUSED, SILENT, HALTED }

    private class Run(
        val ctx: Context, val auth: SocksAuth, val halt: () -> Boolean, val gate: Semaphore, val gapMs: Long, val onResult: suspend (String, Long?) -> Unit,
    ) {
        /** نتیجه فقط تا وقتی سنجش هنوز خواسته است */
        private suspend fun report(key: String, ms: Long?) {
            currentCoroutineContext().ensureActive()
            if (!halt()) onResult(key, ms)
        }

        /**
         * نام همه‌ی سرورها با هم پرسیده می‌شود (هسته‌ی Go روی اندروید DNS ندارد). آن‌ها که تا [GATHER_MS] پیدا شدند همان لحظه سنجیده
         * می‌شوند و دیرآمده‌ها در دور بعد: یک نام کند همه‌ی سرورهای سالم را تا آخر مهلت اتصال خودکار بی‌جواب نگه نمی‌دارد.
         */
        suspend fun all(targets: List<Target>, lookup: (String) -> InetAddress?) = coroutineScope {
            // یک نام، یا دو تا (XHTTP با راه برگشت جدا)؛ لینک خراب هیچ
            val hosts = targets.associateWith { t -> runCatching { XrayCfg.hosts(t.link) }.getOrDefault(emptyList()) }
            val permits = Semaphore(LOOKUPS)
            val asks = hosts.values.flatten().distinct().associateWith { h ->
                async { permits.withPermit { if (halt()) null else runInterruptible { lookup(h) } } }
            }
            fun of(t: Target) = hosts.getValue(t).map { asks.getValue(it) }
            var left = targets
            while (left.isNotEmpty() && !halt()) {
                val waits = left.flatMap { of(it) }.distinct()
                if (withTimeoutOrNull(GATHER_MS) { waits.awaitAll() } == null && waits.none { it.isCompleted }) select { waits.forEach { w -> w.onAwait { } } }
                val (ready, late) = left.partition { t -> of(t).all { it.isCompleted } }
                batch(prepare(ready) { of(it).awaitAll() })
                left = late
            }
            asks.values.forEach { it.cancel() }
        }

        /** خروجی و پورت هر کانفیگ؛ آن که آدرس یا لینک درستی ندارد همین‌جا کنار می‌رود */
        private suspend fun prepare(targets: List<Target>, addresses: suspend (Target) -> List<InetAddress?>): List<Item> {
            val outs = targets.mapNotNull { t ->
                val ips = addresses(t).map { it?.hostAddress }
                val out = if (ips.isEmpty() || null in ips) null else runCatching { XrayCfg.outbound(t.link, ips[0], ips.getOrNull(1)) }.getOrNull()
                if (out == null) report(t.key, null)
                out?.let { t.key to it }
            }
            val ports = generateSequence { auth.freePort() }.distinct().take(outs.size).toList()
            return outs.mapIndexed { i, (key, out) -> Item(key, i, ports[i], out.put("tag", "out-$i")) }
        }

        /** یک هسته برای همه؛ اگر هسته آن‌ها را نپذیرفت، دو نیمه‌ی جدا تا فقط کانفیگ خراب بی‌جواب بماند */
        private suspend fun batch(items: List<Item>) {
            if (items.isEmpty() || halt()) return
            when (session(items)) {
                Start.REFUSED ->
                    if (items.size == 1) {
                        android.util.Log.w("KankiPing", "the core refused a config")
                        report(items.single().key, null)
                    } else items.chunked((items.size + 1) / 2).forEach { batch(it) }
                Start.SILENT -> android.util.Log.w("KankiPing", "the probe core did not start")
                Start.UP, Start.HALTED -> Unit
            }
        }

        private suspend fun session(items: List<Item>): Start {
            // no suspension between the start of the process and «alive»: a cancel can never lose it
            val p = try {
                core(ctx)
            } catch (e: IOException) {
                android.util.Log.w("KankiPing", "probe core: ${e.forLog()}")
                return Start.HALTED
            } catch (e: IllegalStateException) {
                android.util.Log.w("KankiPing", "probe core: ${e.forLog()}")
                return Start.HALTED
            }
            alive.add(p)
            return try {
                coroutineScope {
                    // لغو کوروتین یک خواندن گیرکرده را رها نمی‌کند؛ رفتن هسته می‌کند
                    val guard = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { Cores.stop(p) } }
                    // پس از ثبت در alive دوباره پرسیده می‌شود: لغوی که درست پیش از آن آمد این پروسه را ندیده است
                    val up = if (halt()) Start.HALTED else { drain(p); feed(p, config(items, auth)); awaitOpen(p, items) }
                    if (up == Start.UP) coroutineScope {
                        items.forEachIndexed { i, item -> launch { delay(i * gapMs); gate.withPermit { measure(p, item) } } }
                    }
                    guard.cancel()
                    up
                }
            } finally {
                Cores.stop(p)
                alive.remove(p)
            }
        }

        private suspend fun measure(p: Process, item: Item) {
            if (halt() || !p.isAlive) return
            val via = LocalSocks(auth, item.port)
            val ms = RealPing.first(PING_MS, PAGES, stop = { halt() || !p.isAlive }) { url, left -> RealPing.proxied(url, left, via) }
            // هسته وسط کار رفت: این بی‌جوابی مال سرور نیست
            if (ms == null && !p.isAlive) return
            report(item.key, ms)
        }

        /** همه‌ی ورودی‌ها باز شدند (هسته آن‌ها را به ترتیب معلومی باز نمی‌کند)، یا هسته پیش از آن رفت (کانفیگ را نپذیرفت) */
        private suspend fun awaitOpen(p: Process, items: List<Item>): Start {
            val end = System.nanoTime() + START_MS * 1_000_000L
            for (item in items) while (!open(item.port)) {
                if (halt()) return Start.HALTED
                if (!p.isAlive) return Start.REFUSED
                if (System.nanoTime() >= end) return Start.SILENT
                delay(OPEN_GAP_MS)
            }
            return if (p.isAlive) Start.UP else Start.REFUSED
        }

        private fun open(port: Int): Boolean = try {
            Socket().use { it.connect(InetSocketAddress(auth.host, port), CONNECT_MS) }
            true
        } catch (e: IOException) {
            false   // not listening yet
        }
    }

    private fun core(ctx: Context): Process {
        val bin = File(ctx.applicationInfo.nativeLibraryDir.orEmpty(), "libxray.so")
        if (!bin.exists()) throw IOException("the core is missing in this build")
        Cores.sweepOrphans()
        // the core before may still hold the subscription's one device slot
        Cores.awaitGone()
        return Cores.command(ctx, listOf(bin.path, "run", "-c", "stdin:")).start()
    }

    /** کانفیگ (با رمز کاربر) فقط از این راه به هسته می‌رسد و هیچ‌وقت روی گوشی نوشته نمی‌شود */
    private fun feed(p: Process, json: String) {
        try {
            p.outputStream.use { it.write(json.toByteArray()) }
        } catch (e: IOException) {
            // the core left before it read everything: awaitOpen sees the same and answers for it
            android.util.Log.w("KankiPing", "probe core stdin: ${e.javaClass.simpleName}")
        }
    }

    /** گزارش هسته خوانده و دور ریخته می‌شود، تا پر شدن لوله هسته را نگه ندارد */
    private fun drain(p: Process) {
        Thread({
            val buf = ByteArray(4096)
            // the stream of a core that was told to go breaks off with it; anything else is worth a line
            runCatching { p.inputStream.use { while (it.read(buf) >= 0) Unit } }
                .onFailure { if (p.isAlive) android.util.Log.w("KankiPing", "probe core output: ${it.javaClass.simpleName}") }
        }, "kanki-probe-log").apply { isDaemon = true }.start()
    }
}
