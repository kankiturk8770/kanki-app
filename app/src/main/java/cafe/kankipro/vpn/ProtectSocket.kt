package cafe.kankipro.vpn

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** یک پرسش در [ProtectSocket]: چه کسی پرسید و کدام سوکت‌هایش را فرستاد */
internal interface ProtectAsk {
    val uid: Int
    /** سوکت‌هایی که با پرسش آمدند؛ حالا در این پروسه هم بازند و هر کدام باید بسته شود */
    fun sockets(): List<SentSocket>
    fun answer(byte: Int)
}

/** نسخه‌ی این پروسه از سوکتی که هسته فرستاده */
internal interface SentSocket : Closeable {
    /** [use] را با شماره‌ی سوکت صدا می‌زند */
    fun protect(use: (Int) -> Boolean): Boolean
}

/**
 * سوکت یونیکس محلی که هسته‌ی Xray هر سوکت خودش را، پیش از وصل شدن، از آن می‌فرستد (SCM_RIGHTS، xray-trim/protect.go) تا با
 * VpnService.protect بیرون از کارت VPN بماند و دور خودش نچرخد: جز خود سرور، سروری هم که فهرست ECH از آن پرسیده می‌شود. مسیرهای کارت
 * ([vpnRoutes]) جدا از این سر جای خودشان‌اند. فقط همین برنامه می‌تواند بپرسد: فایل 0600 در پوشه‌ی خودش، و uid پرسنده از خود کرنل.
 */
internal class ProtectSocket private constructor(
    private val file: File, private val bound: LocalSocket, private val server: LocalServerSocket, private val protect: (Int) -> Boolean,
) : Closeable {
    companion object {
        /** نامش در filesDir ([coreFiles] جامانده‌اش را پاک می‌کند) */
        const val NAME = "protect.sock"
        /** متغیری که مسیر این سوکت را به هسته می‌دهد؛ بی آن هسته هیچ نمی‌پرسد */
        const val ENV = "KANKI_PROTECT"
        const val PROTECTED = 1
        const val REFUSED = 0
        /** پرسشی که نیمه‌کاره بماند پرسش‌های بعدی را بیشتر از این نگه نمی‌دارد */
        private const val ASK_MS = 2_000
        /** گوشی یک لحظه پرسش تازه‌ای نپذیرفت (مثلاً فایل باز زیاد)؛ [close] همین صبر را هم تمام می‌کند */
        private const val PAUSE_MS = 200L

        /** سوکت باز و گوش‌به‌زنگ، تا [close] */
        @Throws(IOException::class)
        fun open(dir: File, protect: (Int) -> Boolean): ProtectSocket {
            val file = File(dir, NAME)
            if (file.exists() && !file.delete()) throw IOException("the socket of an earlier run stays")
            val bound = LocalSocket()
            try {
                bound.bind(LocalSocketAddress(file.path, LocalSocketAddress.Namespace.FILESYSTEM))
                // before the first listen: nobody could connect until now
                Os.chmod(file.path, OsConstants.S_IRUSR or OsConstants.S_IWUSR)
                return ProtectSocket(file, bound, LocalServerSocket(bound.fileDescriptor), protect).also { it.start() }
            } catch (e: ErrnoException) {
                bound.close()
                throw IOException(e)
            } catch (e: IOException) {
                bound.close()
                throw e
            }
        }

        /**
         * جواب یک پرسش: فقط به uid خود برنامه ([me]) و فقط برای یک سوکت. نسخه‌ی این پروسه از هر سوکت پیش از جواب بسته می‌شود، پس هیچ
         * پرسشی، درست یا غلط، فایل بازی جا نمی‌گذارد.
         */
        @Throws(IOException::class)
        fun reply(ask: ProtectAsk, me: Int, protect: (Int) -> Boolean) {
            val ok = ask.uid == me && takeOut(ask.sockets(), protect)
            ask.answer(if (ok) PROTECTED else REFUSED)
        }

        private fun takeOut(sent: List<SentSocket>, protect: (Int) -> Boolean): Boolean = try {
            sent.size == 1 && sent.single().protect(protect)
        } finally {
            sent.forEach { s ->
                try { s.close() } catch (e: IOException) { android.util.Log.w("KankiVPN", "a socket of the core stays open: ${e.javaClass.simpleName}") }
            }
        }
    }

    val path: String get() = file.path
    private val closed = CountDownLatch(1)
    private val isClosed get() = closed.count == 0L

    private fun start() = Thread(::serve, "kanki-protect").apply { isDaemon = true }.start()

    private fun serve() {
        val me = android.os.Process.myUid()
        while (!isClosed) {
            val asker = try {
                server.accept()
            } catch (e: IOException) {
                if (isClosed) break
                android.util.Log.w("KankiVPN", "protect socket: ${e.javaClass.simpleName}")
                closed.await(PAUSE_MS, TimeUnit.MILLISECONDS)
                continue
            }
            try {
                asker.use { reply(LocalAsk(it), me, protect) }
            } catch (e: IOException) {
                // this one socket of the core does not connect; the next question is another one
                android.util.Log.w("KankiVPN", "protect question: ${e.javaClass.simpleName}")
            }
        }
        synchronized(this) {
            try {
                server.close()
                bound.close()
            } catch (e: IOException) {
                android.util.Log.w("KankiVPN", "protect socket close: ${e.javaClass.simpleName}")
            }
        }
    }

    /** بی‌انتظار: دیگر پرسشی پذیرفته نمی‌شود و فایلش می‌رود؛ رشته‌اش خودش تمام می‌شود */
    override fun close() = synchronized(this) {
        if (isClosed) return@synchronized
        closed.countDown()
        if (!file.delete()) android.util.Log.w("KankiVPN", "protect socket: its file stays")
        // closing a socket never wakes its accept(), a shutdown does
        try {
            bound.fileDescriptor?.let { Os.shutdown(it, OsConstants.SHUT_RDWR) }
        } catch (e: ErrnoException) {
            android.util.Log.w("KankiVPN", "protect socket close: ${OsConstants.errnoName(e.errno)}")
        }
    }

    /** پرسش واقعی */
    private class LocalAsk(private val s: LocalSocket) : ProtectAsk {
        override val uid: Int get() = s.peerCredentials.uid

        override fun sockets(): List<SentSocket> {
            s.soTimeout = ASK_MS
            // the descriptors come with the first byte
            if (s.inputStream.read() < 0) return emptyList()
            return s.ancillaryFileDescriptors.orEmpty().map(::Received)
        }

        override fun answer(byte: Int) = s.outputStream.write(byte)
    }

    private class Received(private val fd: FileDescriptor) : SentSocket {
        // VpnService wants a number, which only a ParcelFileDescriptor tells: one more copy, gone right after
        override fun protect(use: (Int) -> Boolean): Boolean = ParcelFileDescriptor.dup(fd).use { use(it.fd) }

        override fun close() = try { Os.close(fd) } catch (e: ErrnoException) { throw IOException(e) }
    }
}
