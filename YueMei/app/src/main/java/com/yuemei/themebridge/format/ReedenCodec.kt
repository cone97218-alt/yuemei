package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
import com.yuemei.themebridge.model.ReaderStyle
import com.yuemei.themebridge.model.ThemeAssets
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONObject
import java.security.MessageDigest
import kotlin.math.roundToInt

/**
 * Reeden 应用主题（.red / .json 主题包）解析。
 *
 * 格式依据（2026-12 核对）：阅读 ARC 的 Reeden 导入器 + 开源项目 Yuedu-reader 的 ReedenThemeManifest/Importer
 * 对真实主题包（薄绿、铭-粉色小窝、山风、周一-米蓝 等）的字段记录：
 * - 容器：4 字节 `RED` + 版本号。0x04 = 明文 ZIP；0x10 = 私有加密包（只识别、不解析）。
 * - ZIP：theme.json {name, light, dark}；light/dark 为 ReedenThemeVariant，颜色为 #AARRGGBB。
 *   背景图固定放在 light/theme_bg.img、dark/theme_bg.img；卡片背景图固定放在 light/card_bg.img、dark/card_bg.img；
 *   JSON 里的 backgroundImage / cardBackgroundImage 只是「有图」的标记（真实值是对应文件字节的 MD5 大写）。
 * - 资源目录：cover_gallery/<id>/（1.jpg、2.jpg… 数字序 + meta.json）、navbar_pack/<id>/（<tab>_normal / <tab>_selected）、
 *   custom_splash/<id>/、reader_schema/<id>/schema.json + bg.img。
 * - dark.enabled == false 表示作者没做深色，其颜色是残留值，应按浅色自动派生。
 * - reader_schema/<id>/schema.json：backgroundColor、textColor、primaryColor、backgroundImageUrl、
 *   backgroundImageOpacity、backgroundImageBlur、layoutConfig（JSON 字符串：fontSize、lineSpacing、paragraphSpacing、
 *   paddingLeft/Right、fontFamily…）、themeMode。
 * - 另有一种分享包：4 字节头 + gzip(JSON)：{version, type:"theme", data:[{name, light, dark, lightBackgroundImage, darkBackgroundImage}]}。
 */
object ReedenCodec {

    const val MAGIC = "RED"

    /** Reeden 底栏文件名前缀 → MD3 导航位。 */
    private val TAB_MAP = mapOf(
        "bookshelf" to "bookshelf",
        "home" to "explore",
        "feature" to "rss",
        "settings" to "my",
    )

