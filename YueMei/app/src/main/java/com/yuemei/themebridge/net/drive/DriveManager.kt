package com.yuemei.themebridge.net.drive

import android.content.Context
import com.yuemei.themebridge.model.InboxLink
import com.yuemei.themebridge.model.LinkKind
import java.io.File

object DriveManager {

    fun vaultKey(kind: LinkKind): String = when (kind) {
        LinkKind.BAIDU -> "baidu"
        LinkKind.QUARK -> "quark"
        LinkKind.UC -> "quark"
        LinkKind.XUNLEI -> "xunlei"
        LinkKind.ALIYUN -> "alipan"
        LinkKind.PAN123 -> "123pan"
        LinkKind.PAN115 -> "115"
        LinkKind.C189 -> "189"
        LinkKind.C139 -> "139"
        else -> "misc"
    }

    private const val BAIDU_LOGIN_REDIRECT = "https%3A%2F%2Fpan.baidu.com%2Fdisk%2Fmain"

    /** 百度账号短信验证码登录页（直接进入手机号+验证码，不再落到百度 App 一键登录引导页）。 */
    const val BAIDU_SMS_LOGIN = "https://wappass.baidu.com/passport/sms_login_new?tpl=mn&u=$BAIDU_LOGIN_REDIRECT"

    /** 百度账号密码登录页（备用）。 */
    const val BAIDU_PASSWORD_LOGIN = "https://wappass.baidu.com/passport/password_login?tpl=mn&u=$BAIDU_LOGIN_REDIRECT"

    /** 与 Orange 一致：百度/夸克/UC 的登录网页用桌面 UA 才能正常显示登录表单。 */
    fun needsDesktopUa(kind: LinkKind): Boolean = kind == LinkKind.BAIDU || kind == LinkKind.QUARK || kind == LinkKind.UC

    /** 登录页收集 Cookie 时要读取的域名（与 Orange 的域名表一致）。 */
    fun cookieDomains(kind: LinkKind): List<String> = when (kind) {
        LinkKind.BAIDU -> listOf("https://baidu.com", "https://passport.baidu.com", "https://yun.baidu.com", "https://pan.baidu.com", "https://wappass.baidu.com")
        LinkKind.QUARK -> listOf("https://quark.cn", "https://pan.quark.cn", "https://drive.quark.cn", "https://drive-pc.quark.cn", "https://uop.quark.cn", "https://account.quark.cn")
        LinkKind.UC -> listOf("https://uc.cn", "https://drive.uc.cn", "https://fast.uc.cn", "https://pc-api.uc.cn", "https://open-api-drive.uc.cn", "https://passport.uc.cn")
        LinkKind.XUNLEI -> listOf("https://pan.xunlei.com", "https://xunlei.com", "https://xluser-ssl.xunlei.com")
        LinkKind.ALIYUN -> listOf("https://alipan.com", "https://www.alipan.com", "https://aliyundrive.com", "https://www.aliyundrive.com")
        LinkKind.PAN115 -> listOf("https://115.com", "https://webapi.115.com", "https://proapi.115.com", "https://passportapi.115.com", "https://115cdn.com")
        LinkKind.C189 -> listOf("https://cloud.189.cn", "https://h5.cloud.189.cn", "https://e.189.cn", "https://open.e.189.cn")
        LinkKind.C139 -> listOf("https://yun.139.com", "https://caiyun.139.com", "https://passport.mcloud.139.com")
        else -> listOf("https://www.baidu.com")
    }

    fun loginUrlFor(kind: LinkKind): String = when (kind) {
        // 与 Orange 相同：百度打开网盘网页版（桌面 UA），页面本身就是登录页（扫码/账号/短信）
        LinkKind.BAIDU -> "https://pan.baidu.com/"
        LinkKind.QUARK -> "https://pan.quark.cn/"
        LinkKind.UC -> "https://drive.uc.cn/"
        LinkKind.XUNLEI -> "https://pan.xunlei.com/"
        LinkKind.ALIYUN -> "https://www.alipan.com/sign/in"
        LinkKind.PAN123 -> "https://www.123pan.com/"
        LinkKind.PAN115 -> "https://115.com/"
        LinkKind.C189 -> "https://cloud.189.cn/web/login/index.html"
        LinkKind.C139 -> "https://yun.139.com/"
        else -> "https://www.baidu.com/"
    }

    /** 各网盘分享根目录或当前文件夹的直接网页地址（用于内置网页接管下载）。 */
    fun webShareUrl(session: ShareContext, folderWebUrl: String? = null): String = folderWebUrl ?: session.link.url

