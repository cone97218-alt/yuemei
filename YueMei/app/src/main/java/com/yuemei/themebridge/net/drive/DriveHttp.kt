package com.yuemei.themebridge.net.drive

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.yuemei.themebridge.model.LinkKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

const val BROWSER_UA: String =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
const val ANDROID_UA: String =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

class HttpResp(
    val code: Int,
    val headers: Map<String, List<String>>,
    val body: ByteArray,
    val finalUrl: String,
    val setCookies: List<String>,
) {
    val text: String get() = String(body, StandardCharsets.UTF_8)
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()
    val contentType: String get() = header("Content-Type").orEmpty()
}

/** 简单的 Cookie 容器（按 domain 存储 hostOnly 与 domain cookie），自动吸收 Set-Cookie。 */
class CookieStore(initial: Map<String, MutableMap<String, String>> = mutableMapOf()) {
    /** domain（小写，不带前导点） -> (name -> value) */
    val jar: MutableMap<String, MutableMap<String, String>> = initial.mapValuesTo(LinkedHashMap()) { LinkedHashMap(it.value) }

    @Synchronized
    fun absorb(setCookies: List<String>, requestHost: String) {
        for (sc in setCookies) {
            val first = sc.split(';').firstOrNull()?.trim() ?: continue
            val eq = first.indexOf('=')
            if (eq <= 0) continue
            val name = first.substring(0, eq).trim()
            val value = first.substring(eq + 1).trim()
            var domain = requestHost.lowercase()
            var remove = false
            for (attr in sc.split(';').drop(1)) {
                val a = attr.trim()
                if (a.startsWith("Domain=", true)) {
                    domain = a.substringAfter('=').trim().lowercase().trimStart('.')
                } else if (a.equals("Secure", true) || a.equals("HttpOnly", true)) {
                    // ignore flags
                }
            }
            if (domain.isBlank()) domain = requestHost.lowercase()
            if (value.isEmpty() || sc.contains("Max-Age=0", true)) {
                remove = true
            }
            val map = jar.getOrPut(domain) { LinkedHashMap() }
            if (remove) map.remove(name) else map.put(name, value)
            // 同时维护父域同名副本，方便子域请求（如 d.pcs.baidu.com 共享 pan.baidu.com 的 Cookie）
            if (domain.startsWith("pan.baidu")) {
                jar.getOrPut(".baidu.com") { LinkedHashMap() }[name] = value
            }
        }
    }

    @Synchronized
    fun cookieHeaderFor(url: String): String {
        val host = runCatching { URL(url).host.lowercase() }.getOrDefault("")
        val merged = LinkedHashMap<String, String>()
        for ((domain, map) in jar) {
            val d = domain.trimStart('.')
            if (host == d || host.endsWith(".$d") || (d == "baidu.com" && (host.endsWith(".baidu.com") || host == "baidu.com"))) {
                for ((k, v) in map) merged[k] = v
            }
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    @Synchronized
    fun get(name: String): String? {
        for (map in jar.values) if (map.containsKey(name)) return map[name]
        return null
    }

    @Synchronized
    fun put(url: String, cookieString: String) {
        val host = runCatching { URL(url).host }.getOrDefault("")
        val list = cookieString.split(';').map { it.trim() }.filter { it.contains('=') }.map { "$it; Path=/" }
        absorb(list, host)
    }

    @Synchronized
    fun allCookiesString(): String {
        val merged = LinkedHashMap<String, String>()
        for (map in jar.values) merged.putAll(map)
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    @Synchronized
    fun toSerializable(): Map<String, Map<String, String>> = jar.mapValues { LinkedHashMap(it.value) }
}

object CookieVault {
    private const val PREF = "netdisk_cookies_v1"

    fun prefKeyForKind(kindName: String): String = when (kindName) {
        "BAIDU" -> "baidu"
        "QUARK" -> "quark"
        "UC" -> "quark"
        "XUNLEI" -> "xunlei"
        "ALIYUN" -> "alipan"
        "PAN123" -> "123pan"
        "PAN115" -> "115"
        "C189" -> "189"
        "C139" -> "139"
        else -> kindName.lowercase()
    }

    fun load(context: Context, key: String): CookieStore {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(key, null)
        val cs = CookieStore()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val obj = JSONObject(raw)
                for (domain in obj.keys()) {
                    val sub = obj.getJSONObject(domain)
                    val m = LinkedHashMap<String, String>()
                    for (k in sub.keys()) m[k] = sub.getString(k)
                    cs.jar[domain] = m
                }
            }
        }
        return cs
    }

    fun save(context: Context, key: String, cs: CookieStore) {
        val obj = JSONObject()
        for ((domain, map) in cs.jar) {
            val sub = JSONObject()
            for ((k, v) in map) sub.put(k, v)
            obj.put(domain, sub)
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(key, obj.toString()).apply()
        syncToWebView(cs)
    }

    /** 把持久 Cookie 注入 WebView CookieManager（让内置网页登录与 API 共享登录态）。 */
    fun syncToWebView(cs: CookieStore) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            for ((domain, map) in cs.jar) {
                val d = domain.trimStart('.')
                val suffix = if (domain.startsWith(".")) "; Domain=.$d" else ""
                for ((k, v) in map) {
                    cm.setCookie("https://$d/", "$k=$v; Path=/$suffix; Secure")
                }
            }
            cm.flush()
        }
    }

