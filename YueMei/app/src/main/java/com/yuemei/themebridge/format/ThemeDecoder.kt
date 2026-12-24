package com.yuemei.themebridge.format

import android.graphics.BitmapFactory
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONArray
import org.json.JSONObject

open class UnsupportedThemeException(message: String) : Exception(message)

/** 文件需要密码才能解密（如密码保护的 .rgshare2），UI 捕获后弹出密码输入框重试。 */
class PasswordRequiredException(message: String) : UnsupportedThemeException(message)

/** 统一入口：根据文件内容（而不是扩展名）自动识别来源并解析成统一主题。 */
object ThemeDecoder {

    private val LEGACY_RED4_ASCII = byteArrayOf('R'.code.toByte(), 'E'.code.toByte(), 'D'.code.toByte(), '4'.code.toByte())

    fun decode(
        fileName: String,
        bytes: ByteArray,
        ctx: DecodeContext,
        password: String? = null,
        redKey: String? = null,
        privateMapping: RedPrivateCodec.PrivateMapping? = null,
    ): List<UnifiedTheme> = decodeInternal(fileName, bytes, ctx, password, redKey, privateMapping, depth = 0)

    private fun decodeInternal(
        fileName: String,
        bytes: ByteArray,
        ctx: DecodeContext,
        password: String?,
        redKey: String?,
        privateMapping: RedPrivateCodec.PrivateMapping?,
        depth: Int,
    ): List<UnifiedTheme> {
        val fallback = fileName.substringBeforeLast('.').ifBlank { "未命名主题" }.take(60)
        if (bytes.isEmpty()) throw UnsupportedThemeException("文件是空的")

        // 1. Reeden 魔数 RED（第 4 字节是版本字节：0x04 标准 zip、0x10 私有加密包；同时兼容旧版误写的 ASCII 'RED4'）
        if (ReedenCodec.isRedHeader(bytes)) {
            if (bytes[3] == 0x10.toByte()) {
                return RedPrivateCodec.decode(fileName, bytes, fallback, ctx, redKey = redKey, mapping = privateMapping)
            }
            if (bytes.size >= 6 && bytes[4] == 'P'.code.toByte() && bytes[5] == 'K'.code.toByte()) {
                val entries = ZipUtils.unzip(bytes.copyOfRange(4, bytes.size))
                val themes = ReedenCodec.decodeZip(entries, fallback, ctx)
                if (themes.isNotEmpty()) {
                    return if (bytes[3] == '4'.code.toByte()) {
                        themes.map { it.copy(notes = it.notes + "原文件头是旧版错误的 ASCII 'RED4'，已兼容读取；再次导出会写成标准 RED 0x04 头") }
                    } else themes
                }
                throw UnsupportedThemeException("Reeden 主题包里没找到可用的 theme.json")
            }
            if (bytes.size >= 6 && bytes[4] == 0x1F.toByte() && bytes[5] == 0x8B.toByte()) {
                return decodeJsonBytes(ZipUtils.gunzip(bytes.copyOfRange(4, bytes.size)), fallback, ctx)
            }
            if (bytes.size >= 4 && bytes[3] == 0x01.toByte() && bytes.size >= 6 && bytes[4] == 'P'.code.toByte()) {
                val entries = ZipUtils.unzip(bytes.copyOfRange(4, bytes.size))
                return ReedenCodec.decodeZip(entries, fallback, ctx)
            }
        }
        // 1.5 Readingo 加密分享包（RGSHARE2）
        if (ReadingoCodec.isShare2(bytes)) return ReadingoCodec.decode(fileName, bytes, fallback, ctx, password)
        // 2. gzip JSON
        if (ZipUtils.isGzip(bytes)) return decodeJsonBytes(ZipUtils.gunzip(bytes), fallback, ctx)
        // 3. zip 主题包（也支持多主题合集外层 zip：自动拆包内嵌的 .red / .zip / .rgshare 包）
        if (ZipUtils.isZip(bytes)) return decodeZip(fileName, bytes, fallback, ctx, password, redKey, privateMapping, depth)
        // 4. 图片 → Readingo 截图取色
        if (ZipUtils.isImage(bytes)) {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw UnsupportedThemeException("图片解码失败，无法取色")
            return listOf(ReadingoExtractor.extract(bmp, fallback, ctx))
        }
        // 5. JSON 文本
        val parsed = parseJson(bytes)
            ?: throw UnsupportedThemeException("无法识别的文件：既不是主题 JSON、主题包 zip、Reeden .red、Readingo 包，也不是图片")
        return decodeJsonNode(parsed, fallback, ctx)
    }

