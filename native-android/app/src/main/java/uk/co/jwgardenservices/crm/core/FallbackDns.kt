package uk.co.jwgardenservices.crm.core

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * The phone's own address lookup first, then secure DNS over HTTPS (Cloudflare,
 * then Google) when it fails. Some Private DNS ad-blockers and network filters
 * refuse search and AI sites even though Chrome, which has its own secure DNS,
 * opens them; this does what Chrome does. Only the site name is looked up.
 */
object FallbackDns : Dns {

    private val bootstrap = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val cloudflare = DnsOverHttps.Builder()
        .client(bootstrap)
        .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
        .bootstrapDnsHosts(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("1.0.0.1"))
        .build()

    private val google = DnsOverHttps.Builder()
        .client(bootstrap)
        .url("https://dns.google/dns-query".toHttpUrl())
        .bootstrapDnsHosts(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("8.8.4.4"))
        .build()

    override fun lookup(hostname: String): List<InetAddress> {
        val failure = try {
            return Dns.SYSTEM.lookup(hostname)
        } catch (error: UnknownHostException) {
            error
        }
        for (resolver in listOf(cloudflare, google)) {
            try {
                val found = resolver.lookup(hostname)
                if (found.isNotEmpty()) return found
            } catch (_: Exception) {
                // Try the next one.
            }
        }
        throw failure
    }

    /** For the phone check: how [hostname] resolves, in words. */
    fun check(hostname: String): String {
        val system = runCatching { Dns.SYSTEM.lookup(hostname) }.isSuccess
        if (system) return "found"
        val secure = runCatching { lookup(hostname) }.isSuccess
        return if (secure) "phone's DNS refused it, secure DNS works" else "not found (offline, or blocked)"
    }
}
