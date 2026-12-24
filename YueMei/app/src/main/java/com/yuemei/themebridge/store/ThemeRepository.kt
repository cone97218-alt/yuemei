package com.yuemei.themebridge.store

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.yuemei.themebridge.engine.JsThemeEngine
import com.yuemei.themebridge.format.DecodeContext
import com.yuemei.themebridge.format.Md3Bundle
import com.yuemei.themebridge.format.Md3PkgKind
import com.yuemei.themebridge.format.RedPrivateCodec
import com.yuemei.themebridge.format.ThemeDecoder
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.format.ZipUtils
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

    /** 解析一个主题文件并写入主题库；一个文件可能包含多套主题。MD3 应用主题包与阅读排版包会自动合并成同一条。 */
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
        val pkgKind = Md3Bundle.classify(bytes)
        val list = store.load().toMutableList()
        val existingNames = list.map { it.name }.toMutableSet()
        val now = System.currentTimeMillis()
        val added = decoded.map { t ->
            var unique = t.name.ifBlank { "未命名主题" }
            if (unique in existingNames) {
                var i = 2
                while ("$unique ($i)" in existingNames) i++
                unique = "$unique ($i)"
            }
            existingNames.add(unique)
            var saved = t.copy(name = unique, updatedAt = now, sourceFileName = fileName)
            if (pkgKind == Md3PkgKind.THEME) {
                store.saveNamedFile(saved.id, Md3Bundle.THEME_FILE, bytes)
                saved = saved.copy(md3ThemePkg = Md3Bundle.THEME_FILE)
            } else if (pkgKind == Md3PkgKind.LAYOUT) {
                store.saveNamedFile(saved.id, Md3Bundle.LAYOUT_FILE, bytes)
                saved = saved.copy(md3LayoutPkg = Md3Bundle.LAYOUT_FILE)
            }
            saved
        }
        val result = ArrayList<UnifiedTheme>()
        for (t in added) {
            // 与库里已有的 MD3 半套（只有主题或只有排版）按名字自动合并
            val matchIdx = if (pkgKind == Md3PkgKind.THEME) {
                list.indexOfFirst { e ->
                    e.source == AppKind.MD3 && e.md3ThemePkg == null && e.md3LayoutPkg != null && Md3Bundle.sameTheme(e.name, t.name)
                }
            } else if (pkgKind == Md3PkgKind.LAYOUT) {
                list.indexOfFirst { e ->
                    e.source == AppKind.MD3 && e.md3LayoutPkg == null && e.md3ThemePkg != null && Md3Bundle.sameTheme(e.name, t.name)
                }
            } else -1
            if (matchIdx >= 0) {
                val existing = list[matchIdx]
                val merged = if (pkgKind == Md3PkgKind.THEME) mergeThemeInto(existing, t, bytes) else mergeLayoutInto(existing, t, bytes)
                list[matchIdx] = merged
                store.deleteThemeDir(t.id)
                result.add(merged)
            } else {
                store.saveOriginalPackage(t.id, bytes)
                list.add(t)
                result.add(t)
            }
        }
        store.saveAll(list)
        return result
    }

    /** 把主题包（t）合并进只有排版的条目（existing）。 */
    private fun mergeThemeInto(existing: UnifiedTheme, t: UnifiedTheme, themeBytes: ByteArray): UnifiedTheme {
        store.copyAssets(t.id, existing.id, skipNames = setOf(Md3Bundle.THEME_FILE, Md3Bundle.LAYOUT_FILE))
        store.saveNamedFile(existing.id, Md3Bundle.THEME_FILE, themeBytes)
        store.saveOriginalPackage(existing.id, themeBytes)
        return t.copy(
            id = existing.id,
            name = existing.name,
            createdAt = existing.createdAt,
            updatedAt = System.currentTimeMillis(),
            favorite = existing.favorite,
            reader = existing.reader,
            assets = t.assets.copy(font = t.assets.font ?: existing.assets.font),
            tags = (t.tags + existing.tags).distinct(),
            notes = (t.notes + existing.notes + "已合并 MD3 应用主题包").distinct(),
            md3ThemePkg = Md3Bundle.THEME_FILE,
            md3LayoutPkg = existing.md3LayoutPkg,
            sourceFileName = t.sourceFileName ?: existing.sourceFileName,
        )
    }

    /** 把排版包（t）合并进只有应用主题的条目（existing）。 */
    private fun mergeLayoutInto(existing: UnifiedTheme, t: UnifiedTheme, layoutBytes: ByteArray): UnifiedTheme {
        store.copyAssets(t.id, existing.id, skipNames = setOf(Md3Bundle.THEME_FILE, Md3Bundle.LAYOUT_FILE))
        store.saveNamedFile(existing.id, Md3Bundle.LAYOUT_FILE, layoutBytes)
        return existing.copy(
            updatedAt = System.currentTimeMillis(),
            reader = t.reader,
            assets = existing.assets.copy(
                bgLight = existing.assets.bgLight ?: t.assets.bgLight,
                bgDark = existing.assets.bgDark ?: t.assets.bgDark,
                font = existing.assets.font ?: t.assets.font,
            ),
            md3LayoutPkg = Md3Bundle.LAYOUT_FILE,
            notes = (existing.notes + "已合并 MD3 阅读排版包").distinct(),
        )
    }

    /** 把两个 MD3 条目合并成一条（target 保留 id 与名字），返回合并后的条目。 */
    @Synchronized
    fun mergeMd3(targetId: String, sourceId: String): UnifiedTheme? {
        if (targetId == sourceId) return null
        val list = store.load().toMutableList()
        val target = list.firstOrNull { it.id == targetId } ?: return null
        val source = list.firstOrNull { it.id == sourceId } ?: return null
        var merged = target
        if (source.md3LayoutPkg != null && merged.md3LayoutPkg == null) {
            val layoutBytes = store.readAsset(source.id, source.md3LayoutPkg) ?: return null
            merged = mergeLayoutInto(merged, source, layoutBytes)
        }
        if (source.md3ThemePkg != null && merged.md3ThemePkg == null) {
            val themeBytes = store.readAsset(source.id, source.md3ThemePkg) ?: return null
            merged = mergeThemeInto(merged, source, themeBytes)
            // 合并主题后 reader 以目标条目为准
            merged = merged.copy(reader = target.reader ?: source.reader)
        }
        if (merged == target) return null
        val idx = list.indexOfFirst { it.id == targetId }
        list[idx] = merged
        list.removeAll { it.id == sourceId }
        store.saveAll(list)
        store.deleteThemeDir(sourceId)
        return merged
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

    fun uriName(uri: Uri): String {
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "import.bin"
    }

    fun readUri(uri: Uri): Pair<String, ByteArray> {
        val name = uriName(uri)
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("无法读取文件：$name")
        return name to bytes
    }

    fun convert(theme: UnifiedTheme, target: AppKind, includeReader: Boolean): ConversionOutcome {
        val outDir = File(exportsDir, ThemeEncoder.safeName(theme.name))
        return ThemeEncoder.convert(theme, target, store.assetSource(theme.id), outDir, includeReader)
    }

    private fun highFidelityInputs(theme: UnifiedTheme, extraInput: ByteArray? = null): List<ByteArray> {
        val original = store.loadOriginalPackage(theme.id)
            ?: throw IllegalStateException("缺少原始导入包，请重新导入原文件")
        val inputs = ArrayList<ByteArray>()
        val md3ThemePkg = theme.md3ThemePkg?.let { store.assetFile(theme.id, it) }
        val md3LayoutPkg = theme.md3LayoutPkg?.let { store.assetFile(theme.id, it) }
        if (theme.source == AppKind.MD3 && (md3ThemePkg != null || md3LayoutPkg != null)) {
            // MD3 来源：把应用主题包与阅读排版包一起交给引擎（只给其中一个也能转）
            md3ThemePkg?.let { inputs.add(it.readBytes()) }
            md3LayoutPkg?.let { inputs.add(it.readBytes()) }
        } else if (theme.source == AppKind.ARC && !isOrangeArcPackage(original)) {
            // 旧版 ARC theme.json 包先转为 appearance_kit + 排版包，再交给高精度引擎
            val assets = store.assetSource(theme.id)
            inputs.add(ThemeEncoder.arcAppearanceKitZip(theme, assets))
            if (theme.reader?.isEmpty() == false) {
                runCatching { inputs.add(ThemeEncoder.arcLayoutZip(theme, assets)) }
            }
        } else {
            inputs.add(original)
        }
        if (extraInput != null) inputs.add(extraInput)
        return inputs
    }

    private fun isOrangeArcPackage(bytes: ByteArray): Boolean {
        val entries = runCatching { ZipUtils.unzip(bytes) }.getOrNull() ?: return false
        return entries.keys.any { it == "appearance_kit.json" || it.endsWith("/appearance_kit.json") || it.substringAfterLast('/').equals("readConfig.json", true) }
    }

    /** 高精度转换（内置 Orange 同源转换引擎）。 */
    suspend fun convertHighFidelity(
        theme: UnifiedTheme,
        target: AppKind,
        options: JsThemeEngine.Options = JsThemeEngine.Options(),
        extraInput: ByteArray? = null,
    ): ConversionOutcome {
        val inputs = highFidelityInputs(theme, extraInput)
        val outDir = File(exportsDir, ThemeEncoder.safeName(theme.name))
        return JsThemeEngine.convert(context, theme.source, target, inputs, options, outDir)
    }

    /**
     * 生成 MD3「阅读样式」zip（readConfig.json + 背景图 + 字体）。
     * 非 MD3 来源优先用内置 Orange 转换引擎生成，和转换结果里的「MD3 排版.zip」完全一致（含背景图与高亮规则）；
     * MD3 来源或引擎失败时回退到内置编码器。
     */
    suspend fun buildMd3ReadStyleZip(theme: UnifiedTheme): ByteArray? {
        if (theme.source != AppKind.MD3) {
            val fromEngine = runCatching {
                val outcome = convertHighFidelity(theme, AppKind.MD3, JsThemeEngine.Options())
                val layout = outcome.files.firstOrNull { it.name.contains("排版") || it.label.contains("排版") }
                layout?.let { File(it.path).readBytes() }
            }.getOrNull()
            if (fromEngine != null && fromEngine.isNotEmpty()) return fromEngine
        }
        return ThemeEncoder.md3ReadStyleZip(theme, store.assetSource(theme.id))
    }

    /** 把转换得到的 MD3 应用主题包与阅读排版包合并保存为一条主题库记录。 */
    @Synchronized
    fun saveMd3Bundle(themeFile: File, layoutFile: File?, sourceTheme: UnifiedTheme): UnifiedTheme? {
        val themeBytes = runCatching { themeFile.readBytes() }.getOrNull() ?: return null
        val layoutBytes = layoutFile?.let { runCatching { it.readBytes() }.getOrNull() }
        val list = store.load().toMutableList()
        val convertedName = "${sourceTheme.name} · MD3"
        list.filter { it.tags.contains(TAG_CONVERTED) && it.name == convertedName && it.source == AppKind.MD3 }.forEach {
            store.deleteThemeDir(it.id)
            list.remove(it)
        }
        val created = ArrayList<String>()
        val ctx = DecodeContext(
            newId = { UUID.randomUUID().toString().also { created.add(it) } },
            sinkFor = { id -> store.sinkFor(id) },
        )
        val decoded = try {
            ThemeDecoder.decode(themeFile.name, themeBytes, ctx)
        } catch (e: Exception) {
            created.forEach { store.deleteThemeDir(it) }
            return null
        }
        val base = decoded.firstOrNull()
        if (base == null) {
            created.forEach { store.deleteThemeDir(it) }
            return null
        }
        var merged = base.copy(md3ThemePkg = Md3Bundle.THEME_FILE)
        store.saveNamedFile(base.id, Md3Bundle.THEME_FILE, themeBytes)
        store.saveOriginalPackage(base.id, themeBytes)
        if (layoutBytes != null && layoutFile != null) {
            val layoutCtx = DecodeContext(newId = { base.id }, sinkFor = { id -> store.sinkFor(id) })
            val layoutTheme = runCatching { ThemeDecoder.decode(layoutFile.name, layoutBytes, layoutCtx) }.getOrNull()?.firstOrNull()
            if (layoutTheme != null) {
                store.saveNamedFile(base.id, Md3Bundle.LAYOUT_FILE, layoutBytes)
                merged = merged.copy(
                    reader = layoutTheme.reader,
                    assets = merged.assets.copy(font = merged.assets.font ?: layoutTheme.assets.font),
                    md3LayoutPkg = Md3Bundle.LAYOUT_FILE,
                )
            }
        }
        val saved = merged.copy(
            name = convertedName,
            source = AppKind.MD3,
            sourceFormat = "MD3 主题 + 排版（由 ${sourceTheme.source.short} 转换）",
            tags = (merged.tags + TAG_CONVERTED).distinct(),
            notes = (listOf("由「${sourceTheme.name}」转换生成") + merged.notes).distinct(),
            updatedAt = System.currentTimeMillis(),
            sourceFileName = themeFile.name,
        )
        list.add(saved)
        store.saveAll(list)
        return saved
    }

    /** 转换前检查输入，返回 JSON 摘要。 */
    suspend fun inspectHighFidelity(theme: UnifiedTheme, options: JsThemeEngine.Options = JsThemeEngine.Options()): String {
        val inputs = highFidelityInputs(theme)
        return JsThemeEngine.inspect(context, theme.source, inputs, options)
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
