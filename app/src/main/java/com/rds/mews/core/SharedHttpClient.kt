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
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit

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

    private val sharedAuthHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    val sharedOkHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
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
                Log.d("API_LOG", "--> ${request.method} $sanitizedUrl")
                try {
                    val response = chain.proceed(request)
                    val statusLabel = when {
                        response.isSuccessful -> "OK"
                        response.code == 304 -> "NOT MODIFIED"
                        else -> "FAIL"
                    }
                    Log.d("API_LOG", "<-- ${response.code} $statusLabel")
                    response
                } catch (e: Exception) {
                    Log.e("API_LOG", "<-- ERROR: ${e.javaClass.simpleName} - ${e.message}")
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
