package com.yuemei.themebridge.net.drive

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 百度网盘客户端（严格参考 Orange f3/a 的完整链路）：
 * 1. verify：POST /share/verify?surl=xxx 校验提取码，拿到 BDCLND cookie（sekey）
 * 2. 分享页：GET /s/1xxx 解析 shareid / uk / bdstoken
 * 3. 目录：优先 /share/wxlist（微信通道对很多分享免登录可用），失败回退 /share/list
 * 4. 下载：
 *    a. sharedownload（tplconfig 取 sign + timestamp）→ dlink
 *    b. 已登录 BDUSS 时临时转存到「/阅美临时下载」→ filemetas 取 dlink 与 path → d.pcs.baidu.com PCS 下载 / locatedownload
 *    c. 用 Range: bytes=0-1023 探测多组 UA（netdisk;P2SP;3.0.0.8 / pan.baidu.com / 桌面 Chrome）选出真实可用通道
 *    d. 下载完成后清理临时转存文件（filemanager?opera=delete）
 */
class BaiduClient(private val appContext: Context) : DriveClient {

    companion object {
        const val SESS_KEY = "BAIDU"
        private val PCS_UA = "netdisk;P2SP;3.0.0.8"
        const val TMP_DIR = "/阅美临时下载"
    }

    /** 异常文本：message 为 null 时退回到异常类名，避免界面只显示 "null"。 */
    private fun Throwable.errText(): String =
        message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName.ifBlank { "未知错误" }

    private fun shortUrlOf(url: String): String {
        // /s/1abc -> abc；/share/init?surl=abc -> abc
        val uri = Uri.parse(url)
        val surlQ = uri.getQueryParameter("surl")
        if (!surlQ.isNullOrBlank()) return surlQ
        val seg = uri.path.orEmpty().trim('/').split('/')
        val idx = seg.indexOf("s")
        if (idx >= 0 && seg.size > idx + 1) {
            val s = seg[idx + 1]
            return if (s.startsWith("1")) s.substring(1) else s
        }
        throw IllegalStateException("无法从链接中解析百度网盘分享 ID（surl）")
    }

    private fun bdstoken(s: ShareContext): String = s.ctx["bdstoken"] ?: s.cookies.get("bdstoken") ?: ""

