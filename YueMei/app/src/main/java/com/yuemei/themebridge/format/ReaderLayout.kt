package com.yuemei.themebridge.format

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 阅读排版跨软件物理量换算、页眉页脚栏位映射、Reeden CSS 解析与颜色解析。
 *
 * 关键结论（对照成熟转换器实测与原生字段核对）：
 * - Legado 系（MD3 / ARC）`lineSpacingExtra` 是「字号的十分之一」为单位（12 = 1.2 倍行距的额外部分），且反序列化为 **Int**；
 *   `paragraphSpacing` 是段末在普通行距之上再额外加的十分之一行高，也是 **Int**。
 * - Reeden `lineSpacing` 是「在字号之上追加的逻辑像素间距」，默认值为 -1 表示跟随默认（约 1.2 倍行高）；
 *   `paragraphSpacing` 是段末基线间距总量（包含行间距），单位同样是逻辑像素；`letterSpacing` 是逻辑像素（除以字号才是 em）；
 *   `textFontWeight` 是 1..9（4=400 常规，7=700 粗体），`titleFontBold` 也是 1..9。
 * - Readingo RSConfig `linePadding` / `paraPadding` 是加在 `fontSize * 1.1` 基础行高上的 dp 间距，
 *   `charSpace` 是字宽倍率（1 = 默认），且页边距/状态栏字号/间距等整型字段必须是 **Int**（小数会导致 Readingo 1.61 跳过整个阅读组件）。
 * - 翻页动画序号在 MD3 与 Archive 不通用：Archive 4=无、5=叠盖封面；MD3 4=淡入、5=无。
 */
object ReaderLayout {

    /** Android TextPaint 默认行高（descent - ascent + leading）/ 字号的参考值（Roboto 2400/2048）。 */
    @Volatile
    var lineHeightRatio: Double = 2400.0 / 2048.0

    /** 页眉页脚系统 inset（dp）：由 Android 层从真实状态栏高度注入，JVM 测试默认 top=24。 */
    @Volatile
    var statusBarInsetDp: Int = 24

    const val READINGO_ROW_RATIO = 1.1

    fun estimatedTextHeight(textSize: Double): Double = max(0.0, textSize) * lineHeightRatio

    fun defaultSpacing(v: Float?): Boolean = v == null || v <= -0.999f

    fun spacingScaleToExtra(textSize: Double, scale: Double): Double = estimatedTextHeight(textSize) * scale / 10.0
    fun spacingExtraToScale(textSize: Double, extraDp: Double): Double {
        val th = estimatedTextHeight(textSize)
        return if (th > 0) extraDp * 10.0 / th else 0.0
    }

    // ---------------- Reeden 间距 ----------------

    /** Reeden lineSpacing（字号之上的逻辑 px）→ Legado lineSpacingExtra（0..120 Int）。 */
    fun reedenLineSpacingToExtra(value: Float?, size: Double, targetSize: Double = size): Int {
        if (defaultSpacing(value)) return 12
        return (spacingExtraToScale(targetSize, size + value!!.toDouble())).roundToInt().coerceIn(0, 120)
    }

    /** Legado lineSpacingExtra → Reeden lineSpacing（逻辑 px，保留 1 位小数精度由调用方决定）。 */
    fun extraToReedenLineSpacing(extra: Int?, size: Double): Float {
        val e = (extra ?: 12).coerceIn(0, 120)
        return max(0.0, spacingScaleToExtra(size, e.toDouble()) - size).toFloat()
    }

    /** Reeden paragraphSpacing（段末基线间距总量）→ Legado paragraphSpacing（额外段距十分之一行高）。 */
    fun reedenParagraphSpacingToExtra(lineSpacing: Float?, paragraphSpacing: Float?, size: Double): Int {
        if (defaultSpacing(paragraphSpacing)) return 5
        val lineGap = if (defaultSpacing(lineSpacing)) estimatedTextHeight(size) * 1.2 - size else lineSpacing!!.toDouble()
        val extraDp = max(0.0, paragraphSpacing!!.toDouble() - lineGap)
        return spacingExtraToScale(size, extraDp).roundToInt().coerceIn(0, 120)
    }

