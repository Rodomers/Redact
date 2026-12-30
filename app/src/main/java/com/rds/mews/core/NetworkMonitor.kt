package com.rds.mews.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.rds.mews.core.gateway.GatewayAuthManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.milliseconds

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
        val miniflux: Boolean? = null,
        val rsshub: Boolean? = null
    )

    val isOnline: Flow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                SharedHttpClient.resetPreferredIpFamily()
                trySend(true)
            }
            override fun onLost(network: Network) {
                SharedHttpClient.resetPreferredIpFamily()
                trySend(false)
            }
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

        val httpClient = SharedHttpClient.createInstance(readTimeoutSeconds = HEALTH_READ_TIMEOUT_SEC)
        try {
            var lastStatus = GatewayHealthStatus()
            for (attempt in 0..HEALTH_MAX_RETRIES) {
                val res = httpClient.get(
                    url = "$baseUrl/v1/health",
                    headers = mapOf("Accept" to "application/json")
                )

                val parsed = if (res.body.isNotBlank() && (res.status in 200..299 || res.status == 503)) {
                    try {
                        SharedHttpClient.jsonParser.decodeFromString<HealthResponse>(res.body)
                            .takeIf { it.miniflux != null || it.rsshub != null }
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to parse /v1/health response (HTTP ${res.status}): ${e.message}")
                        null
                    }
                } else {
                    null
                }

                if (parsed != null) {
                    lastStatus = GatewayHealthStatus(
                        isGatewayReachable = true,
                        isMinifluxHealthy = parsed.miniflux == true,
                        isRssHubHealthy = parsed.rsshub == true
                    )
                    if (lastStatus.isAllHealthy) {
                        return@coroutineScope lastStatus
                    }
                    Log.w(
                        TAG,
                        "Gateway /v1/health degraded (HTTP ${res.status}, attempt ${attempt + 1}/${HEALTH_MAX_RETRIES + 1}): miniflux=${parsed.miniflux}, rsshub=${parsed.rsshub}, status=${parsed.status}"
                    )
                } else {
                    Log.w(
                        TAG,
                        "Gateway /v1/health failed (HTTP ${res.status}, attempt ${attempt + 1}/${HEALTH_MAX_RETRIES + 1}): ${res.error?.message ?: res.body.take(200)}"
                    )
                    lastStatus = GatewayHealthStatus()
                }

                val isRetryable = res.status == 0 || res.status == 502 || res.status == 503 || res.status == 504
                if (attempt < HEALTH_MAX_RETRIES && isRetryable) {
                    delay(HEALTH_RETRY_DELAY_MS.milliseconds)
                } else {
                    break
                }
            }
            lastStatus
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gateway /v1/health exception: ${e.javaClass.simpleName} - ${e.message}")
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

    companion object {
        private const val TAG = "NetworkMonitor"
        private const val HEALTH_READ_TIMEOUT_SEC = 10L
        private const val HEALTH_MAX_RETRIES = 1
        private const val HEALTH_RETRY_DELAY_MS = 500L
    }
}
