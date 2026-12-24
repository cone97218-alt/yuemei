package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ThemeAssets
import com.yuemei.themebridge.model.ReaderStyle
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONObject

/**
 * 阅读 ARC / Sigma（原阅读 Archive）主题格式：
 * - 主题包 zip：theme.json = Package{name, dirName, isNightTheme, updatedAt, config:{ThemeConfig.Config}} + 资源文件
 * - 剪贴板/链接 JSON：ThemeConfig.Config 对象或数组
 */
object ArcCodec {

    fun isArcConfig(o: JSONObject): Boolean =
        (o.has("themeName") || o.has("primaryColor")) && o.has("backgroundColor") &&
            !o.has("light") && !o.has("dark") && !o.has("appTheme") && !o.has("config")

    fun isArcPackage(o: JSONObject): Boolean = o.has("config") && (o.has("isNightTheme") || o.has("dirName") || o.has("name"))

    private fun resolve(path: String?, entries: Map<String, ByteArray>, baseDir: String): ByteArray? {
        val p = path?.trim().orEmpty()
        if (p.isEmpty() || p.startsWith("http", true) || p.startsWith("content://")) return null
        val norm = p.replace('\\', '/').removePrefix("./").removePrefix("/")
        entries[norm]?.let { return it }
        entries[baseDir + norm]?.let { return it }
        val base = norm.substringAfterLast('/')
        return entries.entries.firstOrNull { it.key == base || it.key.endsWith("/$base") }?.value
    }

    private fun modeOf(cfg: JSONObject): ModeColors {
        fun c(k: String) = ColorUtils.parse(cfg.str(k))?.let { ColorUtils.hex(it) }
        return ModeColors(
            primary = c("primaryColor"),
            secondary = c("accentColor") ?: c("primaryColor"),
            background = c("backgroundColor"),
            surface = c("cardColor"),
            onBackground = c("uiFontColor"),
            outline = c("panelBorderColor"),
            bottomBar = c("bottomBackground") ?: c("tabBackgroundColor"),
            shelf = c("shelfColor"),
            inputBackground = c("searchFieldBackgroundColor"),
        )
    }

    fun decodeConfig(
        cfg: JSONObject,
        fallbackName: String,
        entries: Map<String, ByteArray>,
        baseDir: String,
        ctx: DecodeContext,
        packageName: String? = null,
        packageNight: Boolean? = null,
        sourceFormat: String = "阅读 ARC 主题包",
    ): UnifiedTheme {
        val id = ctx.newId()
        val sink = ctx.sinkFor(id)
        val notes = ArrayList<String>()
        val isNight = packageNight ?: cfg.boolOrNull("isNightTheme") ?: false
        val name = packageName?.ifBlank { null } ?: cfg.str("themeName")?.ifBlank { null } ?: fallbackName

        val colors = modeOf(cfg)
        val (light, dark) = if (isNight) {
            ColorUtils.complete(ModeColors(), colors)
        } else {
            ColorUtils.complete(colors, ModeColors())
        }
        notes.add(if (isNight) "ARC 主题包是单模式（夜间），已自动派生浅色界面配色" else "ARC 主题包是单模式（日间），已自动派生深色界面配色")

        var bg: String? = null
        var panel: String? = null
        var bookInfo: String? = null
        var font: String? = null

        resolve(cfg.str("backgroundImgPath"), entries, baseDir)?.let {
            bg = sink.save(if (isNight) "bgDark" else "bgLight", it, ZipUtils.imageExt(it))
        }
        resolve(cfg.str("panelBackgroundImgPath"), entries, baseDir)?.let {
            panel = sink.save(if (isNight) "panelDark" else "panelLight", it, ZipUtils.imageExt(it))
        }
        resolve(cfg.str("bookInfoBackgroundImgPath"), entries, baseDir)?.let {
            bookInfo = sink.save(if (isNight) "bookInfoDark" else "bookInfoLight", it, ZipUtils.imageExt(it))
        }
        resolve(cfg.str("uiFontPath"), entries, baseDir)?.let {
            font = sink.save("font", it, ".ttf")
        }
        val blur = cfg.intOrNull("backgroundImgBlur") ?: 0
        if (blur > 0) notes.add("ARC 背景图模糊（$blur）不会带入 MD3 主题包，需要的话可在 MD3 主题设置里手动调整")
        cfg.str("panelBorderColor")?.let {
            ColorUtils.parse(it)?.let { c -> if (!ColorUtils.isDark(c)) notes.add("ARC 的面板描边色已映射为 MD3 的 outline 色") }
        }
        val transparent = cfg.boolOrNull("transparentNavBar") == true
        if (transparent) notes.add("ARC 的透明导航栏开关在 MD3 中没有对应项")

        val reader = readerFromApp(light, dark, bgLight = if (!isNight) bg else null, bgDark = if (isNight) bg else null)

        val assets = ThemeAssets(
            bgLight = if (!isNight) bg else null,
            bgDark = if (isNight) bg else null,
            panelLight = if (!isNight) panel else null,
            panelDark = if (isNight) panel else null,
            bookInfoLight = if (!isNight) bookInfo else null,
            bookInfoDark = if (isNight) bookInfo else null,
            font = font,
        )
        return UnifiedTheme(
            id = id, name = name, source = AppKind.ARC, sourceFormat = sourceFormat,
            createdAt = ctx.now(), updatedAt = ctx.now(),
            light = light, dark = dark, reader = reader, assets = assets, notes = notes,
        )
    }

