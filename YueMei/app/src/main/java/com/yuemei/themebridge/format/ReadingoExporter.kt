package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.ReaderStyle
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 导出 Readingo 主题包（`.rgshare` 明文 ZIP，或 `.rgshare2` AES-GCM 加密包）。
 *
 * 包内结构（与 Readingo Android 导入器及成熟转换器实测输出一致）：
 * - `theme.json`：`"0"` 短 ID、`"1"` 名称、`"2"` 旧版颜色表（键 5..30，`#RRGGBBAA` 字符串）、`"3"` 旧版开关、
 *   `"4"` 旧版背景路径（45 日 / 46 夜）、`ver=1`、`platform="android"`、`androidExt`（`colors` 用 `#RRGGBBAA`）。
 * - `android.json`：`readerTheme`（`lightConfigPath` / `darkConfigPath` / `backgroundImagePath*`）、
 *   `tabBarProfileLight/Dark`（`icon_<shelf|library|statistic|my>_<normal|selected>.<ext>`）、
 *   `coverLight/coverDark`（`files` 列表）。
 * - `android/reader/config_<mode>.json`：RSConfig 阅读样式。
 *   **注意**：Readingo 1.61 对整型字段（边距、页眉页脚字号与偏移、行/段间距）若收到小数会直接跳过整个阅读组件，
 *   因此这些字段一律四舍五入为 Int；只有 `fontSize` 与 `charSpace` 用浮点。
 * - 若只有夜间模式，Readingo 1.61 会拒绝导入；这里用夜间配色补齐日间（UnifiedTheme 派生后两边都有值）。
 */
object ReadingoExporter {

    private val READINGO_SLOTS = listOf(
        "none", "chapterName", "bookName", "pageInBookPercent", "time", "pageInBook",
        "pageInChapter", "batteryPercentage", "battery", "batteryAndTimePercentage",
        "chapterAndBookPage", "batteryAndTime",
    )

    private fun makeShortId(): String {
        val hex = UUID.randomUUID().toString().replace("-", "")
        return hex.take(11)
    }

    private fun tipCodeToReadingoSlot(code: Int, customText: String): Int {
        // 先按与成熟转换器一致的对应表把 legado 状态码映射到槽位类型，再取 Readingo 槽位序号
        val type = when (code) {
            0 -> "none"; 1 -> "chapterName"; 2 -> "time"; 3 -> "battery"; 4 -> "pageInChapter"
            5 -> "pageInBookPercent"; 6 -> "pageAndTotal"; 7 -> "bookName"; 8 -> "batteryAndTime"
            9 -> "batteryAndTimePercentage"; 10 -> "batteryPercentage"; 11 -> "chapterRatio"
            19 -> "pageInBook"; 20 -> "pageInBookWithPercent"; else -> "custom"
        }
        return when (type) {
            "none" -> 0
            "chapterName" -> 1
            "pageInBookPercent", "totalProgress" -> 3
            "time" -> 4
            "pageInBook" -> 5
            "pageInChapter", "pageInChapterPercent", "pageInChapterWithPercent" -> 6
            "batteryPercentage" -> 7
            "battery" -> 8
            "batteryAndTimePercentage" -> 9
            "pageAndTotal", "chapterAndBookPage" -> 10
            "batteryAndTime", "timeAndBattery" -> 11
            "chapterRatio" -> 0
            else -> {
                val text = customText
                when {
                    text == "{page}/{total}  {bookPage}/{bookTotal}" || text.contains("{bookPage}") || text.contains("{bookTotal}") -> 10
                    text.contains("{batteryNumber}") -> if (text.contains("{time}")) 9 else 7
                    text.contains("{battery}") -> if (text.contains("{time}")) 11 else 8
                    else -> 0
                }
            }
        }
    }

