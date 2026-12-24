package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.Md3UiStyle
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
import com.yuemei.themebridge.model.ReaderStyle
import com.yuemei.themebridge.model.ThemeAssets
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONObject

/** 解析上下文：为新主题分配 id，并提供资源写入器。 */
class DecodeContext(
    val newId: () -> String,
    val sinkFor: (String) -> AssetSink,
    val now: () -> Long = { System.currentTimeMillis() },
)

object Md3Codec {

    private val NAV_KEYS = mapOf(
        "navigation.home" to "home",
        "navigation.bookshelf" to "bookshelf",
        "navigation.explore" to "explore",
        "navigation.rss" to "rss",
        "navigation.my" to "my",
        "navigation.home.selected" to "home.selected",
        "navigation.bookshelf.selected" to "bookshelf.selected",
        "navigation.explore.selected" to "explore.selected",
        "navigation.rss.selected" to "rss.selected",
        "navigation.my.selected" to "my.selected",
    )

    private val LEGACY_NAV_KEYS = mapOf(
        "navIconHome" to "home",
        "navIconBookshelf" to "bookshelf",
        "navIconExplore" to "explore",
        "navIconRss" to "rss",
        "navIconMy" to "my",
        "navIconHomeSelected" to "home.selected",
        "navIconBookshelfSelected" to "bookshelf.selected",
        "navIconExploreSelected" to "explore.selected",
        "navIconRssSelected" to "rss.selected",
        "navIconMySelected" to "my.selected",
    )

    fun isMd3Json(root: JSONObject): Boolean = root.has("appTheme") && root.has("themeMode")

    fun isMd3Obfuscated(root: JSONObject): Boolean = root.has("a") && root.has("A") && root.has("y0")

    /** 兼容旧版被 R8 混淆字段名导出的主题 JSON：还原成标准字段后再走常规解析。 */
    fun deobfuscate(root: JSONObject): JSONObject {
        val map = mapOf(
            "a" to "appTheme", "b" to "themeMode", "c" to "isPureBlack", "d" to "composeEngine",
            "e" to "paletteStyle", "f" to "materialVersion", "g" to "customMode", "h" to "customContrast",
            "i" to "launcherIcon", "j" to "isPredictiveBackEnabled", "k" to "fontScale",
            "l" to "enableDeepPersonalization", "m" to "cPrimary", "n" to "cNPrimary",
            "o" to "themeColor", "p" to "secondaryThemeColor", "q" to "primaryTextColor",
            "r" to "secondaryTextColor", "s" to "themeBackgroundColor", "t" to "labelContainerColor",
            "u" to "bookInfoInputColor", "v" to "containerOpacity", "w" to "enableItemDivider",
            "x" to "itemDividerWidth", "y" to "itemDividerLength", "z" to "itemDividerColor",
            "A" to "enableBlur", "B" to "enableProgressiveBlur", "C" to "topBarBlurRadius",
            "D" to "bottomBarBlurRadius", "E" to "topBarBlurAlpha", "F" to "bottomBarBlurAlpha",
            "G" to "bottomBarLensRadius", "H" to "topBarOpacity", "I" to "bottomBarOpacity",
            "J" to "enableCustomTagColors", "K" to "customTagColorsJson", "L" to "showHome",
            "M" to "showDiscovery", "N" to "showRss", "O" to "showStatusBar", "P" to "swipeAnimation",
            "Q" to "showBottomView", "R" to "useFloatingBottomBar", "S" to "useFloatingBottomBarLiquidGlass",
            "T" to "tabletInterface", "U" to "labelVisibilityMode", "V" to "defaultHomePage",
            "W" to "navIconHome", "X" to "navIconBookshelf", "Y" to "navIconExplore", "Z" to "navIconRss",
            "a0" to "navIconMy", "b0" to "useMiuixMonet", "c0" to "useFlexibleTopAppBar",
            "d0" to "bgImageLight", "e0" to "bgImageDark", "f0" to "bgImageBlurring", "g0" to "bgImageNBlurring",
            "h0" to "appFontPath", "i0" to "coverLoadOnlyWifi", "j0" to "coverUseDefault",
            "k0" to "coverShowShadow", "l0" to "coverShowStroke", "m0" to "coverDefaultColor",
            "n0" to "coverDefaultImage", "o0" to "coverTextColor", "p0" to "coverShadowColor",
            "q0" to "coverShowName", "r0" to "coverShowAuthor", "s0" to "coverDefaultImageDark",
            "t0" to "coverTextColorN", "u0" to "coverShadowColorN", "v0" to "coverShowNameN",
            "w0" to "coverShowAuthorN", "x0" to "coverInfoOrientation", "y0" to "assets",
        )
        val out = JSONObject()
        for (k in root.keys()) {
            val target = map[k] ?: k
            out.put(target, root.get(k))
        }
        return out
    }