    /** ARC 主题包 zip。 */
    fun decodeZip(entries: Map<String, ByteArray>, fallbackName: String, ctx: DecodeContext): List<UnifiedTheme> {
        val key = entries.keys.firstOrNull { it == "theme.json" || it.endsWith("/theme.json") } ?: return emptyList()
        val baseDir = key.substringBeforeLast("theme.json", "")
        val root = parseJson(entries.getValue(key)) as? JSONObject ?: return emptyList()
        if (root.has("light") || root.has("dark")) return emptyList()
        val cfg = root.obj("config")
        val notes = ArrayList<String>()
        if (cfg == null) notes.add("theme.json 里没有 config，已按包名和默认色生成")
        val base = cfg ?: JSONObject().apply {
            put("themeName", root.str("name") ?: fallbackName)
            put("isNightTheme", root.boolOrNull("isNightTheme") ?: false)
            put("primaryColor", "#FF795548")
            put("accentColor", "#FFE53935")
            put("backgroundColor", if (root.boolOrNull("isNightTheme") == true) "#FF212121" else "#FFF5F5F5")
            put("bottomBackground", if (root.boolOrNull("isNightTheme") == true) "#FF303030" else "#FFEEEEEE")
        }
        val theme = decodeConfig(
            cfg = base,
            fallbackName = root.str("name") ?: fallbackName,
            entries = entries,
            baseDir = baseDir,
            ctx = ctx,
            packageName = root.str("name"),
            packageNight = root.boolOrNull("isNightTheme"),
            sourceFormat = "阅读 ARC 主题包 (.zip)",
        )
        return listOf(theme.copy(notes = theme.notes + notes))
    }

    // ---------------------------------------------------------------- appearance_kit（多组件主题合集）与阅读排版包

