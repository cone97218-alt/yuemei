package com.yuemei.themebridge.net.drive

/**
 * 网盘批量下载时的同主题去重：
 * 同一个美化常会同时放出多个版本/格式（如 Reeden 版、Readingo 版、Readingo Go 版、v1.2 等），
 * 批量下载时按归一化后的主题名分组，每组只保留一个（优先版本号更高、文件更大的）。
 */
object DriveDedupe {

    private val EXTENSIONS = listOf(".rgshare2", ".rgshare", ".zip", ".red", ".7z", ".rar", ".json", ".txt", ".apk")

    private val VERSION = Regex("""(?i)(?:^|[^a-z])v?(\d+(?:\.\d+){0,3})(?![0-9])""")

    /** 版本号/格式/平台标记（先长后短，避免 "readingo go" 被拆坏）。 */
    private val TOKENS = listOf(
        "readingo go", "readingo_go", "readingogo", "reading go", "readinggo", "reading_go",
        "readingo", "reading", "reeden", "legado", "md3", "arc",
        "pro", "plus", "go",
        "美化", "主题包", "主题", "阅读", "最终版", "修复版", "重制版", "正式版", "版本", "版",
    )

    /** 归一化主题名：去掉扩展名、版本号、括号内容、格式/平台标记后的名字。 */
    fun themeKey(rawName: String): String {
        var s = rawName.trim()
        val lower = s.lowercase()
        EXTENSIONS.firstOrNull { lower.endsWith(it) }?.let { s = s.dropLast(it.length) }
        s = s.lowercase()
        s = s.replace(Regex("""[\(\[（【][^\)\]）】]{0,24}[\)\]）】]"""), " ")
        s = VERSION.replace(s, " ")
        for (t in TOKENS) {
            if (t.all { it.code < 128 }) {
                s = s.replace(Regex("""(?<![a-z])""" + Regex.escape(t) + """(?![a-z])"""), " ")
            } else {
                s = s.replace(t, " ")
            }
        }
        s = s.replace(Regex("""[^a-z0-9\u4e00-\u9fff]+"""), "")
        return s.ifEmpty { rawName.lowercase() }
    }

    /** 提取文件名里的版本号（如 v1.2 -> 102，没有则 0）。 */
    fun versionScore(rawName: String): Int {
        val m = VERSION.find(rawName.trim()) ?: return 0
        val parts = m.groupValues[1].split('.').mapNotNull { it.toIntOrNull() }
        if (parts.isEmpty()) return 0
        var score = 0
        for (i in 0 until 4) {
            val v = parts.getOrElse(i) { 0 }.coerceIn(0, 999)
            score = score * 1000 + v
        }
        return score
    }

    private fun isBetter(a: DriveNode, b: DriveNode): Boolean {
        val va = versionScore(a.name)
        val vb = versionScore(b.name)
        if (va != vb) return va > vb
        if (a.size != b.size) return a.size > b.size
        return a.name.length > b.name.length
    }

    /** 按主题名分组，每组保留一个最合适的文件（保持原始顺序）。 */
    fun pickUnique(nodes: List<DriveNode>): List<DriveNode> {
        val groups = LinkedHashMap<String, MutableList<DriveNode>>()
        for (n in nodes) {
            groups.getOrPut(themeKey(n.name)) { ArrayList() }.add(n)
        }
        val chosen = LinkedHashMap<String, DriveNode>()
        for ((key, list) in groups) {
            var best = list.first()
            for (n in list.drop(1)) if (isBetter(n, best)) best = n
            chosen[key] = best
        }
        return nodes.filter { chosen[themeKey(it.name)] == it }
    }

    /** 同主题里被去重掉（不下载）的文件 id。 */
    fun duplicateIds(nodes: List<DriveNode>): Set<String> {
        val keep = pickUnique(nodes).map { it.id }.toSet()
        return nodes.filter { it.id !in keep }.map { it.id }.toSet()
    }
}
