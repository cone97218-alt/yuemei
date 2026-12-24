package com.yuemei.themebridge.net.drive

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/** 123 云盘：公开分享大多支持免登录浏览与获取直链。 */
class Pan123Client(private val appContext: Context) : DriveClient {
    override suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode> {
        val s = session
        val shareKey = Uri.parse(s.link.url).path.orEmpty().trim('/').split('/').lastOrNull { it.isNotBlank() }
            ?: throw IllegalStateException("无法解析 123 云盘分享 Key")
        s.ctx["shareKey"] = shareKey
        val parent = parentKey ?: "0"
        s.ctx["parentId"] = parent
        val url = "https://www.123pan.com/b/api/share/get?limit=100&next=1&orderBy=file_name&orderDirection=asc&shareKey=" +
            URLEncoder.encode(shareKey, "UTF-8") + "&SharePwd=" + URLEncoder.encode(s.password, "UTF-8") +
            "&ParentFileId=" + URLEncoder.encode(parent, "UTF-8") + "&Page=1"
        val resp = DriveHttp.request(
            url,
            headers = mapOf(
                "Referer" to "https://www.123pan.com/",
                "platform" to "web",
                "App-Version" to "3",
                "Origin" to "https://www.123pan.com",
            ),
            cookies = s.cookies,
        )
        val obj = runCatching { JSONObject(resp.text) }.getOrNull() ?: throw IllegalStateException("123 云盘响应解析失败（HTTP ${resp.code}）")
        val code = obj.optInt("code", -1)
        val msg = obj.optString("message", "")
        if (code != 0) {
            if (msg.contains("提取码") || msg.contains("密码") || code == 8012) {
                if (s.password.isBlank()) throw PasswordRequiredException("请输入 123 云盘提取码")
                throw PasswordRequiredException("123 云盘提取码错误：$msg")
            }
            throw WebViewTakeoverException(s.link.url, "123 云盘返回：$msg（code=$code），可在内置网页完成验证后下载")
        }
        val data = obj.optJSONObject("data")
        val arr = data?.optJSONArray("InfoList") ?: JSONArray()
        val out = ArrayList<DriveNode>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("FileId")
            if (id.isBlank()) continue
            out.add(
                DriveNode(
                    id = id,
                    name = o.optString("FileName", "未命名"),
                    size = o.optLong("Size", 0L),
                    isDir = o.optInt("Type", 0) == 1,
                    extra = mapOf(
                        "s3KeyFlag" to o.optString("S3KeyFlag").ifBlank { o.optString("s3KeyFlag") },
                        "etag" to o.optString("Etag").ifBlank { o.optString("etag") },
                    ),
                )
            )
        }
        return out.sortedWith(compareByDescending<DriveNode> { it.isDir }.thenBy { it.name })
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        val s = session
        if (s.ctx["shareKey"] == null) list(s, null)
        val body = JSONObject()
            .put("ShareKey", s.ctx["shareKey"])
            .put("FileID", node.id.toLongOrNull() ?: node.id)
            .put("S3keyFlag", node.extra["s3KeyFlag"] ?: "")
            .put("Size", node.size)
            .put("Etag", node.extra["etag"] ?: "")
            .toString()
        val resp = DriveHttp.request(
            "https://www.123pan.com/b/api/share/download/info",
            method = "POST",
            body = body.toByteArray(Charsets.UTF_8),
            headers = mapOf(
                "Referer" to "https://www.123pan.com/",
                "Origin" to "https://www.123pan.com",
                "platform" to "web",
                "App-Version" to "3",
                "Content-Type" to "application/json;charset=UTF-8",
            ),
            cookies = s.cookies,
            contentType = "application/json;charset=UTF-8",
        )
        val obj = runCatching { JSONObject(resp.text) }.getOrNull()
        val code = obj?.optInt("code", -1) ?: -1
        if (code != 0) {
            val msg = obj?.optString("message").orEmpty()
            throw WebViewTakeoverException(s.link.url, "123 云盘获取直链受限（$msg），请在网页内点击下载由阅美接管", true)
        }
        val raw = obj?.optJSONObject("data")?.optString("DownloadURL").orEmpty()
        if (raw.isBlank()) throw IllegalStateException("123 云盘未返回下载直链")
        val dlUrl = NetdiskPure.decode123DownloadUrl(raw) ?: throw IllegalStateException("123 云盘下载地址解析失败：$raw")
        return DriveHttp.downloadCandidates(
            listOf(DriveHttp.Candidate(dlUrl, BROWSER_UA, "https://www.123pan.com/")),
            destDir, s.cookies, node.name, onProgress,
        )
    }
}

