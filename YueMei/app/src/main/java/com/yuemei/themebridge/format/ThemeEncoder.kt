package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ConversionOutcome
import com.yuemei.themebridge.model.GeneratedFile
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
import com.yuemei.themebridge.model.ReaderStyle
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import java.io.File
import java.util.UUID

/** 把统一主题导出成各软件的美化格式（支持 MD3、ARC、Reeden .red、Readingo .rgshare/.rgshare2）。 */
object ThemeEncoder {

    /** Archive 原生读取外部图片背景时使用的目录前缀（与成熟转换器一致）。 */
    const val ARCHIVE_BG_ROOT = "/storage/emulated/0/Android/data/io.legado.app.Archive/files/bg/"

    private fun color(hex: String?): Int = ColorUtils.parse(hex) ?: 0
    private fun hexOrNull(hex: String?): String? = ColorUtils.parse(hex)?.let { ColorUtils.hex(it) }

    fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_").trim().trim('.').take(48).ifBlank { "theme" }

    private fun extOf(assetName: String?): String =
        assetName?.substringAfterLast('.', "")?.takeIf { it.length in 1..5 && it.all { c -> c.isLetterOrDigit() } }?.let { ".$it" } ?: ".jpg"

    // ---------------------------------------------------------------- MD3

    private fun md3BarColor(mode: ModeColors): Int {
        val bg = color(mode.background)
        val surf = ColorUtils.parse(mode.surface) ?: bg
        val fallback = ColorUtils.mix(bg, surf, 0.55f)
        val raw = ColorUtils.parse(mode.bottomBar) ?: fallback
        return if (ColorUtils.alphaOf(raw) < 255) ColorUtils.compositeOver(raw, bg) else raw
    }

    private fun md3Config(theme: UnifiedTheme): JSONObject {
        val l = theme.light
        val d = theme.dark
        val o = JSONObject()
        o.put("appTheme", "12")
        o.put("themeMode", theme.themeModeHint ?: "0")
        o.put("isPureBlack", (color(d.background) and 0xFFFFFF) == 0)
        o.put("composeEngine", "material")
        o.put("paletteStyle", "tonalSpot")
        o.put("materialVersion", "material3")
        o.put("customMode", "tonalSpot")
        o.put("customContrast", "Default")
        o.put("launcherIcon", "launcherw")
        o.put("isPredictiveBackEnabled", true)
        o.put("fontScale", 0)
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
        val containerOpacity = (theme.containerOpacity ?: 74).coerceIn(0, 100)
        o.put("containerOpacity", containerOpacity)
        o.put("overrideBaseCardCornerRadius", theme.cardRadius != null)
        o.put("baseCardCornerRadius", theme.cardRadius ?: 16f)
        o.put("overrideBaseCardBorder", theme.cardBorder)
        o.put("baseCardBorderWidth", 1f)
        o.put("baseCardBorderColor", if (theme.cardBorder) color(theme.cardBorderColor ?: l.outline) else 0)
        o.put("baseCardBorderColorNight", if (theme.cardBorder) color(theme.cardBorderColor ?: d.outline) else 0)
        o.put("disableSplicedColumnGroupCornerRadius", true)
        o.put("enableItemDivider", l.divider != null)
        o.put("itemDividerWidth", 1f)
        o.put("itemDividerLength", 80f)
        o.put("itemDividerColor", color(l.divider))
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
        o.put("bookshelfCardColor", color(l.shelf ?: l.surface))
        o.put("bookshelfCardColorDark", color(d.shelf ?: d.surface))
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
        val hasContainerBg = theme.assets.panelLight != null || theme.assets.panelDark != null
        o.put("enableContainerBackgroundImage", hasContainerBg)
        o.put("appColumnBackgroundOpacity", (theme.containerBgOpacity ?: 100).coerceIn(0, 100))
        o.put("glassCardBackgroundOpacity", containerOpacity)
        o.put("appFontPath", JSONObject.NULL)
        o.put("selectedCoverAlbumId", "")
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
        val bos = ByteArrayOutputStream()
        out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
        out.recycle()
        src.recycle()
        bos.toByteArray()
    }.getOrNull()

    private fun toPngOrOriginal(bytes: ByteArray): ByteArray = runCatching {
        val src = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching bytes
        val bos = ByteArrayOutputStream()
        src.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
        bos.toByteArray()
    }.getOrDefault(bytes)

    private val MD3_NAV_EXPORT = listOf(
        "home" to "navIconHome", "bookshelf" to "navIconBookshelf", "explore" to "navIconExplore",
        "rss" to "navIconRss", "my" to "navIconMy",
        "home.selected" to "navIconHomeSelected", "bookshelf.selected" to "navIconBookshelfSelected",
        "explore.selected" to "navIconExploreSelected", "rss.selected" to "navIconRssSelected",
        "my.selected" to "navIconMySelected",
    )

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

