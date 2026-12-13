package com.worklyindia.aivoice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Social Download policy: transfers are permitted only on an active cellular transport.
 * A metered Wi-Fi network is deliberately rejected as well.
 */
internal object PrismMobileNetworkPolicy {
    fun isCellularConnected(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }
}
