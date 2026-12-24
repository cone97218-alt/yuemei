package com.yuemei.themebridge.format

import android.graphics.BitmapFactory
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONArray
import org.json.JSONObject

class UnsupportedThemeException(message: String) : Exception(message)

/** 统一入口：根据文件内容（而不是扩展名）自动识别来源并解析成统一主题。 */
object ThemeDecoder {

    fun decode(fileName: String, bytes: ByteArray, ctx: DecodeContext): List<UnifiedTheme> {
        val fallback = fileName.substringBeforeLast('.').ifBlank { "未命名主题" }.take(60)
        if (bytes.isEmpty()) throw UnsupportedThemeException("文件是空的")

        // 1. Reeden 魔数
        if (ReedenCodec.isRedHeader(bytes)) {
            if (bytes.size >= 6 && bytes[4] == 'P'.code.toByte() && bytes[5] == 'K'.code.toByte()) {
                val entries = ZipUtils.unzip(bytes.copyOfRange(4, bytes.size))
                val themes = ReedenCodec.decodeZip(entries, fallback, ctx)
                if (themes.isNotEmpty()) return themes
                throw UnsupportedThemeException("Reeden 主题包（RED4PK）里没有找到可用的 theme.json")
            }
            if (bytes.size >= 6 && bytes[4] == 0x1F.toByte() && bytes[5] == 0x8B.toByte()) {
                return decodeJsonBytes(ZipUtils.gunzip(bytes.copyOfRange(4, bytes.size)), fallback, ctx)
            }
            if (bytes.size >= 4 && bytes[3] == 0x10.toByte()) {
                throw UnsupportedThemeException("这是 Reeden 的私有加密主题包（RED10），无法解析。请在 Reeden 里把主题重新导出为普通 .red 包再导入")
            }
        }
        // 1.5 Readingo 加密分享包（RGSHARE2；明文 .rgshare 就是 zip，走下面的 zip 分支）
        if (ReadingoCodec.isShare2(bytes)) return ReadingoCodec.decode(fileName, bytes, fallback, ctx)
        // 2. gzip JSON
        if (ZipUtils.isGzip(bytes)) return decodeJsonBytes(ZipUtils.gunzip(bytes), fallback, ctx)
        // 3. zip 主题包
        if (ZipUtils.isZip(bytes)) return decodeZip(bytes, fallback, ctx)
        // 4. 图片 → Readingo 截图取色
        if (ZipUtils.isImage(bytes)) {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw UnsupportedThemeException("图片解码失败，无法取色")
            return listOf(ReadingoExtractor.extract(bmp, fallback, ctx))
        }
        // 5. JSON 文本
        val parsed = parseJson(bytes)
            ?: throw UnsupportedThemeException("无法识别的文件：既不是主题 JSON、主题包 zip、Reeden .red，也不是图片")
        return decodeJsonNode(parsed, fallback, ctx)
    }

    private fun decodeZip(bytes: ByteArray, fallback: String, ctx: DecodeContext): List<UnifiedTheme> {
        val entries = ZipUtils.unzip(bytes)
        if (entries.isEmpty()) throw UnsupportedThemeException("压缩包是空的")

        // MD3 主题包
        if (entries.keys.any { it == "manifest.json" || it.endsWith("/manifest.json") }) {
            val themes = Md3Codec.decodeZip(entries, fallback, ctx)
            if (themes.isNotEmpty()) return themes
        }

        // theme.json：Reeden 或 ARC
        val themeKey = entries.keys.firstOrNull { it == "theme.json" || it.endsWith("/theme.json") }
        if (themeKey != null) {
            val root = parseJson(entries.getValue(themeKey)) as? JSONObject
            if (root != null) {
                if (ReedenCodec.isRedThemeJson(root)) {
                    val themes = ReedenCodec.decodeZip(entries, fallback, ctx)
                    if (themes.isNotEmpty()) return themes
                }
                if (ArcCodec.isArcPackage(root) || root.has("config")) {
                    val themes = ArcCodec.decodeZip(entries, fallback, ctx)
                    if (themes.isNotEmpty()) return themes
                }
                if (ReadingoCodec.isReadingoThemeJson(root)) {
                    val themes = ReadingoCodec.decodeZip(entries, fallback, ctx, "Readingo 主题包 (.rgshare / .zip)")
                    if (themes.isNotEmpty()) return themes
                }
            }
        }

        // MD3 阅读样式包
        val readCfgKey = entries.keys.firstOrNull { it == "readConfig.json" || it.endsWith("/readConfig.json") }
        if (readCfgKey != null) {
            val root = parseJson(entries.getValue(readCfgKey)) as? JSONObject
            if (root != null) {
                return listOf(Md3Codec.decodeReadStyle(root, entries, fallback, ctx))
            }
        }

        // 兜底：包内散落的 json 逐个尝试
        val themes = ArrayList<UnifiedTheme>()
        for ((name, data) in entries) {
            if (!name.endsWith(".json", true)) continue
            val parsed = parseJson(data) ?: continue
            runCatching { themes.addAll(decodeJsonNode(parsed, fallback, ctx)) }
        }
        if (themes.isNotEmpty()) return themes
        throw UnsupportedThemeException("压缩包里没有可识别的主题配置（需要 manifest.json / theme.json / readConfig.json 之一）")
    }

    private fun decodeJsonBytes(bytes: ByteArray, fallback: String, ctx: DecodeContext): List<UnifiedTheme> {
        if (ZipUtils.isZip(bytes)) return decodeZip(bytes, fallback, ctx)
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
        Md3Codec.isReadStyle(root) ->
            listOf(Md3Codec.decodeReadStyle(root, emptyMap(), fallback, ctx))
        ReedenCodec.isRedPackageJson(root) ->
            ReedenCodec.decodePackageJson(root, fallback, ctx)
        ReedenCodec.isRedThemeJson(root) ->
            ReedenCodec.decodeThemeJson(root, fallback, ctx)
        ArcCodec.isArcConfig(root) ->
            listOf(ArcCodec.decodeJson(root, fallback, ctx))
        else -> throw UnsupportedThemeException("无法识别的主题 JSON（既不像 MD3、ARC，也不像 Reeden 的主题）")
    }
}