    private fun isTransparentColor(o: JSONObject, key: String): Boolean {
        if (!o.has(key) || o.isNull(key)) return false
        return when (val v = o.opt(key)) {
            is Number -> v.toInt() == 0
            is String -> v.trim().lowercase() in setOf("0", "#00000000", "transparent")
            else -> false
        }
    }

    private fun parseUiStyle(o: JSONObject): Md3UiStyle = Md3UiStyle(
        showHome = o.boolOrNull("showHome") ?: true,
        showDiscovery = o.boolOrNull("showDiscovery") ?: true,
        showRss = o.boolOrNull("showRss") ?: true,
        showBottomView = o.boolOrNull("showBottomView") ?: true,
        navOrder = o.str("mainNavigationOrder")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.ifEmpty { null } ?: listOf("home", "bookshelf", "explore", "rss", "my"),
        labelVisibilityMode = o.str("labelVisibilityMode") ?: "auto",
        useFloatingBottomBar = o.boolOrNull("useFloatingBottomBar") ?: true,
        liquidGlass = o.boolOrNull("useFloatingBottomBarLiquidGlass") ?: true,
        bottomBarOpacity = o.intOrNull("bottomBarOpacity") ?: 94,
        bottomBarBlurAlpha = o.intOrNull("bottomBarBlurAlpha") ?: 40,
        topBarBlurRadius = o.intOrNull("topBarBlurRadius") ?: 29,
        topBarBlurAlpha = o.intOrNull("topBarBlurAlpha") ?: 73,
        topBarOpacity = o.intOrNull("topBarOpacity") ?: 100,
        showStatusBar = o.boolOrNull("showStatusBar") ?: true,
        coverShowName = o.boolOrNull("coverShowName") ?: false,
        coverShowAuthor = o.boolOrNull("coverShowAuthor") ?: false,
        coverShowShadow = o.boolOrNull("coverShowShadow") ?: false,
        coverShowStroke = o.boolOrNull("coverShowStroke") ?: true,
        defaultHomePage = o.str("defaultHomePage") ?: "bookshelf",
    )

    private fun modeOf(o: JSONObject, night: Boolean): ModeColors {
        fun c(k: String) = colorFromJson(o, k)?.let { ColorUtils.hex(it) }
        val divider = if (o.boolOrNull("enableItemDivider") == true) c("itemDividerColor") else null
        val dayTransparent = isTransparentColor(o, "themeBackgroundColor")
        val nightTransparent = if (o.has("themeBackgroundColorNight")) isTransparentColor(o, "themeBackgroundColorNight") else dayTransparent
        return if (!night) {
            ModeColors(
                primary = c("cPrimary") ?: c("themeColor"),
                background = if (dayTransparent) null else c("themeBackgroundColor"),
                surface = c("labelContainerColor"),
                onBackground = c("primaryTextColor"),
                onSurfaceVariant = c("secondaryTextColor"),
                // secondaryThemeColor 为 0 时表示由主色色调板派生，此时回退用 bookshelfCardColor 作栏色参考
                bottomBar = c("secondaryThemeColor") ?: c("bookshelfCardColor"),
                shelf = c("bookshelfCardColor"),
                divider = divider,
                inputBackground = c("bookInfoInputColor"),
                backgroundTransparent = dayTransparent,
            )
        } else {
            ModeColors(
                primary = c("cNPrimary") ?: c("themeColorNight") ?: c("themeColor"),
                background = if (nightTransparent) null else (c("themeBackgroundColorNight") ?: c("themeBackgroundColor")),
                surface = c("labelContainerColorNight") ?: c("labelContainerColor"),
                onBackground = c("primaryTextColorNight") ?: c("primaryTextColor"),
                onSurfaceVariant = c("secondaryTextColorNight") ?: c("secondaryTextColor"),
                bottomBar = c("secondaryThemeColorNight") ?: c("secondaryThemeColor") ?: c("bookshelfCardColorDark") ?: c("bookshelfCardColor"),
                shelf = c("bookshelfCardColorDark") ?: c("bookshelfCardColor"),
                divider = divider,
                inputBackground = c("bookInfoInputColor"),
                backgroundTransparent = nightTransparent,
            )
        }
    }