/** 夸克 / UC 网盘：API 同构（Orange p3/b0 w3 浏览 + X3 转存下载）。 */
class QuarkClient(private val appContext: Context, private val isUc: Boolean = false) : DriveClient {
    private val apiBase = if (isUc) "https://pc-api.uc.cn/1/clouddrive" else "https://drive-pc.quark.cn/1/clouddrive"
    private val common = if (isUc) "pr=UCBrowser&fr=pc&uc_param_str=" else "pr=ucpro&fr=pc&uc_param_str="

    private fun pwdId(url: String): String {
        val seg = Uri.parse(url).path.orEmpty().trim('/').split('/')
        val idx = seg.indexOf("s")
        return if (idx >= 0 && seg.size > idx + 1) seg[idx + 1] else seg.lastOrNull { it.isNotBlank() }.orEmpty()
    }

    private fun headers(s: ShareContext) = mapOf(
        "Referer" to s.link.url,
        "Origin" to (if (isUc) "https://pan.uc.cn" else "https://pan.quark.cn"),
        "User-Agent" to BROWSER_UA,
    )

    override suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode> {
        val s = session
        val pid = s.ctx["pwdId"] ?: pwdId(s.link.url).also { s.ctx["pwdId"] = it }
        var stoken = s.ctx["stoken"]
        if (stoken == null) {
            val body = JSONObject().put("pwd_id", pid).put("passcode", s.password).toString()
            val resp = DriveHttp.request(
                "$apiBase/share/sharepage/token?$common",
                method = "POST", body = body.toByteArray(Charsets.UTF_8),
                headers = headers(s) + mapOf("Content-Type" to "application/json"),
                cookies = s.cookies, contentType = "application/json",
            )
            val obj = JSONObject(resp.text)
            if (obj.optInt("code", -1) != 0) {
                val msg = obj.optString("message", "")
                if (msg.contains("密码") || msg.contains("提取") || s.password.isEmpty()) {
                    throw PasswordRequiredException("夸克分享需要提取码或提取码不正确（${msg.ifBlank { obj.optInt("code") }}）")
                }
                throw WebViewTakeoverException(s.link.url, "夸克令牌获取失败：$msg")
            }
            stoken = obj.optJSONObject("data")?.optString("stoken").orEmpty()
            s.ctx["stoken"] = stoken
            CookieVault.save(appContext, if (isUc) "quark" else "quark", s.cookies)
        }
        val pdir = parentKey ?: "0"
        val url = "$apiBase/share/sharepage/detail?$common&pwd_id=${URLEncoder.encode(pid, "UTF-8")}" +
            "&stoken=" + URLEncoder.encode(stoken, "UTF-8") +
            "&pdir_fid=" + URLEncoder.encode(pdir, "UTF-8") +
            "&force=0&_page=1&_size=100&_fetch_banner=0&_fetch_share=1&_fetch_total=1&_sort=file_type:asc,file_name:asc"
        val resp = DriveHttp.request(url, headers = headers(s), cookies = s.cookies)
        val obj = JSONObject(resp.text)
        if (obj.optInt("code", -1) != 0) {
            throw IllegalStateException("夸克目录读取失败：${obj.optString("message")}")
        }
        val list = obj.optJSONObject("data")?.optJSONArray("list") ?: JSONArray()
        val out = ArrayList<DriveNode>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            out.add(
                DriveNode(
                    id = o.optString("fid"),
                    name = o.optString("file_name"),
                    size = o.optLong("size", 0L),
                    isDir = o.optBoolean("dir", false) || o.optInt("file_type", 1) == 0,
                    extra = mapOf("fidToken" to o.optString("share_fid_token"), "pdirFid" to pdir),
                )
            )
        }
        return out.sortedWith(compareByDescending<DriveNode> { it.isDir }.thenBy { it.name })
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        val s = session
        if (s.ctx["stoken"] == null) list(s, null)
        val hasLogin = s.cookies.allCookiesString().let { it.contains("__pus=") || it.contains("__puus=") || it.contains("kps=") }
        if (!hasLogin) {
            // 少数分享详情里直接带 download_url
            val direct = runCatching {
                val pid = s.ctx["pwdId"]!!
                val st = URLEncoder.encode(s.ctx["stoken"]!!, "UTF-8")
                val r = DriveHttp.request("$apiBase/share/sharepage/detail?$common&pwd_id=$pid&stoken=$st&pdir_fid=0&_page=1&_size=100&_fetch_banner=0&_fetch_share=1&_fetch_total=1", headers = headers(s), cookies = s.cookies)
                val arr = JSONObject(r.text).optJSONObject("data")?.optJSONArray("list")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i)
                        if (o?.optString("fid") == node.id) return@runCatching o.optString("download_url").ifBlank { o.optString("web_content_link") }
                    }
                }
                null
            }.getOrNull()
            if (!direct.isNullOrBlank()) {
                return DriveHttp.downloadCandidates(listOf(DriveHttp.Candidate(direct, BROWSER_UA, s.link.url)), destDir, s.cookies, node.name, onProgress)
            }
            throw LoginRequiredException(s.link.url, "夸克网盘转存/下载需要登录 Cookie。请点「登录夸克网盘」在网页里扫码登录后再试")
        }
        try {
            // 1. 转存到根目录
            val saveBody = JSONObject()
                .put("fid_list", JSONArray().put(node.id))
                .put("fid_token_list", JSONArray().put(node.extra["fidToken"] ?: ""))
                .put("to_pdir_fid", "0")
                .put("pwd_id", s.ctx["pwdId"])
                .put("stoken", s.ctx["stoken"])
                .put("pdir_fid", "0")
                .put("scene", "link")
                .toString()
            val saveResp = DriveHttp.request(
                "$apiBase/share/sharepage/save?$common", method = "POST",
                body = saveBody.toByteArray(Charsets.UTF_8),
                headers = headers(s) + mapOf("Content-Type" to "application/json"),
                cookies = s.cookies, contentType = "application/json",
            )
            val taskId = JSONObject(saveResp.text).optJSONObject("data")?.optString("task_id").orEmpty()
            if (taskId.isBlank()) throw IllegalStateException("夸克转存失败：${JSONObject(saveResp.text).optString("message")}")
            var savedFid: String? = null
            for (i in 0 until 15) {
                Thread.sleep(700)
                val tResp = DriveHttp.request(
                    "$apiBase/task?$common&task_id=$taskId&retry_index=$i",
                    headers = headers(s), cookies = s.cookies,
                )
                val data = JSONObject(tResp.text).optJSONObject("data")
                if (data?.optInt("status", 0) == 2) {
                    savedFid = data.optJSONArray("save_as_top_fids")?.optString(0)
                        ?: data.optJSONObject("save_as")?.optJSONArray("save_as_top_fids")?.optString(0)
                    break
                }
            }
            val fid = savedFid ?: throw IllegalStateException("夸克转存任务超时未完成")
            // 2. 获取下载地址
            val dlBody = JSONObject().put("fids", JSONArray().put(fid)).put("to_pdir_fid", "0").toString()
            val dlResp = DriveHttp.request(
                "$apiBase/file/download?$common", method = "POST",
                body = dlBody.toByteArray(Charsets.UTF_8),
                headers = headers(s) + mapOf("Content-Type" to "application/json"),
                cookies = s.cookies, contentType = "application/json",
            )
            val dlUrl = JSONObject(dlResp.text).optJSONObject("data")?.optJSONArray("list")?.optJSONObject(0)?.optString("download_url").orEmpty()
            if (dlUrl.isBlank()) throw IllegalStateException("夸克未返回 download_url")
            // 3. 后台删除临时转存文件
            Thread {
                runCatching {
                    val delBody = JSONObject().put("action", "delete").put("filelist", JSONArray().put(fid)).put("exclude_fids", JSONArray()).toString()
                    DriveHttp.request("$apiBase/file/delete?$common", method = "POST", body = delBody.toByteArray(Charsets.UTF_8), headers = headers(s) + mapOf("Content-Type" to "application/json"), cookies = s.cookies, contentType = "application/json")
                }
            }.start()
            return DriveHttp.downloadCandidates(
                listOf(DriveHttp.Candidate(dlUrl, BROWSER_UA, s.link.url)),
                destDir, s.cookies, node.name, onProgress,
            )
        } catch (e: Exception) {
            throw WebViewTakeoverException(s.link.url, "夸克 API 下载失败（${e.message}），可在内置网页里点击下载由阅美接管", true)
        }
    }
}

