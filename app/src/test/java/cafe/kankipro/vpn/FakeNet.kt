package cafe.kankipro.vpn

import android.content.Context
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** what the page behind a proxy does with a connection */
internal enum class Page { ANSWERS, CLOSES_AFTER_ONE, SILENT }

/** a SOCKS5 proxy with [auth] on [port] (0: any): the page it leads to answers 204 after [delayMs], or does not */
internal class FakeSocks(val auth: SocksAuth, port: Int = 0, private val page: Page = Page.ANSWERS, private val delayMs: Long = 0) : java.io.Closeable {
    private val srv = ServerSocket(port, 50, InetAddress.getByName(auth.host))
    val socks = LocalSocks(auth, srv.localPort)
    /** the names asked for, one for each connection that signed in */
    val names = CopyOnWriteArrayList<String>()
    /** «Connection» of every request that came, in their order */
    val connection = CopyOnWriteArrayList<String>()
    private val open = CopyOnWriteArrayList<Socket>()

    init {
        thread(isDaemon = true) {
            while (!srv.isClosed) {
                val s = try { srv.accept() } catch (e: IOException) { break }
                open.add(s)
                // an accept() that was already waiting still hands over one connection after close(): a proxy that is gone answers nobody
                if (srv.isClosed) { s.close(); break }
                thread(isDaemon = true) { s.use { runCatching { serve(it) }.onFailure { e -> if (e !is IOException) throw e } } }
            }
        }
    }

    private fun serve(s: Socket) {
        val i = DataInputStream(s.getInputStream())
        val o = s.getOutputStream()
        fun str() = String(ByteArray(i.readUnsignedByte()).also { i.readFully(it) })
        i.readFully(ByteArray(3)); o.write(byteArrayOf(5, 2))
        i.readUnsignedByte()
        if (str() != auth.user || str() != auth.pass) { o.write(byteArrayOf(1, 1)); return }
        o.write(byteArrayOf(1, 0))
        i.readFully(ByteArray(4)); names.add(str()); i.readUnsignedShort()
        o.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        val lines = i.bufferedReader()
        while (true) {
            var line = lines.readLine() ?: return
            while (line.isNotEmpty()) {
                if (line.startsWith("Connection: ")) connection.add(line.substringAfter(": "))
                line = lines.readLine() ?: return
            }
            if (page == Page.SILENT) { lines.readLine(); return }
            Thread.sleep(delayMs)
            o.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n".toByteArray()); o.flush()
            if (page == Page.CLOSES_AFTER_ONE) return
        }
    }

    override fun close() { srv.close(); open.forEach { it.close() } }
}

/**
 * the app's native folder with a core of our own: a real process that reads its config from stdin, refuses (as Xray does) a config with
 * [REFUSED] in it, and otherwise lives until it is told to go. The proxies it promises are [FakeSocks], one for each inbound, and close
 * with the process as its own sockets would; [page] says what the server at an address does.
 */
internal class FakeCore(ctx: Context, private val page: (address: String) -> Page) : java.io.Closeable {
    private val dir = File.createTempFile("kanki-core", "").apply { delete(); mkdirs() }
    private val info = ctx.applicationInfo
    private val before = info.nativeLibraryDir
    private val proxies = CopyOnWriteArrayList<Pair<Long, FakeSocks>>()
    /** the config of every core that started and stayed, and every core's own command line and pid */
    val configs = CopyOnWriteArrayList<JSONObject>()
    val starts: List<String> get() = File(dir, "starts").takeIf { it.exists() }?.readLines().orEmpty()
    val pids: List<Long> get() = starts.map { it.substringBefore(" ").toLong() }
    val asked: Int get() = proxies.sumOf { it.second.names.size }

    init {
        File(dir, "libxray.so").apply {
            writeText(
                "#!/bin/sh\necho \"\$\$ \$*\" >> '$dir/starts'\ncfg=\$(cat)\ncase \"\$cfg\" in *$REFUSED*) exit 23;; esac\n" +
                    "printf '%s' \"\$cfg\" > '$dir/new' && mv '$dir/new' \"$dir/\$\$.json\"\nexec sleep 120\n",
            )
            setExecutable(true)
        }
        info.nativeLibraryDir = dir.path
        thread(isDaemon = true) {
            while (dir.exists()) {
                dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().forEach { f -> serve(f.nameWithoutExtension.toLong(), JSONObject(f.readText())); f.delete() }
                proxies.forEach { (pid, p) -> if (!alive(pid)) p.close() }
                Thread.sleep(5)
            }
        }
    }

    private fun serve(pid: Long, c: JSONObject) {
        configs.add(c)
        val outs = c.getJSONArray("outbounds").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.associateBy { it.getString("tag") }
        val rules = c.getJSONObject("routing").getJSONArray("rules")
        val to = (0 until rules.length()).map { rules.getJSONObject(it) }.associate { it.getJSONArray("inboundTag").getString(0) to it.getString("outboundTag") }
        val ins = c.getJSONArray("inbounds")
        for (i in 0 until ins.length()) {
            val b = ins.getJSONObject(i)
            val account = b.getJSONObject("settings").getJSONArray("accounts").getJSONObject(0)
            val out = outs.getValue(to.getValue(b.getString("tag"))).toString()
            val ip = Regex("203\\.0\\.113\\.\\d+").find(out)?.value.orEmpty()
            proxies.add(pid to FakeSocks(SocksAuth(account.getString("user"), account.getString("pass"), b.getString("listen")), b.getInt("port"), page(ip), 20))
        }
    }

    override fun close() {
        info.nativeLibraryDir = before
        proxies.forEach { it.second.close() }
        dir.deleteRecursively()
    }

    companion object {
        /** the password of a config the core does not accept */
        const val REFUSED = "refuse-me"
        fun alive(pid: Long): Boolean = File("/proc/$pid").exists()
    }
}
