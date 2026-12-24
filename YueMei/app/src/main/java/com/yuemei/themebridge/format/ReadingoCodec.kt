package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
import com.yuemei.themebridge.model.ReaderStyle
import com.yuemei.themebridge.model.ThemeAssets
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt

/**
 * Readingo（阅读 Go / me.zhj.reading）主题包解析。
 *
 * 格式依据（对公开分享包结构的核对）：
 * - `.rgshare`：zip；`.rgshare2`：8 字节魔数 `RGSHARE2` + 版本号(1) + 4 字节大端元数据长度 + 元数据 JSON + AES-GCM 密文。
 *   元数据 `encryption = { algorithm:"AES.GCM", salt, nonce, passwordProtected }`；
 *   密钥 = HKDF-SHA256(secret, salt, info="theme-share2")，无密码时 secret 为 Readingo 内置分享密钥。
 * - zip 内：`theme.json` { "0" id, "1" 名称, "2" 旧版配色表, "3" 设置, "4" 旧版背景表,
 *   androidExt: { light/dark: { colors: { brand, background, surface, surfaceElevated, textPrimary,
 *   textSecondary, textTertiary, onBrand, divider, outline }, backgroundImage } } }；
 *   `android.json` { readerTheme: { lightConfigPath, darkConfigPath, … }, coverLight/coverDark: { files },
 *   tabBarProfileLight/Dark: { files } }；
 *   阅读配置 JSON：bgColor / textColor / highlightColor / fontSize / linePadding / paraPadding / leftPadding / rightPadding / bgName …
 * - 配色在 androidExt 里是 RGBA（#RRGGBBAA），在阅读配置里是带符号 32 位整数或 #AARRGGBB。
 */
object ReadingoCodec {

    private val SHARE2 = "RGSHARE2".toByteArray(Charsets.US_ASCII)
    private const val BUILTIN_KEY = "Readingo.ThemeShare2.BuiltinKey.v1.20260607"
    private const val HKDF_INFO = "theme-share2"

    private const val SOURCE_SHARE = "Readingo 主题包 (.rgshare2)"
    private const val SOURCE_ZIP = "Readingo 主题包 (.rgshare / .zip)"

    /** Readingo 底栏文件名前缀 → MD3 导航位（统计在 MD3 没有对应位）。 */
    private val TAB_MAP = mapOf("shelf" to "bookshelf", "library" to "explore", "my" to "my")

    fun isShare2(bytes: ByteArray): Boolean =
        bytes.size > 13 && SHARE2.indices.all { bytes[it] == SHARE2[it] }

    /** 是否是 Readingo 的 theme.json（有 androidExt，或是旧版 "0"/"1"/"2"/"4" 结构）。 */
    fun isReadingoThemeJson(root: JSONObject): Boolean {
        if (root.obj("androidExt") != null) return true
        return root.has("0") && root.has("1") && root.has("2") && root.has("4") &&
            root.str("platform") == "android" && !root.has("light") && !root.has("dark") && !root.has("config")
    }

    /** 解密 `.rgshare2`；无密码包用 Readingo 内置分享密钥，密码包需要传入 [password]。 */
    fun decryptShare2(bytes: ByteArray, password: String? = null): ByteArray {
        if (!isShare2(bytes)) throw UnsupportedThemeException("不是有效的 Readingo 分享包（缺少 RGSHARE2 标识）")
        val version = bytes[8].toInt() and 0xFF
        if (version != 1) throw UnsupportedThemeException("不支持的 Readingo 分享包版本：$version")
        val metaLen = ((bytes[9].toInt() and 0xFF) shl 24) or ((bytes[10].toInt() and 0xFF) shl 16) or
            ((bytes[11].toInt() and 0xFF) shl 8) or (bytes[12].toInt() and 0xFF)
        if (metaLen <= 0 || 13 + metaLen >= bytes.size) throw UnsupportedThemeException("Readingo 分享包头部损坏")
        val meta = parseJson(bytes.copyOfRange(13, 13 + metaLen)) as? JSONObject
            ?: throw UnsupportedThemeException("Readingo 分享包元数据无法解析")
        val enc = meta.obj("encryption") ?: throw UnsupportedThemeException("Readingo 分享包缺少加密信息")
        if (enc.str("algorithm") != "AES.GCM") throw UnsupportedThemeException("不支持的 Readingo 加密算法：${enc.str("algorithm")}")
        val salt = b64Decode(enc.str("salt")) ?: throw UnsupportedThemeException("Readingo 分享包缺少 salt")
        val nonce = b64Decode(enc.str("nonce")) ?: throw UnsupportedThemeException("Readingo 分享包缺少 nonce")
        val pwdProtected = enc.boolOrNull("passwordProtected") == true
        val secret = if (pwdProtected) {
            password?.takeIf { it.isNotEmpty() } ?: throw UnsupportedThemeException("这个 Readingo 主题包有密码保护，需要密码才能导入")
        } else BUILTIN_KEY
        val key = hkdfSha256(secret.toByteArray(Charsets.UTF_8), salt, HKDF_INFO.toByteArray(Charsets.UTF_8), 32)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.doFinal(bytes, 13 + metaLen, bytes.size - 13 - metaLen)
        } catch (e: Exception) {
            throw UnsupportedThemeException(if (pwdProtected) "Readingo 主题包密码不正确" else "Readingo 主题包解密失败")
        }
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream()
        var t = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            mac.reset()
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            out.write(t)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    /** 解析 .rgshare2 / .rgshare / 普通 zip 形式的 Readingo 主题包。 */
    fun decode(fileName: String, bytes: ByteArray, fallbackName: String, ctx: DecodeContext, password: String? = null): List<UnifiedTheme> {
        val isShare2 = isShare2(bytes)
        val payload = if (isShare2) decryptShare2(bytes, password) else bytes
        if (!ZipUtils.isZip(payload)) throw UnsupportedThemeException("Readingo 主题包解密后不是有效的 zip")
        val entries = ZipUtils.unzip(payload)
        val themes = decodeZip(entries, fallbackName, ctx, if (isShare2) SOURCE_SHARE else SOURCE_ZIP)
        if (themes.isEmpty()) throw UnsupportedThemeException("Readingo 主题包里没有找到可识别的 theme.json")
        return themes
    }

