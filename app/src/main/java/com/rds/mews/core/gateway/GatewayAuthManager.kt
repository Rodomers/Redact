package com.rds.mews.core.gateway

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.rds.mews.core.SharedHttpClient
import com.rds.mews.repositories.MewsRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Locale
import java.util.UUID

object GatewayAuthManager {
    private const val TAG = "GatewayAuthManager"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "mews_gateway_ec_key_v1"
    private const val PREFS_NAME = "mews_gateway_auth"
    private const val PREF_DEVICE_ID = "device_id"
    private const val PREF_REGISTERED_HOST = "registered_host"

    const val HEADER_DEVICE_ID = "X-Device-Id"
    const val HEADER_TIMESTAMP = "X-Timestamp"
    const val HEADER_NONCE = "X-Nonce"
    const val HEADER_SIGNATURE = "X-Signature"
    const val HEADER_DEVICE_MODEL = "X-Device-Model"
    const val HEADER_OS_VERSION = "X-OS-Version"
    const val HEADER_APP_VERSION = "X-App-Version"

    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val lock = Any()

    private data class CachedCredentials(
        val deviceId: String,
        val host: String,
        val privateKey: PrivateKey
    )

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var cachedCredentials: CachedCredentials? = null

    @Volatile
    private var cachedAppVersion: String? = null

    val deviceModel: String by lazy {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        val model = Build.MODEL.orEmpty().trim()
        val raw = if (manufacturer.isNotBlank() && model.startsWith(manufacturer, ignoreCase = true)) {
            model
        } else {
            "$manufacturer $model"
        }
        sanitizeHeaderValue(raw, maxLen = 64, fallback = "Unknown Android")
    }

    val osVersion: String by lazy {
        val release = Build.VERSION.RELEASE.orEmpty().trim()
        val raw = if (release.isNotBlank()) {
            "Android $release (API ${Build.VERSION.SDK_INT})"
        } else {
            "Android (API ${Build.VERSION.SDK_INT})"
        }
        sanitizeHeaderValue(raw, maxLen = 32, fallback = "Android (API ${Build.VERSION.SDK_INT})")
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun getAppVersion(): String {
        cachedAppVersion?.let { return it }
        val ctx = appContext ?: run {
            if (MewsRepository.isInitialized) MewsRepository.getAppContext() else return ""
        }
        val raw = try {
            val pm = ctx.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(ctx.packageName, 0)
            }
            info.versionName.orEmpty().trim()
        } catch (_: Exception) {
            ""
        }
        val sanitized = sanitizeHeaderValue(raw, maxLen = 32, fallback = "")
        if (sanitized.isNotBlank()) {
            cachedAppVersion = sanitized
        }
        return sanitized
    }

