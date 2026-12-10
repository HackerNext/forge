package com.forge.studio

import com.forge.studio.data.remote.NetworkModule
import com.forge.studio.data.remote.ResilientDns
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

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
            fallbackLookup = { fail("Fallback should not be called when primary succeeds"); emptyList() }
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
            fallbackLookup = { listOf(v6, v4) }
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
            fallbackLookup = { listOf(v4) }
        )

        assertEquals(listOf(v4), dns.lookup(host))
    }

    @Test
    fun `rethrows UnknownHostException with suppressed primary cause when fallback also fails`() {
        val host = "generativelanguage.googleapis.com"
        val primaryError = UnknownHostException("Primary failed")
        val fallbackError = UnknownHostException("Fallback failed")

        val dns = ResilientDns(
            primaryDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    throw primaryError
                }
            },
            fallbackLookup = { throw fallbackError }
        )

        try {
            dns.lookup(host)
            fail("Expected UnknownHostException")
        } catch (ex: UnknownHostException) {
            assertEquals("Fallback failed", ex.message)
            assertTrue(ex.suppressed.any { it === primaryError })
        }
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
