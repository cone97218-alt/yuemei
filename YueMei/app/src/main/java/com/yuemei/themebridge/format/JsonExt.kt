package com.yuemei.themebridge.format

import org.json.JSONArray
import org.json.JSONObject

/** org.json 的少量便利扩展。 */
fun JSONObject.str(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return try {
        optString(key).takeIf { it.isNotEmpty() && it != "null" }
    } catch (_: Exception) {
        null
    }
}

fun JSONObject.obj(key: String): JSONObject? {
    if (!has(key) || isNull(key)) return null
    return optJSONObject(key)
}

fun JSONObject.arr(key: String): JSONArray? {
    if (!has(key) || isNull(key)) return null
    return optJSONArray(key)
}

fun JSONObject.intOrNull(key: String): Int? {
    if (!has(key) || isNull(key)) return null
    return try {
        when (val v = opt(key)) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull()
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

fun JSONObject.floatOrNull(key: String): Float? {
    if (!has(key) || isNull(key)) return null
    return try {
        when (val v = opt(key)) {
            is Number -> v.toFloat()
            is String -> v.toFloatOrNull()
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

fun JSONObject.boolOrNull(key: String): Boolean? {
    if (!has(key) || isNull(key)) return null
    return try {
        when (val v = opt(key)) {
            is Boolean -> v
            is String -> v.equals("true", true)
            is Number -> v.toInt() != 0
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

/** 解析 JSON，根节点既可能是对象也可能是数组。 */
fun parseJson(bytes: ByteArray): Any? {
    val text = bytes.toString(Charsets.UTF_8).trim().removePrefix("\uFEFF")
    if (text.isEmpty()) return null
    return try {
        when (text.first()) {
            '{' -> JSONObject(text)
            '[' -> JSONArray(text)
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

fun b64Decode(text: String?): ByteArray? {
    if (text.isNullOrBlank()) return null
    val cleaned = text.trim().substringAfter("base64,", text.trim())
    return try {
        val bytes = java.util.Base64.getMimeDecoder().decode(cleaned)
        // Reeden 的内联图片可能是 base64(gzip(image))
        if (ZipUtils.isGzip(bytes)) runCatching { ZipUtils.gunzip(bytes) }.getOrNull() ?: bytes else bytes
    } catch (_: Exception) {
        null
    }
}

fun b64Encode(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

/** 解析 Android 资源里的颜色：int（可能是十进制负数）、"#RRGGBB"、0x 字符串。 */
fun colorFromJson(obj: JSONObject?, key: String): Int? {
    if (obj == null || !obj.has(key) || obj.isNull(key)) return null
    return try {
        when (val v = obj.opt(key)) {
            is Number -> v.toInt().takeIf { it != 0 }
            is String -> ColorUtils.parse(v)
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

fun hexOrNull(obj: JSONObject?, key: String): String? = colorFromJson(obj, key)?.let { ColorUtils.hex(it) }