    private fun sanitizeHeaderValue(raw: String, maxLen: Int, fallback: String): String {
        val cleaned = raw
            .replace(Regex("[^\\x20-\\x7E]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(maxLen)
            .trim()
        return cleaned.ifBlank { fallback }
    }

    fun normalizeGatewayBaseUrl(raw: String): String {
        val trimmed = raw.trim().removeSuffix("/")
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    fun gatewayHost(raw: String): String {
        return normalizeGatewayBaseUrl(raw)
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .substringBefore(":")
    }

    private fun getPrefs(): SharedPreferences {
        val ctx = appContext ?: MewsRepository.getAppContext()
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun loadPrivateKeyFromKeyStore(): PrivateKey? {
        return try {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            (ks.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry)?.privateKey
        } catch (e: Exception) {
            Log.w(TAG, "Failed to inspect AndroidKeyStore: ${e.message}")
            null
        }
    }

    private fun getCachedOrPersistedCredentials(gatewayBaseUrl: String): CachedCredentials? {
        val targetHost = gatewayHost(gatewayBaseUrl)
        if (targetHost.isBlank()) return null

        val snapshot = cachedCredentials
        if (snapshot != null && snapshot.deviceId.isNotBlank() && snapshot.host.equals(targetHost, ignoreCase = true)) {
            return snapshot
        }

        synchronized(lock) {
            val lockedSnapshot = cachedCredentials
            if (lockedSnapshot != null && lockedSnapshot.deviceId.isNotBlank() && lockedSnapshot.host.equals(targetHost, ignoreCase = true)) {
                return lockedSnapshot
            }

            val prefs = getPrefs()
            val savedId = prefs.getString(PREF_DEVICE_ID, null)?.takeIf { it.isNotBlank() } ?: return null
            val savedHost = prefs.getString(PREF_REGISTERED_HOST, null)
            if (!savedHost.equals(targetHost, ignoreCase = true)) return null

            val privateKey = loadPrivateKeyFromKeyStore() ?: return null
            val loaded = CachedCredentials(
                deviceId = savedId,
                host = targetHost,
                privateKey = privateKey
            )
            cachedCredentials = loaded
            return loaded
        }
    }

    @SuppressLint("ApplySharedPref")
    private fun clearCredentialsLocked() {
        cachedCredentials = null
        try {
            getPrefs().edit()
                .remove(PREF_DEVICE_ID)
                .remove(PREF_REGISTERED_HOST)
                .commit()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to clear gateway auth prefs: ${e.message}")
        }
        deleteKeyPairIfExists()
    }

    fun invalidateIfMatches(expectedDeviceId: String? = null): Boolean {
        synchronized(lock) {
            val currentId = cachedCredentials?.deviceId ?: getPrefs().getString(PREF_DEVICE_ID, null)
            if (expectedDeviceId != null && currentId != null && currentId != expectedDeviceId) {
                return false
            }
            clearCredentialsLocked()
            return true
        }
    }

    @SuppressLint("ApplySharedPref")
    private fun ensureRegisteredCredentialsLocked(
        rawClient: OkHttpClient,
        gatewayBaseUrl: String
    ): CachedCredentials {
        getCachedOrPersistedCredentials(gatewayBaseUrl)?.let { return it }

        val baseUrl = normalizeGatewayBaseUrl(gatewayBaseUrl)
        if (baseUrl.isBlank()) {
            throw IOException("Gateway address is not configured")
        }

        val challengeRequest = Request.Builder()
            .url("$baseUrl/v1/auth/challenge")
            .get()
            .header("Accept", "application/json")
            .build()

        val challengeBody = rawClient.newCall(challengeRequest).execute().use { resp ->
            val bodyStr = resp.body.string()
            if (!resp.isSuccessful) {
                throw IOException("Gateway challenge failed: HTTP ${resp.code} ($bodyStr)")
            }
            bodyStr
        }

        val challengeResponse = SharedHttpClient.jsonParser.decodeFromString<AuthChallengeResponse>(challengeBody)
        val challengeBytes = Base64.decode(challengeResponse.challenge, Base64.DEFAULT)

        try {
            val attested = generateKeyPair(challengeBytes)

            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val certChain = ks.getCertificateChain(KEY_ALIAS)
                ?: throw IOException("AndroidKeyStore returned null certificate chain")
            val privateKey = (ks.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry)?.privateKey
                ?: throw IOException("AndroidKeyStore signing key not found after generation")

            val certChainB64 = certChain.map { cert ->
                Base64.encodeToString(cert.encoded, Base64.NO_WRAP)
            }
            val publicKeyB64 = Base64.encodeToString(certChain.first().publicKey.encoded, Base64.NO_WRAP)

            val challengeSignatureB64 = signBytesWithKey(privateKey, challengeBytes)

            val registerPayload = SharedHttpClient.jsonParser.encodeToString(
                AuthRegisterRequest(
                    challenge = challengeResponse.challenge,
                    public_key = publicKeyB64,
                    cert_chain = certChainB64,
                    challenge_signature = challengeSignatureB64,
                    attested = attested,
                    device_model = deviceModel,
                    os_version = osVersion,
                    app_version = getAppVersion(),
                    device_fingerprint = getDeviceFingerprint()
                )
            )

            val registerRequest = Request.Builder()
                .url("$baseUrl/v1/auth/register")
                .post(registerPayload.toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .build()

            val registerBody = rawClient.newCall(registerRequest).execute().use { resp ->
                val bodyStr = resp.body.string()
                if (!resp.isSuccessful) {
                    throw IOException("Gateway register failed: HTTP ${resp.code} ($bodyStr)")
                }
                bodyStr
            }

            val registerResponse = SharedHttpClient.jsonParser.decodeFromString<AuthRegisterResponse>(registerBody)
            if (registerResponse.device_id.isBlank()) {
                throw IOException("Gateway register returned empty device_id")
            }

            val targetHost = gatewayHost(baseUrl)
            getPrefs().edit()
                .putString(PREF_DEVICE_ID, registerResponse.device_id)
                .putString(PREF_REGISTERED_HOST, targetHost)
                .commit()

            val registered = CachedCredentials(
                deviceId = registerResponse.device_id,
                host = targetHost,
                privateKey = privateKey
            )
            cachedCredentials = registered

            Log.i(TAG, "Device registered with gateway (attested=$attested, chainSize=${certChainB64.size})")
            return registered
        } catch (e: Exception) {
            clearCredentialsLocked()
            throw e
        }
    }

    data class SignedRequestAuth(
        val deviceId: String,
        val timestampSec: Long,
        val nonce: String,
        val signature: String
    )

    fun signRegisteredRequest(
        rawClient: OkHttpClient,
        gatewayBaseUrl: String,
        method: String,
        pathWithQuery: String,
        bodySha256Hex: String
    ): SignedRequestAuth {
        synchronized(lock) {
            fun signWith(credentials: CachedCredentials): SignedRequestAuth {
                val timestampSec = System.currentTimeMillis() / 1000L
                val nonce = UUID.randomUUID().toString()
                val canonical = "${method.uppercase(Locale.ROOT)}\n$pathWithQuery\n$timestampSec\n$nonce\n$bodySha256Hex"
                val signature = signBytesWithKey(credentials.privateKey, canonical.toByteArray(Charsets.UTF_8))
                return SignedRequestAuth(
                    deviceId = credentials.deviceId,
                    timestampSec = timestampSec,
                    nonce = nonce,
                    signature = signature
                )
            }

            val credentials = ensureRegisteredCredentialsLocked(rawClient, gatewayBaseUrl)
            return try {
                signWith(credentials)
            } catch (e: Exception) {
                if (e is GeneralSecurityException || e is ProviderException) {
                    Log.w(TAG, "KeyStore signing failed (${e.javaClass.simpleName}: ${e.message}); re-registering device")
                    clearCredentialsLocked()
                    val freshCredentials = ensureRegisteredCredentialsLocked(rawClient, gatewayBaseUrl)
                    signWith(freshCredentials)
                } else {
                    throw e
                }
            }
        }
    }

    private fun deleteKeyPairIfExists() {
        try {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS)) {
                ks.deleteEntry(KEY_ALIAS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to delete KeyStore entry: ${e.message}")
        }
    }

    private fun generateKeyPair(challengeBytes: ByteArray): Boolean {
        deleteKeyPairIfExists()

        return try {
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setAttestationChallenge(challengeBytes)
                .build()
            kpg.initialize(spec)
            kpg.generateKeyPair()
            true
        } catch (e: ProviderException) {
            Log.w(TAG, "Hardware Key Attestation unavailable on this device, falling back to non-attested Keystore EC key: ${e.message}")
            deleteKeyPairIfExists()
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE_PROVIDER)
            val fallbackSpec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
            kpg.initialize(fallbackSpec)
            kpg.generateKeyPair()
            false
        }
    }

    private fun signBytesWithKey(privateKey: PrivateKey, data: ByteArray): String {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(privateKey)
        signature.update(data)
        return Base64.encodeToString(signature.sign(), Base64.NO_WRAP)
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    @Serializable
    private data class AuthChallengeResponse(
        val challenge: String,
        val expires_at: Long = 0L
    )

    @SuppressLint("HardwareIds")
    private fun getDeviceFingerprint(): String? {
        val ctx = appContext ?: run {
            if (MewsRepository.isInitialized) MewsRepository.getAppContext() else return null
        }
        val androidId = try {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID)?.trim()
        } catch (_: Exception) {
            null
        }
        if (androidId.isNullOrBlank()) return null
        return sha256Hex("mews-device:$androidId".toByteArray(Charsets.UTF_8))
    }

    @Serializable
    private data class AuthRegisterRequest(
        val challenge: String,
        val public_key: String,
        val cert_chain: List<String>,
        val challenge_signature: String,
        val attested: Boolean,
        val device_model: String,
        val os_version: String,
        val app_version: String,
        val device_fingerprint: String? = null
    )

    @Serializable
    private data class AuthRegisterResponse(
        val device_id: String
    )
}

class GatewayAuthInterceptor : Interceptor {
    private fun isUpstreamGeminiAuthError(path: String, response: Response): Boolean {
        if (!path.startsWith("/v1/gemini/")) return false
        return try {
            val body = response.peekBody(2048).string()
            val root = SharedHttpClient.jsonParser.parseToJsonElement(body).jsonObject
            val errorObj = root["error"] as? JsonObject ?: return false
            val status = errorObj["status"]?.jsonPrimitive?.contentOrNull
            val message = errorObj["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val detailsText = errorObj["details"]?.toString().orEmpty()

            status.equals("UNAUTHENTICATED", ignoreCase = true) ||
                detailsText.contains("API_KEY_INVALID", ignoreCase = true) ||
                detailsText.contains("googleapis.com", ignoreCase = true) ||
                message.contains("API key", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private fun isNonceReusedError(response: Response): Boolean {
        return try {
            val body = response.peekBody(1024).string()
            val root = SharedHttpClient.jsonParser.parseToJsonElement(body).jsonObject
            val errorMsg = root["error"]?.jsonPrimitive?.contentOrNull.orEmpty()
            errorMsg.contains("nonce", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val gatewayBaseUrl = GatewayAuthManager.normalizeGatewayBaseUrl(MewsRepository.GATEWAY_ADDRESS)
        val gatewayHost = GatewayAuthManager.gatewayHost(gatewayBaseUrl)

        if (gatewayHost.isBlank() ||
            !original.url.host.equals(gatewayHost, ignoreCase = true) ||
            original.url.encodedPath.startsWith("/v1/auth/")
        ) {
            return chain.proceed(original)
        }

        val firstResponse = chain.proceed(original)
        val responseRequest = firstResponse.request
        if (firstResponse.code != 401 ||
            !responseRequest.url.host.equals(gatewayHost, ignoreCase = true) ||
            responseRequest.url.encodedPath.startsWith("/v1/auth/") ||
            isUpstreamGeminiAuthError(responseRequest.url.encodedPath, firstResponse)
        ) {
            return firstResponse
        }

        val nonceReused = isNonceReusedError(firstResponse)
        val sentDeviceId = responseRequest.header(GatewayAuthManager.HEADER_DEVICE_ID)
        firstResponse.close()

        if (!nonceReused && !sentDeviceId.isNullOrBlank()) {
            GatewayAuthManager.invalidateIfMatches(sentDeviceId)
        }

        return chain.proceed(original)
    }
}

class GatewayAuthSigningInterceptor(
    private val rawAuthClient: OkHttpClient
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val gatewayBaseUrl = GatewayAuthManager.normalizeGatewayBaseUrl(MewsRepository.GATEWAY_ADDRESS)
        val gatewayHost = GatewayAuthManager.gatewayHost(gatewayBaseUrl)

        if (gatewayHost.isBlank() ||
            !original.url.host.equals(gatewayHost, ignoreCase = true) ||
            original.url.encodedPath.startsWith("/v1/auth/")
        ) {
            return chain.proceed(original)
        }

        val originalBody = original.body
        val bodyContentType = originalBody?.contentType()
        val bodyBytes: ByteArray = if (originalBody != null && !originalBody.isOneShot()) {
            val buffer = Buffer()
            originalBody.writeTo(buffer)
            buffer.readByteArray()
        } else {
            ByteArray(0)
        }

        val bodyHashHex = GatewayAuthManager.sha256Hex(bodyBytes)
        val pathWithQuery = original.url.encodedPath + (original.url.encodedQuery?.let { "?$it" } ?: "")

        val auth = GatewayAuthManager.signRegisteredRequest(
            rawClient = rawAuthClient,
            gatewayBaseUrl = gatewayBaseUrl,
            method = original.method,
            pathWithQuery = pathWithQuery,
            bodySha256Hex = bodyHashHex
        )

        val builder = original.newBuilder()
            .header(GatewayAuthManager.HEADER_DEVICE_ID, auth.deviceId)
            .header(GatewayAuthManager.HEADER_TIMESTAMP, auth.timestampSec.toString())
            .header(GatewayAuthManager.HEADER_NONCE, auth.nonce)
            .header(GatewayAuthManager.HEADER_SIGNATURE, auth.signature)
            .header(GatewayAuthManager.HEADER_DEVICE_MODEL, GatewayAuthManager.deviceModel)
            .header(GatewayAuthManager.HEADER_OS_VERSION, GatewayAuthManager.osVersion)
        GatewayAuthManager.getAppVersion().takeIf { it.isNotBlank() }?.let {
            builder.header(GatewayAuthManager.HEADER_APP_VERSION, it)
        }

        if (originalBody != null && !originalBody.isOneShot()) {
            builder.method(original.method, bodyBytes.toRequestBody(bodyContentType))
        }

        return chain.proceed(builder.build())
    }
}
