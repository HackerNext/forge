package com.forge.studio.data.remote

import com.forge.studio.data.remote.github.GitHubRetrofitService
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Custom [Dns] implementation that prefers IPv4 addresses and falls back to
 * standard [InetAddress.getAllByName] resolution if the primary lookup throws
 * [UnknownHostException] or returns no addresses.
 */
class ResilientDns(
    private val primaryDns: Dns = Dns.SYSTEM,
    private val fallbackLookup: (String) -> List<InetAddress> = { hostname ->
        InetAddress.getAllByName(hostname).toList()
    }
) : Dns {

    override fun lookup(hostname: String): List<InetAddress> {
        if (hostname.isBlank()) {
            throw UnknownHostException("Hostname must not be blank")
        }

        val resolved = try {
            primaryDns.lookup(hostname)
        } catch (primaryError: UnknownHostException) {
            resolveWithFallback(hostname, primaryError)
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
        val fallback = try {
            fallbackLookup(hostname)
        } catch (fallbackError: UnknownHostException) {
            fallbackError.addSuppressed(primaryError)
            throw fallbackError
        } catch (unexpected: Exception) {
            throw UnknownHostException("Fallback DNS lookup failed for $hostname: ${unexpected.message}").apply {
                initCause(unexpected)
                addSuppressed(primaryError)
            }
        }

        if (fallback.isEmpty()) {
            throw primaryError
        }
        return fallback
    }

    companion object {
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
