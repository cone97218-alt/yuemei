package com.yuemei.themebridge.format

import org.json.JSONObject

/** MD3 主题包分类：应用主题包 / 阅读排版包。 */
enum class Md3PkgKind { NONE, THEME, LAYOUT }

/** MD3 主题包（应用主题 + 阅读排版）识别、命名归一与合并判断。 */
object Md3Bundle {

    const val THEME_FILE = "md3_theme.zip"
    const val LAYOUT_FILE = "md3_layout.zip"

    /** 判断一段字节是 MD3 应用主题包、MD3 阅读排版包，还是其他文件。 */
    fun classify(bytes: ByteArray): Md3PkgKind {
        if (!ZipUtils.isZip(bytes)) return Md3PkgKind.NONE
        val entries = runCatching { ZipUtils.unzip(bytes) }.getOrNull() ?: return Md3PkgKind.NONE
        if (entries.keys.any { (it == "manifest.json" || it.endsWith("/manifest.json")) && !it.startsWith("__MACOSX/") }) {
            return Md3PkgKind.THEME
        }
        val key = entries.keys.firstOrNull {
            it.substringAfterLast('/').equals("readConfig.json", true) && !it.startsWith("__MACOSX/")
        } ?: return Md3PkgKind.NONE
        val rc = runCatching {
            JSONObject(String(entries.getValue(key), Charsets.UTF_8).trimStart('\uFEFF'))
        }.getOrNull() ?: return Md3PkgKind.NONE
        // 与 ArcCodec.decodeLayoutZip 保持一致：有 Archive 特征且不是 MD3 排版字段的算 ARC 排版
        val hasArchiveMarkers = rc.has("underlineMode") || rc.has("titleSizeDiff") || rc.str("bgStr").orEmpty().startsWith("/storage/")
        val isMd3 = ReaderLayout.isMd3LayoutConfig(rc) || !hasArchiveMarkers
        return if (isMd3) Md3PkgKind.LAYOUT else Md3PkgKind.NONE
    }

    private val SUFFIXES = listOf(
        " md3 应用主题", " md3 排版", " md3 主题包", " md3 阅读排版", " md3 阅读样式", " md3 主题",
        "_md3应用主题", "_md3主题包", "_md3排版", "_md3阅读排版", "_md3阅读样式", "_md3主题",
        "md3应用主题", "md3主题包", "md3排版", "md3阅读排版", "md3阅读样式", "md3主题",
        " 应用主题包", " 应用主题", " 主题包", " 阅读排版包", " 阅读排版", " 阅读样式", " 排版",
        "_应用主题包", "_应用主题", "_主题包", "_阅读排版包", "_阅读排版", "_阅读样式", "_排版",
        "· md3", "·md3", "(md3)", "（md3）",
        "_reeden", " reeden", "-reeden", "_readingo", " readingo", "-readingo",
        "_arc", " arc", "-arc", "_md3", " md3", "-md3",
    )

    private val EXTENSIONS = listOf(".zip", ".red", ".rgshare", ".rgshare2", ".json")

    /** 去掉扩展名、格式后缀、重复序号后的主题名，用来匹配同一套主题的应用主题包与阅读排版包。 */
    fun baseName(raw: String): String {
        var s = raw.trim()
        val lower0 = s.lowercase()
        EXTENSIONS.firstOrNull { lower0.endsWith(it) }?.let { s = s.dropLast(it.length) }
        var changed = true
        while (changed) {
            changed = false
            val lower = s.lowercase()
            // 末尾重复序号 (2) / （2）
            val dup = Regex("""\s*[(（]\d+[)）]\s*$""").find(s)
            if (dup != null) {
                s = s.substring(0, dup.range.first).trim()
                changed = true
                continue
            }
            for (suf in SUFFIXES) {
                if (lower.endsWith(suf)) {
                    s = s.dropLast(suf.length)
                    changed = true
                    break
                }
            }
        }
        return s.trim { it.isWhitespace() || it in "_-·.()（）[]【】" }.lowercase()
    }

    /** 名字是否指向同一套主题（归一后相等，或较短一方是另一方的前缀且足够长）。 */
    fun sameTheme(a: String, b: String): Boolean {
        val x = baseName(a)
        val y = baseName(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        val short = if (x.length <= y.length) x else y
        val long = if (x.length <= y.length) y else x
        return short.length >= 2 && (long.startsWith(short) || long.contains(short))
    }
}