/** 阿里云盘（Alipan）。 */
class AlipanClient(private val appContext: Context) : DriveClient {
    private fun shareId(url: String): String {
        val seg = Uri.parse(url).path.orEmpty().trim('/').split('/')
        val idx = seg.indexOf("s")
        return if (idx >= 0 && seg.size > idx + 1) seg[idx + 1] else seg.lastOrNull { it.isNotBlank() }.orEmpty()
    }

    private fun accessToken(s: ShareContext): String? {
        val cookieTk = s.cookies.get("alipan_token") ?: s.cookies.get("access_token")
        if (!cookieTk.isNullOrBlank() && cookieTk.length > 30) return cookieTk
        val sp = appContext.getSharedPreferences("netdisk_extra", Context.MODE_PRIVATE).getString("alipan_access_token", null)
        return sp?.takeIf { it.isNotBlank() }
    }

    private suspend fun ensureShareToken(s: ShareContext) {
        if (!s.ctx["shareToken"].isNullOrBlank()) return
        val resp = DriveHttp.request(
            "https://api.alipan.com/v2/share_link/get_share_token",
            method = "POST",
            body = JSONObject().put("share_id", s.ctx["shareId"]).put("share_pwd", s.password).toString().toByteArray(Charsets.UTF_8),
            headers = mapOf(
                "Referer" to "https://www.alipan.com/",
                "X-Canary" to "client=web,app=share,version=v2.3.1",
                "Content-Type" to "application/json",
            ),
            cookies = s.cookies,
            contentType = "application/json",
        )
        val obj = JSONObject(resp.text)
        val token = obj.optString("share_token")
        if (token.isBlank()) {
            val code = obj.optString("code")
            if (code.contains("SharePwd", true) || s.password.isEmpty()) {
                throw PasswordRequiredException("阿里云盘需要提取码或提取码错误（${obj.optString("message")}）")
            }
            throw WebViewTakeoverException(s.link.url, "阿里云盘分享令牌失败：${obj.optString("message")}")
        }
        s.ctx["shareToken"] = token
    }