    private fun updateBdstoken(s: ShareContext, body: String) {
        val m = Regex("""bdstoken["']?\s*[:=]\s*["']([^"']+)["']""").find(body)
            ?: Regex(""""bdstoken"\s*:\s*"([^"]+)"""").find(body)
        if (m != null) s.ctx["bdstoken"] = m.groupValues[1]
    }

    private fun extractShareMeta(html: String, s: ShareContext) {
        Regex("""shareid\s*[=:]\s*["']?(\d+)""", RegexOption.IGNORE_CASE).find(html)?.let { s.ctx["shareid"] = it.groupValues[1] }
        Regex(""""shareid"\s*:\s*(\d+)""").find(html)?.let { s.ctx["shareid"] = it.groupValues[1] }
        Regex("""shareid=(\d+)""").find(html)?.let { s.ctx["shareid"] = it.groupValues[1] }
        Regex("""share_uk\s*[=:]\s*["']?(\d+)""", RegexOption.IGNORE_CASE).find(html)?.let { s.ctx["uk"] = it.groupValues[1] }
        Regex(""""uk"\s*:\s*"?(\d+)"?""").find(html)?.let { if (!s.ctx.containsKey("uk")) s.ctx["uk"] = it.groupValues[1] }
        Regex("""uk\s*=\s*(\d+)""").find(html)?.let { if (!s.ctx.containsKey("uk")) s.ctx["uk"] = it.groupValues[1] }
        Regex("""bdstoken\s*[=:]\s*["']([a-zA-Z0-9]+)["']""").find(html)?.let { s.ctx["bdstoken"] = it.groupValues[1] }
        s.ctx["surl"]?.let { s.ctx["shorturl"] = it }
        // 部分页面只给出 share_id 或 locals.mset 数据
        if (!s.ctx.containsKey("shareid")) {
            Regex(""""shareId"\s*:\s*"?(\d+)"?""").find(html)?.let { s.ctx["shareid"] = it.groupValues[1] }
        }
    }

    private suspend fun ensureVerified(s: ShareContext) {
        if (s.ctx["verified"] == "1") return
        val surl = s.ctx["surl"] ?: throw IllegalStateException("缺少 surl")
        val pwd = s.password.ifBlank {
            throw PasswordRequiredException("这个百度网盘分享需要提取码，请填写提取码后继续")
        }
        val url = "https://pan.baidu.com/share/verify?surl=$surl&t=${System.currentTimeMillis()}&channel=chunlei&web=1&app_id=250528&clienttype=0"
        val resp = DriveHttp.request(
            url, method = "POST",
            body = DriveHttp.formBody(mapOf("pwd" to pwd, "vcode" to "", "vcode_str" to "")),
            headers = mapOf(
                "Referer" to "https://pan.baidu.com/s/1$surl",
                "Origin" to "https://pan.baidu.com",
                "X-Requested-With" to "XMLHttpRequest",
            ),
            cookies = s.cookies,
            timeoutMs = 20000,
        )
        val body = resp.text
        if (body.contains("BDCLND", ignoreCase = true)) {
            // BDCLND 也可能只出现在 Set-Cookie 里，CookieStore 已吸收
        }
        val errno = JSONObject(body).optInt("errno", -999)
        if (errno == 0) {
            val sekey = s.cookies.get("BDCLND")
            if (!sekey.isNullOrBlank()) s.ctx["sekey"] = sekey
            s.ctx["verified"] = "1"
            CookieVault.save(appContext, SESS_KEY, s.cookies)
            return
        }
        val msg = JSONObject(body).optString("show_msg", "")
        if (msg.contains("安全") || msg.contains("验证") || resp.text.contains("wappass")) {
            throw WebViewTakeoverException(s.link.url, "百度网盘要求安全验证，请在网页内完成验证（也可以直接在网页里下载）", true)
        }
        throw PasswordRequiredException("百度网盘提取码错误（errno=$errno）$msg")
    }

    private suspend fun ensureMeta(s: ShareContext) {
        if (s.ctx.containsKey("shareid") && s.ctx.containsKey("uk")) return
        val surl = s.ctx["surl"] ?: throw IllegalStateException("缺少 surl")
        val pwd = s.password
        val url = "https://pan.baidu.com/s/1$surl" + (if (pwd.isNotBlank()) "?pwd=$pwd" else "")
        val resp = DriveHttp.request(
            url,
            headers = mapOf("Referer" to "https://pan.baidu.com/"),
            cookies = s.cookies, timeoutMs = 12000,
        )
        if (resp.code != 200) throw IllegalStateException("百度分享页请求失败（HTTP ${resp.code}）")
        val html = resp.text
        if (html.contains("来晚啦") || html.contains("分享的文件已经被取消") || html.contains("页面不存在")) {
            throw IllegalStateException("该百度网盘分享链接已失效或文件已被取消")
        }
        if (html.contains("/share/init") || html.contains("提取码")) {
            if (pwd.isBlank()) throw PasswordRequiredException("请输入百度网盘提取码")
            ensureVerified(s)
            val again = DriveHttp.request(url, headers = mapOf("Referer" to "https://pan.baidu.com/"), cookies = s.cookies)
            extractShareMeta(again.text, s)
            updateBdstoken(s, again.text)
        } else {
            extractShareMeta(html, s)
            updateBdstoken(s, html)
            // 若 verify 后拿到了 sekey 但未提取到 shareid，再次带 cookie 访问
            if (!s.ctx.containsKey("shareid") && pwd.isNotBlank() && s.ctx["verified"] != "1") {
                runCatching { ensureVerified(s) }
                val again = DriveHttp.request(url, headers = mapOf("Referer" to "https://pan.baidu.com/"), cookies = s.cookies)
                extractShareMeta(again.text, s)
                updateBdstoken(s, again.text)
            }
        }
        s.ctx["sekey"] = s.cookies.get("BDCLND") ?: s.ctx["sekey"] ?: ""
    }

    override suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode> {
        val s = session
        s.ctx["surl"] = shortUrlOf(s.link.url)
        val pwd = s.password
        if (pwd.isNotBlank()) {
            ensureMeta(s)
            if (s.cookies.get("BDCLND").isNullOrBlank()) ensureVerified(s)
        } else {
            ensureMeta(s)
        }
        val surl = s.ctx["surl"]!!
        val shareid = s.ctx["shareid"]
        val uk = s.ctx["uk"]
        val bdstoken = ensureBdstoken(s)
        val sekey = s.cookies.get("BDCLND") ?: s.ctx["sekey"] ?: ""
        val logged = !s.cookies.get("BDUSS").isNullOrBlank()
        var lastErrno = -999
        var lastMsg = ""

        suspend fun tryShareList(): List<DriveNode>? {
            if (shareid.isNullOrBlank() || uk.isNullOrBlank()) return null
            val dirPart = if (parentKey.isNullOrBlank()) "&root=1" else "&root=0&dir=" + URLEncoder.encode(parentKey, "UTF-8")
            val all = ArrayList<DriveNode>()
            var page = 1
            while (page <= 10) {
                val listUrl = "https://pan.baidu.com/share/list?channel=chunlei&clienttype=0&app_id=250528&web=1&order=name&desc=0&showempty=0&page=$page&num=100" +
                    "&shareid=$shareid&uk=$uk&shorturl=$surl" + dirPart +
                    "&bdstoken=$bdstoken" + (if (sekey.isNotBlank()) "&sekey=" + URLEncoder.encode(sekey, "UTF-8") else "")
                val resp = DriveHttp.request(
                    listUrl,
                    headers = mapOf("Referer" to "https://pan.baidu.com/s/1$surl", "X-Requested-With" to "XMLHttpRequest"),
                    cookies = s.cookies, timeoutMs = 12000,
                )
                val nodes = parseListJson(resp.text, sort = false)
                if (nodes == null) {
                    if (page == 1) {
                        val obj = runCatching { JSONObject(resp.text) }.getOrNull()
                        lastErrno = obj?.optInt("errno", -999) ?: -999
                        lastMsg = obj?.optString("show_msg")?.ifBlank { obj.optString("errmsg") }.orEmpty()
                        return null
                    }
                    break
                }
                all.addAll(nodes)
                if (nodes.size < 100) break
                page++
            }
            return all.sortedWith(compareByDescending<DriveNode> { it.isDir }.thenBy { it.name })
        }

        suspend fun tryWxList(): List<DriveNode>? {
            val wxBase = "https://pan.baidu.com/share/wxlist?channel=weixin&version=2.2.2&clienttype=25&web=1&order=name&desc=0&num=100"
            val all = ArrayList<DriveNode>()
            var anyOk = false
            var page = 1
            while (page <= 10) {
                val wxUrl = StringBuilder(wxBase).append("&page=").append(page).append("&shorturl=").append(surl)
                if (!shareid.isNullOrBlank()) wxUrl.append("&shareid=$shareid")
                if (!uk.isNullOrBlank()) wxUrl.append("&uk=$uk")
                if (sekey.isNotBlank()) wxUrl.append("&sekey=" + URLEncoder.encode(URLDecoder.decode(sekey, "UTF-8"), "UTF-8"))
                if (parentKey.isNullOrBlank()) wxUrl.append("&root=1") else wxUrl.append("&dir=" + URLEncoder.encode(parentKey, "UTF-8"))
                val wxResp = DriveHttp.request(
                    wxUrl.toString(),
                    headers = mapOf("Referer" to "https://pan.baidu.com/s/1$surl", "User-Agent" to "MicroMessenger/8.0.49"),
                    cookies = s.cookies, timeoutMs = 12000,
                )
                val nodes = parseListJson(wxResp.text, sort = false)
                if (nodes == null) {
                    if (page == 1) {
                        val err = runCatching { JSONObject(wxResp.text).optInt("errno", -1) }.getOrDefault(-1)
                        if (lastErrno == -999) lastErrno = err
                    }
                    break
                }
                anyOk = true
                all.addAll(nodes)
                if (nodes.size < 100) break
                page++
            }
            return if (!anyOk) null else all.sortedWith(compareByDescending<DriveNode> { it.isDir }.thenBy { it.name })
        }

        // 已登录：share/list 更稳更快；未登录：先试微信通道
        if (logged) {
            tryShareList()?.let { return it }
            tryWxList()?.let { return it }
        } else {
            tryWxList()?.let { return it }
            tryShareList()?.let { return it }
        }

        if (lastErrno == -9 || lastErrno == -12 || lastErrno == -20 || lastErrno == 105) {
            if (s.password.isBlank()) throw PasswordRequiredException("请输入百度网盘提取码")
            if (logged) throw LoginRequiredException(s.link.url, "百度登录态已失效或分享受限（errno=$lastErrno），请重新登录百度账号")
            throw WebViewTakeoverException(s.link.url, "百度提取码校验已失效或需要安全验证，请在网页内完成验证", true)
        }
        if (lastErrno == -6 || lastErrno == -1) {
            throw LoginRequiredException(s.link.url, "百度网盘需要登录 Cookie（errno=$lastErrno）。请点「登录」用手机号收验证码登录后重试")
        }
        throw IllegalStateException("百度网盘目录加载失败（errno=$lastErrno $lastMsg）".trim())
    }

    private fun parseListJson(text: String, sort: Boolean = true): List<DriveNode>? {
        val trimmed = text.trim()
        if (!trimmed.startsWith("{")) return null
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        val errno = obj.optInt("errno", -999)
        if (errno != 0) return null
        val arr = obj.optJSONArray("list") ?: obj.optJSONArray("file_list") ?: obj.optJSONObject("data")?.optJSONArray("list") ?: return null
        val out = ArrayList<DriveNode>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val fsId = o.optString("fs_id")
            if (fsId.isBlank()) continue
            out.add(
                DriveNode(
                    id = fsId,
                    name = o.optString("server_filename", "未命名"),
                    size = o.optLong("size", 0L),
                    isDir = o.optInt("isdir", 0) == 1,
                    extra = mapOf(
                        "path" to o.optString("path"),
                        "fs_id" to fsId,
                    ),
                )
            )
        }
        // 文件夹排前面
        return if (sort) out.sortedWith(compareByDescending<DriveNode> { it.isDir }.thenBy { it.name }) else out
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        val s = session
        if (s.ctx["surl"].isNullOrBlank()) runCatching { s.ctx["surl"] = shortUrlOf(s.link.url) }
        ensureMeta(s)
        val hasBduss = !s.cookies.get("BDUSS").isNullOrBlank()
        val candidates = ArrayList<DriveHttp.Candidate>()
        var tempPaths = emptyList<String>()
        val planErrors = ArrayList<String>()
        var loginError: LoginRequiredException? = null

        suspend fun addSharedownload() {
            try {
                val dlinks = sharedownload(s, node)
                for (dl in dlinks) {
                    val url = ensureHttps(dl)
                    candidates.add(DriveHttp.Candidate(url, PCS_UA, "https://pan.baidu.com/"))
                    candidates.add(DriveHttp.Candidate(url, BROWSER_UA, "https://pan.baidu.com/"))
                }
            } catch (e: Exception) {
                planErrors.add("直链: ${e.errText()}")
            }
        }

        if (hasBduss) {
            // 已登录：优先临时转存到自己网盘再下载（最稳定）
            try {
                val transferred = transferToOwnDisk(s, node)
                val newFsId = transferred.first
                val newPath = transferred.second
                tempPaths = listOf(newPath)

                // filemetas 拿 dlink（主通道）
                runCatching {
                    val fm = DriveHttp.request(
                        "https://pan.baidu.com/api/filemetas?dlink=1&fsids=[$newFsId]" +
                            "&channel=chunlei&web=1&app_id=250528&clienttype=0",
                        headers = mapOf("Referer" to "https://pan.baidu.com/disk/main", "X-Requested-With" to "XMLHttpRequest"),
                        cookies = s.cookies, timeoutMs = 15000,
                    )
                    val info = JSONObject(fm.text).optJSONArray("info")?.optJSONObject(0)
                    val dlink = info?.optString("dlink").orEmpty()
                    if (dlink.isNotBlank()) {
                        val u = ensureHttps(dlink)
                        candidates.add(DriveHttp.Candidate(u, PCS_UA, "https://pan.baidu.com/"))
                        candidates.add(DriveHttp.Candidate(u, BROWSER_UA, "https://pan.baidu.com/"))
                    }
                }

                // locatedownload + 直接 PCS（备用通道）
                val encodedPath = URLEncoder.encode(newPath, "UTF-8").replace("+", "%20")
                for (ver in listOf("2.0", "4.0")) {
                    runCatching {
                        val loc = DriveHttp.request(
                            "https://d.pcs.baidu.com/rest/2.0/pcs/file?method=locatedownload&app_id=250528&ver=$ver&path=$encodedPath",
                            headers = mapOf("User-Agent" to PCS_UA, "Referer" to "https://pan.baidu.com/"),
                            cookies = s.cookies, timeoutMs = 15000,
                        )
                        val urls = JSONObject(loc.text).optJSONArray("urls")
                        if (urls != null) {
                            for (i in 0 until urls.length()) {
                                val u = urls.optJSONObject(i)?.optString("url").orEmpty()
                                if (u.startsWith("http")) {
                                    candidates.add(DriveHttp.Candidate(ensureHttps(u), PCS_UA, "https://pan.baidu.com/"))
                                }
                            }
                        }
                    }
                }
                val directPcs = "https://d.pcs.baidu.com/rest/2.0/pcs/file?method=download&app_id=250528&path=$encodedPath"
                candidates.add(DriveHttp.Candidate(directPcs, PCS_UA, "https://pan.baidu.com/"))
                candidates.add(DriveHttp.Candidate(directPcs, BROWSER_UA, "https://pan.baidu.com/"))
            } catch (e: LoginRequiredException) {
                loginError = e
                planErrors.add("转存: ${e.errText()}")
            } catch (e: Exception) {
                planErrors.add("转存: ${e.errText()}")
            }
            if (candidates.isEmpty()) addSharedownload()
        } else {
            // 未登录：先试公开直链（部分小文件可用），失败后提示登录
            addSharedownload()
        }

        if (candidates.isEmpty()) {
            CookieVault.save(appContext, SESS_KEY, s.cookies)
            loginError?.let { throw it }
            if (!hasBduss) {
                throw LoginRequiredException(
                    s.link.url,
                    "百度网盘下载需要先登录百度账号。点「登录」用手机号收验证码登录后再点文件即可（阅美会自动转存并清理临时文件）"
                )
            }
            throw IllegalStateException("百度网盘下载失败：${planErrors.joinToString("；").take(200)}。可重试，或点「网页下载」")
        }

        try {
            val file = DriveHttp.downloadCandidates(candidates, destDir, s.cookies, node.name, onProgress)
            CookieVault.save(appContext, SESS_KEY, s.cookies)
            return file
        } catch (e: Exception) {
            CookieVault.save(appContext, SESS_KEY, s.cookies)
            if (!hasBduss) {
                throw LoginRequiredException(s.link.url, "百度网盘下载需要先登录百度账号（${e.errText()}）。点「登录」完成登录后重试")
            }
            throw IllegalStateException("百度网盘下载失败（${e.errText()}）。可重试，或点「网页下载」")
        } finally {
            if (tempPaths.isNotEmpty()) {
                Thread {
                    runCatching { deleteOwnFiles(s, tempPaths) }
                }.start()
            }
        }
    }