    fun clientFor(context: Context, kind: LinkKind): DriveClient? = when (kind) {
        LinkKind.BAIDU -> BaiduClient(context.applicationContext)
        LinkKind.QUARK -> QuarkClient(context.applicationContext, isUc = false)
        LinkKind.UC -> QuarkClient(context.applicationContext, isUc = true)
        LinkKind.PAN123 -> Pan123Client(context.applicationContext)
        LinkKind.ALIYUN -> AlipanClient(context.applicationContext)
        LinkKind.XUNLEI -> XunleiClient(context.applicationContext)
        LinkKind.PAN115 -> C115Client(context.applicationContext)
        LinkKind.C189 -> C189Client(context.applicationContext)
        LinkKind.LANZOU, LinkKind.LANZOU_YX -> LanzouClient(context.applicationContext)
        LinkKind.FEIJIPAN -> FeijipanClient(context.applicationContext)
        else -> null
    }

    /** 根据 Cookie 判断某个网盘是否已登录（校验规则与 Orange 一致）。 */
    fun loggedIn(kind: LinkKind, cs: CookieStore): Boolean {
        val all = cs.allCookiesString()
        if (all.isBlank()) return false
        fun has(vararg names: String) = names.any { !cs.get(it).isNullOrBlank() }
        return when (kind) {
            LinkKind.BAIDU -> has("BDUSS")
            LinkKind.QUARK, LinkKind.UC -> has("__pus", "__puus", "__kps", "__uid")
            LinkKind.XUNLEI -> has("xluser-ssl", "xunlei_token", "access_token")
            LinkKind.ALIYUN -> has("alipan_token", "access_token", "refresh_token")
            LinkKind.PAN115 -> has("UID") && has("CID") && has("SEID")
            LinkKind.C189 -> has("COOKIE_LOGIN_USER", "SSOLoginState", "JSESSIONID")
            LinkKind.C139 -> has("authorization", "ORCHES-C-TOKEN", "c139_auth")
            else -> true
        }
    }

    fun isLoggedIn(context: Context, kind: LinkKind): Boolean =
        runCatching { loggedIn(kind, CookieVault.load(context.applicationContext, vaultKey(kind))) }.getOrDefault(false)

    fun newSession(context: Context, link: InboxLink, password: String? = null): ShareContext {
        val cookies = CookieVault.load(context, vaultKey(link.kind))
        val pwd = password ?: link.password ?: LinkParserLocal.passwordFromUrl(link.url) ?: ""
        return ShareContext(link, cookies, pwd)
    }

    private object LinkParserLocal {
        fun passwordFromUrl(url: String): String? = com.yuemei.themebridge.net.LinkParser.passwordFromUrl(url)
    }

    /** 从 WebView DownloadListener 捕获下载并保存到 [destDir]。 */
    fun downloadFromWebView(
        context: Context,
        kind: LinkKind,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        destDir: File,
        onProgress: (Long, Long) -> Unit,
    ): File {
        val cookies = CookieVault.load(context, vaultKey(kind))
        // 同时抓取 WebView 当前 CookieManager 里的实时 Cookie
        runCatching {
            val raw = android.webkit.CookieManager.getInstance().getCookie(url)
            if (!raw.isNullOrBlank()) cookies.put(url, raw)
        }
        val hostUrl = runCatching { java.net.URL(url).let { "${it.protocol}://${it.host}/" } }.getOrDefault("")
        val dispHeaders = if (contentDisposition.isNullOrBlank()) emptyMap() else mapOf("Content-Disposition" to contentDisposition)
        val name = contentDisposition?.let {
            Regex("""filename\*?=(?:UTF-8''|")?([^";]+)""", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
        }?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }

        // WebView 下载很多是签名直链，不走 Range 探测直接流式 GET 更稳
        val target = if (url.startsWith("http://") && hostUrl.contains("123pan")) url else url
        val candidates = listOf(
            DriveHttp.Candidate(target, userAgent?.ifBlank { BROWSER_UA } ?: BROWSER_UA, referer = hostUrl.ifBlank { null }, extraHeaders = dispHeaders)
        )
        return try {
            DriveHttp.downloadCandidates(candidates, destDir, cookies, name, onProgress)
        } catch (e: Exception) {
            // 退化为普通直接下载（不探测）
            val file = File(destDir, DriveHttp.sanitizeFileName(name ?: "webview_download_${System.currentTimeMillis()}.zip"))
            val conn = java.net.URL(target).openConnection() as java.net.HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 15000
            conn.readTimeout = 90000
            conn.setRequestProperty("User-Agent", userAgent ?: BROWSER_UA)
            cookies.cookieHeaderFor(target).takeIf { it.isNotBlank() }?.let { conn.setRequestProperty("Cookie", it) }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("网页下载失败（HTTP $code），${e.message}")
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { ins ->
                file.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    var done = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
            conn.disconnect()
            file
        }
    }

    /** 内置网页内尝试直接嗅探页面里的主题文件链接并下载（例如解析出的 dlink 按钮点击前）。 */
    fun looksLikeThemeArchive(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return path.endsWith(".zip") || path.endsWith(".red") || path.endsWith(".rgshare") ||
            path.endsWith(".rgshare2") || path.endsWith(".json")
    }
}
