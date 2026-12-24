package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ConversionOutcome
import com.yuemei.themebridge.model.GeneratedFile
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 把统一主题导出成各软件的美化格式。 */
object ThemeEncoder {

    private fun color(hex: String?): Int = ColorUtils.parse(hex) ?: 0
    private fun hexOrNull(hex: String?): String? = ColorUtils.parse(hex)?.let { ColorUtils.hex(it) }

    fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_").trim().trim('.').take(48).ifBlank { "theme" }

    private fun extOf(assetName: String?): String =
        assetName?.substringAfterLast('.', "")?.takeIf { it.length in 1..5 && it.all { c -> c.isLetterOrDigit() } }?.let { ".$it" } ?: ".jpg"

    // ---------------------------------------------------------------- MD3

    /**
     * MD3 自定义配色里 secondaryThemeColor 并不只是「辅助色」：
     * 顶栏（GlassDefaults.secondaryColorOr）与底栏（AppNavigationBar.hasCustomSecondary）都用它当底色。
     * 所以这里把各来源的「栏色」（Reeden 的 tabBackgroundColor/mutedColor、ARC 的 bottomBackground、
     * MD3 自己的 secondaryThemeColor）映射到它，而不是映射 Reeden 的 accentColor。
     */
    private fun md3BarColor(mode: ModeColors): Int {
        val bg = color(mode.background)
        val surf = ColorUtils.parse(mode.surface) ?: bg
        val fallback = ColorUtils.mix(bg, surf, 0.55f)
        val raw = ColorUtils.parse(mode.bottomBar) ?: fallback
        // 栏色本身带透明度时先合成到背景上，毛玻璃效果统一交给 enableBlur + opacity 控制
        return if (ColorUtils.alphaOf(raw) < 255) ColorUtils.compositeOver(raw, bg) else raw
    }

