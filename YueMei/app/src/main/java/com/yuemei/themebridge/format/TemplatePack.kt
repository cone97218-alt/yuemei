package com.yuemei.themebridge.format

import org.json.JSONObject

/** Archive 阅读模板包（readerTemplate.json）的解析与重新打包。 */
object TemplatePack {

    data class Draft(
        val fileName: String,
        val entryName: String,
        val name: String,
        val description: String,
        val css: String,
        val firstPageHtml: String,
        val otherPageHtml: String,
        val raw: JSONObject,
    )

    fun parseZip(fileName: String, bytes: ByteArray): Draft? {
        val entries = ZipUtils.unzip(bytes)
        val key = entries.keys.firstOrNull { it.substringAfterLast('/') == "readerTemplate.json" }
            ?: entries.keys.firstOrNull { it.endsWith(".json") && String(entries[it] ?: return@firstOrNull false, Charsets.UTF_8).contains("\"css\"") }
            ?: return null
        val data = entries[key] ?: return null
        val obj = parseJson(data) as? JSONObject ?: return null
        return Draft(
            fileName = fileName,
            entryName = key,
            name = obj.str("name") ?: "",
            description = obj.str("description") ?: "",
            css = obj.str("css") ?: "",
            firstPageHtml = obj.str("firstPageHtml") ?: "",
            otherPageHtml = obj.str("otherPageHtml") ?: "",
            raw = obj,
        )
    }

    fun buildZip(draft: Draft): ByteArray {
        val obj = JSONObject(draft.raw.toString())
        obj.put("name", draft.name)
        obj.put("description", draft.description)
        obj.put("css", draft.css)
        obj.put("firstPageHtml", draft.firstPageHtml)
        obj.put("otherPageHtml", draft.otherPageHtml)
        return ZipUtils.zip(mapOf(draft.entryName to obj.toString().toByteArray(Charsets.UTF_8)))
    }
}
