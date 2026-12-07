package com.purecopy.reader.source.copymanga

import java.util.concurrent.ConcurrentHashMap

/**
 * 封面地址备忘（issue：详情页封面空白）。
 *
 * 拷贝漫画的列表/榜单/搜索接口几乎总会带上 `cover`，而详情接口在部分情况下
 * （`/api/v3/comic2/...` 返回 `results:null`、只能退回网页解析时）拿不到封面，
 * 就导致详情页左侧出现空白。这里在解析列表时顺手记下 pathWord -> cover，
 * 详情解析不到时直接复用，避免额外请求，也不增加包体。
 */
internal object CoverMemo {
    /** 只做「最近浏览过的作品」的兜底，超过上限就整体清空，避免长期占用内存。 */
    private const val MAX_ENTRIES = 2000
    private val cache = ConcurrentHashMap<String, String>(64)

    fun put(pathWord: String, cover: String) {
        if (pathWord.isBlank() || cover.isBlank()) return
        if (cache.size >= MAX_ENTRIES) cache.clear()
        cache[pathWord] = cover
    }

    fun get(pathWord: String): String = cache[pathWord].orEmpty()
}
