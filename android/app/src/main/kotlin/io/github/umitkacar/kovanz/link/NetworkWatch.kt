package io.github.umitkacar.kovanz.link

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The network that the phone uses now, as a number that is another one for each network: Wi-Fi, the mobile net, and either of them with
 * Tailscale over it. Null: none. The first word says how it is at the start. It tells which network and nothing about it.
 */
fun networks(context: Context): Flow<Long?> = callbackFlow {
    val phone = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    val listener = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(network.networkHandle) }
        override fun onLost(network: Network) { trySend(null) }
    }
    if (phone.activeNetwork == null) trySend(null)
    phone.registerDefaultNetworkCallback(listener)
    awaitClose { phone.unregisterNetworkCallback(listener) }
}.distinctUntilChanged()

/** Whether each megabyte may cost the person something: what nobody has asked for is not loaded then. */
fun isMetered(context: Context): Boolean = context.applicationContext.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
