package com.yuemei.themebridge.net.drive

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.net.URLEncoder

/** 115 网盘：proapi.115.com/app/share/downurl（需要 Cookie，返回 data 为 base64 编码的下载地址）。 */
class C115Client(private val appContext: Context) : DriveClient {
    override suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode> {
        throw WebViewTakeoverException(session.link.url, "115 网盘建议在网页内查看分享列表并点击下载，阅美会自动接管下载文件")
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        throw WebViewTakeoverException(session.link.url, "请在内置网页中点击 115 文件下载")
    }
}

/** 天翼云盘（Orange v4/b H0 浏览 + X0 下载）。 */
class C189Client(private val appContext: Context) : DriveClient {
    override suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode> {
        val s = session
        val uri = Uri.parse(s.link.url)
        val code = s.ctx["shareCode"] ?: run {
            val seg = uri.path.orEmpty().trim('/').split('/')
            val idx = seg.indexOf("s")
            val c = if (idx >= 0 && seg.size > idx + 1) seg[idx + 1] else uri.getQueryParameter("shareCode") ?: seg.lastOrNull().orEmpty()
            s.ctx["shareCode"] = c
            c
        }
        val headers = mapOf("Referer" to "https://cloud.189.cn/", "Accept" to "application/json;charset=UTF-8")
        // 检查访问码
        if (s.password.isNotBlank() && s.ctx["codeChecked"] != "1") {
            val chk = DriveHttp.request(
                "https://cloud.189.cn/api/open/share/checkAccessCode.action?shareCode=${URLEncoder.encode(code, "UTF-8")}&accessCode=${URLEncoder.encode(s.password, "UTF-8")}",
                headers = headers, cookies = s.cookies,
            )
            val co = JSONObject(chk.text)
            if (co.optInt("res_code", -1) != 0) throw PasswordRequiredException("天翼云盘提取码错误")
            s.ctx["codeChecked"] = "1"
        }
        val infoResp = DriveHttp.request(
            "https://cloud.189.cn/api/open/share/getShareInfoByCodeV2.action?shareCode=${URLEncoder.encode(code, "UTF-8")}",
            headers = headers, cookies = s.cookies,
        )
        val info = JSONObject(infoResp.text)
        val data = info.optJSONObject("data")
        if (info.optInt("res_code", -1) != 0 || data == null) {
            val rm = info.optString("res_message", "")
            if (rm.contains("访问码") || rm.contains("提取码")) throw PasswordRequiredException("天翼云盘需要访问码，请填写后重试")
            throw LoginRequiredException(s.link.url, "天翼云盘分享读取失败（$rm），需要登录天翼云盘 Cookie 或在内置网页下载")
        }
        s.ctx["shareId"] = data.optString("shareId")
        val fileId = parentKey ?: data.optString("fileId").ifBlank { data.optString("rootFileId") }
        val shareMode = data.optString("shareMode", "1")
        val url = "https://cloud.189.cn/api/open/share/listShareDir.action?pageNum=1&pageSize=100&fileId=$fileId&shareDirFileId=$fileId&isFolder=true&shareId=${s.ctx["shareId"]}&shareMode=$shareMode&iconOption=5&orderBy=lastOpTime&descending=true"
        val resp = DriveHttp.request(url, headers = headers, cookies = s.cookies)
        val arr = JSONObject(resp.text).optJSONArray("fileListAO")
        if (arr == null) throw LoginRequiredException(s.link.url, "天翼云盘目录读取需要登录 Cookie，请在「网盘账号登录」登录天翼云盘或使用内置网页下载")
        val out = ArrayList<DriveNode>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                DriveNode(
                    id = o.optString("fileId"),
                    name = o.optString("fileName"),
                    size = o.optLong("fileSize", 0L),
                    isDir = o.optString("isFolder").equals("true", true) || o.optBoolean("isFolder", false),
                )
            )
        }
        return out.sortedWith(compareByDescending<DriveNode> { it.isDir }.thenBy { it.name })
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        val s = session
        val url = "https://cloud.189.cn/api/open/file/getFileDownloadUrl.action?fileId=${node.id}&dt=1&shareId=${s.ctx["shareId"]}&accessCode=${URLEncoder.encode(s.password, "UTF-8")}"
        val resp = DriveHttp.request(url, headers = mapOf("Referer" to "https://cloud.189.cn/", "Accept" to "application/json;charset=UTF-8"), cookies = s.cookies)
        val obj = runCatching { JSONObject(resp.text) }.getOrNull()
        val dl = obj?.optString("fileDownloadUrl")
        if (dl.isNullOrBlank()) {
            throw LoginRequiredException(s.link.url, "未能获取天翼云盘直链（${obj?.optString("res_message") ?: "需要登录"}），请登录或改用内置网页下载")
        }
        return DriveHttp.downloadCandidates(listOf(DriveHttp.Candidate(dl, BROWSER_UA, "https://cloud.189.cn/")), destDir, s.cookies, node.name, onProgress)
    }
}