    fun extraToReedenParagraphSpacing(lineSpacingExtra: Int?, paragraphSpacing: Int?, size: Double): Float {
        val lineRed = extraToReedenLineSpacing(lineSpacingExtra, size)
        return (lineRed + spacingScaleToExtra(size, (paragraphSpacing ?: 2).coerceIn(0, 120).toDouble())).toFloat()
    }

    fun reedenLetterSpacingEm(letterSpacing: Float?, fontSize: Double): Float? {
        if (defaultSpacing(letterSpacing) || fontSize <= 0) return null
        val em = letterSpacing!!.toDouble() / fontSize
        return em.takeIf { it in -0.5..2.0 }?.toFloat()
    }

    // ---------------- Readingo 间距 ----------------

    /** Readingo linePadding（加在 fontSize*1.1 上的 dp）→ Legado lineSpacingExtra。 */
    fun readingoLineToExtra(fontSize: Double, linePadding: Double): Int {
        val normalLineExtraDp = fontSize * READINGO_ROW_RATIO + linePadding - estimatedTextHeight(fontSize)
        return (10.0 + spacingExtraToScale(fontSize, normalLineExtraDp)).roundToInt().coerceIn(0, 120)
    }

    fun readingoParaToExtra(linePadding: Double, paraPadding: Double, fontSize: Double): Int {
        val extraDp = max(0.0, paraPadding - linePadding)
        return spacingExtraToScale(fontSize, extraDp).roundToInt().coerceIn(0, 120)
    }

    fun extraToReadingoLine(lineSpacingExtra: Int?, fontSize: Double): Int {
        val e = (lineSpacingExtra ?: 12).coerceIn(0, 120)
        val extraDp = spacingScaleToExtra(fontSize, (e - 10).toDouble())
        return max(0.0, estimatedTextHeight(fontSize) + extraDp - fontSize * READINGO_ROW_RATIO).roundToInt()
    }

    fun extraToReadingoPara(lineSpacingExtra: Int?, paragraphSpacing: Int?, fontSize: Double): Int {
        val line = extraToReadingoLine(lineSpacingExtra, fontSize)
        val paraExtraDp = spacingScaleToExtra(fontSize, (paragraphSpacing ?: 2).coerceIn(0, 120).toDouble())
        return max(0, (line + paraExtraDp).roundToInt())
    }

    // ---------------- 字重与缩进 ----------------

    /** Legado textBold/titleBold（可能是 0/1/2 布尔值语义或 100..900 字重）→ 标准 100..900 字重。 */
    fun normalizeLegadoWeight(value: Int?, fallback: Int = 400): Int {
        val w = value ?: return fallback
        return when (w) {
            1 -> 700
            2 -> 300
            0 -> fallback
            else -> w.coerceIn(100, 900)
        }
    }

    /** Reeden 1..9 或 100..900 字重 → 标准 100..900。 */
    fun normalizeReedenWeight(value: Float?, fallback: Int = 400): Int {
        if (value == null || value <= 0f) return fallback
        return when {
            value <= 9f -> (value * 100).roundToInt().coerceIn(100, 900)
            else -> value.roundToInt().coerceIn(100, 900)
        }
    }

    fun reedIndentFromLegado(indent: String?): String = when {
        indent == null -> "defaults"
        indent.isEmpty() -> "none"
        indent == "　" -> "single"
        else -> "defaults"
    }

    fun legadoIndentFromReed(indent: String?): String? = when (indent?.lowercase()) {
        "none" -> ""
        "single" -> "　"
        "defaults", "double" -> "　　"
        else -> null
    }

    fun legadoIndentFromReadingo(indent: Int?): String = when (indent) {
        0 -> ""
        1 -> "　"
        else -> "　　"
    }

    // ---------------- 翻页动画 ----------------

    val ARCHIVE_TURNS = listOf("cover", "slide", "simulation", "scroll", "none", "coverStack")
    val MD3_TURNS = listOf("cover", "slide", "simulation", "scroll", "fadeIn", "none", "simulationBessel", "simulation", "slideHorizontal")

    fun turnTypeName(index: Int?, md3: Boolean): String? {
        if (index == null || index < 0) return null
        return (if (md3) MD3_TURNS else ARCHIVE_TURNS).getOrNull(index)
    }

    fun nativeTurn(type: String?, md3: Boolean): Int = when (type) {
        "cover" -> 0
        "coverStack" -> if (md3) 0 else 5
        "slide", "slideHorizontal" -> 1
        "scroll" -> 3
        "fadeIn", "fade" -> 4
        "none" -> if (md3) 5 else 4
        else -> 2
    }

