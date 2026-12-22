package com.yuemei.themebridge.net

import com.yuemei.themebridge.model.InboxLink
import com.yuemei.themebridge.model.LinkKind

/** 从分享文本/剪贴板里提取链接，并识别网盘类型。 */
object LinkParser {

    private val httpRegex = Regex("""https?://[^\s，。；、"'<>）)】\]]+""")
    private val legadoRegex = Regex("""legado://[^\s，。；、"<>）)】\]]+""")

    fun extract(text: String): List<InboxLink> {
        val found = LinkedHashSet<String>()
        legadoRegex.findAll(text).forEach { found.add(it.value.trimEnd('.', ',', ';', ')')) }
        httpRegex.findAll(text).forEach { found.add(it.value.trimEnd('.', ',', ';', ')')) }
        return found.map { classify(it) }
    }

    fun classify(raw: String): InboxLink {
        val url = raw.trim()
        val lower = url.lowercase()
        return when {
            lower.startsWith("legado://") -> InboxLink(
                raw, url, LinkKind.LEGADO_SCHEME, "阅读系一键导入链接",
                "这是「阅读」系软件的 legado:// 导入链接。点「直接下载」会尝试下载其中的主题地址并导入主题库"
            )
            lower.contains("pan.baidu.com") -> InboxLink(
                raw, url, LinkKind.BAIDU, "百度网盘分享链接",
                "百度网盘需要登录并保存到自己网盘后才能下载。点「用百度网盘打开」保存并下载主题文件，再回到本 App 用「选择文件」或分享导入"
            )
            lower.contains("pan.quark.cn") || lower.contains("quark.cn/s/") -> InboxLink(
                raw, url, LinkKind.QUARK, "夸克网盘分享链接",
                "夸克网盘需要在夸克 App 里保存并下载。点「打开夸克」下载后，回到本 App 导入文件"
            )
            lower.contains("pan.xunlei.com") -> InboxLink(
                raw, url, LinkKind.XUNLEI, "迅雷网盘分享链接",
                "迅雷网盘需要在迅雷 App 里转存并下载。点「用迅雷打开」下载后，回到本 App 导入文件"
            )
            lower.contains("aliyundrive.com") || lower.contains("alipan.com") -> InboxLink(
                raw, url, LinkKind.ALIYUN, "阿里云盘分享链接",
                "阿里云盘需要在阿里云盘 App 里保存并下载。下载后回到本 App 导入文件"
            )
            lower.contains("123pan.com") || lower.contains("123684.com") || lower.contains("123865.com") -> InboxLink(
                raw, url, LinkKind.PAN123, "123 云盘分享链接",
                "123 云盘需要在对应 App 或网页里下载。下载后回到本 App 导入文件"
            )
            Regex("lanzou[a-z]?\\.com").containsMatchIn(lower) -> InboxLink(
                raw, url, LinkKind.LANZOU, "蓝奏云分享链接",
                "蓝奏云可直接在浏览器里下载，下载后回到本 App 导入文件"
            )
            looksLikeDirectFile(lower) -> InboxLink(
                raw, url, LinkKind.DIRECT_FILE, "直链文件",
                "这是直链地址，可以直接下载并自动识别导入"
            )
            else -> InboxLink(
                raw, url, LinkKind.OTHER, "网页链接",
                "不确定是不是直链。可以先尝试「直接下载」，失败的话用浏览器打开看看"
            )
        }
    }

    private fun looksLikeDirectFile(lower: String): Boolean {
        val path = lower.substringBefore('?').substringBefore('#')
        val exts = listOf(
            ".zip", ".json", ".red", ".txt", ".gz", ".png", ".jpg", ".jpeg", ".webp", ".ttf", ".otf",
        )
        if (exts.any { path.endsWith(it) }) return true
        val hosts = listOf(
            "raw.githubusercontent.com", "raw.gitmirror.com", "gitee.com", "cdn.jsdelivr.net",
            "ghproxy", "gh-proxy", "github.com", "objects.githubusercontent.com",
        )
        return hosts.any { lower.contains(it) } && !lower.contains("/releases/tag/")
    }

    /** 从 legado://import/theme?src=xxx 里取出真正的资源地址。 */
    fun legadoSrc(url: String): String? {
        val q = url.substringAfter('?', "")
        val src = q.split('&').firstOrNull { it.startsWith("src=") }?.substringAfter("src=") ?: return null
        return try {
            java.net.URLDecoder.decode(src, "UTF-8")
        } catch (_: Exception) {
            src
        }
    }
}
