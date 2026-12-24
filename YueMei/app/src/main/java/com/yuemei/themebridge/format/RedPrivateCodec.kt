package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Reeden 私有加密主题包（`RED\x10` / RED 10）解析与转换支持。
 *
 * RED 10 文件布局：
 * - 0..3：`RED` + `0x10`
 * - 4..7：大端 UInt32 头部 JSON 长度 `headerLength`
 * - 8..8+headerLength：UTF-8 头部 JSON（含 `manifestLength`、`containerMode`、`algorithm` 等）
 * - 随后 `manifestLength` 字节：AES-256-GCM 加密的资源清单（v2 格式使用 `manifestNonce`、算法 `aes-256-gcm-manifest`）
 * - 其余字节：资源区。**v2 的 `assetMode` 是 `plain-sequential`（资源图片本体不加密、顺序紧排）**，
 *   图片之间夹杂明文 JSON 元数据，资源区末尾还有明文 theme JSON 与 reader schema JSON。
 *
 * 因此有两条解析路径：
 * 1. 提供 `redKey`（64 位 Hex 或 32 字节 Base64）：完整解密清单，按清单条目 offset/length 切出每个文件并逐一校验 SHA-256，
 *    得到与官方完全一致的 ZIP 目录结构（含 theme.json、背景图、图标、封面、高亮规则等）。
 * 2. 不提供 `redKey`：扫描资源区中的明文图片（PNG/JPEG/WebP/GIF 魔数与精确结束位置）与相邻/尾部明文 JSON，
 *    重建标准 Reeden 包目录（背景图、卡片背景、阅读 schema、6+6 底栏图标、封面图集、启动图），
 *    并支持通过 [PrivateMapping] 手动指定「第几张图作为哪个资源」来修正自动归类的歧义。
 *
 * 部分 RED 10 文件尾部带有 `THEMESHARE-WM-V1` 水印数据段（16 字节标识 + 4 字节长度 + 数据 + 32 字节 SHA-256），
 * 解析时会忽略/校验它，不会把水印字节误当作主题资源。
 */
object RedPrivateCodec {

    private val MAGIC_10 = byteArrayOf('R'.code.toByte(), 'E'.code.toByte(), 'D'.code.toByte(), 0x10.toByte())
    private val WM_MAGIC = "THEMESHARE-WM-V1".toByteArray(StandardCharsets.US_ASCII)

    data class PrivateImage(
        val index: Int,
        val offset: Int,
        val end: Int,
        val bytes: ByteArray,
        val format: String,
        val extension: String,
        val width: Int,
        val height: Int,
        val md5: String,
        val sha256: String,
        val metadata: List<JSONObject> = emptyList(),
    )

    data class PlainScan(
        val header: JSONObject,
        val headerStart: Int,
        val headerEnd: Int,
        val resourceStart: Int,
        val images: List<PrivateImage>,
        val trailingJson: List<JSONObject>,
        val allJsonCandidates: List<JSONObject>,
        val theme: JSONObject?,
        val schema: JSONObject?,
        val splashMeta: JSONObject?,
    )

    data class PrivateMapping(
        val lightBackgroundIndex: Int? = null,
        val darkBackgroundIndex: Int? = null,
        val lightCardBackgroundIndex: Int? = null,
        val darkCardBackgroundIndex: Int? = null,
        val readerBackgroundIndex: Int? = null,
        val lightReaderBackgroundIndex: Int? = null,
        val darkReaderBackgroundIndex: Int? = null,
        /** 键形如 "home.normal"、"bookshelf.selected"；key 存在表示覆盖该槽位（value 为 null 或 <0 表示清空）。 */
        val navbar: Map<String, Int?> = emptyMap(),
        val coverIndices: List<Int>? = null,
        val splashIndex: Int? = null,
    )

    data class Reconstructed(
        val entries: Map<String, ByteArray>,
        val scan: PlainScan,
        val warnings: List<String>,
    )

    fun isPrivateRed(bytes: ByteArray): Boolean =
        bytes.size > 12 && bytes[0] == MAGIC_10[0] && bytes[1] == MAGIC_10[1] && bytes[2] == MAGIC_10[2] && bytes[3] == MAGIC_10[3]

