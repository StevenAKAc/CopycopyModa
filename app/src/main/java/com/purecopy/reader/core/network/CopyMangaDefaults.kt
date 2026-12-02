package com.purecopy.reader.core.network

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object CopyMangaDefaults {
    const val DEFAULT_API_HOST = "api.copy202601.com"
    const val DEFAULT_WEB_HOST = "copy4000.com"
    const val DEFAULT_APP_VERSION = "3.1.1"
    const val DEFAULT_VERSION_CODE = "85"

    val DEAD_LEGACY_HOSTS = setOf(
        "api.2025copy.com",
        "api.copymanga.site",
        "api.copymanga.tv",
    )

    /**
     * High-speed manga mirror routes (shared CopyManga catalog, direct ~450ms JSON for
     * manga home banners, detail, chapters, and pages without risk-control/web fallback).
     */
    val HOT_MANGA_HOSTS = listOf(
        "mapi.hotmangasd.com",
        "mapi.fgjfghkkcenter.club",
        "mapi.hotmangasf.com",
        "mapi.fgjfghkk.club",
        "mapi.elfgjfghkk.club",
        "mapi.hotmangasg.com",
    )

    val PRESET_API_HOSTS = listOf(
        "api.copy202601.com",
        "api.copy2000.online",
        "api.2026copy.com",
        "api.mangacopy.com",
        "api.copy-manga.com",
    )

    val PRESET_WEB_HOSTS = listOf(
        "copy4000.com",
        "copy5000.com",
        "www.2026copy.com",
        "www.mangacopy.com",
    )

    val AD_BLOCK_HOST_KEYWORDS = listOf(
        "doubleclick",
        "googlesyndication",
        "googleadservices",
        "adservice",
        "ads.",
        "ad.",
        "hm.baidu.com",
        "cnzz.com",
        "umeng.com",
        "popads",
        "exoclick",
        "juicyads",
        "trafficjunky",
        "histats",
        "googletagmanager",
        "google-analytics",
    )

    private val utc8DateFormatter = DateTimeFormatter.ofPattern("yyyy.MM.dd")

    fun utc8DateString(nowEpochMillis: Long = System.currentTimeMillis()): String {
        return Instant.ofEpochMilli(nowEpochMillis)
            .atOffset(ZoneOffset.ofHours(8))
            .format(utc8DateFormatter)
    }

    fun hmacSha256Hex(key: String, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun md5Hex(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        return md.digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun buildOptionalSignatureHeaders(
        authKey: String,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): Map<String, String> {
        val trimmed = authKey.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val ts = nowEpochSeconds.toString()
        return mapOf(
            "x-auth-timestamp" to ts,
            "x-auth-signature" to hmacSha256Hex(trimmed, ts),
            "umstring" to md5Hex(trimmed),
        )
    }

    fun decryptCopyWebAes(raw: String, key: String): String {
        require(key.toByteArray(Charsets.UTF_8).size == 16) { "Invalid AES key length" }
        require(raw.length > 16) { "Invalid AES payload" }
        val ivBytes = raw.substring(0, 16).toByteArray(Charsets.UTF_8)
        val hex = raw.substring(16)
        require(hex.length % 2 == 0) { "Invalid hex ciphertext" }
        val cipherBytes = ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(ivBytes),
        )
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }
}