    override suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode> {
        val s = session
        s.ctx["shareId"] = s.ctx["shareId"] ?: shareId(s.link.url)
        ensureShareToken(s)
        val body = JSONObject()
            .put("share_id", s.ctx["shareId"])
            .put("parent_file_id", parentKey ?: "root")
            .put("limit", 100)
            .put("order_by", "name")
            .put("order_direction", "ASC")
            .toString()
        val resp = DriveHttp.request(
            "https://api.alipan.com/adrive/v3/file/list",
            method = "POST", body = body.toByteArray(Charsets.UTF_8),
            headers = mapOf(
                "Referer" to "https://www.alipan.com/",
                "X-Canary" to "client=web,app=share,version=v2.3.1",
                "x-share-token" to s.ctx["shareToken"]!!,
                "Content-Type" to "application/json",
            ),
            cookies = s.cookies, contentType = "application/json",
        )
        val obj = JSONObject(resp.text)
        val items = obj.optJSONArray("items")
        if (items == null) {
            throw WebViewTakeoverException(s.link.url, "阿里云盘目录读取失败：${obj.optString("message")}")
        }
        val out = ArrayList<DriveNode>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            out.add(
                DriveNode(
                    id = o.optString("file_id"),
                    name = o.optString("name"),
                    size = o.optLong("size", 0L),
                    isDir = o.optString("type") == "folder",
                    extra = mapOf("drive_id" to o.optString("drive_id")),
                )
            )
        }
        return out.sortedWith(compareByDescending<DriveNode> { it.isDir }.thenBy { it.name })
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        val s = session
        ensureShareToken(s)
        val candidates = ArrayList<DriveHttp.Candidate>()
        // 尝试分享直链（有时无需登录即可拿到）
        runCatching {
            val body = JSONObject()
                .put("share_id", s.ctx["shareId"])
                .put("file_id", node.id)
                .put("expire_sec", 14400)
                .toString()
            val tk = accessToken(s)
            val resp = DriveHttp.request(
                "https://api.alipan.com/v2/file/get_share_link_download_url",
                method = "POST", body = body.toByteArray(Charsets.UTF_8),
                headers = mapOf(
                    "Referer" to "https://www.alipan.com/",
                    "x-share-token" to s.ctx["shareToken"]!!,
                    "Content-Type" to "application/json",
                ) + if (tk != null) mapOf("Authorization" to "Bearer $tk") else emptyMap(),
                cookies = s.cookies, contentType = "application/json",
            )
            val u = JSONObject(resp.text).optString("download_url")
            if (u.isNotBlank()) candidates.add(DriveHttp.Candidate(u, BROWSER_UA, "https://www.alipan.com/"))
        }