    private fun readingoColors(mode: com.yuemei.themebridge.model.ModeColors, isNight: Boolean): Map<String, String> {
        val brand = ColorUtils.parse(mode.primary) ?: (if (isNight) 0xFFCCCCCC.toInt() else 0xFFFCA9BE.toInt())
        val rate = ColorUtils.parse(mode.secondary) ?: brand
        val bg = ColorUtils.parse(mode.background) ?: (if (isNight) 0xFF131313.toInt() else 0xFFF0F0F0.toInt())
        val surface = ColorUtils.parse(mode.bottomBar) ?: ColorUtils.parse(mode.surface) ?: bg
        val elevated = ColorUtils.parse(mode.surface) ?: bg
        val text = ColorUtils.parse(mode.onBackground) ?: (if (isNight) 0xFFCCCCCC.toInt() else 0xFF303030.toInt())
        val secondary = ColorUtils.parse(mode.onSurfaceVariant) ?: (if (isNight) 0xFF787878.toInt() else 0xFF666666.toInt())
        val tertiary = ColorUtils.mix(secondary, bg, 0.25f)
        val onBrand = if (ReaderLayout.brightnessOf(brand) > 145) 0xFF303030.toInt() else 0xFFFFFFFF.toInt()
        val divider = ColorUtils.parse(mode.divider) ?: ColorUtils.mix(secondary, bg, 0.3f)
        val outline = ColorUtils.parse(mode.outline) ?: ColorUtils.mix(brand, bg, 0.4f)
        return linkedMapOf(
            "brand" to ReaderLayout.argbIntToRgbaHex(brand),
            "rateColor" to ReaderLayout.argbIntToRgbaHex(rate),
            "background" to ReaderLayout.argbIntToRgbaHex(bg),
            "surface" to ReaderLayout.argbIntToRgbaHex(surface),
            "surfaceElevated" to ReaderLayout.argbIntToRgbaHex(elevated),
            "textPrimary" to ReaderLayout.argbIntToRgbaHex(text),
            "textSecondary" to ReaderLayout.argbIntToRgbaHex(secondary),
            "textTertiary" to ReaderLayout.argbIntToRgbaHex(tertiary),
            "onBrand" to ReaderLayout.argbIntToRgbaHex(onBrand),
            "divider" to ReaderLayout.argbIntToRgbaHex(divider),
            "outline" to ReaderLayout.argbIntToRgbaHex(outline),
        )
    }

    private fun rgbaHexToSignedInt(rgba: String): Int = ReaderLayout.rgbaHexToArgbInt(rgba) ?: 0