/** 蓝奏云：支持 acw_sc__v2 抗爬 Cookie、提取码、文件夹（filemoreajax）与单文件 ajaxm 解析。 */
class LanzouClient(private val appContext: Context) : DriveClient {

    private fun fetchWithAcw(url: String, s: ShareContext, referer: String? = null, method: String = "GET", body: ByteArray? = null, extraHeaders: Map<String, String> = emptyMap()): HttpResp {
        var resp = DriveHttp.request(url, method = method, body = body, headers = extraHeaders + mapOf("User-Agent" to BROWSER_UA, "Referer" to (referer ?: url)), cookies = s.cookies)
        for (round in 0 until 3) {
            if (resp.text.contains("var arg1=") && resp.text.contains("acw_sc__v2")) {
                val arg1 = Regex("""var arg1\s*=\s*['"]([0-9a-fA-F]+)['"]""").find(resp.text)?.groupValues?.get(1)
                if (arg1 != null) {
                    val cookie = NetdiskPure.computeAcwScV2(arg1)
                    val host = URL(url).host
                    s.cookies.absorb(listOf("acw_sc__v2=$cookie; Domain=$host; Path=/"), host)
                }
                resp = DriveHttp.request(url, method = method, body = body, headers = extraHeaders + mapOf("User-Agent" to BROWSER_UA, "Referer" to (referer ?: url)), cookies = s.cookies)
            } else {
                break
            }
        }
        return resp
    }

    private fun computeAcw(arg1: String): String {
        val box = intArrayOf(15, 35, 29, 24, 33, 16, 1, 38, 10, 9, 19, 31, 40, 27, 22, 23, 25, 13, 6, 11, 39, 18, 20, 8, 14, 21, 32, 26, 2, 30, 7, 4, 17, 5, 3, 28, 34, 37, 12, 36)
        val unsboxed = StringBuilder()
        for (idx in box) unsboxed.append(arg1[idx - 1])
        val mask = "3000176000856006061501533003690027800375"
        val sb = StringBuilder()
        for (i in 0 until minOf(unsboxed.length, mask.length) step 2) {
            val a = unsboxed.substring(i, minOf(i + 2, unsboxed.length)).toInt(16)
            val b = mask.substring(i, i + 2).toInt(16)
            sb.append(String.format("%02x", a xor b))
        }
        return sb.toString()
    }

