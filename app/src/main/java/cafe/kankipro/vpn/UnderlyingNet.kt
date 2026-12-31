package cafe.kankipro.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build

/** آنچه از یک شبکه‌ی گوشی برای انتخاب لازم است؛ rank: کابل ۰، وای‌فای ۱، بقیه (دیتا) ۲ */
internal data class NetFacts(val validated: Boolean, val rank: Int)

/** شبکه‌ای که VPN روی آن می‌نشیند: اول آن‌که واقعاً اینترنت دارد، بعد کابل، وای‌فای، دیتا؛ بین دو همسان، تازه‌تر */
internal fun <N> bestNet(nets: Map<N, NetFacts>): N? =
    nets.entries.reversed().minWithOrNull(compareBy({ !it.value.validated }, { it.value.rank }))?.key

/**
 * شبکه‌ی واقعی زیر VPN (وای‌فای یا دیتا) از خود اندروید، بی هیچ تأخیر حدسی: [onBest] با هر عوض شدن، null وقتی هیچ شبکه‌ای نمانده.
 * [from]: شبکه‌ای که اتصال رویش شروع شد ([current]). اندروید اول شبکه‌های گوشی را یکی‌یکی نام می‌برد؛ دیتای روشن کنار وای‌فای که زودتر نامش
 * آمد جابه‌جایی نیست، پس تا وقتی نوبت [from] نرسیده و هنوز هست چیزی گفته نمی‌شود.
 */
internal class UnderlyingNet(private val cm: ConnectivityManager, from: Network?, private val onBest: (Network?) -> Unit) {
    companion object {
        /** what a NetworkRequest asks for by itself, with the internet: before Android 12 it cannot be asked about a network */
        private val ASKED = listOf(
            NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_NOT_VPN,
            NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED, NetworkCapabilities.NET_CAPABILITY_TRUSTED,
        )

        private fun factsOf(c: NetworkCapabilities) = NetFacts(
            validated = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            rank = when {
                c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 0
                c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 1
                else -> 2
            },
        )

        /** همان شبکه، همین لحظه و بی گوش دادن؛ null یعنی گوشی به هیچ شبکه‌ای وصل نیست */
        fun current(ctx: Context): Network? {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
            // allNetworks: the only way to see the real networks at once while the app's own VPN is up
            @Suppress("DEPRECATION")
            val all = cm.allNetworks.mapNotNull { n -> cm.getNetworkCapabilities(n)?.let { n to it } }.filter { (_, c) ->
                !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
            return bestNet(all.associateTo(LinkedHashMap()) { (n, c) -> n to factsOf(c) })
        }
    }

    private val nets = LinkedHashMap<Network, NetFacts>()
    private var best: Network? = null
    /** [from] until the system has named it */
    private var unnamed: Network? = from
    private var running = false
    private val request = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .build()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update(network) { nets[network] = factsOf(caps) }
        override fun onLost(network: Network) = update(network) { nets.remove(network) }
    }

    /** the system will still name [n]: it is there, and one that [request] asks for */
    private fun comes(n: Network): Boolean = cm.getNetworkCapabilities(n)?.let { c ->
        if (Build.VERSION.SDK_INT >= 31) request.canBeSatisfiedBy(c) else ASKED.all(c::hasCapability)
    } ?: false

    /** the callbacks come one after another, all on one thread of the system */
    private fun update(network: Network, change: () -> Unit) {
        val early = synchronized(this) { unnamed }?.let { it != network && comes(it) } ?: false
        val now = synchronized(this) {
            if (!running) return
            change()
            if (early) return
            unnamed = null
            val b = bestNet(nets)
            if (b == best) return
            best = b
            b
        }
        onBest(now)
    }

    fun start() {
        synchronized(this) { running = true }
        try {
            cm.registerNetworkCallback(request, callback)
        } catch (e: RuntimeException) {
            synchronized(this) { running = false }   // nothing to unregister
            throw e
        }
    }

    fun stop() {
        synchronized(this) { if (!running) return; running = false }
        cm.unregisterNetworkCallback(callback)
    }
}
