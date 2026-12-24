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

    @Synchronized
    fun load(): List<UnifiedTheme> {
        if (!indexFile.isFile) return emptyList()
        return try {
            json.decodeFromString<List<UnifiedTheme>>(indexFile.readText())
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun saveAll(list: List<UnifiedTheme>) {
        root.mkdirs()
        val tmp = File(root, "index.json.tmp")
        tmp.writeText(json.encodeToString(list))
        if (indexFile.exists()) indexFile.delete()
        tmp.renameTo(indexFile)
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