    override suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode> {
        val s = session
        val pageUrl = if (parentKey != null && s.ctx["folderUrl$parentKey"] != null) s.ctx["folderUrl$parentKey"]!! else s.link.url
        val resp = fetchWithAcw(pageUrl, s)
        val html = resp.text
        if (html.contains("文件取消分享") || html.contains("来晚啦") || html.contains("该文件已被取消")) {
            throw IllegalStateException("蓝奏云分享链接已失效或已取消")
        }
        val title = Regex("""<title>([^<]+)</title>""").find(html)?.groupValues?.get(1)?.replace(Regex("\\s*-\\s*蓝奏云.*$"), "")?.trim()
        if (!title.isNullOrBlank()) s.ctx["shareTitle"] = title

        // 文件夹页面：包含 filemoreajax.php
        if (html.contains("filemoreajax.php")) {
            // 提取密码（若存在 id="pwdload"）
            if (html.contains("id=\"pwdload\"") && parentKey == null && s.password.isBlank() && s.ctx["folderPwdOk"] != "1") {
                throw PasswordRequiredException("这个蓝奏云分享文件夹需要提取码")
            }
            val fid = Regex("""['"]?fid['"]?\s*[:=]\s*['"]?(\d+)""").find(html)?.groupValues?.get(1)
                ?: Uri.parse(pageUrl).path.orEmpty().trim('/').trimStart('b').toLongOrNull()?.toString()
            val uid = Regex("""['"]?uid['"]?\s*[:=]\s*['"]?(\d+)""").find(html)?.groupValues?.get(1)?.orEmpty()
            val t = Regex("""var t\s*=\s*'([^']*)'""").find(html)?.groupValues?.get(1) ?: "0"
            val k = Regex("""var k\s*=\s*'([^']*)'""").find(html)?.groupValues?.get(1) ?: "0"
            val baseOrigin = URL(pageUrl).protocol + "://" + URL(pageUrl).host
            val out = ArrayList<DriveNode>()
            var pg = 1
            while (pg <= 20) {
                val params = HashMap<String, String>()
                params["lx"] = "2"
                params["fid"] = fid ?: "0"
                params["uid"] = uid ?: ""
                params["rep"] = "0"
                params["t"] = t ?: "0"
                params["k"] = k ?: "0"
                params["up"] = "1"
                params["pwd"] = s.password
                params["pg"] = pg.toString()
                val r = fetchWithAcw(
                    "$baseOrigin/filemoreajax.php", s, referer = pageUrl,
                    method = "POST", body = DriveHttp.formBody(params),
                    extraHeaders = mapOf("X-Requested-With" to "XMLHttpRequest", "Origin" to baseOrigin, "Accept" to "application/json, text/javascript, */*; q=0.01"),
                )
                val obj = runCatching { JSONObject(r.text) }.getOrNull() ?: break
                val zt = obj.optInt("zt", 0)
                val info = obj.optString("info")
                if (zt != 1) {
                    if (info.contains("密码")) {
                        if (s.password.isBlank()) throw PasswordRequiredException("请输入蓝奏云文件夹提取码")
                        throw PasswordRequiredException("蓝奏云文件夹提取码错误：$info")
                    }
                    if (pg == 1) {
                        // 有些目录需要 lx=1 列子目录
                        val r1 = fetchWithAcw(
                            "$baseOrigin/filemoreajax.php", s, referer = pageUrl,
                            method = "POST", body = DriveHttp.formBody(params + ("lx" to "1")),
                            extraHeaders = mapOf("X-Requested-With" to "XMLHttpRequest", "Origin" to baseOrigin),
                        )
                        val o1 = runCatching { JSONObject(r1.text) }.getOrNull()
                        val arr1 = o1?.optJSONArray("text")
                        if (o1?.optInt("zt") == 1 && arr1 != null) {
                            parseLanzouFolderItems(arr1, baseOrigin, s, out, isDir = true)
                            break
                        }
                        throw IllegalStateException("蓝奏云目录读取失败：$info")
                    }
                    break
                }
                val arr = obj.optJSONArray("text") ?: break
                if (arr.length() == 0) break
                parseLanzouFolderItems(arr, baseOrigin, s, out, isDir = parentKey == null && arr.optJSONObject(0)?.has("icon") == true)
                pg++
            }
            return out
        }

        // 单文件页面（含提取码保护的 iframe 页面）
        return listOf(fileNodeFromHtml(pageUrl, html, s))
    }

