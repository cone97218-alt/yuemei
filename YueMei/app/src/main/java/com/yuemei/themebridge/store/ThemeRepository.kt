package com.yuemei.themebridge.store

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.yuemei.themebridge.format.DecodeContext
import com.yuemei.themebridge.format.ThemeDecoder
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ConversionOutcome
import com.yuemei.themebridge.model.UnifiedTheme
import java.io.File
import java.util.UUID

/** 主题库 + 导入 + 转换 的业务入口。所有方法都是同步的，由 ViewModel 放到 IO 线程调用。 */
class ThemeRepository(private val context: Context) {

    val store = ThemeStore(context)
    val exportsDir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports")
    val inboxDir: File = File(context.cacheDir, "inbox")

    fun themes(): List<UnifiedTheme> = store.load().sortedByDescending { it.updatedAt }

    /** 解析一个主题文件并写入主题库；一个文件可能包含多套主题。 */
    @Synchronized
    fun importBytes(fileName: String, bytes: ByteArray): List<UnifiedTheme> {
        val created = ArrayList<String>()
        val ctx = DecodeContext(
            newId = { UUID.randomUUID().toString().also { created.add(it) } },
            sinkFor = { id -> store.sinkFor(id) },
        )
        val decoded = try {
            ThemeDecoder.decode(fileName, bytes, ctx)
        } catch (e: Exception) {
            created.forEach { store.deleteThemeDir(it) }
            throw e
        }
        val list = store.load().toMutableList()
        val existingNames = list.map { it.name }.toMutableSet()
        val added = decoded.map { t ->
            var unique = t.name.ifBlank { "未命名主题" }
            if (unique in existingNames) {
                var i = 2
                while ("$unique ($i)" in existingNames) i++
                unique = "$unique ($i)"
            }
            existingNames.add(unique)
            t.copy(name = unique, updatedAt = System.currentTimeMillis())
        }
        list.addAll(added)
        store.saveAll(list)
        return added
    }

    @Synchronized
    fun update(theme: UnifiedTheme) {
        val list = store.load().toMutableList()
        val idx = list.indexOfFirst { it.id == theme.id }
        if (idx >= 0) {
            list[idx] = theme.copy(updatedAt = System.currentTimeMillis())
            store.saveAll(list)
        }
    }

    @Synchronized
    fun delete(id: String) {
        val list = store.load().filterNot { it.id == id }
        store.saveAll(list)
        store.deleteThemeDir(id)
    }

    fun readUri(uri: Uri): Pair<String, ByteArray> {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "import.bin"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("无法读取文件：$name")
        return name to bytes
    }

    fun convert(theme: UnifiedTheme, target: AppKind, includeReader: Boolean): ConversionOutcome {
        val outDir = File(exportsDir, ThemeEncoder.safeName(theme.name))
        return ThemeEncoder.convert(theme, target, store.assetSource(theme.id), outDir, includeReader)
    }

    /**
     * 转换并把产物（MD3 主题包 / ARC 日间包 / Reeden .red）作为一套新主题存进主题库，
     * 这样转换结果会直接出现在主题库里，可以继续预览、再次转换或一键发送到 MD3。
     * 同一个源主题、同一目标格式的旧转换产物会被替换，不会越转越多。
     */
    @Synchronized
    fun convertAndSave(theme: UnifiedTheme, target: AppKind, includeReader: Boolean): Pair<ConversionOutcome, UnifiedTheme?> {
        val outcome = convert(theme, target, includeReader)
        val pkg = when (target) {
            AppKind.MD3 -> outcome.files.firstOrNull { it.name.endsWith("_MD3主题包.zip") }
            AppKind.ARC -> outcome.files.firstOrNull { it.name.endsWith("_ARC日间.zip") }
            AppKind.REEDEN -> outcome.files.firstOrNull { it.name.endsWith("_Reeden.red") }
            else -> null
        } ?: return outcome to null
        val bytes = runCatching { File(pkg.path).readBytes() }.getOrNull() ?: return outcome to null
        val convertedName = "${theme.name} · ${target.short}"
        val list = store.load().toMutableList()
        list.filter { it.tags.contains(TAG_CONVERTED) && it.name == convertedName && it.source == target }.forEach {
            store.deleteThemeDir(it.id)
            list.remove(it)
        }
        val created = ArrayList<String>()
        val ctx = DecodeContext(
            newId = { UUID.randomUUID().toString().also { created.add(it) } },
            sinkFor = { id -> store.sinkFor(id) },
        )
        val decoded = try {
            ThemeDecoder.decode(pkg.name, bytes, ctx)
        } catch (e: Exception) {
            created.forEach { store.deleteThemeDir(it) }
            return outcome to null
        }
        if (decoded.isEmpty()) {
            created.forEach { store.deleteThemeDir(it) }
            return outcome to null
        }
        val now = System.currentTimeMillis()
        val saved = decoded.mapIndexed { idx, t ->
            t.copy(
                name = if (idx == 0) convertedName else "$convertedName ${idx + 1}",
                sourceFormat = "${target.short} 主题（由 ${theme.source.short} 转换）",
                tags = (t.tags + TAG_CONVERTED).distinct(),
                notes = listOf("由「${theme.name}」转换生成，可直接再次转换或发送到 MD3") + t.notes,
                updatedAt = now,
            )
        }
        list.addAll(saved)
        store.saveAll(list)
        return outcome to saved.first()
    }

    companion object {
        const val TAG_CONVERTED = "转换产物"
    }
}
