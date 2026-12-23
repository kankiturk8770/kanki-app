package cafe.kankipro.vpn

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/** آنچه از یک شبکه‌ی گوشی برای انتخاب لازم است؛ rank: کابل ۰، وای‌فای ۱، بقیه (دیتا) ۲ */
internal data class NetFacts(val validated: Boolean, val rank: Int)

/** شبکه‌ای که VPN روی آن می‌نشیند: اول آن‌که واقعاً اینترنت دارد، بعد کابل، وای‌فای، دیتا؛ بین دو همسان، تازه‌تر */
internal fun <N> bestNet(nets: Map<N, NetFacts>): N? =
    nets.entries.reversed().minWithOrNull(compareBy({ !it.value.validated }, { it.value.rank }))?.key

/**
 * شبکه‌ی واقعی زیر VPN (وای‌فای یا دیتا) از خود اندروید، بی هیچ تأخیر حدسی: [onBest] با هر عوض شدن، null وقتی هیچ شبکه‌ای نمانده.
 */
internal class UnderlyingNet(private val cm: ConnectivityManager, private val onBest: (Network?) -> Unit) {
    private val nets = LinkedHashMap<Network, NetFacts>()
    private var best: Network? = null
    private var running = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update { nets[network] = factsOf(caps) }
        override fun onLost(network: Network) = update { nets.remove(network) }
    }

    private fun factsOf(c: NetworkCapabilities) = NetFacts(
        validated = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        rank = when {
            c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 0
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 1
            else -> 2
        },
    )

    private fun update(change: () -> Unit) {
        val now = synchronized(this) {
            if (!running) return
            change()
            val b = bestNet(nets)
            if (b == best) return
            best = b
            b
        }
        onBest(now)
    }

    fun start() {
        synchronized(this) { running = true }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        try {
            cm.registerNetworkCallback(req, callback)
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
