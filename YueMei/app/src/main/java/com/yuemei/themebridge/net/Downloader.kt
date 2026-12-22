package com.yuemei.themebridge.net

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 轻量直链下载器（仅处理无需登录的直链；网盘分享页不在能力范围内）。 */
object Downloader {

    private const val MAX_BYTES = 128L * 1024 * 1024
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    fun download(url: String, destDir: File): File {
        destDir.mkdirs()
        var current = URL(url)
        var redirects = 0
        var conn: HttpURLConnection? = null
        while (true) {
            conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || ++redirects > 8) throw IllegalStateException("下载失败：重定向异常")
                current = URL(URL(current, loc).toString())
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("下载失败：服务器返回 HTTP $code（可能被拦截、需要登录或链接已失效）")
            }
            break
        }
        val c = conn ?: throw IllegalStateException("下载失败")
        val contentType = c.contentType.orEmpty()
        val disposition = c.getHeaderField("Content-Disposition").orEmpty()
        val fileName = fileNameFrom(disposition, current.path, contentType)
        val out = File(destDir, fileName)
        try {
            c.inputStream.use { input ->
                FileOutputStream(out).use { output ->
                    val buf = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IllegalStateException("文件超过 128MB，已停止下载")
                        output.write(buf, 0, n)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        if (out.length() == 0L) {
            out.delete()
            throw IllegalStateException("下载失败：文件为空")
        }
        return out
    }

    private fun fileNameFrom(disposition: String, path: String, contentType: String): String {
        val fromHeader = Regex("""filename\*?=(?:UTF-8''|")?([^";]+)""", RegexOption.IGNORE_CASE)
            .find(disposition)?.groupValues?.get(1)?.let {
                runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
            }
        val fromPath = path.substringAfterLast('/').takeIf { it.isNotBlank() && it.contains('.') }
        var name = (fromHeader ?: fromPath ?: "download").replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        if (name.length > 80) {
            val ext = name.substringAfterLast('.', "").take(8)
            name = name.take(60) + if (ext.isNotEmpty()) ".$ext" else ""
        }
        if (!name.contains('.')) {
            name += when {
                contentType.contains("zip") -> ".zip"
                contentType.contains("json") -> ".json"
                contentType.contains("image/png") -> ".png"
                contentType.contains("image/jpeg") -> ".jpg"
                else -> ".bin"
            }
        }
        return name
    }
}