    private fun md3Config(theme: UnifiedTheme): JSONObject {
        val l = theme.light
        val d = theme.dark
        val o = JSONObject()
        o.put("appTheme", "12")            // 12 = Custom（自定义配色）
        o.put("themeMode", "0")            // 0 = 跟随系统（日/夜自动切换）
        o.put("isPureBlack", (color(d.background) and 0xFFFFFF) == 0)
        o.put("composeEngine", "material")
        o.put("paletteStyle", "tonalSpot")
        o.put("materialVersion", "material3")
        o.put("customMode", "tonalSpot")
        o.put("customContrast", "Default")
        o.put("launcherIcon", "ic_launcher")
        o.put("isPredictiveBackEnabled", true)
        o.put("fontScale", 10)
        o.put("enableDeepPersonalization", true)
        o.put("cPrimary", color(l.primary))
        o.put("cNPrimary", color(d.primary))
        o.put("themeColor", color(l.primary))
        o.put("secondaryThemeColor", md3BarColor(l))
        o.put("primaryTextColor", color(l.onBackground))
        o.put("secondaryTextColor", color(l.onSurfaceVariant))
        o.put("themeBackgroundColor", color(l.background))
        o.put("labelContainerColor", color(l.surface))
        o.put("themeColorNight", color(d.primary))
        o.put("secondaryThemeColorNight", md3BarColor(d))
        o.put("primaryTextColorNight", color(d.onBackground))
        o.put("secondaryTextColorNight", color(d.onSurfaceVariant))
        o.put("themeBackgroundColorNight", color(d.background))
        o.put("labelContainerColorNight", color(d.surface))
        o.put("bookInfoInputColor", color(l.inputBackground))
        o.put("bookInfoFollowCoverColor", true)
        o.put("bookInfoBackgroundBlur", "on")
        o.put("bookInfoAuthorSearchFallback", false)
        o.put("containerOpacity", (theme.containerOpacity ?: 100).coerceIn(0, 100))
        o.put("overrideBaseCardCornerRadius", theme.cardRadius != null)
        o.put("baseCardCornerRadius", theme.cardRadius ?: 16f)
        // 卡片描边：Reeden cardBorder + borderColor → MD3 卡片描边开关与颜色
        o.put("overrideBaseCardBorder", theme.cardBorder)
        o.put("baseCardBorderWidth", 1f)
        o.put("baseCardBorderColor", if (theme.cardBorder) color(theme.cardBorderColor ?: l.outline) else 0)
        o.put("baseCardBorderColorNight", if (theme.cardBorder) color(theme.cardBorderColor ?: d.outline) else 0)
        o.put("disableSplicedColumnGroupCornerRadius", true)
        o.put("enableItemDivider", l.divider != null)
        o.put("itemDividerWidth", 1f)
        o.put("itemDividerLength", 80f)
        o.put("itemDividerColor", color(l.divider))
        // 顶栏/底栏毛玻璃默认开启（对齐成熟转换工具的调校：顶栏 29、底栏 10、底栏不透明度 94），
        // 有背景图时透出背景，没有背景图时就是带一点模糊的纯色栏。
        // 顶栏开启模糊后由 blurAlpha 决定着色强度；底栏容器色 = 栏色 × bottomBarOpacity，再叠一层模糊着色。
        o.put("enableBlur", true)
        o.put("enableProgressiveBlur", true)
        o.put("topBarBlurRadius", 29)
        o.put("bottomBarBlurRadius", 10)
        o.put("topBarBlurAlpha", 73)
        o.put("bottomBarBlurAlpha", 40)
        o.put("bottomBarLensRadius", 24f)
        o.put("topBarOpacity", 100)
        o.put("bottomBarOpacity", 94)
        o.put("enableCustomTagColors", false)
        o.put("bookshelfCardColor", color(l.shelf))
        o.put("bookshelfCardColorDark", color(d.shelf))
        o.put("showHome", true)
        o.put("showDiscovery", true)
        o.put("showRss", true)
        o.put("showStatusBar", true)
        o.put("swipeAnimation", true)
        o.put("showBottomView", true)
        o.put("usePagerTopBar", false)
        o.put("useFloatingBottomBar", true)
        o.put("useFloatingBottomBarLiquidGlass", true)
        o.put("tabletInterface", "auto")
        o.put("labelVisibilityMode", "auto")
        o.put("defaultHomePage", "bookshelf")
        o.put("mainNavigationOrder", "home,bookshelf,explore,rss,my")
        o.put("navIconHome", "")
        o.put("navIconBookshelf", "")
        o.put("navIconExplore", "")
        o.put("navIconRss", "")
        o.put("navIconMy", "")
        o.put("navIconHomeSelected", "")
        o.put("navIconBookshelfSelected", "")
        o.put("navIconExploreSelected", "")
        o.put("navIconRssSelected", "")
        o.put("navIconMySelected", "")
        o.put("useMiuixMonet", false)
        o.put("useFlexibleTopAppBar", false)
        o.put("topBarButtonStyle", "tonal")
        o.put("mergeTopBarActions", false)
        o.put("mochiTopBarLiquidGlass", true)
        o.put("mochiScrollEdgeBlurEnabled", true)
        o.put("miuixTopBarLiquidGlass", false)
        o.put("useHyperOs4Components", false)
        o.put("bgImageLight", JSONObject.NULL)
        o.put("bgImageDark", JSONObject.NULL)
        o.put("bgImageBlurring", theme.bgBlur ?: 0)
        o.put("bgImageNBlurring", theme.bgBlur ?: 0)
        o.put("largeContainerBackgroundImageLight", JSONObject.NULL)
        o.put("largeContainerBackgroundImageDark", JSONObject.NULL)
        o.put("itemBackgroundImageLight", JSONObject.NULL)
        o.put("itemBackgroundImageDark", JSONObject.NULL)
        // 卡片背景图（container.large.*）：必须打开 enableContainerBackgroundImage 才会显示
        val hasContainerBg = theme.assets.panelLight != null || theme.assets.panelDark != null
        o.put("enableContainerBackgroundImage", hasContainerBg)
        o.put("appColumnBackgroundOpacity", (theme.containerBgOpacity ?: 100).coerceIn(0, 100))
        o.put("glassCardBackgroundOpacity", 100)
        o.put("appFontPath", JSONObject.NULL)
        o.put("selectedCoverAlbumId", JSONObject.NULL)
        o.put("coverLoadOnlyWifi", false)
        o.put("coverUseDefault", false)
        o.put("coverShowShadow", false)
        o.put("coverShowStroke", true)
        o.put("coverDefaultColor", true)
        o.put("coverDefaultImage", "")
        o.put("coverTextColor", -16777216)
        o.put("coverShadowColor", -16777216)
        o.put("coverShowName", true)
        o.put("coverShowAuthor", true)
        o.put("coverDefaultImageDark", "")
        o.put("coverTextColorN", -1)
        o.put("coverShadowColorN", -1)
        o.put("coverShowNameN", true)
        o.put("coverShowAuthorN", true)
        o.put("coverInfoOrientation", "0")
        return o
    }