    /**
     * 解析 MD3 应用主题（ThemeExportData）。
     * @param assets 资源字节：key 为标准资源键（background.light / navigation.home …）或旧版字段名（bgImageLight …）
     */
    fun decodeData(
        root: JSONObject,
        fallbackName: String,
        assets: Map<String, ByteArray>,
        ctx: DecodeContext,
        sourceFormat: String,
        extraNotes: List<String> = emptyList(),
        hasLight: Boolean = true,
        hasDark: Boolean = true,
    ): UnifiedTheme {
        val id = ctx.newId()
        val sink = ctx.sinkFor(id)
        val notes = extraNotes.toMutableList()

        val rawLight = if (hasLight) modeOf(root, false) else ModeColors()
        val rawDark = if (hasDark) modeOf(root, true) else ModeColors()
        val (light, dark) = ColorUtils.complete(rawLight, rawDark)
        if (rawDark.isEmpty() && !rawLight.isEmpty()) notes.add("原主题只有浅色配色，已自动派生深色配色")
        if (rawLight.isEmpty() && !rawDark.isEmpty()) notes.add("原主题只有深色配色，已自动派生浅色配色")

        val out = ThemeAssets()
        var bgLight: String? = null
        var bgDark: String? = null
        var panelLight: String? = null
        var panelDark: String? = null
        var bookInfoLight: String? = null
        var bookInfoDark: String? = null
        val nav = LinkedHashMap<String, String>()
        var font: String? = null
        val coverLight = ArrayList<String>()
        val coverDark = ArrayList<String>()

        for ((key, bytes) in assets) {
            if (bytes.isEmpty()) continue
            when {
                key == "background.light" || key == "bgImageLight" -> bgLight = sink.save("bgLight", bytes, ZipUtils.imageExt(bytes))
                key == "background.dark" || key == "bgImageDark" -> bgDark = sink.save("bgDark", bytes, ZipUtils.imageExt(bytes))
                key == "container.large.light" || key == "largeContainerBackgroundImageLight" ->
                    panelLight = sink.save("panelLight", bytes, ZipUtils.imageExt(bytes))
                key == "container.large.dark" || key == "largeContainerBackgroundImageDark" ->
                    panelDark = sink.save("panelDark", bytes, ZipUtils.imageExt(bytes))
                key == "container.item.light" || key == "itemBackgroundImageLight" ->
                    bookInfoLight = sink.save("bookInfoLight", bytes, ZipUtils.imageExt(bytes))
                key == "container.item.dark" || key == "itemBackgroundImageDark" ->
                    bookInfoDark = sink.save("bookInfoDark", bytes, ZipUtils.imageExt(bytes))
                key == "font.app" || key == "appFontPath" -> font = sink.save("font", bytes, ".ttf")
                key in NAV_KEYS -> nav[NAV_KEYS.getValue(key)] = sink.save("nav_" + NAV_KEYS.getValue(key).replace('.', '_'), bytes, ZipUtils.imageExtOrSvg(bytes))
                key in LEGACY_NAV_KEYS -> nav[LEGACY_NAV_KEYS.getValue(key)] = sink.save("nav_" + LEGACY_NAV_KEYS.getValue(key).replace('.', '_'), bytes, ZipUtils.imageExtOrSvg(bytes))
                key.startsWith("coverDefaultImageDark") -> coverDark.add(sink.save("coverDark_${coverDark.size}", bytes, ZipUtils.imageExt(bytes)))
                key.startsWith("coverDefaultImage") -> coverLight.add(sink.save("coverLight_${coverLight.size}", bytes, ZipUtils.imageExt(bytes)))
                else -> notes.add("未识别的主题资源：$key")
            }
        }

        // 字体兜底：manifest.assets 没写标准 font.app 键，但包内带了字体文件
        if (font == null) {
            val fontEntry = assets.entries.firstOrNull { (k, v) -> k.contains("font", true) && isFontBytes(v, k) }
                ?: assets.entries.firstOrNull { (_, v) -> isFontBytes(v, null) }
            if (fontEntry != null) font = sink.save("font", fontEntry.value, ".ttf")
        }

        // 配置里记录了路径但没内嵌对应资源时提示用户
        val missingLight = root.str("bgImageLight")?.isNotBlank() == true && bgLight == null
        val missingDark = root.str("bgImageDark")?.isNotBlank() == true && bgDark == null
        if (missingLight || missingDark) notes.add("原主题只保存了本机图片路径，未内嵌图片，对应模式的背景图无法迁移")

        val cardRadius = if (root.boolOrNull("overrideBaseCardCornerRadius") == true) {
            root.floatOrNull("baseCardCornerRadius")?.takeIf { it > 0f && it <= 40f }
        } else null
        val cardBorder = root.boolOrNull("overrideBaseCardBorder") == true
        val cardBorderColor = if (cardBorder) {
            colorFromJson(root, "baseCardBorderColor")?.takeIf { it != 0 }?.let { ColorUtils.hex(it) }
        } else null
        val bgBlur = root.intOrNull("bgImageBlurring")?.takeIf { it > 0 }
        val containerBgOpacity = root.intOrNull("appColumnBackgroundOpacity")?.takeIf { it in 0..99 }
        val containerOpacity = root.intOrNull("containerOpacity")?.takeIf { it in 0..99 }

        return UnifiedTheme(
            id = id,
            name = root.str("name") ?: fallbackName,
            source = AppKind.MD3,
            sourceFormat = sourceFormat,
            createdAt = ctx.now(),
            updatedAt = ctx.now(),
            light = light,
            dark = dark,
            assets = out.copy(
                bgLight = bgLight, bgDark = bgDark, panelLight = panelLight, panelDark = panelDark,
                bookInfoLight = bookInfoLight, bookInfoDark = bookInfoDark, navIcons = nav, font = font,
                coverLight = coverLight, coverDark = coverDark,
            ),
            notes = notes,
            cardRadius = cardRadius,
            cardBorder = cardBorder,
            cardBorderColor = cardBorderColor,
            bgBlur = bgBlur,
            containerBgOpacity = containerBgOpacity,
            containerOpacity = containerOpacity,
            themeModeHint = root.str("themeMode"),
            md3 = parseUiStyle(root),
        )
    }

