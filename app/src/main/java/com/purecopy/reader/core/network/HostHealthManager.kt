package com.purecopy.reader.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks per-host health with circuit-breaker cooldowns and parallel Happy-Eyeballs racing
 * so the app immediately locks onto the fastest reachable CopyManga node instead of
 * waiting serially on blocked or timed-out mirrors.
 */
@Singleton
class HostHealthManager @Inject constructor() {

    private val failedUntilMs = ConcurrentHashMap<String, Long>()
    private val lastLatencyMs = ConcurrentHashMap<String, Long>()

    @Volatile
    private var verifiedFastHost: String? = null

    @Volatile
    private var verifiedAtMs: Long = 0L

    private val raceMutex = Mutex()

    fun markHealthy(host: String, latencyMs: Long = 0L) {
        failedUntilMs.remove(host)
        if (latencyMs > 0L) lastLatencyMs[host] = latencyMs
        verifiedFastHost = host
        verifiedAtMs = System.currentTimeMillis()
    }

    fun markFailed(host: String) {
        failedUntilMs[host] = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
        if (verifiedFastHost == host) {
            verifiedFastHost = null
        }
    }

    fun reset() {
        failedUntilMs.clear()
        lastLatencyMs.clear()
        verifiedFastHost = null
        verifiedAtMs = 0L
    }

    fun isInCooldown(host: String): Boolean {
        val until = failedUntilMs[host] ?: return false
        return System.currentTimeMillis() < until
    }

    fun orderedCandidates(primaryHost: String, presets: List<String>): List<String> {
        val all = (listOfNotNull(verifiedFastHost, primaryHost) + presets)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        val healthy = all.filterNot { isInCooldown(it) }
            .sortedBy { lastLatencyMs[it] ?: Long.MAX_VALUE }
        val cooledDown = all.filter { isInCooldown(it) }
        return healthy + cooledDown
    }

    /**
     * Returns an already-verified fast host immediately, or races all candidate hosts in parallel
     * (first reachable host wins and cancels slower probes).
     */
    suspend fun ensureBestApiHost(
        primaryHost: String,
        presets: List<String>,
        baseClient: OkHttpClient,
    ): String {
        val now = System.currentTimeMillis()
        val cached = verifiedFastHost
        if (cached != null && !isInCooldown(cached) && now - verifiedAtMs < VERIFIED_TTL_MS) {
            return cached
        }

        return raceMutex.withLock {
            val recheck = verifiedFastHost
            if (recheck != null && !isInCooldown(recheck) && System.currentTimeMillis() - verifiedAtMs < VERIFIED_TTL_MS) {
                return@withLock recheck
            }

            val candidates = orderedCandidates(primaryHost, presets)
            if (candidates.size <= 1) return@withLock candidates.firstOrNull() ?: primaryHost

            val probeClient = baseClient.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.SECONDS)
                .build()

            val winner = raceHosts(candidates, probeClient)
            winner ?: candidates.first()
        }
    }

    private suspend fun raceHosts(
        hosts: List<String>,
        client: OkHttpClient,
    ): String? = withContext(Dispatchers.IO) {
        val winner = CompletableDeferred<String?>()
        val remaining = AtomicInteger(hosts.size)

        coroutineScope {
            val jobs = hosts.map { host ->
                launch {
                    val start = System.nanoTime()
                    val call = client.newCall(
                        Request.Builder()
                            .url("https://$host/api/v3/system/appVersion/last?platform=3")
                            .get()
                            .build()
                    )
                    try {
                        call.execute().use { resp ->
                            val ok = resp.isSuccessful && resp.body?.string()?.contains("\"code\"") == true
                            if (ok) {
                                val ms = (System.nanoTime() - start) / 1_000_000L
                                markHealthy(host, ms)
                                winner.complete(host)
                            } else {
                                markFailed(host)
                            }
                        }
                    } catch (_: Throwable) {
                        markFailed(host)
                    } finally {
                        if (remaining.decrementAndGet() == 0 && !winner.isCompleted) {
                            winner.complete(null)
                        }
                    }
                }
            }

            val result = winner.await()
            jobs.forEach { it.cancel() }
            result
        }
    }

    companion object {
        private const val FAILURE_COOLDOWN_MS = 2 * 60 * 1000L
        private const val VERIFIED_TTL_MS = 10 * 60 * 1000L
    }
}
