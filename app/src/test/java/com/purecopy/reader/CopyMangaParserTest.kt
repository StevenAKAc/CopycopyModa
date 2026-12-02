package com.purecopy.reader

import com.purecopy.reader.core.network.CopyMangaDefaults
import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.source.copymanga.CopyMangaParser
import com.purecopy.reader.source.copymanga.NovelTextParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class CopyMangaParserTest {

    @Test
    fun reordersMangaPagesUsingWordsArray() {
        val payload = """
            {
              "code": 200,
              "message": "请求成功",
              "results": {
                "chapter": {
                  "uuid": "chap-1",
                  "name": "第1話 開始",
                  "prev": null,
                  "next": "chap-2",
                  "is_long": false,
                  "contents": [
                    {"url": "https://cdn.example.com/p2.webp"},
                    {"url": "https://cdn.example.com/p0.webp"},
                    {"url": "https://cdn.example.com/p1.webp"}
                  ],
                  "words": [2, 0, 1]
                }
              }
            }
        """.trimIndent()

        val results = CopyMangaParser.unwrapResults(payload)
        val chapter = CopyMangaParser.parseMangaChapterDetail(results, t2s = true)

        assertEquals("第1话 开始", chapter.chapterName)
        assertEquals("chap-2", chapter.nextChapterId)
        assertEquals(3, chapter.pages.size)
        assertEquals("https://cdn.example.com/p0.webp", chapter.pages[0].imageUrl)
        assertEquals("https://cdn.example.com/p1.webp", chapter.pages[1].imageUrl)
        assertEquals("https://cdn.example.com/p2.webp", chapter.pages[2].imageUrl)
    }

    @Test
    fun parsesNovelVolumeAndDecodesTextAndIllustrations() {
        val payload = """
            {
              "code": 200,
              "results": {
                "is_lock": false,
                "volume": {
                  "id": "vol-1",
                  "name": "第一卷 序章",
                  "prev": null,
                  "next": "vol-2",
                  "txt_addr": "https://cdn.example.com/vol1.txt",
                  "txt_encoding": "gbk",
                  "contents": [
                    {"name": "彩頁插畫", "content_type": 2, "content": "https://cdn.example.com/ill1.webp"},
                    {"name": "第一章", "content_type": 1, "start_lines": 0, "end_lines": 2}
                  ]
                }
              }
            }
        """.trimIndent()

        val results = CopyMangaParser.unwrapResults(payload)
        val rawVol = CopyMangaParser.parseNovelVolumeDetail(results, t2s = true)
        assertFalse(rawVol.isLocked)
        assertEquals("gbk", rawVol.txtEncoding)
        assertEquals(2, rawVol.entries.size)

        val gbkBytes = "第一行&#65;正文\r\n第二行正文".toByteArray(Charset.forName("GB18030"))
        val decoded = NovelTextParser.decodeBytes(gbkBytes, rawVol.txtEncoding)
        val content = NovelTextParser.buildVolumeContent(
            volumeId = rawVol.volumeId,
            volumeName = rawVol.volumeName,
            prevVolumeId = rawVol.prevId,
            nextVolumeId = rawVol.nextId,
            rawText = decoded,
            entries = rawVol.entries,
            encoding = rawVol.txtEncoding,
        )

        assertTrue(content.blocks.any { it is NovelBlock.Illustration && it.imageUrl == "https://cdn.example.com/ill1.webp" })
        val paragraphs = content.blocks.filterIsInstance<NovelBlock.Paragraph>()
        assertEquals(2, paragraphs.size)
        assertEquals("第一行A正文", paragraphs[0].text)
        assertEquals("第二行正文", paragraphs[1].text)
    }

    @Test
    fun buildsOptionalSignatureHeadersDeterministically() {
        val headers = CopyMangaDefaults.buildOptionalSignatureHeaders(
            authKey = "test-secret-key",
            nowEpochSeconds = 1767081150L,
        )
        assertEquals("1767081150", headers["x-auth-timestamp"])
        assertEquals(64, headers["x-auth-signature"]?.length)
        assertEquals(32, headers["umstring"]?.length)
        assertTrue(CopyMangaDefaults.buildOptionalSignatureHeaders("").isEmpty())
    }

    @Test
    fun decryptsCopyMangaWebAesPayload() {
        val key = "0p0zzpvv.nmn.oop"
        val iv = "1234567890abcdef"
        val plain = """{"groups":{"default":{"count":1}}}"""
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
            javax.crypto.spec.IvParameterSpec(iv.toByteArray(Charsets.UTF_8)),
        )
        val hex = cipher.doFinal(plain.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        val decrypted = CopyMangaDefaults.decryptCopyWebAes(iv + hex, key)
        assertEquals(plain, decrypted)
    }

    @Test
    fun parsesDohIpv4AndTracksHostHealthCooldown() {
        val dns = com.purecopy.reader.core.network.SmartDns { true }
        val sample = """{"Status":0,"Answer":[{"name":"api.2026copy.com.","type":1,"TTL":180,"data":"1.2.3.4"},{"name":"api.2026copy.com.","type":5,"data":"cname.example.com"}]}"""
        val ips = dns.parseDohIpv4Answers(sample)
        assertEquals(1, ips.size)
        assertEquals("1.2.3.4", ips.first().hostAddress)

        val health = com.purecopy.reader.core.network.HostHealthManager()
        health.markFailed("api.2026copy.com")
        health.markHealthy("api.copy2000.online", 120L)
        val ordered = health.orderedCandidates("api.2026copy.com", CopyMangaDefaults.PRESET_API_HOSTS)
        assertEquals("api.copy2000.online", ordered.first())
        assertEquals("api.2026copy.com", ordered.last())
    }
}
