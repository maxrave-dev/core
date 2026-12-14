package com.maxrave.data.network

/**
 * Whether the network the app is on is one the system treats as costing data: Android's metered
 * networks (mobile data, hotspots, Wi-Fi marked metered), iOS's expensive or Low Data Mode paths.
 * Desktop answers false: it has no mobile-data setting. Unknown (no network, a refused query) is
 * false too, so the Wi-Fi quality stays in use.
 */
expect fun isOnMeteredNetwork(): Boolean
