package com.purecopy.reader.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * High-speed mobile-friendly DNS resolver:
 * 1. In-memory TTL cache (5 minutes) eliminates repeated DNS stalls.
 * 2. Prioritizes IPv4 ahead of IPv6 to avoid China 5G/Wi-Fi IPv6 blackhole hangs.
 * 3. Optional DoH (DNSPod + AliDNS JSON API) bypasses ISP DNS pollution when direct-connecting.
 */
class SmartDns(
    private val dohEnabledProvider: () -> Boolean,
) : Dns {

    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val json = Json { ignoreUnknownKeys = true }

    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(2500, TimeUnit.MILLISECONDS)
            .build()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        // Avoid recursion for DoH bootstrap domains or raw IPs
        if (hostname in DOH_HOSTS || isIpLiteral(hostname)) {
            return prioritizeIpv4(Dns.SYSTEM.lookup(hostname))
        }

        val now = System.currentTimeMillis()
        cache[hostname]?.takeIf { it.expiresAtMs > now && it.addresses.isNotEmpty() }?.let {
            return it.addresses
        }

        val resolved = if (dohEnabledProvider()) {
            resolveViaDoh(hostname).ifEmpty {
                runCatching { Dns.SYSTEM.lookup(hostname) }.getOrDefault(emptyList())
            }
        } else {
            // Fast path: system DNS (<5ms); only fall back to DoH if system DNS fails to resolve
            runCatching { Dns.SYSTEM.lookup(hostname) }.getOrDefault(emptyList())
                .ifEmpty { resolveViaDoh(hostname) }
        }

        val ordered = prioritizeIpv4(resolved)
        if (ordered.isEmpty()) {
            throw UnknownHostException("Unable to resolve host: $hostname")
        }
        cache[hostname] = CacheEntry(ordered, now + CACHE_TTL_MS)
        return ordered
    }

    fun clearCache() {
        cache.clear()
    }

    private fun resolveViaDoh(hostname: String): List<InetAddress> {
        for (endpoint in DOH_ENDPOINTS) {
            val url = "$endpoint?name=$hostname&type=A"
            val result = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/dns-json")
                    .get()
                    .build()
                dohClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val body = resp.body?.string().orEmpty()
                    parseDohIpv4Answers(body)
                }
            }.getOrDefault(emptyList())
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }

    internal fun parseDohIpv4Answers(rawJson: String): List<InetAddress> {
        if (rawJson.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val answers = root["Answer"] as? JsonArray ?: return emptyList()
        return answers.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val type = (obj["type"] as? JsonPrimitive)?.intOrNull
            val data = (obj["data"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (type == 1 && isIpv4Literal(data)) {
                runCatching { InetAddress.getByName(data) }.getOrNull()
            } else {
                null
            }
        }
    }

    private fun prioritizeIpv4(list: List<InetAddress>): List<InetAddress> {
        if (list.size <= 1) return list
        val ipv4 = list.filterIsInstance<Inet4Address>()
        val others = list.filter { it !is Inet4Address }
        return ipv4 + others
    }

    private fun isIpLiteral(host: String): Boolean = isIpv4Literal(host) || host.contains(':')

    private fun isIpv4Literal(text: String): Boolean {
        val parts = text.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }

    companion object {
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
        private val DOH_HOSTS = setOf("doh.pub", "dns.alidns.com")
        private val DOH_ENDPOINTS = listOf(
            "https://doh.pub/resolve",
            "https://dns.alidns.com/resolve",
        )
    }
}