    private fun parseLanzouFolderItems(arr: JSONArray, baseOrigin: String, s: ShareContext, out: MutableList<DriveNode>, isDir: Boolean) {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val name = o.optString("name_all").ifBlank { o.optString("name") }
            val sizeStr = o.optString("size")
            val size = parseSizeStr(sizeStr)
            val isDirItem = isDir || o.has("icon") && o.optString("icon").contains("folder", true) || id.isBlank() && o.optString("f_id").isNotBlank()
            val realId = o.optString("id").ifBlank { o.optString("f_id") }
            val nodeUrl = if (isDirItem) "$baseOrigin/b$realId" else "$baseOrigin/b$realId" // 通过 onnew 跳转或直接 id 页
            if (isDirItem) {
                s.ctx["folderUrl$realId"] = nodeUrl
            }
            out.add(DriveNode(id = realId, name = name, size = size, isDir = isDirItem, extra = mapOf("pageUrl" to nodeUrl, "onnew" to o.optString("onnew"))))
        }
    }

    private fun parseSizeStr(s: String): Long {
        val n = Regex("""([\d.]+)""").find(s)?.groupValues?.get(1)?.toDoubleOrNull() ?: return 0L
        return when {
            s.contains("GB", true) -> (n * 1024 * 1024 * 1024).toLong()
            s.contains("MB", true) -> (n * 1024 * 1024).toLong()
            s.contains("KB", true) -> (n * 1024).toLong()
            else -> n.toLong()
        }
    }

    private fun fileNodeFromHtml(pageUrl: String, html: String, s: ShareContext): DriveNode {
        val nameMatch = Regex("""<div class="n_box_3fn"[^>]*>([^<]+)</div>""").find(html)?.groupValues?.get(1)
            ?: Regex("""<title>([^<]+)</title>""").find(html)?.groupValues?.get(1)?.substringBefore(" - ")
            ?: "蓝奏云文件"
        val size = parseSizeStr(html)
        return DriveNode(id = pageUrl, name = nameMatch.trim(), size = size, isDir = false, extra = mapOf("pageUrl" to pageUrl))
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        val s = session
        val pageUrl = node.extra["pageUrl"] ?: node.id
        var html = fetchWithAcw(pageUrl, s).text
        // 密码页：提交 pwd
        if (html.contains("id=\"pwdload\"")) {
            if (s.password.isBlank()) throw PasswordRequiredException("该蓝奏云文件需要密码，请先填写提取码")
            val baseOrigin = URL(pageUrl).protocol + "://" + URL(pageUrl).host
            val sign = Regex("""sign['"]?\s*[:=]\s*['"]([A-Za-z0-9_]+)['"]""").find(html)?.groupValues?.get(1)
            if (sign != null) {
                val r = fetchWithAcw(
                    "$baseOrigin/ajaxm.php?file=${Uri.encode(node.name)}", s, referer = pageUrl, method = "POST",
                    body = DriveHttp.formBody(mapOf("action" to "downprocess", "sign" to sign, "p" to s.password, "kd" to "1")),
                    extraHeaders = mapOf("X-Requested-With" to "XMLHttpRequest", "Origin" to baseOrigin),
                )
                val direct = parseAjaxmDirectUrl(r.text, baseOrigin)
                if (direct != null) return downloadDirect(s, direct, node, destDir, onProgress)
            }
        }
        // 有 iframe /fn? 则进入下载页
        val iframe = Regex("""<iframe[^>]+src\s*=\s*["']([^"']+)["']""").find(html)?.groupValues?.get(1)
        if (iframe != null) {
            val fnUrl = if (iframe.startsWith("http")) iframe else URL(URL(pageUrl), iframe).toString()
            html = fetchWithAcw(fnUrl, s, referer = pageUrl).text
        }
        val baseOrigin = URL(pageUrl).protocol + "://" + URL(pageUrl).host
        val direct = extractFromDownloadPage(html, baseOrigin, pageUrl, s)
            ?: throw WebViewTakeoverException(pageUrl, "蓝奏云下载地址解析失败，已打开网页，可手动点击下载由阅美接管")
        return downloadDirect(s, direct, node, destDir, onProgress)
    }

    private suspend fun extractFromDownloadPage(html: String, baseOrigin: String, referer: String, s: ShareContext): String? {
        val sign = Regex("""['"]?(?:signs?|wp_sign)['"]?\s*[:=]\s*['"]?([A-Za-z0-9_]+)['"]?""").find(html)?.groupValues?.get(1) ?: ""
        val ajaxPath = Regex("""url\s*:\s*['"](/ajaxm\.php[^'"]*)['"]""").find(html)?.groupValues?.get(1) ?: "/ajaxm.php"
        val websign = Regex("""websign\s*[:=]\s*['"]([^'"]*)['"]""").find(html)?.groupValues?.get(1)?.orEmpty()
        val params: Map<String, String> = mapOf(
            "action" to "downprocess",
            "sign" to (sign.orEmpty()),
            "signs" to "?ctdf",
            "websign" to websign.orEmpty(),
            "websignkey" to "",
            "kd" to "1",
            "ves" to "1",
        )
        val r = fetchWithAcw(
            "$baseOrigin$ajaxPath", s, referer = referer, method = "POST",
            body = DriveHttp.formBody(params),
            extraHeaders = mapOf("X-Requested-With" to "XMLHttpRequest", "Origin" to baseOrigin, "Accept" to "application/json, text/javascript, */*; q=0.01"),
        )
        return parseAjaxmDirectUrl(r.text, baseOrigin)
    }

    private fun parseAjaxmDirectUrl(text: String, baseOrigin: String): String? {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val zt = obj.optInt("zt", 0)
        if (zt != 1) return null
        val dom = obj.optString("dom").trimEnd('/')
        val path = obj.optString("url")
        if (dom.isBlank() || path.isBlank()) return null
        return if (path.startsWith("http")) path else "$dom/file/$path"
    }

    private suspend fun downloadDirect(s: ShareContext, url: String, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        // Orange 在拿到 /file/ 跳转页时还会解析 <a id="go|down" href="..."> 真实下载链接
        var finalUrl = url
        runCatching {
            val r = DriveHttp.request(url, headers = mapOf("Referer" to "https://www.lanzou.com/", "User-Agent" to BROWSER_UA), cookies = s.cookies, maxBodyBytes = 2 * 1024 * 1024)
            val ct = r.contentType.lowercase()
            if (ct.contains("html")) {
                val m = Regex("""<a[^>]+id=["'](?:go|down)["'][^>]+href=["'](https?://[^"']+)["']""").find(r.text)
                if (m != null) finalUrl = m.groupValues[1]
            }
        }
        return DriveHttp.downloadCandidates(
            listOf(DriveHttp.Candidate(finalUrl, BROWSER_UA, url)),
            destDir, s.cookies, node.name, onProgress,
        )
    }
}