    fun reedTurnToLegado(turnPageType: String?, md3: Boolean): Int? = when (turnPageType) {
        null -> null
        "simulation", "simulationBessel" -> 2
        "slide" -> 1
        "scroll" -> 3
        "cover" -> 0
        "none" -> if (md3) 5 else 4
        "fadeIn", "fade" -> 4
        "coverStack" -> if (md3) 0 else 5
        else -> null
    }

    fun archivePageAnimToMd3(anim: Int): Int = when (ARCHIVE_TURNS.getOrNull(anim) ?: "cover") {
        "none" -> 5
        "coverStack" -> 0
        "fadeIn" -> 4
        else -> MD3_TURNS.indexOf(ARCHIVE_TURNS.getOrNull(anim) ?: "cover").let { if (it >= 0) it else 0 }
    }

    fun md3PageAnimToArchive(anim: Int): Int = when (MD3_TURNS.getOrNull(anim) ?: "cover") {
        "none" -> 4
        "fadeIn" -> 4
        "cover" -> 0
        "slide", "slideHorizontal" -> 1
        "simulation", "simulationBessel" -> 2
        "scroll" -> 3
        else -> 0
    }

    // ---------------- 页眉页脚栏位 ----------------

    val slotSides = listOf("Left", "Center", "Right")

    private val mdTokens = mapOf(
        "book" to "BookName", "chapter" to "ChapterTitle", "time" to "Time", "time12" to "Time",
        "battery" to "BatteryPercent", "batteryNumber" to "BatteryPercent", "chapterNumber" to "ChapterIndex",
        "chapterTotal" to "ChapterSize", "page" to "PageIndex", "total" to "PageSize", "remaining" to "PageRemaining",
        "bookPercent" to "ReadProgress", "bookPage" to "FullPageIndex", "bookTotal" to "FullPageSize",
    )
    private val redTokens: Map<String, String> = buildMap {
        mdTokens.forEach { (k, v) -> put(v, k) }
        put("Time", "time")
    }
    private val slotTokenRegex = Regex("""\{\{?([A-Za-z][A-Za-z0-9_]*)\}\}?""")

    fun slotText(value: String, reverseToRed: Boolean, warn: ((String) -> Unit)? = null): String {
        val map = if (reverseToRed) redTokens else mdTokens
        var s = value.replace(Regex("""\{battery\}\s*\{batteryNumber\}"""), "{batteryNumber}")
        s = slotTokenRegex.replace(s) { m ->
            val literal = m.value
            val key = m.groupValues[1]
            if (!reverseToRed && key == "percent") {
                warn?.invoke("MD3 没有章内百分比变量，该位置已改为章内页码")
                return@replace "{PageIndex}/{PageSize}"
            }
            map[key]?.let { "{$it}" } ?: run {
                if (warn != null) warn("未识别的页眉页脚变量 $literal 已保留原文")
                literal
            }
        }
        return s.replace(Regex("""\{(BatteryPercent|ReadProgress|bookPercent|batteryNumber)\}[%％]"""), "{$1}")
    }

    val compositeSlots = mapOf(
        "pageAndTotal" to "{page}/{total}  {bookPercent}",
        "chapterRatio" to "{chapterNumber}/{chapterTotal}",
        "batteryAndTimePercentage" to "{time} {batteryNumber}",
        "batteryPercentage" to "{batteryNumber}",
        "pageInBookWithRemainingInChapter" to "{bookPage}/{bookTotal}  余{remaining}页",
    )

    fun statusToArchive(type: String): Int = when (type) {
        "none" -> 0
        "chapterName" -> 1
        "time" -> 2
        "battery" -> 3
        "pageInChapter", "pageInBook", "pageInChapterPercent", "pageInChapterWithPercent", "pageInBookWithRemainingInChapter" -> 4
        "totalProgress", "pageInBookPercent" -> 5
        "pageInBookWithPercent", "pageAndTotal" -> 6
        "bookName" -> 7
        "batteryAndTime", "timeAndBattery" -> 8
        "batteryAndTimePercentage" -> 9
        "batteryPercentage" -> 10
        "chapterRatio" -> 11
        else -> 0
    }

