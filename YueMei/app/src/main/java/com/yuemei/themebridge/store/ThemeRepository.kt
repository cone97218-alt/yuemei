package com.yuemei.themebridge.store

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.yuemei.themebridge.engine.JsThemeEngine
import com.yuemei.themebridge.format.DecodeContext
import com.yuemei.themebridge.format.RedPrivateCodec
import com.yuemei.themebridge.format.ThemeDecoder
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ConversionOutcome
import com.yuemei.themebridge.model.UnifiedTheme
import java.io.File
import java.util.UUID

/** 主题库 + 导入 + 转换 的业务入口。 */
class ThemeRepository(private val context: Context) {

    val store = ThemeStore(context)
    val exportsDir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports")
    val inboxDir: File = File(context.cacheDir, "inbox")

    fun themes(): List<UnifiedTheme> = store.load().sortedByDescending { it.updatedAt }

    /** 解析一个主题文件并写入主题库；一个文件可能包含多套主题。 */
    @Synchronized
    fun importBytes(
        fileName: String,
        bytes: ByteArray,
        password: String? = null,
        redKey: String? = null,
        privateMapping: RedPrivateCodec.PrivateMapping? = null,
    ): List<UnifiedTheme> {
        val created = ArrayList<String>()
        val ctx = DecodeContext(
            newId = { UUID.randomUUID().toString().also { created.add(it) } },
            sinkFor = { id -> store.sinkFor(id) },
        )
        val decoded = try {
            ThemeDecoder.decode(fileName, bytes, ctx, password = password, redKey = redKey, privateMapping = privateMapping)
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
            t.copy(name = unique, updatedAt = System.currentTimeMillis(), sourceFileName = fileName)
        }
        for (t in added) store.saveOriginalPackage(t.id, bytes)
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

    /** 高精度转换（在 WebView 中运行 Orange 同源 theme-converter.js，支持全部 12 个跨格式方向、高亮规则、阅读模板与加密包）。 */
    suspend fun convertHighFidelity(
        theme: UnifiedTheme,
        target: AppKind,
        options: JsThemeEngine.Options = JsThemeEngine.Options(),
        extraInput: ByteArray? = null,
    ): ConversionOutcome {
        val original = store.loadOriginalPackage(theme.id)
            ?: throw IllegalStateException("该主题没有保存原始导入包（可能来自内置样例或旧版本），无法使用高精度引擎；请重新从原始文件导入后再试")
        val inputs = if (extraInput != null) listOf(original, extraInput) else listOf(original)
        val outDir = File(exportsDir, ThemeEncoder.safeName(theme.name))
        return JsThemeEngine.convert(context, theme.source, target, inputs, options, outDir)
    }

    /** 高精度转换产物导出后，同时返回主题库可识别的首个主题包文件路径（用于入库）。 */
    fun previewBytes(file: File): ByteArray = file.readBytes()

    /**
     * 转换并把产物存进主题库，方便继续预览、再次转换或一键发送到 MD3。
     */
    @Synchronized
    fun convertAndSave(theme: UnifiedTheme, target: AppKind, includeReader: Boolean): Pair<ConversionOutcome, UnifiedTheme?> {
        val outcome = convert(theme, target, includeReader)
        val pkg = when (target) {
            AppKind.MD3 -> outcome.files.firstOrNull { it.name.endsWith("_MD3主题包.zip") }
            AppKind.ARC -> outcome.files.firstOrNull { it.name.endsWith("_ARC完整主题包.zip") }
                ?: outcome.files.firstOrNull { it.name.endsWith("_ARC日间包.zip") }
            AppKind.REEDEN -> outcome.files.firstOrNull { it.name.endsWith("_Reeden.red") }
            AppKind.READINGO -> outcome.files.firstOrNull { it.name.endsWith("_Readingo.rgshare") }
            else -> null
        } ?: return outcome to null
        return outcome to saveConvertedBytes(pkg.name, File(pkg.path).readBytes(), target, theme)
    }

    /** 保存任意转换产物中的主题包到主题库（高精度引擎转换完也可调用）。 */
    @Synchronized
    fun saveConvertedBytes(fileName: String, bytes: ByteArray, target: AppKind, sourceTheme: UnifiedTheme? = null): UnifiedTheme? {
        val list = store.load().toMutableList()
        val convertedName = "${sourceTheme?.name ?: ThemeEncoder.safeName(fileName.substringBeforeLast('.'))} · ${target.short}"
        if (sourceTheme != null) {
            list.filter { it.tags.contains(TAG_CONVERTED) && it.name == convertedName && it.source == target }.forEach {
                store.deleteThemeDir(it.id)
                list.remove(it)
            }
        }
        val created = ArrayList<String>()
        val ctx = DecodeContext(
            newId = { UUID.randomUUID().toString().also { created.add(it) } },
            sinkFor = { id -> store.sinkFor(id) },
        )
        val decoded = try {
            ThemeDecoder.decode(fileName, bytes, ctx)
        } catch (e: Exception) {
            created.forEach { store.deleteThemeDir(it) }
            return null
        }
        if (decoded.isEmpty()) {
            created.forEach { store.deleteThemeDir(it) }
            return null
        }
        val now = System.currentTimeMillis()
        val saved = decoded.mapIndexed { idx, t ->
            t.copy(
                name = if (idx == 0) convertedName else "$convertedName ${idx + 1}",
                sourceFormat = "${target.short} 主题（${if (sourceTheme != null) "由 ${sourceTheme.source.short} 转换" else "导入转换产物"}）",
                tags = (t.tags + TAG_CONVERTED).distinct(),
                notes = (listOf(if (sourceTheme != null) "由「${sourceTheme.name}」转换生成，可直接再次转换或发送到 MD3" else "转换生成并存入主题库")) + t.notes,
                updatedAt = now,
                sourceFileName = fileName,
            )
        }
        for (t in saved) store.saveOriginalPackage(t.id, bytes)
        list.addAll(saved)
        store.saveAll(list)
        return saved.first()
    }

    companion object {
        const val TAG_CONVERTED = "转换产物"
    }
}
