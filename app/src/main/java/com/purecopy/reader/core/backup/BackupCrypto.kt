package com.purecopy.reader.core.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
internal data class EncryptedBackupEnvelope(
    val format: String = BackupCrypto.FORMAT,
    val version: Int = BackupCrypto.FORMAT_VERSION,
    val algorithm: String = BackupCrypto.ALGORITHM,
    val iv: String,
    val data: String,
)

/**
 * 备份文件加密（应用级 AES-256-GCM）。
 *
 * - 明文备份导出/上传可选择加密：写出的仍是 JSON 外壳，但真实内容全部在密文里，
 *   其它软件拿到的只有 format/version/algorithm/iv/data，无法读取书目与阅读记录；
 * - 密钥固定派生自本应用内置材料，因此普通版 / 墨水屏版 / 新设备都可直接自动识别解密，
 *   迁移不需要额外输入口令；导入时自动判断明文或密文，旧备份继续兼容；
 * - 每次导出使用新的随机 12 字节 IV，同一份数据两次加密的密文不同；
 * - 使用 GCM 认证标签，任何篡改都会在解密时被发现。
 */
internal object BackupCrypto {

    const val FORMAT = "copycopymoda-encrypted"
    const val FORMAT_VERSION = 1
    const val ALGORITHM = "AES-256-GCM"

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val IV_BYTES = 12
    private const val AAD = "CopycopyModa.Backup.v1"

    // 应用级密钥材料（不是用户口令；仅用于防止备份文件在本应用之外被直接读取/解析）
    private const val KEY_MATERIAL = "CopycopyModa|BackupCrypto|v1|AES-256-GCM|7c41f0b8c2de4a91a6d9e3f54bb8c027"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val key: SecretKeySpec by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(KEY_MATERIAL.toByteArray(Charsets.UTF_8))
        SecretKeySpec(digest, "AES")
    }

    fun encrypt(plainText: String): String {
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder().withoutPadding()
        val envelope = EncryptedBackupEnvelope(
            iv = encoder.encodeToString(iv),
            data = encoder.encodeToString(encrypted),
        )
        return json.encodeToString(EncryptedBackupEnvelope.serializer(), envelope)
    }

    /** 自动识别：明文原样返回；加密外壳则校验并解密。 */
    fun decryptIfNeeded(raw: String): String {
        val trimmed = raw.trim()
        if (!looksEncrypted(trimmed)) return raw
        val env = runCatching { json.decodeFromString<EncryptedBackupEnvelope>(trimmed) }.getOrNull()
            ?: throw IllegalArgumentException("加密备份文件格式损坏")
        if (env.format != FORMAT) return raw
        if (env.version != FORMAT_VERSION) {
            throw IllegalArgumentException("不支持的加密备份版本：${env.version}")
        }
        if (env.algorithm != ALGORITHM) {
            throw IllegalArgumentException("不支持的加密算法：${env.algorithm}")
        }
        return try {
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(env.iv)
            val data = decoder.decode(env.data)
            if (iv.size != IV_BYTES) throw IllegalArgumentException("加密备份 IV 长度异常")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            throw IllegalArgumentException("加密备份解密失败：文件损坏或不是本应用生成的备份", e)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("加密备份解密失败：文件损坏或不是本应用生成的备份", e)
        }
    }

    fun isEncrypted(raw: String): Boolean = looksEncrypted(raw.trim())

    private fun looksEncrypted(trimmed: String): Boolean =
        trimmed.startsWith("{") && trimmed.contains("\"format\"") && trimmed.contains(FORMAT)
}