/** 飞鸡盘 / 飞猫云（Orange f3/x0）。 */
class FeijipanClient(private val appContext: Context) : DriveClient {
    override suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode> {
        val s = session
        val uuid = s.ctx.getOrPut("uuid") { java.util.UUID.randomUUID().toString().replace("-", "") }
        val seg = Uri.parse(s.link.url).path.orEmpty().trim('/').split('/')
        val shareId = s.ctx["shareId"] ?: seg.lastOrNull { it.isNotBlank() }.orEmpty().also { s.ctx["shareId"] = it }
        val url = "https://api.feijipan.com/ws/share/list?devType=6&devModel=Chrome&uuid=$uuid&shareId=$shareId" +
            (if (!parentKey.isNullOrBlank()) "&parentId=$parentKey" else "") + (if (s.password.isNotBlank()) "&password=${URLEncoder.encode(s.password, "UTF-8")}" else "")
        val resp = DriveHttp.request(url, headers = mapOf("Origin" to "https://www.feijipan.com", "Referer" to "https://www.feijipan.com/"), cookies = s.cookies)
        val obj = JSONObject(resp.text)
        val list = obj.optJSONObject("data")?.optJSONArray("list") ?: obj.optJSONArray("data") ?: JSONArray()
        val out = ArrayList<DriveNode>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            out.add(DriveNode(o.optString("id").ifBlank { o.optString("fileId") }, o.optString("fileName").ifBlank { o.optString("name") }, o.optLong("fileSize", o.optLong("size", 0L)), o.optInt("type", 0) == 1 || o.optBoolean("isDir", false)))
        }
        return out
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        val s = session
        if (!node.isDir) {
            val uuid = s.ctx["uuid"] ?: java.util.UUID.randomUUID().toString().replace("-", "")
            val shareId = s.ctx["shareId"].orEmpty()
            val url = "https://api.feijipan.com/ws/file/redirect?downloadId=$uuid&shareId=$shareId&fileId=${node.id}"
            val r = DriveHttp.request(url, headers = mapOf("Referer" to s.link.url), cookies = s.cookies)
            val dl = runCatching { JSONObject(r.text).optString("data") }.getOrDefault(r.text.trim())
            if (dl.startsWith("http")) {
                return DriveHttp.downloadCandidates(listOf(DriveHttp.Candidate(dl, BROWSER_UA, s.link.url)), destDir, s.cookies, node.name, onProgress)
            }
        }
        throw WebViewTakeoverException(s.link.url, "请在网页中点击下载，阅美会自动接管文件下载")
    }
}