    private fun ensureHttps(url: String): String = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url

    private suspend fun ensureBdstoken(s: ShareContext): String {
        val cur = s.ctx["bdstoken"]
        if (!cur.isNullOrBlank() && cur != "undefined") return cur
        runCatching {
            val resp = DriveHttp.request(
                "https://pan.baidu.com/api/gettemplatevariable?fields=" + URLEncoder.encode("[\"bdstoken\"]", "UTF-8") +
                    "&channel=chunlei&web=1&app_id=250528&clienttype=0",
                headers = mapOf("Referer" to "https://pan.baidu.com/disk/main", "X-Requested-With" to "XMLHttpRequest"),
                cookies = s.cookies, timeoutMs = 15000,
            )
            parseBdstoken(resp.text)?.let { s.ctx["bdstoken"] = it }
        }
        return s.ctx["bdstoken"].orEmpty()
    }

    private fun parseBdstoken(text: String): String? {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val r = obj.opt("result")
        val token = when (r) {
            is JSONObject -> r.optString("bdstoken")
            is String -> runCatching { JSONObject(r).optString("bdstoken") }.getOrDefault("")
            else -> ""
        }
        return token.takeIf { it.isNotBlank() && it != "undefined" }
    }

    /**
     * 账号级 bdstoken：分享页 HTML 里抓到的 token 可能是匿名会话或旧值，转存/建目录必须用当前登录账号的 token。
     * 已登录时优先用 gettemplatevariable 取账号 token（Orange 同款接口），失败再退回分享页 token。
     */
    private suspend fun accountBdstoken(s: ShareContext, force: Boolean = false): String {
        if (s.cookies.get("BDUSS").isNullOrBlank()) return ensureBdstoken(s)
        if (!force) s.ctx["acct_bdstoken"]?.takeIf { it.isNotBlank() }?.let { return it }
        var errno = -999
        runCatching {
            val resp = DriveHttp.request(
                "https://pan.baidu.com/api/gettemplatevariable?fields=" + URLEncoder.encode("[\"bdstoken\"]", "UTF-8") +
                    "&channel=chunlei&web=1&app_id=250528&clienttype=0",
                headers = mapOf("Referer" to "https://pan.baidu.com/disk/main", "X-Requested-With" to "XMLHttpRequest"),
                cookies = s.cookies, timeoutMs = 15000,
            )
            val obj = runCatching { JSONObject(resp.text) }.getOrNull()
            errno = obj?.optInt("errno", -999) ?: -999
            parseBdstoken(resp.text)?.let { token ->
                s.ctx["acct_bdstoken"] = token
                s.ctx["bdstoken"] = token
                return token
            }
        }
        if (errno == -6 || errno == -7 || errno == 3 || errno == -20) {
            throw LoginRequiredException(s.link.url, "百度登录态已失效（errno=$errno），请重新登录百度账号")
        }
        return ensureBdstoken(s)
    }

