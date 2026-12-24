package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
import com.yuemei.themebridge.model.ReaderStyle
import com.yuemei.themebridge.model.ThemeAssets
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reeden 应用主题（.red）解析。
 *
 * - 容器：4 字节头 `RED` + 版本字节 `0x04`（不是 ASCII '4'！）+ ZIP；
 *   私有加密包为 `RED` + `0x10`（由 [RedPrivateCodec] 处理）。
 * - ZIP：`theme.json` {name, light, dark}；颜色为 #AARRGGBB；
 *   背景图固定 `light/theme_bg.img`、`dark/theme_bg.img`；卡片背景图 `light/card_bg.img`、`dark/card_bg.img`；
 *   JSON 里 `backgroundImage` / `cardBackgroundImage` 是图片字节 MD5 引用。
 * - 资源目录：`cover_gallery/<id>/`、`navbar_pack/<id>/`、`reader_schema/<id>/schema.json` + `bg.img`。
 * - 排版单位（极易错）：`lineSpacing` 是字号之上的逻辑像素间距（-1 默认），`paragraphSpacing` 是段末基线总间距，
 *   `letterSpacing` 是逻辑像素（除以字号得 em），`textFontWeight` / `titleFontBold` 是 1..9（4=400、7=700）。
 */
object ReedenCodec {

    const val MAGIC = "RED"

    /** 标准 Reeden .red 文件头：R E D 0x04。 */
    val RED4_HEADER: ByteArray = byteArrayOf('R'.code.toByte(), 'E'.code.toByte(), 'D'.code.toByte(), 0x04)

    /** Reeden 底栏键名（Reeden 的 6 个槽位顺序）。 */
    val TAB_ORDER = listOf("home", "bookshelf", "feature", "statistics", "notes", "settings")

    /**
     * Reeden 底栏 → MD3 导航位（与成熟转换器的映射链一致：
     * Reeden → Archive（bookshelf / search_single / discovery / readRecord / rss / my）→ MD3（home / bookshelf / explore / rss / my））：
     * home→home(书架首页)、feature→bookshelf(发现)、statistics→explore(阅读记录)、notes→rss、settings→my；
     * Reeden bookshelf 在 Archive 中是 search_single，MD3 没有独立对应位。
     */
    private val TAB_MAP = mapOf(
        "bookshelf" to "bookshelf",
        "home" to "explore",
        "feature" to "rss",
        "statistics" to "explore",
        "settings" to "my",
    )

