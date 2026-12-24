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

    private class Conn(val conn: HttpURLConnection, val url: URL)

    /** 跟随重定向拿到 200 响应。 */
    private fun open(url: String): Conn {
        var current = URL(url)
        var redirects = 0
        while (true) {
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Cache-Control", "no-cache")
                // GitHub Contents API 需要 raw 媒体类型才会直接返回文件字节
                if (current.host == "api.github.com") {
                    setRequestProperty("Accept", "application/vnd.github.raw")
                }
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
                throw IllegalStateException("服务器返回 HTTP $code")
            }
            return Conn(conn, current)
        }
    }

    /**
     * 下载到 [destDir]，文件名取自响应头或 URL。
     * @param onProgress 已下载字节数与总字节数（总长度未知时为 -1），在 IO 线程回调
     */
    fun download(
        url: String,
        destDir: File,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): File {
        destDir.mkdirs()
        val c = open(url)
        try {
            val disposition = c.conn.getHeaderField("Content-Disposition").orEmpty()
            val fileName = fileNameFrom(disposition, c.url.path, c.conn.contentType.orEmpty())
            val out = File(destDir, fileName)
            val bytes = writeBody(c.conn, out, onProgress)
            if (bytes <= 0L) {
                out.delete()
                throw IllegalStateException("下载到的文件是空的")
            }
            return out
        } finally {
            c.conn.disconnect()
        }
    }

    /**
     * 下载到指定文件 [dest]（覆盖写）。返回写入字节数；
     * 服务器声明了 Content-Length 但实际字节数对不上时直接抛异常，避免留下半截文件被当成完整包。
     */
    fun downloadTo(
        url: String,
        dest: File,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): Long {
        val c = open(url)
        try {
            dest.parentFile?.mkdirs()
            val bytes = writeBody(c.conn, dest, onProgress)
            if (bytes <= 0L) {
                dest.delete()
                throw IllegalStateException("下载到的文件是空的")
            }
            return bytes
        } finally {
            c.conn.disconnect()
        }
    }

    private fun writeBody(conn: HttpURLConnection, out: File, onProgress: ((Long, Long) -> Unit)?): Long {
        val total = conn.contentLengthLong
        var done = 0L
        FileOutputStream(out).use { output ->
            conn.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                var lastReport = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    done += n
                    if (done > MAX_BYTES) throw IllegalStateException("文件超过 128MB，已停止下载")
                    output.write(buf, 0, n)
                    if (onProgress != null && done - lastReport >= 96 * 1024) {
                        lastReport = done
                        onProgress(done, total)
                    }
                }
                onProgress?.invoke(done, total)
            }
            runCatching { output.fd.sync() }
        }
        if (total > 0 && done != total) {
            throw IllegalStateException("下载中断（$done/$total 字节）")
        }
        return done
    }

    /**
     * 把刚下载的文件放到最终位置 [dest]。
     * 注意：下载文件名与目标名相同时（例如 yuemei-1.4.0.apk 下成 yuemei-1.4.0.apk），
     * 两者是同一个文件，绝不能先删 dest 再判断是否要改名，否则会把刚下好的包删掉。
     */
    fun place(downloaded: File, dest: File): File {
        if (downloaded.absolutePath == dest.absolutePath) return dest
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        if (!downloaded.renameTo(dest)) {
            downloaded.copyTo(dest, overwrite = true)
            downloaded.delete()
        }
        return dest
    }

    /** 是否是 ZIP 容器（APK 也是 ZIP）：用来识别「镜像返回了错误页而不是安装包」。 */
    fun isZip(file: File): Boolean {
        val b = ByteArray(2)
        val n = runCatching { file.inputStream().use { it.read(b) } }.getOrDefault(0)
        return n >= 2 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()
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
