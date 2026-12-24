package com.yuemei.themebridge

import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ConversionOutcome
import com.yuemei.themebridge.model.InboxLink
import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.model.UnifiedTheme
import com.yuemei.themebridge.net.Downloader
import com.yuemei.themebridge.net.LinkParser
import com.yuemei.themebridge.net.Md3Handoff
import com.yuemei.themebridge.net.UpdateChecker
import com.yuemei.themebridge.store.ThemeRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiState(
    val themes: List<UnifiedTheme> = emptyList(),
    val busy: String? = null,
    val message: String? = null,
    val inbox: List<InboxLink> = emptyList(),
    val outcome: ConversionOutcome? = null,
    val outcomeThemeName: String = "",
    val outcomeTarget: AppKind? = null,
    val updateInfo: UpdateChecker.Info? = null,
    val updateDialog: Boolean = false,
    val updateChecking: Boolean = false,
    val updateDownloading: Boolean = false,
    val updateError: String? = null,
    val updateApkPath: String? = null,
    /** 下载进度 0..1（0 表示总长度未知）。 */
    val updateProgress: Float = 0f,
    val updateBytes: Long = 0L,
)

class AppViewModel(private val app: Application) : AndroidViewModel(app) {

    companion object {
        const val REPO = "cone97218-alt/yuemei"
        val UPDATE_MANIFEST_URLS = listOf(
            // GitHub Contents API（不走 CDN 缓存，能立刻拿到最新清单；未登录限 60 次/小时，对检查更新足够）
            "https://api.github.com/repos/$REPO/contents/update.json",
            "https://cdn.jsdelivr.net/gh/$REPO@main/update.json",
            "https://raw.githubusercontent.com/$REPO/main/update.json",
        )
    }

    val repo = ThemeRepository(app)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    // 更新包放应用内部目录（files/updates），比外部目录更稳，FileProvider 也已映射
    private val updatesDir: File = File(app.filesDir, "updates")

    /** 已跳到「安装未知应用」授权页，回到 App 后自动继续安装。 */
    private var pendingInstall = false

    val currentVersionName: String
    val currentVersionCode: Int

    init {
        val pkg = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        currentVersionName = pkg?.versionName ?: "1.0.0"
        currentVersionCode = pkg?.let { PackageInfoCompat.getLongVersionCode(it).toInt() } ?: 0
        refresh()
        checkUpdate(silent = true)
    }

    fun refresh() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { repo.themes() }
            _state.update { it.copy(themes = list) }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun toast(msg: String) = _state.update { it.copy(message = msg) }