    fun fallbackFieldCode(text: String): Int {
        var code = 0
        slotTokenRegex.findAll(text).forEach { m ->
            if (code != 0) return@forEach
            code = when (m.groupValues[1]) {
                "book" -> 7
                "chapter" -> 1
                "time", "time12" -> 2
                "battery" -> 3
                "batteryNumber" -> 10
                "page", "total", "remaining", "percent" -> 4
                "bookPercent", "bookPage", "bookTotal" -> 5
                "chapterNumber", "chapterTotal" -> 11
                else -> 0
            }
        }
        return code
    }

    fun nativeSlotTypeAndText(cfg: JSONObject, prefix: String, side: String): Pair<String, String> {
        val key = prefix + (if (side == "Center") "Middle" else side)
        val code = cfg.optInt("tip$key", 0)
        val type = when (code) {
            0 -> "none"; 1 -> "chapterName"; 2 -> "time"; 3 -> "battery"; 4 -> "pageInChapter"
            5 -> "pageInBookPercent"; 6 -> "pageAndTotal"; 7 -> "bookName"; 8 -> "batteryAndTime"
            9 -> "batteryAndTimePercentage"; 10 -> "batteryPercentage"; 11 -> "chapterRatio"
            12 -> "chapterName"; 13, 14, 15 -> "battery"; 16 -> "batteryAndTime"; 17 -> "chapterName"
            18 -> "custom"; 19 -> "pageInBook"; 20 -> "pageInBookWithPercent"
            else -> "none"
        }
        val text = slotText(cfg.optString("customTip$key", ""), reverseToRed = true)
        return type to text
    }

    /** 把 Reeden layoutConfig 的 6 个状态栏槽位写入 MD3 或 Archive readConfig（tip* 与 customTip*）。 */
    fun writeNativeSlotsFromRed(layout: JSONObject, config: JSONObject, md3: Boolean, warnings: MutableList<String>) {
        for (prefix in listOf("Header", "Footer")) {
            for (side in slotSides) {
                val rk = prefix + side
                val ck = prefix + (if (side == "Center") "Middle" else side)
                var type = layout.optString("statusItemType$rk", "").let { if (it.isBlank() || it == "null") (if (layout.optString("customTemplate$rk", "").isNotEmpty()) "custom" else "none") else it }
                var text = layout.optString("customTemplate$rk", "").takeIf { it != "null" } ?: ""
                if (type == "custom" && text.isNotEmpty()) {
                    compositeSlots.entries.firstOrNull { it.value == text }?.let {
                        type = it.key
                        text = ""
                    }
                }
                var code = statusToArchive(type)
                if (md3) {
                    when {
                        type == "pageInBook" -> code = 19
                        type == "pageInBookWithPercent" -> code = 20
                        type == "pageInBookWithRemainingInChapter" -> { code = 18; text = compositeSlots[type] ?: text }
                        type == "custom" -> code = if (text.trim().isNotEmpty()) 18 else 0
                    }
                    if (type == "pageInChapterPercent" || type == "pageInChapterWithPercent") {
                        code = 4
                        warnings.add("MD3 以章内页码代替章内百分比")
                    }
                    text = slotText(text, reverseToRed = false, warn = if (type == "custom") ({ w: String -> warnings.add(w) }) else null)
                } else if (type == "custom" && text.trim().isNotEmpty()) {
                    code = fallbackFieldCode(text)
                    warnings.add("Archive 普通排版不支持自定义栏位，已保留可用的主要字段")
                }
                config.put("tip$ck", code)
                config.put("customTip$ck", text)
            }
        }
    }

    fun writeRedSlotsFromNative(cfg: JSONObject, layout: JSONObject, headerVisible: Boolean, footerVisible: Boolean) {
        for (prefix in listOf("Header", "Footer")) {
            val visible = if (prefix == "Header") headerVisible else footerVisible
            for (side in slotSides) {
                val rk = prefix + side
                val (type, text) = nativeSlotTypeAndText(cfg, prefix, side)
                val custom = compositeSlots[type]
                layout.put("statusItemType$rk", if (visible) (custom?.let { "custom" } ?: type) else "none")
                layout.put("customTemplate$rk", if (visible) (custom ?: text) else "")
            }
        }
    }

    // ---------------- 自然排序 ----------------

