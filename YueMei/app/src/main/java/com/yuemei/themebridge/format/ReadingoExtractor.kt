package com.yuemei.themebridge.format

import android.graphics.Bitmap
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.UnifiedTheme

/**
 * Readingo（阅读 Go）没有公开的主题导出格式，社区美化基本是「截图 + 背景图 + 字体」。
 * 这里从截图/预览图里做颜色量化，还原出背景、正文、主色、卡片色，再近似生成统一主题。
 */
object ReadingoExtractor {

    private data class Cluster(val color: Int, val count: Int)

    fun extract(bitmap: Bitmap, fallbackName: String, ctx: DecodeContext): UnifiedTheme {
        val w = 96
        val h = (bitmap.height.toFloat() * w / bitmap.width).toInt().coerceIn(1, 400)
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled != bitmap) scaled.recycle()
        return extractFromPixels(pixels, w, h, fallbackName, ctx)
    }

    /** 纯像素输入版本（不依赖 Bitmap，便于单元测试）。pixels 为 ARGB int 数组。 */
    fun extractFromPixels(pixels: IntArray, w: Int, h: Int, fallbackName: String, ctx: DecodeContext): UnifiedTheme {
        // 4bit/通道 量化分桶
        val buckets = HashMap<Int, LongArray>()
        for (p in pixels) {
            val a = (p ushr 24) and 0xFF
            if (a < 200) continue
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            val arr = buckets.getOrPut(key) { LongArray(4) }
            arr[0]++
            arr[1] += r.toLong()
            arr[2] += g.toLong()
            arr[3] += b.toLong()
        }
        val total = buckets.values.sumOf { it[0] }.coerceAtLeast(1)
        val clusters = buckets.values
            .map { a ->
                val n = a[0]
                Cluster(ColorUtils.rgb((a[1] / n).toInt(), (a[2] / n).toInt(), (a[3] / n).toInt()), n.toInt())
            }
            .sortedByDescending { it.count }
            .take(32)
        if (clusters.isEmpty()) {
            val fallback = ColorUtils.rgb(245, 242, 235)
            val light = ModeColors(primary = "#FF6750A4", background = ColorUtils.hex(fallback), onBackground = "#FF282624")
            val (l, d) = ColorUtils.complete(light, ModeColors())
            return UnifiedTheme(
                id = ctx.newId(), name = fallbackName, source = AppKind.READINGO, sourceFormat = "Readingo 截图取色",
                createdAt = ctx.now(), updatedAt = ctx.now(), light = l, dark = d,
                notes = listOf("图片中没有提取到有效颜色，已生成一套默认配色"),
            )
        }

        val bg = clusters[0].color
        val bgIsDark = ColorUtils.isDark(bg)

        fun isAccent(c: Cluster): Boolean =
            c.count >= total * 0.002 &&
                ColorUtils.saturation(c.color) >= 0.22f &&
                ColorUtils.distance(c.color, bg) >= 70

        val accents = clusters.filter(::isAccent).sortedWith(
            compareByDescending<Cluster> { ColorUtils.saturation(it.color) * 0.7f + (it.count.toFloat() / total) * 6f }
        )
        val primary = accents.firstOrNull()?.color
            ?: ColorUtils.mix(bg, if (bgIsDark) ColorUtils.rgb(208, 188, 255) else ColorUtils.rgb(103, 80, 164), 0.55f)
        val secondary = accents.drop(1).firstOrNull { ColorUtils.distance(it.color, primary) >= 60 }?.color
            ?: if (bgIsDark) ColorUtils.lighten(primary, 0.25f) else ColorUtils.darken(primary, 0.2f)

        // 正文色：与背景对比度 >= 4.5 且出现较多的颜色里挑对比最强的那个
        val textCandidate = clusters
            .filter { ColorUtils.contrast(it.color, bg) >= 4.5 && it.count >= total * 0.003 }
            .maxByOrNull { ColorUtils.contrast(it.color, bg) }
        val onBg = textCandidate?.color ?: ColorUtils.readableOn(bg)

        val mode = ModeColors(
            primary = ColorUtils.hex(primary),
            secondary = ColorUtils.hex(secondary),
            background = ColorUtils.hex(bg),
            surface = ColorUtils.hex(ColorUtils.mix(bg, onBg, 0.06f)),
            onBackground = ColorUtils.hex(onBg),
            onSurfaceVariant = ColorUtils.hex(ColorUtils.mix(onBg, bg, 0.32f)),
            outline = ColorUtils.hex(ColorUtils.mix(onBg, bg, 0.55f)),
            bottomBar = ColorUtils.hex(ColorUtils.mix(bg, onBg, 0.06f)),
        )
        val (light, dark) = if (bgIsDark) {
            ColorUtils.complete(ColorUtils.deriveFrom(mode, false), mode)
        } else {
            ColorUtils.complete(mode, ColorUtils.deriveFrom(mode, true))
        }
        val notes = listOf(
            "Readingo 没有公开的主题导出格式：本主题由截图/预览图自动取色还原，颜色为近似值，可在转换页切换日/夜预览确认",
            "如果 Readingo 美化主要靠背景图，建议同时保留原背景图；Readingo 字体需在目标软件里单独设置",
        )
        return UnifiedTheme(
            id = ctx.newId(), name = fallbackName, source = AppKind.READINGO, sourceFormat = "Readingo 截图取色",
            createdAt = ctx.now(), updatedAt = ctx.now(),
            light = light, dark = dark,
            reader = readerFromApp(light, dark),
            notes = notes,
        )
    }
}
