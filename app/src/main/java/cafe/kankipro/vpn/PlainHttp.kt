package cafe.kankipro.vpn

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * HTTP/1.1 روی سوکت خام (ثبت DNS کانکی). ۱.۴۵.۲: https هم: TLS با SNI و بررسی نام گواهی روی همان سوکت خام،
 * تا protect (بیرون از VPN) پیش از اتصال اجرا شود.
 */
object PlainHttp {
    /** the whole answer body, however it is framed (Content-Length, chunked, or until close) */
    const val MAX_BODY = 256 shl 10
    const val MAX_HEADERS = 64
    private const val MAX_LINE = 8192

    /** prepare: پیش از اتصال روی سوکت اجرا می‌شود (مثلاً protect تا از VPN بیرون برود) */
    fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, prepare: ((Socket) -> Unit)? = null, timeoutMs: Int = 15000): Pair<Int, ByteArray> {
        val u = URL(url)
        val tls = u.protocol == "https"
        if (!tls && u.protocol != "http") throw IOException("only http and https")
        val port = if (u.port > 0) u.port else if (tls) 443 else 80
        val path = (u.path.ifEmpty { "/" }) + (u.query?.let { "?$it" } ?: "")
        val head = requestHead(method, path, u.host + (if (u.port > 0 && u.port != (if (tls) 443 else 80)) ":${u.port}" else ""), headers, body?.size)
        Socket().use { raw ->
            prepare?.invoke(raw)
            raw.connect(InetSocketAddress(u.host, port), timeoutMs)
            raw.soTimeout = maxOf(timeoutMs, 25000)
            val s: Socket = if (tls) secure(raw, u.host, port) else raw
            val out = s.getOutputStream()
            out.write(head)
            if (body != null) out.write(body)
            out.flush()
            return readResponse(s.getInputStream().buffered())
        }
    }

    /** the request line and headers; a line break or control character in any part (header injection) is refused */
    internal fun requestHead(method: String, path: String, host: String, headers: Map<String, String>, bodySize: Int?): ByteArray {
        fun clean(v: String, what: String): String {
            if (v.any { it == '\r' || it == '\n' || (it.isISOControl() && it != '\t') }) throw IOException("bad $what")
            return v
        }
        if (method.isEmpty() || !method.all { it in 'A'..'Z' }) throw IOException("bad method")
        if (path.any { it == ' ' }) throw IOException("bad path")
        val head = StringBuilder()
        head.append(method).append(' ').append(clean(path, "path")).append(" HTTP/1.1\r\n")
        head.append("Host: ").append(clean(host, "host")).append("\r\n")
        headers.forEach { (k, v) ->
            if (k.isEmpty() || k.any { it == ':' || it.isWhitespace() }) throw IOException("bad header name")
            head.append(clean(k, "header")).append(": ").append(clean(v, "header")).append("\r\n")
        }
        if (bodySize != null) head.append("Content-Length: ").append(bodySize).append("\r\n")
        head.append("Connection: close\r\n\r\n")
        return head.toString().toByteArray(Charsets.UTF_8)
    }

    /** status and body; every framing shares one [MAX_BODY] budget, and the headers are at most [MAX_HEADERS] lines */
    internal fun readResponse(inp: InputStream): Pair<Int, ByteArray> {
        val status = line(inp).split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("bad HTTP answer")
        var length = -1L
        var chunked = false
        var count = 0
        while (true) {
            val l = line(inp)
            if (l.isEmpty()) break
            if (++count > MAX_HEADERS) throw IOException("too many headers")
            val k = l.substringBefore(':').trim().lowercase()
            val v = l.substringAfter(':', "").trim()
            if (k == "content-length") length = v.toLongOrNull()?.takeIf { it >= 0 } ?: throw IOException("bad length")
            if (k == "transfer-encoding" && v.lowercase().contains("chunked")) chunked = true
        }
        val data = when {
            chunked -> ByteArrayOutputStream().also { o ->
                while (true) {
                    val t = line(inp).substringBefore(';').trim()
                    // hex digits only: «-1» or «+5» never pass for a size
                    if (t.isEmpty() || t.length > 8 || !t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) throw IOException("bad chunk")
                    val n = t.toInt(16)
                    if (n == 0) break
                    if (o.size() + n > MAX_BODY) throw IOException("too large")
                    o.write(exact(inp, n))
                    line(inp)
                }
            }.toByteArray()
            length >= 0 -> {
                if (length > MAX_BODY) throw IOException("too large")
                exact(inp, length.toInt())
            }
            else -> untilClose(inp)
        }
        return status to data
    }

    /** TLS over the connected socket: SNI = the host, the certificate checked by the system's trust and hostname rules */
    private fun secure(raw: Socket, host: String, port: Int): Socket {
        val f = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
        val t = f.createSocket(raw, host, port, true) as javax.net.ssl.SSLSocket
        t.useClientMode = true
        t.startHandshake()
        if (!javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(host, t.session)) {
            t.close()
            throw IOException("certificate does not match $host")
        }
        return t
    }

    private fun line(i: InputStream): String {
        val b = ByteArrayOutputStream()
        while (true) {
            val c = i.read()
            if (c < 0) { if (b.size() == 0) throw IOException("connection closed"); break }
            if (c == '\n'.code) break
            if (c != '\r'.code) b.write(c)
            if (b.size() > MAX_LINE) throw IOException("header too long")
        }
        return String(b.toByteArray(), Charsets.ISO_8859_1)
    }

    private fun exact(i: InputStream, n: Int): ByteArray {
        if (n < 0 || n > MAX_BODY) throw IOException("too large")
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = i.read(buf, off, n - off)
            if (r < 0) throw IOException("connection closed")
            off += r
        }
        return buf
    }

    private fun untilClose(i: InputStream): ByteArray {
        val o = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val r = i.read(buf)
            if (r < 0) break
            if (o.size() + r > MAX_BODY) throw IOException("too large")
            o.write(buf, 0, r)
        }
        return o.toByteArray()
    }
}