    /** 按文件头/扩展名判断是不是字体文件（ttf / otf / ttc / woff）。 */
    fun isFontBytes(bytes: ByteArray, name: String?): Boolean {
        if (bytes.size < 12) return false
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (ext in setOf("ttf", "otf", "ttc", "woff", "woff2")) return true
        fun tag(i: Int) = ((bytes[i].toInt() and 0xFF) shl 24) or ((bytes[i + 1].toInt() and 0xFF) shl 16) or
            ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
        return when (tag(0)) {
            0x00010000, 0x4F54544F, 0x74727565, 0x74797031, 0x74746366 -> true // ttf / OTTO / true / typ1 / ttcf
            else -> false
        }
    }

    /** 旧版单文件 JSON：资源以 base64 放在 "assets" 对象里。 */
    fun decodeLegacyJson(rootIn: JSONObject, fallbackName: String, ctx: DecodeContext): UnifiedTheme {
        val root = if (isMd3Obfuscated(rootIn) && !isMd3Json(rootIn)) deobfuscate(rootIn) else rootIn
        val assets = LinkedHashMap<String, ByteArray>()
        root.obj("assets")?.let { obj ->
            for (k in obj.keys()) {
                b64Decode(obj.str(k))?.let { assets[k] = it }
            }
        }
        return decodeData(root, fallbackName, assets, ctx, "MD3 主题 JSON")
    }

