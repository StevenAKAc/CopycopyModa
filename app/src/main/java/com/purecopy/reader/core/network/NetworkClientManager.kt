package com.purecopy.reader.core.network

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.datastore.AppSettings
import com.purecopy.reader.core.datastore.ProxyMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

@Singleton
class NetworkClientManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: AppPreferencesRepository,
    private val hostHealth: HostHealthManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var currentSettings: AppSettings = AppSettings()
        private set

    private val smartDns = SmartDns {
        currentSettings.enableSmartDoh && currentSettings.proxyMode == ProxyMode.NONE
    }

    // Shared high-concurrency connection pool & dispatcher so TCP/TLS/HTTP2 connections stay warm
    private val sharedPool = ConnectionPool(16, 5, TimeUnit.MINUTES)
    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 24
    }
    private val apiDiskCache: Cache by lazy {
        Cache(File(context.cacheDir, "http_api_cache"), 30L * 1024L * 1024L)
    }

    private val webCookieStore = ConcurrentHashMap<String, List<Cookie>>()
    private val webCookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isNotEmpty()) webCookieStore[url.host] = cookies
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            webCookieStore[url.host].orEmpty()
    }

    @Volatile
    var apiClient: OkHttpClient = buildApiClient(currentSettings)
        private set

    /**
     * Ultra-fast manga mirror client (HOT / 热辣 channel, shared CopyManga catalog).
     * Returns direct JSON in ~450ms for manga home banners, detail, chapters, and pages.
     */
    @Volatile
    var hotClient: OkHttpClient = buildHotClient(currentSettings)
        private set

    /**
     * Separate high-concurrency CDN client for manga images and novel TXT files.
     * Deliberately strips Authorization / cookies so credentials never leak to third-party CDNs.
     */
    @Volatile
    var contentClient: OkHttpClient = buildContentClient(currentSettings)
        private set

    /**
     * Pooled long-lived client for CopyManga web pages, login, and WebDAV.
     * Reuses TCP/TLS/HTTP2 connections and cookies instead of creating a new client per call.
     */
    @Volatile
    var webClient: OkHttpClient = buildWebClient(currentSettings)
        private set

    val imageClient: OkHttpClient
        get() = contentClient

    init {
        scope.launch {
            prefs.ensureDeviceId()
            prefs.settings
                .distinctUntilChangedBy { s ->
                    listOf(
                        s.apiHost,
                        s.webHost,
                        s.cdnRegion,
                        s.appVersion,
                        s.versionCode,
                        s.optionalAuthKey,
                        s.proxyMode,
                        s.proxyHost,
                        s.proxyPort,
                        s.allowInsecureTls,
                        s.enableSmartDoh,
                        s.copyToken,
                        s.deviceId,
                    )
                }
                .collect { updated ->
                    val netChanged = updated.proxyMode != currentSettings.proxyMode ||
                        updated.proxyHost != currentSettings.proxyHost ||
                        updated.proxyPort != currentSettings.proxyPort ||
                        updated.allowInsecureTls != currentSettings.allowInsecureTls ||
                        updated.enableSmartDoh != currentSettings.enableSmartDoh ||
                        updated.apiHost != currentSettings.apiHost
                    currentSettings = updated
                    if (netChanged) {
                        smartDns.clearCache()
                        hostHealth.reset()
                    }
                    rebuildClients(updated)
                }
        }
    }

    /** 网络工具箱保存设置后立即生效：重建客户端并清理路由/DNS 缓存。 */
    fun applySettingsImmediately(updated: AppSettings) {
        currentSettings = updated
        smartDns.clearCache()
        hostHealth.reset()
        rebuildClients(updated)
    }

    private fun rebuildClients(settings: AppSettings) {
        apiClient = buildApiClient(settings)
        hotClient = buildHotClient(settings)
        contentClient = buildContentClient(settings)
        webClient = buildWebClient(settings)
    }

    private fun resolveProxy(settings: AppSettings): Proxy? {
        if (settings.proxyMode == ProxyMode.NONE || settings.proxyHost.isBlank()) return null
        val type = when (settings.proxyMode) {
            ProxyMode.HTTP -> Proxy.Type.HTTP
            ProxyMode.SOCKS5 -> Proxy.Type.SOCKS
            ProxyMode.NONE -> return null
        }
        return Proxy(type, InetSocketAddress(settings.proxyHost, settings.proxyPort))
    }

    private fun applyTlsIfRequested(builder: OkHttpClient.Builder, allowInsecure: Boolean) {
        if (!allowInsecure) return
        val trustAll = @SuppressLint("CustomX509TrustManager") object : X509TrustManager {
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustAll), SecureRandom())
        }
        builder.sslSocketFactory(sslContext.socketFactory, trustAll)
        builder.hostnameVerifier { _, _ -> true }
    }

    private fun buildBaseBuilder(
        settings: AppSettings,
        connectSec: Long,
        readSec: Long,
        callSec: Long,
    ): OkHttpClient.Builder {
        val builder = OkHttpClient.Builder()
            .connectionPool(sharedPool)
            .dispatcher(sharedDispatcher)
            .dns(smartDns)
            .connectTimeout(connectSec, TimeUnit.SECONDS)
            .readTimeout(readSec, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(callSec, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        resolveProxy(settings)?.let { builder.proxy(it) }
        applyTlsIfRequested(builder, settings.allowInsecureTls)
        return builder
    }

    private fun buildApiClient(settings: AppSettings): OkHttpClient {
        return buildBaseBuilder(settings, connectSec = 5, readSec = 10, callSec = 15)
            .cache(apiDiskCache)
            .addInterceptor(CopyApiHeaderInterceptor { currentSettings })
            .build()
    }

    private fun buildHotClient(settings: AppSettings): OkHttpClient {
        return buildBaseBuilder(settings, connectSec = 4, readSec = 9, callSec = 13)
            .cache(apiDiskCache)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("Accept", "application/json")
                    .header("platform", "3")
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 15; Pixel 8 Build/AP2A.240805.005; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.200 Mobile Safari/537.36",
                    )
                    .header("webp", "1")
                    .header("version", "2024.04.28")
                    .header("X-Requested-With", "com.manga2020.app")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    private fun buildContentClient(settings: AppSettings): OkHttpClient {
        return buildBaseBuilder(settings, connectSec = 7, readSec = 18, callSec = 25)
            .addInterceptor { chain ->
                val s = currentSettings
                val req = chain.request().newBuilder()
                    .header("User-Agent", "COPY/${s.appVersion}")
                    .header("Accept", "*/*")
                    .removeHeader("Authorization")
                    .removeHeader("Cookie")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    private fun buildWebClient(settings: AppSettings): OkHttpClient {
        return buildBaseBuilder(settings, connectSec = 6, readSec = 12, callSec = 18)
            .cookieJar(webCookieJar)
            .followRedirects(true)
            .build()
    }

    /**
     * Returns pooled client when using configured proxy; only builds a NO_PROXY child when direct-only is requested.
     */
    fun buildPlainClient(useProxy: Boolean = true): OkHttpClient {
        if (useProxy) return webClient
        return webClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .build()
    }

    private class CopyApiHeaderInterceptor(
        private val settingsProvider: () -> AppSettings,
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val s = settingsProvider()
            val original = chain.request()
            val builder = original.newBuilder()
                .header("User-Agent", "COPY/${s.appVersion}")
                .header("Accept", "application/json")
                .header("source", "copyApp")
                .header("platform", "3")
                .header("version", s.appVersion)
                .header("versioncode", s.versionCode)
                .header("region", s.cdnRegion.toString())
                .header("webp", "1")
                .header("Referer", "com.copymanga.app-${s.appVersion}")
                .header("dt", CopyMangaDefaults.utc8DateString())
                .header("deviceinfo", "${Build.MANUFACTURER}-${Build.MODEL}".take(40))

            if (s.deviceId.isNotBlank()) {
                builder.header("device", s.deviceId)
            }

            if (original.header("Authorization") == null) {
                val authVal = if (s.copyToken.isNotBlank()) "Token ${s.copyToken}" else "Token "
                builder.header("Authorization", authVal)
            }

            if (s.optionalAuthKey.isNotBlank()) {
                CopyMangaDefaults.buildOptionalSignatureHeaders(s.optionalAuthKey)
                    .forEach { (k, v) -> builder.header(k, v) }
            }

            return chain.proceed(builder.build())
        }
    }
}
