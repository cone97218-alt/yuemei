package com.yuemei.themebridge.net.drive

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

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
    }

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
            cookies = s.cookies,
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
            // 先访问分享页触发 Set-Cookie / 自动带 pwd，再显式 verify 确保 BDCLND
            ensureMeta(s)
            if (s.cookies.get("BDCLND").isNullOrBlank()) ensureVerified(s)
        } else {
            ensureMeta(s)
        }
        // 若页面仍要求提取码
        val surl = s.ctx["surl"]!!
        val shareid = s.ctx["shareid"]
        val uk = s.ctx["uk"]
        val bdstoken = bdstoken(s)
        val sekey = s.cookies.get("BDCLND") ?: s.ctx["sekey"] ?: ""

        // 1) wxlist：微信分享通道，对部分分享无需登录即可列出目录
        val wxBase = "https://pan.baidu.com/share/wxlist?channel=weixin&version=2.2.2&clienttype=25&web=1&order=name&desc=0&page=1&num=100"
        val wxUrl = StringBuilder(wxBase)
            .append("&shorturl=$surl")
        if (!shareid.isNullOrBlank()) wxUrl.append("&shareid=$shareid")
        if (!uk.isNullOrBlank()) wxUrl.append("&uk=$uk")
        if (sekey.isNotBlank()) wxUrl.append("&sekey=" + URLEncoder.encode(URLDecoder.decode(sekey, "UTF-8"), "UTF-8"))
        if (parentKey.isNullOrBlank()) wxUrl.append("&root=1") else wxUrl.append("&dir=" + URLEncoder.encode(parentKey, "UTF-8"))

        val wxResp = DriveHttp.request(wxUrl.toString(), headers = mapOf("Referer" to "https://pan.baidu.com/s/1$surl", "User-Agent" to "MicroMessenger/8.0.49"), cookies = s.cookies)
        val wxNodes = parseListJson(wxResp.text)
        if (wxNodes != null) return wxNodes
        val wxErr = runCatching { JSONObject(wxResp.text).optInt("errno", -1) }.getOrDefault(-1)
        if (wxErr == -9 || wxErr == -12 || wxErr == -20 || wxErr == 105) {
            if (s.password.isBlank()) throw PasswordRequiredException("请输入百度网盘提取码")
            if (s.cookies.get("BDCLND").isNullOrBlank()) ensureVerified(s)
        }

        // 2) share/list
        if (shareid.isNullOrBlank() || uk.isNullOrBlank()) {
            throw LoginRequiredException(s.link.url, "未能在分享页拿到 shareid/uk，可能需要登录百度网盘。请登录或改用内置网页下载")
        }
        val dirPart = if (parentKey.isNullOrBlank()) "&root=1" else "&root=0&dir=" + URLEncoder.encode(parentKey, "UTF-8")
        val listUrl = "https://pan.baidu.com/share/list?channel=chunlei&clienttype=0&app_id=250528&web=1&order=name&desc=0&showempty=0&page=1&num=100" +
            "&shareid=$shareid&uk=$uk&shorturl=$surl" + dirPart +
            "&bdstoken=$bdstoken" + (if (sekey.isNotBlank()) "&sekey=" + URLEncoder.encode(sekey, "UTF-8") else "")
        val resp = DriveHttp.request(listUrl, headers = mapOf("Referer" to "https://pan.baidu.com/s/1$surl", "X-Requested-With" to "XMLHttpRequest"), cookies = s.cookies)
        val nodes = parseListJson(resp.text)
        if (nodes != null) return nodes
        val obj = runCatching { JSONObject(resp.text) }.getOrNull()
        val errno = obj?.optInt("errno", -999) ?: -999
        if (errno == -9 || errno == -12 || errno == -20) {
            if (s.password.isBlank()) throw PasswordRequiredException("请输入百度网盘提取码")
            throw WebViewTakeoverException(s.link.url, "百度提取码校验已失效或需要安全验证，请在网页内完成验证", true)
        }
        if (errno == -6 || errno == -1) {
            throw LoginRequiredException(s.link.url, "百度网盘需要登录 Cookie（errno=$errno）。请点「登录网盘」扫码/账号登录，或改用内置网页下载")
        }
        val msg = obj?.optString("show_msg")?.ifBlank { obj.optString("errmsg") }.orEmpty()
        throw IllegalStateException("百度网盘目录加载失败（errno=$errno $msg）")
    }

    private fun parseListJson(text: String): List<DriveNode>? {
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
        return out.sortedWith(compareByDescending<DriveNode> { it.isDir }.thenBy { it.name })
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        val s = session
        ensureMeta(s)
        val hasBduss = !s.cookies.get("BDUSS").isNullOrBlank()
        val candidates = ArrayList<DriveHttp.Candidate>()
        var tempPaths = emptyList<String>()
        val planErrors = ArrayList<String>()

        suspend fun addSharedownload() {
            try {
                val dlinks = sharedownload(s, node)
                for (dl in dlinks) {
                    val url = ensureHttps(dl)
                    candidates.add(DriveHttp.Candidate(url, PCS_UA, "https://pan.baidu.com/"))
                    candidates.add(DriveHttp.Candidate(url, BROWSER_UA, "https://pan.baidu.com/"))
                }
            } catch (e: Exception) {
                planErrors.add("直链: ${e.message}")
            }
        }

        if (hasBduss) {
            // 已登录：优先临时转存到自己网盘再下载（最稳定）
            try {
                val transferred = transferToOwnDisk(s, listOf(node.id))
                val newFsId = transferred.first
                val newPath = transferred.second
                tempPaths = listOf(newPath)

                // filemetas 拿 dlink（主通道）
                runCatching {
                    val fm = DriveHttp.request(
                        "https://pan.baidu.com/api/filemetas?dlink=1&fsids=" + URLEncoder.encode("[$newFsId]", "UTF-8") +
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
            } catch (e: Exception) {
                planErrors.add("转存: ${e.message}")
            }
            if (candidates.isEmpty()) addSharedownload()
        } else {
            // 未登录：先试公开直链（部分小文件可用），失败后提示登录
            addSharedownload()
        }

        if (candidates.isEmpty()) {
            CookieVault.save(appContext, SESS_KEY, s.cookies)
            if (!hasBduss) {
                throw LoginRequiredException(
                    s.link.url,
                    "百度网盘下载需要先登录百度账号。点「登录」用手机号收验证码登录后再点文件即可（阅美会自动转存并清理临时文件）"
                )
            }
            throw IllegalStateException("百度网盘下载失败：${planErrors.joinToString("；").take(160)}。可重试，或点「网页下载」")
        }

        try {
            val file = DriveHttp.downloadCandidates(candidates, destDir, s.cookies, node.name, onProgress)
            CookieVault.save(appContext, SESS_KEY, s.cookies)
            return file
        } catch (e: Exception) {
            CookieVault.save(appContext, SESS_KEY, s.cookies)
            if (!hasBduss) {
                throw LoginRequiredException(s.link.url, "百度网盘下载需要先登录百度账号（${e.message}）。点「登录」完成登录后重试")
            }
            throw IllegalStateException("百度网盘下载失败（${e.message}）。可重试，或点「网页下载」")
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
            val token = JSONObject(resp.text).optJSONObject("result")?.optString("bdstoken").orEmpty()
            if (token.isNotBlank()) s.ctx["bdstoken"] = token
        }
        return s.ctx["bdstoken"].orEmpty()
    }

    private suspend fun sharedownload(s: ShareContext, node: DriveNode): List<String> {
        val surl = s.ctx["surl"]!!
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
        val token = ensureBdstoken(s)
        val resp = DriveHttp.request(
            "https://pan.baidu.com/api/create?a=commit&channel=chunlei&web=1&app_id=250528&clienttype=0&bdstoken=" + URLEncoder.encode(token, "UTF-8"),
            method = "POST",
            body = DriveHttp.formBody(mapOf("path" to dir, "isdir" to "1", "size" to "0", "block_list" to "[]")),
            headers = mapOf("Origin" to "https://pan.baidu.com", "Referer" to "https://pan.baidu.com/disk/main", "X-Requested-With" to "XMLHttpRequest"),
            cookies = s.cookies, timeoutMs = 15000,
        )
        val obj = runCatching { JSONObject(resp.text) }.getOrNull()
        val errno = obj?.optInt("errno", -1) ?: -1
        // errno=-8 表示目录已存在
        if (errno == 0 || errno == -8) {
            s.ctx["ownDirReady"] = dir
        } else {
            val msg = obj?.optString("show_msg")?.ifBlank { obj.optString("errmsg") }.orEmpty()
            throw IllegalStateException("创建临时目录失败 errno=$errno $msg".trim())
        }
    }

    private suspend fun transferToOwnDisk(s: ShareContext, fsIds: List<String>): Pair<String, String> {
        val tmpDir = "/阅美临时下载"
        ensureOwnDir(s, tmpDir)
        val token = ensureBdstoken(s)
        val sekey = URLDecoder.decode(s.cookies.get("BDCLND") ?: s.ctx["sekey"] ?: "", "UTF-8")
        val url = "https://pan.baidu.com/share/transfer?shareid=${s.ctx["shareid"]}&from=${s.ctx["uk"]}&ondup=newcopy" +
            "&channel=chunlei&web=1&app_id=250528&clienttype=0&bdstoken=" + URLEncoder.encode(token, "UTF-8") +
            "&sekey=" + URLEncoder.encode(sekey, "UTF-8")
        val resp = DriveHttp.request(
            url, method = "POST",
            body = DriveHttp.formBody(mapOf("fsidlist" to JSONArray(fsIds).toString(), "path" to tmpDir)),
            headers = mapOf("Origin" to "https://pan.baidu.com", "Referer" to s.link.url, "X-Requested-With" to "XMLHttpRequest"),
            cookies = s.cookies, timeoutMs = 20000,
        )
        val obj = JSONObject(resp.text)
        val errno = obj.optInt("errno", -999)
        if (errno != 0) {
            val msg = obj.optString("show_msg")?.ifBlank { obj.optString("errmsg") }.orEmpty()
            when (errno) {
                120 -> throw IllegalStateException("非会员转存受限（errno=120）")
                -6, -20 -> throw IllegalStateException("登录态失效（errno=$errno），请重新登录")
                -9 -> throw IllegalStateException("分享状态失效（errno=-9）")
                else -> throw IllegalStateException("转存失败 errno=$errno $msg".trim())
            }
        }
        // 响应里的 extra.list[0].to 就是转存后的路径
        val toPath = obj.optJSONObject("extra")?.optJSONArray("list")?.optJSONObject(0)?.optString("to").orEmpty()
        // 列临时目录拿到 fs_id 与 path
        val listResp = DriveHttp.request(
            "https://pan.baidu.com/api/list?dir=" + URLEncoder.encode(tmpDir, "UTF-8") +
                "&order=time&desc=1&num=100&channel=chunlei&web=1&app_id=250528&clienttype=0",
            headers = mapOf("Referer" to "https://pan.baidu.com/disk/main", "X-Requested-With" to "XMLHttpRequest"),
            cookies = s.cookies, timeoutMs = 15000,
        )
        val arr = JSONObject(listResp.text).optJSONArray("list") ?: throw IllegalStateException("未能定位临时转存文件")
        var targetPath = ""
        var newFsId = ""
        if (toPath.isNotBlank()) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("path") == toPath) {
                    targetPath = toPath
                    newFsId = o.optString("fs_id")
                    break
                }
            }
        }
        if (newFsId.isBlank()) {
            val first = arr.optJSONObject(0)
            targetPath = first?.optString("path").orEmpty()
            newFsId = first?.optString("fs_id").orEmpty()
        }
        if (newFsId.isBlank() || targetPath.isBlank()) throw IllegalStateException("转存后未找到文件")
        return newFsId to targetPath
    }

    private fun deleteOwnFiles(s: ShareContext, paths: List<String>) {
        val arr = JSONArray()
        paths.forEach { arr.put(it) }
        val url = "https://pan.baidu.com/api/filemanager?opera=delete&async=2&onnest=fail&channel=chunlei&web=1&bdstoken=" + bdstoken(s)
        DriveHttp.request(
            url, method = "POST",
            body = "filelist=${URLEncoder.encode(arr.toString(), "UTF-8")}".toByteArray(StandardCharsets.UTF_8),
            headers = mapOf("Referer" to "https://pan.baidu.com/disk/main", "Content-Type" to "application/x-www-form-urlencoded"),
            cookies = s.cookies,
        )
    }
}