    /**
     * 用 [accent] 按 [alpha] 透明度给图标整体叠色（保留原 alpha 形状），返回 PNG。
     * 依赖 android.graphics，JVM 单元测试里不可用时会返回 null（调用方跳过即可）。
     */
    private fun tintImage(bytes: ByteArray, accent: Int, alpha: Float): ByteArray? = runCatching {
        val src = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
        val out = android.graphics.Bitmap.createBitmap(src.width, src.height, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawBitmap(src, 0f, 0f, null)
        val paint = android.graphics.Paint().apply {
            color = accent
            this.alpha = (255 * alpha).coerceIn(0f, 1f).toInt()
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
        }
        canvas.drawRect(0f, 0f, src.width.toFloat(), src.height.toFloat(), paint)
        val bos = java.io.ByteArrayOutputStream()
        out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
        out.recycle()
        src.recycle()
        bos.toByteArray()
    }.getOrNull()

    private val MD3_NAV_EXPORT = listOf(
        "home" to "navIconHome", "bookshelf" to "navIconBookshelf", "explore" to "navIconExplore",
        "rss" to "navIconRss", "my" to "navIconMy",
        "home.selected" to "navIconHomeSelected", "bookshelf.selected" to "navIconBookshelfSelected",
        "explore.selected" to "navIconExploreSelected", "rss.selected" to "navIconRssSelected",
        "my.selected" to "navIconMySelected",
    )

    /** MD3 旧版单文件主题 JSON（资源 base64 内嵌，适合「从剪贴板导入」）。 */
    fun md3Json(theme: UnifiedTheme, assets: AssetSource): ByteArray {
        val o = md3Config(theme)
        val a = theme.assets
        val embedded = JSONObject()
        fun putB64(key: String, asset: String?) {
            val bytes = asset?.let { assets.load(it) } ?: return
            embedded.put(key, b64Encode(bytes))
        }
        putB64("bgImageLight", a.bgLight)
        putB64("bgImageDark", a.bgDark)
        putB64("largeContainerBackgroundImageLight", a.panelLight)
        putB64("largeContainerBackgroundImageDark", a.panelDark)
        putB64("itemBackgroundImageLight", a.bookInfoLight)
        putB64("itemBackgroundImageDark", a.bookInfoDark)
        for ((key, field) in MD3_NAV_EXPORT) putB64(field, a.navIcons[key])
        putB64("appFontPath", a.font)
        a.coverLight.forEachIndexed { i, name -> putB64(if (i == 0) "coverDefaultImage" else "coverDefaultImage_$i", name) }
        a.coverDark.forEachIndexed { i, name -> putB64(if (i == 0) "coverDefaultImageDark" else "coverDefaultImageDark_$i", name) }
        if (embedded.length() > 0) o.put("assets", embedded)
        return o.toString(2).toByteArray(Charsets.UTF_8)
    }

    /** MD3 主题包 zip：manifest.json + assets/…（MD3 新版主题管理里直接导入）。 */
    fun md3Zip(theme: UnifiedTheme, assets: AssetSource): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        val assetMap = JSONObject()
        val a = theme.assets

        fun putAsset(key: String, entryBase: String, asset: String?): String? {
            val bytes = asset?.let { assets.load(it) } ?: return null
            val path = entryBase + extOf(asset)
            entries[path] = bytes
            assetMap.put(key, path)
            return path
        }
        putAsset("background.light", "assets/background/light", a.bgLight)
        putAsset("background.dark", "assets/background/dark", a.bgDark)
        putAsset("container.large.light", "assets/container/large/light", a.panelLight)
        putAsset("container.large.dark", "assets/container/large/dark", a.panelDark)
        putAsset("container.item.light", "assets/container/item/light", a.bookInfoLight)
        putAsset("container.item.dark", "assets/container/item/dark", a.bookInfoDark)
        for ((key, _) in MD3_NAV_EXPORT) {
            val entry = "assets/navigation/" + key.replace('.', '-')
            putAsset("navigation.$key", entry, a.navIcons[key])
        }
        // 源主题只有普通态图标、没有选中态时，用主题主色叠一层（32% 透明度）生成选中态图标，
        // 避免 MD3 里选中/未选中长得一模一样（或直接缺图）。
        val accent = color(theme.light.primary)
        for ((key, _) in MD3_NAV_EXPORT) {
            if (!key.endsWith(".selected")) continue
            if (assetMap.has("navigation.$key")) continue
            val baseKey = key.removeSuffix(".selected")
            val normal = a.navIcons[baseKey]?.let { assets.load(it) } ?: continue
            val tinted = tintImage(normal, accent, 0.32f) ?: continue
            val path = "assets/navigation/" + key.replace('.', '-') + ".png"
            entries[path] = tinted
            assetMap.put("navigation.$key", path)
        }
        putAsset("font.app", "assets/fonts/app", a.font)

        // 封面图集
        val albums = JSONArray()
        if (a.coverLight.isNotEmpty() || a.coverDark.isNotEmpty()) {
            val album = JSONObject()
            album.put("ref", "album_0")
            album.put("name", theme.name + " 封面")
            fun coverArray(list: List<String>, group: String): JSONArray {
                val arr = JSONArray()
                list.forEachIndexed { i, name ->
                    val bytes = assets.load(name) ?: return@forEachIndexed
                    val path = "cover-albums/album_0/$group/image_$i${extOf(name)}"
                    entries[path] = bytes
                    arr.put(JSONObject().put("path", path))
                }
                return arr
            }
            album.put("lightImages", coverArray(a.coverLight, "light"))
            album.put("darkImages", coverArray(a.coverDark, "dark"))
            albums.put(album)
        }

        val manifest = JSONObject()
        manifest.put("formatVersion", 1)
        manifest.put("name", theme.name)
        manifest.put("config", md3Config(theme))
        manifest.put("assets", assetMap)
        manifest.put("coverAlbums", albums)
        manifest.put("coverSelection", if (albums.length() > 0) JSONObject().put("albumRef", "album_0") else JSONObject())
        entries["manifest.json"] = manifest.toString(2).toByteArray(Charsets.UTF_8)
        return ZipUtils.zip(entries)
    }