        // 转存到个人网盘后下载
        val tk = accessToken(s)
        if (tk != null) {
            try {
                val user = DriveHttp.request(
                    "https://api.alipan.com/v2/user/get", method = "POST", body = "{}".toByteArray(),
                    headers = mapOf("Authorization" to "Bearer $tk", "Content-Type" to "application/json"),
                    contentType = "application/json",
                )
                val driveId = JSONObject(user.text).optString("default_drive_id")
                val tmpName = "阅美临时_${System.currentTimeMillis()}"
                val mkResp = DriveHttp.request(
                    "https://api.alipan.com/adrive/v2/file/createWithFolders",
                    method = "POST",
                    body = JSONObject().put("drive_id", driveId).put("parent_file_id", "root").put("name", tmpName).put("type", "folder").put("check_name_mode", "refuse").toString().toByteArray(Charsets.UTF_8),
                    headers = mapOf("Authorization" to "Bearer $tk", "Content-Type" to "application/json"), contentType = "application/json",
                )
                val folderId = JSONObject(mkResp.text).optString("file_id")
                val srcDriveId = node.extra["drive_id"]?.takeIf { it.isNotBlank() } ?: driveId
                val copyBody = JSONObject().put("drive_id", srcDriveId).put("to_drive_id", driveId).put("file_id", node.id).put("to_parent_file_id", folderId).put("auto_rename", false).toString()
                val copyResp = DriveHttp.request(
                    "https://api.alipan.com/v2/file/copy", method = "POST",
                    body = copyBody.toByteArray(Charsets.UTF_8),
                    headers = mapOf("Authorization" to "Bearer $tk", "x-share-token" to s.ctx["shareToken"]!!, "Content-Type" to "application/json"), contentType = "application/json",
                )
                val newFid = JSONObject(copyResp.text).optString("file_id")
                if (newFid.isNotBlank()) {
                    val dlResp = DriveHttp.request(
                        "https://api.alipan.com/v2/file/get_download_url", method = "POST",
                        body = JSONObject().put("drive_id", driveId).put("file_id", newFid).toString().toByteArray(Charsets.UTF_8),
                        headers = mapOf("Authorization" to "Bearer $tk", "Content-Type" to "application/json"), contentType = "application/json",
                    )
                    val u = JSONObject(dlResp.text).optString("url")
                    if (u.isNotBlank()) candidates.add(0, DriveHttp.Candidate(u, BROWSER_UA, "https://www.alipan.com/"))
                }
                Thread {
                    runCatching {
                        DriveHttp.request(
                            "https://api.alipan.com/v2/recyclebin/trash", method = "POST",
                            body = JSONObject().put("drive_id", driveId).put("file_id", folderId).toString().toByteArray(Charsets.UTF_8),
                            headers = mapOf("Authorization" to "Bearer $tk", "Content-Type" to "application/json"), contentType = "application/json",
                        )
                    }
                }.start()
            } catch (_: Exception) {
            }
        }
        if (candidates.isNotEmpty()) {
            try {
                return DriveHttp.downloadCandidates(candidates, destDir, s.cookies, node.name, onProgress)
            } catch (_: Exception) {
            }
        }
        throw LoginRequiredException(
            s.link.url,
            if (tk == null) "阿里云盘下载需要登录 Token。请在「网盘账号登录」登录阿里云盘或粘贴 AccessToken，或使用内置网页下载"
            else "阿里云盘直链不可用，请改用内置网页下载"
        )
    }
}

