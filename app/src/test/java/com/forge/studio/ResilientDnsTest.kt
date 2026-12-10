package com.forge.studio

import com.forge.studio.data.remote.NetworkModule
import com.forge.studio.data.remote.ResilientDns
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession

class ResilientDnsTest {

    private fun ipv4(host: String, lastOctet: Int): InetAddress =
        InetAddress.getByAddress(host, byteArrayOf(142.toByte(), 250.toByte(), 185.toByte(), lastOctet.toByte()))

    private fun ipv6(host: String): InetAddress =
        InetAddress.getByAddress(
            host,
            ByteArray(16) { idx ->
                when (idx) {
                    0 -> 0x26
                    1 -> 0x07
                    15 -> 0x01
                    else -> 0x00
                }
            }
        )

    private fun mockDohClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor { chain -> handler(chain.request()) }
            .build()

    private fun jsonResponse(request: Request, code: Int = 200, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/dns-json".toMediaType()))
            .build()

    @Test
    fun `primary lookup reorders IPv4 addresses before IPv6`() {
        val host = "generativelanguage.googleapis.com"
        val v6 = ipv6(host)
        val v4 = ipv4(host, 74)

        val dns = ResilientDns(
            primaryDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return listOf(v6, v4)
                }
            },
            fallbackLookup = { fail("Fallback should not be called when primary succeeds"); emptyList() },
            dohClient = mockDohClient { throw AssertionError("DoH should not be called when primary succeeds") }
        )

