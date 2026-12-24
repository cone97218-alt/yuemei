package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.ModeColors
import kotlin.math.abs
import kotlin.math.roundToInt

/** 颜色解析/归一化/派生工具（纯 Kotlin 实现，不依赖 android.graphics，方便单元测试）。 */
object ColorUtils {

    const val WHITE: Int = -0x1
    const val BLACK: Int = -0x1000000

    fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    /** 解析 #RGB / #RRGGBB / #AARRGGBB / 0xRRGGBB / "FFRRGGBB" / 十进制 int 字符串，失败返回 null。 */
    fun parse(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        var s = raw.trim()
        if (s.equals("null", true)) return null
        if (s.startsWith("rgb", true) && s.contains('(') && s.endsWith(')')) {
            val parts = s.substringAfter('(').removeSuffix(")").split(',', '/', ' ').filter { it.isNotBlank() }
            if (parts.size >= 3) {
                val r = parts[0].trimEnd('%').toFloatOrNull() ?: return null
                val g = parts[1].trimEnd('%').toFloatOrNull() ?: return null
                val b = parts[2].trimEnd('%').toFloatOrNull() ?: return null
                val a = parts.getOrNull(3)?.let { p ->
                    val v = p.trimEnd('%').toFloatOrNull() ?: return null
                    if (p.endsWith('%')) v / 100f * 255f else if (v <= 1f) v * 255f else v
                } ?: 255f
                return (a.roundToInt().coerceIn(0, 255) shl 24) or
                    (r.roundToInt().coerceIn(0, 255) shl 16) or
                    (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
            }
            return null
        }
        if (s.startsWith("0x", true)) s = s.substring(2)
        if (s.startsWith("#")) s = s.substring(1)
        // 纯十进制（有些软件把 color int 直接存成字符串，包括负数 ARGB）
        if (s.length in 7..12 && s.first() == '-' || (s.length in 7..10 && s.all { it.isDigit() })) {
            if (s.drop(1).let { rest -> rest.all { it.isDigit() } && rest.isNotEmpty() } || s.all { it.isDigit() }) {
                s.toLongOrNull()?.takeIf { it in Int.MIN_VALUE.toLong()..0xFFFFFFFFL }?.let { return it.toInt() }
            }
        }
        if (!s.all { it in "0123456789abcdefABCDEF" }) return null
        return when (s.length) {
            3 -> {
                val r = s[0].digitToInt(16) * 17
                val g = s[1].digitToInt(16) * 17
                val b = s[2].digitToInt(16) * 17
                rgb(r, g, b)
            }
            4 -> {
                val a = s[0].digitToInt(16) * 17
                val r = s[1].digitToInt(16) * 17
                val g = s[2].digitToInt(16) * 17
                val b = s[3].digitToInt(16) * 17
                (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            6 -> (0xFF shl 24) or s.toInt(16)
            8 -> s.toLong(16).toInt()
            else -> null
        }
    }

    fun hex(argb: Int): String = String.format("#%08X", argb)

    fun hexRgb(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

    fun normalize(raw: String?): String? = parse(raw)?.let { hex(it) }

    fun alphaPercent(argb: Int): Int = ((argb ushr 24) and 0xFF) * 100 / 255

    fun withAlpha(argb: Int, alphaPercent: Int): Int {
        val a = alphaPercent.coerceIn(0, 100) * 255 / 100
        return (a shl 24) or (argb and 0xFFFFFF)
    }

    fun luminance(argb: Int): Double {
        val r = ((argb shr 16) and 0xFF) / 255.0
        val g = ((argb shr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        fun lin(c: Double) = if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    fun contrast(a: Int, b: Int): Double {
        val l1 = luminance(a)
        val l2 = luminance(b)
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    fun isDark(argb: Int): Boolean = luminance(argb) < 0.4

    fun mix(a: Int, b: Int, t: Float): Int {
        val ar = (a shr 16) and 0xFF
        val ag = (a shr 8) and 0xFF
        val ab = a and 0xFF
        val br = (b shr 16) and 0xFF
        val bg = (b shr 8) and 0xFF
        val bb = b and 0xFF
        val r = (ar + (br - ar) * t).roundToInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * t).roundToInt().coerceIn(0, 255)
        val bl = (ab + (bb - ab) * t).roundToInt().coerceIn(0, 255)
        return rgb(r, g, bl)
    }

    fun lighten(argb: Int, t: Float): Int = mix(argb, WHITE, t)
    fun darken(argb: Int, t: Float): Int = mix(argb, BLACK, t)

    /** 给一套配色补全缺失字段，并派生另一模式。 */
    fun complete(lightIn: ModeColors, darkIn: ModeColors): Pair<ModeColors, ModeColors> {
        var light = fill(lightIn, isDarkMode = false)
        var dark = fill(darkIn, isDarkMode = true)
        if (lightIn.isEmpty() && !darkIn.isEmpty()) {
            light = deriveFrom(dark, false)
        }
        if (darkIn.isEmpty() && !lightIn.isEmpty()) {
            dark = deriveFrom(light, true)
        }
        return light to dark
    }

    private fun fill(c: ModeColors, isDarkMode: Boolean): ModeColors {
        val transparent = c.backgroundTransparent
        val bg = parse(c.background) ?: if (isDarkMode) rgb(18, 18, 20) else rgb(250, 248, 244)
        val onBg = parse(c.onBackground) ?: (if (isDark(bg)) rgb(232, 230, 226) else rgb(40, 38, 36))
        val primary = parse(c.primary) ?: (if (isDarkMode) rgb(208, 188, 255) else rgb(103, 80, 164))
        val surface = parse(c.surface) ?: if (transparent) {
            // 透明底主题：MD3 的表面色由主色色调板派生
            mix(primary, if (isDarkMode) rgb(22, 20, 20) else rgb(252, 249, 246), if (isDarkMode) 0.82f else 0.87f)
        } else mix(bg, onBg, if (isDarkMode) 0.08f else 0.05f)
        val secondary = parse(c.secondary) ?: primary
        val onVar = parse(c.onSurfaceVariant) ?: mix(onBg, bg, 0.35f)
        val outline = parse(c.outline) ?: mix(onBg, bg, 0.55f)
        val bottom = parse(c.bottomBar) ?: surface
        return ModeColors(
            primary = hex(primary),
            secondary = hex(secondary),
            background = hex(bg),
            surface = hex(surface),
            onBackground = hex(onBg),
            onSurfaceVariant = hex(onVar),
            outline = hex(outline),
            bottomBar = hex(bottom),
            shelf = parse(c.shelf)?.let { hex(it) },
            divider = parse(c.divider)?.let { hex(it) },
            inputBackground = parse(c.inputBackground)?.let { hex(it) },
            backgroundTransparent = transparent,
        )
    }

    /** 由一套配色派生另一模式。 */
    fun deriveFrom(src: ModeColors, toDark: Boolean): ModeColors {
        val bg = parse(src.background) ?: if (toDark) WHITE else BLACK
        val primary = parse(src.primary) ?: rgb(103, 80, 164)
        val secondary = parse(src.secondary) ?: primary
        return if (toDark) {
            val nbg = darken(mix(rgb(16, 16, 20), bg, 0.06f), 0.86f)
            val onBg = lighten(mix(primary, WHITE, 0.75f), 0.25f)
            ModeColors(
                primary = hex(lighten(primary, 0.28f)),
                secondary = hex(lighten(secondary, 0.28f)),
                background = hex(nbg),
                surface = hex(lighten(nbg, 0.07f)),
                onBackground = hex(onBg),
                onSurfaceVariant = hex(mix(onBg, nbg, 0.32f)),
                outline = hex(mix(onBg, nbg, 0.55f)),
                bottomBar = hex(lighten(nbg, 0.05f)),
                backgroundTransparent = src.backgroundTransparent,
            )
        } else {
            val nbg = lighten(mix(WHITE, bg, 0.08f), 0.84f)
            val onBg = darken(mix(primary, BLACK, 0.75f), 0.15f)
            ModeColors(
                primary = hex(darken(primary, 0.18f)),
                secondary = hex(darken(secondary, 0.18f)),
                background = hex(nbg),
                surface = hex(lighten(nbg, 0.04f)),
                onBackground = hex(onBg),
                onSurfaceVariant = hex(mix(onBg, nbg, 0.32f)),
                outline = hex(mix(onBg, nbg, 0.55f)),
                bottomBar = hex(darken(nbg, 0.04f)),
                backgroundTransparent = src.backgroundTransparent,
            )
        }
    }

    /** 根据背景亮度给出可读的前景色。 */
    fun readableOn(bg: Int, preferredDark: Int = rgb(32, 30, 28), preferredLight: Int = rgb(245, 243, 238)): Int =
        if (contrast(bg, preferredDark) >= contrast(bg, preferredLight)) preferredDark else preferredLight

    /** 饱和度（0..1），用于取色时挑选强调色。 */
    fun saturation(argb: Int): Float {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        return if (mx == 0f) 0f else (mx - mn) / mx
    }

    fun alphaOf(argb: Int): Int = (argb ushr 24) and 0xFF

    /** 把带透明度的前景色合成到不透明背景色上，返回不透明颜色。 */
    fun compositeOver(fg: Int, bg: Int): Int {
        val a = alphaOf(fg)
        if (a == 255) return fg
        if (a == 0) return bg or (0xFF shl 24)
        val r = (((fg shr 16) and 0xFF) * a + ((bg shr 16) and 0xFF) * (255 - a)) / 255
        val g = (((fg shr 8) and 0xFF) * a + ((bg shr 8) and 0xFF) * (255 - a)) / 255
        val b = ((fg and 0xFF) * a + (bg and 0xFF) * (255 - a)) / 255
        return rgb(r, g, b)
    }

    /**
     * 保证前景色 fg 在背景色 bg 上至少有 minRatio 的对比度：不满足时把 bg 朝远离 fg 的方向逐级调亮/调暗，
     * 返回调整后的 bg。用于把 Reeden 的主色/文字色映射到 MD3 时避免按钮文字看不清。
     */
    fun ensureContrast(fg: Int, bg: Int, minRatio: Double): Int {
        if (contrast(fg, bg) >= minRatio) return bg
        // 让背景色朝远离前景色的方向移动：前景偏亮则把背景压暗，前景偏暗则把背景提亮
        val darkenBg = luminance(bg) < luminance(fg)
        for (step in 1..24) {
            val t = step * 0.05f
            val candidate = if (darkenBg) darken(bg, t) else lighten(bg, t)
            if (contrast(fg, candidate) >= minRatio) return candidate
        }
        return if (darkenBg) BLACK else WHITE
    }

    fun distance(a: Int, b: Int): Int =
        abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) +
            abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) +
            abs((a and 0xFF) - (b and 0xFF))
}