    /** 主题包 zip：manifest.json + assets 映射。 */
    fun decodeZip(entries: Map<String, ByteArray>, fallbackName: String, ctx: DecodeContext): List<UnifiedTheme> {
        val manifestBytes = entries.entries.firstOrNull {
            it.key == "manifest.json" || it.key.endsWith("/manifest.json")
        }?.value ?: return emptyList()
        val manifest = parseJson(manifestBytes) as? JSONObject ?: return emptyList()
        val config = manifest.obj("config") ?: JSONObject()
        val baseDir = entries.keys.firstOrNull { it.endsWith("manifest.json") }?.substringBeforeLast("manifest.json", "") ?: ""
        val assets = LinkedHashMap<String, ByteArray>()
        fun findEntry(path: String?): ByteArray? {
            if (path.isNullOrBlank() || path.startsWith("http", true) || path.startsWith("content://")) return null
            return entries[path] ?: entries[baseDir + path] ?: entries.entries.firstOrNull { it.key.endsWith("/$path") }?.value
        }
        manifest.obj("assets")?.let { map ->
            for (key in map.keys()) {
                val path = map.str(key) ?: continue
                findEntry(path)?.let { assets[key] = it }
            }
        }
        // 兼容只有 config.navIconHome 路径而 manifest.assets 没写 navigation.* 的主题包
        for ((legacyKey, md3Short) in LEGACY_NAV_KEYS) {
            val navAssetKey = NAV_KEYS.entries.firstOrNull { it.value == md3Short }?.key ?: continue
            if (!assets.containsKey(navAssetKey)) {
                findEntry(config.str(legacyKey))?.let { assets[navAssetKey] = it }
            }
        }
        if (!assets.containsKey("background.dark")) {
            manifest.obj("assets")?.str("background.night")?.let { p -> findEntry(p)?.let { assets["background.dark"] = it } }
        }
        // 包内带了字体文件但 manifest.assets 没登记（或用了别的键名）时兜底识别
        if (!assets.containsKey("font.app") && !assets.containsKey("appFontPath")) {
            entries.entries.firstOrNull { (k, v) ->
                !k.startsWith("__MACOSX/") && !k.endsWith(".json") && isFontBytes(v, k)
            }?.let { assets["font.app"] = it.value }
        }
        val notes = ArrayList<String>()
        val presence = manifest.obj("modePresence")
        val themeMode = config.str("themeMode") ?: "0"
        val hasLight = if (presence?.has("light") == true) presence.optBoolean("light", true) else themeMode != "2"
        val hasDark = if (presence?.has("dark") == true) presence.optBoolean("dark", true) else themeMode != "1"
        if (!hasDark && hasLight) notes.add("主题包标记为仅日间模式（themeMode=1），深色配色按日间自动派生")
        if (!hasLight && hasDark) notes.add("主题包标记为仅夜间模式（themeMode=2），浅色配色按夜间自动派生")
        val theme = decodeData(config, manifest.str("name") ?: fallbackName, assets, ctx, "MD3 主题包 (.zip)", notes, hasLight = hasLight, hasDark = hasDark)

        // 封面图集
        val covers = LinkedHashMap<String, String>()
        val coverLight = theme.assets.coverLight.toMutableList()
        val coverDark = theme.assets.coverDark.toMutableList()
        val sink = ctx.sinkFor(theme.id)
        manifest.arr("coverAlbums")?.let { albums ->
            for (i in 0 until albums.length()) {
                val album = albums.optJSONObject(i) ?: continue
                fun handle(group: String, isDark: Boolean) {
                    val list = album.arr(group) ?: return
                    for (j in 0 until list.length()) {
                        val p = list.optJSONObject(j)?.str("path") ?: continue
                        val bytes = entries[p] ?: entries[baseDir + p] ?: entries.entries.firstOrNull { it.key.endsWith("/$p") }?.value ?: continue
                        val saved = sink.save(
                            if (isDark) "coverDark_${coverDark.size}" else "coverLight_${coverLight.size}",
                            bytes, ZipUtils.imageExt(bytes)
                        )
                        if (isDark) coverDark.add(saved) else coverLight.add(saved)
                    }
                }
                handle("lightImages", false)
                handle("darkImages", true)
            }
        }
        if (coverLight.isNotEmpty() || coverDark.isNotEmpty()) {
            notes.add("主题包含封面图集：日间 ${coverLight.size} 张 / 夜间 ${coverDark.size} 张，转换到 MD3 时会一并带上")
        }
        return listOf(theme.copy(assets = theme.assets.copy(coverLight = coverLight, coverDark = coverDark), notes = theme.notes + notes))
    }

