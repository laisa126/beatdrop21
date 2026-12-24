package com.laisadevstudio.beatdrop.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Net(val online: Boolean, val metered: Boolean)

/** Live connectivity; the whole app switches between online and offline behaviour from this one flow. */
class NetworkMonitor(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow(read(cm.getNetworkCapabilities(cm.activeNetwork)))
    val state: StateFlow<Net> = _state
    val now get() = _state.value

    init {
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) { _state.value = read(c) }
                override fun onLost(network: Network) { _state.value = Net(online = false, metered = true) }
            })
        }
    }

    private fun read(c: NetworkCapabilities?) = Net(
        online = c != null && c.hasCapability(NET_CAPABILITY_INTERNET) && c.hasCapability(NET_CAPABILITY_VALIDATED),
        metered = c == null || !c.hasCapability(NET_CAPABILITY_NOT_METERED),
    )
}