        val albums = JSONArray()
        if (a.coverLight.isNotEmpty() || a.coverDark.isNotEmpty()) {
            val album = JSONObject()
            album.put("ref", "album_0")
            album.put("name", theme.name + " 封面")
            fun coverArray(list: List<String>, group: String): JSONArray {
                val arr = JSONArray()
                val sourceList = list.ifEmpty { if (group == "dark") a.coverLight else a.coverDark }
                sourceList.forEachIndexed { i, name ->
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

        val config = md3Config(theme)
        for ((key, field) in MD3_NAV_EXPORT) {
            if (assetMap.has("navigation.$key")) config.put(field, assetMap.getString("navigation.$key"))
        }
        if (albums.length() > 0) config.put("selectedCoverAlbumId", "album_0")

        val manifest = JSONObject()
        manifest.put("formatVersion", 1)
        manifest.put("name", theme.name)
        manifest.put("config", config)
        manifest.put("assets", assetMap)
        manifest.put("coverAlbums", albums)
        manifest.put("coverSelection", if (albums.length() > 0) JSONObject().put("albumRef", "album_0") else JSONObject.NULL)
        manifest.put("modePresence", JSONObject().put("light", theme.themeModeHint != "2").put("dark", theme.themeModeHint != "1"))
        entries["manifest.json"] = manifest.toString(2).toByteArray(Charsets.UTF_8)
        return ZipUtils.zip(entries)
    }

    /** MD3 阅读样式 readConfig 通用默认字段（避免 Gson 反序列化时缺字段变成 null/0）。 */
    private fun augmentMd3ReadConfigDefaults(config: JSONObject, warnings: MutableList<String>) {
        val defaults = JSONObject()
            .put("applyHeaderStyle", true)
            .put("customTipFooterLeft", "").put("customTipFooterMiddle", "").put("customTipFooterRight", "")
            .put("customTipHeaderLeft", "").put("customTipHeaderMiddle", "").put("customTipHeaderRight", "")
            .put("dottedBase", 6).put("dottedLine", true).put("dottedRatio", 6)
            .put("footerFont", "").put("footerFontSize", 12).put("headerFont", "").put("headerFontSize", 12)
            .put("highlightRules", JSONArray())
            .put("shadowColor", config.optString("textColor", "#000000"))
            .put("shadowColorN", config.optString("textColorNight", "#ADADAD"))
            .put("shadowDx", 1).put("shadowDy", 1).put("shadowRadius", 0)
            .put("textItalic", false).put("textShadow", false)
            .put("tipFooterColor", 0).put("tipFooterColorNight", 0).put("tipHeaderColor", 0).put("tipHeaderColorNight", 0)
            .put("titleBold", 500).put("titleColor", 0).put("titleColorNight", 0).put("titleSize", 20)
            .put("titleFont", "").put("titleLineSpacingExtra", 12).put("titleLineSpacingSub", 12)
            .put("titleSegDistance", 4).put("titleSegFlag", "").put("titleSegScaling", 1).put("titleSegType", 0)
            .put("underline", false).put("underlineExtend", false).put("underlineHeight", 1).put("underlinePadding", 10)
        for (key in defaults.keys()) {
            if (!config.has(key) || config.isNull(key)) config.put(key, defaults.get(key))
        }
        // bgType=2 时 bgStr 必须是纯文件名（MD3 原生按 readConfig.json 同目录 basename 解析，不写绝对路径）
        for (suffix in listOf("", "Night", "EInk")) {
            if (config.optInt("bgType$suffix", 0) == 2) {
                val s = config.optString("bgStr$suffix", "")
                if (s.isNotEmpty()) config.put("bgStr$suffix", s.substringAfterLast('/'))
            }
        }
        ReaderLayout.normalizeSpacingInts(config)
    }

    fun md3ReadStyleZip(theme: UnifiedTheme, assets: AssetSource): ByteArray? {
        val reader = theme.reader ?: return null
        if (reader.isEmpty()) return null
        val entries = LinkedHashMap<String, ByteArray>()
        val notes = ArrayList<String>()
        val raw = if (reader.rawLayoutKind == AppKind.MD3 && !reader.rawLayoutJson.isNullOrBlank()) {
            runCatching { JSONObject(reader.rawLayoutJson) }.getOrNull() ?: JSONObject()
        } else JSONObject()
        val o = raw
        val l = reader.light
        val d = reader.dark
        val textSize = reader.fontSize ?: 17

        fun bgFields(mode: ReaderMode, prefix: String, fallbackBg: String, fallbackText: String): String {
            val img = mode.bgImage?.let { assets.load(it) }
            val validImg = img != null && img.isNotEmpty()
            val textHex = hexOrNull(mode.textColor) ?: fallbackText
            o.put("textColor$prefix", textHex)
            if (validImg) {
                // 文件名带时间戳：MD3 导入时会按文件名落到 bg 目录，同名会复用旧图导致换了主题背景不更新
                val name = "reader_bg_${if (prefix.isEmpty()) "day" else "night"}_${System.currentTimeMillis()}${extOf(mode.bgImage)}"
                entries[name] = img!!
                o.put("bgType$prefix", 2)
                o.put("bgStr$prefix", name)
                o.put("bgAlpha$prefix", mode.bgAlpha.coerceIn(0, 100))
                // 图片背景的状态栏深浅图标按正文深浅推断（正文深 → 底亮 → 深色状态栏图标）
                val inkDark = ReaderLayout.brightnessOf(color(textHex)) < 128
                o.put("darkStatusIcon$prefix", inkDark)
                return name
            } else {
                if (mode.bgImage != null) notes.add("${if (prefix.isEmpty()) "日间" else "夜间"}阅读背景图缺失或损坏，已改用纯色背景")
                val bg = hexOrNull(mode.bgColor) ?: fallbackBg
                o.put("bgType$prefix", 0)
                o.put("bgStr$prefix", bg)
                o.put("bgAlpha$prefix", 100)
                val rawText = textHex
                val text = if (ColorUtils.contrast(color(rawText), color(bg)) < 4.5) ColorUtils.hex(ColorUtils.readableOn(color(bg))) else rawText
                o.put("textColor$prefix", text)
                o.put("darkStatusIcon$prefix", ReaderLayout.brightnessOf(color(bg)) > 145)
                return bg
            }
        }

        bgFields(l, "", "#FFEEEEEE", "#FF3E3D3B")
        bgFields(d, "Night", "#FF000000", "#FFADADAD")

        o.put("name", theme.name)
        o.put("textAccentColor", hexOrNull(l.accentColor) ?: hexOrNull(theme.light.primary) ?: "#FF834E00")
        o.put("textAccentColorNight", hexOrNull(d.accentColor) ?: hexOrNull(theme.dark.primary) ?: "#FE4D55")
        o.put("textSize", textSize)
        o.put("lineSpacingExtra", (reader.lineSpacing ?: 12).coerceIn(0, 120))
        o.put("paragraphSpacing", (reader.paragraphSpacing ?: 2).coerceIn(0, 120))
        o.put("textBold", (reader.textWeight ?: (if (reader.bold == true) 700 else 400)).coerceIn(100, 900))
        o.put("paddingLeft", (reader.paddingLeft ?: 16).coerceAtLeast(0))
        o.put("paddingRight", (reader.paddingRight ?: 16).coerceAtLeast(0))
        o.put("paddingTop", (reader.paddingTop ?: raw.optInt("paddingTop", 16)).coerceAtLeast(0))
        o.put("paddingBottom", (reader.paddingBottom ?: raw.optInt("paddingBottom", 16)).coerceAtLeast(0))
        o.put("letterSpacing", (reader.letterSpacing ?: raw.optDouble("letterSpacing", 0.0)).toFloat().toDouble())
        reader.paragraphIndent?.let { o.put("paragraphIndent", it) }
        reader.titleMode?.let { o.put("titleMode", it) }

        // titleSize：MD3 现代版本以绝对字号 + titleSizeRelative=false 为主
        if (reader.titleSize != null) {
            if (reader.titleSizeRelative == true) {
                o.put("titleSize", maxOf(1, textSize + reader.titleSize))
                o.put("titleSizeRelative", false)
            } else {
                o.put("titleSize", reader.titleSize)
                o.put("titleSizeRelative", reader.titleSizeRelative ?: false)
            }
        } else if (raw.has("titleSize")) {
            val ts = raw.optDouble("titleSize", 20.0)
            val rel = raw.opt("titleSizeRelative") is Boolean && raw.optBoolean("titleSizeRelative") || (! (raw.opt("titleSizeRelative") is Boolean) && ts < 8.0)
            o.put("titleSize", if (rel) maxOf(1.0, textSize + ts).toInt() else maxOf(1.0, ts).toInt())
            o.put("titleSizeRelative", false)
        }
        o.put("titleBold", (reader.titleWeight ?: (if (reader.titleBold == true) 700 else 500)).coerceIn(100, 900))
        reader.pageAnim?.let { o.put("pageAnim", it) }
        if (!o.has("pageAnim")) o.put("pageAnim", 0)
        o.put("pageAnimEInk", 5)
        o.put("darkStatusIconEInk", true)

        theme.assets.font?.let { asset ->
            assets.load(asset)?.let { fontBytes ->
                val fontName = "font_${safeName(theme.name)}${extOf(asset)}"
                entries[fontName] = fontBytes
                o.put("textFont", fontName)
                o.put("titleFont", fontName)
            }
        }

        // 下划线（颜色默认取正文色，不要误用强调色）
        val um = reader.underlineMode ?: (if (raw.has("underline")) (if (raw.optBoolean("underline", false)) (if (raw.optBoolean("dottedLine", false)) 2 else 1) else 0) else 0)
        o.put("underlineMode", um)
        o.put("underline", um > 0)
        o.put("dottedLine", um == 2)
        o.put("underlineHeight", (reader.underlineStrokeWidth ?: raw.optDouble("underlineHeight", 1.0).toFloat()).roundToInt().coerceAtLeast(1))
        o.put("underlineStrokeWidth", (reader.underlineStrokeWidth ?: raw.optDouble("underlineStrokeWidth", 1.0).toFloat()).toDouble())
        o.put("dottedBase", (reader.underlineDashLength ?: raw.optDouble("dottedBase", 6.0).toFloat()).roundToInt().coerceAtLeast(1))
        o.put("underlineDashLength", (reader.underlineDashLength ?: 6f).toDouble())
        o.put("underlinePadding", raw.optInt("underlinePadding", 10))
        o.put("underlineExtend", reader.underlineExtend ?: raw.optBoolean("underlineExtend", false))
        o.put("underlineColor", hexOrNull(reader.underlineColor) ?: hexOrNull(o.optString("textColor", null)) ?: "#FF303030")
        o.put("underlineColorNight", hexOrNull(reader.underlineColorNight) ?: hexOrNull(o.optString("textColorNight", null)) ?: "#FFADADAD")

        // 页眉页脚颜色与栏位
        fun signedIntOf(hex: String?, default: Int = 0): Int = ColorUtils.parse(hex) ?: default
        o.put("tipHeaderColor", signedIntOf(reader.tipHeaderColor, raw.optInt("tipHeaderColor", 0)))
        o.put("tipFooterColor", signedIntOf(reader.tipFooterColor, raw.optInt("tipFooterColor", 0)))
        o.put("tipHeaderColorNight", signedIntOf(reader.tipHeaderColorNight, raw.optInt("tipHeaderColorNight", 0)))
        o.put("tipFooterColorNight", signedIntOf(reader.tipFooterColorNight, raw.optInt("tipFooterColorNight", 0)))
        o.put("titleColor", signedIntOf(reader.titleColor, raw.optInt("titleColor", 0)))
        o.put("titleColorNight", signedIntOf(reader.titleColorNight, raw.optInt("titleColorNight", 0)))
        reader.bgAlphaNight?.let { o.put("bgAlphaNight", it.coerceIn(0, 100)) }
        reader.headerMode?.let { o.put("headerMode", it) }
        reader.footerMode?.let { o.put("footerMode", it) }
        reader.headerFontSize?.let { o.put("headerFontSize", it) }
        reader.footerFontSize?.let { o.put("footerFontSize", it) }
        reader.titleTopSpacing?.let { o.put("titleTopSpacing", it) }
        reader.titleBottomSpacing?.let { o.put("titleBottomSpacing", it) }

        // Reeden 来源时把 statusItemType* 槽位转成 tip* / customTip*
        if (reader.rawLayoutKind == AppKind.REEDEN && !reader.rawLayoutJson.isNullOrBlank()) {
            runCatching { JSONObject(reader.rawLayoutJson) }.getOrNull()?.let { rLayout ->
                ReaderLayout.writeNativeSlotsFromRed(rLayout, o, md3 = true, warnings = notes)
            }
        }
        augmentMd3ReadConfigDefaults(o, notes)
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
        val bg = putAsset("background", if (isNight) a.bgDark ?: a.bgLight else a.bgLight)
        val panel = putAsset("panel_background", if (isNight) a.panelDark ?: a.panelLight else a.panelLight)
        val bookInfo = putAsset("book_info_background", if (isNight) a.bookInfoDark else a.bookInfoLight)
        val font = putAsset("ui_font", a.font, keepName = true)

        val cfg = JSONObject()
        cfg.put("themeName", theme.name)
        cfg.put("isNightTheme", isNight)
        cfg.put("primaryColor", hexOrNull(mode.primary) ?: "#FF795548")
        cfg.put("accentColor", hexOrNull(mode.secondary) ?: hexOrNull(mode.primary) ?: "#FFE53935")
        cfg.put("backgroundColor", hexOrNull(mode.background) ?: if (isNight) "#FF212121" else "#FFF5F5F5")
        cfg.put("bottomBackground", hexOrNull(mode.bottomBar) ?: hexOrNull(mode.surface) ?: if (isNight) "#FF303030" else "#FFEEEEEE")
        cfg.put("transparentNavBar", true)
        cfg.put("backgroundImgPath", bg ?: JSONObject.NULL)
        cfg.put("backgroundImgBlur", theme.bgBlur ?: 0)
        cfg.put("backgroundImgCrop", JSONObject.NULL)
        cfg.put("bookInfoBackgroundImgPath", bookInfo ?: JSONObject.NULL)
        cfg.put("panelBackgroundImgPath", panel ?: JSONObject.NULL)
        cfg.put("panelBackgroundScaleType", "crop")
        cfg.put("panelBorderColor", hexOrNull(mode.outline) ?: JSONObject.NULL)
        cfg.put("panelBorderAlpha", if (mode.outline != null) 100 else 0)
        cfg.put("uiCornerScale", 1.0)
        cfg.put("uiCornerReplyFollow", true)
        cfg.put("uiCornerSearchFollow", true)
        cfg.put("uiLayoutAlpha", (theme.containerOpacity ?: 100).coerceIn(0, 100))
        cfg.put("dialogAlpha", 100)
        cfg.put("cardColor", hexOrNull(mode.surface) ?: JSONObject.NULL)
        cfg.put("mutedColor", hexOrNull(mode.bottomBar) ?: hexOrNull(mode.surface) ?: JSONObject.NULL)
        cfg.put("searchFieldBackgroundColor", hexOrNull(mode.inputBackground) ?: JSONObject.NULL)
        cfg.put("tabBackgroundColor", hexOrNull(mode.bottomBar) ?: JSONObject.NULL)
        cfg.put("shelfColor", hexOrNull(mode.shelf) ?: JSONObject.NULL)
        cfg.put("cardShadow", JSONObject.NULL)
        cfg.put("cardBackgroundBlur", JSONObject.NULL)
        cfg.put("uiFontPath", font ?: JSONObject.NULL)
        cfg.put("titleFontPath", font ?: JSONObject.NULL)
        cfg.put("uiFontColor", hexOrNull(mode.onBackground) ?: JSONObject.NULL)
        cfg.put("titleFontColor", hexOrNull(mode.onBackground) ?: JSONObject.NULL)
        return cfg
    }

    private fun arcPackage(theme: UnifiedTheme, mode: ModeColors, isNight: Boolean, assets: AssetSource): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        val cfg = arcConfig(theme, mode, isNight, assets, entries)
        val pkg = JSONObject()
        pkg.put("name", theme.name)
        pkg.put("dirName", theme.name)
        pkg.put("isNightTheme", isNight)
        pkg.put("updatedAt", System.currentTimeMillis())
        pkg.put("config", cfg)
        entries["theme.json"] = pkg.toString(2).toByteArray(Charsets.UTF_8)
        return ZipUtils.zip(entries)
    }

    /** 把单日/夜组件打包成带目录层的内嵌 zip（与 Archive appearance_kit 内层 zip 结构一致）。 */
    private fun nestedZipWithFolder(folderName: String, files: Map<String, ByteArray>): ByteArray {
        val map = LinkedHashMap<String, ByteArray>()
        for ((k, v) in files) map["$folderName/$k"] = v
        return ZipUtils.zip(map)
    }

    /**
     * Archive 完整主题包（appearance_kit.json + THEME / NAVIGATION_BAR / COVER_COLLECTION 组件 zip），
     * 并输出可独立导入的 Archive 阅读排版包（readConfig.json）。
     */
    fun arcAppearanceKitZip(theme: UnifiedTheme, assets: AssetSource): ByteArray {
        val name = safeName(theme.name)
        val now = System.currentTimeMillis()
        val outer = LinkedHashMap<String, ByteArray>()
        val components = JSONArray()
        val binding = JSONObject().put("floatingBottomBarHideSearch", true).put("preset", "regular")

        for (isNight in listOf(false, true)) {
            val mode = if (isNight) theme.dark else theme.light
            val suffix = if (isNight) "night" else "day"
            val inner = LinkedHashMap<String, ByteArray>()
            val cfg = arcConfig(theme, mode, isNight, assets, inner)
            inner["theme.json"] = JSONObject()
                .put("config", cfg).put("dirName", name).put("isNightTheme", isNight).put("name", name).put("updatedAt", now)
                .toString().toByteArray(Charsets.UTF_8)
            val path = "theme_$suffix.zip"
            outer[path] = nestedZipWithFolder(name, inner)
            components.put(JSONObject().put("isNight", isNight).put("path", path).put("type", "THEME"))
            binding.put(if (isNight) "nightTheme" else "dayTheme", JSONObject().put("dirName", name).put("name", name))
        }

        // 底栏组件（MD3 槽位 → Archive 名称）
        val md3ToArchive = listOf("home" to "bookshelf", "bookshelf" to "discovery", "explore" to "readRecord", "rss" to "rss", "my" to "my")
        var navCount = 0
        for (isNight in listOf(false, true)) {
            val navEntries = LinkedHashMap<String, ByteArray>()
            val icons = JSONObject()
            for ((md3Name, arcName) in md3ToArchive) {
                val ref = theme.assets.navIcons[md3Name] ?: theme.assets.navIcons["$md3Name.selected"]
                val bytes = ref?.let { assets.load(it) } ?: continue
                val ext = extOf(ref).removePrefix(".").let { if (it == "img") "png" else it }
                for (state in listOf("normal", "selected")) {
                    val refS = if (state == "normal") (theme.assets.navIcons[md3Name] ?: ref) else (theme.assets.navIcons["$md3Name.selected"] ?: ref)
                    val b = assets.load(refS) ?: bytes
                    val e = extOf(refS).removePrefix(".").let { if (it == "img") "png" else it }
                    val fileName = "${arcName}_$state.$e"
                    navEntries[fileName] = b
                    icons.put("${arcName}_$state", fileName)
                }
            }
            if (icons.length() > 0) {
                val suffix = if (isNight) "night" else "day"
                val navJson = JSONObject()
                    .put("opacity", 94).put("borderAlpha", 100).put("borderColor", JSONObject.NULL)
                    .put("effectMode", "glass").put("layoutMode", "floating").put("hideSearchInFloatingStyle", true)
                    .put("sidebarGravity", "start")
                    .put("icons", icons).put("isNightMode", isNight).put("name", name).put("updatedAt", now)
                navEntries["navigation.json"] = navJson.toString().toByteArray(Charsets.UTF_8)
                val path = "navigation_bar_$suffix.zip"
                outer[path] = nestedZipWithFolder(name, navEntries)
                components.put(JSONObject().put("isNight", isNight).put("path", path).put("type", "NAVIGATION_BAR"))
                binding.put(if (isNight) "nightNavigationBar" else "dayNavigationBar", JSONObject().put("dirName", name).put("name", name))
                navCount++
            }
        }

        // 封面合集组件
        for (isNight in listOf(false, true)) {
            val list = (if (isNight) theme.assets.coverDark else theme.assets.coverLight).ifEmpty {
                if (isNight) theme.assets.coverLight else theme.assets.coverDark
            }
            if (list.isEmpty()) continue
            val inner = LinkedHashMap<String, ByteArray>()
            val images = JSONArray()
            list.forEachIndexed { idx, ref ->
                val b = assets.load(ref) ?: return@forEachIndexed
                val target = "images/cover_${idx + 1}${extOf(ref)}"
                inner[target] = b
                images.put(target)
            }
            if (images.length() == 0) continue
            val collectionId = UUID.randomUUID().toString()
            val suffix = if (isNight) "night" else "day"
            inner["collection.json"] = JSONObject()
                .put("dirName", name).put("id", collectionId).put("images", images).put("isNight", isNight)
                .put("mode", "random").put("name", name).put("updatedAt", now)
                .toString().toByteArray(Charsets.UTF_8)
            val path = "cover_collection_$suffix.zip"
            outer[path] = nestedZipWithFolder("export_${name}_${now}", inner)
            components.put(JSONObject().put("isNight", isNight).put("path", path).put("type", "COVER_COLLECTION"))
            binding.put(if (isNight) "nightCoverCollection" else "dayCoverCollection", JSONObject().put("dirName", collectionId).put("name", name))
        }

        val kit = JSONObject()
            .put("binding", binding).put("components", components).put("exportedAt", now)
            .put("id", UUID.randomUUID().toString()).put("name", name).put("version", 1)
        outer["appearance_kit.json"] = kit.toString(2).toByteArray(Charsets.UTF_8)
        return ZipUtils.zip(outer)
    }

    /** Archive 阅读排版包（readConfig.json：pageAnim 用 Archive 序号、titleSize 用差值、underlineMode、bgStr 带 Archive bg 目录）。 */
    fun arcLayoutZip(theme: UnifiedTheme, assets: AssetSource): ByteArray {
        val reader = theme.reader
        val entries = LinkedHashMap<String, ByteArray>()
        val warnings = ArrayList<String>()
        val o = if (reader?.rawLayoutKind == AppKind.ARC && !reader.rawLayoutJson.isNullOrBlank()) {
            runCatching { JSONObject(reader.rawLayoutJson) }.getOrNull() ?: JSONObject()
        } else JSONObject()

        val name = theme.name
        val textSize = reader?.fontSize ?: 17
        fun bgMode(prefix: String, rm: ReaderMode, fallbackBg: String, fallbackAccent: String) {
            val imgBytes = rm.bgImage?.let { assets.load(it) }
            if (imgBytes != null && imgBytes.size >= 16) {
                val fn = "bg_${if (prefix.isEmpty()) "day" else "night"}${extOf(rm.bgImage)}"
                entries[fn] = imgBytes
                o.put("bgType$prefix", 2)
                o.put("bgStr$prefix", ARCHIVE_BG_ROOT + fn)
                o.put("bgAlpha$prefix", rm.bgAlpha.coerceIn(0, 100))
                o.put("bgAlpha", rm.bgAlpha.coerceIn(0, 100))
            } else {
                val bg = hexOrNull(rm.bgColor) ?: fallbackBg
                o.put("bgType$prefix", 0)
                o.put("bgStr$prefix", bg)
                if (prefix.isEmpty()) o.put("bgAlpha", 100) else o.put("bgAlphaNight", 100)
            }
            o.put("textColor$prefix", ReaderLayout.nativeReaderColor(rm.textColor, color(fallbackBg)))
            o.put("textAccentColor$prefix", ReaderLayout.nativeReaderColor(rm.accentColor, color(fallbackAccent)))
            val bgArgb = color(rm.bgColor ?: fallbackBg)
            o.put("darkStatusIcon$prefix", ReaderLayout.brightnessOf(bgArgb) > 145)
        }
        bgMode("", reader?.light ?: ReaderMode(), "#FFFFFF", "#315F4C")
        bgMode("Night", reader?.dark ?: ReaderMode(), "#000000", "#FE4D55")
        o.put("bgTypeEInk", 0)
        o.put("bgStrEInk", "#FFFFFF")
        o.put("darkStatusIconEInk", true)
        o.put("name", name)

        if (reader != null) {
            o.put("textSize", textSize)
            o.put("lineSpacingExtra", (reader.lineSpacing ?: 12).coerceIn(0, 120))
            o.put("paragraphSpacing", (reader.paragraphSpacing ?: 2).coerceIn(0, 120))
            o.put("letterSpacing", (reader.letterSpacing ?: 0f).toDouble())
            o.put("paragraphIndent", reader.paragraphIndent ?: "　　")
            o.put("paddingLeft", (reader.paddingLeft ?: 24).coerceAtLeast(0))
            o.put("paddingRight", (reader.paddingRight ?: 24).coerceAtLeast(0))
            o.put("paddingTop", (reader.paddingTop ?: 16).coerceAtLeast(0))
            o.put("paddingBottom", (reader.paddingBottom ?: 16).coerceAtLeast(0))
            o.put("textBold", (reader.textWeight ?: if (reader.bold == true) 700 else 400).coerceIn(100, 900))
            o.put("titleMode", reader.titleMode ?: 0)
            val diff = reader.titleSize?.let { if (reader.titleSizeRelative == true) it else it - textSize } ?: 0
            o.put("titleSize", diff)
            o.remove("titleSizeRelative")
            o.put("titleBold", (reader.titleWeight ?: if (reader.titleBold == true) 700 else 400).coerceIn(100, 900))
            o.put("titleTopSpacing", reader.titleTopSpacing ?: 0)
            o.put("titleBottomSpacing", reader.titleBottomSpacing ?: 20)
            o.put("titleLineSpacingExtra", reader.lineSpacing ?: 12)
            o.put("titleLineSpacingSub", reader.lineSpacing ?: 12)
            o.put("headerMode", reader.headerMode ?: if (reader.headerFontSize != null) 1 else 1)
            o.put("footerMode", reader.footerMode ?: 0)
            o.put("headerFontSize", reader.headerFontSize ?: 12)
            o.put("footerFontSize", reader.footerFontSize ?: 12)
            reader.underlineMode?.let { o.put("underlineMode", it) }
            reader.underlineStrokeWidth?.let { o.put("underlineStrokeWidth", it.toDouble()) }
            reader.underlineDashLength?.let { o.put("underlineDashLength", it.toDouble()) }

            // 页眉页脚栏位：Reeden 来源直接用 statusItemType 转；其它来源按现有 tip* 映射
            if (reader.rawLayoutKind == AppKind.REEDEN && !reader.rawLayoutJson.isNullOrBlank()) {
                runCatching { JSONObject(reader.rawLayoutJson) }.getOrNull()?.let { rLayout ->
                    ReaderLayout.writeNativeSlotsFromRed(rLayout, o, md3 = false, warnings = warnings)
                }
            } else if (reader.rawLayoutKind == AppKind.MD3 && !reader.rawLayoutJson.isNullOrBlank()) {
                runCatching { JSONObject(reader.rawLayoutJson) }.getOrNull()?.let { mLayout ->
                    for (prefix in listOf("Header", "Footer")) {
                        for (side in ReaderLayout.slotSides) {
                            val (type, text) = ReaderLayout.nativeSlotTypeAndText(mLayout, prefix, side)
                            val ck = prefix + (if (side == "Center") "Middle" else side)
                            o.put("tip$ck", ReaderLayout.statusToArchive(type))
                            o.put("customTip$ck", if (type == "custom") text else "")
                        }
                    }
                }
            }
            // pageAnim：IR 中存的是 MD3 序号，导出 ARC 需转 Archive 序号
            o.put("pageAnim", reader.pageAnim?.let { ReaderLayout.md3PageAnimToArchive(it) } ?: o.optInt("pageAnim", 2))
        } else {
            o.put("textSize", 17).put("lineSpacingExtra", 12).put("paragraphSpacing", 5).put("pageAnim", 2)
        }
        o.put("pageAnimEInk", 4)
        o.put("underlineMode", o.optInt("underlineMode", 0))
        o.remove("underline")
        o.remove("dottedLine")
        ReaderLayout.normalizeSpacingInts(o)
        entries["readConfig.json"] = o.toString(2).toByteArray(Charsets.UTF_8)
        return ZipUtils.zip(entries)
    }

    // ---------------------------------------------------------------- Reeden

    private fun reedenColors(
        mode: ModeColors,
        bgRef: String?,
        cardBgRef: String?,
        readerSchemaId: String?,
        coverGalleryId: String?,
        navbarPackId: String?,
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
        o.put("popoverColor", hexOrNull(mode.bottomBar ?: mode.surface) ?: "#FFEEEBE3")
        o.put("cardBackgroundImage", cardBgRef ?: JSONObject.NULL)
        o.put("cardBackgroundImageFit", "cover")
        o.put("cardBackgroundImageOpacity", 1.0)
        o.put("mutedColor", hexOrNull(mode.bottomBar) ?: hexOrNull(mode.surface) ?: "#FFEEEBE3")
        o.put("borderColor", hexOrNull(mode.outline) ?: JSONObject.NULL)
        o.put("dividerColor", hexOrNull(mode.divider) ?: hexOrNull(mode.outline) ?: JSONObject.NULL)
        o.put("inputBackgroundColor", hexOrNull(mode.inputBackground) ?: hexOrNull(mode.surface) ?: JSONObject.NULL)
        o.put("shelfColor", hexOrNull(mode.shelf) ?: JSONObject.NULL)
        o.put("backgroundImage", bgRef ?: JSONObject.NULL)
        o.put("backgroundImageFit", "cover")
        o.put("backgroundImageOpacity", 1.0)
        o.put("coverGalleryId", coverGalleryId ?: JSONObject.NULL)
        o.put("navbarPackId", navbarPackId ?: JSONObject.NULL)
        o.put("readerColorSchemaId", readerSchemaId ?: JSONObject.NULL)
        o.put("cardShadow", 0)
        o.put("cardBackgroundBlur", 0.0)
        o.put("cardBorder", cardBorder)
        if (cardRadius != null) o.put("cardRadius", cardRadius.toDouble())
        if (bgBlur != null && bgBlur > 0) o.put("backgroundImageBlur", bgBlur.toDouble())
        o.put("searchFieldBorder", false)
        o.put("switchBorder", false)
        o.put("tabBorder", false)
        o.put("themeEffectType", "ripple")
        return o
    }

    private fun reedLineSpacingFloat(extra: Int?, size: Double): Double =
        Math.round(ReaderLayout.extraToReedenLineSpacing(extra, size).toDouble() * 1000.0) / 1000.0

    fun reedenRed(theme: UnifiedTheme, assets: AssetSource): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        val storeNames = HashSet<String>()
        val a = theme.assets

        var lightBgRef: String? = null
        var darkBgRef: String? = null
        var lightCardRef: String? = null
        var darkCardRef: String? = null
        a.bgLight?.let { assets.load(it) }?.let { entries["light/theme_bg.img"] = it; lightBgRef = ReedenCodec.md5Upper(it) }
        a.bgDark?.let { assets.load(it) }?.let { entries["dark/theme_bg.img"] = it; darkBgRef = ReedenCodec.md5Upper(it) }
        a.panelLight?.let { assets.load(it) }?.let { entries["light/card_bg.img"] = it; lightCardRef = ReedenCodec.md5Upper(it) }
        a.panelDark?.let { assets.load(it) }?.let { entries["dark/card_bg.img"] = it; darkCardRef = ReedenCodec.md5Upper(it) }

        // 封面图集：meta.json 在前、编号 .jpg 条目（STORE 不压缩，符合 Reeden 顺序导入器习惯）
        val lightCover = a.coverLight.mapNotNull { ref -> assets.load(ref)?.let { ref to it } }
        val darkCover = a.coverDark.mapNotNull { ref -> assets.load(ref)?.let { ref to it } }
        var lightCoverId: String? = null
        var darkCoverId: String? = null
        fun writeGallery(list: List<Pair<String, ByteArray>>, id: String): String? {
            if (list.isEmpty()) return null
            entries["cover_gallery/$id/meta.json"] = JSONObject().put("name", theme.name + " 封面").put("transparentOptimization", false).toString().toByteArray(Charsets.UTF_8)
            list.forEachIndexed { idx, (_, bytes) ->
                val p = "cover_gallery/$id/${idx + 1}.jpg"
                entries[p] = bytes
                storeNames.add(p)
            }
            return id
        }
        if (lightCover.isNotEmpty() || darkCover.isNotEmpty()) {
            if (lightCover.isNotEmpty() && darkCover.isNotEmpty() && lightCover.map { it.first } == darkCover.map { it.first }) {
                val shared = writeGallery(lightCover, "yuemei_cover")!!
                lightCoverId = shared; darkCoverId = shared
            } else {
                lightCoverId = writeGallery(lightCover, "yuemei_cover_light")
                darkCoverId = writeGallery(darkCover, "yuemei_cover_dark")
            }
        }

        // 底栏图标包：MD3 槽位 → Reeden 槽位（与正向映射互为逆映射）
        val md3ToReedNav = listOf("home" to "home", "bookshelf" to "feature", "explore" to "statistics", "rss" to "notes", "my" to "settings")
        var navLightId: String? = null
        var navDarkId: String? = null
        fun writeNavPack(isNight: Boolean, id: String): String? {
            val dir = "navbar_pack/$id"
            val files = LinkedHashMap<String, ByteArray>()
            var count = 0
            for ((md3Name, reedName) in md3ToReedNav) {
                val normalRef = a.navIcons[md3Name]
                val selectedRef = a.navIcons["$md3Name.selected"] ?: normalRef
                for ((state, ref) in listOf("normal" to normalRef, "selected" to selectedRef)) {
                    val bytes = ref?.let { assets.load(it) } ?: continue
                    files["$dir/${reedName}_$state.png"] = toPngOrOriginal(bytes)
                    count++
                }
            }
            if (count == 0) return null
            // meta.json 放最前
            val metaPath = "$dir/meta.json"
            entries[metaPath] = JSONObject().put("name", theme.name).put("matchMode", "byType").put("isNight", isNight).toString().toByteArray(Charsets.UTF_8)
            for ((k, v) in files) entries[k] = v
            return id
        }
        navLightId = writeNavPack(false, "yuemei_nav_light")
        navDarkId = writeNavPack(true, "yuemei_nav_dark")

        // 阅读配色 reader_schema（含 layoutConfig 字符串与嵌套 lightColorSchema/darkColorSchema）
        val reader = theme.reader
        var lightReaderId: String? = null
        var darkReaderId: String? = null
        if (reader != null && !reader.isEmpty()) {
            fun baseColorSchema(mode: ReaderMode, fallback: ModeColors, isDark: Boolean, id: String, nameSuffix: String): JSONObject {
                val ts = System.currentTimeMillis()
                val s = JSONObject()
                s.put("id", id)
                s.put("updateAt", ts)
                s.put("createAt", ts)
                s.put("name", theme.name + nameSuffix)
                s.put("encrypted", JSONObject.NULL)
                s.put("hidden", false)
                s.put("builtin", false)
                s.put("backgroundColor", hexOrNull(mode.bgColor) ?: hexOrNull(fallback.background) ?: if (isDark) "#FF1C1917" else "#FFFAF9F6")
                s.put("textColor", hexOrNull(mode.textColor) ?: hexOrNull(fallback.onBackground) ?: if (isDark) "#FFFAF9F6" else "#FF1C1917")
                s.put("primaryColor", hexOrNull(mode.accentColor) ?: hexOrNull(fallback.primary) ?: "#FFD97757")
                s.put("backgroundImageUrl", JSONObject.NULL)
                s.put("backgroundImageOpacity", mode.bgAlpha.coerceIn(0, 100) / 100.0)
                s.put("backgroundImageFit", JSONObject.NULL)
                s.put("backgroundImageBlur", 0)
                s.put("statusBarFontColorMode", 0)
                s.put("statusBarFontColor", JSONObject.NULL)
                s.put("headerStatusBarFontColor", hexOrNull(if (isDark) reader.tipHeaderColorNight ?: reader.tipHeaderColor else reader.tipHeaderColor) ?: s.getString("textColor"))
                s.put("footerStatusBarFontColor", hexOrNull(if (isDark) reader.tipFooterColorNight ?: reader.tipFooterColor else reader.tipFooterColor) ?: s.getString("textColor"))
                s.put("popupBackgroundColor", JSONObject.NULL)
                s.put("layoutConfig", JSONObject.NULL)
                s.put("themeMode", if (isDark) "dark" else "light")
                s.put("sortOrder", -1)
                s.put("groupId", JSONObject.NULL)
                return s
            }

            val lightColorSchema = baseColorSchema(reader.light, theme.light, false, "yuemei_reader_light", " 日间")
            val darkColorSchema = baseColorSchema(reader.dark, theme.dark, true, "yuemei_reader_dark", " 夜间")

            fun buildLayoutJson(): JSONObject {
                val textSize = (reader.fontSize ?: 17).toDouble()
                val l = JSONObject()
                l.put("fontSize", textSize)
                l.put("letterSpacing", Math.round((reader.letterSpacing ?: 0f) * textSize * 1000.0) / 1000.0)
                l.put("lineSpacing", reedLineSpacingFloat(reader.lineSpacing, textSize))
                l.put("paragraphSpacing", Math.round(ReaderLayout.extraToReedenParagraphSpacing(reader.lineSpacing, reader.paragraphSpacing, textSize).toDouble() * 1000.0) / 1000.0)
                l.put("paragraphIndent", ReaderLayout.reedIndentFromLegado(reader.paragraphIndent))
                val diff = reader.titleSize?.let { if (reader.titleSizeRelative == true) it else it - textSize.toInt() } ?: 0
                l.put("titleAlign", if (reader.titleMode == 1) "center" else "defaults")
                l.put("titleFontSizeDiff", diff)
                l.put("txtTitleFontSizeDiff", diff)
                val tw = reader.titleWeight ?: if (reader.titleBold == true) 700 else 400
                l.put("titleBoldEnabled", tw >= 600)
                l.put("titleFontBold", (tw / 100).coerceIn(1, 9))
                l.put("titlePaddingBottom", reader.titleBottomSpacing ?: 20)
                l.put("titleMarginTop", reader.titleTopSpacing ?: 0)
                l.put("fontSize", textSize)
                l.put("fontBold", 1)
                val textW = reader.textWeight ?: if (reader.bold == true) 700 else 400
                l.put("textFontWeight", (textW / 100).coerceIn(1, 9))
                l.put("contentPaddingTop", reader.paddingTop ?: 16)
                l.put("contentPaddingBottom", reader.paddingBottom ?: 16)
                l.put("paddingLeft", reader.paddingLeft ?: 24)
                l.put("paddingRight", reader.paddingRight ?: 24)
                l.put("useTopSafeArea", true)
                l.put("useBottomSafeArea", true)
                l.put("turnPageType", ReaderLayout.turnTypeName(reader.pageAnim ?: 2, md3 = true) ?: "simulation")
                l.put("headerStatusBarFontSize", reader.headerFontSize ?: 12)
                l.put("footerStatusBarFontSize", reader.footerFontSize ?: 12)
                l.put("statusBarFontSize", 12)
                l.put("lineUnderlineStyle", when (reader.underlineMode) { 1 -> "solid"; 2 -> "dashed"; else -> "none" })
                l.put("lineUnderlineHeight", (reader.underlineStrokeWidth ?: 1f).toDouble())
                l.put("lineUnderlineFullWidth", reader.underlineExtend ?: false)
                l.put("lineUnderlineDashLength", (reader.underlineDashLength ?: 6f).toDouble())
                l.put("lineUnderlineOpacity", 100)
                l.put("lineUnderlineColor", reader.underlineColor ?: JSONObject.NULL)

                // 槽位：优先沿用 Reeden 原始 statusItemType*，否则从 MD3 tip* 反推
                if (reader.rawLayoutKind == AppKind.REEDEN && !reader.rawLayoutJson.isNullOrBlank()) {
                    runCatching { JSONObject(reader.rawLayoutJson) }.getOrNull()?.let { src ->
                        for (prefix in listOf("Header", "Footer")) for (side in ReaderLayout.slotSides) {
                            val k = "statusItemType$prefix$side"
                            if (src.has(k)) l.put(k, src.optString(k, "none"))
                            val ck = "customTemplate$prefix$side"
                            if (src.has(ck)) l.put(ck, src.optString(ck, ""))
                        }
                    }
                } else {
                    val cfgForSlots = reader.rawLayoutJson?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
                    ReaderLayout.writeRedSlotsFromNative(cfgForSlots, l, (reader.headerMode ?: 1) != 2, reader.footerMode != 1)
                }
                return l
            }

            fun writeSchemaDir(dirId: String, colorSchema: JSONObject, sibling: JSONObject, mode: ReaderMode, isDark: Boolean): String {
                val bgImg = mode.bgImage?.let { assets.load(it) }
                if (bgImg != null) {
                    entries["reader_schema/$dirId/bg.img"] = bgImg
                    colorSchema.put("backgroundImageUrl", ReedenCodec.md5Upper(bgImg))
                    colorSchema.put("backgroundImageFit", "fill")
                }
                val layout = buildLayoutJson()
                // Reeden 原生把日/夜两套完整配色对象嵌在 layoutConfig.lightColorSchema / darkColorSchema 里
                layout.put("lightColorSchema", if (isDark) sibling else colorSchema)
                layout.put("darkColorSchema", if (isDark) colorSchema else sibling)
                layout.put("useDarkMode", isDark)
                colorSchema.put("layoutConfig", layout.toString())

                // boundTitleStyle（标题独立颜色/字重）
                val titleColorHex = (if (isDark) reader.titleColorNight ?: reader.titleColor else reader.titleColor)
                if (!titleColorHex.isNullOrBlank() || reader.titleWeight != null || reader.titleMode == 2) {
                    val cssColor = ReaderLayout.nativeReaderColor(titleColorHex, color(colorSchema.getString("textColor")))
                    val bts = JSONObject()
                        .put("id", "yuemei_title_${if (isDark) "dark" else "light"}")
                        .put("name", "标题")
                        .put("layout", "single")
                        .put("containerCss", "")
                        .put("numberCss", "")
                        .put("titleCss", buildString {
                            if (reader.titleMode == 2) append("display: none; ")
                            if (titleColorHex != null) append("color: $cssColor; ")
                            if (reader.titleWeight != null) append("font-weight: ${reader.titleWeight}; ")
                        }.trim())
                    colorSchema.put("boundTitleStyle", bts)
                }

                entries["reader_schema/$dirId/schema.json"] = colorSchema.toString(2).toByteArray(Charsets.UTF_8)
                return dirId
            }

            lightReaderId = writeSchemaDir("yuemei_light", lightColorSchema, darkColorSchema, reader.light, false)
            darkReaderId = writeSchemaDir("yuemei_dark", darkColorSchema, lightColorSchema, reader.dark, true)
            // 让回读时 light 指向带完整 layoutConfig 的 schema
        }

        val root = JSONObject()
        root.put("name", theme.name)
        root.put("light", reedenColors(theme.light, lightBgRef, lightCardRef, lightReaderId, lightCoverId, navLightId, theme.cardRadius, theme.cardBorder, theme.bgBlur))
        root.put("dark", reedenColors(theme.dark, darkBgRef, darkCardRef, darkReaderId, darkCoverId, navDarkId, theme.cardRadius, theme.cardBorder, theme.bgBlur))

        // theme.json 放 zip 第一项
        val ordered = LinkedHashMap<String, ByteArray>()
        ordered["theme.json"] = root.toString(2).toByteArray(Charsets.UTF_8)
        for ((k, v) in entries) ordered[k] = v
        val zip = ZipUtils.zip(ordered, storeNames = storeNames)
        return ReedenCodec.RED4_HEADER + zip
    }