    /** 从 WebView CookieManager 抓取指定站点 Cookie 存回 CookieStore。 */
    fun syncFromWebView(url: String, cs: CookieStore) {
        runCatching {
            val cm = CookieManager.getInstance()
            val host = Uri.parse(url).host ?: return
            val raw = cm.getCookie("https://$host/") ?: cm.getCookie(url) ?: return
            cs.put(url, raw)
            // 同时把顶级域 Cookie 一并抓取（例如 .baidu.com 下的 BDUSS 在 pan.baidu.com 上可见，但部分 Cookie 在 passport.baidu.com）
            val parts = host.split('.')
            if (parts.size >= 2) {
                val root = parts.takeLast(2).joinToString(".")
                val top = cm.getCookie("https://$root/") ?: cm.getCookie("https://.$root/")
                if (!top.isNullOrBlank()) {
                    val attrs = top.split(';').map { it.trim() }.filter { it.contains('=') }.map { "$it; Domain=.$root; Path=/" }
                    cs.absorb(attrs, root)
                }
            }
        }
    }

    /**
     * 与 Orange 一致：先 flush CookieManager，再逐个读取该网盘所有相关域名的 Cookie 合并去重写入 CookieStore。
     * 这样 passport / pan / baidu.com 等域下的登录 Cookie 都能完整保存。
     */
    fun syncFromWebViewAll(kind: LinkKind, cs: CookieStore) {
        runCatching { CookieManager.getInstance().flush() }
        val cm = CookieManager.getInstance()
        for (url in DriveManager.cookieDomains(kind)) {
            val raw = runCatching { cm.getCookie(url) }.getOrNull()?.trim().orEmpty()
            if (raw.isEmpty()) continue
            val host = runCatching { Uri.parse(url).host }.getOrNull().orEmpty()
            if (host.isEmpty()) continue
            val root = host.split('.').takeLast(2).joinToString(".")
            val attrs = raw.split(';').map { it.trim() }.filter { it.contains('=') }
                .map { "$it; Domain=.$root; Path=/" }
            if (attrs.isNotEmpty()) cs.absorb(attrs, root)
        }
    }

    /** 从一组 Cookie 字符串解析为可写入 CookieVault 的结构。 */
    fun absorbRawCookieString(cs: CookieStore, url: String, raw: String?) {
        if (raw.isNullOrBlank()) return
        val host = Uri.parse(url).host ?: return
        cs.put(url, raw)
        // 百度/夸克等根域 Cookie 同步
        val parts = host.split('.')
        if (parts.size >= 2) {
            val root = parts.takeLast(2).joinToString(".")
            for (piece in raw.split(';')) {
                val p = piece.trim()
                val eq = p.indexOf('=')
                if (eq > 0) {
                    val n = p.substring(0, eq)
                    val v = p.substring(eq + 1)
                    cs.absorb(listOf("$n=$v; Domain=.$root; Path=/"), root)
                }
            }
        }
    }

    fun hasLoginCookie(context: Context, kindName: String): Boolean {
        val key = prefKeyForKind(kindName)
        val cs = load(context, key)
        return when (key) {
            "baidu" -> !cs.get("BDUSS").isNullOrBlank()
            "quark" -> !cs.get("__pus").isNullOrBlank() || !cs.get("kps").isNullOrBlank()
            "xunlei" -> !cs.get("xluser-ssl").isNullOrBlank() || !cs.get("access_token").isNullOrBlank()
            "alipan" -> !cs.get("access_token").isNullOrBlank() || !cs.get("alipan_token").isNullOrBlank() || !cs.get("token").isNullOrBlank()
            "115" -> !cs.get("UID").isNullOrBlank()
            "189" -> !cs.get("JSESSIONID").isNullOrBlank()
            else -> cs.allCookiesString().isNotBlank()
        }
    }

    fun clear(context: Context, key: String) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(key).apply()
    }
}

object DriveHttp {