    private suspend fun sharedownload(s: ShareContext, node: DriveNode): List<String> {
        val surl = s.ctx["surl"] ?: shortUrlOf(s.link.url)
        val tpl = DriveHttp.request(
            "https://pan.baidu.com/share/tplconfig?surl=$surl&fields=sign,timestamp&channel=chunlei&web=1&app_id=250528&clienttype=0",
            headers = mapOf("Referer" to s.link.url, "X-Requested-With" to "XMLHttpRequest"),
            cookies = s.cookies, timeoutMs = 15000,
        ).text
        val sign = Regex("""["']sign["']\s*:\s*["']([^"']+)["']""").find(tpl)?.groupValues?.get(1)
            ?: throw IllegalStateException("tplconfig 未返回 sign")
        val ts = Regex("""["']timestamp["']\s*:\s*["']?(\d+)["']?""").find(tpl)?.groupValues?.get(1)
            ?: throw IllegalStateException("tplconfig 未返回 timestamp")
        val sekey = URLDecoder.decode(s.cookies.get("BDCLND") ?: s.ctx["sekey"] ?: "", "UTF-8")
        val extra = JSONObject().put("sekey", sekey).toString()
        val body = DriveHttp.formBody(
            mapOf(
                "encrypt" to "0",
                "product" to "share",
                "uk" to s.ctx["uk"].orEmpty(),
                "primaryid" to s.ctx["shareid"].orEmpty(),
                "fid_list" to "[${node.id}]",
                "extra" to extra,
            )
        )
        val resp = DriveHttp.request(
            "https://pan.baidu.com/api/sharedownload?sign=$sign&timestamp=$ts&channel=chunlei&web=1&app_id=250528&clienttype=0",
            method = "POST",
            body = body,
            headers = mapOf("Referer" to s.link.url, "Origin" to "https://pan.baidu.com", "X-Requested-With" to "XMLHttpRequest"),
            cookies = s.cookies, timeoutMs = 15000,
        )
        val txt = resp.text
        val obj = runCatching { JSONObject(txt) }.getOrNull()
        val list = obj?.optJSONArray("list")
        val out = ArrayList<String>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val d = list.optJSONObject(i)?.optString("dlink").orEmpty()
                if (d.isNotBlank()) out.add(d.replace("\\/", "/"))
            }
        }
        if (out.isEmpty()) {
            val err = obj?.optInt("errno", -1) ?: -1
            val msg = obj?.optString("show_msg")?.ifBlank { obj.optString("errmsg") }.orEmpty()
            val hint = when (err) {
                -20, -6 -> "需要登录或登录已失效"
                -9 -> "提取码/分享状态失效"
                else -> "errno=$err"
            }
            throw IllegalStateException("$hint ${msg.take(40)}".trim())
        }
        return out
    }

    private suspend fun ensureOwnDir(s: ShareContext, dir: String) {
        if (s.ctx["ownDirReady"] == dir) return
        val token = accountBdstoken(s)
        val resp = DriveHttp.request(
            "https://pan.baidu.com/api/create?a=commit&channel=chunlei&web=1&app_id=250528&clienttype=0&bdstoken=" + URLEncoder.encode(token, "UTF-8"),
            method = "POST",
            body = DriveHttp.formBody(mapOf("path" to dir, "isdir" to "1", "size" to "0", "rtype" to "0", "block_list" to "[]")),
            headers = mapOf("Origin" to "https://pan.baidu.com", "Referer" to "https://pan.baidu.com/disk/main", "X-Requested-With" to "XMLHttpRequest"),
            cookies = s.cookies, timeoutMs = 15000,
        )
        val obj = runCatching { JSONObject(resp.text) }.getOrNull()
        val errno = obj?.optInt("errno", -1) ?: -1
        val msg = obj?.optString("show_msg")?.ifBlank { obj.optString("errmsg") }.orEmpty()
        // 目录已存在时不同接口版本会返回 -8 / 2 / 或提示“文件已存在”，都视为就绪
        if (errno == 0 || errno == -8 || errno == 2 || msg.contains("已存在")) {
            s.ctx["ownDirReady"] = dir
            return
        }
        // 再直接列一次目录确认是否其实已存在
        val listed = runCatching { listOwnDir(s, dir) }.getOrNull()
        if (listed != null) {
            s.ctx["ownDirReady"] = dir
            return
        }
        if (errno == -6 || errno == -20 || errno == 3 || errno == -7) {
            throw LoginRequiredException(s.link.url, "百度登录态已失效（errno=$errno），请重新登录百度账号")
        }
        throw IllegalStateException("创建临时目录失败 errno=$errno $msg".trim())
    }

    private suspend fun listOwnDir(s: ShareContext, dir: String): JSONArray? {
        val listResp = DriveHttp.request(
            "https://pan.baidu.com/api/list?dir=" + URLEncoder.encode(dir, "UTF-8") +
                "&order=time&desc=1&num=100&channel=chunlei&web=1&app_id=250528&clienttype=0",
            headers = mapOf("Referer" to "https://pan.baidu.com/disk/main", "X-Requested-With" to "XMLHttpRequest"),
            cookies = s.cookies, timeoutMs = 15000,
        )
        val obj = runCatching { JSONObject(listResp.text) }.getOrNull() ?: return null
        if (obj.optInt("errno", -1) != 0) return null
        return obj.optJSONArray("list")
    }

    /**
     * 批量转存：返回 原 fs_id -> 转存后的路径（响应里没给 path 时可能为空 map，由调用方按文件名在临时目录兜底匹配）。
     * 账号 token 失效时自动刷新重试一次；非 JSON/空响应等异常都带上 HTTP 状态与响应片段，方便定位。
     */
    private suspend fun transferBatch(s: ShareContext, fsIds: List<String>): Map<String, String> {
        ensureOwnDir(s, TMP_DIR)
        var lastErr = ""
        for (attempt in 0..1) {
            val token = accountBdstoken(s, force = attempt > 0)
            val sekey = URLDecoder.decode(s.cookies.get("BDCLND") ?: s.ctx["sekey"] ?: "", "UTF-8")
            val url = "https://pan.baidu.com/share/transfer?shareid=${s.ctx["shareid"]}&from=${s.ctx["uk"]}&ondup=newcopy" +
                "&channel=chunlei&web=1&app_id=250528&clienttype=0&bdstoken=" + URLEncoder.encode(token, "UTF-8") +
                (if (sekey.isNotBlank()) "&sekey=" + URLEncoder.encode(sekey, "UTF-8") else "")
            val resp = DriveHttp.request(
                url, method = "POST",
                body = DriveHttp.formBody(mapOf("fsidlist" to JSONArray(fsIds).toString(), "path" to TMP_DIR)),
                headers = mapOf("Origin" to "https://pan.baidu.com", "Referer" to s.link.url, "X-Requested-With" to "XMLHttpRequest"),
                cookies = s.cookies, timeoutMs = 25000,
            )
            val text = resp.text
            val obj = runCatching { JSONObject(text) }.getOrNull()
            if (obj == null) {
                lastErr = "HTTP ${resp.code} 非 JSON 响应：${text.take(80).replace("\n", " ")}"
                if (resp.code in 400..499) break
                continue
            }
            val errno = obj.optInt("errno", -999)
            if (errno != 0) {
                val msg = obj.optString("show_msg")?.ifBlank { obj.optString("errmsg") }.orEmpty()
                // 登录态/token 失效：刷新账号 token 再试一次
                if ((errno == -6 || errno == -20 || errno == 3 || errno == 31023 || errno == -7) && attempt == 0) {
                    s.ctx.remove("acct_bdstoken")
                    s.ctx.remove("bdstoken")
                    lastErr = "errno=$errno $msg".trim()
                    continue
                }
                throw IllegalStateException(when (errno) {
                    -6, -20, 3, -7 -> "百度登录态失效（errno=$errno），请重新登录百度账号"
                    120 -> "非会员转存受限（errno=120）"
                    -9 -> "分享状态失效（errno=-9）"
                    12 -> "转存受限或空间不足（errno=12）$msg".trim()
                    else -> "转存失败 errno=$errno $msg".trim()
                })
            }
            val out = LinkedHashMap<String, String>()
            val list = obj.optJSONObject("extra")?.optJSONArray("list") ?: obj.optJSONArray("list")
            if (list != null) {
                for (i in 0 until list.length()) {
                    val o = list.optJSONObject(i) ?: continue
                    val from = o.optString("from").ifBlank { o.optString("fs_id") }
                    val to = o.optString("to").ifBlank { o.optString("path") }
                    if (from.isNotBlank() && to.isNotBlank()) out[from] = to.replace("\\/", "/")
                }
            }
            return out
        }
        throw IllegalStateException("转存请求失败：$lastErr".trim())
    }

    /** 一次请求批量取 dlink：fs_id -> dlink。 */
    private suspend fun fetchFileMetas(s: ShareContext, fsIds: List<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (fsIds.isEmpty()) return out
        val resp = DriveHttp.request(
            "https://pan.baidu.com/api/filemetas?dlink=1&fsids=" + JSONArray(fsIds).toString() +
                "&channel=chunlei&web=1&app_id=250528&clienttype=0",
            headers = mapOf("Referer" to "https://pan.baidu.com/disk/main", "X-Requested-With" to "XMLHttpRequest"),
            cookies = s.cookies, timeoutMs = 15000,
        )
        val info = runCatching { JSONObject(resp.text).optJSONArray("info") }.getOrNull() ?: return out
        for (i in 0 until info.length()) {
            val o = info.optJSONObject(i) ?: continue
            val id = o.optString("fs_id")
            val dlink = o.optString("dlink")
            if (id.isNotBlank() && dlink.isNotBlank()) out[id] = dlink.replace("\\/", "/")
        }
        return out
    }

    private suspend fun transferToOwnDisk(s: ShareContext, node: DriveNode): Pair<String, String> {
        val map = transferBatch(s, listOf(node.id))
        val arr = listOwnDir(s, TMP_DIR) ?: throw IllegalStateException("未能定位临时转存文件")
        val toPath = map[node.id].orEmpty()
        var targetPath = ""
        var newFsId = ""
        fun scan(match: (JSONObject) -> Boolean) {
            if (newFsId.isNotBlank()) return
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (match(o)) {
                    targetPath = o.optString("path")
                    newFsId = o.optString("fs_id")
                    return
                }
            }
        }
        // 1) 转存响应给出了目标路径：按 path 精确匹配
        if (toPath.isNotBlank()) scan { it.optString("path") == toPath }
        // 2) 响应没给路径或列表里找不到：按文件名匹配（临时目录按时间倒序，同名的第一个就是刚转存的）
        if (newFsId.isBlank()) scan { it.optString("server_filename") == node.name }
        if (newFsId.isBlank()) {
            val stem = node.name.substringBeforeLast('.')
            if (stem.isNotBlank()) scan { it.optString("server_filename").startsWith(stem) }
        }
        if (newFsId.isBlank() || targetPath.isBlank()) throw IllegalStateException("转存后未找到文件（${node.name}）")
        return newFsId to targetPath
    }

    /**
     * 批量下载：
     * - 已登录时按块转存（默认 20 个/块），转存失败自动拆半重试定位问题文件，登录失效/空间不足立即停止，不空转 100 多次；
     * - 一次 filemetas 批量取 dlink，块内 3 个文件并发下载（IO 密集，主要耗时在网络），速度约提升 3 倍；
     * - 每个文件失败都会带上真实错误信息（errno / HTTP 状态 / 响应片段）。
     */
    suspend fun downloadBatch(
        context: Context,
        session: ShareContext,
        nodes: List<DriveNode>,
        destDir: File,
        isCancelled: () -> Boolean,
        onNodeStart: (DriveNode) -> Unit,
        onProgress: (DriveNode, Long, Long) -> Unit,
        onNodeDone: (DriveNode, File?, String?) -> Unit,
    ) {
        val s = session
        if (s.ctx["surl"].isNullOrBlank()) runCatching { s.ctx["surl"] = shortUrlOf(s.link.url) }
        ensureMeta(s)
        val hasBduss = !s.cookies.get("BDUSS").isNullOrBlank()
        val reported = Collections.synchronizedSet(HashSet<String>())
        val reportLock = Any()
        fun report(n: DriveNode, f: File?, err: String?) {
            synchronized(reportLock) {
                if (!reported.add(n.id)) return
                onNodeDone(n, f, err)
            }
        }

        if (!hasBduss) {
            for (n in nodes) {
                if (isCancelled()) break
                onNodeStart(n)
                try {
                    val f = download(context, s, n, destDir) { d, t -> onProgress(n, d, t) }
                    report(n, f, null)
                } catch (e: Exception) {
                    report(n, null, e.errText())
                }
            }
            return
        }

        var fatal: String? = null

        suspend fun downloadOne(n: DriveNode, newPath: String, dlink: String?) {
            if (isCancelled() || fatal != null) return
            onNodeStart(n)
            try {
                val cands = ArrayList<DriveHttp.Candidate>()
                dlink?.takeIf { it.isNotBlank() }?.let {
                    val u = ensureHttps(it)
                    cands.add(DriveHttp.Candidate(u, PCS_UA, "https://pan.baidu.com/"))
                    cands.add(DriveHttp.Candidate(u, BROWSER_UA, "https://pan.baidu.com/"))
                }
                val encodedPath = URLEncoder.encode(newPath, "UTF-8").replace("+", "%20")
                val directPcs = "https://d.pcs.baidu.com/rest/2.0/pcs/file?method=download&app_id=250528&path=$encodedPath"
                cands.add(DriveHttp.Candidate(directPcs, PCS_UA, "https://pan.baidu.com/"))
                cands.add(DriveHttp.Candidate(directPcs, BROWSER_UA, "https://pan.baidu.com/"))
                val file = DriveHttp.downloadCandidates(cands, destDir, s.cookies, n.name) { d, t -> onProgress(n, d, t) }
                report(n, file, null)
            } catch (e: Exception) {
                report(n, null, e.errText())
            }
        }

        suspend fun processChunk(chunk: List<DriveNode>, depth: Int) {
            if (chunk.isEmpty() || isCancelled() || fatal != null) return
            val tempPaths = ArrayList<String>()
            val transferred = try {
                transferBatch(s, chunk.map { it.id })
            } catch (e: Exception) {
                val msg = e.errText()
                val isLogin = e is LoginRequiredException || msg.contains("登录") || msg.contains("失效")
                val isLimit = msg.contains("受限") || msg.contains("空间不足") || msg.contains("非会员")
                if (isLogin || isLimit || chunk.size == 1 || depth >= 4) {
                    if (isLogin) fatal = msg
                    for (n in chunk) {
                        if (isCancelled() && fatal == null) break
                        onNodeStart(n)
                        report(n, null, msg)
                    }
                    return
                }
                // 整块转存失败（可能是个别文件或数量限制）：拆半重试
                val mid = chunk.size / 2
                processChunk(chunk.subList(0, mid), depth + 1)
                processChunk(chunk.subList(mid, chunk.size), depth + 1)
                return
            }
            tempPaths.addAll(transferred.values)
            try {
                val arr = listOwnDir(s, TMP_DIR) ?: throw IllegalStateException("未能定位临时转存文件")
                val pathToFsid = HashMap<String, String>()
                val byName = HashMap<String, JSONObject>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val p = o.optString("path")
                    val id = o.optString("fs_id")
                    val name = o.optString("server_filename")
                    if (p.isNotBlank() && id.isNotBlank()) pathToFsid[p] = id
                    if (name.isNotBlank() && !byName.containsKey(name)) byName[name] = o
                }
                val nodeFsid = HashMap<String, String>()
                val nodePath = HashMap<String, String>()
                for (n in chunk) {
                    var toPath = transferred[n.id].orEmpty()
                    if (toPath.isBlank()) toPath = byName[n.name]?.optString("path").orEmpty()
                    if (toPath.isBlank()) {
                        val stem = n.name.substringBeforeLast('.')
                        if (stem.isNotBlank()) {
                            toPath = byName.entries.firstOrNull { it.key.startsWith(stem) }?.value?.optString("path").orEmpty()
                        }
                    }
                    val id = pathToFsid[toPath] ?: byName[n.name]?.optString("fs_id").orEmpty()
                    if (toPath.isNotBlank() && id.isNotBlank()) {
                        nodeFsid[n.id] = id
                        nodePath[n.id] = toPath
                    }
                }
                val dlinks = if (nodeFsid.isEmpty()) emptyMap() else runCatching { fetchFileMetas(s, nodeFsid.values.toList()) }.getOrDefault(emptyMap())
                coroutineScope {
                    val sem = Semaphore(3)
                    for (n in chunk) {
                        if (isCancelled() || fatal != null) break
                        val newPath = nodePath[n.id]
                        val newId = nodeFsid[n.id]
                        if (newPath == null || newId == null) {
                            onNodeStart(n)
                            report(n, null, "转存后未找到文件")
                            continue
                        }
                        launch(Dispatchers.IO) {
                            sem.withPermit { downloadOne(n, newPath, dlinks[newId]) }
                        }
                    }
                }
            } catch (e: Exception) {
                val msg = e.errText()
                for (n in chunk) {
                    onNodeStart(n)
                    report(n, null, msg)
                }
            } finally {
                if (tempPaths.isNotEmpty()) {
                    Thread { runCatching { deleteOwnFiles(s, tempPaths) } }.start()
                }
            }
        }

        for (chunk in nodes.chunked(20)) {
            if (isCancelled() || fatal != null) break
            processChunk(chunk, 0)
        }
        // 剩余未上报的节点（因登录失效 / 取消而提前结束）也补一条失败，保证统计完整
        for (n in nodes) {
            if (!reported.contains(n.id)) report(n, null, fatal ?: "已取消")
        }
    }

    private fun deleteOwnFiles(s: ShareContext, paths: List<String>) {
        val arr = JSONArray()
        paths.forEach { arr.put(it) }
        val token = s.ctx["acct_bdstoken"] ?: bdstoken(s)
        val url = "https://pan.baidu.com/api/filemanager?opera=delete&async=2&onnest=fail&channel=chunlei&web=1&bdstoken=" + URLEncoder.encode(token, "UTF-8")
        DriveHttp.request(
            url, method = "POST",
            body = "filelist=${URLEncoder.encode(arr.toString(), "UTF-8")}".toByteArray(StandardCharsets.UTF_8),
            headers = mapOf("Referer" to "https://pan.baidu.com/disk/main", "Content-Type" to "application/x-www-form-urlencoded"),
            cookies = s.cookies,
        )
    }
}
