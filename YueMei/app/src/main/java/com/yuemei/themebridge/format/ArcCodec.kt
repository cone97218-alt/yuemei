package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ThemeAssets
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
            bottomBar = c("bottomBackground"),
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

    /** ARC 导出的配色 JSON（可能带本机图片路径，图片无法迁移）。 */
    fun decodeJson(root: JSONObject, fallbackName: String, ctx: DecodeContext): UnifiedTheme {
        val notes = ArrayList<String>()
        if (!root.str("backgroundImgPath").isNullOrBlank()) notes.add("ARC 配色 JSON 只带图片路径不带图片本体，背景图无法迁移；需要背景图请用主题包 .zip")
        val theme = decodeConfig(root, fallbackName, emptyMap(), "", ctx, sourceFormat = "阅读 ARC 配色 JSON")
        return theme.copy(notes = theme.notes + notes)
    }
}