    fun formBody(params: Map<String, String>): ByteArray =
        params.entries.joinToString("&") { "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}" }
            .toByteArray(StandardCharsets.UTF_8)

    fun request(
        url: String,
        method: String = "GET",
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
        cookies: CookieStore? = null,
        timeoutMs: Int = 20000,
        followRedirects: Boolean = true,
        maxBodyBytes: Long = 32L * 1024 * 1024,
        contentType: String? = null,
    ): HttpResp {
        var currentUrl = url
        var currentMethod = method.uppercase()
        var currentBody = body
        var redirects = 0
        while (true) {
            val conn = URL(currentUrl).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = timeoutMs
            conn.readTimeout = maxOf(timeoutMs, 45000)
            conn.requestMethod = currentMethod
            conn.setRequestProperty("User-Agent", headers["User-Agent"] ?: headers["user-agent"] ?: BROWSER_UA)
            conn.setRequestProperty("Accept", headers["Accept"] ?: headers["accept"] ?: "*/*")
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            if (contentType != null) conn.setRequestProperty("Content-Type", contentType)
            else if (currentBody != null) conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
            for ((k, v) in headers) {
                if (!k.equals("User-Agent", true) && !k.equals("Accept", true) && !k.equals("Content-Type", true)) {
                    conn.setRequestProperty(k, v)
                }
            }
            val ck = cookies?.cookieHeaderFor(currentUrl)
            val mergedCk = StringBuilder()
            if (!headers["Cookie"].isNullOrBlank()) mergedCk.append(headers["Cookie"])
            if (!ck.isNullOrBlank()) {
                if (mergedCk.isNotEmpty()) mergedCk.append("; ")
                mergedCk.append(ck)
            }
            if (mergedCk.isNotEmpty()) conn.setRequestProperty("Cookie", mergedCk.toString())

            if (currentBody != null && currentMethod != "GET" && currentMethod != "HEAD") {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(currentBody.size)
                conn.outputStream.use { it.write(currentBody) }
            }

            val code = conn.responseCode
            val headerFields = LinkedHashMap<String, List<String>>()
            for ((k, v) in conn.headerFields) {
                if (k != null && v != null) headerFields[k] = v
            }
            val setCookies = (conn.getHeaderFields()["Set-Cookie"] ?: conn.getHeaderFields()["set-cookie"] ?: emptyList()).toList()
            cookies?.absorb(setCookies, runCatching { URL(currentUrl).host }.getOrDefault(""))

            if (followRedirects && code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (!loc.isNullOrBlank() && redirects < 10) {
                    redirects++
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    if (code == 301 || code == 302 || code == 303) {
                        currentMethod = "GET"
                        currentBody = null
                    }
                    continue
                }
            }

            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: runCatching { conn.inputStream }.getOrNull())
            val bytes = stream?.use { readLimited(it, maxBodyBytes) } ?: ByteArray(0)
            conn.disconnect()
            return HttpResp(code, headerFields, bytes, currentUrl, setCookies)
        }
    }

    private fun readLimited(input: InputStream, maxBytes: Long): ByteArray {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(32768)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                bos.write(buf, 0, buf.size - (total - maxBytes).toInt().coerceIn(0, buf.size))
                break
            }
            bos.write(buf, 0, n)
        }
        return bos.toByteArray()
    }

    /**
     * 用指定候选地址与 UA 依次尝试下载文件。
     * 先用 Range: bytes=0-1023 探测真实内容（避开百度等网盘返回 HTML/JSON 错误页），通过后流式下载完整文件。
     */
    data class Candidate(val url: String, val userAgent: String = BROWSER_UA, val referer: String? = null, val extraHeaders: Map<String, String> = emptyMap())

    fun downloadCandidates(
        candidates: List<Candidate>,
        destDir: File,
        cookies: CookieStore? = null,
        fileNameHint: String? = null,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): File {
        destDir.mkdirs()
        val errors = ArrayList<String>()
        for (cand in candidates) {
            try {
                // 不再单独发一次 Range 探测请求：streamDownload 会在读取开头时校验状态码、Content-Type 与文件头，
                // 是网页/JSON 错误页就直接抛错换下一个候选，省掉每个文件一次 RTT。
                val file = streamDownload(cand, destDir, cookies, fileNameHint, onProgress)
                return file
            } catch (e: Exception) {
                errors.add(e.message ?: e.javaClass.simpleName)
            }
        }
        throw IllegalStateException("所有下载通道均失败：" + errors.take(3).joinToString("；"))
    }

    private fun probe(cand: Candidate, cookies: CookieStore?): Boolean {
        return try {
            val conn = URL(cand.url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 6000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", cand.userAgent)
            conn.setRequestProperty("Range", "bytes=0-1023")
            conn.setRequestProperty("Accept", "*/*")
            cand.referer?.let { conn.setRequestProperty("Referer", it) }
            cand.extraHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            cookies?.cookieHeaderFor(cand.url)?.let { conn.setRequestProperty("Cookie", it) }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return false
            }
            val ct = conn.contentType.orEmpty().lowercase()
            val dispo = conn.getHeaderField("Content-Disposition").orEmpty()
            val stream = conn.inputStream
            val first = ByteArray(64)
            val n = runCatching { stream.read(first) }.getOrDefault(-1)
            runCatching { stream.close() }
            conn.disconnect()
            if (n <= 0) return false
            if (ct.contains("text/html") || ct.contains("application/json")) return false
            val head = String(first, 0, n.coerceAtMost(64), StandardCharsets.ISO_8859_1).trimStart()
            if (head.startsWith("<html", true) || head.startsWith("<!doctype", true) || head.startsWith("{\"errno\"", true) || head.startsWith("{\"error\"", true)) return false
            if (dispo.isNotBlank() || ct.contains("octet-stream") || ct.contains("zip") || first[0] == 'P'.code.toByte() || code == 206) return true
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun streamDownload(
        cand: Candidate,
        destDir: File,
        cookies: CookieStore?,
        fileNameHint: String?,
        onProgress: ((Long, Long) -> Unit)?,
    ): File {
        val conn = URL(cand.url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 10000
        conn.readTimeout = 60000
        conn.setRequestProperty("User-Agent", cand.userAgent)
        conn.setRequestProperty("Accept", "*/*")
        cand.referer?.let { conn.setRequestProperty("Referer", it) }
        cand.extraHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        cookies?.cookieHeaderFor(cand.url)?.let { conn.setRequestProperty("Cookie", it) }

        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val dispo = conn.getHeaderField("Content-Disposition").orEmpty()
            val ct = conn.contentType.orEmpty()
            if (ct.contains("text/html") || ct.contains("application/json")) {
                throw IllegalStateException("下载返回了网页而非文件（可能被限流或需要登录）")
            }
            val name = fileNameHint?.takeIf { it.isNotBlank() && !it.contains('/') }
                ?: fileNameFrom(dispo, conn.url?.path.orEmpty(), ct)
            val out = uniqueFile(destDir, sanitizeFileName(name))
            val total = conn.contentLengthLong
            var done = 0L
            var lastReport = 0L
            var checkedHead = false
            try {
                conn.inputStream.use { input ->
                    FileOutputStream(out).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (!checkedHead) {
                                checkedHead = true
                                val head = String(buf, 0, minOf(n, 64), StandardCharsets.ISO_8859_1).trimStart()
                                if (head.startsWith("<html", true) || head.startsWith("<!doctype", true) ||
                                    head.startsWith("{\"errno\"", true) || head.startsWith("{\"error\"", true) ||
                                    head.startsWith("{\"error_code\"", true)
                                ) {
                                    throw IllegalStateException("下载返回了错误页而非文件（可能被限流或需要登录）")
                                }
                            }
                            done += n
                            output.write(buf, 0, n)
                            if (done - lastReport >= 128 * 1024) {
                                lastReport = done
                                onProgress?.invoke(done, total)
                            }
                        }
                        onProgress?.invoke(done, total)
                    }
                }
            } catch (e: Exception) {
                runCatching { out.delete() }
                throw e
            }
            if (out.length() == 0L) {
                out.delete()
                throw IllegalStateException("下载内容为空")
            }
            return out
        } finally {
            conn.disconnect()
        }
    }

    fun uniqueFile(dir: File, name: String): File {
        val f = File(dir, name)
        if (!f.exists()) return f
        val stem = name.substringBeforeLast('.')
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var i = 2
        while (File(dir, "${stem}_$i$ext").exists()) i++
        return File(dir, "${stem}_$i$ext")
    }

    fun sanitizeFileName(name: String): String {
        val clean = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(120)
        return if (clean.isBlank() || clean == ".") "download.bin" else clean
    }

    private fun fileNameFrom(disposition: String, path: String, contentType: String): String {
        val fromHeader = Regex("""filename\*?=(?:UTF-8''|")?([^";]+)""", RegexOption.IGNORE_CASE)
            .find(disposition)?.groupValues?.get(1)?.let {
                runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
            }
        val fromPath = path.substringAfterLast('/').takeIf { it.isNotBlank() && it.contains('.') }
        val name = (fromHeader ?: fromPath ?: "download.bin")
        return sanitizeFileName(name)
    }
}

fun JSONObject.strOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() && it != "null" } else null