    private fun rsConfig(
        reader: ReaderStyle,
        mode: com.yuemei.themebridge.model.ReaderMode,
        appColors: Map<String, String>,
        isNight: Boolean,
        name: String,
        bgFileName: String?,
    ): JSONObject {
        val suffix = if (isNight) "Night" else ""
        val fontSize = (reader.fontSize ?: 17).toDouble().let { if (it in 6.0..60.0) it else 17.0 }
        val textColorInt = (ColorUtils.parse(mode.textColor) ?: rgbaHexToSignedInt(appColors["textPrimary"]!!))
        val accentColorInt = (ColorUtils.parse(mode.accentColor) ?: rgbaHexToSignedInt(appColors["brand"]!!))
        val bgColorInt = (ColorUtils.parse(mode.bgColor) ?: rgbaHexToSignedInt(appColors["background"]!!))
        val primaryArgb = rgbaHexToSignedInt(appColors["brand"]!!).let { if (it != 0) it else accentColorInt }

        val rawJson = reader.rawLayoutJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        fun slotCode(prefix: String, side: String, redTypeFallback: String? = null): Int {
            if (rawJson != null) {
                val fromRed = redTypeFallback
                if (fromRed != null && reader.rawLayoutKind == com.yuemei.themebridge.model.AppKind.REEDEN) {
                    val idx = READINGO_SLOTS.indexOf(fromRed)
                    if (idx >= 0) return idx
                }
                val tipKey = prefix + if (side == "Center") "Middle" else side
                if (rawJson.has("tip$tipKey")) {
                    return tipCodeToReadingoSlot(rawJson.optInt("tip$tipKey", 0), rawJson.optString("customTip$tipKey", ""))
                }
                val rk = "statusItemType$prefix$side"
                if (rawJson.has(rk)) {
                    val t = rawJson.optString(rk, "none")
                    val idx = READINGO_SLOTS.indexOf(t)
                    if (idx >= 0) return idx
                    return if (t == "custom") {
                        tipCodeToReadingoSlot(18, rawJson.optString("customTemplate$rk", ""))
                    } else 0
                }
            }
            return 0
        }

        val headerLeft = slotCode("Header", "Left")
        val headerCenter = slotCode("Header", "Center")
        val headerRight = slotCode("Header", "Right")
        val footerLeft = slotCode("Footer", "Left")
        val footerCenter = slotCode("Footer", "Center")
        val footerRight = slotCode("Footer", "Right")
        val headerVisible = headerLeft != 0 || headerCenter != 0 || headerRight != 0 || (reader.headerMode ?: -1) != 2 && reader.headerMode == 1
        val footerVisible = footerLeft != 0 || footerCenter != 0 || footerRight != 0 || reader.footerMode == 0

        val linePadding = ReaderLayout.extraToReadingoLine(reader.lineSpacing, fontSize)
        val paraPadding = ReaderLayout.extraToReadingoPara(reader.lineSpacing, reader.paragraphSpacing, fontSize)
        val absTitleSize = when {
            reader.titleSize == null -> (fontSize + 3).roundToInt()
            reader.titleSizeRelative == true -> fontSize.roundToInt() + reader.titleSize
            else -> reader.titleSize
        }.coerceAtLeast(1)

        val ulMode = reader.underlineMode ?: 0
        val showUnderline = ulMode > 0
        val ulBaseHex = (if (isNight) reader.underlineColorNight ?: reader.underlineColor else reader.underlineColor)
            ?: (if (ulMode > 0) mode.textColor else null)
        val ulInt = ulBaseHex?.let { ColorUtils.parse(it) } ?: -3355444
        val hasCustomUl = ulBaseHex != null
        val trackingEm = reader.letterSpacing ?: 0f
        val headerFont = (reader.headerFontSize ?: 12)
        val footerFont = (reader.footerFontSize ?: 12)
        val bodyLeft = (reader.paddingLeft ?: 24)
        val bodyRight = (reader.paddingRight ?: 24)
        val bodyTop = (reader.paddingTop ?: 16)
        val bodyBottom = (reader.paddingBottom ?: 16)

        val indentCode = when (reader.paragraphIndent) {
            "" -> 0
            "　" -> 1
            else -> 2
        }

        val o = JSONObject()
        o.put("backgroundImageDrawMode", 2)
        o.put("useIndependentStyle", true)
        o.put("followGlobalBodyFontSettings", false)
        o.put("themeSource", 2)
        o.put("themeType", 3)
        o.put("isBackgroundScrollable", false)
        o.put("horizontalSwipeTextFollowBackground", false)
        val tipH = (if (isNight) reader.tipHeaderColorNight ?: reader.tipHeaderColor else reader.tipHeaderColor)
        val tipF = (if (isNight) reader.tipFooterColorNight ?: reader.tipFooterColor else reader.tipFooterColor)
        o.put("headerColor", ColorUtils.parse(tipH) ?: textColorInt)
        o.put("footerColor", ColorUtils.parse(tipF) ?: textColorInt)
        o.put("highlightColor", accentColorInt)
        o.put("selectionColor", accentColorInt)
        o.put("selectedTextColor", if (ReaderLayout.brightnessOf(primaryArgb) > 145) -16777216 else -1)
        o.put("selectedBackgroundColor", primaryArgb)
        val titleTop = reader.titleTopSpacing ?: 0
        o.put("themeChapterTitleSpacing", titleTop)
        o.put("chapterTitleTopSpacing", titleTop)
        o.put("chapterTitleBottomSpacing", reader.titleBottomSpacing ?: 20)
        o.put("chapterTitleFakeBoldText", (reader.titleWeight ?: if (reader.titleBold == true) 700 else 400) >= 700)
        o.put("chapterTitleColor", ColorUtils.parse(if (isNight) reader.titleColorNight ?: reader.titleColor else reader.titleColor) ?: textColorInt)
        o.put("titleColor", o.getInt("chapterTitleColor"))
        o.put("chapterTitleAlignment", if (reader.titleMode == 1) "center" else "left")
        o.put("chapterTitleFontSize", absTitleSize)
        o.put("chapterTitleCharSpace", Math.round(maxOf(0.1, 1.0 + trackingEm.toDouble()) * 1_000_000.0) / 1_000_000.0)
        o.put("bgColor", bgColorInt)
        o.put("bgName", bgFileName ?: "")
        o.put("bottomPadding", bodyBottom)
        o.put("topPadding", bodyTop)
        o.put("brightness", 0)
        o.put("chapterTitleShadowDx", 1)
        o.put("chapterTitleShadowDy", 1)
        o.put("chapterTitleShadowRadius", 0)
        o.put("charSpace", Math.round(maxOf(0.1, 1.0 + trackingEm.toDouble()) * 1_000_000.0) / 1_000_000.0)
        o.put("deletable", true)
        o.put("fontFamily", "")
        o.put("fontSize", fontSize)
        o.put("footerCenter", footerCenter)
        o.put("footerFontSize", footerFont)
        o.put("footerLeft", footerLeft)
        o.put("footerOffset", if (footerVisible) 0 else 0)
        o.put("footerPaddingLeft", 0)
        o.put("footerPaddingRight", 0)
        o.put("footerRight", footerRight)
        o.put("headerCenter", headerCenter)
        o.put("headerFontSize", headerFont)
        o.put("headerLeft", headerLeft)
        o.put("headerOffset", if (headerVisible) 0 else 0)
        o.put("headerPaddingLeft", 0)
        o.put("headerPaddingRight", 0)
        o.put("headerRight", headerRight)
        o.put("isFakeBoldText", (reader.textWeight ?: if (reader.bold == true) 700 else 400) >= 700)
        o.put("leftPadding", bodyLeft)
        o.put("linePadding", linePadding)
        o.put(
            "lineStyle", JSONObject()
                .put("colorIndex", 0).put("distance", 5).put("dx1", 5).put("dx2", 10).put("dy1", 0)
                .put("endColor", ulInt).put("followTextColor", !hasCustomUl)
                .put("highlightCornerRadius", 0).put("highlightGlowStrength", 0)
                .put("highlightHorizontalPadding", 0).put("highlightVerticalOffset", 0)
                .put("lineWidth", (reader.underlineStrokeWidth ?: 1f).toDouble()).put("startColor", ulInt).put("type", 2)
        )
        o.put("maskOnReader", true)
        o.put("mode", 0)
        o.put("name", name)
        o.put("paraPadding", paraPadding)
        o.put("rightPadding", bodyRight)
        o.put("screenOnTime", 0)
        o.put("showUnderline", showUnderline)
        o.put("showBodyUnderline", showUnderline)
        o.put("showChapterTitleUnderline", showUnderline)
        o.put("textColor", textColorInt)
        o.put("textShadowDx", 1)
        o.put("textShadowDy", 1)
        o.put("textShadowRadius", 0)
        // 额外写入 paragraphIndent 整型提示（Gson 忽略未知字段；便于本 App 无损回读）
        o.put("paragraphIndent", indentCode)
        return o
    }

