package com.yuemei.themebridge.net.drive

import java.net.URLDecoder
import java.util.Base64

/** 不依赖 Android SDK 的纯 JVM 算法，便于单元测试。 */
object NetdiskPure {

    /** 123 云盘 DownloadURL 解码（URLDecode + Base64）。 */
    fun decode123DownloadUrl(raw: String): String? {
        if (raw.isBlank()) return null
        val encoded = if (raw.contains("params=")) raw.substringAfter("params=") else raw
        val candidates = LinkedHashSet<String>()
        runCatching { candidates.add(URLDecoder.decode(encoded, "UTF-8")) }
        candidates.add(encoded)
        for (c in candidates) {
            val bytes = runCatching { Base64.getDecoder().decode(c) }.getOrNull()
                ?: runCatching { Base64.getMimeDecoder().decode(c) }.getOrNull()
                ?: continue
            val s = String(bytes, Charsets.UTF_8).trim()
            if (s.startsWith("http://") || s.startsWith("https://")) {
                return if (s.startsWith("http://")) "https://" + s.removePrefix("http://") else s
            }
        }
        // 有些直接就是 http 直链
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        return null
    }

    /** 蓝奏云 acw_sc__v2 反爬 Cookie 计算（unsbox + hexXor）。 */
    fun computeAcwScV2(arg1: String): String {
        val box = intArrayOf(15, 35, 29, 24, 33, 16, 1, 38, 10, 9, 19, 31, 40, 27, 22, 23, 25, 13, 6, 11, 39, 18, 20, 8, 14, 21, 32, 26, 2, 30, 7, 4, 17, 5, 3, 28, 34, 37, 12, 36)
        if (arg1.length != 40) throw IllegalArgumentException("arg1 长度应为 40 位十六进制")
        val unsboxed = StringBuilder()
        for (idx in box) unsboxed.append(arg1[idx - 1])
        val mask = "3000176000856006061501533003690027800375"
        val sb = StringBuilder()
        for (i in 0 until 40 step 2) {
            val a = unsboxed.substring(i, i + 2).toInt(16)
            val b = mask.substring(i, i + 2).toInt(16)
            sb.append(String.format("%02x", a xor b))
        }
        return sb.toString()
    }
}