/** 迅雷云盘（Orange p3/b0 r2 请求头 + J0 浏览 + Z0 临时转存）。 */
class XunleiClient(private val appContext: Context) : DriveClient {
    private val clientId = "Xqp0kJBXWhwaTpB6"
    private val sp get() = appContext.getSharedPreferences("netdisk_extra", Context.MODE_PRIVATE)

    fun saveAccessToken(token: String) {
        sp.edit().putString("xunlei_access_token", token).apply()
    }

    fun getAccessToken(s: ShareContext): String? {
        return sp.getString("xunlei_access_token", null)?.takeIf { it.isNotBlank() }
            ?: s.ctx["accessToken"]?.takeIf { it.isNotBlank() }
    }

    private fun headers(s: ShareContext): Map<String, String> {
        val tk = getAccessToken(s)
        val h = LinkedHashMap<String, String>()
        h["Origin"] = "https://pan.xunlei.com"
        h["Referer"] = "https://pan.xunlei.com/"
        h["x-client-id"] = clientId
        h["x-device-id"] = s.ctx.getOrPut("deviceId") { java.util.UUID.randomUUID().toString().replace("-", "") }
        s.ctx["captchaToken"]?.let { h["x-captcha-token"] = it }
        if (tk != null) h["Authorization"] = "Bearer $tk"
        return h
    }

    override suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode> {
        val s = session
        val shareId = s.ctx["shareId"] ?: run {
            val seg = Uri.parse(s.link.url).path.orEmpty().trim('/').split('/')
            val idx = seg.indexOf("s")
            val id = if (idx >= 0 && seg.size > idx + 1) seg[idx + 1] else seg.lastOrNull { it.isNotBlank() }.orEmpty()
            s.ctx["shareId"] = id
            id
        }
        s.ctx["passCode"] = s.password
        val parentPart = if (!parentKey.isNullOrBlank()) "&parent_id=$parentKey" else ""
        val url = "https://api-pan.xunlei.com/drive/v1/share?share_id=$shareId&pass_code=${URLEncoder.encode(s.password, "UTF-8")}&limit=100&thumbnail_size=SIZE_SMALL$parentPart"
        val resp = DriveHttp.request(url, headers = headers(s), cookies = s.cookies)
        val obj = runCatching { JSONObject(resp.text) }.getOrNull() ?: throw IllegalStateException("迅雷响应解析失败")
        val err = obj.optString("error").ifBlank { obj.optString("error_code") }
        if (err == "PASS_CODE_EMPTY" || err == "PASS_CODE_ERROR") {
            val pct = obj.optString("pass_code_token")
            if (pct.isNotBlank()) s.ctx["passCodeToken"] = pct
            throw PasswordRequiredException("请输入或核对迅雷云盘提取码")
        }
        val data = obj.optJSONObject("data")
        if (err.isNotBlank() && err != "0" && data == null) {
            if (err == "unauthenticated" || err.contains("captcha", true)) {
                throw LoginRequiredException(s.link.url, "迅雷要求登录或人机验证：${obj.optString("error_description")}")
            }
            throw WebViewTakeoverException(s.link.url, "迅雷分享读取失败：${obj.optString("error_description").ifBlank { err }}")
        }
        val passToken = obj.optString("pass_code_token")
        if (passToken.isNotBlank()) s.ctx["passCodeToken"] = passToken
        val files = data?.optJSONArray("files") ?: obj.optJSONArray("files") ?: JSONArray()
        val out = ArrayList<DriveNode>()
        for (i in 0 until files.length()) {
            val o = files.optJSONObject(i) ?: continue
            val links = o.optJSONObject("links")
            val webLink = o.optString("web_content_link").ifBlank { links?.optString("application") ?: links?.optString("web_content_link") ?: "" }
            out.add(
                DriveNode(
                    id = o.optString("id"),
                    name = o.optString("name", "文件"),
                    size = o.optLong("size", 0L),
                    isDir = o.optString("kind") == "drive#folder",
                    extra = mapOf(
                        "web_content_link" to webLink,
                        "passCodeToken" to s.ctx["passCodeToken"].orEmpty(),
                    ),
                )
            )
        }
        return out.sortedWith(compareByDescending<DriveNode> { it.isDir }.thenBy { it.name })
    }

