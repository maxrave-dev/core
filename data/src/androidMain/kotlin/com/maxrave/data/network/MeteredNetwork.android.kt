package com.maxrave.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.koin.mp.KoinPlatform.getKoin

actual fun isOnMeteredNetwork(): Boolean {
    val connectivityManager = getKoin().get<Context>().getSystemService(ConnectivityManager::class.java) ?: return false
    // Some devices throw SecurityException here (b/163342798); read it as "not metered".
    val capabilities =
        try {
            connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
        } catch (e: SecurityException) {
            null
        } ?: return false
    return !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}