    fun build(theme: UnifiedTheme, assets: AssetSource): Pair<ByteArray, List<String>> {
        val warnings = ArrayList<String>()
        val entries = LinkedHashMap<String, ByteArray>()
        val name = ThemeEncoder.safeName(theme.name)
        val themeId = makeShortId()
        val reader = theme.reader

        val themeObj = JSONObject()
        themeObj.put("0", themeId)
        themeObj.put("1", name)
        val legacyColors = JSONObject()
        val legacySettings = JSONObject()
        val legacyBg = JSONObject()
        val androidExt = JSONObject()
            .put("ver", 2)
            .put("creator", "")
            .put("intro", "")
        val extra = JSONObject()
        androidExt.put("extra", extra)

        val androidObj = JSONObject().put("platform", "android").put("ver", 2)

        for (isNight in listOf(false, true)) {
            val key = if (isNight) "dark" else "light"
            val m = if (isNight) theme.dark else theme.light
            val colors = readingoColors(m, isNight)
            val bgAsset = if (isNight) theme.assets.bgDark else theme.assets.bgLight
            val bgBytes = bgAsset?.let { assets.load(it) }
            var appBgPath: String? = null
            if (bgBytes != null) {
                appBgPath = "${themeId}_$key.bg"
                entries[appBgPath] = bgBytes
            }
            androidExt.put(
                key, JSONObject()
                    .put("colors", JSONObject(colors))
                    .put(
                        "settings", JSONObject()
                            .put("coverOpacity", 1)
                            .put("cardShowsBorder", true)
                            .put("lightStatusBar", ReaderLayout.brightnessOf(rgbaHexToSignedInt(colors["background"]!!)) > 145)
                            .put("statusBarStyle", if (ReaderLayout.brightnessOf(rgbaHexToSignedInt(colors["background"]!!)) > 145) "light" else "dark")
                    )
                    .apply { if (appBgPath != null) put("backgroundImage", appBgPath) }
            )

            val indices = if (isNight) listOf("6", "8", "14", "16", "20", "22", "24", "26", "28", "30")
                else listOf("5", "7", "13", "15", "19", "21", "23", "25", "27", "29")
            val colorKeys = listOf("brand", "background", "surface", "surfaceElevated", "textPrimary", "textSecondary", "textTertiary", "onBrand", "divider", "outline")
            for ((idx, ck) in indices.zip(colorKeys)) legacyColors.put(idx, colors[ck])

            val bgLightIsLight = ReaderLayout.brightnessOf(rgbaHexToSignedInt(colors["background"]!!)) > 145
            legacySettings.put(if (isNight) "40" else "39", 1)
            legacySettings.put(if (isNight) "42" else "41", true)
            legacySettings.put(if (isNight) "44" else "43", if (bgLightIsLight) "light" else "dark")
            if (appBgPath != null) legacyBg.put(if (isNight) "46" else "45", appBgPath)

            // 封面图集
            val coverList = (if (isNight) theme.assets.coverDark else theme.assets.coverLight).ifEmpty {
                if (isNight) theme.assets.coverLight else theme.assets.coverDark
            }
            val coverFiles = JSONArrayOrEmpty()
            val coverDirId = UUID.randomUUID().toString()
            coverList.forEachIndexed { idx, ref ->
                val bytes = assets.load(ref) ?: return@forEachIndexed
                val ext = ZipUtils.imageExt(bytes).removePrefix(".").let { if (it == "img") "png" else it }
                val p = "android/covers/$coverDirId/cover_${idx + 1}.$ext"
                entries[p] = bytes
                coverFiles.put(p)
            }
            if (coverFiles.length() > 0) {
                val profileName = name + if (isNight) "-夜间" else ""
                androidObj.put(if (isNight) "coverDark" else "coverLight", JSONObject().put("files", coverFiles).put("name", profileName))
                extra.put(if (isNight) "themeCoverSetDark" else "themeCoverSetLight", "uid:$coverDirId")
                if (!extra.has("themeCoverSet")) extra.put("themeCoverSet", "uid:$coverDirId")
            }

            // 底栏 4 个入口图标：shelf / library / statistic / my
            val nav = theme.assets.navIcons
            val tabMapping = linkedMapOf(
                "shelf" to listOf("home", "bookshelf"),
                "library" to listOf("bookshelf", "explore"),
                "statistic" to listOf("explore", "bookshelf"),
                "my" to listOf("my"),
            )
            val tabFiles = JSONArrayOrEmpty()
            val tabId = makeShortId()
            for ((target, candidates) in tabMapping) {
                val normalKey = candidates.firstNotNullOfOrNull { c -> if (nav.containsKey(c)) c else null } ?: continue
                val normalRef = nav[normalKey] ?: continue
                val selectedRef = nav["$normalKey.selected"] ?: nav[candidates.first()]?.let { nav["${candidates.first()}.selected"] } ?: normalRef
                for ((state, ref) in listOf("normal" to normalRef, "selected" to selectedRef)) {
                    val bytes = assets.load(ref) ?: continue
                    val ext = ZipUtils.imageExt(bytes).removePrefix(".").let { if (it == "img") "png" else it }
                    val p = "android/tab/$key/icon_${target}_$state.$ext"
                    entries[p] = bytes
                    tabFiles.put(p)
                }
            }
            if (tabFiles.length() > 0) {
                val profileName = name + if (isNight) "-夜间" else ""
                androidObj.put(if (isNight) "tabBarProfileDark" else "tabBarProfileLight", JSONObject().put("files", tabFiles).put("name", profileName))
                extra.put(if (isNight) "themeTabSchemeDark" else "themeTabSchemeLight", "id:$tabId")
                if (!extra.has("themeTabScheme")) extra.put("themeTabScheme", "id:$tabId")
            }
            extra.put(if (isNight) "shelfHeaderImageDarkID" else "shelfHeaderImageLightID", "none")
            if (!extra.has("shelfHeaderImageID")) extra.put("shelfHeaderImageID", "none")

            // 阅读样式 RSConfig + 背景图
            if (reader != null && !reader.isEmpty()) {
                val baseReaderName = name
                val readerName = if (isNight) "${baseReaderName}_dark" else baseReaderName
                val rMode = if (isNight) reader.dark else reader.light
                val rBgRef = if (isNight) reader.dark.bgImage ?: reader.light.bgImage else reader.light.bgImage
                val rBgBytes = rBgRef?.let { assets.load(it) }
                var readerBgPath: String? = null
                if (rBgBytes != null) {
                    val ext = ZipUtils.imageExt(rBgBytes).removePrefix(".").let { if (it == "img") "png" else it }
                    readerBgPath = "android/reader/$readerName.$ext"
                    entries[readerBgPath] = rBgBytes
                }
                val cfg = rsConfig(reader, rMode, colors, isNight, readerName, readerBgPath?.substringAfterLast('/'))
                val cfgPath = "android/reader/config_$key.json"
                entries[cfgPath] = cfg.toString(2).toByteArray(Charsets.UTF_8)

                if (!androidObj.has("readerTheme")) androidObj.put("readerTheme", JSONObject().put("name", name))
                val rt = androidObj.getJSONObject("readerTheme")
                rt.put(if (isNight) "darkConfigName" else "lightConfigName", readerName)
                rt.put(if (isNight) "darkConfigPath" else "lightConfigPath", cfgPath)
                if (readerBgPath != null) rt.put(if (isNight) "backgroundImagePathDark" else "backgroundImagePathLight", readerBgPath)
                extra.put(if (isNight) "themeReaderConfigDark" else "themeReaderConfigLight", readerName)
            }
        }
        if (theme.assets.coverLight.isNotEmpty() || theme.assets.coverDark.isNotEmpty()) {
            warnings.add("Readingo 封面图集已写入包内，是否显示取决于本机 Readingo 对主题封面组的加载方式")
        }

        extra.put("themeAppFont", "")
        themeObj.put("2", legacyColors)
        themeObj.put("3", legacySettings)
        themeObj.put("4", legacyBg)
        themeObj.put("ver", 1)
        themeObj.put("platform", "android")
        themeObj.put("androidExt", androidExt)

        entries["theme.json"] = themeObj.toString().toByteArray(Charsets.UTF_8)
        entries["android.json"] = androidObj.toString().toByteArray(Charsets.UTF_8)
        // theme.json 与 android.json 放在最前更符合原包习惯（zip 顺序对 JSZip/org.json 无影响，仅可读性）
        val ordered = LinkedHashMap<String, ByteArray>()
        ordered["theme.json"] = entries.getValue("theme.json")
        ordered["android.json"] = entries.getValue("android.json")
        for ((k, v) in entries) if (k != "theme.json" && k != "android.json") ordered[k] = v
        return ZipUtils.zip(ordered) to warnings
    }

    private fun JSONArrayOrEmpty() = org.json.JSONArray()
}