    /** MD3 阅读样式包 zip（readConfig.json + 背景图），在 MD3 的阅读界面 → 样式 → 导入。 */
    fun md3ReadStyleZip(theme: UnifiedTheme, assets: AssetSource): ByteArray? {
        val reader = theme.reader ?: return null
        if (reader.isEmpty()) return null
        val entries = LinkedHashMap<String, ByteArray>()
        val o = JSONObject()
        val l = reader.light
        val d = reader.dark

        fun bgFields(mode: ReaderMode, prefix: String, fallbackBg: String, fallbackText: String): Pair<String, Int> {
            val img = mode.bgImage?.let { assets.load(it) }
            return if (img != null) {
                val name = "bg_${prefix.ifEmpty { "light" }}${extOf(mode.bgImage)}"
                entries[name] = img
                val txt = hexOrNull(mode.textColor) ?: fallbackText
                o.put("bgType$prefix", 2)
                o.put("bgStr$prefix", name)
                o.put("textColor$prefix", txt)
                Pair(name, 2)
            } else {
                val bg = hexOrNull(mode.bgColor) ?: fallbackBg
                o.put("bgType$prefix", 0)
                o.put("bgStr$prefix", bg)
                // 正文颜色与底色对比度不足时换成可读前景，避免出现「浅底浅字」
                val rawText = hexOrNull(mode.textColor) ?: fallbackText
                val text = if (ColorUtils.contrast(color(rawText), color(bg)) < 4.5) {
                    ColorUtils.hex(ColorUtils.readableOn(color(bg)))
                } else rawText
                o.put("textColor$prefix", text)
                Pair(bg, 0)
            }
        }

        val lightBg = bgFields(l, "", "#FFEEEEEE", "#FF3E3D3B").first
        val darkBg = bgFields(d, "Night", "#FF000000", "#FFADADAD").first
        o.put("name", theme.name)
        o.put("textAccentColor", hexOrNull(l.accentColor) ?: hexOrNull(theme.light.primary) ?: "#FF834E00")
        o.put("textAccentColorNight", hexOrNull(d.accentColor) ?: hexOrNull(theme.dark.primary) ?: "#FFFE4D55")
        o.put("textSize", reader.fontSize ?: 20)
        o.put("lineSpacingExtra", reader.lineSpacing ?: 12)
        o.put("paragraphSpacing", reader.paragraphSpacing ?: 2)
        o.put("textBold", if (reader.bold == true) 700 else 500)
        o.put("paddingLeft", reader.paddingLeft ?: 16)
        o.put("paddingRight", reader.paddingRight ?: 16)
        reader.letterSpacing?.let { o.put("letterSpacing", it) }
        reader.paragraphIndent?.let { o.put("paragraphIndent", it) }
        reader.titleMode?.let { o.put("titleMode", it) }
        reader.titleSize?.let {
            o.put("titleSize", it)
            o.put("titleSizeRelative", reader.titleSizeRelative ?: (it < 8))
        }
        reader.titleBold?.let { o.put("titleBold", if (it) 700 else 500) }
        reader.pageAnim?.let { o.put("pageAnim", it) }
        // 主题自带字体文件时一并放进阅读样式包，readConfig 的 textFont/titleFont 指向包内文件名
        theme.assets.font?.let { asset ->
            assets.load(asset)?.let { fontBytes ->
                val fontName = "font_${safeName(theme.name)}${extOf(asset)}"
                entries[fontName] = fontBytes
                o.put("textFont", fontName)
                o.put("titleFont", fontName)
            }
        }
        o.put("bgAlpha", l.bgAlpha.coerceIn(0, 100))
        // 状态栏图标：白天背景是亮色则用暗色图标；夜间背景是暗色则用亮色图标
        o.put("darkStatusIcon", !ColorUtils.isDark(color(lightBg)))
        o.put("darkStatusIconNight", ColorUtils.isDark(color(darkBg)))
        o.put("underlineColor", hexOrNull(l.accentColor) ?: "#FF3E3D3B")
        o.put("underlineColorNight", hexOrNull(d.accentColor) ?: "#FFADADAD")
        entries["readConfig.json"] = o.toString(2).toByteArray(Charsets.UTF_8)
        return ZipUtils.zip(entries)
    }