    fun isRedHeader(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'E'.code.toByte() && bytes[2] == 'D'.code.toByte()

    /** 标准 RED\x04 + ZIP 魔数判断。 */
    fun isStandardRedZip(bytes: ByteArray): Boolean =
        bytes.size > 8 && isRedHeader(bytes) && bytes[3] == 0x04.toByte() && bytes[4] == 'P'.code.toByte() && bytes[5] == 'K'.code.toByte()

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
        val card = rawCard?.let {
            if (ColorUtils.alphaOf(it) < 24) ColorUtils.mix(bg ?: backdrop, fg ?: ColorUtils.readableOn(bg ?: backdrop), 0.06f) else it
        }
        val bar = color(c, "tabBackgroundColor") ?: color(c, "mutedColor") ?: color(c, "cardColor")
        val shelf = opaqueBg(color(c, "shelfColor"))
        val input = opaqueBg(color(c, "inputBackgroundColor") ?: color(c, "searchFieldBackgroundColor"))

        return ModeColors(
            primary = hex(primary),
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

    private fun safeguard(m: ModeColors): Pair<ModeColors, Boolean> {
        val bg = ColorUtils.parse(m.background) ?: return m to false
        var changed = false
        var onBg = ColorUtils.parse(m.onBackground) ?: ColorUtils.readableOn(bg)
        if (ColorUtils.contrast(onBg, bg) < 4.5) { onBg = ColorUtils.readableOn(bg); changed = true }
        var onVar = ColorUtils.parse(m.onSurfaceVariant) ?: ColorUtils.mix(onBg, bg, 0.32f)
        if (ColorUtils.contrast(onVar, bg) < 3.0) { onVar = ColorUtils.mix(onBg, bg, 0.25f); changed = true }
        var primary = ColorUtils.parse(m.primary) ?: ColorUtils.rgb(103, 80, 164)
        val p2 = ColorUtils.ensureContrast(onBg, primary, 3.0)
        if (p2 != primary) { primary = p2; changed = true }
        var secondary = ColorUtils.parse(m.secondary) ?: ColorUtils.mix(primary, bg, 0.3f)
        val s2 = ColorUtils.ensureContrast(onBg, secondary, 2.2)
        if (s2 != secondary) { secondary = s2; changed = true }
        return m.copy(
            primary = ColorUtils.hex(primary), secondary = ColorUtils.hex(secondary),
            onBackground = ColorUtils.hex(onBg), onSurfaceVariant = ColorUtils.hex(onVar),
        ) to changed
    }

    private fun resolve(entries: Map<String, ByteArray>, path: String?, baseDir: String = ""): ByteArray? {
        val p = path?.trim().orEmpty().replace('\\', '/').removePrefix("./").removePrefix("/")
        if (p.isEmpty() || p.startsWith("http", true) || p.startsWith("content://")) return null
        entries[p]?.let { return it }
        if (baseDir.isNotEmpty()) entries[baseDir + p]?.let { return it }
        val base = p.substringAfterLast('/')
        return entries.entries.firstOrNull { it.key.startsWith(baseDir) && it.key.endsWith("/$p") }?.value
            ?: entries.entries.firstOrNull { it.key.endsWith("/$p") || it.key.substringAfterLast('/') == base }?.value
    }

    /**
     * 定位 section/<id>/<configName> 所在目录（对齐成熟转换器的 reedenBase 规则）：
     * - 优先精确 ID（大小写不敏感）；若匹配到唯一目录则采用；
     * - ID 为空时，仅当该 section 下恰好只有一个配置目录时才共享它；悬空的 ID 绝不借用其它无关目录。
     */
    internal fun sectionBase(entries: Map<String, ByteArray>, section: String, id: String?, configName: String, baseDir: String = ""): String? {
        val prefixRoot = baseDir
        fun tryDirect(dirId: String): String? {
            val candidates = listOf(
                "$prefixRoot$section/$dirId/$configName",
                "$section/$dirId/$configName",
            )
            for (c in candidates) if (entries.containsKey(c)) return c.substringBeforeLast('/')
            return null
        }
        if (!id.isNullOrBlank()) {
            tryDirect(id)?.let { return it }
        }
        val matches = LinkedHashSet<String>()
        for (path in entries.keys) {
            val rel = if (prefixRoot.isNotEmpty() && path.startsWith(prefixRoot)) path.removePrefix(prefixRoot) else path
            val parts = rel.split('/')
            if (parts.size == 3 && parts[0].equals(section, ignoreCase = true) &&
                parts[2].equals(configName, ignoreCase = true) &&
                (id.isNullOrBlank() || parts[1].equals(id, ignoreCase = true))
            ) {
                val pfx = if (path.startsWith(prefixRoot)) prefixRoot else ""
                matches.add("$pfx$section/${parts[1]}")
            }
        }
        return if (matches.size == 1) matches.first() else null
    }

    private fun parseNestedObj(v: Any?): JSONObject {
        return when (v) {
            is JSONObject -> v
            is String -> runCatching { JSONObject(v) }.getOrNull() ?: JSONObject()
            else -> JSONObject()
        }
    }

    private fun readerMode(
        schema: JSONObject,
        base: String,
        entries: Map<String, ByteArray>,
        baseDir: String,
        sink: AssetSink,
        assetKey: String,
        fallbackAccent: String?,
        isNight: Boolean,
        notes: MutableList<String>,
    ): ReaderMode {
        val fallbackPaper = ColorUtils.parse(schema.str("backgroundColor")) ?: (if (isNight) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        val bgRaw = ColorUtils.parse(schema.str("backgroundColor"))
        val bg = bgRaw?.let { if (ColorUtils.alphaOf(it) < 255) ColorUtils.compositeOver(it, fallbackPaper or (0xFF shl 24)) else it }
        val hasImageRef = !schema.isNull("backgroundImageUrl") && !schema.str("backgroundImageUrl").isNullOrBlank()
        val rawImg = resolve(entries, "$base/bg.img", baseDir)
            ?: resolve(entries, "$base/bg.png", baseDir)
            ?: resolve(entries, "$base/bg.jpg", baseDir)
        val imgBytes = rawImg?.takeIf { it.isNotEmpty() }
        val bgImage = if (imgBytes != null) sink.save(assetKey, imgBytes, ZipUtils.imageExt(imgBytes)) else null
        if (hasImageRef && bgImage == null) {
            notes.add("Reeden 阅读配色声明了背景图，但包内没有对应的 ${base.removePrefix(baseDir)}/bg.img（或文件为空/损坏），已回退为纯色背景")
        }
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

    private fun highlightPalette(themeMode: JSONObject?, schema: JSONObject, isNight: Boolean): Map<String, Int> {
        val primary = color(themeMode, "primaryColor") ?: color(themeMode, "accentColor") ?: color(schema, "primaryColor")
            ?: (if (isNight) 0xFFF5F5F5.toInt() else 0xFF315F4C.toInt())
        val text = color(schema, "textColor") ?: color(themeMode, "foregroundColor") ?: (if (isNight) 0xFFADADAD.toInt() else 0xFF303030.toInt())
        val bg = color(schema, "backgroundColor") ?: color(themeMode, "backgroundColor") ?: (if (isNight) 0xFF000000.toInt() else 0xFFF2F3F5.toInt())
        val secondary = color(themeMode, "mutedForegroundColor") ?: color(schema, "textColor") ?: (if (isNight) 0xFF8C8C8E.toInt() else 0xFF5E6863.toInt())
        val rawMuted = color(schema, "mutedColor") ?: color(themeMode, "mutedColor")
        val muted = rawMuted?.takeIf { abs(ReaderLayout.brightnessOf(it) - ReaderLayout.brightnessOf(bg)) >= 25 } ?: secondary
        val accent = color(themeMode, "accentColor") ?: color(schema, "primaryColor") ?: primary
        return mapOf(
            "primaryColor" to (primary or (0xFF shl 24)),
            "textColor" to (text or (0xFF shl 24)),
            "backgroundColor" to (bg or (0xFF shl 24)),
            "roleColor" to (primary or (0xFF shl 24)),
            "secondaryColor" to (secondary or (0xFF shl 24)),
            "mutedColor" to (muted or (0xFF shl 24)),
            "accentColor" to (accent or (0xFF shl 24)),
        )
    }

    private fun hasStatusValue(v: String?): Boolean = !v.isNullOrBlank() && v != "none" && v.toIntOrNull() != 0

    private fun hasReedenStatus(layout: JSONObject, prefix: String): Boolean =
        ReaderLayout.slotSides.any { side ->
            val type = layout.optString("statusItemType$prefix$side", "")
            if (type == "custom") layout.optString("customTemplate$prefix$side", "").trim().isNotEmpty()
            else hasStatusValue(type)
        }

    private fun reedenBarVisible(layout: JSONObject, prefix: String, top: Double, bottom: Double): Boolean {
        if (hasReedenStatus(layout, prefix)) return true
        val explicitlyEmpty = listOf("Left", "Center", "Right").all {
            layout.optString("statusItemType$prefix$it", "") == "none"
        }
        return !explicitlyEmpty && (top != 0.0 || bottom != 0.0)
    }

    private fun extractFirstNumber(text: String?): Double? {
        if (text.isNullOrBlank()) return null
        return text.trim().toDoubleOrNull()
    }

    private fun decodeOne(
        root: JSONObject,
        entries: Map<String, ByteArray>,
        inlineLight: ByteArray?,
        inlineDark: ByteArray?,
        fallbackName: String,
        ctx: DecodeContext,
        sourceFormat: String,
        baseDir: String = "",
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
        if (changedL || changedD) notes.add("为保证文字可读性，微调了主色/正文色的明度（原配色对比度不足）")

        val author = lightJson?.str("author")?.ifBlank { null } ?: darkJson?.str("author").orEmpty()
        val description = lightJson?.str("description")?.ifBlank { null } ?: darkJson?.str("description").orEmpty()

        fun wantImage(json: JSONObject?, key: String): Boolean {
            if (json == null) return false
            if (json.has(key)) return json.str(key) != null
            return true
        }
        val bgLightBytes = inlineLight ?: if (wantImage(lightJson, "backgroundImage")) resolve(entries, "light/theme_bg.img", baseDir) else null
        val bgDarkBytes = inlineDark ?: if (wantImage(darkJson, "backgroundImage")) resolve(entries, "dark/theme_bg.img", baseDir) else null
        val bgLight = bgLightBytes?.let { sink.save("bgLight", it, ZipUtils.imageExt(it)) }
        val bgDark = bgDarkBytes?.let { sink.save("bgDark", it, ZipUtils.imageExt(it)) }

        fun wantCard(json: JSONObject?): Boolean = json != null && (!json.isNull("cardBackgroundImage") && !json.str("cardBackgroundImage").isNullOrBlank())
        val panelLightBytes = if (wantCard(lightJson)) resolve(entries, "light/card_bg.img", baseDir) ?: resolve(entries, lightJson?.str("cardBackgroundImage"), baseDir) else null
        val panelDarkBytes = if (wantCard(darkJson)) resolve(entries, "dark/card_bg.img", baseDir) ?: resolve(entries, darkJson?.str("cardBackgroundImage"), baseDir) else null
        val panelLight = panelLightBytes?.let { sink.save("panelLight", it, ZipUtils.imageExt(it)) }
        val panelDark = panelDarkBytes?.let { sink.save("panelDark", it, ZipUtils.imageExt(it)) }
        if (wantCard(lightJson) && panelLight == null) notes.add("Reeden 主题声明了卡片背景图，但包内没有 light/card_bg.img")

        // 封面图集：自然数字序（cover_2 在 cover_10 前），支持非纯数字文件名前缀
        val coverLight = ArrayList<String>()
        val coverDark = ArrayList<String>()
        fun collectGallery(galleryId: String?, target: MutableList<String>, prefix: String) {
            val dir = sectionBase(entries, "cover_gallery", galleryId, "meta.json", baseDir) ?: return
            val prefixDir = "$dir/"
            val files = entries.filter { (k, v) ->
                (k.startsWith(prefixDir) || (baseDir.isEmpty() && k.startsWith("${dir.removePrefix(baseDir)}/"))) &&
                    !k.substringAfterLast('/').equals("meta.json", true) &&
                    !k.substringAfterLast('/').endsWith(".json", true) &&
                    (ZipUtils.isImage(v) || k.matches(Regex(""".*\.(png|jpe?g|webp|gif|bmp)$""", RegexOption.IGNORE_CASE)))
            }.keys.sortedWith(Comparator { a, b -> ReaderLayout.naturalCompare(a.substringAfterLast('/'), b.substringAfterLast('/')) })
            for (key in files) {
                val v = entries[key] ?: continue
                target.add(sink.save("${prefix}_${target.size}", v, ZipUtils.imageExt(v)))
            }
        }
        val lightGallery = lightJson?.str("coverGalleryId")
        val darkGallery = darkJson?.str("coverGalleryId")
        collectGallery(lightGallery, coverLight, "coverLight")
        if (!darkGallery.isNullOrBlank() && darkGallery != lightGallery) collectGallery(darkGallery, coverDark, "coverDark")
        else if (coverLight.isNotEmpty()) coverDark.addAll(coverLight)
        if (coverLight.isNotEmpty() || coverDark.isNotEmpty()) {
            notes.add("已迁移 Reeden 封面图集（日间 ${coverLight.size} 张 / 夜间 ${coverDark.size} 张）")
        }

        // 底栏图标包：支持状态别名（selected/active/checked/on…）、目录形式（normal/home.png）、编号形式（tab0_normal）与位置回退
        val nav = LinkedHashMap<String, String>()
        val unmappedTabs = LinkedHashSet<String>()
        var svgSkipped = 0
        val reedenNavOrder = listOf("bookshelf", "home", "feature", "statistics", "notes", "settings")

        fun findNavIcon(packDir: String, reedenName: String, state: String, slotIndex: Int, meta: JSONObject): Pair<String, ByteArray>? {
            val packFull = if (packDir.startsWith(baseDir) || baseDir.isEmpty()) packDir else "$baseDir$packDir"
            val exact = resolve(entries, "$packFull/${reedenName}_$state.png", baseDir)
            if (exact != null) return packFull to exact

            val prefixLower = (packFull.trimEnd('/') + "/").lowercase()
            val candidates = entries.filterKeys { it.lowercase().startsWith(prefixLower) && it.substringAfterLast('/').lowercase() != "meta.json" }
            if (candidates.isEmpty()) return null

            val aliases = if (state == "selected") listOf("selected", "active", "checked", "focus", "focused", "pressed", "on")
                else listOf("normal", "unselected", "default", "inactive", "off")
            val extPat = "(?:png|webp|jpe?g|gif|img)"
            for (alias in aliases) {
                val nameAfter = Regex("""^$reedenName[_-]?$alias\.$extPat$""", RegexOption.IGNORE_CASE)
                val nameBefore = Regex("""^$alias[_-]$reedenName\.$extPat$""", RegexOption.IGNORE_CASE)
                val dirForm = Regex("""^$alias/$reedenName\.$extPat$""", RegexOption.IGNORE_CASE)
                for ((path, bytes) in candidates) {
                    val rel = path.substring(packFull.trimEnd('/').length + 1)
                    val bn = rel.substringAfterLast('/')
                    if (nameAfter.matches(bn) || nameBefore.matches(bn) || dirForm.matches(rel)) {
                        return path to bytes
                    }
                }
            }

            // 位置回退：meta.matchMode != byType 或目录内没有任何命名槽位时允许
            val hasNamedSlot = candidates.keys.any { p ->
                val lower = p.substring(packFull.length + 1).lowercase()
                reedenNavOrder.any { nav -> Regex("""(?:^|[^a-z])$nav(?:[^a-z]|$)""").containsMatchIn(lower) }
            }
            val matchMode = meta.optString("matchMode", "")
            val allowPositional = (matchMode.isNotEmpty() && !matchMode.equals("byType", true)) || !hasNamedSlot
            if (allowPositional) {
                val zeroCheck = Regex("""^(?:tab|icon|slot|item|pos|nav)?[_-]?0[_-]?(?:normal|selected|unselected|active|default|checked|focus|focused|pressed|on|inactive|off)\.$extPat$""", RegexOption.IGNORE_CASE)
                val hasZero = candidates.keys.any { zeroCheck.matches(it.substringAfterLast('/')) }
                val idx = if (hasZero) slotIndex else slotIndex + 1
                for (alias in aliases) {
                    val posAfter = Regex("""^(?:tab|icon|slot|item|pos|nav)?[_-]?$idx[_-]?$alias\.$extPat$""", RegexOption.IGNORE_CASE)
                    val posBefore = Regex("""^$alias[_-](?:tab|icon|slot|item|pos|nav)?[_-]?$idx\.$extPat$""", RegexOption.IGNORE_CASE)
                    for ((path, bytes) in candidates) {
                        val bn = path.substringAfterLast('/')
                        if (posAfter.matches(bn) || posBefore.matches(bn)) return path to bytes
                    }
                }
            }
            return null
        }

        fun collectNav(packId: String?, isNight: Boolean) {
            val dir = sectionBase(entries, "navbar_pack", packId, "meta.json", baseDir)
                ?: sectionBase(entries, "navbar_pack", packId, "${TAB_ORDER.first()}_normal.png", baseDir)
                ?: run {
                    // meta.json 不存在时尝试直接目录
                    val candidateDirs = entries.keys.map { it.substringBeforeLast('/', "") }.filter { d ->
                        val rel = if (baseDir.isNotEmpty() && d.startsWith(baseDir)) d.removePrefix(baseDir) else d
                        rel.matches(Regex("""navbar_pack/[^/]+""")) && (packId.isNullOrBlank() || d.substringAfterLast('/').equals(packId, true))
                    }.distinct()
                    if (candidateDirs.size == 1) candidateDirs.first().let { if (it.startsWith(baseDir) || baseDir.isEmpty()) it else it } else null
                } ?: return
            val metaPath = listOf("$dir/meta.json", "${dir.removePrefix(baseDir)}/meta.json")
            val metaBytes = metaPath.firstNotNullOfOrNull { p -> entries[p] }
            val meta = metaBytes?.let { parseJson(it) as? JSONObject } ?: JSONObject()
            val svgInPack = entries.keys.count { p ->
                p.startsWith(dir.trimEnd('/') + "/") && p.endsWith(".svg", true)
            }
            if (svgInPack > 0) svgSkipped += svgInPack
            for ((idx, reedenName) in reedenNavOrder.withIndex()) {
                val mapped = TAB_MAP[reedenName]
                if (mapped == null) {
                    if (findNavIcon(dir, reedenName, "normal", idx, meta) != null) unmappedTabs.add("$reedenName(对应 Archive 搜索栏，MD3 无独立位)")
                    continue
                }
                for (state in listOf("normal", "selected")) {
                    val found = findNavIcon(dir, reedenName, state, idx, meta) ?: continue
                    val (_, bytes) = found
                    val key = if (state == "selected") "$mapped.selected" else mapped
                    if (key in nav) continue
                    if (bytes.size >= 5 && String(bytes, 0, minOf(128, bytes.size), Charsets.UTF_8).contains("<svg", ignoreCase = true)) {
                        svgSkipped++
                        continue
                    }
                    if (!ZipUtils.isImage(bytes)) continue
                    nav[key] = sink.save("nav_" + key.replace('.', '_'), bytes, ZipUtils.imageExt(bytes))
                }
            }
        }
        collectNav(lightJson?.str("navbarPackId"), false)
        if (darkJson?.str("navbarPackId") != lightJson?.str("navbarPackId")) collectNav(darkJson?.str("navbarPackId"), true)
        if (nav.isNotEmpty()) {
            notes.add("已迁移 ${nav.size} 个底栏图标（Reeden home/feature/statistics/notes/settings → MD3 首页/书架/发现/RSS/我的）")
        } else if (!lightJson?.str("navbarPackId").isNullOrBlank() || !darkJson?.str("navbarPackId").isNullOrBlank()) {
            notes.add("Reeden 底栏图标包未能匹配到位图文件（可能全是 SVG 或目录结构非常规）")
        }
        if (svgSkipped > 0) notes.add("有 $svgSkipped 个底栏图标是 SVG，内置解析器仅支持位图，已跳过（可用高精度引擎在 WebView 中光栅化 SVG）")
        if (unmappedTabs.isNotEmpty()) notes.add("部分 Reeden 底栏未映射到 MD3：${unmappedTabs.joinToString("、")}")

        // 阅读配色：reader_schema/<id>/schema.json（支持目录回退与日间缺失时借用夜间排版）
        val lightSchemaId = lightJson?.str("readerColorSchemaId")
        val darkSchemaId = darkJson?.str("readerColorSchemaId") ?: lightSchemaId
        val lightBase = sectionBase(entries, "reader_schema", lightSchemaId, "schema.json", baseDir)
        val darkBase = if (darkSchemaId == lightSchemaId) lightBase else sectionBase(entries, "reader_schema", darkSchemaId, "schema.json", baseDir)
        val lightSchema = lightBase?.let { b -> parseJson(resolve(entries, "$b/schema.json", baseDir) ?: ByteArray(0)) as? JSONObject }
        val darkSchema = when {
            darkJson == null -> null
            darkBase == null -> null
            darkBase == lightBase -> lightSchema
            else -> parseJson(resolve(entries, "$darkBase/schema.json", baseDir) ?: ByteArray(0)) as? JSONObject
        }

        val reader: ReaderStyle
        if (lightSchema != null || darkSchema != null) {
            val primarySchema = lightSchema ?: darkSchema!!
            val ls = if (lightSchema != null) lightBase!! else lightBase
            val ds = if (darkSchema != null) darkBase else darkBase
            val lightMode = if (lightSchema != null && ls != null) readerMode(lightSchema, ls, entries, baseDir, sink, "readerBgLight", light.primary, false, notes)
                else ReaderMode(bgColor = light.background, textColor = light.onBackground, accentColor = light.primary)
            val darkMode = if (darkSchema != null && ds != null) readerMode(darkSchema, ds, entries, baseDir, sink, "readerBgDark", dark.primary, true, notes)
                else ReaderMode(bgColor = dark.background, textColor = dark.onBackground, accentColor = dark.primary)

            var layout = parseNestedObj(primarySchema.opt("layoutConfig"))
            if (layout.length() == 0) {
                val sibling = (if (primarySchema === lightSchema) darkSchema else lightSchema)?.let { parseNestedObj(it.opt("layoutConfig")) }
                if (sibling != null && sibling.length() > 0) layout = sibling
            }
            val layoutMissing = layout.length() == 0
            val fontSizeD = layout.optDouble("fontSize", 17.0).takeIf { it.isFinite() && it > 0 } ?: 17.0
            val fontSize = fontSizeD.roundToInt().coerceIn(8, 48)
            val targetTextSize = max(8, fontSize)
            val ratio = ReaderLayout.lineHeightRatio

            val lineSpacingExtra: Int = if (layoutMissing) 12 else ReaderLayout.reedenLineSpacingToExtra(layout.floatOrNull("lineSpacing"), fontSizeD, targetTextSize.toDouble())
            val paraSpacingExtra: Int = if (layoutMissing) 5 else ReaderLayout.reedenParagraphSpacingToExtra(layout.floatOrNull("lineSpacing"), layout.floatOrNull("paragraphSpacing"), targetTextSize.toDouble())
            val letterSpacingEm = if (layoutMissing) 0f else (ReaderLayout.reedenLetterSpacingEm(layout.floatOrNull("letterSpacing"), fontSizeD) ?: 0f)
            val padLeft = (layout.floatOrNull("paddingLeft") ?: 24f).roundToInt().coerceAtLeast(0)
            val padRight = (layout.floatOrNull("paddingRight") ?: 24f).roundToInt().coerceAtLeast(0)
            val padTop = (layout.floatOrNull("contentPaddingTop") ?: layout.floatOrNull("paddingTop") ?: 16f).roundToInt().coerceAtLeast(0)
            val padBottom = (layout.floatOrNull("contentPaddingBottom") ?: layout.floatOrNull("paddingBottom") ?: 16f).roundToInt().coerceAtLeast(0)
            val paraIndent = ReaderLayout.legadoIndentFromReed(layout.str("paragraphIndent")) ?: if (layout.str("paragraphIndent")?.startsWith("　") == true) layout.str("paragraphIndent") else null

            // 标题样式：layoutConfig 基础值 + schema.boundTitleStyle CSS 覆盖
            val bts = primarySchema.obj("boundTitleStyle")
            val titleCss = ReaderLayout.parseCss(bts?.str("titleCss"))
            val boxCss = ReaderLayout.parseCss(bts?.str("containerCss"))
            val cssSize = ReaderLayout.parseCssLengthPx(titleCss["font-size"] ?: boxCss["font-size"], fontSizeD)
            val diffFallback = layout.floatOrNull("txtTitleFontSizeDiff") ?: layout.floatOrNull("titleFontSizeDiff") ?: 0f
            val titleAbsSize = (cssSize?.takeIf { it > 0 } ?: (fontSizeD + diffFallback)).coerceAtLeast(1.0)
            val titleDiff = titleAbsSize.roundToInt() - targetTextSize
            val hidden = titleCss["display"] == "none" || boxCss["display"] == "none"
            val alignCss = listOf(titleCss["text-align"], boxCss["text-align"]).firstOrNull { it == "center" || it == "right" || it == "left" }
            val alignStr = (alignCss ?: layout.str("titleAlign")?.lowercase()).orEmpty()
            val titleMode = when {
                hidden -> 2
                alignStr == "center" -> 1
                alignStr == "left" || alignStr == "defaults" || alignStr == "start" || alignStr.isEmpty() -> 0
                else -> 0
            }
            if (alignStr == "right") notes.add("MD3 不支持章节标题右对齐，已按左对齐处理")

            val rawCssWeight = titleCss["font-weight"] ?: boxCss["font-weight"]
            val cssWeight: Int? = when (rawCssWeight?.lowercase()) {
                "normal" -> 400
                "bold" -> 700
                else -> rawCssWeight?.toFloatOrNull()?.takeIf { it in 100f..900f }?.toInt()
            }
            val inheritedTitleWeight = if (layout.boolOrNull("titleBoldEnabled") == true) ((layout.floatOrNull("titleFontBold") ?: 7f) * 100).roundToInt() else null
            val titleWeight = (cssWeight ?: inheritedTitleWeight)?.coerceIn(100, 900)

            val rawWeight = layout.floatOrNull("textFontWeight")
            val textWeight = if (rawWeight != null && rawWeight > 0f) {
                ReaderLayout.normalizeReedenWeight(rawWeight, 400)
            } else null
            val boldFlag: Boolean? = textWeight?.let { it >= 600 } ?: layout.boolOrNull("fontBold")

            val titleTop = ReaderLayout.parseCssLengthPx(boxCss["margin-top"] ?: titleCss["margin-top"], titleAbsSize)?.roundToInt()?.coerceAtLeast(0)
                ?: layout.floatOrNull("titleMarginTop")?.roundToInt()?.coerceAtLeast(0) ?: 0
            val titleBottom = ReaderLayout.parseCssLengthPx(boxCss["margin-bottom"] ?: titleCss["margin-bottom"], titleAbsSize)?.roundToInt()?.coerceAtLeast(0)
                ?: layout.floatOrNull("titlePaddingBottom")?.roundToInt()?.coerceAtLeast(0) ?: 20

            // 标题颜色：boundTitleStyle CSS color（支持 {primaryColor|alpha:..} / color-mix 等 token）
            val lightPalette = highlightPalette(lightJson, lightSchema ?: JSONObject(), false)
            val darkPalette = highlightPalette(darkJson ?: lightJson, darkSchema ?: lightSchema ?: JSONObject(), true)
            val rawTitleColor = titleCss["color"] ?: boxCss["color"]
            val titleColorL = ReaderLayout.resolveCssColor(rawTitleColor, lightPalette)?.let { ColorUtils.hex(it) }
            val titleColorD = (ReaderLayout.resolveCssColor(rawTitleColor, darkPalette) ?: ReaderLayout.resolveCssColor(rawTitleColor, lightPalette))?.let { ColorUtils.hex(it) }

            // 页眉页脚颜色（tipHeaderColor / tipFooterColor）
            fun tipColors(modeSchema: JSONObject, themeMode: JSONObject?, isNight: Boolean): Triple<String?, String?, String?> {
                val bgC = ColorUtils.parse(modeSchema.str("backgroundColor")) ?: (if (isNight) 0 else 0xFFFFFFFF.toInt())
                var ink = ColorUtils.parse(modeSchema.str("primaryColor")) ?: ColorUtils.parse(modeSchema.str("textColor"))
                if (ink != null && modeSchema.has("backgroundColor") && modeSchema.has("textColor")) {
                    val tc = ColorUtils.parse(modeSchema.str("textColor")) ?: ink
                    if (abs(ReaderLayout.brightnessOf(ink) - ReaderLayout.brightnessOf(bgC)) < 65) ink = tc
                }
                var header = ink?.let { ColorUtils.hex(it) }
                var footer = ink?.let { ColorUtils.hex(it) }
                ColorUtils.parse(modeSchema.str("headerStatusBarFontColor"))?.let { header = ColorUtils.hex(it) }
                ColorUtils.parse(modeSchema.str("footerStatusBarFontColor"))?.let { footer = ColorUtils.hex(it) }
                return Triple(header, footer, null)
            }
            val (tipHL, tipFL, _) = tipColors(lightSchema ?: JSONObject(), lightJson, false)
            val (tipHD, tipFD, _) = tipColors(darkSchema ?: lightSchema ?: JSONObject(), darkJson ?: lightJson, true)

            // 下划线
            val underlineMode = when (layout.str("lineUnderlineStyle")) {
                "solid" -> 1
                "dashed", "dotted" -> 2
                else -> 0
            }
            fun underlineHex(mSchema: JSONObject): String? {
                val lineStyle = layout.str("lineUnderlineStyle")
                val base = layout.str("lineUnderlineColor") ?: mSchema.str("textColor") ?: return null
                if (lineStyle == null || lineStyle == "none") return null
                val opacity = layout.floatOrNull("lineUnderlineOpacity")?.roundToInt() ?: 100
                val c = ColorUtils.parse(base) ?: return null
                return ColorUtils.hex(ReaderLayout.argbWithAlphaPercent(c, opacity))
            }

            val headerTop = layout.floatOrNull("headerPaddingTop") ?: 0f
            val headerBottom = layout.floatOrNull("headerPaddingBottom") ?: 0f
            val footerTop = layout.floatOrNull("footerPaddingTop") ?: 0f
            val footerBottom = layout.floatOrNull("footerPaddingBottom") ?: 0f
            val headerVisible = !layoutMissing && reedenBarVisible(layout, "Header", headerTop.toDouble(), headerBottom.toDouble())
            val footerVisible = !layoutMissing && reedenBarVisible(layout, "Footer", footerTop.toDouble(), footerBottom.toDouble())
            val headerFontSize = (layout.floatOrNull("headerStatusBarFontSize") ?: layout.floatOrNull("statusBarFontSize") ?: 12f).roundToInt().coerceIn(8, 40)
            val footerFontSize = (layout.floatOrNull("footerStatusBarFontSize") ?: layout.floatOrNull("statusBarFontSize") ?: 12f).roundToInt().coerceIn(8, 40)

            // 存入 layoutConfig 副本供页眉页脚栏位等字段原样映射到 MD3
            val slotLayout = JSONObject(layout.toString())

            reader = ReaderStyle(
                light = lightMode, dark = darkMode,
                fontSize = targetTextSize, lineSpacing = lineSpacingExtra, paragraphSpacing = paraSpacingExtra,
                paddingLeft = padLeft, paddingRight = padRight, paddingTop = padTop, paddingBottom = padBottom,
                letterSpacing = letterSpacingEm, paragraphIndent = paraIndent,
                titleMode = titleMode, titleSize = titleDiff, titleSizeRelative = true,
                titleBold = titleWeight?.let { it >= 600 } ?: layout.boolOrNull("titleBoldEnabled"),
                pageAnim = ReaderLayout.reedTurnToLegado(layout.str("turnPageType"), md3 = true) ?: if (layoutMissing) null else 0,
                bold = boldFlag,
                textWeight = textWeight ?: if (!layoutMissing) 400 else null,
                titleWeight = titleWeight,
                titleTopSpacing = titleTop, titleBottomSpacing = titleBottom,
                bgAlphaNight = darkMode.bgAlpha,
                headerMode = if (layoutMissing) null else (if (headerVisible) 1 else 2),
                footerMode = if (layoutMissing) null else (if (footerVisible) 0 else 1),
                headerFontSize = headerFontSize, footerFontSize = footerFontSize,
                tipHeaderColor = tipHL, tipFooterColor = tipFL, tipHeaderColorNight = tipHD, tipFooterColorNight = tipFD,
                titleColor = titleColorL, titleColorNight = titleColorD,
                underlineColor = underlineHex(lightSchema ?: primarySchema),
                underlineColorNight = underlineHex(darkSchema ?: lightSchema ?: primarySchema),
                underlineMode = if (layoutMissing) null else underlineMode,
                underlineStrokeWidth = layout.floatOrNull("lineUnderlineHeight")?.coerceIn(0.1f, 10f),
                underlineDashLength = layout.floatOrNull("lineUnderlineDashLength")?.coerceIn(1f, 50f),
                underlineExtend = layout.boolOrNull("lineUnderlineFullWidth"),
                rawLayoutJson = slotLayout.toString(), rawLayoutKind = AppKind.REEDEN,
            )
            if (layoutMissing) {
                notes.add("源主题未包含完整阅读排版，已按参考行高估算默认字号/边距，行距采用默认 1.2 倍")
            } else {
                notes.add("阅读样式来自 Reeden reader_schema：已按物理行高换算行距/段距、字距转 em、字重 1..9 转字重值，并解析标题样式与页眉页脚配色")
            }
            // 夜间独立排版存在但缺 layoutConfig 时上面已借用日间
            if (lightSchema == null && darkSchema != null) {
                notes.add("源主题缺少日间阅读配色，日间阅读样式已用应用浅色配色近似")
            }
            if (lightJson?.str("fontFamily") != null || layout.str("fontFamily") != null || layout.str("fontFamily")?.isNotBlank() == true) {
                notes.add("Reeden 字体字段只是本机资源编号，.red 包内没有字体文件；目标阅读器将使用默认字体")
            }
        } else {
            reader = readerFromApp(light, dark, bgLight = bgLight, bgDark = bgDark)
            notes.add("Reeden 主题没有附带 reader_schema 阅读配色，已用应用主题的背景/文字/主色近似生成阅读样式")
        }

        val variants = listOfNotNull(lightJson, darkJson)
        fun anyV(pred: (JSONObject) -> Boolean) = variants.any(pred)
        val unmapped = ArrayList<String>()
        if (anyV { it.arr("bookshelfCarouselImageUrls")?.length() ?: 0 > 0 }) unmapped.add("书架轮播图")
        if (anyV { it.str("popoverColor") != null || it.str("dialogBackgroundColor") != null }) unmapped.add("弹窗/菜单配色")
        if (anyV { (it.floatOrNull("cardBackgroundBlur") ?: 0f) > 0f }) unmapped.add("卡片背景模糊")
        if (anyV { (it.str("themeEffectType") ?: "none") != "none" }) unmapped.add("主题动态特效")
        if (anyV { (it.str("audiobookSkinId") ?: "follow") != "follow" }) unmapped.add("听书界面皮肤")
        if (anyV { !it.isNull("customSplashId") && !it.str("customSplashId").isNullOrBlank() }) unmapped.add("启动图")
        if (unmapped.isNotEmpty()) notes.add("以下 Reeden 专有项在 MD3 没有对应设置，已跳过：${unmapped.joinToString("、")}")

        val cardRadius = lightJson?.floatOrNull("cardRadius")?.takeIf { it > 0f && it <= 40f }
        val cardBorder = anyV { it.boolOrNull("cardBorder") == true }
        val cardBorderColor = (lightJson?.str("borderColor") ?: darkJson?.str("borderColor"))
            ?.let { ColorUtils.parse(it) }?.let { ColorUtils.hex(it) }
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
            notes = notes.distinct(), cardRadius = cardRadius,
            cardBorder = cardBorder, cardBorderColor = cardBorderColor, bgBlur = bgBlur,
        )
    }

    /** .red 压缩包（4 字节魔数 + zip），[baseDir] 为 theme.json 所在目录前缀（含尾部 '/'）。 */
    fun decodeZip(entries: Map<String, ByteArray>, fallbackName: String, ctx: DecodeContext): List<UnifiedTheme> {
        val key = entries.keys.filter { !it.contains("__MACOSX/") }
            .filter { it == "theme.json" || it.endsWith("/theme.json") }
            .minByOrNull { it.count { c -> c == '/' } } ?: return emptyList()
        val root = parseJson(entries.getValue(key)) as? JSONObject ?: return emptyList()
        if (!isRedThemeJson(root)) return emptyList()
        val baseDir = key.substringBeforeLast("theme.json", "")
        return listOf(decodeOne(root, entries, null, null, fallbackName, ctx, "Reeden 主题包 (.red)", baseDir))
    }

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

    fun decodeThemeJson(root: JSONObject, fallbackName: String, ctx: DecodeContext): List<UnifiedTheme> =
        listOf(decodeOne(root, emptyMap(), null, null, fallbackName, ctx, "Reeden 主题 JSON"))
}