    private fun decodeZip(
        fileName: String,
        bytes: ByteArray,
        fallback: String,
        ctx: DecodeContext,
        password: String?,
        redKey: String?,
        privateMapping: RedPrivateCodec.PrivateMapping?,
        depth: Int,
    ): List<UnifiedTheme> {
        val entries = ZipUtils.unzip(bytes)
        if (entries.isEmpty()) throw UnsupportedThemeException("压缩包是空的")

        // Archive / 阅读 ARC 完整主题包（appearance_kit.json + 内嵌多组件 zip）
        if (entries.keys.any { (it == "appearance_kit.json" || it.endsWith("/appearance_kit.json")) && !it.startsWith("__MACOSX/") }) {
            val themes = ArcCodec.decodeAppearanceKit(entries, fallback, ctx)
            if (themes.isNotEmpty()) return themes
        }

        // MD3 主题包（manifest.json）
        if (entries.keys.any { (it == "manifest.json" || it.endsWith("/manifest.json")) && !it.startsWith("__MACOSX/") }) {
            val themes = Md3Codec.decodeZip(entries, fallback, ctx)
            if (themes.isNotEmpty()) return themes
        }

        // theme.json：Reeden / ARC 单模式 / Readingo（按最浅路径选包清单，避免误选内层组件）
        val themeKey = entries.keys.filter { !it.startsWith("__MACOSX/") }
            .filter { it == "theme.json" || it.endsWith("/theme.json") }
            .minByOrNull { it.count { c -> c == '/' } }
        if (themeKey != null) {
            val root = parseJson(entries.getValue(themeKey)) as? JSONObject
            if (root != null) {
                if (ReedenCodec.isRedThemeJson(root)) {
                    val themes = ReedenCodec.decodeZip(entries, fallback, ctx)
                    if (themes.isNotEmpty()) return themes
                }
                if (ReadingoCodec.isReadingoThemeJson(root)) {
                    val themes = ReadingoCodec.decodeZip(entries, fallback, ctx, "Readingo 主题包 (.rgshare / .zip)")
                    if (themes.isNotEmpty()) return themes
                }
                if (ArcCodec.isArcPackage(root) || (root.has("config") && !root.has("light") && !root.has("dark"))) {
                    val themes = ArcCodec.decodeZip(entries, fallback, ctx)
                    if (themes.isNotEmpty()) return themes
                }
            }
        }

        // readConfig.json：MD3 阅读样式包或 ARC 阅读排版包（按字段特征区分）
        if (entries.keys.any { it.substringAfterLast('/').equals("readConfig.json", true) && !it.startsWith("__MACOSX/") }) {
            val themes = ArcCodec.decodeLayoutZip(entries, fallback, ctx)
            if (themes.isNotEmpty()) return themes
        }

        // 合集外层包：递归拆解内嵌的 .red / .zip / .rgshare / .rgshare2 主题包
        if (depth < 3) {
            val innerPackages = entries.entries.filter { (name, data) ->
                val lower = name.lowercase()
                !name.startsWith("__MACOSX/") && data.isNotEmpty() && (
                    lower.endsWith(".red") || lower.endsWith(".zip") || lower.endsWith(".rgshare") || lower.endsWith(".rgshare2")
                    )
            }
            if (innerPackages.isNotEmpty()) {
                val out = ArrayList<UnifiedTheme>()
                for ((name, data) in innerPackages) {
                    val innerName = name.substringAfterLast('/')
                    runCatching {
                        decodeInternal(innerName, data, ctx, password, redKey, privateMapping, depth + 1)
                    }.getOrNull()?.let { decoded ->
                        out.addAll(decoded.map { t -> t.copy(notes = listOf("从外层合集压缩包的内嵌文件「$name」中拆出") + t.notes) })
                    }
                }
                if (out.isNotEmpty()) return out
            }
        }

        // 兜底：包内散落的 json 逐个尝试
        val themes = ArrayList<UnifiedTheme>()
        for ((name, data) in entries) {
            if (!name.endsWith(".json", true) || name.startsWith("__MACOSX/")) continue
            val parsed = parseJson(data) ?: continue
            runCatching { themes.addAll(decodeJsonNode(parsed, fallback, ctx)) }
        }
        if (themes.isNotEmpty()) return themes
        throw UnsupportedThemeException("压缩包里没有可识别的主题配置（需要 manifest.json / appearance_kit.json / theme.json / readConfig.json 之一）")
    }

    private fun decodeJsonBytes(bytes: ByteArray, fallback: String, ctx: DecodeContext): List<UnifiedTheme> {
        if (ZipUtils.isZip(bytes)) return decodeZip("inner.zip", bytes, fallback, ctx, null, null, null, 0)
        val parsed = parseJson(bytes) ?: throw UnsupportedThemeException("压缩数据解压后不是有效的 JSON")
        return decodeJsonNode(parsed, fallback, ctx)
    }

    private fun decodeJsonNode(node: Any, fallback: String, ctx: DecodeContext): List<UnifiedTheme> {
        return when (node) {
            is JSONArray -> {
                val out = ArrayList<UnifiedTheme>()
                var lastError: Exception? = null
                for (i in 0 until node.length()) {
                    val o = node.optJSONObject(i) ?: continue
                    try {
                        out.addAll(decodeObject(o, fallback, ctx))
                    } catch (e: Exception) {
                        lastError = e
                    }
                }
                if (out.isEmpty()) throw lastError ?: UnsupportedThemeException("JSON 数组里没有可识别的主题")
                out
            }
            is JSONObject -> decodeObject(node, fallback, ctx)
            else -> throw UnsupportedThemeException("不支持的 JSON 结构")
        }
    }

    private fun decodeObject(root: JSONObject, fallback: String, ctx: DecodeContext): List<UnifiedTheme> = when {
        Md3Codec.isMd3Json(root) || Md3Codec.isMd3Obfuscated(root) ->
            listOf(Md3Codec.decodeLegacyJson(root, fallback, ctx))
        Md3Codec.isReadStyle(root) || (root.has("bgStr") && root.has("textSize")) ->
            listOf(ArcCodec.decodeLayoutZip(mapOf("readConfig.json" to root.toString().toByteArray()), fallback, ctx).first())
        ReedenCodec.isRedPackageJson(root) ->
            ReedenCodec.decodePackageJson(root, fallback, ctx)
        ReedenCodec.isRedThemeJson(root) ->
            ReedenCodec.decodeThemeJson(root, fallback, ctx)
        ArcCodec.isArcConfig(root) ->
            listOf(ArcCodec.decodeJson(root, fallback, ctx))
        else -> throw UnsupportedThemeException("无法识别的主题 JSON（既不像 MD3、ARC，也不像 Reeden 的主题）")
    }
}
