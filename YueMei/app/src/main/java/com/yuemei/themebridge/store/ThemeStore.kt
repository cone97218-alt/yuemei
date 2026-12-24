package com.yuemei.themebridge.store

import android.content.Context
import com.yuemei.themebridge.format.AssetSink
import com.yuemei.themebridge.format.AssetSource
import com.yuemei.themebridge.format.ZipUtils
import com.yuemei.themebridge.model.UnifiedTheme
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** 主题库本地存储：index.json + 每个主题一个资源目录。 */
class ThemeStore(context: Context) {

    private val root = File(context.filesDir, "themes")
    private val indexFile = File(root, "index.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    init {
        root.mkdirs()
    }

    /** 内存缓存：避免每次界面刷新都重新读取并解析 index.json。 */
    private var cache: List<UnifiedTheme>? = null

    @Synchronized
    fun load(): List<UnifiedTheme> {
        cache?.let { return it }
        if (!indexFile.isFile) {
            cache = emptyList()
            return emptyList()
        }
        val parsed = try {
            json.decodeFromString<List<UnifiedTheme>>(indexFile.readText())
        } catch (_: Exception) {
            emptyList()
        }
        cache = parsed
        return parsed
    }

    @Synchronized
    fun saveAll(list: List<UnifiedTheme>) {
        root.mkdirs()
        val snapshot = list.toList()
        val tmp = File(root, "index.json.tmp")
        tmp.writeText(json.encodeToString(snapshot))
        if (indexFile.exists()) indexFile.delete()
        tmp.renameTo(indexFile)
        cache = snapshot
    }

    fun dirFor(id: String): File = File(root, id)

    fun sinkFor(id: String): AssetSink = AssetSink { key, bytes, extHint ->
        val dir = dirFor(id)
        dir.mkdirs()
        val safeKey = key.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val ext = extHint?.takeIf { it.startsWith(".") && it.length <= 6 } ?: ZipUtils.imageExt(bytes)
        val name = safeKey + ext
        File(dir, name).writeBytes(bytes)
        name
    }

    fun assetSource(id: String): AssetSource = AssetSource { name ->
        val f = File(dirFor(id), name)
        if (f.isFile) f.readBytes() else null
    }

    /** 保存主题原始导入包字节（供高精度 JS 引擎无损转换，避免 IR 往返丢失高亮规则等细节）。 */
    fun saveOriginalPackage(id: String, bytes: ByteArray) {
        runCatching {
            val dir = dirFor(id)
            dir.mkdirs()
            File(dir, "original.pkg").writeBytes(bytes)
        }
    }

    fun loadOriginalPackage(id: String): ByteArray? {
        val f = File(dirFor(id), "original.pkg")
        return if (f.isFile) runCatching { f.readBytes() }.getOrNull() else null
    }

    /** 以固定文件名保存主题目录内的文件（如 md3_theme.zip / md3_layout.zip）。 */
    fun saveNamedFile(id: String, name: String, bytes: ByteArray) {
        val dir = dirFor(id)
        dir.mkdirs()
        File(dir, name).writeBytes(bytes)
    }

    /** 把 fromId 目录里的资源文件复制到 toId（跳过 original.pkg 与 MD3 包文件）。 */
    fun copyAssets(fromId: String, toId: String, skipNames: Set<String> = emptySet()) {
        val from = dirFor(fromId)
        if (!from.isDirectory) return
        val to = dirFor(toId)
        to.mkdirs()
        from.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            if (f.name == "original.pkg" || f.name in skipNames) return@forEach
            runCatching { f.copyTo(File(to, f.name), overwrite = true) }
        }
    }

    fun readAsset(id: String, name: String?): ByteArray? {
        if (name.isNullOrBlank()) return null
        val f = File(dirFor(id), name)
        return if (f.isFile) f.readBytes() else null
    }

    fun assetFile(id: String, name: String?): File? {
        if (name.isNullOrBlank()) return null
        val f = File(dirFor(id), name)
        return f.takeIf { it.isFile }
    }

    /** 主题目录里的字体文件（assets.font 为空时兜底查找）。 */
    fun findFontFile(id: String): File? {
        val dir = dirFor(id)
        if (!dir.isDirectory) return null
        return dir.listFiles()?.firstOrNull { f ->
            f.isFile && f.name.substringAfterLast('.', "").lowercase() in setOf("ttf", "otf", "ttc")
        }
    }

    @Synchronized
    fun deleteThemeDir(id: String) {
        val dir = dirFor(id)
        if (dir.isDirectory) dir.deleteRecursively()
    }

    @Synchronized
    fun pruneOrphanDirs(validIds: Set<String>) {
        root.listFiles()?.forEach { f ->
            if (f.isDirectory && f.name !in validIds) f.deleteRecursively()
        }
    }
}
