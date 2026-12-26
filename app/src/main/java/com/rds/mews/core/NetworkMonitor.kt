package com.rds.mews.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.rds.mews.core.gateway.GatewayAuthManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.Serializable

data class GatewayHealthStatus(
    val isGatewayReachable: Boolean = false,
    val isMinifluxHealthy: Boolean = false,
    val isRssHubHealthy: Boolean = false
) {
    val isAllHealthy: Boolean
        get() = isGatewayReachable && isMinifluxHealthy && isRssHubHealthy
}

class NetworkMonitor(context: Context) {
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Serializable
    private data class HealthResponse(
        val status: String = "",
        val miniflux: Boolean = false,
        val rsshub: Boolean = false
    )

    val isOnline: Flow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(true) }
            override fun onLost(network: Network) { trySend(false) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                trySend(hasInternet)
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivityManager.registerNetworkCallback(request, callback)
        awaitClose { connectivityManager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    suspend fun checkGatewayHealth(gatewayAddress: String): GatewayHealthStatus = coroutineScope {
        val baseUrl = GatewayAuthManager.normalizeGatewayBaseUrl(gatewayAddress)
        if (baseUrl.isBlank()) return@coroutineScope GatewayHealthStatus()

        val httpClient = SharedHttpClient.createInstance()
        try {
            val res = httpClient.get(
                url = "$baseUrl/v1/health",
                headers = mapOf("Accept" to "application/json")
            )
            if (res.status !in 200..299 || res.body.isBlank()) {
                return@coroutineScope GatewayHealthStatus()
            }
            val parsed = SharedHttpClient.jsonParser.decodeFromString<HealthResponse>(res.body)
            GatewayHealthStatus(
                isGatewayReachable = true,
                isMinifluxHealthy = parsed.miniflux,
                isRssHubHealthy = parsed.rsshub
            )
        } catch (_: Exception) {
            GatewayHealthStatus()
        } finally {
            httpClient.close()
        }
    }

    suspend fun checkHubHealth(gatewayAddress: String): Boolean =
        checkGatewayHealth(gatewayAddress).isRssHubHealthy

    suspend fun checkParserHealth(gatewayAddress: String): Boolean =
        checkGatewayHealth(gatewayAddress).isMinifluxHealthy

    suspend fun checkServersHealth(gatewayAddress: String): Boolean =
        checkGatewayHealth(gatewayAddress).isAllHealthy
}