    private data class KitComponent(
        val type: String,
        val isNight: Boolean,
        val zip: Map<String, ByteArray>,
        val configPath: String,
        val config: org.json.JSONObject,
    ) {
        val baseDir: String get() = configPath.substringBeforeLast('/', "")

        fun file(ref: String?): ByteArray? {
            if (ref.isNullOrBlank()) return null
            val norm = ref.trim().replace('\\', '/').removePrefix("./").removePrefix("/")
            if (norm.startsWith("http", true) || norm.startsWith("content://")) return null
            zip[norm]?.let { return it }
            zip[baseDir + norm]?.let { return it }
            // 相对 config 所在目录往上/同级查找
            val base = norm.substringAfterLast('/')
            return zip.entries.firstOrNull { it.key.startsWith(baseDir) && it.key.endsWith("/$norm") }?.value
                ?: zip.entries.firstOrNull { it.key.substringAfterLast('/') == base }?.value
        }

        fun images(): List<ByteArray> {
            val declared = config.arr("images") ?: config.obj("config")?.arr("images")
            val paths = LinkedHashSet<String>()
            if (declared != null) {
                for (i in 0 until declared.length()) {
                    val item = declared.opt(i)
                    val p = when (item) {
                        is String -> item
                        is org.json.JSONObject -> item.str("path") ?: item.str("file") ?: item.str("src") ?: item.str("url")
                        else -> null
                    }?.trim().orEmpty().replace('\\', '/').removePrefix("./").removePrefix("/")
                    if (p.isEmpty()) continue
                    if (zip.containsKey(p) || zip.containsKey(baseDir + p)) paths.add(if (zip.containsKey(p)) p else baseDir + p)
                    else zip.keys.firstOrNull { it == baseDir + p || it.endsWith("/$p") || it.substringAfterLast('/') == baseName(p) }?.let { paths.add(it) }
                }
            }
            val extras = zip.keys.filter { k ->
                val bn = k.substringAfterLast('/')
                val dir = k.substringBeforeLast('/', "")
                (baseDir.isEmpty() || dir.startsWith(baseDir.trimEnd('/'))) &&
                    bn.lowercase() != "meta.json" &&
                    bn.matches(Regex(""".*\.(png|jpe?g|gif|webp|bmp)$""", RegexOption.IGNORE_CASE)) &&
                    !paths.contains(k)
            }.sortedWith(Comparator { a, b -> ReaderLayout.naturalCompare(a.substringAfterLast('/'), b.substringAfterLast('/')) })
            val result = ArrayList<ByteArray>()
            for (p in paths) resolveZipFile(p)?.let { result.add(it) }
            for (p in extras) zip[p]?.let { result.add(it) }
            return result
        }

        private fun baseName(p: String) = p.substringAfterLast('/')

        private fun resolveZipFile(path: String): ByteArray? = zip[path] ?: zip[baseDir + path]
            ?: zip.entries.firstOrNull { it.key.endsWith("/$path") || it.key.substringAfterLast('/') == baseName(path) }?.value
    }