    fun decodeZip(entries: Map<String, ByteArray>, fallbackName: String, ctx: DecodeContext, sourceFormat: String): List<UnifiedTheme> {
        val themeKey = pick(entries, "theme.json") ?: return emptyList()
        val root = parseJson(entries.getValue(themeKey)) as? JSONObject ?: return emptyList()
        if (!isReadingoThemeJson(root)) return emptyList()

        val id = ctx.newId()
        val sink = ctx.sinkFor(id)
        val notes = ArrayList<String>()
        val baseDir = themeKey.substringBeforeLast("theme.json", "")
        val name = root.str("1")?.ifBlank { null } ?: root.str("name")?.ifBlank { null } ?: fallbackName
        val ext = root.obj("androidExt")
        val legacyColors = root.obj("2")
        val legacyBg = root.obj("4")
        val android = pick(entries, "android.json")?.let { parseJson(entries.getValue(it)) as? JSONObject }
        val meta = pick(entries, "meta.json")?.let { parseJson(entries.getValue(it)) as? JSONObject }

        // ---- 应用配色：androidExt.light/dark.colors，缺失时回落到旧版 "2" 编号表
        fun modeColors(key: String, isNight: Boolean): ModeColors {
            val c = ext?.obj(key)?.obj("colors")
            val idx = if (isNight) intArrayOf(6, 8, 14, 16, 20, 22, 24, 26, 28, 30) else intArrayOf(5, 7, 13, 15, 19, 21, 23, 25, 27, 29)
            fun legacy(i: Int): String? = legacyColors?.str(idx[i].toString())?.let { argbFromRgba(it) }
            fun col(field: String, i: Int): String? = argbFromRgba(c?.str(field)) ?: legacy(i)
            return ModeColors(
                primary = col("brand", 0),
                background = col("background", 1),
                surface = col("surfaceElevated", 3) ?: col("surface", 2),
                onBackground = col("textPrimary", 4),
                onSurfaceVariant = col("textSecondary", 5),
                outline = col("outline", 9),
                bottomBar = col("surface", 2),
                divider = col("divider", 8),
                inputBackground = col("surfaceElevated", 3),
            )
        }

        val rawLight = modeColors("light", false)
        val rawDark = modeColors("dark", true)
        if (rawLight.isEmpty() && rawDark.isEmpty()) throw UnsupportedThemeException("Readingo 主题包里没有可识别的配色")
        if (rawDark.isEmpty() && !rawLight.isEmpty()) notes.add("Readingo 主题没有夜间配色，已按日间配色自动派生")
        if (rawLight.isEmpty() && !rawDark.isEmpty()) notes.add("Readingo 主题没有日间配色，已按夜间配色自动派生")
        val (light, dark) = ColorUtils.complete(rawLight, rawDark)

        // ---- 应用背景图：androidExt[key].backgroundImage / 旧版 "4" 的 45(日) 46(夜) / meta.appTheme.backgroundImageFiles
        fun bgEntry(isNight: Boolean): ByteArray? {
            val key = if (isNight) "dark" else "light"
            val candidates = ArrayList<String?>()
            candidates.add(ext?.obj(key)?.str("backgroundImage"))
            candidates.add(legacyBg?.str(if (isNight) "46" else "45"))
            meta?.obj("appTheme")?.arr("backgroundImageFiles")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i)
                    if (p.contains(if (isNight) "dark" else "light", ignoreCase = true)) candidates.add(p)
                }
            }
            for (p in candidates) resolveEntry(entries, p, baseDir)?.let { return it }
            return null
        }

        val bgLightBytes = bgEntry(false)
        val bgDarkBytes = bgEntry(true)
        val bgLight = bgLightBytes?.let { sink.save("bgLight", it, ZipUtils.imageExt(it)) }
        val bgDark = bgDarkBytes?.let { sink.save("bgDark", it, ZipUtils.imageExt(it)) }

        // ---- 阅读样式：android.json / meta.json 的 readerTheme 指向的阅读配置 JSON
        val readerTheme = android?.obj("readerTheme") ?: meta?.obj("readerTheme")
        fun readerCfgPath(isNight: Boolean): String? {
            val rt = readerTheme ?: return null
            return if (isNight) rt.str("darkConfigPath") ?: rt.str("lightConfigPath") else rt.str("lightConfigPath")
        }

        fun readerMode(isNight: Boolean): Pair<ReaderMode?, JSONObject?> {
            val path = readerCfgPath(isNight) ?: return null to null
            val bytes = resolveEntry(entries, path, baseDir) ?: return null to null
            val cfg = parseJson(bytes) as? JSONObject ?: return null to null
            val cfgDir = path.substringBeforeLast('/', "")
            val bgName = cfg.str("bgName")
            val bgBytes = resolveEntry(entries, bgName, baseDir) ?: resolveEntry(entries, if (cfgDir.isEmpty()) bgName else "$cfgDir/$bgName", baseDir)
            val bgImage = bgBytes?.let { sink.save(if (isNight) "readerBgDark" else "readerBgLight", it, ZipUtils.imageExt(it)) }
            val mode = ReaderMode(
                bgColor = colorToHex(cfg, "bgColor"),
                bgImage = bgImage,
                textColor = colorToHex(cfg, "textColor"),
                accentColor = colorToHex(cfg, "highlightColor") ?: colorToHex(cfg, "selectedBackgroundColor"),
                bgAlpha = 100,
            )
            return mode to cfg
        }

        val (lightMode, lightCfg) = readerMode(false)
        val (darkMode, darkCfg) = readerMode(true)
        val cfg = lightCfg ?: darkCfg
        val reader: ReaderStyle? = if (lightMode != null || darkMode != null) {
            val l = lightMode ?: darkMode!!.copy(bgImage = null)
            val d = darkMode ?: lightMode!!.copy(bgImage = null)
            val fontSize = cfg?.floatOrNull("fontSize")?.roundToInt()?.takeIf { it in 8..48 }
            val titleSizeAbs = cfg?.floatOrNull("chapterTitleFontSize")?.roundToInt()?.takeIf { it in 8..64 }
            ReaderStyle(
                light = l, dark = d,
                fontSize = fontSize,
                lineSpacing = cfg?.floatOrNull("linePadding")?.roundToInt()?.takeIf { it in 0..60 },
                paragraphSpacing = cfg?.floatOrNull("paraPadding")?.roundToInt()?.takeIf { it in 0..40 },
                paddingLeft = cfg?.floatOrNull("leftPadding")?.roundToInt()?.takeIf { it in 0..80 },
                paddingRight = cfg?.floatOrNull("rightPadding")?.roundToInt()?.takeIf { it in 0..80 },
                bold = cfg?.boolOrNull("isFakeBoldText") ?: cfg?.boolOrNull("textBold")?.let { it },
                titleMode = when (cfg?.str("chapterTitleAlignment")?.lowercase()) {
                    "center" -> 1
                    "left", "start" -> 0
                    else -> null
                },
                titleSize = titleSizeAbs,
                titleSizeRelative = if (titleSizeAbs != null) false else null,
                letterSpacing = cfg?.floatOrNull("charSpace")?.let { (it - 1f).takeIf { v -> v > 0f } },
                paragraphIndent = cfg?.intOrNull("paragraphIndent")?.let { n ->
                    when (n) { 0 -> ""; 1 -> "　"; else -> "　　" }
                },
            )
        } else null
        if (reader != null) notes.add("阅读样式来自 Readingo 的阅读配置：正文底色/文字/强调色、背景图与字号、行距、段距、边距已迁移")

        // ---- 封面图集
        val coverLight = ArrayList<String>()
        val coverDark = ArrayList<String>()
        fun collectCovers(obj: JSONObject?, target: MutableList<String>, prefix: String) {
            val files = obj?.arr("files") ?: return
            for (i in 0 until files.length()) {
                val p = files.optString(i)
                val bytes = resolveEntry(entries, p, baseDir) ?: continue
                if (!ZipUtils.isImage(bytes)) continue
                target.add(sink.save("${prefix}_${target.size}", bytes, ZipUtils.imageExt(bytes)))
            }
        }
        collectCovers(android?.obj("coverLight") ?: meta?.obj("coverLight"), coverLight, "coverLight")
        collectCovers(android?.obj("coverDark") ?: meta?.obj("coverDark"), coverDark, "coverDark")
        if (coverLight.isNotEmpty() || coverDark.isNotEmpty()) {
            notes.add("已迁移 Readingo 封面图集（日间 ${coverLight.size} 张 / 夜间 ${coverDark.size} 张）")
        }

        // ---- 底栏图标：icon_<tab>_<normal|selected>.*
        val nav = LinkedHashMap<String, String>()
        val skippedTabs = LinkedHashSet<String>()
        fun collectTabs(obj: JSONObject?) {
            val files = obj?.arr("files") ?: return
            for (i in 0 until files.length()) {
                val p = files.optString(i)
                val fileName = p.substringAfterLast('/')
                val base = fileName.substringBeforeLast('.')
                if (!base.startsWith("icon_")) continue
                val rest = base.removePrefix("icon_")
                val selected = rest.endsWith("_selected")
                val stem = rest.removeSuffix("_selected").removeSuffix("_normal")
                val mapped = TAB_MAP[stem]
                if (mapped == null) {
                    skippedTabs.add(stem)
                    continue
                }
                val bytes = resolveEntry(entries, p, baseDir) ?: continue
                if (!ZipUtils.isImage(bytes)) continue
                val key = if (selected) "$mapped.selected" else mapped
                if (key !in nav) nav[key] = sink.save("nav_" + key.replace('.', '_'), bytes, ZipUtils.imageExt(bytes))
            }
        }
        collectTabs(android?.obj("tabBarProfileLight") ?: meta?.obj("tabBarProfileLight") ?: meta?.obj("tabBarProfile"))
        collectTabs(android?.obj("tabBarProfileDark") ?: meta?.obj("tabBarProfileDark"))
        if (nav.isNotEmpty()) notes.add("已迁移 ${nav.size} 个底栏图标（Readingo 书架/书库/我的 → MD3 书架/发现/我的）")
        if (skippedTabs.isNotEmpty()) notes.add("Readingo 的 ${skippedTabs.joinToString("、")} 底栏在 MD3 没有对应导航位，已跳过")

        if (bgLight != null || bgDark != null) notes.add("已带上应用背景图（日${if (bgLight != null) "✓" else "✗"} 夜${if (bgDark != null) "✓" else "✗"}）")

        return listOf(
            UnifiedTheme(
                id = id, name = name, source = AppKind.READINGO, sourceFormat = sourceFormat,
                createdAt = ctx.now(), updatedAt = ctx.now(),
                light = light, dark = dark, reader = reader,
                assets = ThemeAssets(
                    bgLight = bgLight, bgDark = bgDark, navIcons = nav,
                    coverLight = coverLight, coverDark = coverDark,
                ),
                notes = notes,
            )
        )
    }

    private fun pick(entries: Map<String, ByteArray>, name: String): String? =
        entries.keys.filter { it.substringAfterLast('/').equals(name, true) && !it.contains("__MACOSX/") }
            .sortedBy { it.count { c -> c == '/' } }
            .firstOrNull()

    private fun resolveEntry(entries: Map<String, ByteArray>, path: String?, baseDir: String = ""): ByteArray? {
        val p = path?.trim().orEmpty().replace('\\', '/').removePrefix("./").removePrefix("/")
        if (p.isEmpty() || p.startsWith("http", true) || p.startsWith("content://")) return null
        entries[p]?.let { return it }
        entries[baseDir + p]?.let { return it }
        val base = p.substringAfterLast('/')
        return entries.entries.firstOrNull { it.key == base || it.key.endsWith("/$base") }?.value
    }

    /** androidExt 里的颜色是 RGBA（#RRGGBBAA），统一转成 #AARRGGBB。 */
    private fun argbFromRgba(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (!s.startsWith("#")) return null
        val hex = s.substring(1)
        return when (hex.length) {
            8 -> ("#" + hex.substring(6, 8) + hex.substring(0, 6)).uppercase()
            6 -> ("#FF$hex").uppercase()
            else -> null
        }
    }

    /** 阅读配置里的颜色：带符号 32 位整数或 #RRGGBB / #AARRGGBB。 */
    private fun colorToHex(o: JSONObject?, key: String): String? {
        if (o == null || !o.has(key) || o.isNull(key)) return null
        return when (val v = o.opt(key)) {
            is Number -> ColorUtils.hex(v.toInt())
            is String -> ColorUtils.normalize(v) ?: argbFromRgba(v)
            else -> null
        }
    }
}
