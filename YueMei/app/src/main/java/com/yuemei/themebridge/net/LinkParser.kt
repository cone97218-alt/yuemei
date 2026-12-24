package com.yuemei.themebridge.net

import com.yuemei.themebridge.model.InboxLink
import com.yuemei.themebridge.model.LinkKind
import java.net.URI
import java.net.URLDecoder

/** 从分享文本/剪贴板里提取链接，并严格按主机名识别网盘类型（参考 Orange 的 f3/q 严格域名规则）。 */
object LinkParser {

    private val httpRegex = Regex("""https?://[^\s，。；、"'<>）)】\]]+""")
    private val legadoRegex = Regex("""legado://[^\s，。；、"<>）)】\]]+""")

    fun extract(text: String): List<InboxLink> {
        val found = LinkedHashSet<String>()
        legadoRegex.findAll(text).forEach { found.add(it.value.trimEnd('.', ',', ';', ')')) }
        httpRegex.findAll(text).forEach { found.add(it.value.trimEnd('.', ',', ';', ')')) }
        // 提取码通常在整条分享文案里（链接后面跟着“提取码：abcd”）
        val globalPwd = extractPassword(text)
        return found.map { rawUrl ->
            val l = classify(rawUrl)
            val pwd = passwordFromUrl(rawUrl) ?: globalPwd
            if (pwd != null) l.copy(password = pwd, hint = l.hint + "（已自动识别提取码 $pwd）") else l
        }
    }

    fun hostOf(url: String): String {
        return runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
    }

    private fun hostMatches(host: String, domains: List<String>): Boolean {
        return domains.any { d -> host == d || host.endsWith(".$d") }
    }

    fun isNetdisk(kind: LinkKind): Boolean = kind in setOf(
        LinkKind.BAIDU, LinkKind.QUARK, LinkKind.UC, LinkKind.XUNLEI, LinkKind.ALIYUN,
        LinkKind.PAN123, LinkKind.LANZOU, LinkKind.LANZOU_YX, LinkKind.C189, LinkKind.C139,
        LinkKind.PAN115, LinkKind.FEIJIPAN,
    )

    fun classify(raw: String): InboxLink {
        val url = raw.trim()
        val base = classifyNoPwd(url)
        val pwd = passwordFromUrl(url)
        return if (pwd != null) base.copy(password = pwd) else base
    }