    private fun loadKitComponents(entries: Map<String, ByteArray>, kitKey: String): List<KitComponent> {
        val root = parseJson(entries[kitKey] ?: return emptyList()) as? org.json.JSONObject ?: return emptyList()
        val outerBase = kitKey.substringBeforeLast("appearance_kit.json", "")
        val arr = root.arr("components") ?: return emptyList()
        val out = ArrayList<KitComponent>()
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            val type = d.str("type") ?: continue
            val relPath = d.str("path") ?: continue
            val isNight = d.optBoolean("isNight", false)
            val outerFull = when {
                entries.containsKey(relPath) -> relPath
                entries.containsKey(outerBase + relPath) -> outerBase + relPath
                else -> entries.keys.firstOrNull { it.substringAfterLast('/') == relPath.substringAfterLast('/') && !it.startsWith("__MACOSX/") } ?: continue
            }
            val nested = try { ZipUtils.unzip(entries.getValue(outerFull)) } catch (_: Exception) { continue }
            val configName = when (type) {
                "THEME" -> "theme.json"
                "TOP_BAR" -> "top_bar.json"
                "NAVIGATION_BAR" -> "navigation.json"
                "COVER_COLLECTION" -> "collection.json"
                else -> continue
            }
            val cfgPath = nested.keys.filter { it.substringAfterLast('/').equals(configName, true) && !it.startsWith("__MACOSX/") }
                .minByOrNull { it.count { c -> c == '/' } } ?: continue
            val cfgRoot = parseJson(nested.getValue(cfgPath)) as? org.json.JSONObject ?: continue
            val cfg = cfgRoot.obj("config") ?: cfgRoot
            out.add(KitComponent(type, isNight, nested, cfgPath, cfg))
        }
        return out
    }

    /**
     * 解析 Archive（阅读 ARC / Archive）完整主题包：appearance_kit.json + 内嵌的
     * theme_*.zip（theme.json）、navigation_bar_*.zip（navigation.json + 图标）、
     * cover_collection_*.zip（collection.json + 封面图）。可同时携带 readConfig.json。
     */
    fun decodeAppearanceKit(entries: Map<String, ByteArray>, fallbackName: String, ctx: DecodeContext): List<UnifiedTheme> {
        val kitKey = entries.keys.filter { it == "appearance_kit.json" || it.endsWith("/appearance_kit.json") }
            .minByOrNull { it.count { c -> c == '/' } } ?: return emptyList()
        val kitRoot = parseJson(entries[kitKey] ?: return emptyList()) as? org.json.JSONObject ?: return emptyList()
        val comps = loadKitComponents(entries, kitKey)
        val themeComps = comps.filter { it.type == "THEME" && it.config.length() > 0 }
        if (themeComps.isEmpty()) return emptyList()

        val dayC = themeComps.firstOrNull { !it.isNight }
        val nightC = themeComps.firstOrNull { it.isNight }
        val id = ctx.newId()
        val sink = ctx.sinkFor(id)
        val notes = ArrayList<String>()

        fun colorsOf(c: KitComponent?): ModeColors {
            if (c == null) return ModeColors()
            val cfg = c.config
            return ModeColors(
                primary = ColorUtils.parse(cfg.str("primaryColor"))?.let { ColorUtils.hex(it) },
                secondary = ColorUtils.parse(cfg.str("accentColor"))?.let { ColorUtils.hex(it) },
                background = ColorUtils.parse(cfg.str("backgroundColor"))?.let { ColorUtils.hex(it) },
                surface = ColorUtils.parse(cfg.str("cardColor"))?.let { ColorUtils.hex(it) },
                onBackground = ColorUtils.parse(cfg.str("uiFontColor"))?.let { ColorUtils.hex(it) },
                onSurfaceVariant = ColorUtils.parse(cfg.str("uiFontColor"))?.let { ui -> val bg = ColorUtils.parse(cfg.str("backgroundColor")) ?: ui; ColorUtils.hex(ColorUtils.mix(ui, bg, 0.35f)) },
                outline = ColorUtils.parse(cfg.str("panelBorderColor"))?.let { ColorUtils.hex(it) },
                bottomBar = ColorUtils.parse(cfg.str("bottomBackground") ?: cfg.str("tabBackgroundColor"))?.let { ColorUtils.hex(it) },
                inputBackground = ColorUtils.parse(cfg.str("searchFieldBackgroundColor"))?.let { ColorUtils.hex(it) },
            )
        }
        fun mixSecondary(cfg: org.json.JSONObject): String? {
            val ui = ColorUtils.parse(cfg.str("uiFontColor")) ?: return null
            val bg = ColorUtils.parse(cfg.str("backgroundColor")) ?: return ColorUtils.hex(ui)
            return ColorUtils.hex(ColorUtils.mix(ui, bg, 0.35f))
        }
        val (light, dark) = ColorUtils.complete(colorsOf(dayC), colorsOf(nightC))
        if (dayC == null && nightC != null) notes.add("Archive 主题包只有夜间 THEME 组件，日间配色已自动派生")
        if (nightC == null && dayC != null) notes.add("Archive 主题包只有日间 THEME 组件，夜间配色已自动派生")

        fun saveAsset(comp: KitComponent?, key: String, ref: String?, assetKey: String): String? {
            if (comp == null || ref.isNullOrBlank()) return null
            val bytes = comp.file(ref) ?: return null
            val ext = if (assetKey == "font") (ref.substringAfterLast('.', "ttf").let { if (it.length in 1..5) ".$it" else ".ttf" }) else ZipUtils.imageExt(bytes)
            return sink.save(assetKey, bytes, ext)
        }
        val bgLight = saveAsset(dayC, "bgLight", dayC?.config?.str("backgroundImgPath"), "bgLight")
        val bgDark = saveAsset(nightC, "bgDark", nightC?.config?.str("backgroundImgPath"), "bgDark")
        val panelLight = saveAsset(dayC, "panelLight", dayC?.config?.str("panelBackgroundImgPath"), "panelLight")
        val panelDark = saveAsset(nightC, "panelDark", nightC?.config?.str("panelBackgroundImgPath"), "panelDark")
        val bookLight = saveAsset(dayC, "bookInfoLight", dayC?.config?.str("bookInfoBackgroundImgPath"), "bookInfoLight")
        val bookDark = saveAsset(nightC, "bookInfoDark", nightC?.config?.str("bookInfoBackgroundImgPath"), "bookInfoDark")
        val font = saveAsset(dayC ?: nightC, "font", dayC?.config?.str("uiFontPath") ?: dayC?.config?.str("titleFontPath") ?: nightC?.config?.str("uiFontPath"), "font")

        // 底栏图标：MD3 槽位映射（与成熟转换器一致 bookshelf→home, discovery→bookshelf, readRecord→explore, rss→rss, my→my）
        val archiveToMd3Nav = mapOf(
            "bookshelf" to "home", "discovery" to "bookshelf", "readRecord" to "explore",
            "rss" to "rss", "my" to "my",
        )
        val dayNav = comps.firstOrNull { it.type == "NAVIGATION_BAR" && !it.isNight }
        val nightNav = comps.firstOrNull { it.type == "NAVIGATION_BAR" && it.isNight }
        val navOrder = listOfNotNull(dayNav, nightNav).takeIf { it.isNotEmpty() } ?: listOfNotNull(dayNav, nightNav)
        val nav = LinkedHashMap<String, String>()
        fun findNavBytes(comp: KitComponent?, key: String): Pair<ByteArray, String>? {
            val p = comp?.config?.obj("icons")?.str(key) ?: return null
            val b = comp.file(p) ?: return null
            return b to p
        }
        for ((arcName, md3Name) in archiveToMd3Nav) {
            for (state in listOf("normal", "selected")) {
                val found = navOrder.firstNotNullOfOrNull { findNavBytes(it, "${arcName}_$state") }
                val bytes = found?.first ?: continue
                val srcPath = found.second
                val ext = ZipUtils.imageExt(bytes)
                if (ext == ".img" && srcPath.endsWith(".svg", true)) continue
                if (ext == ".img") continue
                val key = if (state == "selected") "$md3Name.selected" else md3Name
                if (!nav.containsKey(key)) nav[key] = sink.save("nav_" + key.replace('.', '_'), bytes, ext)
            }
        }
        if (nav.isNotEmpty()) notes.add("已迁移 Archive 底栏图标 ${nav.size} 个（bookshelf/discovery/readRecord/rss/my → MD3 首页/书架/发现/RSS/我的）")

        val coverLight = ArrayList<String>()
        val coverDark = ArrayList<String>()
        comps.filter { it.type == "COVER_COLLECTION" }.forEach { comp ->
            val list = comp.images()
            for (bytes in list) {
                if (comp.isNight) coverDark.add(sink.save("coverDark_${coverDark.size}", bytes, ZipUtils.imageExt(bytes)))
                else coverLight.add(sink.save("coverLight_${coverLight.size}", bytes, ZipUtils.imageExt(bytes)))
            }
        }
        if (coverLight.isNotEmpty() || coverDark.isNotEmpty()) {
            notes.add("已迁移 Archive 封面合集（日间 ${coverLight.size} 张 / 夜间 ${coverDark.size} 张）")
        }
        if (comps.any { it.type == "TOP_BAR" }) notes.add("Archive 顶栏组件（TOP_BAR）在 MD3 没有独立对应组件，未单独迁移")

        // 阅读排版：外层直接携带 readConfig.json，或 kit 内嵌布局 zip 中的 readConfig.json
        var reader: ReaderStyle? = null
        val rcEntry = entries.keys.firstOrNull { it.substringAfterLast('/').equals("readConfig.json", true) && !it.startsWith("__MACOSX/") }
        if (rcEntry != null) {
            reader = decodeLayoutZip(entries, fallbackName, ctx).firstOrNull()?.reader
        }

        val primary = dayC?.config ?: nightC!!.config
        val name = kitRoot.str("name")?.ifBlank { null } ?: primary.str("themeName")?.ifBlank { null } ?: fallbackName
        val uiAlpha = (dayC?.config?.intOrNull("uiLayoutAlpha") ?: nightC?.config?.intOrNull("uiLayoutAlpha"))
        return listOf(
            UnifiedTheme(
                id = id, name = name, source = AppKind.ARC, sourceFormat = "Archive 主题包 (appearance_kit)",
                createdAt = ctx.now(), updatedAt = ctx.now(),
                light = light, dark = dark, reader = reader ?: readerFromApp(light, dark, bgLight = bgLight, bgDark = bgDark),
                assets = ThemeAssets(
                    bgLight = bgLight, bgDark = bgDark, panelLight = panelLight, panelDark = panelDark,
                    bookInfoLight = bookLight, bookInfoDark = bookDark, navIcons = nav,
                    coverLight = coverLight, coverDark = coverDark, font = font,
                ),
                notes = notes,
                bgBlur = (dayC?.config?.intOrNull("backgroundImgBlur") ?: nightC?.config?.intOrNull("backgroundImgBlur"))?.takeIf { it > 0 },
                containerOpacity = uiAlpha?.takeIf { it in 0..100 },
            )
        )
    }

    fun decodeLayoutZip(entries: Map<String, ByteArray>, fallbackName: String, ctx: DecodeContext): List<UnifiedTheme> {
        val key = entries.keys.filter { it.substringAfterLast('/').equals("readConfig.json", true) && !it.startsWith("__MACOSX/") }
            .minByOrNull { it.count { c -> c == '/' } } ?: return emptyList()
        val rc = parseJson(entries[key] ?: return emptyList()) as? org.json.JSONObject ?: return emptyList()
        val hasArchiveMarkers = rc.has("underlineMode") || rc.has("titleSizeDiff") || rc.str("bgStr").orEmpty().startsWith("/storage/")
        val isMd3 = ReaderLayout.isMd3LayoutConfig(rc) || !hasArchiveMarkers
        if (isMd3) return listOf(Md3Codec.decodeReadStyle(rc, entries, fallbackName, ctx))

        // Archive 排版：转成 MD3 等效字段后复用配色与样式解析，并保留原始 readConfig 供回导 ARC
        val md3Like = ReaderLayout.archiveConfigToMd3(rc, fromRed = false)
        val baseTheme = Md3Codec.decodeReadStyle(md3Like, entries, fallbackName, ctx)
        val reader = baseTheme.reader!!.copy(
            bgAlphaNight = rc.intOrNull("bgAlphaNight") ?: rc.intOrNull("bgAlpha") ?: 100,
            rawLayoutJson = rc.toString(), rawLayoutKind = AppKind.ARC,
        )
        return listOf(
            baseTheme.copy(
                name = rc.str("name")?.ifBlank { null } ?: fallbackName,
                source = AppKind.ARC,
                sourceFormat = "ARC 阅读排版包",
                reader = reader,
                notes = baseTheme.notes + notesForArchiveLayout(rc) + listOf("这是 ARC 阅读排版包（readConfig.json），已迁移背景、文字、排版与页眉页脚设置；再导出 ARC 会保留原排版字段"),
            )
        )
    }

    private fun notesForArchiveLayout(rc: org.json.JSONObject): List<String> =
        if (rc.arr("highlightRules")?.length() ?: 0 > 0) listOf("原排版包含高亮规则，内置阅读样式导出不会写入高亮规则；可在主题详情用「转换」导出 Archive 阅读模板包以保留高亮") else emptyList()

    /** ARC 导出的配色 JSON（可能带本机图片路径，图片无法迁移）。 */
    fun decodeJson(root: JSONObject, fallbackName: String, ctx: DecodeContext): UnifiedTheme {
        val notes = ArrayList<String>()
        if (!root.str("backgroundImgPath").isNullOrBlank()) notes.add("ARC 配色 JSON 只带图片路径不带图片本体，背景图无法迁移；需要背景图请用主题包 .zip")
        val theme = decodeConfig(root, fallbackName, emptyMap(), "", ctx, sourceFormat = "阅读 ARC 配色 JSON")
        return theme.copy(notes = theme.notes + notes)
    }
}