    private fun be32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
            ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)

    private fun le32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)

    private fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02X".format(it) }

    private fun md5Lower(data: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(data).joinToString("") { "%02x".format(it) }

    // ---------------- 图片边界与尺寸扫描 ----------------

    private fun pngEnd(b: ByteArray, start: Int): Int {
        if (start + 8 > b.size) return -1
        var pos = start + 8
        while (pos + 12 <= b.size) {
            val length = be32(b, pos)
            if (length < 0 || length > (b.size - pos - 12).toLong()) return -1
            val type = String(b, pos + 4, 4, StandardCharsets.US_ASCII)
            pos += (12 + length).toInt()
            if (type == "IEND") return pos
        }
        return -1
    }

    private fun jpegEnd(b: ByteArray, start: Int): Int {
        var i = start + 2
        while (i + 1 < b.size) {
            if (b[i] == 0xFF.toByte() && b[i + 1] == 0xD9.toByte()) return i + 2
            i++
        }
        return -1
    }

    private fun gifEnd(b: ByteArray, start: Int): Int {
        for (i in start + 6 until b.size) if (b[i] == 0x3B.toByte()) return i + 1
        return -1
    }

    private fun webpEnd(b: ByteArray, start: Int): Int {
        if (start + 12 > b.size) return -1
        if (String(b, start, 4, StandardCharsets.US_ASCII) != "RIFF" ||
            String(b, start + 8, 4, StandardCharsets.US_ASCII) != "WEBP"
        ) return -1
        val size = le32(b, start + 4)
        val end = start.toLong() + 8L + size
        return if (end > start && end <= b.size.toLong()) end.toInt() else -1
    }

    private fun jpegDimensions(b: ByteArray, start: Int, end: Int): Pair<Int, Int> {
        var index = start + 2
        while (index + 8 < end) {
            if (b[index] != 0xFF.toByte()) { index++; continue }
            while (index < end && b[index] == 0xFF.toByte()) index++
            if (index >= end) break
            val marker = b[index++].toInt() and 0xFF
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 || marker in 0xD0..0xD7) continue
            if (index + 2 > end) break
            val length = ((b[index].toInt() and 0xFF) shl 8) or (b[index + 1].toInt() and 0xFF)
            if (length < 2 || index + length > end) break
            if ((marker in 0xC0..0xC3) || (marker in 0xC5..0xC7) || (marker in 0xC9..0xCB) || (marker in 0xCD..0xCF)) {
                if (index + 6 < end) {
                    val h = ((b[index + 3].toInt() and 0xFF) shl 8) or (b[index + 4].toInt() and 0xFF)
                    val w = ((b[index + 5].toInt() and 0xFF) shl 8) or (b[index + 6].toInt() and 0xFF)
                    return w to h
                }
            }
            index += length
        }
        return 0 to 0
    }

    private fun dimensions(b: ByteArray, format: String, start: Int, absStart: Int, absEnd: Int): Pair<Int, Int> = when (format) {
        "png" -> if (absStart + 24 <= b.size) (be32(b, absStart + 16).toInt() to be32(b, absStart + 20).toInt()) else 0 to 0
        "jpg" -> jpegDimensions(b, absStart, absEnd)
        "gif" -> if (absStart + 10 <= b.size) {
            ((b[absStart + 6].toInt() and 0xFF) or ((b[absStart + 7].toInt() and 0xFF) shl 8)) to
                ((b[absStart + 8].toInt() and 0xFF) or ((b[absStart + 9].toInt() and 0xFF) shl 8))
        } else 0 to 0
        "webp" -> if (absStart + 30 <= b.size) {
            val type = String(b, absStart + 12, 4, StandardCharsets.US_ASCII)
            when (type) {
                "VP8X" -> (1 + (b[absStart + 24].toInt() and 0xFF or ((b[absStart + 25].toInt() and 0xFF) shl 8) or ((b[absStart + 26].toInt() and 0xFF) shl 16))) to
                    (1 + (b[absStart + 27].toInt() and 0xFF or ((b[absStart + 28].toInt() and 0xFF) shl 8) or ((b[absStart + 29].toInt() and 0xFF) shl 16)))
                "VP8 " -> ((b[absStart + 26].toInt() or ((b[absStart + 27].toInt() and 0xFF) shl 8)) and 0x3FFF) to
                    ((b[absStart + 28].toInt() or ((b[absStart + 29].toInt() and 0xFF) shl 8)) and 0x3FFF)
                "VP8L" -> if (absStart + 25 <= b.size) {
                    val b0 = b[absStart + 21].toInt() and 0xFF
                    val b1 = b[absStart + 22].toInt() and 0xFF
                    val b2 = b[absStart + 23].toInt() and 0xFF
                    val b3 = b[absStart + 24].toInt() and 0xFF
                    (1 + (b0 or ((b1 and 0x3F) shl 8))) to (1 + ((b1 shr 6) or (b2 shl 2) or ((b3 and 0x0F) shl 10)))
                } else 0 to 0
                else -> 0 to 0
            }
        } else 0 to 0
        else -> 0 to 0
    }

    /** 在字节流中扫描完整明文 JSON 对象（跳过字符串字面量内的花括号与转义）。 */
    internal fun parsePlainJsonObjects(bytes: ByteArray): List<Pair<Int, JSONObject>> {
        val found = ArrayList<Pair<Int, JSONObject>>()
        var start = 0
        val maxEndLimit = bytes.size
        while (start < maxEndLimit) {
            if (bytes[start] == 0x7B.toByte() && start + 1 < bytes.size) {
                val next = bytes[start + 1].toInt() and 0xFF
                if (next == 0x22 || next == 0x0A || next == 0x0D || next == 0x20) {
                    var depth = 0
                    var quoted = false
                    var escaped = false
                    val limit = minOf(bytes.size, start + 600_000)
                    var end = start
                    while (end < limit) {
                        val byte = bytes[end].toInt() and 0xFF
                        if (quoted) {
                            if (escaped) escaped = false
                            else if (byte == 0x5C) escaped = true
                            else if (byte == 0x22) quoted = false
                        } else {
                            when (byte) {
                                0x22 -> quoted = true
                                0x7B -> depth++
                                0x7D -> {
                                    depth--
                                    if (depth == 0) {
                                        val obj = try {
                                            JSONObject(String(bytes, start, end - start + 1, StandardCharsets.UTF_8))
                                        } catch (_: Exception) { null }
                                        if (obj != null) found.add(start to obj)
                                        break
                                    }
                                }
                            }
                        }
                        end++
                    }
                    if (end >= limit && depth > 0) { start++; continue }
                    if (depth == 0 && end < limit) { start = end + 1; continue }
                }
            }
            start++
        }
        return found
    }

    private fun scanResources(resources: ByteArray): Pair<List<PrivateImage>, List<JSONObject>> {
        data class RawImg(val offset: Int, val end: Int, val bytes: ByteArray, val format: String, val ext: String, val w: Int, val h: Int, val md5: String, val sha: String)
        val raws = ArrayList<RawImg>()
        var cursor = 0
        while (cursor + 12 <= resources.size) {
            var format: String? = null
            var end = -1
            val b0 = resources[cursor].toInt() and 0xFF
            val b1 = resources[cursor + 1].toInt() and 0xFF
            val b2 = resources[cursor + 2].toInt() and 0xFF
            val b3 = resources[cursor + 3].toInt() and 0xFF
            when {
                b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47 -> { format = "png"; end = pngEnd(resources, cursor) }
                b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF -> { format = "jpg"; end = jpegEnd(resources, cursor) }
                b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 && cursor + 12 <= resources.size &&
                    resources[cursor + 8] == 'W'.code.toByte() && resources[cursor + 9] == 'E'.code.toByte() &&
                    resources[cursor + 10] == 'B'.code.toByte() && resources[cursor + 11] == 'P'.code.toByte() -> { format = "webp"; end = webpEnd(resources, cursor) }
                b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && resources[cursor + 3] == '8'.code.toByte() -> { format = "gif"; end = gifEnd(resources, cursor) }
            }
            if (format == null || end <= cursor) { cursor++; continue }
            val slice = resources.copyOfRange(cursor, end)
            val (w, h) = dimensions(resources, format, cursor, cursor, end)
            raws.add(RawImg(cursor, end, slice, format, format, w, h, md5Lower(slice), sha256Hex(slice)))
            cursor = end
        }
        val lastEnd = raws.lastOrNull()?.end ?: 0
        val trailing = parsePlainJsonObjects(resources.copyOfRange(lastEnd, resources.size)).map { it.second }
        val images = raws.mapIndexed { idx, r ->
            val nextStart = if (idx + 1 < raws.size) raws[idx + 1].offset else resources.size
            val gap = resources.copyOfRange(r.end, nextStart)
            val meta = parsePlainJsonObjects(gap).map { it.second }
            PrivateImage(idx, r.offset, r.end, r.bytes, r.format, r.ext, r.w, r.h, r.md5, r.sha, meta)
        }
        return images to trailing
    }

    private fun findThemeJson(candidates: List<JSONObject>): JSONObject? {
        fun validLight(v: JSONObject): Boolean = v.obj("light") != null &&
            (!v.str("name").isNullOrBlank() || !v.obj("light")?.str("primaryColor").isNullOrBlank())
        return candidates.firstOrNull { validLight(it) && it.obj("dark") != null } ?: candidates.firstOrNull { validLight(it) }
    }

    fun isTruthyField(v: Any?): Boolean = when (v) {
        null, JSONObject.NULL -> false
        is String -> v.isNotEmpty() && v != "null"
        is JSONObject -> v.length() > 0
        is JSONArray -> v.length() > 0
        is Boolean -> v
        is Number -> v.toDouble() != 0.0
        else -> true
    }

    fun scanPlain(bytes: ByteArray): PlainScan {
        if (!isPrivateRed(bytes)) throw UnsupportedThemeException("不是 RED 10 私有加密主题包（缺少 RED 0x10 魔数）")
        val headerLength = be32(bytes, 4).toInt()
        val headerStart = 8
        val headerEnd = headerStart + headerLength
        if (headerLength < 2 || headerEnd > bytes.size) throw UnsupportedThemeException("RED 10 头部长度字段无效")
        val header = try {
            JSONObject(String(bytes, headerStart, headerLength, StandardCharsets.UTF_8))
        } catch (_: Exception) {
            throw UnsupportedThemeException("RED 10 头部 JSON 无法解析")
        }
        val manifestLength = header.optLong("manifestLength", 0L)
        val resourceStartLong = headerEnd.toLong() + manifestLength
        if (manifestLength < 0 || resourceStartLong > Int.MAX_VALUE) throw UnsupportedThemeException("RED 10 清单长度异常")
        val resourceStart = resourceStartLong.toInt()
        if (resourceStart >= bytes.size) throw UnsupportedThemeException("RED 10 不包含可提取的明文资源区")

        val (images, trailing) = scanResources(bytes.copyOfRange(resourceStart, bytes.size))
        val candidates = ArrayList<JSONObject>()
        candidates.addAll(trailing)
        images.forEach { candidates.addAll(it.metadata) }
        val theme = findThemeJson(candidates)
        val schema = candidates.firstOrNull { isTruthyField(it.opt("layoutConfig")) && isTruthyField(it.opt("backgroundImageUrl")) }
        val splashMeta = candidates.firstOrNull {
            isTruthyField(it.opt("assetId")) && it.str("assetType") == "image" &&
                (it.has("exitStrategy") || (it.has("fixedDurationMs") && !it.isNull("fixedDurationMs")))
        }
        return PlainScan(header, headerStart, headerEnd, resourceStart, images, trailing, candidates, theme, schema, splashMeta)
    }

    private fun iconLike(img: PrivateImage): Boolean {
        if (img.width <= 0 || img.height <= 0) return false
        val ratio = img.width.toDouble() / maxOf(1, img.height)
        return img.width >= 128 && img.height >= 128 && img.width <= 1536 && img.height <= 1536 && ratio >= 0.75 && ratio <= 1.25
    }

    private class NavbarMapping(val images: List<PrivateImage>, val splitAt: Int, val confidence: Boolean)

    private fun chooseNavbarAssets(images: List<PrivateImage>): NavbarMapping? {
        val runs = ArrayList<List<PrivateImage>>()
        val current = ArrayList<PrivateImage>()
        for (img in images) {
            if (iconLike(img)) current.add(img)
            else if (current.isNotEmpty()) { runs.add(ArrayList(current)); current.clear() }
        }
        if (current.isNotEmpty()) runs.add(current)
        val best = runs.maxByOrNull { it.size } ?: return null
        if (best.size < 12) return null
        var splitAt = 6
        for (index in 0 until minOf(best.size, 12)) {
            val hasNameOnly = best[index].metadata.any { !it.str("name").isNullOrBlank() && it.str("assetId").isNullOrBlank() }
            if (hasNameOnly && index in 4..8) { splitAt = index + 1; break }
        }
        if (best.size < splitAt + 6) return null
        return NavbarMapping(best.subList(0, splitAt + 6), splitAt, best.size == 12)
    }

    private fun imageIndexMap(images: List<PrivateImage>): Map<String, PrivateImage> {
        val map = HashMap<String, PrivateImage>()
        for (img in images) {
            val values = listOf(img.md5, img.sha256, "${img.md5}.${img.extension}", "${img.sha256}.${img.extension}")
            for (v in values) map[v.uppercase()] = img
        }
        return map
    }

    private fun byId(index: Map<String, PrivateImage>, id: String?): PrivateImage? {
        if (id.isNullOrBlank()) return null
        val raw = id.trim().trim('\'', '"')
        val base = raw.substringAfterLast('/')
        val noExt = base.replace(Regex("""\.[a-z0-9]+$""", RegexOption.IGNORE_CASE), "")
        val keys = listOf(raw, base, noExt).flatMap { listOf(it, it.uppercase()) }
        return keys.firstNotNullOfOrNull { index[it] }
    }

    private val ICON_NAMES = listOf("home", "bookshelf", "feature", "statistics", "notes", "settings")

    fun reconstructPlain(bytes: ByteArray, mapping: PrivateMapping? = null): Reconstructed {
        val scan = scanPlain(bytes)
        val theme = scan.theme ?: throw UnsupportedThemeException(
            "RED 10 资源区里没有找到明文 theme 配色 JSON（可能整段清单也被加密）。可在高级选项填入 RED 密钥（redKey）尝试完整解密"
        )
        val zip = LinkedHashMap<String, ByteArray>()
        val warnings = ArrayList<String>()
        val roles = MutableList(scan.images.size) { "unmatched" }
        zip["theme.json"] = theme.toString().toByteArray(StandardCharsets.UTF_8)

        val imgIndex = imageIndexMap(scan.images)
        fun findImg(id: String?) = byId(imgIndex, id)
        fun setRole(img: PrivateImage?, role: String) {
            if (img != null) {
                val cur = roles.getOrNull(img.index) ?: ""
                if (cur == "unmatched" || cur == "cover" || role == "splash" || role.startsWith("private")) roles[img.index] = role
            }
        }
        fun putImage(path: String, id: String?, role: String): PrivateImage? {
            val img = findImg(id)
            if (img != null) { zip[path] = img.bytes; setRole(img, role) }
            return img
        }

        val schema = scan.schema
        for (isNight in listOf(false, true)) {
            val mode = if (isNight) "dark" else "light"
            val source = theme.obj(mode) ?: continue
            putImage("$mode/theme_bg.img", source.str("backgroundImage"), "$mode.themeBackground")
            putImage("$mode/card_bg.img", source.str("cardBackgroundImage"), "$mode.cardBackground")
            val rsId = source.str("readerColorSchemaId")
            if (!rsId.isNullOrBlank() && schema != null) {
                val base = "reader_schema/$rsId"
                zip["$base/schema.json"] = schema.toString().toByteArray(StandardCharsets.UTF_8)
                putImage("$base/bg.img", schema.str("backgroundImageUrl"), "$mode.readerBackground")
            }
        }

        val light = theme.obj("light") ?: JSONObject()
        val navbarId = light.str("navbarPackId")
        val navbarMapping = if (!navbarId.isNullOrBlank()) chooseNavbarAssets(scan.images) else null
        if (!navbarId.isNullOrBlank()) {
            val navBase = "navbar_pack/$navbarId"
            zip["$navBase/meta.json"] = JSONObject().put("name", theme.str("name") ?: "Reeden Navigation").put("id", navbarId).toString().toByteArray(StandardCharsets.UTF_8)
            if (navbarMapping != null) {
                ICON_NAMES.forEachIndexed { index, name ->
                    val normal = navbarMapping.images.getOrNull(index)
                    val selected = navbarMapping.images.getOrNull(navbarMapping.splitAt + index)
                    if (normal != null) { zip["$navBase/${name}_normal.${normal.extension}"] = normal.bytes; setRole(normal, "navbar.$name.normal") }
                    if (selected != null) { zip["$navBase/${name}_selected.${selected.extension}"] = selected.bytes; setRole(selected, "navbar.$name.selected") }
                }
                if (!navbarMapping.confidence) {
                    warnings.add("底栏图标资源已按连续小图组恢复，但该加密包资源数量不是标准 12 张，请检查图标顺序")
                }
            } else {
                warnings.add("加密主题声明了底栏图标包，但明文资源区未找到完整 6 普通 + 6 选中的图标组；可用「手动指定图片映射」选择图标")
            }
        }

        val coverId = light.str("coverGalleryId")
        val usedMd5 = HashSet<String>()
        fun markUsed(img: PrivateImage?) { if (img != null) { usedMd5.add(img.md5); usedMd5.add(img.sha256) } }
        roles.forEachIndexed { i, r -> if (r.startsWith("navbar.")) markUsed(scan.images[i]) }
        for (m in listOf("light", "dark")) {
            val s = theme.obj(m) ?: continue
            findImg(s.str("backgroundImage"))?.let { markUsed(it); setRole(it, "$m.referenced") }
            findImg(s.str("cardBackgroundImage"))?.let { markUsed(it); setRole(it, "$m.referenced") }
        }
        if (schema != null) findImg(schema.str("backgroundImageUrl"))?.let { markUsed(it); setRole(it, "reader.referenced") }
        val splashMeta = scan.splashMeta
        if (splashMeta?.str("assetId") != null) findImg(splashMeta.str("assetId"))?.let { markUsed(it); setRole(it, "splash.referenced") }

        if (!coverId.isNullOrBlank()) {
            val coverBase = "cover_gallery/$coverId"
            // 不按尺寸过滤封面候选：保留剩余所有未被引用图片
            val covers = scan.images.filter { it.md5 !in usedMd5 && it.sha256 !in usedMd5 }
            zip["$coverBase/meta.json"] = JSONObject().put("name", theme.str("name") ?: "Reeden Cover Gallery").put("id", coverId).toString().toByteArray(StandardCharsets.UTF_8)
            covers.forEachIndexed { index, item ->
                val label = String.format("%02d", index + 1)
                zip["$coverBase/cover_$label.${item.extension}"] = item.bytes
                setRole(item, "cover.$label")
            }
            if (covers.isEmpty()) warnings.add("加密主题声明了封面图库，但未找到可对应的剩余图片资源")
        }

        val splashId = light.str("customSplashId")
        val splash = splashMeta?.let { findImg(it.str("assetId")) }
        if (!splashId.isNullOrBlank() && splash != null && splashMeta != null) {
            val base = "custom_splash/$splashId"
            setRole(splash, "splash")
            val meta = JSONObject(splashMeta.toString())
            meta.put("assetId", meta.str("assetId").orEmpty().replace(Regex("""\.[a-z0-9]+$""", RegexOption.IGNORE_CASE), "") + "." + splash.extension)
            zip["$base/asset.${splash.extension}"] = splash.bytes
            zip["$base/meta.json"] = meta.toString().toByteArray(StandardCharsets.UTF_8)
        }

        applyManualMapping(zip, mapping, scan, theme, schema, splashMeta, roles, warnings)
        return Reconstructed(zip, scan, warnings)
    }

    private fun applyManualMapping(
        zip: MutableMap<String, ByteArray>,
        mapping: PrivateMapping?,
        scan: PlainScan,
        theme: JSONObject,
        schema: JSONObject?,
        splashMeta: JSONObject?,
        roles: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        if (mapping == null) return
        val images = scan.images
        fun sel(idx: Int?): PrivateImage? = if (idx == null || idx < 0 || idx >= images.size) null else images[idx]
        fun overridePath(prefix: String, image: PrivateImage?, fixedPath: String) {
            zip.keys.filter { it.startsWith(prefix) }.toList().forEach { zip.remove(it) }
            if (image != null) zip[fixedPath] = image.bytes
        }
        if (mapping.lightBackgroundIndex != null) overridePath("light/theme_bg.", sel(mapping.lightBackgroundIndex), "light/theme_bg.img")
        if (mapping.darkBackgroundIndex != null) overridePath("dark/theme_bg.", sel(mapping.darkBackgroundIndex), "dark/theme_bg.img")
        if (mapping.lightCardBackgroundIndex != null) overridePath("light/card_bg.", sel(mapping.lightCardBackgroundIndex), "light/card_bg.img")
        if (mapping.darkCardBackgroundIndex != null) overridePath("dark/card_bg.", sel(mapping.darkCardBackgroundIndex), "dark/card_bg.img")

        val light = theme.obj("light") ?: theme
        val dark = theme.obj("dark") ?: light
        val readerSingle = mapping.readerBackgroundIndex
        for (isNight in listOf(false, true)) {
            val chosen = if (isNight) (mapping.darkReaderBackgroundIndex ?: readerSingle) else (mapping.lightReaderBackgroundIndex ?: readerSingle)
            val source = if (isNight) dark else light
            val rsId = source.str("readerColorSchemaId")
            if (chosen != null && schema != null && !rsId.isNullOrBlank()) {
                overridePath("reader_schema/$rsId/bg.", sel(chosen), "reader_schema/$rsId/bg.img")
            }
        }

        val navbarId = light.str("navbarPackId")
        if (!navbarId.isNullOrBlank() && mapping.navbar.isNotEmpty()) {
            val base = "navbar_pack/$navbarId"
            for ((key, valIdx) in mapping.navbar) {
                val dot = key.lastIndexOf('.')
                if (dot < 0) continue
                val tab = key.substring(0, dot)
                val state = key.substring(dot + 1)
                overridePath("$base/${tab}_$state.", sel(valIdx), "$base/${tab}_$state.${sel(valIdx)?.extension ?: "png"}")
            }
            val mp = "$base/meta.json"
            if (!zip.containsKey(mp)) zip[mp] = JSONObject().put("name", theme.str("name") ?: "Navbar").put("id", navbarId).toString().toByteArray(StandardCharsets.UTF_8)
        }

        val coverId = light.str("coverGalleryId")
        if (!coverId.isNullOrBlank() && mapping.coverIndices != null) {
            val base = "cover_gallery/$coverId"
            zip.keys.filter { it.startsWith("$base/cover_") }.toList().forEach { zip.remove(it) }
            val seen = HashSet<String>()
            var pos = 0
            for (idx in mapping.coverIndices) {
                val img = sel(idx) ?: continue
                if (!seen.add(img.md5)) continue
                pos++
                zip["$base/cover_${String.format("%02d", pos)}.${img.extension}"] = img.bytes
            }
        }
        val splashId = light.str("customSplashId")
        if (!splashId.isNullOrBlank() && mapping.splashIndex != null) {
            val base = "custom_splash/$splashId"
            zip.keys.filter { it.startsWith("$base/asset.") }.toList().forEach { zip.remove(it) }
            sel(mapping.splashIndex)?.let { img ->
                val meta = splashMeta?.let { JSONObject(it.toString()) } ?: JSONObject()
                meta.put("assetId", meta.str("assetId").orEmpty().replace(Regex("""\.[a-z0-9]+$""", RegexOption.IGNORE_CASE), "") + "." + img.extension)
                zip["$base/asset.${img.extension}"] = img.bytes
                zip["$base/meta.json"] = meta.toString().toByteArray(StandardCharsets.UTF_8)
            }
        }
    }

    // ---------------- redKey 完整 AES-256-GCM 清单解密 ----------------

    fun extractWatermarkTrailer(bytes: ByteArray): ByteArray {
        if (bytes.size < 52) return ByteArray(0)
        val searchFrom = maxOf(0, bytes.size - 4096)
        var pos = bytes.size - 52
        while (pos >= searchFrom) {
            var matched = true
            for (k in WM_MAGIC.indices) if (bytes[pos + k] != WM_MAGIC[k]) { matched = false; break }
            if (matched) {
                val len = be32(bytes, pos + 16).toInt()
                if (len >= 0 && pos + 20L + len + 32L == bytes.size.toLong()) {
                    val digest = MessageDigest.getInstance("SHA-256").digest(bytes.copyOfRange(pos + 20, pos + 20 + len))
                    var ok = true
                    for (i in 0 until 32) if (digest[i] != bytes[pos + 20 + len + i]) { ok = false; break }
                    if (ok) return bytes.copyOfRange(pos, bytes.size)
                }
            }
            pos--
        }
        return ByteArray(0)
    }

    /** 用 redKey（64 位 Hex 或 32 字节 Base64）完整解密 RED 10 v2 包，返回标准 .red 的内部文件映射。 */
    fun decryptWithKey(bytes: ByteArray, redKey: String): Map<String, ByteArray> {
        val raw = redKey.trim()
        val keyBytes: ByteArray = when {
            Regex("""^[a-f0-9]{64}$""", RegexOption.IGNORE_CASE).matches(raw) ->
                ByteArray(32) { i -> raw.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            Regex("""^[A-Za-z0-9+/]{43}=$""").matches(raw) -> Base64.getDecoder().decode(raw)
            else -> throw UnsupportedThemeException("RED 密钥格式不对：需要 64 位十六进制字符串或 32 字节密钥的 Base64（44 字符以 = 结尾）")
        }
        if (keyBytes.size != 32) throw UnsupportedThemeException("RED 密钥长度必须为 32 字节")
        val headerLength = be32(bytes, 4).toInt()
        val headerEnd = 8L + headerLength
        if (headerLength <= 0 || headerEnd > bytes.size) throw UnsupportedThemeException("RED 文件头损坏")

        val h = try { JSONObject(String(bytes, 8, headerLength, StandardCharsets.UTF_8)) } catch (_: Exception) {
            throw UnsupportedThemeException("RED 文件头 JSON 损坏")
        }
        if (h.optInt("version", -1) != 2 || h.str("algorithm") != "aes-256-gcm-manifest" ||
            h.str("resourceType") != "themeBundle" || h.str("payloadType") != "directory" ||
            h.str("assetMode") != "plain-sequential"
        ) {
            throw UnsupportedThemeException("仅支持 RED 10 v2 目录型主题包的 redKey 解密（不支持单独的规则文件或旧版容器）")
        }
        val manifestLength = h.optLong("manifestLength", -1L)
        val start = headerEnd + manifestLength
        val nonceText = h.str("manifestNonce").orEmpty()
        if (manifestLength < 16 || manifestLength > 8_388_608 || start > bytes.size || nonceText.length != 16) {
            throw UnsupportedThemeException("RED 清单长度或随机数无效")
        }
        val nonce = try { Base64.getDecoder().decode(nonceText) } catch (_: Exception) { ByteArray(0) }
        if (nonce.size != 12) throw UnsupportedThemeException("RED manifestNonce 不是 12 字节 IV")

        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
            cipher.doFinal(bytes, headerEnd.toInt(), manifestLength.toInt())
        } catch (_: Exception) {
            throw UnsupportedThemeException("RED 解密失败：请检查 redKey 是否正确以及文件是否完整")
        }

        val manifest = try { JSONObject(String(plain, StandardCharsets.UTF_8)) } catch (_: Exception) {
            throw UnsupportedThemeException("RED 解密后的清单不是有效 JSON")
        }
        val entriesArr = manifest.optJSONArray("entries")
        if (manifest.optInt("version", -1) != 2 || manifest.str("payloadKind") != "directory" || entriesArr == null || entriesArr.length() > 20_000) {
            throw UnsupportedThemeException("RED 资源清单结构无效")
        }

        val entryList = (0 until entriesArr.length()).mapNotNull { entriesArr.optJSONObject(it) }
            .sortedWith(compareBy({ it.optLong("offset", -1L) }, { it.optLong("length", -1L) }))
        val out = LinkedHashMap<String, ByteArray>()
        val seen = HashSet<String>()
        var cursor = 0L
        for (entry in entryList) {
            val path = entry.str("path") ?: throw UnsupportedThemeException("RED 清单条目缺少 path")
            val parts = path.split('/')
            val badPath = path.contains('\\') || path.contains(':') || path.any { it.code in 0..31 } ||
                parts.any { it.isEmpty() || it == ".." || it == "." || it == "__proto__" } || !seen.add(path)
            if (badPath) throw UnsupportedThemeException("RED 清单包含不安全或重复的资源路径：$path")
            val off = entry.optLong("offset", -1L)
            val len = entry.optLong("length", -1L)
            if (off != cursor || len < 0 || start + cursor + len > bytes.size) {
                throw UnsupportedThemeException("RED 资源偏移或长度不连续：$path")
            }
            val data = bytes.copyOfRange((start + cursor).toInt(), (start + cursor + len).toInt())
            val digestHex = sha256Hex(data).lowercase()
            if (!digestHex.equals(entry.str("sha256"), ignoreCase = true)) {
                throw UnsupportedThemeException("RED 资源完整性校验失败（SHA-256 不匹配）：$path")
            }
            out[path] = data
            cursor += len
        }
        if (!out.containsKey("theme.json")) throw UnsupportedThemeException("RED 解密清单里没有 theme.json，可能不是主题包")

        // 尾部水印校验（有则必须是合法的 THEMESHARE-WM-V1）
        val trailerStart = start + cursor
        if (bytes.size > trailerStart) {
            val trailer = bytes.copyOfRange(trailerStart.toInt(), bytes.size)
            if (trailer.size < 52 || String(trailer, 0, 16, StandardCharsets.US_ASCII) != "THEMESHARE-WM-V1" ||
                be32(trailer, 16).toLong() != trailer.size - 52L
            ) {
                throw UnsupportedThemeException("RED 尾部标记无效或文件被截断")
            }
            val payload = trailer.copyOfRange(20, trailer.size - 32)
            val digest = MessageDigest.getInstance("SHA-256").digest(payload)
            for (i in 0 until 32) {
                if (digest[i] != trailer[trailer.size - 32 + i]) throw UnsupportedThemeException("RED 尾部水印校验失败")
            }
        }
        return out
    }

    /** 用 redKey 解密并直接导出标准 `RED\x04` .red 字节（即 RED10 → 普通 Reeden 包）。 */
    fun decryptToStandardRed(bytes: ByteArray, redKey: String): Pair<ByteArray, ByteArray> {
        val entries = decryptWithKey(bytes, redKey)
        // theme.json 放第一位
        val ordered = LinkedHashMap<String, ByteArray>()
        ordered["theme.json"] = entries.getValue("theme.json")
        for ((k, v) in entries) if (k != "theme.json") ordered[k] = v
        val zipBytes = ZipUtils.zip(ordered)
        val trailer = extractWatermarkTrailer(bytes)
        val out = ByteArrayOutputStream()
        out.write(ReedenCodec.RED4_HEADER)
        out.write(zipBytes)
        out.write(trailer)
        return out.toByteArray() to trailer
    }

    fun decode(
        fileName: String,
        bytes: ByteArray,
        fallbackName: String,
        ctx: DecodeContext,
        redKey: String? = null,
        mapping: PrivateMapping? = null,
    ): List<UnifiedTheme> {
        if (!redKey.isNullOrBlank()) {
            val entries = try {
                decryptWithKey(bytes, redKey)
            } catch (e: UnsupportedThemeException) {
                throw e
            }
            val themes = ReedenCodec.decodeZip(entries, fallbackName, ctx)
            if (themes.isEmpty()) throw UnsupportedThemeException("RED 10 解密成功，但清单内 theme.json 不是可识别的 Reeden 主题")
            return themes.map { t ->
                t.copy(notes = listOf("已使用 redKey 完整解密 RED 10 加密清单（AES-256-GCM），全部资源经 SHA-256 校验后无损解析") + t.notes)
            }
        }

        val built = reconstructPlain(bytes, mapping)
        val themes = ReedenCodec.decodeZip(built.entries, fallbackName, ctx)
        if (themes.isEmpty()) throw UnsupportedThemeException("从 RED 10 明文资源区重建了包结构，但未找到可识别的 theme.json")
        val sharedNote = buildString {
            append("这是 RED 10 私有加密包：已利用其未加密的图片资源区与明文 JSON 重建标准 Reeden 主题")
            append("（提取到 ${built.scan.images.size} 张图片资源）")
            if (mapping == null) append("；若底栏/封面归类不准，可在导入或详情页用「手动映射图片」指定")
        }
        return themes.map { t -> t.copy(notes = (listOf(sharedNote) + built.warnings + t.notes).distinct()) }
    }
}