        val resolved = dns.lookup(host)
        assertEquals(2, resolved.size)
        assertTrue(resolved[0] is Inet4Address)
        assertTrue(resolved[1] is Inet6Address)
        assertEquals(v4, resolved[0])
        assertEquals(v6, resolved[1])
    }

    @Test
    fun `falls back to InetAddress lookup with IPv4-first ordering on UnknownHostException`() {
        val host = "generativelanguage.googleapis.com"
        val v6 = ipv6(host)
        val v4 = ipv4(host, 99)

        val dns = ResilientDns(
            primaryDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    throw UnknownHostException("Unable to resolve host \"$host\"")
                }
            },
            fallbackLookup = { listOf(v6, v4) },
            dohClient = mockDohClient { throw AssertionError("DoH should not be called when system fallback succeeds") }
        )

        val resolved = dns.lookup(host)
        assertEquals(listOf(v4, v6), resolved)
    }

    @Test
    fun `falls back when primary lookup returns empty address list`() {
        val host = "api.github.com"
        val v4 = ipv4(host, 12)

        val dns = ResilientDns(
            primaryDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return emptyList()
                }
            },
            fallbackLookup = { listOf(v4) },
            dohClient = mockDohClient { throw AssertionError("DoH should not be called when system fallback succeeds") }
        )

        assertEquals(listOf(v4), dns.lookup(host))
    }

    @Test
    fun `falls back to Google DoH JSON when InetAddress lookup throws UnknownHostException`() {
        val host = "api.github.com"
        val requestedUrls = mutableListOf<String>()
        val acceptHeaders = mutableListOf<String?>()

        val dns = ResilientDns(
            primaryDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    throw UnknownHostException("Primary system DNS unavailable")
                }
            },
            fallbackLookup = { throw UnknownHostException("InetAddress.getAllByName failed") },
            dohClient = mockDohClient { request ->
                requestedUrls += request.url.toString()
                acceptHeaders += request.header("Accept")
                jsonResponse(
                    request = request,
                    body = """
                        {
                          "Status": 0,
                          "TC": false,
                          "RD": true,
                          "RA": true,
                          "Question": [{"name": "api.github.com.", "type": 1}],
                          "Answer": [
                            {"name": "api.github.com.", "type": 5, "TTL": 120, "data": "github.map.fastly.net."},
                            {"name": "github.map.fastly.net.", "type": 1, "TTL": 42, "data": "140.82.114.6"},
                            {"name": "github.map.fastly.net.", "type": 1, "TTL": 42, "data": "140.82.114.5"}
                          ]
                        }
                    """.trimIndent()
                )
            }
        )

        val resolved = dns.lookup(host)
        assertEquals(listOf("https://8.8.8.8/resolve?name=api.github.com&type=A"), requestedUrls)
        assertEquals(listOf("application/dns-json"), acceptHeaders)
        assertEquals(2, resolved.size)
        assertTrue(resolved.all { it is Inet4Address })
        assertTrue(resolved.all { it.hostName == host })
        assertEquals(listOf("140.82.114.6", "140.82.114.5"), resolved.map { it.hostAddress })
    }

    @Test
    fun `falls back to Cloudflare DoH JSON when Google DoH fails`() {
        val host = "generativelanguage.googleapis.com"
        val queriedHosts = mutableListOf<String>()

        val dns = ResilientDns(
            primaryDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    throw UnknownHostException("Primary failed")
                }
            },
            fallbackLookup = { throw UnknownHostException("Mobile data DNS broken") },
            dohClient = mockDohClient { request ->
                queriedHosts += request.url.host
                assertEquals("application/dns-json", request.header("Accept"))
                when (request.url.host) {
                    "8.8.8.8" -> throw IOException("Google DoH blocked or timed out")
                    "1.1.1.1" -> {
                        assertEquals(
                            "https://1.1.1.1/dns-query?name=generativelanguage.googleapis.com&type=A",
                            request.url.toString()
                        )
                        jsonResponse(
                            request = request,
                            body = """
                                {
                                  "Status": 0,
                                  "Answer": [
                                    {"name": "generativelanguage.googleapis.com", "type": 1, "TTL": 60, "data": "142.250.185.74"}
                                  ]
                                }
                            """.trimIndent()
                        )
                    }
                    else -> throw AssertionError("Unexpected DoH host: ${request.url.host}")
                }
            }
        )

        val resolved = dns.lookup(host)
        assertEquals(listOf("8.8.8.8", "1.1.1.1"), queriedHosts)
        assertEquals(1, resolved.size)
        assertTrue(resolved[0] is Inet4Address)
        assertEquals("142.250.185.74", resolved[0].hostAddress)
        assertEquals(host, resolved[0].hostName)
    }

    @Test
    fun `falls back to Cloudflare DoH when Google DoH returns non-zero DNS status`() {
        val host = "api.github.com"
        val queriedHosts = mutableListOf<String>()

        val dns = ResilientDns(
            primaryDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    throw UnknownHostException("Primary failed")
                }
            },
            fallbackLookup = { throw UnknownHostException("System DNS broken") },
            dohClient = mockDohClient { request ->
                queriedHosts += request.url.host
                when (request.url.host) {
                    "8.8.8.8" -> jsonResponse(
                        request = request,
                        body = """{"Status": 2, "Answer": [{"type": 1, "data": "1.2.3.4"}]}"""
                    )
                    "1.1.1.1" -> jsonResponse(
                        request = request,
                        body = """{"Status": 0, "Answer": [{"type": 1, "data": "140.82.112.4"}]}"""
                    )
                    else -> throw AssertionError("Unexpected DoH host: ${request.url.host}")
                }
            }
        )

        val resolved = dns.lookup(host)
        assertEquals(listOf("8.8.8.8", "1.1.1.1"), queriedHosts)
        assertEquals(listOf("140.82.112.4"), resolved.map { it.hostAddress })
    }

    @Test
    fun `parseDohJsonAnswerIps filters non-A and malformed records and deduplicates IPv4 answers`() {
        val payload = """
            {
              "Status": 0,
              "Answer": [
                {"name": "example.com.", "type": 5, "data": "cdn.example.com."},
                {"name": "cdn.example.com.", "type": 28, "data": "2606:4700:4700::1111"},
                {"name": "cdn.example.com.", "type": 1, "data": "999.0.0.1"},
                {"name": "cdn.example.com.", "type": 1, "data": "not-an-ip"},
                {"name": "cdn.example.com.", "type": 1, "data": "93.184.216.34"},
                {"name": "cdn.example.com.", "type": 1, "data": "93.184.216.34"},
                {"name": "cdn.example.com.", "type": 1, "data": "93.184.216.35"}
              ]
            }
        """.trimIndent()

        val parsed = ResilientDns.parseDohJsonAnswerIps("example.com", payload)
        assertEquals(listOf("93.184.216.34", "93.184.216.35"), parsed.map { it.hostAddress })
        assertTrue(parsed.all { it is Inet4Address && it.hostName == "example.com" })
    }

    @Test
    fun `rethrows UnknownHostException with suppressed primary and DoH causes when fallback and DoH also fail`() {
        val host = "generativelanguage.googleapis.com"
        val primaryError = UnknownHostException("Primary failed")
        val fallbackError = UnknownHostException("Fallback failed")

        val dns = ResilientDns(
            primaryDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    throw primaryError
                }
            },
            fallbackLookup = { throw fallbackError },
            dohClient = mockDohClient { request ->
                jsonResponse(request = request, code = 503, body = "Service Unavailable")
            }
        )

        try {
            dns.lookup(host)
            fail("Expected UnknownHostException")
        } catch (ex: UnknownHostException) {
            assertEquals("Fallback failed", ex.message)
            assertTrue(ex.suppressed.any { it === primaryError })
            assertTrue(
                ex.suppressed.any {
                    it is UnknownHostException && it.message?.contains("DoH resolution failed") == true
                }
            )
        }
    }

    @Test
    fun `bootstrap DoH client configures local IP DNS, timeouts, and hostname verification`() {
        val client = ResilientDns.createBootstrapDohClient()

        assertFalse(client.dns is ResilientDns)
        assertEquals(listOf("8.8.8.8"), client.dns.lookup("8.8.8.8").map { it.hostAddress })
        assertEquals(listOf("1.1.1.1"), client.dns.lookup("1.1.1.1").map { it.hostAddress })
        assertEquals(listOf("8.8.8.8"), client.dns.lookup("dns.google").map { it.hostAddress })
        assertEquals(listOf("1.1.1.1"), client.dns.lookup("cloudflare-dns.com").map { it.hostAddress })
        assertTrue(client.retryOnConnectionFailure)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertEquals(5000, client.connectTimeoutMillis)
        assertEquals(5000, client.readTimeoutMillis)

        val unverifiedSession = Proxy.newProxyInstance(
            SSLSession::class.java.classLoader,
            arrayOf(SSLSession::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getPeerCertificates" -> throw SSLPeerUnverifiedException("No peer certificates")
                "isValid" -> false
                else -> null
            }
        } as SSLSession

        assertFalse(client.hostnameVerifier.verify("8.8.8.8", unverifiedSession))
        assertFalse(client.hostnameVerifier.verify("1.1.1.1", unverifiedSession))
    }

    @Test
    fun `NetworkModule clients enable retryOnConnectionFailure and ResilientDns`() {
        val clients = listOf(
            NetworkModule.llmHttpClient,
            NetworkModule.gitHubApiClient,
            NetworkModule.downloadHttpClient
        )
        clients.forEach { client ->
            assertTrue(client.retryOnConnectionFailure)
            assertTrue(client.dns is ResilientDns)
        }
    }
}