    // ---------------------------------------------------------------- Readingo

    fun readingoRgshare(theme: UnifiedTheme, assets: AssetSource, encrypt: Boolean = false, password: String? = null): ByteArray {
        val (zipBytes, _) = ReadingoExporter.build(theme, assets)
        return if (encrypt) ReadingoCodec.encryptShare2(zipBytes, password) else zipBytes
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
                notes.add("阅读样式已按物理行高换算行距/段距、字距使用 em 单位、行距段距取整为 Int；需要保留高亮规则可在主题详情用「转换」")
            }
            AppKind.ARC -> {
                val arr = JSONArray()
                    .put(arcConfig(theme, theme.light, false, assets, HashMap()))
                    .put(arcConfig(theme, theme.dark, true, assets, HashMap()))
                emit(
                    "${base}_ARC主题配色.json", arr.toString(2).toByteArray(Charsets.UTF_8), "application/json",
                    "ARC 主题配色（日+夜，单文件，跟随系统切换）",
                )
                emit("${base}_ARC日间包.zip", arcPackage(theme, theme.light, false, assets), "application/zip", "ARC 日间单模式主题包")
                emit("${base}_ARC夜间包.zip", arcPackage(theme, theme.dark, true, assets), "application/zip", "ARC 夜间单模式主题包")
                emit(
                    "${base}_ARC完整主题包.zip", arcAppearanceKitZip(theme, assets), "application/zip",
                    "Archive 完整主题包（appearance_kit + 底栏图标 + 封面合集，日+夜）",
                )
                if (includeReader) {
                    emit("${base}_ARC阅读排版.zip", arcLayoutZip(theme, assets), "application/zip", "Archive 阅读排版包（readConfig.json）")
                }
                notes.add("Archive 新版导入器优先使用「完整主题包」（appearance_kit，含日夜主题、底栏图标与封面合集）+「阅读排版包」；单模式包与配色 JSON 供旧版使用")
                notes.add("Archive 阅读排版中图片背景会写入 /storage/emulated/0/Android/data/io.legado.app.Archive/files/bg/ 下的文件名；若导入后无图，请把排版包内背景图放进该目录或手动重选")
            }
            AppKind.REEDEN -> {
                emit("${base}_Reeden.red", reedenRed(theme, assets), "application/octet-stream", "Reeden 主题包 (.red，标准 RED\\x04 头)")
                notes.add("Reeden 包包含日/夜背景图与卡片背景图（MD5 引用）、reader_schema（嵌套 lightColorSchema/darkColorSchema 与标题样式），以及底栏图标包、封面图集")
                notes.add("图片引用写入标准 RED\\x04（0x04 版本字节）魔数，可直接导入 Reeden 或被成熟转换器识别")
            }
            AppKind.READINGO -> {
                emit("${base}_Readingo.rgshare", readingoRgshare(theme, assets, false), "application/octet-stream", "Readingo 明文主题包 (.rgshare)")
                emit("${base}_Readingo.rgshare2", readingoRgshare(theme, assets, true), "application/octet-stream", "Readingo 加密分享包 (.rgshare2，内置密钥加密)")
                notes.add("Readingo 包包含 theme.json（androidExt + 旧版兼容表）、android.json、阅读样式 RSConfig、阅读背景图、底栏四入口图标与封面组")
                notes.add("已按 Readingo 1.61 要求把边距/行段间距/页眉页脚字号等整型字段四舍五入为 Int（小数会导致阅读组件被跳过）；首行缩进若由全局设置控制，导入后请核对")
            }
            AppKind.UNKNOWN -> notes.add("未知的目标格式")
        }
        return ConversionOutcome(files, notes)
    }
}