    /** 把一批文件（选择器 / 分享 / 下载得到）导入主题库。 */
    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在解析 ${uris.size} 个文件…") }
            val ok = ArrayList<String>()
            val errors = ArrayList<String>()
            for (uri in uris) {
                try {
                    val (name, bytes) = withContext(Dispatchers.IO) { repo.readUri(uri) }
                    val added = withContext(Dispatchers.IO) { repo.importBytes(name, bytes) }
                    ok.addAll(added.map { "${it.name}（${it.source.short}）" })
                } catch (e: Exception) {
                    errors.add(e.message ?: "解析失败")
                }
            }
            val list = withContext(Dispatchers.IO) { repo.themes() }
            val msg = buildString {
                if (ok.isNotEmpty()) append("已导入 ${ok.size} 套主题：").append(ok.joinToString("、"))
                if (errors.isNotEmpty()) {
                    if (isNotEmpty()) append("；")
                    append("失败 ${errors.size} 个：").append(errors.distinct().joinToString("；"))
                }
            }
            _state.update { it.copy(busy = null, themes = list, message = msg) }
        }
    }

    fun importFiles(files: List<Pair<String, ByteArray>>) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在解析…") }
            val ok = ArrayList<String>()
            val errors = ArrayList<String>()
            for ((name, bytes) in files) {
                try {
                    val added = withContext(Dispatchers.IO) { repo.importBytes(name, bytes) }
                    ok.addAll(added.map { "${it.name}（${it.source.short}）" })
                } catch (e: Exception) {
                    errors.add("$name：" + (e.message ?: "解析失败"))
                }
            }
            val list = withContext(Dispatchers.IO) { repo.themes() }
            val msg = buildString {
                if (ok.isNotEmpty()) append("已导入 ${ok.size} 套主题：").append(ok.joinToString("、"))
                if (errors.isNotEmpty()) {
                    if (isNotEmpty()) append("；")
                    append("失败 ${errors.size} 个：").append(errors.distinct().joinToString("；"))
                }
            }
            _state.update { it.copy(busy = null, themes = list, message = msg) }
        }
    }

    /** 处理粘贴/分享过来的文本：提取链接放进收件箱；如果本身就是主题 JSON 就直接导入。 */
    fun handleText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if ((trimmed.startsWith("{") || trimmed.startsWith("[")) && trimmed.length > 40) {
            importFiles(listOf(("粘贴的主题.json" to trimmed.toByteArray(Charsets.UTF_8))))
            return
        }
        val links = LinkParser.extract(trimmed)
        if (links.isEmpty()) {
            toast("没有在文本里找到链接")
            return
        }
        _state.update { st ->
            val merged = (links + st.inbox).distinctBy { it.url }
            st.copy(inbox = merged, message = "识别到 ${links.size} 条链接，已放进收件箱")
        }
    }

    fun removeInboxLink(url: String) = _state.update { st -> st.copy(inbox = st.inbox.filterNot { it.url == url }) }

    fun clearInbox() = _state.update { it.copy(inbox = emptyList()) }

    /** 下载直链（或 legado:// 链接里的 src）并自动识别导入。 */
    fun downloadAndImport(link: InboxLink) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在下载：${link.title}…") }
            try {
                val target = if (link.kind == LinkKind.LEGADO_SCHEME) {
                    LinkParser.legadoSrc(link.url) ?: throw IllegalStateException("这个 legado 链接里没有 src 地址")
                } else link.url
                val (name, bytes) = withContext(Dispatchers.IO) {
                    val file = Downloader.download(target, repo.inboxDir)
                    file.name to file.readBytes()
                }
                val added = withContext(Dispatchers.IO) { repo.importBytes(name, bytes) }
                val list = withContext(Dispatchers.IO) { repo.themes() }
                _state.update {
                    it.copy(
                        busy = null, themes = list,
                        inbox = it.inbox.filterNot { l -> l.url == link.url },
                        message = "下载并导入成功：" + added.joinToString("、") { t -> "${t.name}（${t.source.short}）" },
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = "导入失败：" + (e.message ?: "下载或解析出错")) }
            }
        }
    }

    fun toggleFavorite(theme: UnifiedTheme) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.update(theme.copy(favorite = !theme.favorite)) }
            refresh()
        }
    }

    fun deleteTheme(theme: UnifiedTheme) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.delete(theme.id) }
            val list = withContext(Dispatchers.IO) { repo.themes() }
            _state.update { it.copy(themes = list, message = "已删除「${theme.name}」") }
        }
    }

    /** 转换并把产物存进主题库（转换结果直接出现在主题库里，可再次转换 / 发送到 MD3）。 */
    fun convert(theme: UnifiedTheme, target: AppKind, includeReader: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在转换为 ${target.short} 主题…") }
            try {
                val (outcome, saved) = withContext(Dispatchers.IO) { repo.convertAndSave(theme, target, includeReader) }
                val list = withContext(Dispatchers.IO) { repo.themes() }
                val msg = when {
                    outcome.files.isEmpty() -> "没有生成文件"
                    saved != null -> "转换完成，已存入主题库「${saved.name}」"
                    else -> "转换完成，生成 ${outcome.files.size} 个文件"
                }
                _state.update {
                    it.copy(
                        busy = null, themes = list, outcome = outcome, outcomeThemeName = theme.name, outcomeTarget = target,
                        message = msg,
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = "转换失败：" + (e.message ?: "未知错误")) }
            }
        }
    }

    fun clearOutcome() = _state.update { it.copy(outcome = null, outcomeTarget = null) }

    // ---------------------------------------------------------------- 一键发送到 MD3

    /** 通过 legado://import/readConfig 把阅读样式（含背景图、字体）直接送进 MD3 的阅读主题列表。 */
    fun importReadStyleToMd3(theme: UnifiedTheme) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                Md3Handoff.importReadStyle(app, theme, repo.store.assetSource(theme.id))
            }
            when (r) {
                is Md3Handoff.Result.Ok -> toast("已发送到 MD3，导入后到阅读页 →「主题」列表里就能看到")
                is Md3Handoff.Result.Failed -> toast(r.message)
            }
        }
    }

    /** 打开 MD3（没装会提示）。 */
    fun openMd3() {
        if (!Md3Handoff.openMd3(app)) toast("没有找到 MD3 版阅读（包名 io.legato.kazusa），请确认已安装")
    }

    // ---------------------------------------------------------------- 内置测试样例

    /** 导入打包在 assets/samples 里的内置测试样例（导入后就是普通主题，可随时在主题库删除）。 */
    fun importBundledSamples() {
        viewModelScope.launch {
            val files = withContext(Dispatchers.IO) {
                runCatching {
                    val assets = app.assets
                    assets.list("samples").orEmpty().filter { it.isNotBlank() }.sorted().map { name ->
                        name to assets.open("samples/$name").use { it.readBytes() }
                    }
                }.getOrDefault(emptyList())
            }
            if (files.isEmpty()) {
                toast("没有找到内置样例")
            } else {
                importFiles(files)
            }
        }
    }

    // ---------------------------------------------------------------- 在线更新

    fun checkUpdate(silent: Boolean = false) {
        if (_state.value.updateChecking || _state.value.updateDownloading) return
        viewModelScope.launch {
            _state.update { it.copy(updateChecking = true, updateError = null) }
            try {
                val info = withContext(Dispatchers.IO) { UpdateChecker.fetch(UPDATE_MANIFEST_URLS) }
                val hasNew = info.versionCode > currentVersionCode
                _state.update { st ->
                    st.copy(
                        updateChecking = false,
                        updateInfo = if (hasNew) info else st.updateInfo,
                        updateDialog = if (hasNew && !silent) true else st.updateDialog,
                        message = if (!hasNew && !silent) "已是最新版本 v${currentVersionName}" else st.message,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        updateChecking = false,
                        message = if (silent) it.message else "检查更新失败：" + (e.message ?: "网络错误"),
                    )
                }
            }
        }
    }

    fun openUpdateDialog() {
        val st = _state.value
        if (st.updateInfo != null) {
            _state.update { it.copy(updateDialog = true) }
        } else {
            checkUpdate(silent = false)
        }
    }

    fun dismissUpdateDialog() = _state.update { it.copy(updateDialog = false) }

    /** 下载 update.json 里给出的 APK（多个镜像依次尝试），下载完成后自动调起安装器。 */
    fun downloadUpdate() {
        val info = _state.value.updateInfo ?: return
        if (_state.value.updateDownloading) return
        viewModelScope.launch {
            _state.update {
                it.copy(updateDownloading = true, updateError = null, updateProgress = 0f, updateBytes = 0L, updateApkPath = null)
            }
            var lastError: Exception? = null
            for (url in info.apkUrls) {
                try {
                    val target = withContext(Dispatchers.IO) {
                        updatesDir.mkdirs()
                        val downloaded = Downloader.download(url, updatesDir) { done, total ->
                            _state.update { st ->
                                st.copy(
                                    updateBytes = done,
                                    updateProgress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f,
                                )
                            }
                        }
                        if (!Downloader.isZip(downloaded)) {
                            downloaded.delete()
                            throw IllegalStateException("下载到的不是安装包（镜像可能返回了错误页）")
                        }
                        val dest = File(updatesDir, "yuemei-${info.versionName.ifBlank { "latest" }}.apk")
                        if (dest.exists()) dest.delete()
                        if (downloaded.absolutePath != dest.absolutePath) {
                            if (!downloaded.renameTo(dest)) {
                                downloaded.copyTo(dest, overwrite = true)
                                downloaded.delete()
                            }
                        }
                        dest
                    }
                    _state.update {
                        it.copy(
                            updateDownloading = false, updateApkPath = target.absolutePath, updateError = null,
                            updateProgress = 1f, message = "新版本已下载完成，正在打开安装器…",
                        )
                    }
                    autoInstall()
                    return@launch
                } catch (e: Exception) {
                    lastError = e
                }
            }
            _state.update {
                it.copy(
                    updateDownloading = false,
                    updateError = "下载失败：" + (lastError?.message ?: "网络错误") + "。可以点「浏览器打开」手动下载安装包",
                )
            }
        }
    }

    /**
     * 下载完成后自动安装：已允许「安装未知应用」就直接调起系统安装器；
     * 没允许就跳到授权页，回来时 [onActivityResume] 会自动继续安装。
     */
    private fun autoInstall() {
        val path = _state.value.updateApkPath ?: return
        val file = File(path)
        if (!file.isFile) {
            toast("安装包不存在，请重新下载")
            return
        }
        if (!app.packageManager.canRequestPackageInstalls()) {
            pendingInstall = true
            _state.update { it.copy(updateError = "下载完成。请打开「允许安装未知应用」，返回后会自动弹出安装界面") }
            sysToast("请允许「阅美」安装未知应用，返回后自动安装")
            runCatching {
                app.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure { sysToast("请到系统设置 → 应用 → 阅美 → 安装未知应用 里允许") }
            return
        }
        pendingInstall = false
        launchInstaller(file)
    }

    /** 回到 App 时调用：如果之前在等「安装未知应用」授权，授权完成后自动打开安装器。 */
    fun onActivityResume() {
        if (!pendingInstall) return
        val path = _state.value.updateApkPath ?: return
        val file = File(path)
        if (file.isFile && app.packageManager.canRequestPackageInstalls()) {
            pendingInstall = false
            _state.update { it.copy(updateError = null) }
            launchInstaller(file)
        }
    }

    /** 调起系统安装器。 */
    fun installUpdate(context: Context) {
        val path = _state.value.updateApkPath
        if (path.isNullOrBlank() || !File(path).isFile) {
            toast("安装包不存在，请重新下载")
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            pendingInstall = true
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            toast("请允许「阅美」安装未知应用，返回后会自动打开安装界面")
            return
        }
        launchInstaller(File(path))
    }

    /**
     * 调起系统安装器。用 FileProvider 的 content:// 地址 + 读权限；带上 clipData 让各厂商 ROM 都能授予权限，
     * 并准备 ACTION_INSTALL_PACKAGE 兜底。失败时把原因写进弹窗并弹系统 Toast（Toast 在弹窗之上可见）。
     */
    private fun launchInstaller(file: File) {
        val uri = try {
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        } catch (e: Exception) {
            reportInstallError("找不到安装包的访问路径：${e.message ?: "FileProvider 未配置"}")
            return
        }
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            clipData = ClipData.newRawUri("apk", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val first = runCatching { app.startActivity(view) }
        if (first.isSuccess) return
        val legacy = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            clipData = ClipData.newRawUri("apk", uri)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, app.packageName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val second = runCatching { app.startActivity(legacy) }
        if (second.isFailure) {
            reportInstallError("调起系统安装器失败：" + (second.exceptionOrNull()?.message ?: first.exceptionOrNull()?.message ?: "未知错误"))
        }
    }

    private fun reportInstallError(msg: String) {
        _state.update { it.copy(updateError = msg + "。可点「浏览器打开」手动下载安装") }
        sysToast(msg)
    }

    /** 系统 Toast：在弹窗之上也可见（Snackbar 会被弹窗挡住）。 */
    private fun sysToast(msg: String) {
        runCatching { Toast.makeText(app, msg, Toast.LENGTH_LONG).show() }
    }
}