    private fun classifyNoPwd(raw: String): InboxLink {
        val url = raw.trim()
        val lower = url.lowercase()
        val host = hostOf(url)
        return when {
            lower.startsWith("legado://") -> InboxLink(
                raw, url, LinkKind.LEGADO_SCHEME, "阅读系一键导入链接",
                "会尝试解析 legado:// 中的 src 地址并直接下载导入"
            )
            hostMatches(host, listOf("pan.baidu.com", "yun.baidu.com", "tupian.baidu.com")) -> InboxLink(
                raw, url, LinkKind.BAIDU, "百度网盘分享链接",
                "支持在 App 内直接读取目录、验证提取码并下载导入（建议先在「网盘账号登录」里登录百度网盘以提高成功率）"
            )
            hostMatches(host, listOf("pan.quark.cn")) || hostMatches(host, listOf("quark.cn")) && lower.contains("/s/") -> InboxLink(
                raw, url, LinkKind.QUARK, "夸克网盘分享链接",
                "支持在 App 内直接浏览夸克分享；下载夸克文件需要登录夸克 Cookie"
            )
            hostMatches(host, listOf("pan.uc.cn", "uc.cn")) && (host.startsWith("pan.") || lower.contains("/s/")) -> InboxLink(
                raw, url, LinkKind.UC, "UC 网盘分享链接",
                "支持在 App 内浏览 UC 分享（UC 与夸克 API 同构），下载需要登录 Cookie"
            )
            hostMatches(host, listOf("pan.xunlei.com")) -> InboxLink(
                raw, url, LinkKind.XUNLEI, "迅雷云盘分享链接",
                "优先尝试分享直链免登录下载；受限时支持登录迅雷 Cookie 后转存下载"
            )
            hostMatches(host, listOf("aliyundrive.com", "alipan.com")) && (lower.contains("/s/") || lower.contains("share")) -> InboxLink(
                raw, url, LinkKind.ALIYUN, "阿里云盘分享链接",
                "支持 App 内浏览分享文件；下载优先用分享直链，失败时需登录阿里云盘 Token 后转存"
            )
            hostMatches(host, listOf("123pan.com", "123684.com", "123865.com", "123912.com", "123912.com", "123pan.cn")) -> InboxLink(
                raw, url, LinkKind.PAN123, "123 云盘分享链接",
                "多数公开分享支持免登录直接在 App 内解析直链并下载导入"
            )
            hostMatches(host, listOf("lanzou.com", "lanzoub.com", "lanzouh.com", "lanzouj.com", "lanzouy.com", "lanzoue.com", "lanzoux.com", "lanzoui.com", "lanzouw.com", "lanzoul.com", "lanzouq.com", "lanzouu.com", "lanzov.com", "lanzn.com", "lanzxp.com", "lanpv.com", "lanpw.com", "ilanzou.com")) || Regex("^([a-z0-9-]+\\.)?(lanzou[a-z0-9]*|lanz[nvxp]|lanp[wv])\\.(com|cn)$").containsMatchIn(host) -> InboxLink(
                raw, url, LinkKind.LANZOU, "蓝奏云分享链接",
                "蓝奏云支持 App 内免登录直接解析下载（自动处理密码页与 acw 安全 Cookie）"
            )
            host.endsWith("lanzouyx.com") || host.endsWith("ilanzou.com") -> InboxLink(
                raw, url, LinkKind.LANZOU_YX, "蓝奏云优享链接",
                "支持 App 内尝试直接解析下载；若触发验证可用内置网页接管"
            )
            hostMatches(host, listOf("cloud.189.cn")) -> InboxLink(
                raw, url, LinkKind.C189, "天翼云盘分享链接",
                "支持提取码校验与目录读取；下载通常需要登录天翼云盘 Cookie，也可内置网页下载"
            )
            hostMatches(host, listOf("139.com", "caiyun.139.com", "yun.139.com")) -> InboxLink(
                raw, url, LinkKind.C139, "移动云盘分享链接",
                "移动云盘 API 有动态加密，推荐点击「内置网页下载」在 App 内完成网页登录与下载"
            )
            hostMatches(host, listOf("115.com", "115cdn.com", "anxia.com")) -> InboxLink(
                raw, url, LinkKind.PAN115, "115 网盘分享链接",
                "115 下载需要登录 Cookie，可在「网盘账号登录」登录后尝试解析或直接用内置网页下载"
            )
            Regex("^([a-z0-9-]+\\.)?(feijipan|feijix)\\.com$").containsMatchIn(host) -> InboxLink(
                raw, url, LinkKind.FEIJIPAN, "飞猫云 / 飞鸡盘分享链接",
                "支持在 App 内直接解析下载，若触发验证可切换内置网页下载"
            )
            looksLikeDirectFile(url, host) -> InboxLink(
                raw, url, LinkKind.DIRECT_FILE, "直链文件",
                "这是直链地址，可以直接下载并自动识别导入"
            )
            else -> InboxLink(
                raw, url, LinkKind.OTHER, "网页链接",
                "不确定是不是直链。可以先尝试「直接下载」，失败的话用浏览器或内置网页打开"
            )
        }
    }

    private fun looksLikeDirectFile(url: String, host: String): Boolean {
        val lower = url.lowercase()
        val path = lower.substringBefore('?').substringBefore('#')
        val exts = listOf(
            ".zip", ".json", ".red", ".txt", ".gz", ".png", ".jpg", ".jpeg", ".webp", ".ttf", ".otf",
            ".rgshare", ".rgshare2",
        )
        if (exts.any { path.endsWith(it) }) return true
        val hosts = listOf(
            "raw.githubusercontent.com", "raw.gitmirror.com", "gitee.com", "cdn.jsdelivr.net",
            "ghproxy", "gh-proxy", "github.com", "objects.githubusercontent.com",
        )
        return hosts.any { host == it || host.contains(it) } && !lower.contains("/releases/tag/")
    }

    fun passwordFromUrl(url: String): String? {
        val q = url.substringAfter('?', "").substringBefore('#')
        for (part in q.split('&')) {
            val k = part.substringBefore('=').lowercase()
            if (k == "pwd" || k == "password" || k == "sharepwd" || k == "passcode" || k == "accesscode") {
                val v = runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrDefault(part.substringAfter('=', ""))
                if (v.length in 3..16) return v
            }
        }
        return null
    }

    fun extractPassword(text: String): String? {
        val m = Regex("""(?:提取码|提取碼|访问码|訪問碼|密码|密碼|pwd|passcode)\s*[：:=是]?\s*([A-Za-z0-9]{4,8})\b""", RegexOption.IGNORE_CASE).find(text)
        return m?.groupValues?.get(1)
    }

    /** 从 legado://import/theme?src=xxx 里取出真正的资源地址。 */
    fun legadoSrc(url: String): String? {
        val q = url.substringAfter('?', "")
        val src = q.split('&').firstOrNull { it.startsWith("src=") }?.substringAfter("src=") ?: return null
        return try {
            URLDecoder.decode(src, "UTF-8")
        } catch (_: Exception) {
            src
        }
    }
}
