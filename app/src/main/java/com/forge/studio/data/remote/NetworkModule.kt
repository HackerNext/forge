package com.forge.studio.data.remote

import com.forge.studio.data.remote.github.GitHubRetrofitService
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier

/**
 * Custom [Dns] implementation that prefers IPv4 addresses, falls back to
 * standard [InetAddress.getAllByName] resolution if the primary lookup throws
 * [UnknownHostException] or returns no addresses, and falls back to DNS-over-HTTPS
 * (Google 8.8.8.8 and Cloudflare 1.1.1.1 JSON endpoints) when system DNS fails.
 */
class ResilientDns(
    private val primaryDns: Dns = Dns.SYSTEM,
    private val fallbackLookup: (String) -> List<InetAddress> = DEFAULT_SYSTEM_LOOKUP,
    private val dohClient: OkHttpClient? = null,
    private val dohEndpoints: List<String> = DEFAULT_DOH_ENDPOINTS
) : Dns {

    override fun lookup(hostname: String): List<InetAddress> {
        if (hostname.isBlank()) {
            throw UnknownHostException("Hostname must not be blank")
        }

        val resolved = try {
            primaryDns.lookup(hostname)
        } catch (primaryError: UnknownHostException) {
            return orderIpv4First(resolveWithFallback(hostname, primaryError))
        }

        if (resolved.isEmpty()) {
            val emptyError = UnknownHostException("Primary DNS returned no addresses for $hostname")
            return orderIpv4First(resolveWithFallback(hostname, emptyError))
        }

        return orderIpv4First(resolved)
    }

    private fun resolveWithFallback(
        hostname: String,
        primaryError: UnknownHostException
    ): List<InetAddress> {
        var fallbackError: UnknownHostException? = null
        val skipRedundantSystemLookup =
            primaryDns === Dns.SYSTEM && fallbackLookup === DEFAULT_SYSTEM_LOOKUP

        if (!skipRedundantSystemLookup) {
            val fallback = try {
                fallbackLookup(hostname)
            } catch (ex: UnknownHostException) {
                fallbackError = ex
                emptyList()
            } catch (unexpected: Exception) {
                fallbackError = UnknownHostException(
                    "Fallback DNS lookup failed for $hostname: ${unexpected.message}"
                ).apply {
                    initCause(unexpected)
                }
                emptyList()
            }

            if (fallback.isNotEmpty()) {
                return fallback
            }
        }

        val systemError = fallbackError ?: if (skipRedundantSystemLookup) {
            primaryError
        } else {
            UnknownHostException("Fallback DNS returned no addresses for $hostname")
        }

        val dohFailure = try {
            val dohAddresses = resolveViaDoh(hostname)
            if (dohAddresses.isNotEmpty()) {
                return dohAddresses
            }
            UnknownHostException("DoH returned no IPv4 addresses for $hostname")
        } catch (ex: UnknownHostException) {
            ex
        } catch (unexpected: Exception) {
            UnknownHostException("DoH lookup failed for $hostname: ${unexpected.message}").apply {
                initCause(unexpected)
            }
        }

        if (systemError !== primaryError) {
            systemError.addSuppressed(primaryError)
        }
        if (dohFailure !== systemError && dohFailure !== primaryError) {
            systemError.addSuppressed(dohFailure)
        }
        throw systemError
    }

    private fun resolveViaDoh(hostname: String): List<InetAddress> {
        val client = dohClient ?: defaultDohClient
        val endpointErrors = mutableListOf<Throwable>()

        for (endpoint in dohEndpoints) {
            try {
                val url = endpoint.toHttpUrl().newBuilder()
                    .addQueryParameter("name", hostname)
                    .addQueryParameter("type", "A")
                    .build()

                val request = Request.Builder()
                    .url(url)
                    .header("Accept", DOH_ACCEPT_HEADER)
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("DoH endpoint $endpoint returned HTTP ${response.code}")
                    }
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) {
                        throw IOException("DoH endpoint $endpoint returned empty response")
                    }
                    val addresses = parseDohJsonAnswerIps(hostname, body)
                    if (addresses.isNotEmpty()) {
                        return addresses
                    }
                    endpointErrors += UnknownHostException(
                        "DoH endpoint $endpoint returned no IPv4 A records for $hostname"
                    )
                }
            } catch (ex: Exception) {
                endpointErrors += ex
            }
        }

        throw UnknownHostException("DoH resolution failed for $hostname").apply {
            endpointErrors.forEach { addSuppressed(it) }
        }
    }

    companion object {
        private const val DNS_RECORD_TYPE_A = 1
        const val GOOGLE_DOH_URL = "https://8.8.8.8/resolve"
        const val CLOUDFLARE_DOH_URL = "https://1.1.1.1/dns-query"
        const val DOH_ACCEPT_HEADER = "application/dns-json"

        val DEFAULT_DOH_ENDPOINTS = listOf(GOOGLE_DOH_URL, CLOUDFLARE_DOH_URL)

        private val DEFAULT_SYSTEM_LOOKUP: (String) -> List<InetAddress> = { hostname ->
            InetAddress.getAllByName(hostname).toList()
        }

        private val dohJson = Json {
            ignoreUnknownKeys = true
        }

        private val defaultHostnameVerifier: HostnameVerifier by lazy {
            OkHttpClient().hostnameVerifier
        }

        // Literal IP mapping avoids recursing into ResilientDns or failing when system DNS is dead.
        private val bootstrapDns: Dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = when (hostname) {
                "8.8.8.8", "dns.google" -> listOf(
                    InetAddress.getByAddress(hostname, byteArrayOf(8, 8, 8, 8))
                )
                "1.1.1.1", "cloudflare-dns.com" -> listOf(
                    InetAddress.getByAddress(hostname, byteArrayOf(1, 1, 1, 1))
                )
                else -> InetAddress.getAllByName(hostname).toList()
            }
        }

        val defaultDohClient: OkHttpClient by lazy {
            createBootstrapDohClient()
        }

        fun createBootstrapDohClient(): OkHttpClient {
            val verifier = defaultHostnameVerifier
            return OkHttpClient.Builder()
                .dns(bootstrapDns)
                .hostnameVerifier { hostname, session ->
                    when (hostname) {
                        "8.8.8.8" ->
                            verifier.verify("8.8.8.8", session) ||
                                verifier.verify("dns.google", session)
                        "1.1.1.1" ->
                            verifier.verify("1.1.1.1", session) ||
                                verifier.verify("cloudflare-dns.com", session)
                        else -> verifier.verify(hostname, session)
                    }
                }
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(true)
                .build()
        }

        internal fun parseDohJsonAnswerIps(hostname: String, jsonBody: String): List<InetAddress> {
            val root = dohJson.parseToJsonElement(jsonBody) as? JsonObject ?: return emptyList()
            val status = (root["Status"] as? JsonPrimitive)?.intOrNull
            if (status != null && status != 0) {
                return emptyList()
            }
            val answers = root["Answer"] as? JsonArray ?: return emptyList()
            val addresses = ArrayList<InetAddress>(answers.size)
            for (element in answers) {
                val record = element as? JsonObject ?: continue
                val recordType = (record["type"] as? JsonPrimitive)?.intOrNull
                if (recordType != null && recordType != DNS_RECORD_TYPE_A) {
                    continue
                }
                val data = (record["data"] as? JsonPrimitive)?.contentOrNull ?: continue
                val address = parseIpv4Address(hostname, data) ?: continue
                addresses.add(address)
            }
            return addresses.distinct()
        }

        internal fun parseIpv4Address(hostname: String, ipLiteral: String): InetAddress? {
            val trimmed = ipLiteral.trim()
            val parts = trimmed.split('.')
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for (i in 0 until 4) {
                val part = parts[i]
                if (part.isEmpty() || part.length > 3) return null
                if (part.length > 1 && part[0] == '0') return null
                for (ch in part) {
                    if (ch !in '0'..'9') return null
                }
                val octet = part.toIntOrNull() ?: return null
                if (octet !in 0..255) return null
                bytes[i] = octet.toByte()
            }
            return InetAddress.getByAddress(hostname, bytes)
        }

        fun orderIpv4First(addresses: List<InetAddress>): List<InetAddress> {
            if (addresses.size <= 1) return addresses
            val ipv4 = ArrayList<InetAddress>(addresses.size)
            val other = ArrayList<InetAddress>(addresses.size)
            for (address in addresses) {
                if (address is Inet4Address) {
                    ipv4.add(address)
                } else {
                    other.add(address)
                }
            }
            return ipv4 + other
        }
    }
}

object NetworkModule {

    const val GITHUB_API_BASE = "https://api.github.com"

    val resilientDns: Dns = ResilientDns()

    fun baseOkHttpBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        .dns(resilientDns)
        .retryOnConnectionFailure(true)

    val llmHttpClient: OkHttpClient by lazy {
        baseOkHttpBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    val gitHubApiClient: OkHttpClient by lazy {
        baseOkHttpBuilder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "ForgeStudio-Android/2.0")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    val downloadHttpClient: OkHttpClient by lazy {
        baseOkHttpBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    fun createGitHubRetrofitService(
        apiClient: OkHttpClient = gitHubApiClient,
        json: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    ): GitHubRetrofitService {
        val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        return Retrofit.Builder()
            .baseUrl("$GITHUB_API_BASE/")
            .client(apiClient)
            .addConverterFactory(json.asConverterFactory(jsonMediaType))
            .build()
            .create(GitHubRetrofitService::class.java)
    }
}