    override suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File {
        val s = session
        val direct = node.extra["web_content_link"]
        if (!direct.isNullOrBlank()) {
            try {
                return DriveHttp.downloadCandidates(
                    listOf(DriveHttp.Candidate(direct, BROWSER_UA, "https://pan.xunlei.com/")),
                    destDir, s.cookies, node.name, onProgress,
                )
            } catch (_: Exception) {
            }
        }
        if (getAccessToken(s) == null) {
            throw LoginRequiredException(s.link.url, "迅雷云盘需要登录 Token 才能转存下载。请点「登录迅雷网盘」登录后重试，或改用内置网页下载")
        }
        try {
            val body = JSONObject()
                .put("to_parent_id", "0")
                .put("share_id", s.ctx["shareId"])
                .put("pass_code_token", s.ctx["passCodeToken"] ?: node.extra["passCodeToken"] ?: "")
                .put("file_ids", JSONArray().put(node.id))
                .put("parent_ids", JSONArray().put("0"))
                .toString()
            val r = DriveHttp.request(
                "https://api-pan.xunlei.com/drive/v1/share/restore",
                method = "POST", body = body.toByteArray(Charsets.UTF_8),
                headers = headers(s) + mapOf("Content-Type" to "application/json"),
                cookies = s.cookies, contentType = "application/json",
            )
            val restoreFid = JSONObject(r.text).optString("restore_file_id").ifBlank { JSONObject(r.text).optJSONArray("restore_file_ids")?.optString(0).orEmpty() }
            Thread.sleep(1200)
            val fResp = DriveHttp.request(
                "https://api-pan.xunlei.com/drive/v1/files?parent_id=0&limit=100",
                headers = headers(s), cookies = s.cookies,
            )
            val arr = JSONObject(fResp.text).optJSONArray("files")
            var link: String? = null
            var foundId: String? = restoreFid
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i)
                    if (o != null && (foundId.isNullOrBlank() && o.optString("name") == node.name || o.optString("id") == foundId)) {
                        link = o.optString("web_content_link")
                        foundId = o.optString("id")
                        break
                    }
                }
            }
            if (link.isNullOrBlank()) throw IllegalStateException("未能获取迅雷下载地址")
            val finalFid = foundId
            Thread {
                runCatching {
                    if (!finalFid.isNullOrBlank()) {
                        DriveHttp.request(
                            "https://api-pan.xunlei.com/drive/v1/files:batchTrash",
                            method = "POST",
                            body = JSONObject().put("ids", JSONArray().put(finalFid)).toString().toByteArray(Charsets.UTF_8),
                            headers = headers(s) + mapOf("Content-Type" to "application/json"), cookies = s.cookies, contentType = "application/json",
                        )
                    }
                }
            }.start()
            return DriveHttp.downloadCandidates(
                listOf(DriveHttp.Candidate(link, BROWSER_UA, "https://pan.xunlei.com/")),
                destDir, s.cookies, node.name, onProgress,
            )
        } catch (e: Exception) {
            throw WebViewTakeoverException(s.link.url, "迅雷 API 下载失败（${e.message}），可在内置网页点击下载由阅美接管", true)
        }
    }
}