    // ---------------------------------------------------------------- ARC

    private fun arcConfig(theme: UnifiedTheme, mode: ModeColors, isNight: Boolean, assets: AssetSource, entries: MutableMap<String, ByteArray>): JSONObject {
        val a = theme.assets
        fun putAsset(prefix: String, asset: String?, keepName: Boolean = false): String? {
            val bytes = asset?.let { assets.load(it) } ?: return null
            val name = if (keepName) asset else prefix + extOf(asset)
            entries[name] = bytes
            return name
        }
        val bg = putAsset("background", if (isNight) a.bgDark else a.bgLight)
        val panel = putAsset("panel_background", if (isNight) a.panelDark else a.panelLight)
        val bookInfo = putAsset("book_info_background", if (isNight) a.bookInfoDark else a.bookInfoLight)
        val font = putAsset("ui_font", a.font, keepName = true)

        val cfg = JSONObject()
        cfg.put("themeName", theme.name)
        cfg.put("isNightTheme", isNight)
        cfg.put("primaryColor", hexOrNull(mode.primary) ?: "#FF795548")
        cfg.put("accentColor", hexOrNull(mode.secondary) ?: hexOrNull(mode.primary) ?: "#FFE53935")
        cfg.put("backgroundColor", hexOrNull(mode.background) ?: if (isNight) "#FF212121" else "#FFF5F5F5")
        cfg.put("bottomBackground", hexOrNull(mode.bottomBar) ?: hexOrNull(mode.surface) ?: if (isNight) "#FF303030" else "#FFEEEEEE")
        cfg.put("transparentNavBar", false)
        cfg.put("backgroundImgPath", bg ?: JSONObject.NULL)
        cfg.put("backgroundImgBlur", 0)
        cfg.put("backgroundImgCrop", JSONObject.NULL)
        cfg.put("bookInfoBackgroundImgPath", bookInfo ?: JSONObject.NULL)
        cfg.put("panelBackgroundImgPath", panel ?: JSONObject.NULL)
        cfg.put("panelBackgroundScaleType", "crop")
        cfg.put("panelBorderColor", hexOrNull(mode.outline) ?: JSONObject.NULL)
        cfg.put("panelBorderAlpha", if (mode.outline != null) 100 else 0)
        cfg.put("uiCornerScale", 1.0)
        cfg.put("uiLayoutAlpha", 100)
        cfg.put("dialogAlpha", 100)
        cfg.put("cardColor", hexOrNull(mode.surface) ?: JSONObject.NULL)
        cfg.put("mutedColor", hexOrNull(mode.surface)?.let { ColorUtils.hex(ColorUtils.mix(color(it), color(mode.background), 0.5f)) } ?: JSONObject.NULL)
        cfg.put("searchFieldBackgroundColor", hexOrNull(mode.inputBackground) ?: JSONObject.NULL)
        cfg.put("tabBackgroundColor", JSONObject.NULL)
        cfg.put("shelfColor", hexOrNull(mode.shelf) ?: JSONObject.NULL)
        cfg.put("cardShadow", JSONObject.NULL)
        cfg.put("cardBackgroundBlur", JSONObject.NULL)
        cfg.put("uiFontPath", font ?: JSONObject.NULL)
        cfg.put("titleFontPath", JSONObject.NULL)
        cfg.put("uiFontColor", hexOrNull(mode.onBackground) ?: JSONObject.NULL)
        cfg.put("titleFontColor", hexOrNull(mode.onBackground) ?: JSONObject.NULL)
        return cfg
    }