    /** 数字感知比较器：保证 cover_2 排在 cover_10 前（支持中文与混合前缀文件名）。 */
    val naturalStringComparator = Comparator<String> { a, b -> naturalCompare(a, b) }

    fun naturalCompare(a: String, b: String): Int {
        val sa = a.lowercase()
        val sb = b.lowercase()
        var i = 0
        var j = 0
        while (i < sa.length && j < sb.length) {
            val ca = sa[i]
            val cb = sb[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < sa.length && sa[ei].isDigit()) ei++
                var ej = j
                while (ej < sb.length && sb[ej].isDigit()) ej++
                val na = sa.substring(i, ei).trimStart('0').let { if (it.isEmpty()) "0" else it }
                val nb = sb.substring(j, ej).trimStart('0').let { if (it.isEmpty()) "0" else it }
                if (na.length != nb.length) return na.length - nb.length
                val cmp = na.compareTo(nb)
                if (cmp != 0) return cmp
                i = ei
                j = ej
            } else {
                if (ca != cb) return ca.code - cb.code
                i++
                j++
            }
        }
        return (sa.length - sb.length).let { if (it != 0) it else a.compareTo(b) }
    }

    // ---------------- CSS 解析与颜色解析（Reeden boundTitleStyle / 高亮规则） ----------------

    private fun splitOutside(text: String, delim: Char): List<String> {
        val parts = ArrayList<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var depth = 0
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (quote != null) {
                cur.append(ch)
                if (ch == '\\' && i + 1 < text.length) { cur.append(text[i + 1]); i++ }
                else if (ch == quote) quote = null
            } else {
                when {
                    ch == '"' || ch == '\'' -> { quote = ch; cur.append(ch) }
                    ch == '/' && i + 1 < text.length && text[i + 1] == '*' -> {
                        val end = text.indexOf("*/", i + 2)
                        if (end < 0) break
                        cur.append(' ')
                        i = end + 1
                    }
                    ch == '(' -> { depth++; cur.append(ch) }
                    ch == ')' && depth > 0 -> { depth--; cur.append(ch) }
                    ch == delim && depth == 0 -> { parts.add(cur.toString().trim()); cur.setLength(0) }
                    else -> cur.append(ch)
                }
            }
            i++
        }
        if (cur.isNotBlank()) parts.add(cur.toString().trim())
        return parts
    }

    private fun splitTokens(value: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var depth = 0
        for (ch in value.trim()) {
            if (quote != null) {
                cur.append(ch)
                if (ch == quote) quote = null
            } else {
                when {
                    ch == '"' || ch == '\'' -> { quote = ch; cur.append(ch) }
                    ch == '(' -> { depth++; cur.append(ch) }
                    ch == ')' -> { if (depth > 0) depth--; cur.append(ch) }
                    ch.isWhitespace() && depth == 0 -> { if (cur.isNotEmpty()) { out.add(cur.toString()); cur.setLength(0) } }
                    else -> cur.append(ch)
                }
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    fun parseCss(cssText: String?): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        if (cssText.isNullOrBlank()) return map
        for (decl in splitOutside(cssText, ';')) {
            val colon = decl.indexOf(':')
            if (colon < 1) continue
            val prop = decl.substring(0, colon).trim().lowercase()
            val value = decl.substring(colon + 1).replace(Regex("""\s*!important\s*$""", RegexOption.IGNORE_CASE), "").trim()
            if (value.isNotEmpty()) map[prop] = value
        }
        fun expandBox(prefix: String) {
            val v = map[prefix] ?: return
            val t = splitTokens(v)
            if (t.isEmpty()) return
            val top = t[0]
            val right = t.getOrElse(1) { top }
            val bottom = t.getOrElse(2) { top }
            val left = t.getOrElse(3) { right }
            map.putIfAbsent("$prefix-top", top)
            map.putIfAbsent("$prefix-right", right)
            map.putIfAbsent("$prefix-bottom", bottom)
            map.putIfAbsent("$prefix-left", left)
        }
        expandBox("padding")
        expandBox("margin")
        val bg = (map["background"].orEmpty() + " " + map["background-image"].orEmpty())
        if (bg.contains(Regex("""(?:linear|radial|conic)-gradient\(""", RegexOption.IGNORE_CASE))) {
            map["__hasGradient"] = "1"
        }
        return map
    }

    fun parseCssLengthPx(raw: String?, baseSize: Double): Double? {
        if (raw.isNullOrBlank()) return null
        val m = Regex("""^\s*(-?[\d.]+)\s*(px|sp|dp|em|rem|%)?\s*$""", RegexOption.IGNORE_CASE).find(raw) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        return when (m.groupValues[2].lowercase()) {
            "em", "rem" -> v * baseSize
            "%" -> v / 100.0 * baseSize
            else -> v
        }
    }

    private fun matchOuterParen(str: String, prefix: Regex): String? {
        val m = prefix.find(str) ?: return null
        if (m.range.first != 0) return null
        var depth = 0
        var quote: Char? = null
        for (i in m.value.length - 1 until str.length) {
            val ch = str[i]
            if (quote != null) {
                if (ch == '\\') continue
                if (ch == quote) quote = null
            } else {
                when (ch) {
                    '"', '\'' -> quote = ch
                    '(' -> depth++
                    ')' -> { depth--; if (depth == 0) return if (i == str.length - 1) str.substring(m.value.length, i) else null }
                }
            }
        }
        return null
    }

    private fun unwrapCssVar(value: String): String {
        var cur = value.trim()
        var guard = 0
        while (guard < 8) {
            val inner = matchOuterParen(cur, Regex("""^var\(""", RegexOption.IGNORE_CASE)) ?: break
            val parts = splitOutside(inner, ',')
            cur = if (parts.size >= 2) parts.drop(1).joinToString(", ").trim() else ""
            guard++
        }
        return cur
    }

    /** 解析 Reeden CSS 颜色（含 #AARRGGBB、{primaryColor|alpha:30%}、color-mix、gradient、rgba）为 ARGB Int。 */
    fun resolveCssColor(raw: String?, palette: Map<String, Int>): Int? {
        if (raw.isNullOrBlank()) return null
        val value = unwrapCssVar(raw.trim())
        if (value.isEmpty() || value.equals("none", true) || value.equals("transparent", true) ||
            value.equals("inherit", true) || value.equals("initial", true) || value.equals("unset", true) ||
            value.equals("currentcolor", true)
        ) return null

        val mixInner = matchOuterParen(value, Regex("""^color-mix\(""", RegexOption.IGNORE_CASE))
        if (mixInner != null) {
            val args = splitOutside(mixInner, ',')
            if (args.size >= 3) {
                fun stop(s: String): Pair<String, Double?> {
                    var pct: Double? = null
                    val expr = splitTokens(s).filter { tok ->
                        val m = Regex("""^([\d.]+)%$""").find(tok)
                        if (m != null && pct == null) { pct = m.groupValues[1].toDoubleOrNull()?.coerceIn(0.0, 100.0); false } else true
                    }.joinToString(" ")
                    return expr to pct
                }
                val (e1, p1) = stop(args[1])
                val (e2, p2) = stop(args[2])
                val t1 = e1.equals("transparent", true)
                val t2 = e2.equals("transparent", true)
                if (t1 != t2) {
                    val solid = if (t1) e2 else e1
                    val transPct = if (t1) p1 else p2
                    val solidPct = if (t1) p2 else p1
                    val weight = solidPct ?: (transPct?.let { 100.0 - it } ?: 50.0)
                    val base = resolveCssColor(solid, palette) ?: return null
                    val a = ((base ushr 24) and 0xFF) * (weight.coerceIn(0.0, 100.0) / 100.0)
                    val ai = a.roundToInt().coerceIn(0, 255)
                    return if (ai <= 0) null else (ai shl 24) or (base and 0xFFFFFF)
                }
                return resolveCssColor(e1, palette) ?: resolveCssColor(e2, palette)
            }
            return null
        }

        if (value.contains("gradient(", ignoreCase = true)) {
            val stops = Regex("""var\((?:[^()]|\([^)]*\))*\)|color-mix\((?:[^()]|\([^)]*\))*\)|rgba?\([^)]+\)|\{[^}]+\}|#[0-9a-fA-F]{3,8}""", RegexOption.IGNORE_CASE)
                .findAll(value).map { resolveCssColor(it.value, palette) }.filterNotNull().toList()
            return stops.firstOrNull()
        }

        val tokenM = Regex("""^\{([A-Za-z][A-Za-z0-9_-]*)(?:\s*\|\s*(?:a|alpha)\s*:\s*([\d.]+%?))?\}$""", RegexOption.IGNORE_CASE).find(value)
        if (tokenM != null) {
            val name = tokenM.groupValues[1]
            val key = palette.keys.firstOrNull { it.equals(name, true) } ?: return null
            val base = palette[key] ?: return null
            val alphaRaw = tokenM.groupValues.getOrNull(2).orEmpty()
            if (alphaRaw.isEmpty()) return base
            val af = if (alphaRaw.endsWith('%')) alphaRaw.dropLast(1).toDoubleOrNull()?.div(100.0) else alphaRaw.toDoubleOrNull()
            if (af == null) return base
            val ai = if (af <= 1.0) (af.coerceIn(0.0, 1.0) * 255.0).roundToInt() else af.roundToInt().coerceIn(0, 255)
            return (ai shl 24) or (base and 0xFFFFFF)
        }

        val named = mapOf(
            "white" to 0xFFFFFFFF.toInt(), "black" to 0xFF000000.toInt(), "red" to 0xFFFF0000.toInt(),
            "green" to 0xFF008000.toInt(), "blue" to 0xFF0000FF.toInt(), "yellow" to 0xFFFFFF00.toInt(),
            "gray" to 0xFF808080.toInt(), "grey" to 0xFF808080.toInt(),
        )[value.lowercase()]
        if (named != null) return named

        if (value.startsWith("#")) {
            // Reeden CSS 8 位色是 Android #AARRGGBB
            val c = ColorUtils.parse(value) ?: return null
            return if (c ushr 24 == 0) null else c
        }

        val rgbM = Regex("""^rgba?\(\s*([\d.]+)\s*[,\s]\s*([\d.]+)\s*[,\s]\s*([\d.]+)(?:\s*[,/]\s*([\d.]+%?))?\s*\)$""", RegexOption.IGNORE_CASE).find(value)
        if (rgbM != null) {
            val r = rgbM.groupValues[1].toDoubleOrNull()?.roundToInt()?.coerceIn(0, 255) ?: return null
            val g = rgbM.groupValues[2].toDoubleOrNull()?.roundToInt()?.coerceIn(0, 255) ?: return null
            val b = rgbM.groupValues[3].toDoubleOrNull()?.roundToInt()?.coerceIn(0, 255) ?: return null
            var a = 255
            val ar = rgbM.groupValues.getOrNull(4).orEmpty()
            if (ar.isNotEmpty()) {
                val av = if (ar.endsWith('%')) ar.dropLast(1).toDoubleOrNull()?.div(100.0) else ar.toDoubleOrNull()
                if (av != null) a = if (av <= 1.0) (av.coerceIn(0.0, 1.0) * 255.0).roundToInt() else av.roundToInt().coerceIn(0, 255)
            }
            if (a <= 0) return null
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return ColorUtils.parse(value)?.takeIf { (it ushr 24) > 0 }
    }

    // ---------------- Readingo 颜色（#RRGGBBAA ↔ #AARRGGBB） ----------------

    fun argbIntToRgbaHex(argb: Int): String = "#%06X%02X".format(argb and 0xFFFFFF, (argb ushr 24) and 0xFF)

    fun rgbaHexToArgbInt(raw: String?): Int? {
        val s = raw?.trim().orEmpty()
        if (s.length == 9 && s[0] == '#') {
            return s.substring(7, 9).toIntOrNull(16)?.let { a -> (a shl 24) or (s.substring(1, 7).toIntOrNull(16) ?: return null) }
        }
        if (s.length == 7 && s[0] == '#') {
            return s.substring(1).toIntOrNull(16)?.let { 0xFF000000.toInt() or it }
        }
        return null
    }

    /** Legado 原生颜色字符串：不透明的 #FFRRGGBB 写成 #RRGGBB（避免个别旧版 Color.parseColor 差异，保留透明度 AARRGGBB）。 */
    fun nativeReaderColor(raw: String?, fallback: Int): String {
        val c = ColorUtils.parse(raw) ?: fallback
        val a = (c ushr 24) and 0xFF
        return if (a == 255) String.format("#%06X", c and 0xFFFFFF) else ColorUtils.hex(c)
    }

    fun colorToSignedInt(raw: String?, fallback: Int): Int = ColorUtils.parse(raw) ?: fallback

    fun brightnessOf(argb: Int): Double {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000.0
    }

    fun argbWithAlphaPercent(color: Int, percent: Int): Int {
        val a = ((percent.coerceIn(0, 100)) * 255f / 100f).roundToInt()
        return (a shl 24) or (color and 0xFFFFFF)
    }

    fun alphaPercentOf(color: Int, fallback: Int = 100): Int = ((color ushr 24) and 0xFF) * 100 / 255

    fun underlineArgb(color: String?, opacityPercent: Int): String? {
        val c = ColorUtils.parse(color) ?: return null
        return ColorUtils.hex(argbWithAlphaPercent(c, min(100, opacityPercent)))
    }

    fun isMd3LayoutConfig(cfg: JSONObject): Boolean {
        val rel = cfg.opt("titleSizeRelative") is Boolean
        val titleNum = cfg.opt("titleSize") is Number
        val hlArr = cfg.optJSONArray("highlightRules") != null
        val noDiff = !cfg.has("titleSizeDiff") || cfg.isNull("titleSizeDiff")
        return rel || (titleNum && hlArr && noDiff)
    }

    /** Archive readConfig → MD3 readConfig 字段级转换（翻页序号、标题字号差值→绝对值、下划线字段）。 */
    fun archiveConfigToMd3(config: JSONObject, fromRed: Boolean = false): JSONObject {
        val result = JSONObject(config.toString())
        if (!fromRed) {
            for (field in listOf("pageAnim", "pageAnimEInk")) {
                if (!result.has(field) || result.isNull(field)) continue
                result.put(field, archivePageAnimToMd3(result.optInt(field, 0)))
            }
        }
        val textSize = if (result.has("textSize")) result.optDouble("textSize", 17.0) else 17.0
        if (!(fromRed && result.optBoolean("titleSizeRelative", false))) {
            val diff = result.optDouble("titleSize", 0.0)
            result.put("titleSize", max(1.0, Math.round(textSize + diff).toDouble()).roundToInt())
            result.put("titleSizeRelative", false)
        }
        if (result.has("underlineMode")) {
            val mode = result.optInt("underlineMode", 0)
            result.put("underline", mode > 0)
            result.put("dottedLine", mode == 2)
            result.put("underlineHeight", max(1, result.optDouble("underlineStrokeWidth", 1.0).roundToInt()))
            result.put("dottedBase", max(1, result.optDouble("underlineDashLength", 6.0).roundToInt()))
        }
        return result
    }

    /** MD3 readConfig → Archive readConfig 字段级转换。 */
    fun md3ConfigToArchive(config: JSONObject): JSONObject {
        val result = JSONObject(config.toString())
        for (field in listOf("pageAnim", "pageAnimEInk")) {
            if (!result.has(field) || result.isNull(field)) continue
            result.put(field, md3PageAnimToArchive(result.optInt(field, 0)))
        }
        val textSize = result.optDouble("textSize", 17.0)
        val titleSize = result.optDouble("titleSize", 20.0)
        val usesLegacy = result.opt("titleSizeRelative") is Boolean && result.optBoolean("titleSizeRelative")
            || (!(result.opt("titleSizeRelative") is Boolean) && titleSize < 8.0)
        result.put("titleSize", if (usesLegacy) titleSize.roundToInt() else (titleSize - textSize).roundToInt())
        result.remove("titleSizeRelative")
        if (result.has("underline")) {
            val u = result.optBoolean("underline", false)
            val dotted = result.optBoolean("dottedLine", false)
            result.put("underlineMode", if (u) (if (dotted) 2 else 1) else 0)
            result.put("underlineStrokeWidth", result.optDouble("underlineHeight", 1.0))
            result.put("underlineDashLength", result.optDouble("dottedBase", 6.0))
        }
        result.remove("underline")
        result.remove("dottedLine")
        result.remove("underlineHeight")
        result.remove("dottedBase")
        return result
    }

    fun normalizeSpacingInts(config: JSONObject) {
        config.put("lineSpacingExtra", config.optDouble("lineSpacingExtra", 12.0).roundToInt().coerceIn(0, 120))
        config.put("paragraphSpacing", config.optDouble("paragraphSpacing", 2.0).roundToInt().coerceIn(0, 120))
    }

    fun absDiff(a: Double, b: Double): Double = abs(a - b)
}
