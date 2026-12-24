package com.yuemei.themebridge.word

import com.yuemei.themebridge.format.ZipUtils
import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.net.LinkParser

/**
 * 从 Word 文档（.docx / .doc）里提取网盘分享链接与提取码。
 *
 * 纯 Kotlin，无 Android 依赖，可直接在 JVM 单测里跑：
 * - .docx：解压后解析 word/document.xml（以及页眉页脚/脚注/批注），
 *   同时收集可见文字和隐藏文字（`<w:vanish/>`、白色/同背景色、白色高亮）。
 * - .doc：OLE 二进制，用 UTF-16LE 与 ASCII 字符串启发式提取（尽力而为）。
 * - 链接归一化：支持链接中间插汉字/空格（如 `pan.baidu.com/s/1abc中文def`）、
 *   缺少 `https://` 前缀的链接；提取码支持「提 取 码：a 1 2 3」这类插空格写法。
 * - 结果按最终 URL 去重，保留来源文档名与原文片段。
 */
object WordLinkExtractor {

    private val OLE_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(),
    )

    // 常见网盘域名（按主机名定位，允许前面带 http(s):// 或子域前缀）
    private val DOMAIN_REGEX = Regex(
        "(?:https?://)?(?:[a-z0-9-]+\\.)*(?:" +
            "pan\\.baidu\\.com|yun\\.baidu\\.com|pan\\.quark\\.cn|pan\\.uc\\.cn|pan\\.xunlei\\.com|" +
            "aliyundrive\\.com|alipan\\.com|cloud\\.189\\.cn|caiyun\\.139\\.com|yun\\.139\\.com|" +
            "115\\.com|115cdn\\.com|anxia\\.com|" +
            "123pan\\.com|123684\\.com|123865\\.com|123912\\.com|123pan\\.cn|" +
            "lanzou[a-z0-9]*\\.(?:com|cn)|lanzn\\.com|lanzxp\\.com|lanpv\\.com|lanpw\\.com|ilanzou\\.com|" +
            "feijipan\\.com|feijix\\.com" +
            ")",
        RegexOption.IGNORE_CASE,
    )

    // 提取码关键词：允许关键词本身被空格拆开（"提 取 码"）
    private val PWD_KEYWORD_REGEX = Regex(
        "(?:提\\s*取\\s*码|提\\s*取\\s*碼|访\\s*问\\s*码|訪\\s*問\\s*碼|密\\s*码|密\\s*碼|口\\s*令|" +
            "分\\s*享\\s*码|分\\s*享\\s*碼|解\\s*压\\s*码|解\\s*壓\\s*碼|pwd|passcode|password|access\\s*code)",
        RegexOption.IGNORE_CASE,
    )

    // 链接后面遇到这些中文词，说明已经进入下一段说明文字，停止收集
    private val STOP_KEYWORDS = listOf(
        "提取码", "提取碼", "访问码", "訪問碼", "密码", "密碼", "口令", "分享码", "分享碼",
        "解压码", "解壓碼", "链接", "連結", "复制", "複製", "点击", "點擊", "来自", "來自",
        "打开", "打開", "下载", "下載", "提取", "地址", "网址", "網址", "分享", "推荐", "推薦",
        "保存", "收藏", "备用", "備用", "解压", "解壓",
    )

    private val STOP_PUNCT = setOf(
        '，', '。', '；', '！', '？', '、', '（', '）', '【', '】', '《', '》',
        '「', '」', '『', '』', '“', '”', '‘', '’', '：', '·', '—', '…',
        ',', ';', '!', ')', ']', '}', '>', '<', '"', '|', '\\', '^', '`', '{', '(', '\'', '“',
    )

    // ------------------------------------------------------------------ 入口

    /** 解析一个 Word 文档（自动识别 .docx / .doc / 纯文本）。 */
    fun extract(docName: String, bytes: ByteArray): WordExtractResult {
        val name = docName.ifBlank { "未命名文档" }
        if (bytes.isEmpty()) {
            return WordExtractResult(name, "unknown", emptyList(), listOf("文档是空的"))
        }
        return try {
            when {
                ZipUtils.isZip(bytes) -> extractDocx(name, bytes)
                isOle(bytes) -> extractDoc(name, bytes)
                else -> {
                    // 有些文件被改了后缀：先尝试按 docx 解压，不行再按纯文本处理
                    val entries = runCatching { ZipUtils.unzip(bytes) }.getOrNull()
                    if (entries != null && entries.containsKey("word/document.xml")) extractDocx(name, bytes)
                    else extractPlainText(name, bytes)
                }
            }
        } catch (e: Exception) {
            WordExtractResult(
                name, "unknown", emptyList(),
                listOf("解析文档失败：" + (e.message?.takeIf { it.isNotBlank() } ?: "格式无法识别")),
            )
        }
    }

    // ------------------------------------------------------------------ .docx

    fun extractDocx(docName: String, bytes: ByteArray): WordExtractResult {
        val entries = try {
            ZipUtils.unzip(bytes)
        } catch (e: Exception) {
            return WordExtractResult(
                docName, "docx", emptyList(),
                listOf("无法解压 Word 文档：" + (e.message?.takeIf { it.isNotBlank() } ?: "压缩包损坏")),
            )
        }
        if (!entries.containsKey("word/document.xml")) {
            return WordExtractResult(docName, "docx", emptyList(), listOf("文档里没有正文（不是有效的 .docx）"))
        }
        val names = ArrayList<String>()
        names.add("word/document.xml")
        names.addAll(
            entries.keys.filter {
                it.startsWith("word/header") || it.startsWith("word/footer") ||
                    it == "word/footnotes.xml" || it == "word/endnotes.xml" || it == "word/comments.xml"
            }.sorted()
        )
        val visible = StringBuilder()
        val hidden = StringBuilder()
        val full = StringBuilder()
        for (partName in names) {
            val data = entries[partName] ?: continue
            val part = parseDocxXml(decodeXmlBytes(data))
            if (part.full.isBlank() && part.visible.isBlank() && part.hidden.isBlank()) continue
            if (visible.isNotEmpty() || hidden.isNotEmpty() || full.isNotEmpty()) {
                visible.append('\n'); hidden.append('\n'); full.append('\n')
            }
            visible.append(part.visible)
            hidden.append(part.hidden)
            full.append(part.full)
        }
        return buildResult(docName, DocText(visible.toString(), hidden.toString(), full.toString(), "docx"), ArrayList())
    }

    internal data class DocText(
        val visible: String,
        val hidden: String,
        val full: String,
        val format: String,
    )

    private fun decodeXmlBytes(data: ByteArray): String {
        if (data.size >= 2) {
            if (data[0] == 0xFF.toByte() && data[1] == 0xFE.toByte()) {
                return String(data, 2, data.size - 2, Charsets.UTF_16LE)
            }
            if (data[0] == 0xFE.toByte() && data[1] == 0xFF.toByte()) {
                return String(data, 2, data.size - 2, Charsets.UTF_16BE)
            }
        }
        if (data.size >= 3 && data[0] == 0xEF.toByte() && data[1] == 0xBB.toByte() && data[2] == 0xBF.toByte()) {
            return String(data, 3, data.size - 3, Charsets.UTF_8)
        }
        return String(data, Charsets.UTF_8)
    }

    private val TAG_REGEX = Regex("""<(/?)([A-Za-z0-9_:.-]+)((?:"[^"]*"|'[^']*'|[^>"'])*?)(/?)>""")
    private val ATTR_REGEX = Regex("""([A-Za-z0-9_:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")

    /**
     * 解析一个 WordprocessingML 片段，得到可见文字、隐藏文字和完整文字。
     * 隐藏文字判定：`<w:vanish/>`、`<w:specVanish/>`、白色/近白色字体、白色高亮/底纹。
     */
    internal fun parseDocxXml(xml: String): DocText {
        val visible = StringBuilder()
        val hidden = StringBuilder()
        val full = StringBuilder()
        var vanish = false
        var colorHidden = false
        var highlightHidden = false
        var inRPr = false

        fun isHiddenRun() = vanish || colorHidden || highlightHidden
        fun appendText(t: String) {
            if (t.isEmpty()) return
            if (isHiddenRun()) hidden.append(t) else visible.append(t)
            full.append(t)
        }
        fun resetRun() {
            vanish = false
            colorHidden = false
            highlightHidden = false
        }
        fun newParagraph() {
            visible.append('\n')
            hidden.append('\n')
            full.append('\n')
            resetRun()
        }

        var i = 0
        while (i < xml.length) {
            val m = TAG_REGEX.find(xml, i) ?: break
            i = m.range.last + 1
            val closing = m.groupValues[1] == "/"
            val name = m.groupValues[2].lowercase()
            val attrs = m.groupValues[3]
            val selfClosing = m.groupValues[4] == "/"

            if (closing) {
                when (name) {
                    "w:p" -> newParagraph()
                    "w:rpr" -> inRPr = false
                }
                continue
            }

            when (name) {
                "w:p" -> {
                    resetRun()
                    inRPr = false
                }
                "w:r" -> {
                    resetRun()
                    inRPr = false
                }
                "w:rpr" -> {
                    inRPr = true
                    resetRun()
                }
                "w:vanish", "w:specvanish" -> if (inRPr) {
                    val v = attrVal(attrs, "w:val")
                    if (v == null || !isFalseValue(v)) vanish = true
                }
                "w:color" -> if (inRPr) {
                    val v = attrVal(attrs, "w:val")
                    if (v != null && isWhiteishColor(v)) colorHidden = true
                }
                "w:highlight" -> if (inRPr) {
                    val v = attrVal(attrs, "w:val")
                    if (v != null && isWhiteishColor(v)) highlightHidden = true
                }
                "w:shd" -> if (inRPr) {
                    val v = attrVal(attrs, "w:fill")
                    if (v != null && isWhiteishColor(v)) highlightHidden = true
                }
                "w:t" -> {
                    if (!selfClosing) {
                        val close = xml.indexOf("</w:t>", i)
                        if (close >= 0) {
                            appendText(unescapeXml(xml.substring(i, close)))
                            i = close + "</w:t>".length
                        }
                    }
                }
                "w:deltext" -> {
                    if (!selfClosing) {
                        val close = xml.indexOf("</w:delText>", i)
                        if (close >= 0) {
                            val t = unescapeXml(xml.substring(i, close))
                            hidden.append(t)
                            full.append(t)
                            i = close + "</w:delText>".length
                        }
                    }
                }
                "w:tab" -> appendText("\t")
                "w:br", "w:cr" -> appendText("\n")
            }
        }
        return DocText(visible.toString(), hidden.toString(), full.toString(), "docx")
    }

    private fun attrVal(attrs: String, key: String): String? {
        for (m in ATTR_REGEX.findAll(attrs)) {
            if (m.groupValues[1].equals(key, ignoreCase = true)) {
                return m.groupValues[2].ifEmpty { m.groupValues[3] }
            }
        }
        return null
    }

    private fun isFalseValue(v: String): Boolean {
        val s = v.trim().lowercase()
        return s == "0" || s == "false" || s == "off" || s == "none"
    }

    /** 判断颜色是不是白色/接近白色（同背景色隐藏文字的常见做法）。 */
    private fun isWhiteishColor(v: String): Boolean {
        var s = v.trim().removePrefix("#").uppercase()
        if (s == "WHITE") return true
        if (s.length == 8) s = s.substring(2) // AARRGGBB
        if (s.length == 3) s = s.map { "$it$it" }.joinToString("")
        if (s.length != 6 || !s.all { it in '0'..'9' || it in 'A'..'F' }) return false
        val r = s.substring(0, 2).toInt(16)
        val g = s.substring(2, 4).toInt(16)
        val b = s.substring(4, 6).toInt(16)
        return r >= 0xF0 && g >= 0xF0 && b >= 0xF0
    }

    internal fun unescapeXml(s: String): String {
        if (!s.contains('&')) return s
        var out = s
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
        out = Regex("""&#x([0-9a-fA-F]+);""").replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull(16) ?: return@replace m.value
            if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        out = Regex("""&#([0-9]+);""").replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        return out.replace("&amp;", "&")
    }

    // ------------------------------------------------------------------ .doc

    private fun isOle(bytes: ByteArray): Boolean {
        if (bytes.size < OLE_MAGIC.size) return false
        for (i in OLE_MAGIC.indices) if (bytes[i] != OLE_MAGIC[i]) return false
        return true
    }

    fun extractDoc(docName: String, bytes: ByteArray): WordExtractResult {
        val text = extractBinaryStrings(bytes)
        val warnings = ArrayList<String>()
        warnings.add("旧版 .doc 只能尽力提取；如果缺少链接，请用 WPS 另存为 .docx 后再试")
        return buildResult(docName, DocText("", "", text, "doc"), warnings)
    }

    /** 从 OLE 二进制里按 UTF-16LE 与 ASCII 扫描可读字符串（启发式，尽力而为）。 */
    internal fun extractBinaryStrings(bytes: ByteArray): String {
        val limit = minOf(bytes.size, 16 * 1024 * 1024)
        val out = StringBuilder()
        // UTF-16LE（偏移 0 和 1 都试一遍，兼容未按 2 字节对齐的流）
        for (offset in 0..1) {
            val sb = StringBuilder()
            var i = offset
            while (i + 1 < limit) {
                val code = (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
                if (isTextChar(code)) {
                    sb.append(code.toChar())
                } else {
                    if (sb.length >= 4) out.append(sb).append('\n')
                    sb.setLength(0)
                }
                i += 2
            }
            if (sb.length >= 4) out.append(sb).append('\n')
        }
        // ASCII 可打印字符
        val sb = StringBuilder()
        var i = 0
        while (i < limit) {
            val b = bytes[i].toInt() and 0xFF
            if (b in 0x20..0x7E || b == 0x09) {
                sb.append(b.toChar())
            } else {
                if (sb.length >= 4) out.append(sb).append('\n')
                sb.setLength(0)
            }
            i++
        }
        if (sb.length >= 4) out.append(sb).append('\n')
        return out.toString()
    }

    private fun isTextChar(code: Int): Boolean {
        if (code == 0x09 || code == 0x0A || code == 0x0D) return true
        if (code in 0x20..0x7E) return true
        if (code in 0xA0..0xFF) return true
        if (code in 0x2000..0x206F) return true
        if (code in 0x3000..0x303F) return true
        if (code in 0x3400..0x4DBF) return true
        if (code in 0x4E00..0x9FFF) return true
        if (code in 0xF900..0xFAFF) return true
        if (code in 0xFF00..0xFFEF) return true
        return false
    }

    // ------------------------------------------------------------------ 纯文本兜底

    fun extractPlainText(docName: String, bytes: ByteArray): WordExtractResult {
        val text = String(bytes, Charsets.UTF_8)
        return buildResult(docName, DocText(text, "", text, "text"), ArrayList())
    }

    // ------------------------------------------------------------------ 链接 / 提取码识别

    private fun buildResult(docName: String, doc: DocText, warnings: MutableList<String>): WordExtractResult {
        val links = extractFromTexts(docName, doc.visible, doc.hidden, doc.full)
        return WordExtractResult(
            docName = docName,
            format = doc.format,
            links = links,
            warnings = warnings,
            visibleChars = doc.visible.length,
            hiddenChars = doc.hidden.length,
        )
    }

    /** 从一段纯文本里提取（便于单测与复用）。 */
    fun extractFromText(docName: String, text: String): List<WordLink> =
        extractFromTexts(docName, text, "", text)

    internal fun extractFromTexts(docName: String, visible: String, hidden: String, full: String): List<WordLink> {
        val hiddenPasswords = if (hidden.isNotBlank()) findPasswords(hidden) else emptyList()
        val visiblePasswords = if (visible.isNotBlank()) findPasswords(visible) else emptyList()
        val sources = ArrayList<Source>()
        if (visible.isNotBlank()) sources.add(Source(visible, false, visiblePasswords))
        if (hidden.isNotBlank()) sources.add(Source(hidden, true, hiddenPasswords))
        if (full.isNotBlank() && full != visible && full != hidden) {
            sources.add(Source(full, false, findPasswords(full)))
        }

        val result = LinkedHashMap<String, WordLink>()
        for (src in sources) {
            for (hit in findLinks(src.text)) {
                val key = dedupeKey(hit.url)
                val existing = result[key]
                if (existing != null) {
                    if (existing.password == null && hit.password != null) {
                        result[key] = existing.copy(password = hit.password)
                    }
                    continue
                }
                val classified = runCatching { LinkParser.classify(hit.url) }.getOrNull() ?: continue
                val isUseful = LinkParser.isNetdisk(classified.kind) ||
                    classified.kind == LinkKind.DIRECT_FILE || classified.kind == LinkKind.LEGADO_SCHEME
                if (!isUseful) continue
                val pwd = LinkParser.passwordFromUrl(classified.url)
                    ?: choosePassword(src, hit, hiddenPasswords, visiblePasswords)
                result[key] = WordLink(
                    url = classified.url,
                    password = pwd,
                    kind = classified.kind,
                    title = classified.title,
                    hint = classified.hint + "（来自 Word 文档：$docName）",
                    docName = docName,
                    snippet = hit.snippet,
                    fromHidden = src.hidden,
                )
            }
        }
        return result.values.toList()
    }

    private data class Source(
        val text: String,
        val hidden: Boolean,
        val passwords: List<PasswordHit>,
    )

    private data class LinkHit(
        val url: String,
        val endIndex: Int,
        val snippet: String,
        val password: String? = null,
    )

    internal data class PasswordHit(val index: Int, val code: String)

    private fun choosePassword(
        src: Source,
        hit: LinkHit,
        hiddenPasswords: List<PasswordHit>,
        visiblePasswords: List<PasswordHit>,
    ): String? {
        // 1. 隐藏文字里的提取码优先
        if (src.hidden) {
            val near = hiddenPasswords.firstOrNull { it.index >= hit.endIndex - 4 && it.index - hit.endIndex <= 240 }
            if (near != null) return near.code
            hiddenPasswords.firstOrNull()?.let { return it.code }
        } else {
            hiddenPasswords.firstOrNull()?.let { return it.code }
        }
        // 2. 同文本里离链接最近的提取码
        val near = src.passwords.firstOrNull { it.index >= hit.endIndex - 4 && it.index - hit.endIndex <= 240 }
        if (near != null) return near.code
        src.passwords.firstOrNull()?.let { return it.code }
        // 3. 可见文字兜底
        return visiblePasswords.firstOrNull()?.code
    }

    /** 按最终 URL 归一化后的 key 去重（忽略 http/https 与主机名大小写、末尾斜杠）。 */
    fun dedupeKey(url: String): String {
        val noScheme = url.substringAfter("://", url)
        val host = noScheme.substringBefore('/').lowercase()
        val rest = noScheme.substringAfter('/', "").trimEnd('/')
        return if (rest.isEmpty()) host else "$host/$rest"
    }

    private fun findLinks(text: String): List<LinkHit> {
        val hits = LinkedHashMap<String, LinkHit>()

        fun add(url: String, endIndex: Int, snippetIndex: Int) {
            val key = dedupeKey(url)
            if (!hits.containsKey(key)) {
                hits[key] = LinkHit(url, endIndex, snippetAt(text, snippetIndex))
            }
        }

        // 1) 复用 LinkParser.extract()：处理正常带协议链接与 legado://
        val parsed = runCatching { LinkParser.extract(text) }.getOrDefault(emptyList())
        for (l in parsed) {
            val raw = l.url
            val at = text.indexOf(raw)
            val normalized = cleanLink(raw)
            if (normalized != null) {
                if (at >= 0) add(normalized, at + raw.length, at)
                else add(normalized, 0, 0)
            }
        }

        // 2) 扫描常见网盘域名前缀，处理缺协议 / 中间插汉字 / 插空格
        var from = 0
        while (from < text.length) {
            val m = DOMAIN_REGEX.find(text, from) ?: break
            val start = m.range.first
            val collected = collectUrl(text, start)
            from = maxOf(m.range.last + 1, collected.second)
            val normalized = normalizeLink(collected.first)
            if (normalized != null) add(normalized, collected.second, start)
        }
        return hits.values.toList()
    }

    /**
     * 从 start 开始向后收集链接字符：
     * - 跳过中文（CJK）与空白（作者插字/插空格）；
     * - 遇到句末标点、换行、或「提取码/密码/复制」等关键词立即停止；
     * - 只保留 URL 合法 ASCII 字符。
     */
    private fun collectUrl(text: String, start: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = start
        var skippedCjk = false
        while (i < text.length) {
            val c = text[i]
            if (c == '\n' || c == '\r') break
            if (c in STOP_PUNCT) break
            if (c.isWhitespace()) {
                i++
                continue
            }
            if (isCjk(c)) {
                if (startsStopKeyword(text, i)) break
                skippedCjk = true
                i++
                continue
            }
            if (c.code > 0x7E) break
            // 跳过一段汉字后遇到冒号/等号，通常是“提取码:”之类的新字段
            if (skippedCjk && (c == ':' || c == '=')) break
            if (!isUrlChar(c)) break
            sb.append(c)
            skippedCjk = false
            i++
        }
        return sb.toString() to i
    }

    private fun startsStopKeyword(text: String, index: Int): Boolean {
        val sb = StringBuilder()
        var j = index
        while (j < text.length && sb.length < 4) {
            val ch = text[j]
            if (!ch.isWhitespace()) sb.append(ch)
            j++
        }
        val s = sb.toString()
        return STOP_KEYWORDS.any { s.startsWith(it) }
    }

    private fun isCjk(c: Char): Boolean {
        val code = c.code
        return code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF ||
            code in 0xF900..0xFAFF || code in 0x20000..0x2A6DF
    }

    private fun isUrlChar(c: Char): Boolean {
        if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9') return true
        return c in "-._~:/?#@!$&*+,;=%"
    }

    /** LinkParser 取到的链接可能夹着汉字，交给域名收集逻辑重新拼一遍。 */
    private fun cleanLink(raw: String): String? {
        val m = DOMAIN_REGEX.find(raw) ?: return normalizeLink(raw)
        val collected = collectUrl(raw, m.range.first).first
        return normalizeLink(collected)
    }

    private fun normalizeLink(raw: String): String? {
        var u = raw.trim()
        if (u.isEmpty()) return null
        if (u.startsWith("legado://", ignoreCase = true)) return u
        // 去掉末尾的句读
        u = u.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')
        if (u.isEmpty()) return null
        if (!u.contains("://")) u = "https://$u"
        val afterScheme = u.substringAfter("://")
        val slash = afterScheme.indexOf('/')
        if (slash <= 0 || slash >= afterScheme.length - 1) return null
        // 必须能识别出常见网盘主机（避免把普通网页误收进来）
        val host = afterScheme.substringBefore('/').lowercase()
        if (!isKnownNetdiskHost(host)) return null
        return u
    }

    private fun isKnownNetdiskHost(host: String): Boolean {
        val h = host.removePrefix("www.")
        val domains = listOf(
            "pan.baidu.com", "yun.baidu.com", "pan.quark.cn", "pan.uc.cn", "pan.xunlei.com",
            "aliyundrive.com", "alipan.com", "cloud.189.cn", "caiyun.139.com", "yun.139.com",
            "115.com", "115cdn.com", "anxia.com",
            "123pan.com", "123684.com", "123865.com", "123912.com", "123pan.cn",
            "lanzn.com", "lanzxp.com", "lanpv.com", "lanpw.com", "ilanzou.com",
            "feijipan.com", "feijix.com",
        )
        if (domains.any { h == it || h.endsWith(".$it") }) return true
        if (Regex("""^(?:[a-z0-9-]+\.)*lanzou[a-z0-9]*\.(?:com|cn)$""").matches(h)) return true
        return false
    }

    private fun snippetAt(text: String, index: Int): String {
        val safe = index.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (safe - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', safe).let { if (it < 0) text.length else it }
        var line = text.substring(lineStart, lineEnd).trim()
        if (line.length > 160) {
            val rel = (safe - lineStart).coerceIn(0, line.length)
            val from = (rel - 60).coerceAtLeast(0)
            val to = (from + 140).coerceAtMost(line.length)
            line = line.substring(from, to).trim()
        }
        return line
    }

    // ------------------------------------------------------------------ 提取码

    /** 找出文本里所有「关键词 + 提取码」组合（支持关键词/提取码中间插空格与汉字）。 */
    internal fun findPasswords(text: String): List<PasswordHit> {
        val out = ArrayList<PasswordHit>()
        var from = 0
        while (from < text.length) {
            val m = PWD_KEYWORD_REGEX.find(text, from) ?: break
            val after = m.range.last + 1
            // URL 查询参数里的 pwd=xxxx 交给 LinkParser.passwordFromUrl 处理，避免串到别的链接上
            val keyword = m.value.lowercase().filterNot { it.isWhitespace() }
            val prev = text.getOrNull(m.range.first - 1)
            val isQueryParam = (keyword == "pwd" || keyword == "password" || keyword == "passcode") &&
                (prev == '?' || prev == '&')
            val hit = if (isQueryParam) null else readCodeAfter(text, after)
            if (hit != null) {
                out.add(PasswordHit(m.range.first, hit.first))
                from = maxOf(after, hit.second)
            } else {
                from = after
            }
        }
        return out
    }

    private fun readCodeAfter(text: String, startIndex: Int): Pair<String, Int>? {
        var i = startIndex
        var skipped = 0
        var skippedCjk = 0
        // 先跳过关键词与提取码之间的冒号/等号/空格/少量汉字（如“提取码为：”）
        while (i < text.length) {
            val c = text[i]
            if (c == '\n' || c == '\r') return null
            if (isAsciiAlnum(c)) break
            if (c.isWhitespace() || c in ":：=是【】[]()（）<>《》-—_") {
                i++; skipped++
                if (skipped > 10) return null
                continue
            }
            if (isCjk(c)) {
                skippedCjk++
                if (skippedCjk > 2) return null
                i++; skipped++
                continue
            }
            return null
        }
        if (i >= text.length || !isAsciiAlnum(text[i])) return null

        val code = StringBuilder()
        var gap = 0
        while (i < text.length && code.length < 8) {
            val c = text[i]
            if (isAsciiAlnum(c)) {
                code.append(c)
                i++
                gap = 0
                if (code.length >= 4) {
                    // 已够 4 位：只有紧接着还是字母数字才继续（支持更长的连续密码）
                    val next = text.getOrNull(i)
                    if (next == null || !isAsciiAlnum(next)) break
                }
                continue
            }
            if (code.length >= 4) break
            if (c == '\n' || c == '\r') break
            if (c.isWhitespace() || isCjk(c)) {
                gap++
                if (gap > 3) break
                i++
                continue
            }
            break
        }
        if (code.length < 4) return null
        return code.toString() to i
    }

    private fun isAsciiAlnum(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9'
}
