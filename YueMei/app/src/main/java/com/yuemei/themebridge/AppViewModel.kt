package com.yuemei.themebridge

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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

    private val updatesDir: File = File(app.getExternalFilesDir(null) ?: app.filesDir, "updates")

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

    fun convert(theme: UnifiedTheme, target: AppKind, includeReader: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在转换为 ${target.short} 主题…") }
            try {
                val outcome = withContext(Dispatchers.IO) { repo.convert(theme, target, includeReader) }
                _state.update {
                    it.copy(
                        busy = null, outcome = outcome, outcomeThemeName = theme.name, outcomeTarget = target,
                        message = if (outcome.files.isEmpty()) "没有生成文件" else "转换完成，生成 ${outcome.files.size} 个文件",
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = "转换失败：" + (e.message ?: "未知错误")) }
            }
        }
    }

    fun clearOutcome() = _state.update { it.copy(outcome = null, outcomeTarget = null) }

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

    /** 下载 update.json 里给出的 APK（多个镜像地址依次尝试）。 */
    fun downloadUpdate() {
        val info = _state.value.updateInfo ?: return
        if (_state.value.updateDownloading) return
        viewModelScope.launch {
            _state.update { it.copy(updateDownloading = true, updateError = null) }
            var lastError: Exception? = null
            for (url in info.apkUrls) {
                try {
                    val target = withContext(Dispatchers.IO) {
                        updatesDir.mkdirs()
                        val downloaded = Downloader.download(url, updatesDir)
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
                            message = "新版本已下载完成，点「安装更新」即可",
                        )
                    }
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

    /** 调起系统安装器安装已下载的 APK；未授予「安装未知应用」时先跳到授权页。 */
    fun installUpdate(context: Context) {
        val path = _state.value.updateApkPath
        if (path.isNullOrBlank() || !File(path).isFile) {
            toast("安装包不存在，请重新下载")
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            toast("请先允许「阅美」安装未知应用，返回后再点一次安装")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(path))
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure { toast("调起安装器失败：" + (it.message ?: "未知错误")) }
    }
}