    /** MD3 阅读样式包（readConfig.json + 背景图）或裸的排版配置 JSON。 */
    fun decodeReadStyle(root: JSONObject, assets: Map<String, ByteArray>, fallbackName: String, ctx: DecodeContext): UnifiedTheme {
        val id = ctx.newId()
        val sink = ctx.sinkFor(id)
        val notes = ArrayList<String>()
        val name = root.str("name")?.ifBlank { null } ?: fallbackName

        fun mode(prefix: String): Pair<ReaderMode, String?> {
            val type = root.intOrNull("bgType$prefix") ?: 0
            val rawBg = root.str("bgStr$prefix").orEmpty()
            var bgImage: String? = null
            val bgColor: String?
            if (type == 0) {
                bgColor = ColorUtils.normalize(rawBg) ?: if (prefix.isEmpty()) "#FFEEEEEE" else "#FF000000"
            } else {
                val file = rawBg.substringAfterLast('/')
                val bytes = assets[file] ?: assets.entries.firstOrNull { it.key.endsWith("/$file") }?.value
                if (bytes != null) {
                    bgImage = sink.save(if (prefix.isEmpty()) "readerBgLight" else "readerBgDark", bytes, ZipUtils.imageExt(bytes))
                    bgColor = null
                } else {
                    bgColor = if (prefix.isEmpty()) "#FFEEEEEE" else "#FF000000"
                    notes.add("阅读样式引用了背景图但包内没有对应文件，已回退为纯色背景")
                }
            }
            val text = ColorUtils.normalize(root.str("textColor$prefix")) ?: if (prefix.isEmpty()) "#FF3E3D3B" else "#FFADADAD"
            val accent = ColorUtils.normalize(root.str("textAccentColor$prefix"))
            val alpha = root.intOrNull("bgAlpha$prefix") ?: root.intOrNull("bgAlpha") ?: 100
            return ReaderMode(bgColor = bgColor, bgImage = bgImage, textColor = text, accentColor = accent, bgAlpha = alpha) to bgImage
        }

        val (light, _) = mode("")
        val (dark, _) = mode("Night")
        val textWeight = root.intOrNull("textBold")?.let { ReaderLayout.normalizeLegadoWeight(it, 400) }
        val titleWeight = root.intOrNull("titleBold")?.let { ReaderLayout.normalizeLegadoWeight(it, 500) }
        fun tipColorHex(key: String): String? {
            val v = root.opt(key) ?: return null
            if (v is Number && v.toInt() != 0) return ColorUtils.hex(v.toInt())
            if (v is String && v.isNotBlank()) {
                val c = ColorUtils.parse(v)
                if (c != null && (c ushr 24) != 0) return ColorUtils.hex(c)
            }
            return null
        }
        val underlineMode = when {
            root.has("underlineMode") && !root.isNull("underlineMode") -> root.intOrNull("underlineMode")
            root.has("underline") -> if (root.optBoolean("underline", false)) (if (root.optBoolean("dottedLine", false)) 2 else 1) else 0
            else -> null
        }
        val reader = ReaderStyle(
            light = light, dark = dark,
            fontSize = root.intOrNull("textSize"),
            lineSpacing = root.intOrNull("lineSpacingExtra"),
            paragraphSpacing = root.intOrNull("paragraphSpacing"),
            bold = textWeight?.let { it >= 600 },
            paddingLeft = root.intOrNull("paddingLeft"),
            paddingRight = root.intOrNull("paddingRight"),
            letterSpacing = root.floatOrNull("letterSpacing"),
            paragraphIndent = root.str("paragraphIndent"),
            titleMode = root.intOrNull("titleMode"),
            titleSize = root.intOrNull("titleSize"),
            titleSizeRelative = root.boolOrNull("titleSizeRelative"),
            titleBold = titleWeight?.let { it >= 600 },
            pageAnim = root.intOrNull("pageAnim")?.takeIf { it >= 0 },
            textWeight = textWeight,
            titleWeight = titleWeight,
            paddingTop = root.intOrNull("paddingTop"),
            paddingBottom = root.intOrNull("paddingBottom"),
            titleTopSpacing = root.intOrNull("titleTopSpacing"),
            titleBottomSpacing = root.intOrNull("titleBottomSpacing"),
            bgAlphaNight = root.intOrNull("bgAlphaNight"),
            headerMode = root.intOrNull("headerMode"),
            footerMode = root.intOrNull("footerMode"),
            headerFontSize = root.intOrNull("headerFontSize"),
            footerFontSize = root.intOrNull("footerFontSize"),
            tipHeaderColor = tipColorHex("tipHeaderColor"),
            tipFooterColor = tipColorHex("tipFooterColor"),
            tipHeaderColorNight = tipColorHex("tipHeaderColorNight"),
            tipFooterColorNight = tipColorHex("tipFooterColorNight"),
            titleColor = tipColorHex("titleColor"),
            titleColorNight = tipColorHex("titleColorNight"),
            underlineColor = tipColorHex("underlineColor"),
            underlineColorNight = tipColorHex("underlineColorNight"),
            underlineMode = underlineMode,
            underlineStrokeWidth = root.floatOrNull("underlineStrokeWidth") ?: root.floatOrNull("underlineHeight"),
            underlineDashLength = root.floatOrNull("underlineDashLength") ?: root.floatOrNull("dottedBase"),
            underlineExtend = root.boolOrNull("underlineExtend"),
            rawLayoutJson = root.toString(),
            rawLayoutKind = AppKind.MD3,
        )

        fun modeColors(m: ReaderMode): ModeColors {
            val bg = ColorUtils.parse(m.bgColor) ?: ColorUtils.parse(light.bgColor) ?: 0xFFEEEEEE.toInt()
            val text = ColorUtils.parse(m.textColor) ?: ColorUtils.readableOn(bg)
            val accent = ColorUtils.parse(m.accentColor) ?: ColorUtils.parse(light.accentColor) ?: 0xFF834E00.toInt()
            return ModeColors(
                primary = ColorUtils.hex(accent),
                secondary = ColorUtils.hex(accent),
                background = ColorUtils.hex(bg),
                surface = ColorUtils.hex(ColorUtils.mix(bg, text, 0.06f)),
                onBackground = ColorUtils.hex(text),
                onSurfaceVariant = ColorUtils.hex(ColorUtils.mix(text, bg, 0.3f)),
                bottomBar = ColorUtils.hex(ColorUtils.mix(bg, text, 0.06f)),
            )
        }
        val (l, d) = ColorUtils.complete(modeColors(light), modeColors(dark))
        notes.add("这是 MD3 阅读样式包（只管正文页），已同时用阅读配色生成应用界面配色")
        // 阅读样式包里可以带字体文件（readConfig.textFont / titleFont 指向包内文件名）
        var font: String? = null
        val fontName = root.str("textFont")?.takeIf { it.isNotBlank() }
        if (fontName != null) {
            val bytes = assets[fontName] ?: assets.entries.firstOrNull { it.key.endsWith("/$fontName") }?.value
            if (bytes != null) {
                val ext = fontName.substringAfterLast('.', "").takeIf { it.isNotEmpty() }?.let { ".$it" } ?: ".ttf"
                font = sink.save("font", bytes, ext)
            }
        }
        if (font == null) {
            val entry = assets.entries.firstOrNull { (k, v) -> isFontBytes(v, k) }
            if (entry != null) {
                val ext = entry.key.substringAfterLast('.', "").takeIf { it.lowercase() in setOf("ttf", "otf", "ttc", "woff", "woff2") }?.let { ".$it" } ?: ".ttf"
                font = sink.save("font", entry.value, ext)
            }
        }
        return UnifiedTheme(
            id = id, name = name, source = AppKind.MD3, sourceFormat = "MD3 阅读样式包",
            createdAt = ctx.now(), updatedAt = ctx.now(),
            light = l, dark = d, reader = reader,
            assets = ThemeAssets(bgLight = reader.light.bgImage, bgDark = reader.dark.bgImage, font = font),
            notes = notes,
        )
    }

    fun isReadStyle(root: JSONObject): Boolean =
        root.has("bgStr") && (root.has("bgType") || root.has("textColor") || root.has("bgStrNight")) && !root.has("appTheme")
}