    private fun arcPackage(theme: UnifiedTheme, mode: ModeColors, isNight: Boolean, assets: AssetSource): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        val cfg = arcConfig(theme, mode, isNight, assets, entries)
        val pkg = JSONObject()
        pkg.put("name", theme.name)
        pkg.put("dirName", "theme_" + System.currentTimeMillis())
        pkg.put("isNightTheme", isNight)
        pkg.put("updatedAt", System.currentTimeMillis())
        pkg.put("config", cfg)
        entries["theme.json"] = pkg.toString(2).toByteArray(Charsets.UTF_8)
        return ZipUtils.zip(entries)
    }

    // ---------------------------------------------------------------- Reeden

    private fun reedenColors(
        mode: ModeColors,
        bgRef: String?,
        cardBgRef: String?,
        readerSchemaId: String?,
        cardRadius: Float?,
        cardBorder: Boolean,
        bgBlur: Int?,
    ): JSONObject {
        val o = JSONObject()
        o.put("enabled", true)
        o.put("primaryColor", hexOrNull(mode.primary) ?: "#FFD97757")
        o.put("accentColor", hexOrNull(mode.secondary) ?: hexOrNull(mode.primary) ?: "#FFD97757")
        o.put("backgroundColor", hexOrNull(mode.background) ?: "#FFFAF9F6")
        o.put("foregroundColor", hexOrNull(mode.onBackground) ?: "#FF1C1917")
        o.put("mutedForegroundColor", hexOrNull(mode.onSurfaceVariant) ?: "#FF78716C")
        o.put("cardColor", hexOrNull(mode.surface) ?: "#FFEEEBE3")
        o.put("cardForegroundColor", hexOrNull(mode.onBackground) ?: "#FF1C1917")
        o.put("cardBackgroundImage", cardBgRef ?: JSONObject.NULL)
        o.put("cardBackgroundImageFit", "cover")
        o.put("mutedColor", hexOrNull(mode.bottomBar) ?: hexOrNull(mode.surface) ?: "#FFEEEBE3")
        o.put("borderColor", hexOrNull(mode.outline) ?: "")
        o.put("dividerColor", hexOrNull(mode.divider) ?: "")
        o.put("inputBackgroundColor", hexOrNull(mode.inputBackground) ?: "")
        o.put("shelfColor", hexOrNull(mode.shelf) ?: "")
        o.put("backgroundImage", bgRef ?: JSONObject.NULL)
        o.put("backgroundImageFit", "cover")
        o.put("backgroundImageOpacity", 1.0)
        o.put("coverGalleryId", "")
        o.put("navbarPackId", "")
        o.put("readerColorSchemaId", readerSchemaId ?: "")
        o.put("cardShadow", 0)
        o.put("cardBackgroundBlur", 0.0)
        o.put("cardBorder", cardBorder)
        if (cardRadius != null) o.put("cardRadius", cardRadius.toDouble())
        if (bgBlur != null && bgBlur > 0) o.put("backgroundImageBlur", bgBlur.toDouble())
        o.put("searchFieldBorder", false)
        o.put("switchBorder", false)
        o.put("tabBorder", false)
        return o
    }

    private fun reedenRed(theme: UnifiedTheme, assets: AssetSource): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        val a = theme.assets

        // 图片引用：Reeden 的 backgroundImage / cardBackgroundImage 存的是图片字节的 MD5（大写）
        var lightBgRef: String? = null
        var darkBgRef: String? = null
        var lightCardRef: String? = null
        var darkCardRef: String? = null
        a.bgLight?.let { assets.load(it) }?.let {
            entries["light/theme_bg.img"] = it
            lightBgRef = ReedenCodec.md5Upper(it)
        }
        a.bgDark?.let { assets.load(it) }?.let {
            entries["dark/theme_bg.img"] = it
            darkBgRef = ReedenCodec.md5Upper(it)
        }
        a.panelLight?.let { assets.load(it) }?.let {
            entries["light/card_bg.img"] = it
            lightCardRef = ReedenCodec.md5Upper(it)
        }
        a.panelDark?.let { assets.load(it) }?.let {
            entries["dark/card_bg.img"] = it
            darkCardRef = ReedenCodec.md5Upper(it)
        }

        // 阅读配色：写成 Reeden 的 reader_schema/<id>/schema.json（+ bg.img），让 Reeden 也能带上阅读样式
        val reader = theme.reader
        var lightReaderId: String? = null
        var darkReaderId: String? = null
        if (reader != null && !reader.isEmpty()) {
            fun writeSchema(suffix: String, mode: ReaderMode, fallback: ModeColors, isDark: Boolean): String {
                val id = "yuemei_$suffix"
                val schema = JSONObject()
                schema.put("name", theme.name + if (isDark) " 夜间" else " 日间")
                schema.put("backgroundColor", hexOrNull(mode.bgColor) ?: hexOrNull(fallback.background) ?: if (isDark) "#FF1C1917" else "#FFFAF9F6")
                schema.put("textColor", hexOrNull(mode.textColor) ?: hexOrNull(fallback.onBackground) ?: if (isDark) "#FFFAF9F6" else "#FF1C1917")
                schema.put("primaryColor", hexOrNull(mode.accentColor) ?: hexOrNull(fallback.primary) ?: "#FFD97757")
                val img = mode.bgImage?.let { assets.load(it) }
                if (img != null) {
                    entries["reader_schema/$id/bg.img"] = img
                    schema.put("backgroundImageUrl", ReedenCodec.md5Upper(img))
                    schema.put("backgroundImageOpacity", mode.bgAlpha.coerceIn(0, 100) / 100.0)
                    schema.put("backgroundImageFit", "cover")
                    schema.put("backgroundImageBlur", 0)
                } else {
                    schema.put("backgroundImageUrl", JSONObject.NULL)
                }
                val layout = JSONObject()
                reader.fontSize?.let { layout.put("fontSize", it) }
                reader.lineSpacing?.let { layout.put("lineSpacing", it) }
                reader.paragraphSpacing?.let { layout.put("paragraphSpacing", it) }
                reader.paddingLeft?.let { layout.put("paddingLeft", it) }
                reader.paddingRight?.let { layout.put("paddingRight", it) }
                schema.put("layoutConfig", layout.toString())
                schema.put("themeMode", if (isDark) "dark" else "light")
                entries["reader_schema/$id/schema.json"] = schema.toString(2).toByteArray(Charsets.UTF_8)
                return id
            }
            lightReaderId = writeSchema("light", reader.light, theme.light, false)
            darkReaderId = writeSchema("dark", reader.dark, theme.dark, true)
        }

        val root = JSONObject()
        root.put("name", theme.name)
        root.put("light", reedenColors(theme.light, lightBgRef, lightCardRef, lightReaderId, theme.cardRadius, theme.cardBorder, theme.bgBlur))
        root.put("dark", reedenColors(theme.dark, darkBgRef, darkCardRef, darkReaderId, theme.cardRadius, theme.cardBorder, theme.bgBlur))
        entries["theme.json"] = root.toString(2).toByteArray(Charsets.UTF_8)
        val zip = ZipUtils.zip(entries)
        // Reeden .red 包 = 4 字节魔数 "RED4" + zip
        return "RED4".toByteArray(Charsets.US_ASCII) + zip
    }

    // ---------------------------------------------------------------- 统一出口

    fun convert(
        theme: UnifiedTheme,
        target: AppKind,
        assets: AssetSource,
        outDir: File,
        includeReader: Boolean = true,
    ): ConversionOutcome {
        outDir.mkdirs()
        val files = ArrayList<GeneratedFile>()
        val notes = ArrayList<String>()
        val base = safeName(theme.name)

        fun emit(name: String, bytes: ByteArray, mime: String, label: String) {
            val f = File(outDir, name)
            f.writeBytes(bytes)
            files.add(GeneratedFile(name, f.absolutePath, mime, label))
        }

        when (target) {
            AppKind.MD3 -> {
                emit("${base}_MD3主题包.zip", md3Zip(theme, assets), "application/zip", "MD3 主题包（主题管理导入）")
                emit("${base}_MD3主题.json", md3Json(theme, assets), "application/json", "MD3 主题 JSON（剪贴板 / 本地导入）")
                if (includeReader) {
                    val readerZip = md3ReadStyleZip(theme, assets)
                    if (readerZip != null) {
                        emit("${base}_MD3阅读样式.zip", readerZip, "application/zip", "MD3 阅读样式包（阅读页 → 样式 → 导入）")
                    } else {
                        notes.add("原主题没有阅读页配色，只生成界面主题")
                    }
                }
                notes.add("自定义配色需要 Android 12 及以上")
                notes.add("顶栏/底栏已开启毛玻璃与悬浮胶囊底栏；可在 MD3 的主题设置里调模糊强度、底栏不透明度，或切回普通底栏")
                if (theme.assets.navIcons.isEmpty()) notes.add("原主题没有导航图标，底栏使用 MD3 默认图标")
            }
            AppKind.ARC -> {
                // 单个 JSON 同时含日间 + 夜间两套配色，ARC 按系统日夜自动切换
                val arr = JSONArray()
                    .put(arcConfig(theme, theme.light, false, assets, HashMap()))
                    .put(arcConfig(theme, theme.dark, true, assets, HashMap()))
                emit(
                    "${base}_ARC主题配色.json", arr.toString(2).toByteArray(Charsets.UTF_8), "application/json",
                    "ARC 主题配色（日+夜，单文件，跟随系统切换）",
                )
                emit("${base}_ARC日间包.zip", arcPackage(theme, theme.light, false, assets), "application/zip", "ARC 日间主题包（含背景图/字体）")
                emit("${base}_ARC夜间包.zip", arcPackage(theme, theme.dark, true, assets), "application/zip", "ARC 夜间主题包（含背景图/字体）")
                notes.add("主题配色 JSON 一个文件就含日间 + 夜间，ARC 按系统日夜自动切换；需要背景图/字体时再导入日间包、夜间包（ARC 的主题包一个包只能单模式）")
                notes.add("ARC 没有封面图集、底栏图标，未迁移")
            }
            AppKind.REEDEN -> {
                emit("${base}_Reeden.red", reedenRed(theme, assets), "application/octet-stream", "Reeden 主题包 (.red)")
                notes.add("Reeden 主题包包含应用配色、日/夜背景图、卡片背景图（图片引用按 Reeden 规则写入 MD5），并附带 reader_schema 阅读配色")
                notes.add("Reeden 的主题特效、启动图、底栏图标包、封面图集等高级资源本工具不生成")
            }
            AppKind.READINGO -> {
                notes.add("Readingo 没有公开的主题导入格式，暂不支持导出为 Readingo；可以把 MD3 主题截图后作为取色来源")
            }
            AppKind.UNKNOWN -> notes.add("未知的目标格式")
        }
        return ConversionOutcome(files, notes)
    }
}
