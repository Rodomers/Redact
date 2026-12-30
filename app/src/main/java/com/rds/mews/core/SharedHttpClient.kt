package com.rds.mews.core

import android.content.pm.ApplicationInfo
import android.util.Log
import com.rds.mews.core.gateway.GatewayAuthInterceptor
import com.rds.mews.core.gateway.GatewayAuthManager
import com.rds.mews.core.gateway.GatewayAuthSigningInterceptor
import com.rds.mews.repositories.MewsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

object SharedHttpClient {
    val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Volatile
    private var cachedDebugLogging: Boolean? = null

    private fun isDebugLoggingEnabled(): Boolean {
        cachedDebugLogging?.let { return it }
        if (!MewsRepository.isInitialized) return false
        return try {
            val debuggable = (MewsRepository.getAppContext().applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            cachedDebugLogging = debuggable
            debuggable
        } catch (_: Exception) {
            false
        }
    }

    enum class IpFamily { IPV4, IPV6 }

    private const val TAG = "SharedHttpClient"
    private const val IP_PROBE_IPV6_DELAY_MS = 500L
    private const val IP_PROBE_CONNECT_TIMEOUT_MS = 3000

    private data class IpFamilyState(
        val family: IpFamily? = null,
        val generation: Long = 0L
    )

    private val ipFamilyState = AtomicReference(IpFamilyState())
    private val ipProbeLock = Any()
    private val ipProbeExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "ip-family-probe").apply { isDaemon = true }
    }

    fun resetPreferredIpFamily() {
        ipFamilyState.getAndUpdate { current ->
            IpFamilyState(family = null, generation = current.generation + 1)
        }
    }

    internal fun getPreferredIpFamily(): IpFamily? = ipFamilyState.get().family

    internal fun orderAddressesByFamily(
        addresses: List<InetAddress>,
        preferred: IpFamily
    ): List<InetAddress> {
        return when (preferred) {
            IpFamily.IPV4 -> addresses.sortedBy { if (it is Inet4Address) 0 else 1 }
            IpFamily.IPV6 -> addresses.sortedBy { if (it is Inet6Address) 0 else 1 }
        }
    }

    private fun resolveGatewayHostAndPort(gatewayAddress: String): Pair<String, Int>? {
        val baseUrl = GatewayAuthManager.normalizeGatewayBaseUrl(gatewayAddress)
        if (baseUrl.isBlank()) return null
        return try {
            val uri = URI(baseUrl)
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
            val port = if (uri.port > 0) uri.port else if (uri.scheme.equals("http", ignoreCase = true)) 80 else 443
            host to port
        } catch (_: Exception) {
            null
        }
    }

    fun probeGatewayIpFamily(gatewayAddress: String = MewsRepository.GATEWAY_ADDRESS): IpFamily? {
        ipFamilyState.get().family?.let { return it }
        val (host, port) = resolveGatewayHostAndPort(gatewayAddress) ?: return null
        val addresses = try {
            Dns.SYSTEM.lookup(host)
        } catch (_: Exception) {
            return null
        }
        return probePreferredIpFamilyForAddresses(addresses, port)
    }

    internal fun probePreferredIpFamilyForAddresses(
        addresses: List<InetAddress>,
        port: Int,
        ipv6DelayMs: Long = IP_PROBE_IPV6_DELAY_MS,
        connectTimeoutMs: Int = IP_PROBE_CONNECT_TIMEOUT_MS,
        connector: (InetAddress, Int, Int, AtomicReference<Socket?>) -> Boolean = ::tcpConnectProbe
    ): IpFamily? {
        ipFamilyState.get().family?.let { return it }
        val ipv4 = addresses.firstOrNull { it is Inet4Address }
        val ipv6 = addresses.firstOrNull { it is Inet6Address }
        if (ipv4 == null && ipv6 == null) return null

        synchronized(ipProbeLock) {
            val initialState = ipFamilyState.get()
            initialState.family?.let { return it }

            val detected = when {
                ipv4 != null && ipv6 == null -> IpFamily.IPV4
                ipv4 == null -> IpFamily.IPV6
                else -> raceIpFamilies(
                    ipv4 = ipv4,
                    ipv6 = ipv6!!,
                    port = port,
                    ipv6DelayMs = ipv6DelayMs,
                    connectTimeoutMs = connectTimeoutMs,
                    connector = connector
                )
            } ?: return null

            val committed = ipFamilyState.compareAndSet(
                initialState,
                IpFamilyState(family = detected, generation = initialState.generation + 1)
            )
            val effective = if (committed) detected else ipFamilyState.get().family
            try {
                Log.d(TAG, "Preferred IP family detected: $detected (committed=$committed)")
            } catch (_: Throwable) {
            }
            return effective
        }
    }

    private fun tcpConnectProbe(
        address: InetAddress,
        port: Int,
        timeoutMs: Int,
        socketRef: AtomicReference<Socket?>
    ): Boolean {
        val socket = Socket()
        socketRef.set(socket)
        return try {
            socket.connect(InetSocketAddress(address, port), timeoutMs)
            true
        } catch (_: Exception) {
            false
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    internal fun raceIpFamilies(
        ipv4: InetAddress,
        ipv6: InetAddress,
        port: Int,
        ipv6DelayMs: Long = IP_PROBE_IPV6_DELAY_MS,
        connectTimeoutMs: Int = IP_PROBE_CONNECT_TIMEOUT_MS,
        connector: (InetAddress, Int, Int, AtomicReference<Socket?>) -> Boolean = ::tcpConnectProbe
    ): IpFamily? {
        val winner = AtomicReference<IpFamily?>(null)
        val winnerOrAllDone = CountDownLatch(1)
        val ipv4Done = CountDownLatch(1)
        val remaining = AtomicInteger(2)
        val ipv4SocketRef = AtomicReference<Socket?>(null)
        val ipv6SocketRef = AtomicReference<Socket?>(null)

        fun closeQuietly(ref: AtomicReference<Socket?>) {
            try {
                ref.get()?.close()
            } catch (_: Exception) {
            }
        }

        ipProbeExecutor.execute {
            val ok = try {
                connector(ipv4, port, connectTimeoutMs, ipv4SocketRef)
            } catch (_: Exception) {
                false
            }
            if (ok && winner.compareAndSet(null, IpFamily.IPV4)) {
                closeQuietly(ipv6SocketRef)
                winnerOrAllDone.countDown()
            } else if (remaining.decrementAndGet() == 0) {
                winnerOrAllDone.countDown()
            }
            ipv4Done.countDown()
        }

        try {
            ipv4Done.await(ipv6DelayMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            closeQuietly(ipv4SocketRef)
            return null
        }

        if (winner.get() == IpFamily.IPV4) {
            closeQuietly(ipv4SocketRef)
            return IpFamily.IPV4
        }

        ipProbeExecutor.execute {
            val ok = try {
                connector(ipv6, port, connectTimeoutMs, ipv6SocketRef)
            } catch (_: Exception) {
                false
            }
            if (ok && winner.compareAndSet(null, IpFamily.IPV6)) {
                closeQuietly(ipv4SocketRef)
                winnerOrAllDone.countDown()
            } else if (remaining.decrementAndGet() == 0) {
                winnerOrAllDone.countDown()
            }
        }

        try {
            winnerOrAllDone.await(connectTimeoutMs.toLong() + 250L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            closeQuietly(ipv4SocketRef)
            closeQuietly(ipv6SocketRef)
        }

        return winner.get()
    }

    private val adaptiveDns = Dns { hostname ->
        val addresses = Dns.SYSTEM.lookup(hostname)
        var preferred = ipFamilyState.get().family
        if (preferred == null) {
            val gatewayInfo = resolveGatewayHostAndPort(MewsRepository.GATEWAY_ADDRESS)
            if (gatewayInfo != null && hostname.equals(gatewayInfo.first, ignoreCase = true)) {
                preferred = probePreferredIpFamilyForAddresses(addresses, gatewayInfo.second)
            }
        }
        orderAddressesByFamily(addresses, preferred ?: IpFamily.IPV4)
    }

    private val sharedAuthHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(adaptiveDns)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    val sharedOkHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(adaptiveDns)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val gatewayHost = GatewayAuthManager.gatewayHost(MewsRepository.GATEWAY_ADDRESS)
                val isGatewayHost = gatewayHost.isNotBlank() &&
                    original.url.host.equals(gatewayHost, ignoreCase = true)

                val request = if (isGatewayHost) {
                    original
                } else {
                    val reqBuilder = original.newBuilder()
                    if (original.header("User-Agent") == null) {
                        reqBuilder.header(
                            "User-Agent",
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                        )
                    }
                    if (original.header("Accept") == null) {
                        reqBuilder.header(
                            "Accept",
                            "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8"
                        )
                    }
                    reqBuilder.build()
                }

                if (request.url.scheme == "http" && !isGatewayHost) {
                    val httpsRequest = request.newBuilder()
                        .url(request.url.newBuilder().scheme("https").build())
                        .build()
                    val httpsResponse = try {
                        chain.proceed(httpsRequest)
                    } catch (_: IOException) {
                        null
                    }
                    if (httpsResponse != null) {
                        if (httpsResponse.code < 400) {
                            return@addInterceptor httpsResponse
                        }
                        httpsResponse.close()
                    }
                    return@addInterceptor chain.proceed(request)
                }

                chain.proceed(request)
            }
            .addInterceptor(GatewayAuthInterceptor())
            .addInterceptor { chain ->
                val request = chain.request()
                if (!isDebugLoggingEnabled()) {
                    return@addInterceptor chain.proceed(request)
                }
                val sanitizedUrl = request.url.toString()
                    .replace(Regex("([?&]key=)[^&]+"), "$1***")
                val startNs = System.nanoTime()
                Log.d("API_LOG", "--> ${request.method} $sanitizedUrl")
                try {
                    val response = chain.proceed(request)
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    val statusLabel = when {
                        response.isSuccessful -> "OK"
                        response.code == 304 -> "NOT MODIFIED"
                        else -> "FAIL"
                    }
                    Log.d("API_LOG", "<-- ${response.code} $statusLabel (${elapsedMs}ms) ${request.method} $sanitizedUrl")
                    response
                } catch (e: Exception) {
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    Log.e("API_LOG", "<-- ERROR (${elapsedMs}ms) ${request.method} $sanitizedUrl: ${e.javaClass.simpleName} - ${e.message}")
                    throw e
                }
            }
            .addNetworkInterceptor(GatewayAuthSigningInterceptor(sharedAuthHttpClient))
            .build()
    }

    data class HttpResponse(
        val status: Int,
        val body: String,
        val headers: Map<String, String> = emptyMap(),
        val error: Exception? = null
    )

    class JdkClient(
        readTimeoutSeconds: Long = 30L
    ) : Closeable {

        val okHttpClient: OkHttpClient = if (readTimeoutSeconds == 30L) {
            sharedOkHttpClient
        } else {
            sharedOkHttpClient.newBuilder()
                .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(30L, TimeUnit.SECONDS)
                .build()
        }

        suspend fun request(
            method: String,
            urlString: String,
            body: String? = null,
            headers: Map<String, String> = emptyMap()
        ): HttpResponse {
            return withContext(Dispatchers.IO) {
                try {
                    val requestBuilder = Request.Builder().url(urlString)
                    headers.forEach { (k, v) -> requestBuilder.header(k, v) }

                    if (body != null && (method.equals("POST", true) || method.equals("PUT", true))) {
                        val contentType = headers.entries.find { it.key.equals("Content-Type", true) }?.value
                            ?: "application/json; charset=utf-8"
                        requestBuilder.method(method, body.toRequestBody(contentType.toMediaTypeOrNull()))
                    } else {
                        requestBuilder.method(method, null)
                    }

                    okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                        val responseBody = response.body.string()
                        val responseHeaders = response.headers.toMap()
                        return@withContext HttpResponse(response.code, responseBody, responseHeaders)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@withContext HttpResponse(status = 0, body = "", error = e)
                }
            }
        }

        suspend fun get(url: String, headers: Map<String, String> = emptyMap()): HttpResponse =
            request("GET", url, null, headers)

        suspend fun post(url: String, body: String, headers: Map<String, String> = emptyMap()): HttpResponse =
            request("POST", url, body, headers)

        override fun close() {
        }
    }

    fun createInstance(readTimeoutSeconds: Long = 30L): JdkClient {
        return JdkClient(readTimeoutSeconds = readTimeoutSeconds)
    }
}
