package com.yuemei.themebridge.net

import com.yuemei.themebridge.format.arr
import com.yuemei.themebridge.format.intOrNull
import com.yuemei.themebridge.format.str
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 从 GitHub 上的 update.json 检查新版本。 */
object UpdateChecker {

    data class Info(
        val versionCode: Int,
        val versionName: String,
        val notes: String,
        val apkUrls: List<String>,
        val pageUrl: String?,
    )

    /**
     * 依次请求所有清单地址，取 versionCode 最大的那一份。
     * 这样即使 jsDelivr 缓存了旧版 update.json，也不会挡住 raw.githubusercontent 上的新版本。
     */
    fun fetch(manifestUrls: List<String>): Info {
        var lastError: Exception? = null
        var best: Info? = null
        for (url in manifestUrls) {
            try {
                val info = parse(httpGet(url))
                if (best == null || info.versionCode > best.versionCode) best = info
            } catch (e: Exception) {
                lastError = e
            }
        }
        return best ?: throw lastError ?: IllegalStateException("无法获取更新信息")
    }

    private fun parse(text: String): Info {
        val o = JSONObject(text)
        val code = o.intOrNull("versionCode") ?: throw IllegalStateException("update.json 缺少 versionCode")
        val urls = ArrayList<String>()
        o.str("apkUrl")?.takeIf { it.startsWith("http") }?.let { urls.add(it) }
        o.arr("apkUrls")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).takeIf { it.startsWith("http") }?.let { urls.add(it) }
            }
        }
        if (urls.isEmpty()) throw IllegalStateException("update.json 里没有可用的 apk 地址")
        return Info(
            versionCode = code,
            versionName = o.str("versionName") ?: "",
            notes = o.str("notes") ?: "",
            apkUrls = urls.distinct(),
            pageUrl = o.str("pageUrl"),
        )
    }

    private fun httpGet(rawUrl: String): String {
        var current = URL(rawUrl)
        var redirects = 0
        while (true) {
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 12000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "YueMei-Updater")
                setRequestProperty("Cache-Control", "no-cache")
                // GitHub Contents API 支持 raw 媒体类型，直接返回文件原文；它不走 CDN 缓存，可拿到最新清单
                if (current.host == "api.github.com") {
                    setRequestProperty("Accept", "application/vnd.github.raw")
                }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || ++redirects > 5) throw IllegalStateException("检查更新失败：重定向异常")
                current = URL(URL(current, loc).toString())
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("检查更新失败：HTTP $code")
            }
            return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        }
    }
}
