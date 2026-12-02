package com.purecopy.reader.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class NodeTestResult(
    val host: String,
    val reachable: Boolean,
    val latencyMs: Long,
    val statusCode: Int = 0,
    val error: String = "",
)

@Singleton
class NodeSpeedTester @Inject constructor(
    private val clientManager: NetworkClientManager,
) {
    suspend fun testHosts(hosts: List<String>): List<NodeTestResult> = coroutineScope {
        val probeClient = clientManager.apiClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()

        hosts.distinct()
            .filter { it.isNotBlank() }
            .map { host ->
                async(Dispatchers.IO) {
                    probeSingle(probeClient, host)
                }
            }
            .awaitAll()
            .sortedWith(compareBy<NodeTestResult> { !it.reachable }.thenBy { it.latencyMs })
    }

    private suspend fun probeSingle(
        client: okhttp3.OkHttpClient,
        host: String,
    ): NodeTestResult = withContext(Dispatchers.IO) {
        val cleanHost = host.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
        val isHot = cleanHost in CopyMangaDefaults.HOT_MANGA_HOSTS
        val probeUrl = if (isHot) {
            "https://$cleanHost/api/v3/h5/discoverIndex/freeComic?platform=3"
        } else {
            "https://$cleanHost/api/v3/system/appVersion/last?platform=3"
        }
        val activeClient = if (isHot) {
            clientManager.hotClient.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
        } else {
            client
        }
        val start = System.nanoTime()
        runCatching {
            val req = Request.Builder().url(probeUrl).get().build()
            activeClient.newCall(req).execute().use { resp ->
                val elapsed = (System.nanoTime() - start) / 1_000_000L
                val ok = resp.code in 200..499
                NodeTestResult(
                    host = cleanHost,
                    reachable = ok,
                    latencyMs = elapsed,
                    statusCode = resp.code,
                )
            }
        }.getOrElse { err ->
            val elapsed = (System.nanoTime() - start) / 1_000_000L
            NodeTestResult(
                host = cleanHost,
                reachable = false,
                latencyMs = elapsed,
                error = err.localizedMessage ?: err.javaClass.simpleName,
            )
        }
    }
}
