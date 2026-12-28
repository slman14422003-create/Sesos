package com.sesos.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Tells Wi-Fi from mobile data and wakes the download queue when the connection changes. */
object NetworkMonitor {
    enum class Type { NONE, WIFI, MOBILE, OTHER }

    data class Snapshot(val type: Type, val metered: Boolean, val downKbps: Int) {
        /** Mobile data or any connection the system marks as metered: the user may pay for every byte. */
        val costly: Boolean get() = type == Type.MOBILE || (type != Type.NONE && metered)
        val online: Boolean get() = type != Type.NONE
    }

    private val _state = MutableStateFlow(Snapshot(Type.NONE, false, 0))
    val state: StateFlow<Snapshot> get() = _state
    @Volatile private var cm: ConnectivityManager? = null

    fun classify(wifi: Boolean, cellular: Boolean, ethernet: Boolean, notMetered: Boolean, hasInternet: Boolean): Type = when {
        !hasInternet -> Type.NONE
        wifi -> Type.WIFI
        cellular -> Type.MOBILE
        ethernet -> Type.OTHER
        !notMetered -> Type.MOBILE
        else -> Type.OTHER
    }

    private fun read(m: ConnectivityManager, n: Network?): Snapshot {
        val caps = try { if (n != null) m.getNetworkCapabilities(n) else null } catch (_: Throwable) { null }
            ?: return Snapshot(Type.NONE, false, 0)
        val notMetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val type = classify(
            wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
            ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
            notMetered = notMetered,
            hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        )
        return Snapshot(type, !notMetered, caps.linkDownstreamBandwidthKbps)
    }

    fun init(app: Application) {
        if (cm != null) return
        val m = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        cm = m
        _state.value = read(m, m.activeNetwork)
        try {
            m.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _state.value = read(m, network)
                    DownloadScheduler.onNetworkChanged()
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    _state.value = read(m, network)
                    DownloadScheduler.onNetworkChanged()
                }

                override fun onLost(network: Network) {
                    _state.value = Snapshot(Type.NONE, false, 0)
                    DownloadScheduler.onNetworkChanged()
                }
            })
        } catch (t: Throwable) {
            DLog.w("network callback failed: ${t.message}")
        }
    }

    /** Fresh reading for decisions made right now. */
    fun current(): Snapshot {
        val m = cm ?: return Snapshot(Type.OTHER, false, 0)
        return read(m, m.activeNetwork)
    }
}
