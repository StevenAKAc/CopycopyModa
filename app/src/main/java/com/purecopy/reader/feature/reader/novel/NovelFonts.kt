package com.purecopy.reader.feature.reader.novel

import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/**
 * 小说正文字重。
 *
 * 之前直接用 Compose 的 `FontWeight(600/700)` 并不可靠：中文字形走的是系统 CJK 回退字体，
 * 很多机型上它只提供 Regular / Bold 两档，400 以外的中间值会被吸附回 400。
 *
 * 现在直接用系统 **可变字体** 按数值字重构造 Typeface（API 28+），低版本退回命名家族。
 * 档位刻意跳过 700：以小米 HyperOS 的 MiSans 可变字体为例，系统 fonts.xml 的映射是
 * 300→250、400→330、500→380、600→450、**700→450（与 600 相同）**、800→520、900→630、950→700。
 * 所以「500 标准」与「700 加粗」实际只差 380→450，几乎看不出区别；
 * 改用 300 / 500 / 800 / 950 后实际落在 250 / 380 / 520 / 700，四档间距明显拉开。
 */
object NovelFonts {

    data class Option(val weight: Int, val label: String)

    /** 四档：细 300 / 标准 500 / 加粗 800 / 特粗 950。默认「标准」= Medium，比系统 Regular 更实。 */
    val options = listOf(
        Option(300, "细"),
        Option(500, "标准"),
        Option(800, "加粗"),
        Option(950, "特粗"),
    )

    const val DEFAULT_WEIGHT = 500

    /** 把历史值（300/400/500/600/700/900 等）归到四档之一：400→500，600/700→800，900→950。 */
    fun normalize(raw: Int): Int = when {
        raw <= 350 -> 300
        raw < 600 -> 500
        raw < 850 -> 800
        else -> 950
    }

    fun family(weight: Int, useSerif: Boolean, customFontPath: String): FontFamily =
        FontFamily(typeface(weight, useSerif, customFontPath))

    fun typeface(weight: Int, useSerif: Boolean, customFontPath: String): Typeface {
        val w = normalize(weight)

        // 自定义字体文件：只能原样用；加粗档用系统合成粗体
        val file = customFontPath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (file != null && file.exists()) {
            val base = runCatching { Typeface.createFromFile(file) }.getOrNull()
            if (base != null) {
                return if (w >= 700) runCatching { Typeface.create(base, Typeface.BOLD) }.getOrDefault(base) else base
            }
        }

        val familyName = if (useSerif) "serif" else "sans-serif"

        // API 28+：系统字体通常是可变字体，按数值字重取实例，才能拿到 800 / 950 这些命名别名里没有的档
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val typed = runCatching {
                val base = Typeface.create(familyName, Typeface.NORMAL)
                Typeface.create(base, w, false)
            }.getOrNull()
            if (typed != null) return typed
        }

        // 低版本兜底：命名家族（sans-serif-light / medium / black 是系统别名）
        if (useSerif) {
            return when {
                w >= 900 -> runCatching { Typeface.create("serif-black", Typeface.NORMAL) }
                    .getOrDefault(Typeface.create("serif", Typeface.BOLD))
                w >= 700 -> Typeface.create("serif", Typeface.BOLD)
                else -> Typeface.create("serif", Typeface.NORMAL)
            }
        }
        return when (w) {
            300 -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            500 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            800 -> Typeface.create("sans-serif", Typeface.BOLD)
            else -> runCatching { Typeface.create("sans-serif-black", Typeface.NORMAL) }
                .getOrDefault(Typeface.create("sans-serif", Typeface.BOLD))
        }
    }
}