    fun isRedHeader(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'E'.code.toByte() && bytes[2] == 'D'.code.toByte()

    fun isRedPackageJson(root: JSONObject): Boolean {
        val data = root.arr("data") ?: return false
        val type = root.str("type")
        if (type != null && type != "theme") return false
        val first = data.optJSONObject(0) ?: return false
        return first.has("light") || first.has("dark") || first.has("lightBackgroundImage") || first.has("darkBackgroundImage")
    }

    fun isRedThemeJson(root: JSONObject): Boolean =
        (root.has("light") || root.has("dark")) && !root.has("config") && !root.has("appTheme") && !root.has("data")

    fun md5Upper(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        return digest.joinToString("") { "%02X".format(it) }
    }

    private fun color(c: JSONObject?, key: String): Int? = ColorUtils.parse(c?.str(key))

    /** 把 Reeden 的 variant 映射成一套界面配色（保留卡片透明度，背景色若带透明度则合成到不透明底色上）。 */
    private fun modeOf(c: JSONObject?, dark: Boolean): ModeColors {
        if (c == null) return ModeColors()
        val backdrop = if (dark) ColorUtils.rgb(18, 18, 20) else ColorUtils.WHITE
        fun opaqueBg(v: Int?) = v?.let { if (ColorUtils.alphaOf(it) < 255) ColorUtils.compositeOver(it, backdrop) else it }
        fun hex(v: Int?) = v?.let { ColorUtils.hex(it) }

        val bg = opaqueBg(color(c, "backgroundColor"))
        val primary = color(c, "primaryColor") ?: color(c, "accentColor")
        val accent = color(c, "accentColor")
        val fg = color(c, "foregroundColor")
        val mutedFg = color(c, "mutedForegroundColor")
        val rawCard = color(c, "cardColor") ?: color(c, "mutedColor")
        // 卡片几乎全透明时（alpha < 24）直接合成成不透明底色，避免 MD3 里卡片/输入框「消失」
        val card = rawCard?.let {
            if (ColorUtils.alphaOf(it) < 24) ColorUtils.mix(bg ?: backdrop, fg ?: ColorUtils.readableOn(bg ?: backdrop), 0.06f) else it
        }
        val bar = color(c, "tabBackgroundColor") ?: color(c, "mutedColor") ?: color(c, "cardColor")
        val shelf = opaqueBg(color(c, "shelfColor"))
        val input = opaqueBg(color(c, "inputBackgroundColor") ?: color(c, "searchFieldBackgroundColor"))

        return ModeColors(
            primary = hex(primary),
            // accentColor 在 Reeden 里是次级强调色；缺失时先留空，complete() 之后按主色与背景混合派生
            secondary = if (accent != null && accent != primary) hex(accent) else null,
            background = hex(bg),
            surface = hex(card),
            onBackground = hex(fg),
            onSurfaceVariant = hex(mutedFg),
            outline = hex(color(c, "borderColor") ?: color(c, "dividerColor")),
            bottomBar = hex(bar?.let { if (ColorUtils.alphaOf(it) < 255) ColorUtils.compositeOver(it, bg ?: backdrop) else it }),
            shelf = hex(shelf),
            divider = hex(color(c, "dividerColor")),
            inputBackground = hex(input),
        )
    }

    /**
     * 映射后的「好看」兜底：
     * - 正文与背景对比度不足时换成可读前景；
     * - 主色/次色与正文色对比度不足时（MD3 用正文色当按钮文字色）朝远离正文色方向微调主色；
     * - 次要文字与背景对比度不足时向正文色靠拢。
     * 返回调整后的配色，以及是否做过调整。
     */
    private fun safeguard(m: ModeColors): Pair<ModeColors, Boolean> {
        val bg = ColorUtils.parse(m.background) ?: return m to false
        var changed = false
        var onBg = ColorUtils.parse(m.onBackground) ?: ColorUtils.readableOn(bg)
        if (ColorUtils.contrast(onBg, bg) < 4.5) {
            onBg = ColorUtils.readableOn(bg)
            changed = true
        }
        var onVar = ColorUtils.parse(m.onSurfaceVariant) ?: ColorUtils.mix(onBg, bg, 0.32f)
        if (ColorUtils.contrast(onVar, bg) < 3.0) {
            onVar = ColorUtils.mix(onBg, bg, 0.25f)
            changed = true
        }
        var primary = ColorUtils.parse(m.primary) ?: ColorUtils.rgb(103, 80, 164)
        val p2 = ColorUtils.ensureContrast(onBg, primary, 3.0)
        if (p2 != primary) {
            primary = p2
            changed = true
        }
        var secondary = ColorUtils.parse(m.secondary) ?: ColorUtils.mix(primary, bg, 0.3f)
        val s2 = ColorUtils.ensureContrast(onBg, secondary, 2.2)
        if (s2 != secondary) {
            secondary = s2
            changed = true
        }
        return m.copy(
            primary = ColorUtils.hex(primary),
            secondary = ColorUtils.hex(secondary),
            onBackground = ColorUtils.hex(onBg),
            onSurfaceVariant = ColorUtils.hex(onVar),
        ) to changed
    }

    private fun resolve(entries: Map<String, ByteArray>, path: String?): ByteArray? {
        val p = path?.trim().orEmpty().replace('\\', '/').removePrefix("./").removePrefix("/")
        if (p.isEmpty()) return null
        entries[p]?.let { return it }
        return entries.entries.firstOrNull { it.key.endsWith("/$p") || it.key == p.substringAfterLast('/') }?.value
    }

    private fun readerSchema(entries: Map<String, ByteArray>, id: String?): JSONObject? {
        if (id.isNullOrBlank()) return null
        val bytes = resolve(entries, "reader_schema/$id/schema.json") ?: return null
        return parseJson(bytes) as? JSONObject
    }

    private fun readerMode(
        schema: JSONObject,
        entries: Map<String, ByteArray>,
        schemaId: String,
        sink: AssetSink,
        assetKey: String,
        fallbackAccent: String?,
        notes: MutableList<String>,
    ): ReaderMode {
        val bgRaw = ColorUtils.parse(schema.str("backgroundColor"))
        val bg = bgRaw?.let { if (ColorUtils.alphaOf(it) < 255) ColorUtils.compositeOver(it, ColorUtils.WHITE) else it }
        val hasImage = schema.str("backgroundImageUrl") != null
        val imgBytes = if (hasImage) resolve(entries, "reader_schema/$schemaId/bg.img") else null
        val bgImage = imgBytes?.let { sink.save(assetKey, it, ZipUtils.imageExt(it)) }
        if (hasImage && imgBytes == null) notes.add("Reeden 阅读配色声明了背景图，但包内没有 reader_schema/$schemaId/bg.img，已回退为纯色背景")
        val opacity = schema.floatOrNull("backgroundImageOpacity") ?: 1f
        val blur = schema.floatOrNull("backgroundImageBlur") ?: 0f
        if (bgImage != null && blur > 0f) notes.add("Reeden 阅读背景图的模糊（$blur）在 MD3 阅读样式里没有对应项，已忽略")
        return ReaderMode(
            bgColor = bg?.let { ColorUtils.hex(it) },
            bgImage = bgImage,
            textColor = ColorUtils.parse(schema.str("textColor"))?.let { ColorUtils.hex(it) },
            accentColor = ColorUtils.parse(schema.str("primaryColor"))?.let { ColorUtils.hex(it) } ?: fallbackAccent,
            bgAlpha = if (bgImage != null) (opacity.coerceIn(0f, 1f) * 100).roundToInt() else 100,
        )
    }

    private fun decodeOne(
        root: JSONObject,
        entries: Map<String, ByteArray>,
        inlineLight: ByteArray?,
        inlineDark: ByteArray?,
        fallbackName: String,
        ctx: DecodeContext,
        sourceFormat: String,
    ): UnifiedTheme {
        val id = ctx.newId()
        val sink = ctx.sinkFor(id)
        val notes = ArrayList<String>()
        val name = root.str("name")?.ifBlank { null } ?: fallbackName
        val lightJson = root.obj("light")
        var darkJson = root.obj("dark")
        if (darkJson?.boolOrNull("enabled") == false) {
            notes.add("Reeden 主题未启用深色模式（dark.enabled=false），已按浅色配色自动派生深色模式")
            darkJson = null
        }
        if (lightJson == null) notes.add("Reeden 主题缺少 light 配置，已用深色配置反向派生浅色配色")
        if (darkJson == null && root.obj("dark")?.boolOrNull("enabled") != false) {
            notes.add("Reeden 主题没有配置深色模式，已按浅色配色自动派生")
        }

        val rawLight = modeOf(lightJson, false)
        val rawDark = modeOf(darkJson, true)
        var (light, dark) = ColorUtils.complete(rawLight, rawDark)
        val (safeLight, changedL) = safeguard(light)
        val (safeDark, changedD) = safeguard(dark)
        light = safeLight
        dark = safeDark
        if (changedL || changedD) notes.add("为保证金沙可读性，微调了主色/正文色的明度（原配色对比度不足）")

        val author = lightJson?.str("author")?.ifBlank { null } ?: darkJson?.str("author").orEmpty()
        val description = lightJson?.str("description")?.ifBlank { null } ?: darkJson?.str("description").orEmpty()

        // 背景图：JSON 里 backgroundImage 非空才代表有图（文件固定在 light|dark/theme_bg.img）
        fun wantImage(json: JSONObject?, key: String): Boolean {
            if (json == null) return false
            if (json.has(key)) return json.str(key) != null
            return true // 字段缺失时按文件存在与否兜底
        }
        val bgLightBytes = inlineLight ?: if (wantImage(lightJson, "backgroundImage")) resolve(entries, "light/theme_bg.img") else null
        val bgDarkBytes = inlineDark ?: if (wantImage(darkJson, "backgroundImage")) resolve(entries, "dark/theme_bg.img") else null
        val bgLight = bgLightBytes?.let { sink.save("bgLight", it, ZipUtils.imageExt(it)) }
        val bgDark = bgDarkBytes?.let { sink.save("bgDark", it, ZipUtils.imageExt(it)) }

        // 卡片背景图：固定在 light|dark/card_bg.img
        fun wantCard(json: JSONObject?): Boolean = json?.str("cardBackgroundImage") != null
        val panelLightBytes = if (wantCard(lightJson)) resolve(entries, "light/card_bg.img") ?: resolve(entries, lightJson?.str("cardBackgroundImage")) else null
        val panelDarkBytes = if (wantCard(darkJson)) resolve(entries, "dark/card_bg.img") ?: resolve(entries, darkJson?.str("cardBackgroundImage")) else null
        val panelLight = panelLightBytes?.let { sink.save("panelLight", it, ZipUtils.imageExt(it)) }
        val panelDark = panelDarkBytes?.let { sink.save("panelDark", it, ZipUtils.imageExt(it)) }
        if (wantCard(lightJson) && panelLight == null) notes.add("Reeden 主题声明了卡片背景图，但包内没有 light/card_bg.img")

        // 封面图集：1.jpg、2.jpg… 数字顺序，跳过 json
        val coverLight = ArrayList<String>()
        val coverDark = ArrayList<String>()
        fun collectGallery(galleryId: String?, target: MutableList<String>, prefix: String) {
            if (galleryId.isNullOrBlank()) return
            val dir = "cover_gallery/$galleryId/"
            val files = entries.filter {
                it.key.startsWith(dir) && !it.key.substringAfterLast('/').endsWith(".json", true) && ZipUtils.isImage(it.value)
            }.entries.sortedWith(
                compareBy<Map.Entry<String, ByteArray>>(
                    { it.key.substringAfterLast('/').substringBeforeLast('.').toIntOrNull() ?: Int.MAX_VALUE },
                    { it.key },
                )
            )
            for ((_, v) in files) {
                target.add(sink.save("${prefix}_${target.size}", v, ZipUtils.imageExt(v)))
            }
        }
        val lightGallery = lightJson?.str("coverGalleryId")
        val darkGallery = darkJson?.str("coverGalleryId")
        collectGallery(lightGallery, coverLight, "coverLight")
        if (!darkGallery.isNullOrBlank() && darkGallery != lightGallery) {
            collectGallery(darkGallery, coverDark, "coverDark")
        } else if (coverLight.isNotEmpty()) {
            coverDark.addAll(coverLight)
        }
        if (coverLight.isNotEmpty() || coverDark.isNotEmpty()) {
            notes.add("Reeden 主题包含封面图集（日间 ${coverLight.size} 张 / 夜间 ${coverDark.size} 张），转换到 MD3 时会作为封面图集一并带上")
        }

        // 底栏图标包：<tab>_normal / <tab>_selected；SVG 无法直接给 MD3 用，跳过
        val nav = LinkedHashMap<String, String>()
        val skippedTabs = LinkedHashSet<String>()
        var svgSkipped = 0
        fun collectNav(packId: String?) {
            if (packId.isNullOrBlank()) return
            val dir = "navbar_pack/$packId/"
            for ((k, v) in entries) {
                if (!k.startsWith(dir)) continue
                val fileName = k.substringAfterLast('/')
                val ext = fileName.substringAfterLast('.', "").lowercase()
                if (ext == "json") continue
                val base = fileName.substringBeforeLast('.')
                val selected = base.endsWith("_selected")
                val stem = base.removeSuffix("_selected").removeSuffix("_normal")
                val mapped = TAB_MAP[stem]
                if (mapped == null) {
                    skippedTabs.add(stem)
                    continue
                }
                if (ext == "svg") {
                    svgSkipped++
                    continue
                }
                if (!ZipUtils.isImage(v)) continue
                val key = if (selected) "$mapped.selected" else mapped
                if (key !in nav) nav[key] = sink.save("nav_" + key.replace('.', '_'), v, ZipUtils.imageExt(v))
            }
        }
        collectNav(lightJson?.str("navbarPackId"))
        if (darkJson?.str("navbarPackId") != lightJson?.str("navbarPackId")) collectNav(darkJson?.str("navbarPackId"))
        if (nav.isNotEmpty()) {
            if (!nav.containsKey("home") || !nav.containsKey("home.selected")) {
                notes.add("Reeden 底栏图标包没有对应 MD3「首页」的图标，MD3 首页将使用默认图标")
            }
            notes.add("已迁移 ${nav.size} 个底栏图标（Reeden 的 bookshelf/home/feature/settings 对应 MD3 的 书架/发现/RSS/我的）")
        } else if (!lightJson?.str("navbarPackId").isNullOrBlank() || !darkJson?.str("navbarPackId").isNullOrBlank()) {
            notes.add("Reeden 底栏图标包未能迁移（文件命名不是 <tab>_normal/<tab>_selected 或为 SVG）")
        }
        if (svgSkipped > 0) notes.add("有 $svgSkipped 个底栏图标是 SVG，MD3 只支持位图，已跳过")
        if (skippedTabs.isNotEmpty()) notes.add("Reeden 底栏图标中的 ${skippedTabs.joinToString("、")} 标签在 MD3 没有对应导航位，已跳过")

        // 阅读配色：优先用 reader_schema/<id>/schema.json，这才是 Reeden 阅读页真正的配色
        val lightSchemaId = lightJson?.str("readerColorSchemaId")
        val darkSchemaId = darkJson?.str("readerColorSchemaId") ?: lightSchemaId
        val lightSchema = readerSchema(entries, lightSchemaId)
        // 深色被禁用或缺失时，深色阅读配色按应用深色配色派生，不复用浅色阅读背景图
        val darkSchema = when {
            darkJson == null -> null
            darkSchemaId == lightSchemaId -> lightSchema
            else -> readerSchema(entries, darkSchemaId)
        }

        val reader: ReaderStyle
        if (lightSchema != null) {
            val lightMode = readerMode(
                lightSchema, entries, lightSchemaId!!, sink, "readerBgLight",
                fallbackAccent = light.primary, notes = notes,
            )
            val darkMode = if (darkSchema != null) {
                readerMode(
                    darkSchema, entries, darkSchemaId!!, sink, "readerBgDark",
                    fallbackAccent = dark.primary, notes = notes,
                )
            } else {
                ReaderMode(bgColor = dark.background, textColor = dark.onBackground, accentColor = dark.primary, bgAlpha = 100)
            }
            var fontSize: Int? = null
            var lineSpacing: Int? = null
            var paragraphSpacing: Int? = null
            var padLeft: Int? = null
            var padRight: Int? = null
            var letterSpacing: Float? = null
            var paragraphIndent: String? = null
            var titleMode: Int? = null
            var titleSize: Int? = null
            var titleSizeRelative: Boolean? = null
            var titleBold: Boolean? = null
            var pageAnim: Int? = null
            var bold: Boolean? = null
            val layoutText = lightSchema.str("layoutConfig")
            if (layoutText != null) {
                val cfg = parseJson(layoutText.toByteArray()) as? JSONObject
                if (cfg == null) {
                    notes.add("Reeden 阅读排版的 layoutConfig 无法解析，仅迁移了阅读配色")
                } else {
                    fontSize = cfg.floatOrNull("fontSize")?.roundToInt()?.takeIf { it in 8..48 }
                    lineSpacing = cfg.floatOrNull("lineSpacing")?.roundToInt()?.takeIf { it in 0..60 }
                    paragraphSpacing = cfg.floatOrNull("paragraphSpacing")?.roundToInt()?.takeIf { it in 0..40 }
                    padLeft = cfg.floatOrNull("paddingLeft")?.roundToInt()?.takeIf { it in 0..80 }
                    padRight = cfg.floatOrNull("paddingRight")?.roundToInt()?.takeIf { it in 0..80 }
                    // 字间距：Reeden 是 Flutter 逻辑像素，与 sp 量级一致，限制在 0..3
                    letterSpacing = cfg.floatOrNull("letterSpacing")?.takeIf { it in 0f..3f }
                    // 首行缩进：Reeden 用 defaults / double / single / none 这类枚举
                    paragraphIndent = when (cfg.str("paragraphIndent")?.lowercase()) {
                        "defaults", "double" -> "　　"
                        "single" -> "　"
                        "none" -> ""
                        else -> null
                    }
                    // 标题位置
                    titleMode = when (cfg.str("titleAlign")?.lowercase()) {
                        "center" -> 1
                        "left", "start" -> 0
                        "hide", "hidden", "none" -> 2
                        else -> null
                    }
                    // 标题字号：Reeden 记的是相对正文的增量，MD3 支持 titleSizeRelative
                    cfg.floatOrNull("txtTitleFontSizeDiff")?.roundToInt()?.takeIf { it in -6..14 }?.let {
                        titleSize = it
                        titleSizeRelative = true
                    }
                    cfg.boolOrNull("titleBoldEnabled")?.let { titleBold = it }
                    // 翻页方式 → MD3 PageAnim（0 覆盖 1 滑动 2 仿真 3 滚动 4 淡入 5 无）
                    pageAnim = when (cfg.str("turnPageType")?.lowercase()) {
                        "cover" -> 0
                        "slide" -> 1
                        "simulation" -> 2
                        "scroll" -> 3
                        "fade" -> 4
                        "none" -> 5
                        else -> null
                    }
                    // 字重：Reeden 可能写 fontBold（0/1 或字重）或 textFontWeight（100..900）
                    val weight = cfg.floatOrNull("textFontWeight")?.takeIf { it >= 100f }
                    val fb = cfg.floatOrNull("fontBold")
                    bold = when {
                        weight != null -> weight >= 600f
                        fb != null && fb <= 1f -> fb >= 1f
                        fb != null -> fb >= 600f
                        else -> null
                    }
                    if (!cfg.str("fontFamily").isNullOrBlank() || !cfg.str("titleFontFamily").isNullOrBlank()) {
                        notes.add("Reeden 主题只记录了字体编号、没有附带字体文件，MD3 里需要手动选择字体")
                    }
                }
            }
            reader = ReaderStyle(
                light = lightMode, dark = darkMode,
                fontSize = fontSize, lineSpacing = lineSpacing, paragraphSpacing = paragraphSpacing,
                paddingLeft = padLeft, paddingRight = padRight,
                letterSpacing = letterSpacing, paragraphIndent = paragraphIndent,
                titleMode = titleMode, titleSize = titleSize, titleSizeRelative = titleSizeRelative,
                titleBold = titleBold, pageAnim = pageAnim, bold = bold,
            )
            notes.add("阅读样式来自 Reeden 的 reader_schema：背景/文字/强调色、字号、行距、段距、边距、字间距、缩进、标题与翻页方式已迁移")
        } else {
            reader = readerFromApp(light, dark, bgLight = bgLight, bgDark = bgDark)
            notes.add("Reeden 主题没有附带 reader_schema 阅读配色，已用应用主题的背景/文字/主色近似生成 MD3 阅读样式")
        }

        // 其余字段的取舍说明
        val variants = listOfNotNull(lightJson, darkJson)
        fun anyV(pred: (JSONObject) -> Boolean) = variants.any(pred)
        val unmapped = ArrayList<String>()
        if (anyV { it.arr("bookshelfCarouselImageUrls")?.length() ?: 0 > 0 }) unmapped.add("书架轮播图")
        if (anyV {
                it.str("popoverColor") != null || it.str("dialogBackgroundColor") != null ||
                    it.floatOrNull("dialogBackgroundBlur") != null || it.floatOrNull("popoverBackgroundBlur") != null
            }
        ) unmapped.add("弹窗/菜单配色与模糊")
        if (anyV { it.str("inputBorderColor") != null || it.boolOrNull("searchFieldBorder") == true }) unmapped.add("输入框/搜索框边框")
        if (anyV { (it.floatOrNull("cardBackgroundBlur") ?: 0f) > 0f }) unmapped.add("卡片背景模糊")
        if (anyV { it.boolOrNull("tabBorder") == true || it.boolOrNull("switchBorder") == true }) unmapped.add("选项卡/开关边框")
        if (anyV { (it.str("themeEffectType") ?: "none") != "none" }) unmapped.add("主题动态特效")
        if (anyV { (it.str("audiobookSkinId") ?: "follow") != "follow" }) unmapped.add("听书界面皮肤")
        if (anyV { it.str("customSplashId") != null }) unmapped.add("启动图")
        if (unmapped.isNotEmpty()) notes.add("以下 Reeden 专有项在 MD3 没有对应设置，已跳过：${unmapped.joinToString("、")}")

        val cardRadius = lightJson?.floatOrNull("cardRadius")?.takeIf { it > 0f && it <= 40f }
        if (anyV { (it.floatOrNull("cardShadow") ?: 0f) > 0f } && cardRadius == null) {
            notes.add("Reeden 的卡片阴影在 MD3 自定义配色下无法还原")
        }
        // 卡片描边：cardBorder=true 时用 borderColor 作描边色（MD3 overrideBaseCardBorder）
        val cardBorder = anyV { it.boolOrNull("cardBorder") == true }
        val cardBorderColor = (lightJson?.str("borderColor") ?: darkJson?.str("borderColor"))
            ?.let { ColorUtils.parse(it) }?.let { ColorUtils.hex(it) }
        // 应用背景图模糊：Reeden backgroundImageBlur → MD3 bgImageBlurring（单位 dp，限制 0..30）
        val bgBlur = (lightJson?.floatOrNull("backgroundImageBlur") ?: darkJson?.floatOrNull("backgroundImageBlur"))
            ?.roundToInt()?.takeIf { it > 0 }?.coerceAtMost(30)

        return UnifiedTheme(
            id = id, name = name, author = author, description = description,
            source = AppKind.REEDEN, sourceFormat = sourceFormat,
            createdAt = ctx.now(), updatedAt = ctx.now(),
            light = light, dark = dark, reader = reader,
            assets = ThemeAssets(
                bgLight = bgLight, bgDark = bgDark, panelLight = panelLight, panelDark = panelDark,
                navIcons = nav, coverLight = coverLight, coverDark = coverDark,
            ),
            notes = notes, cardRadius = cardRadius,
            cardBorder = cardBorder, cardBorderColor = cardBorderColor, bgBlur = bgBlur,
        )
    }

    /** .red 压缩包（4 字节魔数 + zip）。 */
    fun decodeZip(entries: Map<String, ByteArray>, fallbackName: String, ctx: DecodeContext): List<UnifiedTheme> {
        val key = entries.keys.firstOrNull { it == "theme.json" || it.endsWith("/theme.json") } ?: return emptyList()
        val root = parseJson(entries.getValue(key)) as? JSONObject ?: return emptyList()
        if (!isRedThemeJson(root)) return emptyList()
        return listOf(decodeOne(root, entries, null, null, fallbackName, ctx, "Reeden 主题包 (.red)"))
    }

    /** gzip JSON 分享包。 */
    fun decodePackageJson(root: JSONObject, fallbackName: String, ctx: DecodeContext, sourceFormat: String = "Reeden 主题分享包"): List<UnifiedTheme> {
        val data = root.arr("data") ?: return emptyList()
        val out = ArrayList<UnifiedTheme>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val lightImg = b64Decode(item.str("lightBackgroundImage"))
            val darkImg = b64Decode(item.str("darkBackgroundImage"))
            val name = item.str("name")?.ifBlank { null } ?: fallbackName
            out.add(decodeOne(item, emptyMap(), lightImg, darkImg, name, ctx, sourceFormat))
        }
        return out
    }

    /** 单个 {name, light, dark} JSON。 */
    fun decodeThemeJson(root: JSONObject, fallbackName: String, ctx: DecodeContext): List<UnifiedTheme> =
        listOf(decodeOne(root, emptyMap(), null, null, fallbackName, ctx, "Reeden 主题 JSON"))
}
