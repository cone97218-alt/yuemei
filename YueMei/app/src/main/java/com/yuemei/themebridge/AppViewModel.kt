package com.yuemei.themebridge

import android.app.Application
import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
import com.yuemei.themebridge.engine.JsThemeEngine
import com.yuemei.themebridge.format.RedPrivateCodec
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.model.GeneratedFile
import org.json.JSONObject
import com.yuemei.themebridge.net.Downloader
import com.yuemei.themebridge.net.drive.BaiduClient
import com.yuemei.themebridge.net.drive.CookieVault
import com.yuemei.themebridge.net.drive.DriveClient
import com.yuemei.themebridge.net.drive.DriveDedupe
import com.yuemei.themebridge.net.drive.DriveHttp
import com.yuemei.themebridge.net.drive.DriveManager
import com.yuemei.themebridge.net.drive.DriveNode
import com.yuemei.themebridge.net.drive.LoginRequiredException
import com.yuemei.themebridge.net.drive.PasswordRequiredException
import com.yuemei.themebridge.net.drive.ShareContext
import com.yuemei.themebridge.net.drive.WebViewTakeoverException
import com.yuemei.themebridge.net.LinkParser
import com.yuemei.themebridge.net.Md3Handoff
import com.yuemei.themebridge.net.UpdateChecker
import com.yuemei.themebridge.store.ThemeRepository
import com.yuemei.themebridge.word.SafWordScanner
import com.yuemei.themebridge.word.ShizukuScanner
import com.yuemei.themebridge.word.ShizukuStatus
import com.yuemei.themebridge.word.WordDocResult
import com.yuemei.themebridge.word.WordLink
import com.yuemei.themebridge.word.WordLinkExtractor
import com.yuemei.themebridge.word.WordScanState
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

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
    val updateApkSize: Long = 0L,
    /** 下载进度 0..1（0 表示总长度未知）。 */
    val updateProgress: Float = 0f,
    val updateBytes: Long = 0L,
    val driveBrowser: DriveBrowserState? = null,
    val webViewOverlay: WebViewOverlayState? = null,
    /** 内置网页里点文件触发的下载任务（在网页弹窗里显示进度，不用关掉网页）。 */
    val webDownloads: List<WebDownloadTask> = emptyList(),
    val passwordPrompt: PasswordPromptState? = null,
    val inspect: InspectSummary? = null,
    val redMapping: RedMappingState? = null,
    val remapResultThemeId: String? = null,
    val md3Merge: Md3MergeState? = null,
    /** Word 网盘链接提取（Shizuku 扫描 / 分享打开 Word）。 */
    val wordScan: WordScanState = WordScanState(),
)

data class Md3MergeState(
    val themeId: String,
    val themeName: String,
    val candidates: List<Pair<String, String>>,
)

data class InspectSummary(
    val format: String,
    val name: String,
    val colors: List<Pair<String, String>>,
    val previewBase64: String?,
    val previewMime: String,
    val details: List<String>,
    val warnings: List<String>,
)

data class RedImageUi(
    val index: Int,
    val width: Int,
    val height: Int,
    val format: String,
    val size: Int,
)

data class RedMappingState(
    val themeId: String,
    val themeName: String,
    val fileName: String,
    val images: List<RedImageUi>,
    val roles: Map<String, Int> = emptyMap(),
)

data class DriveBrowserState(
    val link: InboxLink,
    val password: String = "",
    val title: String = "网盘文件",
    val folderStack: List<Pair<String, String>> = listOf("根目录" to ""),
    val items: List<DriveNode> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val needPassword: Boolean = false,
    val downloadingId: String? = null,
    val downloadProgress: Float = 0f,
    val statusNote: String? = null,
    val loggedIn: Boolean = false,
    val batchMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val batchRunning: Boolean = false,
    val batchTotal: Int = 0,
    val batchDone: Int = 0,
    val batchCurrent: String? = null,
    val dedupe: Boolean = true,
)

data class WebViewOverlayState(
    val url: String,
    val title: String,
    val kind: LinkKind,
    /** true = 登录 Cookie 抓取；false = 内置网页下载接管 */
    val forLogin: Boolean,
    val message: String = "",
)

data class PasswordPromptState(
    val fileName: String,
    val message: String,
)

data class WebDownloadTask(
    val id: String,
    val name: String,
    val url: String,
    /** queued / downloading / importing / done / failed */
    val status: String,
    val progressText: String = "",
    val detail: String = "",
) {
    val active: Boolean get() = status == "queued" || status == "downloading" || status == "importing"
}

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

    // Word 扫描任务与 Shizuku 状态监听
    private var wordScanJob: Job? = null
    @Volatile
    private var wordScanCancelled = false
    private val shizukuBinderReceivedListener = Shizuku.OnBinderReceivedListener { refreshShizukuStatus() }
    private val shizukuBinderDeadListener = Shizuku.OnBinderDeadListener { refreshShizukuStatus() }
    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuScanner.REQUEST_CODE) {
            val ok = grantResult == PackageManager.PERMISSION_GRANTED
            refreshShizukuStatus()
            _state.update {
                it.copy(
                    wordScan = it.wordScan.copy(
                        message = if (ok) "已获得 Shizuku 权限，可以开始扫描了" else "未授权 Shizuku 权限，无法读取小红书私有目录",
                        messageIsError = !ok,
                    )
                )
            }
            if (ok) toast("已获得 Shizuku 权限")
        }
    }

    // 更新包放应用内部目录（files/updates），比外部目录更稳，FileProvider 也已映射
    private val updatesDir: File = File(app.filesDir, "updates")

    // 网盘会话缓存（按链接 URL 复用 Cookie、stoken、shareid 等会话参数）
    private val driveSessions = LinkedHashMap<String, ShareContext>()
    /** 网盘目录缓存：key = 链接 + "|" + 文件夹 key，进出文件夹时秒开并后台刷新。 */
    private val folderCache = HashMap<String, List<DriveNode>>()

    private fun folderCacheKey(link: InboxLink, key: String?): String = link.url + "|" + (key ?: "")
    private val driveFolderKeys = LinkedHashMap<String, String>()
    private val pendingSecretFiles = LinkedHashMap<String, ByteArray>()

    /** 当前前台 Activity 的弱引用：调起系统安装器时优先用它，避免后台启动 Activity 被系统拦截。 */
    private var hostActivity: java.lang.ref.WeakReference<android.app.Activity>? = null

    fun attachActivity(activity: android.app.Activity) {
        hostActivity = java.lang.ref.WeakReference(activity)
    }

    /** 已跳到「安装未知应用」授权页，回到 App 后自动继续安装。 */
    private var pendingInstall = false

    /** 最近一次收到安装状态回调的时间（elapsedRealtime），用于判断会话安装是否毫无回音。 */
    @Volatile
    private var lastInstallEventAt = 0L

    val currentVersionName: String
    val currentVersionCode: Int

    init {
        val pkg = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        currentVersionName = pkg?.versionName ?: "1.0.0"
        currentVersionCode = pkg?.let { PackageInfoCompat.getLongVersionCode(it).toInt() } ?: 0
        refresh()
        checkUpdate(silent = true)
        viewModelScope.launch {
            UpdateInstallBus.events.collect { (status, msg) -> handleInstallStatus(status, msg) }
        }
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderReceivedListener)
            Shizuku.addBinderDeadListener(shizukuBinderDeadListener)
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        }
        refreshShizukuStatus()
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

    fun importFiles(files: List<Pair<String, ByteArray>>, password: String? = null, redKey: String? = null) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在解析…") }
            val ok = ArrayList<String>()
            val errors = ArrayList<String>()
            for ((name, bytes) in files) {
                try {
                    val added = withContext(Dispatchers.IO) { repo.importBytes(name, bytes, password = password, redKey = redKey) }
                    ok.addAll(added.map { "${it.name}（${it.source.short}）" })
                } catch (e: Exception) {
                    val msg = e.message ?: "解析失败"
                    val needPwd = password.isNullOrEmpty() && (msg.contains("密码") || msg.contains("加密") || msg.contains("redKey") || msg.contains("提取码"))
                    if (needPwd) {
                        pendingSecretFiles[name] = bytes
                        _state.update {
                            it.copy(
                                busy = null, themes = it.themes,
                                passwordPrompt = PasswordPromptState(name, msg),
                                message = if (ok.isNotEmpty()) "已导入：${ok.joinToString("、")}" else it.message,
                            )
                        }
                        return@launch
                    }
                    errors.add("$name：" + msg)
                }
            }
            pendingSecretFiles.clear()
            val list = withContext(Dispatchers.IO) { repo.themes() }
            val msg = buildString {
                if (ok.isNotEmpty()) append("已导入 ${ok.size} 套主题：").append(ok.joinToString("、"))
                if (errors.isNotEmpty()) {
                    if (isNotEmpty()) append("；")
                    append("失败 ${errors.size} 个：").append(errors.distinct().joinToString("；"))
                }
            }
            _state.update { it.copy(busy = null, themes = list, message = msg.ifBlank { null }) }
        }
    }

    fun dismissPasswordPrompt() {
        pendingSecretFiles.clear()
        _state.update { it.copy(passwordPrompt = null) }
    }

    fun retryPasswordPrompt(password: String) {
        val prompt = _state.value.passwordPrompt ?: return
        val bytes = pendingSecretFiles[prompt.fileName]
        _state.update { it.copy(passwordPrompt = null) }
        if (bytes != null) {
            importFiles(listOf(prompt.fileName to bytes), password = password.ifBlank { null })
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

    // ---------------------------------------------------------------- Word 网盘链接提取

    fun openWordScan() {
        refreshShizukuStatus()
        _state.update { it.copy(wordScan = it.wordScan.copy(open = true)) }
    }

    fun closeWordScan() {
        if (_state.value.wordScan.scanning) cancelWordScan()
        _state.update { it.copy(wordScan = it.wordScan.copy(open = false)) }
    }

    fun setWordScanDays(days: Int) {
        val d = days.coerceIn(1, 365)
        _state.update { it.copy(wordScan = it.wordScan.copy(days = d)) }
    }

    fun refreshShizukuStatus() {
        viewModelScope.launch {
            val st = withContext(Dispatchers.IO) {
                runCatching { ShizukuScanner.status(app) }.getOrDefault(ShizukuStatus.UNKNOWN)
            }
            _state.update { it.copy(wordScan = it.wordScan.copy(status = st)) }
        }
    }

    fun requestShizukuPermission() {
        when (_state.value.wordScan.status) {
            ShizukuStatus.NOT_INSTALLED -> {
                toast("请先安装并启动 Shizuku")
                return
            }
            ShizukuStatus.NOT_RUNNING -> {
                toast("Shizuku 服务未运行，请先用无线调试启动 Shizuku")
                return
            }
            ShizukuStatus.GRANTED -> {
                toast("已经拥有 Shizuku 权限")
                return
            }
            else -> {}
        }
        try {
            Shizuku.requestPermission(ShizukuScanner.REQUEST_CODE)
        } catch (e: Exception) {
            toast("申请权限失败：" + readableError(e))
            refreshShizukuStatus()
        }
    }

    fun cancelWordScan() {
        wordScanCancelled = true
        wordScanJob?.cancel()
    }

    fun startWordScan() {
        if (_state.value.wordScan.scanning) return
        wordScanCancelled = false
        val days = _state.value.wordScan.days
        wordScanJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    wordScan = it.wordScan.copy(
                        scanning = true, progress = "正在检查 Shizuku…", results = emptyList(),
                        message = null, messageIsError = false, sourceNote = null,
                    )
                )
            }
            try {
                val status = withContext(Dispatchers.IO) {
                    runCatching { ShizukuScanner.status(app) }.getOrDefault(ShizukuStatus.UNKNOWN)
                }
                _state.update { it.copy(wordScan = it.wordScan.copy(status = status)) }
                if (status != ShizukuStatus.GRANTED) {
                    val msg = when (status) {
                        ShizukuStatus.NOT_INSTALLED -> "未安装 Shizuku：请先安装 Shizuku 并用无线调试启动"
                        ShizukuStatus.NOT_RUNNING -> "Shizuku 服务未运行：请打开 Shizuku，用无线调试启动后重试（手机重启后需要重新启动）"
                        ShizukuStatus.NOT_GRANTED -> "还没有获得 Shizuku 授权，请点「申请 Shizuku 权限」"
                        else -> "无法检测 Shizuku 状态，请点「刷新状态」重试"
                    }
                    _state.update {
                        it.copy(
                            wordScan = it.wordScan.copy(
                                scanning = false, progress = "", message = msg, messageIsError = true,
                            )
                        )
                    }
                    return@launch
                }
                val outcome = withContext(Dispatchers.IO) { performWordScan(days) }
                _state.update { st ->
                    val ws = st.wordScan
                    val msg = when {
                        outcome.errorMessage != null -> outcome.errorMessage
                        outcome.totalLinks == 0 -> buildString {
                            append("扫描了 ${outcome.scanned} 个 Word 文档，没有识别到网盘链接")
                            if (outcome.failed > 0) append("（其中 ${outcome.failed} 个读取失败）")
                            append("；可以试试把天数调大")
                        }
                        else -> "扫描完成：${outcome.scanned} 个文档，识别到 ${outcome.totalLinks} 条链接"
                    }
                    st.copy(
                        wordScan = ws.copy(
                            scanning = false, progress = "", results = outcome.docs, message = msg,
                            messageIsError = outcome.errorMessage != null,
                            scannedAt = System.currentTimeMillis(),
                            sourceNote = outcome.sourceNote,
                        )
                    )
                }
            } catch (e: CancellationException) {
                _state.update {
                    it.copy(
                        wordScan = it.wordScan.copy(
                            scanning = false, progress = "", message = "已取消扫描", messageIsError = false,
                        )
                    )
                }
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        wordScan = it.wordScan.copy(
                            scanning = false, progress = "", message = "扫描失败：" + readableError(e), messageIsError = true,
                        )
                    )
                }
            } finally {
                wordScanCancelled = false
            }
        }
    }

    private data class WordScanOutcome(
        val docs: List<WordDocResult>,
        val scanned: Int,
        val totalLinks: Int,
        val failed: Int = 0,
        val errorMessage: String? = null,
        val sourceNote: String? = null,
    )

    /** 在 IO 线程执行 Shizuku 扫描：探测目录 → find 文档 → 逐个 base64 读取 → 解析提取。 */
    private fun performWordScan(days: Int): WordScanOutcome {
        val stop = { wordScanCancelled }
        val probe = ShizukuScanner.exec(ShizukuScanner.probeCommand(), 10000, stop)
        if (probe.cancelled) throw CancellationException("已取消扫描")
        if (probe.timedOut) return WordScanOutcome(emptyList(), 0, 0, errorMessage = "访问小红书目录超时，请重试")
        val probeText = (probe.stdout + "\n" + probe.stderr).trim()
        if (probe.exitCode != 0 || probe.stdout.isBlank()) {
            val detail = probeText.lines().firstOrNull { it.isNotBlank() }?.take(120).orEmpty()
            val why = when {
                detail.contains("No such file", true) || detail.contains("不存在") ->
                    "没有找到小红书私有目录（可能未安装小红书或还没下载过文件）"
                detail.contains("Permission", true) ->
                    "没有读取权限，请确认 Shizuku 已授权并正在运行"
                detail.isNotEmpty() -> detail
                else -> "目录不存在或无法访问"
            }
            return WordScanOutcome(emptyList(), 0, 0, errorMessage = "无法访问小红书目录：$why")
        }
        _state.update { it.copy(wordScan = it.wordScan.copy(progress = "正在查找最近 $days 天的 Word 文档…")) }
        val find = ShizukuScanner.exec(ShizukuScanner.findDocsCommand(days), 30000, stop)
        if (find.cancelled) throw CancellationException("已取消扫描")
        if (find.timedOut) return WordScanOutcome(emptyList(), 0, 0, errorMessage = "查找 Word 文档超时，请重试")
        val files = ShizukuScanner.parseDocList(find.stdout)
        val subDirs = runCatching {
            ShizukuScanner.exec(ShizukuScanner.listSubDirsCommand(), 6000, stop).stdout.trim()
        }.getOrDefault("")
        if (files.isEmpty()) {
            val hint = if (subDirs.isNotBlank()) "（目录内容：${subDirs.replace('\n', '、').take(100)}）" else ""
            return WordScanOutcome(
                emptyList(), 0, 0,
                errorMessage = "最近 $days 天没有在小红书目录里找到 Word 文档$hint。可以试试把天数调大，或在 App 里用其他应用打开 Word 文档。",
                sourceNote = subDirs.takeIf { it.isNotBlank() },
            )
        }
        val docs = ArrayList<WordDocResult>()
        val seenUrls = HashSet<String>()
        var totalLinks = 0
        var failed = 0
        for ((index, f) in files.withIndex()) {
            if (wordScanCancelled) throw CancellationException("已取消扫描")
            _state.update {
                it.copy(wordScan = it.wordScan.copy(progress = "正在扫描第 ${index + 1}/${files.size} 个文档：${f.name}"))
            }
            if (f.size > ShizukuScanner.MAX_FILE_BYTES) {
                failed++
                docs.add(
                    WordDocResult(
                        docName = f.name, path = f.path, mtimeMs = f.mtimeSec * 1000, size = f.size,
                        error = "文件过大（${f.size / 1024 / 1024} MB），已跳过",
                    )
                )
                continue
            }
            try {
                val bytes = ShizukuScanner.readFile(f.path, 25000, stop)
                val extracted = WordLinkExtractor.extract(f.name, bytes)
                val unique = ArrayList<WordLink>()
                for (link in extracted.links) {
                    if (seenUrls.add(WordLinkExtractor.dedupeKey(link.url))) unique.add(link)
                }
                totalLinks += unique.size
                val warning = when {
                    unique.isNotEmpty() && extracted.format == "doc" -> extracted.warnings.firstOrNull()
                    unique.isEmpty() && extracted.warnings.isNotEmpty() && extracted.format != "doc" -> extracted.warnings.first()
                    else -> null
                }
                if (unique.isNotEmpty() || warning != null) {
                    docs.add(
                        WordDocResult(
                            docName = f.name, path = f.path, mtimeMs = f.mtimeSec * 1000, size = f.size,
                            links = unique, warning = warning,
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                docs.add(
                    WordDocResult(
                        docName = f.name, path = f.path, mtimeMs = f.mtimeSec * 1000, size = f.size,
                        error = readableError(e),
                    )
                )
            }
        }
        return WordScanOutcome(
            docs = docs, scanned = files.size, totalLinks = totalLinks, failed = failed,
            sourceNote = subDirs.takeIf { it.isNotBlank() },
        )
    }

    /** 判断一个 content:// URI 是不是 Word 文档（后缀或 MIME）。 */
    fun isWordUri(uri: Uri): Boolean {
        val name = runCatching { repo.uriName(uri) }.getOrNull().orEmpty().lowercase()
        if (name.endsWith(".docx") || name.endsWith(".doc")) return true
        val mime = runCatching { app.contentResolver.getType(uri) }.getOrNull().orEmpty().lowercase()
        return mime == "application/msword" ||
            mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    }

    /** 方案 1：处理「用其他应用打开 / 分享」进来的 Word 文档 URI。 */
    fun handleWordUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在读取 Word 文档…") }
            val docs = ArrayList<WordDocResult>()
            val seen = HashSet<String>()
            val errors = ArrayList<String>()
            var totalLinks = 0
            for (uri in uris) {
                try {
                    val (name, bytes) = withContext(Dispatchers.IO) { repo.readUri(uri) }
                    val extracted = withContext(Dispatchers.IO) { WordLinkExtractor.extract(name, bytes) }
                    val unique = ArrayList<WordLink>()
                    for (l in extracted.links) {
                        if (seen.add(WordLinkExtractor.dedupeKey(l.url))) unique.add(l)
                    }
                    totalLinks += unique.size
                    val warning = when {
                        unique.isNotEmpty() && extracted.format == "doc" -> extracted.warnings.firstOrNull()
                        unique.isEmpty() && extracted.warnings.isNotEmpty() -> extracted.warnings.first()
                        else -> null
                    }
                    docs.add(WordDocResult(docName = name, links = unique, size = bytes.size.toLong(), warning = warning))
                } catch (e: Exception) {
                    errors.add(readableError(e))
                }
            }
            val firstWarning = docs.firstNotNullOfOrNull { it.warning }
            val msg = when {
                docs.isEmpty() && errors.isNotEmpty() -> "读取 Word 文档失败：" + errors.distinct().joinToString("；")
                totalLinks == 0 -> "已读取 ${docs.size} 个 Word 文档，没有识别到网盘链接" +
                    (firstWarning?.let { "（$it）" } ?: "")
                else -> "已从 Word 文档识别到 $totalLinks 条链接"
            }
            _state.update {
                it.copy(
                    busy = null,
                    wordScan = it.wordScan.copy(
                        open = true, scanning = false, progress = "", results = docs, message = msg,
                        messageIsError = totalLinks == 0 && errors.isNotEmpty(),
                        scannedAt = System.currentTimeMillis(),
                        sourceNote = "来自「用其他应用打开 / 分享」的 Word 文档",
                    ),
                )
            }
        }
    }

    fun addWordLinkToInbox(link: WordLink) {
        val inboxLink = link.toInboxLink()
        _state.update { st ->
            if (st.inbox.any { it.url == inboxLink.url }) {
                st.copy(message = "这条链接已经在收件箱里了")
            } else {
                st.copy(inbox = listOf(inboxLink) + st.inbox, message = "已加入收件箱：${inboxLink.title}")
            }
        }
    }

    fun addAllWordResultsToInbox() {
        val links = _state.value.wordScan.results.flatMap { it.links }.map { it.toInboxLink() }
        if (links.isEmpty()) {
            toast("没有可加入收件箱的链接")
            return
        }
        var added = 0
        _state.update { st ->
            val existing = st.inbox.map { it.url }.toMutableSet()
            val newOnes = ArrayList<InboxLink>()
            for (l in links) {
                if (existing.add(l.url)) {
                    newOnes.add(l)
                    added++
                }
            }
            st.copy(
                inbox = newOnes + st.inbox,
                message = if (added > 0) "已把 $added 条链接加入收件箱" else "这些链接都已经在收件箱里了",
            )
        }
    }

    /** 手动选择目录（SAF）后扫描其中的 Word 文档。 */
    fun scanWordFromTree(treeUri: Uri) {
        if (_state.value.wordScan.scanning) return
        wordScanCancelled = false
        wordScanJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    wordScan = it.wordScan.copy(
                        open = true, scanning = true, progress = "正在读取所选目录…", results = emptyList(),
                        message = null, messageIsError = false, sourceNote = "手动选择的目录（SAF）",
                    )
                )
            }
            try {
                val res: Pair<List<WordDocResult>, String?> = withContext(Dispatchers.IO) {
                    val found = SafWordScanner.listWordDocs(app, treeUri)
                    if (found.isEmpty()) {
                        return@withContext Pair<List<WordDocResult>, String?>(emptyList(), "所选目录里没有找到 .doc/.docx 文件")
                    }
                    val out = ArrayList<WordDocResult>()
                    val seen = HashSet<String>()
                    for ((i, item) in found.withIndex()) {
                        if (wordScanCancelled) throw CancellationException("已取消扫描")
                        _state.update {
                            it.copy(wordScan = it.wordScan.copy(progress = "正在扫描第 ${i + 1}/${found.size} 个文档：${item.first}"))
                        }
                        try {
                            val bytes = app.contentResolver.openInputStream(item.second)?.use { it.readBytes() }
                                ?: throw IllegalStateException("无法读取文件")
                            val extracted = WordLinkExtractor.extract(item.first, bytes)
                            val unique = ArrayList<WordLink>()
                            for (l in extracted.links) {
                                if (seen.add(WordLinkExtractor.dedupeKey(l.url))) unique.add(l)
                            }
                            val warning = when {
                                unique.isNotEmpty() && extracted.format == "doc" -> extracted.warnings.firstOrNull()
                                unique.isEmpty() && extracted.warnings.isNotEmpty() && extracted.format != "doc" -> extracted.warnings.first()
                                else -> null
                            }
                            if (unique.isNotEmpty() || warning != null) {
                                out.add(
                                    WordDocResult(
                                        docName = item.first, path = item.second.toString(), links = unique,
                                        size = bytes.size.toLong(), warning = warning,
                                    )
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            out.add(
                                WordDocResult(
                                    docName = item.first, path = item.second.toString(),
                                    error = readableError(e),
                                )
                            )
                        }
                    }
                    Pair<List<WordDocResult>, String?>(out, null)
                }
                val (results, emptyMsg) = res
                val totalLinks = results.sumOf { it.links.size }
                val failed = results.count { it.error != null }
                val msg = emptyMsg ?: when {
                    totalLinks == 0 -> "扫描完成：没有识别到网盘链接" + if (failed > 0) "（其中 $failed 个读取失败）" else ""
                    else -> "扫描完成：识别到 $totalLinks 条链接"
                }
                _state.update {
                    it.copy(
                        wordScan = it.wordScan.copy(
                            scanning = false, progress = "", results = results, message = msg,
                            messageIsError = emptyMsg != null,
                            scannedAt = System.currentTimeMillis(),
                        )
                    )
                }
            } catch (e: CancellationException) {
                _state.update {
                    it.copy(
                        wordScan = it.wordScan.copy(
                            scanning = false, progress = "", message = "已取消扫描", messageIsError = false,
                        )
                    )
                }
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        wordScan = it.wordScan.copy(
                            scanning = false, progress = "", message = "扫描失败：" + readableError(e), messageIsError = true,
                        )
                    )
                }
            } finally {
                wordScanCancelled = false
            }
        }
    }

    private fun readableError(e: Throwable): String {
        val msg = e.message?.trim()
        if (!msg.isNullOrEmpty() && msg != "null") return msg
        return when (e) {
            is SecurityException -> "没有读取权限"
            is java.io.FileNotFoundException -> "文件不存在或无法访问"
            else -> "操作失败，请重试"
        }
    }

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

    // ---------------------------------------------------------------- 网盘直接下载与导入

    private fun currentShare(link: InboxLink, password: String): ShareContext {
        val key = link.url
        val exist = driveSessions[key]
        if (exist != null && exist.password == password) return exist
        val s = DriveManager.newSession(app, link, password)
        driveSessions[key] = s
        return s
    }

    private fun folderKeyOf(kind: LinkKind, node: DriveNode): String {
        return if (kind == LinkKind.BAIDU) (node.extra["path"] ?: node.id) else node.id
    }

    /**
     * 并行展开文件夹树：最多 5 个并发请求，命中 folderCache 的目录不再重复拉取，
     * 结果顺带写回 folderCache，之后在浏览器里进目录可以秒开。
     */
    private suspend fun expandDriveFolderTree(
        client: DriveClient,
        session: ShareContext,
        kind: LinkKind,
        rootDirs: List<DriveNode>,
        files: MutableList<DriveNode>,
        failures: MutableList<String>,
        isCancelled: () -> Boolean,
        onProgress: (expanded: Int, dirName: String, foundFiles: Int) -> Unit,
    ) {
        val sem = Semaphore(5)
        val expanded = AtomicInteger(0)
        val cachePrefix = session.link.url + "|"
        suspend fun CoroutineScope.walk(dir: DriveNode, depth: Int) {
            if (isCancelled() || depth >= 6 || files.size >= 600) return
            val key = folderKeyOf(kind, dir)
            val cacheKey = cachePrefix + key
            val children: List<DriveNode> = try {
                val cached = folderCache[cacheKey]
                if (cached != null) cached else {
                    sem.withPermit { withContext(Dispatchers.IO) { client.list(session, key) } }
                        .also { folderCache[cacheKey] = it }
                }
            } catch (e: Exception) {
                failures.add("${dir.name}：${e.message ?: "展开失败"}")
                return
            }
            val n = expanded.incrementAndGet()
            onProgress(n, dir.name, files.size)
            for (c in children) {
                if (c.isDir) {
                    if (depth + 1 < 6) launch { walk(c, depth + 1) }
                } else {
                    files.add(c)
                }
            }
        }
        coroutineScope {
            for (d in rootDirs) launch { walk(d, 0) }
        }
    }

    fun openDriveBrowser(link: InboxLink, password: String? = null) {
        val pwd = password ?: link.password ?: ""
        val client = DriveManager.clientFor(app, link.kind)
        val session = currentShare(link, pwd)
        val cached = folderCache[folderCacheKey(link, null)]
        _state.update {
            it.copy(
                driveBrowser = DriveBrowserState(
                    link = link, password = pwd, title = link.title,
                    items = cached.orEmpty(), loading = cached == null, error = null, statusNote = null,
                    loggedIn = DriveManager.isLoggedIn(app, link.kind),
                )
            )
        }
        if (client == null) {
            openWebViewDownload(link.url, link.title, link.kind, "该网盘请在内置网页中点击文件下载")
            return
        }
        viewModelScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { client.list(session, null) }
                folderCache[folderCacheKey(link, null)] = items
                _state.update {
                    val cur = it.driveBrowser
                    if (cur == null || cur.link.url != link.url) it
                    else it.copy(
                        driveBrowser = cur.copy(
                            items = items, loading = false, error = null, needPassword = false,
                            statusNote = if (items.isEmpty()) "空目录" else null,
                        )
                    )
                }
            } catch (e: Exception) {
                // 有缓存时刷新失败不打断浏览
                if (cached != null) {
                    _state.update { st -> st.copy(driveBrowser = st.driveBrowser?.copy(loading = false)) }
                } else {
                    handleDriveError(link, pwd, e)
                }
            }
        }
    }

    fun updateDriveBrowserPassword(pwd: String) {
        _state.update { st -> st.copy(driveBrowser = st.driveBrowser?.copy(password = pwd)) }
    }

    fun submitDriveBrowserPassword() {
        val db = _state.value.driveBrowser ?: return
        folderCache.keys.removeAll { it.startsWith(db.link.url + "|") }
        openDriveBrowser(db.link, db.password)
    }

    private fun loadDriveFolder(db: DriveBrowserState, newStack: List<Pair<String, String>>, title: String) {
        val key = newStack.last().second.ifBlank { null }
        val client = DriveManager.clientFor(app, db.link.kind) ?: return
        val session = currentShare(db.link, db.password)
        val cacheKey = folderCacheKey(db.link, key)
        val cached = folderCache[cacheKey]
        _state.update {
            it.copy(
                driveBrowser = db.copy(
                    title = title, folderStack = newStack,
                    items = cached.orEmpty(), loading = cached == null, error = null, statusNote = null,
                    selectedIds = emptySet(), batchMode = if (cached == null) db.batchMode else db.batchMode,
                )
            )
        }
        viewModelScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { client.list(session, key) }
                folderCache[cacheKey] = items
                _state.update {
                    val cur = it.driveBrowser
                    if (cur == null || cur.folderStack.lastOrNull()?.second != (key ?: "")) it
                    else it.copy(
                        driveBrowser = cur.copy(
                            items = items, loading = false, error = null,
                            statusNote = if (items.isEmpty()) "文件夹为空" else null,
                        )
                    )
                }
            } catch (e: Exception) {
                if (cached != null) {
                    _state.update { st -> st.copy(driveBrowser = st.driveBrowser?.copy(loading = false)) }
                } else {
                    _state.update { st -> st.copy(driveBrowser = st.driveBrowser?.copy(loading = false, error = e.message)) }
                }
            }
        }
    }

    fun enterDriveFolder(node: DriveNode) {
        val db = _state.value.driveBrowser ?: return
        if (!node.isDir || db.loading || db.batchRunning) return
        val key = folderKeyOf(db.link.kind, node)
        loadDriveFolder(db, db.folderStack + (node.name to key), node.name)
    }

    fun goUpDriveFolder() {
        val db = _state.value.driveBrowser ?: return
        if (db.folderStack.size <= 1) {
            loadDriveFolder(db, listOf("根目录" to ""), db.link.title)
            return
        }
        val newStack = db.folderStack.dropLast(1)
        loadDriveFolder(db, newStack, newStack.last().first)
    }

    fun closeDriveBrowser() = _state.update { it.copy(driveBrowser = null) }

    private fun handleDriveError(link: InboxLink, pwd: String, e: Throwable) {
        when (e) {
            is PasswordRequiredException -> {
                _state.update {
                    it.copy(driveBrowser = it.driveBrowser?.copy(loading = false, needPassword = true, error = e.message, items = emptyList()))
                }
            }
            is LoginRequiredException -> {
                _state.update {
                    it.copy(
                        driveBrowser = it.driveBrowser?.copy(
                            loading = false, error = e.message,
                            statusNote = "点「登录」用手机号收验证码登录后重试",
                            loggedIn = DriveManager.isLoggedIn(app, link.kind),
                        )
                    )
                }
            }
            is WebViewTakeoverException -> {
                if (link.kind == LinkKind.BAIDU) {
                    // 百度移动分享页只有“打开 App”引导，自动跳网页只会白屏；改为在弹窗里给出可操作提示
                    _state.update {
                        it.copy(
                            driveBrowser = it.driveBrowser?.copy(
                                loading = false, error = e.message ?: "百度网盘需要登录或验证",
                                statusNote = "可点「登录」完成百度账号登录，或点「网页下载」手动下载",
                            ),
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            driveBrowser = it.driveBrowser?.copy(loading = false, items = emptyList(), error = e.message),
                        )
                    }
                    openWebViewDownload(e.webUrl, link.title, link.kind, e.message ?: "需要在内置网页完成下载")
                }
            }
            else -> {
                _state.update {
                    it.copy(driveBrowser = it.driveBrowser?.copy(loading = false, error = e.message ?: "读取失败", items = emptyList()))
                }
            }
        }
    }

    fun downloadDriveNode(node: DriveNode) {
        val db = _state.value.driveBrowser ?: return
        if (node.isDir || db.downloadingId != null) return
        val client = DriveManager.clientFor(app, db.link.kind) ?: return
        val session = currentShare(db.link, db.password)
        _state.update { it.copy(driveBrowser = it.driveBrowser?.copy(downloadingId = node.id, downloadProgress = 0f, statusNote = "准备下载")) }
        viewModelScope.launch {
            try {
                val destDir = File(repo.inboxDir, "netdisk")
                val file = withContext(Dispatchers.IO) {
                    client.download(app, session, node, destDir) { done, total ->
                        val pct = if (total > 0) done.toFloat() / total else 0f
                        _state.update { st -> st.copy(driveBrowser = st.driveBrowser?.copy(downloadProgress = pct, statusNote = "${formatSizeText(done)}${if (total > 0) " / " + formatSizeText(total) else ""}")) }
                    }
                }
                _state.update { st -> st.copy(driveBrowser = st.driveBrowser?.copy(statusNote = "解析中…")) }
                val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                importFiles(listOf(file.name to bytes))
                _state.update {
                    val cur = it.driveBrowser
                    val updated = cur?.copy(
                        downloadingId = null, downloadProgress = 1f, statusNote = "已导入：${file.name}",
                        error = null, loggedIn = DriveManager.isLoggedIn(app, db.link.kind),
                    )
                    it.copy(driveBrowser = updated)
                }
            } catch (e: Exception) {
                _state.update { it.copy(driveBrowser = it.driveBrowser?.copy(downloadingId = null)) }
                when (e) {
                    is LoginRequiredException, is WebViewTakeoverException -> {
                        handleDriveError(db.link, db.password, e)
                    }
                    else -> {
                        _state.update {
                            it.copy(
                                driveBrowser = it.driveBrowser?.copy(
                                    statusNote = null,
                                    error = e.message ?: "下载失败",
                                    loggedIn = DriveManager.isLoggedIn(app, db.link.kind),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun formatSizeText(b: Long): String = when {
        b >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1fMB", b / 1024.0 / 1024.0)
        b >= 1024 -> String.format(java.util.Locale.US, "%.0fKB", b / 1024.0)
        else -> "${b}B"
    }

    // ---------------------------------------------------------------- 批量下载

    private var batchCancelled = false

    fun toggleDriveBatchMode() {
        val db = _state.value.driveBrowser ?: return
        if (db.batchRunning) return
        _state.update {
            it.copy(driveBrowser = db.copy(batchMode = !db.batchMode, selectedIds = emptySet(), error = null))
        }
    }

    fun toggleDriveDedupe() {
        val db = _state.value.driveBrowser ?: return
        if (db.batchRunning) return
        val next = !db.dedupe
        var selected = db.selectedIds
        if (next) {
            val files = db.items.filter { !it.isDir && it.id in selected }
            selected = selected - DriveDedupe.duplicateIds(files)
        }
        _state.update { it.copy(driveBrowser = db.copy(dedupe = next, selectedIds = selected)) }
    }

    fun toggleDriveSelection(id: String) {
        val db = _state.value.driveBrowser ?: return
        if (db.batchRunning) return
        val next = if (id in db.selectedIds) db.selectedIds - id else db.selectedIds + id
        _state.update { it.copy(driveBrowser = db.copy(selectedIds = next)) }
    }

    fun selectAllDriveFiles() {
        val db = _state.value.driveBrowser ?: return
        if (db.batchRunning) return
        val dirs = db.items.filter { it.isDir }.map { it.id }.toSet()
        val files = db.items.filter { !it.isDir }
        val picked = if (db.dedupe) DriveDedupe.pickUnique(files).map { it.id }.toSet() else files.map { it.id }.toSet()
        val all = dirs + picked
        val next = if (db.selectedIds.containsAll(all) && all.isNotEmpty()) emptySet() else all
        _state.update { it.copy(driveBrowser = db.copy(selectedIds = next)) }
    }

    fun cancelBatchDownload() {
        batchCancelled = true
        _state.update { st -> st.copy(driveBrowser = st.driveBrowser?.copy(statusNote = "正在停止…")) }
    }

    fun startBatchDownload() {
        val db = _state.value.driveBrowser ?: return
        if (db.batchRunning) return
        val selected = db.items.filter { it.id in db.selectedIds }
        if (selected.isEmpty()) {
            toast("请先勾选要下载的文件或文件夹")
            return
        }
        val client = DriveManager.clientFor(app, db.link.kind) ?: return
        val session = currentShare(db.link, db.password)
        val kind = db.link.kind
        batchCancelled = false
        _state.update {
            it.copy(
                driveBrowser = db.copy(
                    batchRunning = true, batchTotal = 0, batchDone = 0, batchCurrent = null,
                    downloadProgress = 0f, error = null, statusNote = "正在展开文件夹…",
                )
            )
        }
        viewModelScope.launch {
            val okNames = ArrayList<String>()
            val failed: MutableList<String> = Collections.synchronizedList(ArrayList())
            var loginNeeded: String? = null
            val destDir = File(repo.inboxDir, "netdisk")
            try {
                // 1) 并行递归展开选中的文件夹（最多 5 个并发 + 目录缓存，避免逐个慢悠悠拉取）
                val files: MutableList<DriveNode> = Collections.synchronizedList(ArrayList())
                selected.filter { !it.isDir }.forEach { files.add(it) }
                val dirs = selected.filter { it.isDir }
                if (dirs.isNotEmpty()) {
                    _state.update { st ->
                        st.copy(driveBrowser = st.driveBrowser?.copy(statusNote = "正在展开文件夹（0 个目录）：${dirs.first().name}"))
                    }
                    expandDriveFolderTree(
                        client = client, session = session, kind = kind, rootDirs = dirs,
                        files = files, failures = failed,
                        isCancelled = { batchCancelled },
                        onProgress = { expanded, dirName, found ->
                            _state.update { st ->
                                st.copy(driveBrowser = st.driveBrowser?.copy(statusNote = "正在展开文件夹（已展开 $expanded 个目录，找到 $found 个文件）：$dirName"))
                            }
                        },
                    )
                }
                if (files.isEmpty()) {
                    throw IllegalStateException("没有找到可下载的文件")
                }
                // 2) 同主题去重（同主题不同版本/格式只下一个）
                var deduped = 0
                val targets: List<DriveNode> = if (db.dedupe) {
                    val unique = DriveDedupe.pickUnique(files)
                    deduped = files.size - unique.size
                    unique
                } else files

                _state.update { st ->
                    st.copy(
                        driveBrowser = st.driveBrowser?.copy(
                            batchTotal = targets.size, batchDone = 0,
                            statusNote = "共 ${targets.size} 个文件" + if (deduped > 0) "（已合并 $deduped 个重复版本）" else "",
                        )
                    )
                }

                var doneCount = 0
                suspend fun handleDone(node: DriveNode, file: File?, err: String?) {
                    doneCount++
                    if (file != null) {
                        val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                        withContext(Dispatchers.IO) {
                            runCatching { repo.importBytes(file.name, bytes) }
                                .onSuccess { okNames.add(file.name) }
                                .onFailure { failed.add("${node.name}：${it.message ?: "解析失败"}") }
                        }
                    } else {
                        failed.add("${node.name}：${err ?: "下载失败"}")
                        if (err != null && (err.contains("登录") || err.contains("BDUSS"))) loginNeeded = err
                    }
                    _state.update { st -> st.copy(driveBrowser = st.driveBrowser?.copy(batchDone = doneCount, downloadProgress = 0f)) }
                }

                val startedCount = AtomicInteger(0)
                val onStart: (DriveNode) -> Unit = { node ->
                    val idx = startedCount.incrementAndGet()
                    _state.update { st ->
                        st.copy(driveBrowser = st.driveBrowser?.copy(batchCurrent = node.name, statusNote = "正在下载 $idx/${targets.size}：${node.name}"))
                    }
                }
                val onProgress: (DriveNode, Long, Long) -> Unit = { node, done, total ->
                    val pct = if (total > 0) done.toFloat() / total else 0f
                    val idx = startedCount.get().coerceAtLeast(1)
                    _state.update { st ->
                        st.copy(driveBrowser = st.driveBrowser?.copy(
                            downloadProgress = pct,
                            statusNote = "正在下载 $idx/${targets.size}：${node.name}（${formatSizeText(done)}${if (total > 0) " / " + formatSizeText(total) else ""}）",
                        ))
                    }
                }

                if (client is BaiduClient && DriveManager.isLoggedIn(app, kind)) {
                    // 百度已登录：批量转存 + 一次取 dlink，速度更快
                    val results = java.util.Collections.synchronizedList(ArrayList<Triple<DriveNode, File?, String?>>())
                    client.downloadBatch(
                        context = app, session = session, nodes = targets, destDir = destDir,
                        isCancelled = { batchCancelled },
                        onNodeStart = onStart,
                        onProgress = onProgress,
                        onNodeDone = { node, file, err -> results.add(Triple(node, file, err)) },
                    )
                    for ((node, file, err) in results) handleDone(node, file, err)
                } else {
                    for (node in targets) {
                        if (batchCancelled) break
                        onStart(node)
                        try {
                            val file = withContext(Dispatchers.IO) {
                                client.download(app, session, node, destDir) { done, total -> onProgress(node, done, total) }
                            }
                            handleDone(node, file, null)
                        } catch (e: Exception) {
                            if (e is LoginRequiredException) {
                                loginNeeded = e.message ?: "请先登录网盘账号"
                                break
                            }
                            handleDone(node, null, e.message ?: "下载失败")
                        }
                    }
                }
            } catch (e: Exception) {
                if (loginNeeded == null) failed.add(e.message ?: "批量下载失败")
            }
            val list = withContext(Dispatchers.IO) { repo.themes() }
            val summary = buildString {
                if (loginNeeded != null) append(loginNeeded)
                else {
                    if (batchCancelled) append("已停止；")
                    append("批量下载完成：成功 ${okNames.size} 个")
                    if (failed.isNotEmpty()) append("，失败 ${failed.size} 个（${failed.first().take(70)}）")
                }
            }
            _state.update { st ->
                st.copy(
                    themes = list,
                    driveBrowser = st.driveBrowser?.copy(
                        batchRunning = false, batchCurrent = null, downloadProgress = 0f,
                        selectedIds = emptySet(), batchMode = false,
                        statusNote = summary,
                        error = loginNeeded ?: if (failed.isNotEmpty() && okNames.isEmpty()) failed.first() else null,
                        loggedIn = DriveManager.isLoggedIn(app, db.link.kind),
                    ),
                )
            }
        }
    }

    /** 当前网盘是否已登录（用于界面显示「已登录 / 登录」）。 */
    fun isLoggedIn(kind: LinkKind): Boolean = DriveManager.isLoggedIn(app, kind)

    fun openNetdiskLogin(kind: LinkKind, returnLink: InboxLink? = null) {
        val url = DriveManager.loginUrlFor(kind)
        val hint = if (kind == LinkKind.BAIDU) "在登录框里切到「短信登录」或「账号登录」，登录成功会自动完成" else "登录后点右上角「完成登录」"
        _state.update {
            it.copy(webViewOverlay = WebViewOverlayState(url, if (kind == LinkKind.BAIDU) "百度账号登录" else "登录", kind, forLogin = true, message = hint))
        }
    }

    fun openWebViewDownload(url: String, title: String, kind: LinkKind, message: String = "") {
        _state.update {
            it.copy(webViewOverlay = WebViewOverlayState(url, title, kind, forLogin = false, message = message.ifBlank { "在网页里点文件即可下载，可连续点多个；进度和结果会显示在下方，不用关闭本页" }))
        }
    }

    fun closeWebViewOverlay() {
        _state.update { it.copy(webViewOverlay = null) }
    }

    /** WebView 页面加载完成时回调：同步 Cookie 到 CookieVault；迅雷额外从 localStorage 提取 access_token。 */
    fun onOverlayPageFinished(url: String) {
        val ov = _state.value.webViewOverlay ?: return
        CookieVault.save(app, DriveManager.vaultKey(ov.kind), run {
            val cs = CookieVault.load(app, DriveManager.vaultKey(ov.kind))
            CookieVault.syncFromWebViewAll(ov.kind, cs)
            CookieVault.syncFromWebView(url, cs)
            cs
        })
    }

    fun onXunleiTokenFromJs(token: String?) {
        if (!token.isNullOrBlank() && token.length > 10) {
            val ctx = driveSessions.values.firstOrNull { it.link.kind == LinkKind.XUNLEI }
            if (ctx != null) ctx.ctx["accessToken"] = token
            app.getSharedPreferences("netdisk_extra", Context.MODE_PRIVATE).edit().putString("xunlei_access_token", token).apply()
        }
    }

    fun onAlipanTokenFromJs(token: String?) {
        if (!token.isNullOrBlank() && token.length > 30) {
            app.getSharedPreferences("netdisk_extra", Context.MODE_PRIVATE).edit().putString("alipan_access_token", token).apply()
        }
    }

    /** 刷新当前网盘目录（保留所在文件夹）。 */
    private fun reloadCurrentDriveFolder() {
        val db = _state.value.driveBrowser ?: return
        val client = DriveManager.clientFor(app, db.link.kind) ?: return
        val session = currentShare(db.link, db.password)
        val key = db.folderStack.lastOrNull()?.second?.ifBlank { null }
        _state.update {
            it.copy(
                driveBrowser = db.copy(
                    loading = true, error = null, statusNote = null,
                    loggedIn = DriveManager.isLoggedIn(app, db.link.kind),
                )
            )
        }
        viewModelScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { client.list(session, key) }
                _state.update { st ->
                    st.copy(driveBrowser = st.driveBrowser?.copy(items = items, loading = false, error = null, loggedIn = DriveManager.isLoggedIn(app, db.link.kind)))
                }
            } catch (e: Exception) {
                handleDriveError(db.link, db.password, e)
            }
        }
    }

    /** 完成登录：同步 Cookie 并回到网盘浏览重试。 */
    fun finishWebViewLogin() {
        val ov = _state.value.webViewOverlay ?: return
        val cs = CookieVault.load(app, DriveManager.vaultKey(ov.kind))
        CookieVault.syncFromWebViewAll(ov.kind, cs)
        CookieVault.syncFromWebView(ov.url, cs)
        CookieVault.save(app, DriveManager.vaultKey(ov.kind), cs)
        val logged = DriveManager.loggedIn(ov.kind, cs)
        folderCache.clear()
        _state.update { it.copy(webViewOverlay = null, message = if (logged) "已登录" else "已保存登录") }
        val cur = _state.value.driveBrowser
        if (cur != null && cur.link.kind == ov.kind) {
            reloadCurrentDriveFolder()
        }
    }

    /** 网页里检测到登录成功（拿到 BDUSS 等 Cookie）时自动调用：保存登录态并刷新。 */
    fun onLoginDetected(kind: LinkKind) {
        val cs = CookieVault.load(app, DriveManager.vaultKey(kind))
        CookieVault.syncFromWebViewAll(kind, cs)
        CookieVault.save(app, DriveManager.vaultKey(kind), cs)
        folderCache.clear()
        _state.update { it.copy(webViewOverlay = null, message = "已登录") }
        sysToast("已登录")
        val cur = _state.value.driveBrowser
        if (cur != null && cur.link.kind == kind) {
            reloadCurrentDriveFolder()
        }
    }

    private val webDownloadMutex = kotlinx.coroutines.sync.Mutex()

    private fun updateWebDownload(id: String, transform: (WebDownloadTask) -> WebDownloadTask) {
        _state.update { st ->
            st.copy(webDownloads = st.webDownloads.map { if (it.id == id) transform(it) else it })
        }
    }

    fun clearFinishedWebDownloads() {
        _state.update { st -> st.copy(webDownloads = st.webDownloads.filter { it.active }) }
    }

    /**
     * 内置网页 DownloadListener 捕获到下载地址。
     * 不再关闭网页：下载在后台排队执行，进度/结果直接显示在网页弹窗里的任务面板中，
     * 用户可以留在百度页面里连续点下一个文件。关掉弹窗后下载也会继续，完成时用全局提示告知。
     */
    fun onWebViewDownloadCaptured(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        val ov = _state.value.webViewOverlay ?: return
        val kind = ov.kind
        // 同一链接还在排队/下载中时不重复入队（部分网页会连续回调两次）
        if (_state.value.webDownloads.any { it.url == url && it.active }) return
        val taskName = fileNameSafe(contentDisposition, url)
        val id = "wd_" + System.currentTimeMillis() + "_" + (0..999).random()
        val task = WebDownloadTask(id = id, name = taskName, url = url, status = "queued", progressText = "排队中…")
        _state.update { st ->
            val active = st.webDownloads.filter { it.active }
            val finished = st.webDownloads.filterNot { it.active }.takeLast(6)
            st.copy(webDownloads = (active + finished + task).takeLast(12))
        }
        viewModelScope.launch(Dispatchers.IO) {
            webDownloadMutex.withLock {
                updateWebDownload(id) { it.copy(status = "downloading", progressText = "准备下载…") }
                try {
                    val file = DriveManager.downloadFromWebView(app, kind, url, userAgent, contentDisposition, mimeType, File(repo.inboxDir, "netdisk")) { done, total ->
                        val text = formatSizeText(done) + if (total > 0) " / " + formatSizeText(total) else ""
                        updateWebDownload(id) { it.copy(progressText = text) }
                    }
                    updateWebDownload(id) { it.copy(status = "importing", name = file.name, progressText = "解析导入中…") }
                    val bytes = file.readBytes()
                    val added = runCatching { repo.importBytes(file.name, bytes) }
                    val list = repo.themes()
                    added.onSuccess { themesAdded ->
                        val names = themesAdded.joinToString("、") { "${it.name}（${it.source.short}）" }
                        updateWebDownload(id) { it.copy(status = "done", progressText = "", detail = "已导入：$names") }
                        _state.update { it.copy(themes = list, message = "网页下载完成，已导入：$names") }
                    }.onFailure { err ->
                        val msg = err.message ?: "解析失败"
                        updateWebDownload(id) { it.copy(status = "failed", progressText = "", detail = msg) }
                        _state.update { it.copy(themes = list, message = "网页下载完成但导入失败：$msg") }
                    }
                } catch (e: Exception) {
                    val msg = e.message ?: e.javaClass.simpleName.ifBlank { "未知错误" }
                    updateWebDownload(id) { it.copy(status = "failed", progressText = "", detail = msg) }
                    _state.update { it.copy(message = "网页下载失败：$msg。可重试或点「浏览器」") }
                }
            }
        }
    }

    private fun fileNameSafe(cd: String?, url: String): String {
        return cd?.let { Regex("""filename="?([^";]+)"?""").find(it)?.groupValues?.get(1) }
            ?: runCatching { java.io.File(java.net.URI(url).path).name }.getOrDefault("文件")
    }

    fun openBrowserUrl(url: String) {
        runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---------------------------------------------------------------- 高精度引擎

    fun convertHighFidelity(theme: UnifiedTheme, target: AppKind, options: JsThemeEngine.Options = JsThemeEngine.Options()) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在转换为 ${target.short}…") }
            try {
                val outcome = withContext(Dispatchers.IO) { repo.convertHighFidelity(theme, target, options) }
                var savedName: String? = null
                var savedId: String? = null
                if (target == AppKind.MD3) {
                    // MD3 同时产出「应用主题包」与「阅读排版包」，合并成一条记录
                    val zips = outcome.files.filter { it.name.lowercase().endsWith(".zip") }
                    val themeFile = zips.firstOrNull { it.name.contains("应用主题") || it.label.contains("应用主题") } ?: zips.firstOrNull()
                    val layoutFile = zips.firstOrNull { it.name.contains("排版") || it.label.contains("排版") }
                    if (themeFile != null) {
                        val saved = withContext(Dispatchers.IO) {
                            runCatching { repo.saveMd3Bundle(File(themeFile.path), layoutFile?.let { File(it.path) }, theme) }.getOrNull()
                        }
                        savedName = saved?.name
                        savedId = saved?.id
                    }
                } else {
                    val firstPkg = outcome.files.firstOrNull { f ->
                        val n = f.name.lowercase()
                        n.endsWith(".zip") || n.endsWith(".red") || n.endsWith(".rgshare") || n.endsWith(".rgshare2")
                    }
                    if (firstPkg != null) {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val f = File(firstPkg.path)
                                repo.importBytes(f.name, f.readBytes())
                            }
                        }
                    }
                }
                val list = withContext(Dispatchers.IO) { repo.themes() }
                _state.update {
                    it.copy(
                        busy = null, themes = list, outcome = outcome, outcomeThemeName = theme.name, outcomeTarget = target,
                        message = if (savedName != null) "转换完成，已存入主题库：$savedName" else "转换完成，生成 ${outcome.files.size} 个文件",
                        // 转 MD3 完成后直接进入合并好的条目，点一下就能导入 MD3
                        remapResultThemeId = savedId ?: it.remapResultThemeId,
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = "转换失败：" + (e.message ?: "未知错误")) }
            }
        }
    }

    fun inspectTheme(theme: UnifiedTheme, options: JsThemeEngine.Options = JsThemeEngine.Options()) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在检查…") }
            try {
                val json = withContext(Dispatchers.IO) { repo.inspectHighFidelity(theme, options) }
                _state.update { it.copy(busy = null, inspect = parseInspect(json)) }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = "检查失败：" + (e.message ?: "未知错误")) }
            }
        }
    }

    fun clearInspect() = _state.update { it.copy(inspect = null) }

    private fun parseInspect(json: String): InspectSummary {
        val obj = runCatching { JSONObject(json) }.getOrNull()
            ?: return InspectSummary("未知", "", emptyList(), null, "image/png", emptyList(), emptyList())
        val colors = ArrayList<Pair<String, String>>()
        obj.optJSONObject("colors")?.let { c ->
            for (k in c.keys()) {
                val v = c.optString(k)
                if (v.startsWith("#")) colors.add(k to v)
            }
        }
        val warnings = ArrayList<String>()
        obj.optJSONArray("warnings")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(warnings::add)
        }
        val details = ArrayList<String>()
        obj.optString("resources").takeIf { it.isNotBlank() }?.let { details.add("资源 $it") }
        if (obj.optBoolean("hasTheme", false)) details.add("应用主题")
        if (obj.optBoolean("hasLayout", false)) details.add("阅读排版")
        if (obj.optBoolean("privateFormat", false)) details.add("RED 10 加密包")
        obj.optJSONObject("layouts")?.let { l ->
            val keys = l.keys()
            while (keys.hasNext()) details.add("排版 " + keys.next())
        }
        return InspectSummary(
            format = obj.optString("format", "未知格式"),
            name = obj.optString("name", ""),
            colors = colors,
            previewBase64 = obj.optString("previewBase64").takeIf { it.isNotBlank() },
            previewMime = obj.optString("previewMime", "image/png"),
            details = details,
            warnings = warnings,
        )
    }

    // ---------------------------------------------------------------- 主题编辑

    fun saveEditedTheme(theme: UnifiedTheme) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.update(theme) }
            val list = withContext(Dispatchers.IO) { repo.themes() }
            _state.update { it.copy(themes = list, message = "已保存") }
        }
    }

    // ---------------------------------------------------------------- RED10 图片映射

    fun openRedMapping(theme: UnifiedTheme) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在扫描图片…") }
            try {
                val scan = withContext(Dispatchers.IO) {
                    val orig = repo.store.loadOriginalPackage(theme.id) ?: throw IllegalStateException("缺少原始包")
                    if (!RedPrivateCodec.isPrivateRed(orig)) throw IllegalStateException("不是 RED 10 加密包")
                    RedPrivateCodec.scanPlain(orig)
                }
                val imgs = scan.images.map { RedImageUi(it.index, it.width, it.height, it.format, it.bytes.size) }
                _state.update {
                    it.copy(
                        busy = null,
                        redMapping = RedMappingState(theme.id, theme.name, (theme.sourceFileName ?: "").ifBlank { "RED10.red" }, imgs),
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = e.message ?: "扫描失败") }
            }
        }
    }

    fun assignRedRole(role: String, index: Int) {
        _state.update { st -> st.copy(redMapping = st.redMapping?.let { r -> r.copy(roles = r.roles + (role to index)) }) }
    }

    fun clearRedRole(role: String) {
        _state.update { st -> st.copy(redMapping = st.redMapping?.let { r -> r.copy(roles = r.roles - role) }) }
    }

    fun closeRedMapping() = _state.update { it.copy(redMapping = null) }

    fun applyRedMapping() {
        val r = _state.value.redMapping ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在生成主题…") }
            try {
                val newId = withContext(Dispatchers.IO) {
                    val orig = repo.store.loadOriginalPackage(r.themeId) ?: throw IllegalStateException("缺少原始包")
                    val nav = LinkedHashMap<String, Int?>()
                    for (tab in listOf("home", "bookshelf", "feature", "statistics", "notes", "settings")) {
                        for (state in listOf("normal", "selected")) {
                            r.roles["$tab.$state"]?.let { nav["$tab.$state"] = it }
                        }
                    }
                    val mapping = RedPrivateCodec.PrivateMapping(
                        lightBackgroundIndex = r.roles["lightBg"],
                        darkBackgroundIndex = r.roles["darkBg"],
                        lightCardBackgroundIndex = r.roles["lightCard"],
                        darkCardBackgroundIndex = r.roles["darkCard"],
                        readerBackgroundIndex = r.roles["readerBg"],
                        navbar = nav,
                        coverIndices = r.roles["cover"]?.let { listOf(it) },
                        splashIndex = r.roles["splash"],
                    )
                    val created = repo.importBytes(r.fileName, orig, privateMapping = mapping)
                    val first = created.firstOrNull() ?: throw IllegalStateException("重建失败")
                    repo.delete(r.themeId)
                    first.id
                }
                val list = withContext(Dispatchers.IO) { repo.themes() }
                _state.update {
                    it.copy(busy = null, themes = list, redMapping = null, remapResultThemeId = newId, message = "已生成新主题")
                }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = "应用失败：" + (e.message ?: "未知错误")) }
            }
        }
    }

    fun consumeRemapResult() = _state.update { it.copy(remapResultThemeId = null) }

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

    fun clearOutcome() = _state.update { it.copy(outcome = null, outcomeTarget = null) }

    // ---------------------------------------------------------------- 一键发送到 MD3

    fun deleteThemes(ids: Collection<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ids.forEach { repo.delete(it) } }
            val list = withContext(Dispatchers.IO) { repo.themes() }
            _state.update { it.copy(themes = list, message = "已删除 ${ids.size} 套主题") }
        }
    }

    fun setFavoriteThemes(ids: Collection<String>, favorite: Boolean) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val map = repo.themes().associateBy { it.id }
                ids.forEach { id -> map[id]?.let { repo.update(it.copy(favorite = favorite)) } }
            }
            val list = withContext(Dispatchers.IO) { repo.themes() }
            _state.update { it.copy(themes = list, message = if (favorite) "已收藏 ${ids.size} 套" else "已取消收藏 ${ids.size} 套") }
        }
    }

    /**
     * 一键发送到 MD3：主题包自动存到「下载/阅美」，阅读排版通过 legado://import/readConfig 直接导入 MD3，
     * 随后自动打开 MD3（主题包在 MD3 主题管理里选刚保存的 zip 即可）。
     */
    fun sendToMd3(theme: UnifiedTheme) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在准备 MD3 导入…") }
            try {
                val prepared = withContext(Dispatchers.IO) {
                    var themeBytes: ByteArray? = null
                    var layoutBytes: ByteArray? = null
                    if (theme.hasMd3Packages()) {
                        themeBytes = repo.store.readAsset(theme.id, theme.md3ThemePkg)
                        layoutBytes = repo.store.readAsset(theme.id, theme.md3LayoutPkg) ?: repo.buildMd3ReadStyleZip(theme)
                    } else {
                        val outcome = repo.convertHighFidelity(
                            theme, AppKind.MD3,
                            JsThemeEngine.Options(includeHighlights = true, exportFonts = true),
                        )
                        val zips = outcome.files.filter { it.name.lowercase().endsWith(".zip") }
                        val themeFile = zips.firstOrNull { it.name.contains("应用主题") || it.label.contains("应用主题") } ?: zips.firstOrNull()
                        val layoutFile = zips.firstOrNull { it.name.contains("排版") || it.label.contains("排版") }
                        val saved = if (themeFile != null) {
                            runCatching { repo.saveMd3Bundle(File(themeFile.path), layoutFile?.let { File(it.path) }, theme) }.getOrNull()
                        } else null
                        if (saved != null) {
                            themeBytes = repo.store.readAsset(saved.id, saved.md3ThemePkg)
                            layoutBytes = repo.store.readAsset(saved.id, saved.md3LayoutPkg)
                                ?: layoutFile?.let { runCatching { File(it.path).readBytes() }.getOrNull() }
                        } else {
                            themeBytes = themeFile?.let { runCatching { File(it.path).readBytes() }.getOrNull() }
                            layoutBytes = layoutFile?.let { runCatching { File(it.path).readBytes() }.getOrNull() }
                        }
                    }
                    val where = themeBytes?.let { bytes ->
                        Md3Handoff.saveToDownloads(app, ThemeEncoder.safeName(theme.name) + "_MD3应用主题.zip", bytes)
                    }
                    val launched = if (layoutBytes != null) {
                        Md3Handoff.importReadStyleZip(app, layoutBytes)
                    } else {
                        Md3Handoff.Result.Failed("缺少阅读排版包")
                    }
                    where to launched
                }
                val list = withContext(Dispatchers.IO) { repo.themes() }
                _state.update { it.copy(busy = null, themes = list) }
                val (where, launched) = prepared
                val msg = buildString {
                    if (where != null) append("主题包已存到 ").append(where)
                    if (launched is Md3Handoff.Result.Ok) {
                        if (isNotEmpty()) append("；")
                        append("阅读排版已发送到 MD3")
                    } else if (launched is Md3Handoff.Result.Failed) {
                        if (isNotEmpty()) append("；")
                        append(launched.message)
                    }
                }
                if (msg.isNotBlank()) sysToast(msg)
                if (launched is Md3Handoff.Result.Failed) toast(launched.message)
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = "导入 MD3 失败：" + (e.message ?: "未知错误")) }
            }
        }
    }

    /** 打开 MD3（没装会提示）。 */
    fun openMd3() {
        if (!Md3Handoff.openMd3(app)) toast("没有找到 MD3 版阅读（包名 io.legato.kazusa），请确认已安装")
    }

    // ---------------------------------------------------------------- MD3 主题包 / 排版包

    /** 把 MD3 应用主题包保存到「下载/阅美」（MD3 的主题管理用文件选择器导入）。 */
    fun exportMd3ThemePackage(theme: UnifiedTheme) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在保存主题包…") }
            try {
                val where = withContext(Dispatchers.IO) {
                    val bytes = repo.store.readAsset(theme.id, theme.md3ThemePkg) ?: throw IllegalStateException("缺少主题包")
                    val name = ThemeEncoder.safeName(theme.name) + "_MD3应用主题.zip"
                    Md3Handoff.saveToDownloads(app, name, bytes) ?: throw IllegalStateException("无法写入下载目录")
                }
                _state.update { it.copy(busy = null, message = "已保存到 $where，在 MD3 主题管理里选它导入") }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = "保存失败：" + (e.message ?: "未知错误")) }
            }
        }
    }

    /** 一键把 MD3 阅读排版包送进 MD3 阅读主题列表。 */
    fun importMd3LayoutToMd3(theme: UnifiedTheme) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在导入阅读排版…") }
            val r = try {
                val zip = withContext(Dispatchers.IO) {
                    repo.store.readAsset(theme.id, theme.md3LayoutPkg) ?: repo.buildMd3ReadStyleZip(theme)
                }
                _state.update { it.copy(busy = null) }
                if (zip == null) Md3Handoff.Result.Failed("缺少阅读排版包")
                else Md3Handoff.importReadStyleZip(app, zip)
            } catch (e: Exception) {
                _state.update { it.copy(busy = null) }
                Md3Handoff.Result.Failed("导入失败：" + (e.message ?: "未知错误"))
            }
            when (r) {
                is Md3Handoff.Result.Ok -> toast("已发送到 MD3，在阅读页「主题」里选用")
                is Md3Handoff.Result.Failed -> toast(r.message)
            }
        }
    }

    /** 手动把另一个 MD3 条目合并进来（自动匹配没命中时用）。 */
    fun openMd3Merge(theme: UnifiedTheme) {
        val needTheme = theme.md3ThemePkg == null
        val needLayout = theme.md3LayoutPkg == null
        val candidates = _state.value.themes.filter { t ->
            t.id != theme.id && t.source == AppKind.MD3 && (
                (needTheme && t.md3ThemePkg != null) || (needLayout && t.md3LayoutPkg != null)
                )
        }.map { t ->
            val parts = buildList {
                if (t.md3ThemePkg != null) add("主题")
                if (t.md3LayoutPkg != null) add("排版")
            }.joinToString("+")
            t.id to "$parts · ${t.name}"
        }
        if (candidates.isEmpty()) {
            toast("没有可合并的其他 MD3 包")
            return
        }
        _state.update { it.copy(md3Merge = Md3MergeState(theme.id, theme.name, candidates)) }
    }

    fun closeMd3Merge() = _state.update { it.copy(md3Merge = null) }

    fun mergeMd3(sourceId: String) {
        val st = _state.value.md3Merge ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = "正在合并…", md3Merge = null) }
            try {
                val merged = withContext(Dispatchers.IO) { repo.mergeMd3(st.themeId, sourceId) }
                val list = withContext(Dispatchers.IO) { repo.themes() }
                _state.update {
                    it.copy(
                        busy = null, themes = list,
                        message = if (merged != null) "已合并" else "这两个条目无法合并",
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = "合并失败：" + (e.message ?: "未知错误")) }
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

    /** 下载 update.json 里给出的 APK（多个镜像依次尝试），校验通过后自动调起安装。 */
    fun downloadUpdate() {
        val info = _state.value.updateInfo ?: return
        if (_state.value.updateDownloading) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    updateDownloading = true, updateError = null, updateProgress = 0f,
                    updateBytes = 0L, updateApkPath = null, updateApkSize = 0L,
                )
            }
            var lastError: Exception? = null
            for (url in info.apkUrls) {
                try {
                    val dest = withContext(Dispatchers.IO) {
                        updatesDir.mkdirs()
                        val part = File(updatesDir, "update.part")
                        if (part.exists()) part.delete()
                        val bytes = Downloader.downloadTo(url, part) { done, total ->
                            _state.update { st ->
                                st.copy(
                                    updateBytes = done,
                                    updateProgress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f,
                                )
                            }
                        }
                        val problem = verifyUpdateApk(part, bytes)
                        if (problem != null) {
                            part.delete()
                            throw IllegalStateException(problem)
                        }
                        val finalFile = File(updatesDir, "yuemei-${info.versionName.ifBlank { "latest" }}.apk")
                        if (finalFile.exists()) finalFile.delete()
                        if (!part.renameTo(finalFile)) {
                            part.copyTo(finalFile, overwrite = true)
                            part.delete()
                        }
                        // 清掉旧版本残留的安装包，避免占空间或误装旧包
                        updatesDir.listFiles()?.forEach { f -> if (f != finalFile && f.name.endsWith(".apk")) f.delete() }
                        finalFile
                    }
                    val size = dest.length()
                    _state.update {
                        it.copy(
                            updateDownloading = false, updateApkPath = dest.absolutePath, updateApkSize = size,
                            updateError = null, updateProgress = 1f, updateBytes = size,
                            message = "下载完成，正在安装…",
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
                    updateError = "下载失败：" + (lastError?.message ?: "网络错误") + "，可点「浏览器打开」手动下载",
                )
            }
        }
    }

    /** 校验下载到的安装包：完整、是 APK、包名一致且版本更高。返回问题描述，通过时返回 null。 */
    private fun verifyUpdateApk(file: File, bytes: Long): String? {
        if (!file.isFile || file.length() <= 0L) return "安装包保存失败"
        if (file.length() != bytes) return "安装包写入不完整"
        if (!Downloader.isZip(file)) return "下载到的不是安装包（镜像可能返回了错误页）"
        val info = runCatching { app.packageManager.getPackageArchiveInfo(file.absolutePath, 0) }.getOrNull()
            ?: return "安装包已损坏，请重试或点「浏览器打开」手动下载"
        if (info.packageName != app.packageName) return "安装包不是阅美"
        val code = PackageInfoCompat.getLongVersionCode(info).toInt()
        if (code <= currentVersionCode) return "安装包版本不比当前新"
        return null
    }

    /**
     * 下载完成后自动安装：已允许「安装未知应用」就直接调起安装；
     * 没允许就跳到授权页，回来时 [onActivityResume] 会自动继续安装。
     */
    private fun autoInstall() {
        val path = _state.value.updateApkPath ?: return
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) {
            _state.update { it.copy(updateApkPath = null, updateApkSize = 0L, updateError = "安装包不完整，请重新下载") }
            return
        }
        if (!app.packageManager.canRequestPackageInstalls()) {
            pendingInstall = true
            _state.update { it.copy(updateError = "请打开「允许安装未知应用」，返回后自动安装") }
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
        if (file.isFile && file.length() > 0L && app.packageManager.canRequestPackageInstalls()) {
            pendingInstall = false
            _state.update { it.copy(updateError = null) }
            launchInstaller(file)
        }
    }

    /** 调起系统安装器。 */
    fun installUpdate(context: Context) {
        val path = _state.value.updateApkPath
        if (path.isNullOrBlank() || !File(path).isFile || File(path).length() <= 0L) {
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
     * 安装安装包：优先用 FileProvider + ACTION_VIEW 直接从当前 Activity 打开系统安装器
     * （最通用的方式，不受后台启动限制）；失败再退回 PackageInstaller 会话。
     */
    private fun launchInstaller(file: File) {
        _state.update { it.copy(updateError = null, message = "正在打开安装界面…") }
        val ctx = hostActivity?.get()?.takeIf { !it.isFinishing } ?: app
        val err = startInstallerIntent(ctx, file)
        if (err == null) {
            _state.update { it.copy(updateError = null, message = "已打开系统安装界面，请点「安装」") }
            return
        }
        viewModelScope.launch {
            val sessionErr = withContext(Dispatchers.IO) { runCatching { installWithSession(file) }.exceptionOrNull() }
            if (sessionErr != null) {
                reportInstallError("无法打开系统安装器：$err")
            } else {
                _state.update { it.copy(message = "已提交系统安装，请确认安装") }
            }
        }
    }

    /** 用 FileProvider 地址调起系统安装器。返回 null 表示已成功打开，否则返回失败原因。 */
    private fun startInstallerIntent(ctx: Context, file: File): String? {
        val uri = try {
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        } catch (e: Exception) {
            return "找不到安装包的访问路径：${e.message ?: "FileProvider 未配置"}"
        }
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            clipData = ClipData.newRawUri("apk", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
        val first = runCatching { ctx.startActivity(view) }
        if (first.isSuccess) return null
        val legacy = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            clipData = ClipData.newRawUri("apk", uri)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, app.packageName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val second = runCatching { ctx.startActivity(legacy) }
        if (second.isSuccess) return null
        return second.exceptionOrNull()?.message ?: first.exceptionOrNull()?.message ?: "没有可用的系统安装器"
    }

    /** 用 PackageInstaller 会话安装：写入会话后交给系统安装界面。 */
    private fun installWithSession(file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(file.length())
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("base.apk", 0, file.length()).use { out ->
                file.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                runCatching { session.fsync(out) }
            }
            val result = Intent(app, InstallResultReceiver::class.java).apply {
                setPackage(app.packageName)
                putExtra("sessionId", sessionId)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val pi = PendingIntent.getBroadcast(app, sessionId, result, flags)
            session.commit(pi.intentSender)
        } catch (e: Exception) {
            runCatching { session.abandon() }
            throw e
        } finally {
            runCatching { session.close() }
        }
    }

    private fun handleInstallStatus(status: Int, message: String?) {
        lastInstallEventAt = android.os.SystemClock.elapsedRealtime()
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && message == InstallResultReceiver.NO_UI_MARK) {
            // 系统没把确认界面拉起来，改走传统方式
            _state.value.updateApkPath?.let { p -> File(p).takeIf { it.isFile }?.let { launchInstallerLegacy(it) } }
            return
        }
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                _state.update { it.copy(updateError = null, message = "请在系统弹窗中确认安装") }
            PackageInstaller.STATUS_SUCCESS ->
                _state.update { it.copy(updateError = null, message = "安装完成") }
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                _state.update { it.copy(updateError = "已取消安装，可点「安装更新」重试") }
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                _state.update { it.copy(updateError = "系统拦截了安装，请允许「阅美」安装未知应用后重试") }
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                _state.update { it.copy(updateError = "签名不一致，请先卸载旧版再安装") }
            PackageInstaller.STATUS_FAILURE_INVALID ->
                _state.update { it.copy(updateError = "安装包无效或已损坏，请重新下载", updateApkPath = null, updateApkSize = 0L) }
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                _state.update { it.copy(updateError = "存储空间不足") }
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                _state.update { it.copy(updateError = "安装包与当前系统不兼容") }
            PackageInstaller.STATUS_FAILURE_TIMEOUT ->
                _state.update { it.copy(updateError = "安装超时，请重试") }
            else ->
                _state.update { it.copy(updateError = "安装失败" + if (message.isNullOrBlank()) "" else "：$message") }
        }
    }

    /** 兜底：把已下载的安装包另存到「下载」目录，方便用文件管理器手动安装。 */
    fun saveUpdateApkToDownloads() {
        val path = _state.value.updateApkPath ?: return
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) {
            toast("安装包不存在，请重新下载")
            return
        }
        viewModelScope.launch {
            try {
                val where = withContext(Dispatchers.IO) {
                    val name = file.name
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val resolver = app.contentResolver
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, name)
                            put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/阅美")
                            put(MediaStore.Downloads.IS_PENDING, 1)
                        }
                        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: throw IllegalStateException("无法写入下载目录")
                        try {
                            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                                ?: throw IllegalStateException("无法写入下载目录")
                            values.clear()
                            values.put(MediaStore.Downloads.IS_PENDING, 0)
                            resolver.update(uri, values, null, null)
                        } catch (e: Exception) {
                            runCatching { resolver.delete(uri, null, null) }
                            throw e
                        }
                        "下载/阅美/$name"
                    } else {
                        val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir, "阅美")
                        dir.mkdirs()
                        val target = File(dir, name)
                        file.copyTo(target, overwrite = true)
                        target.absolutePath
                    }
                }
                _state.update { it.copy(message = "已保存到 $where") }
            } catch (e: Exception) {
                _state.update { it.copy(message = "保存失败：" + (e.message ?: "未知错误")) }
            }
        }
    }

    /**
     * 传统方式：FileProvider 的 content:// 地址 + 读权限，带 clipData 并准备 ACTION_INSTALL_PACKAGE 兜底。
     */
    private fun launchInstallerLegacy(file: File) {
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
        if (first.isSuccess) {
            _state.update { it.copy(updateError = null, message = "已打开系统安装界面") }
            return
        }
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

    override fun onCleared() {
        runCatching {
            Shizuku.removeBinderReceivedListener(shizukuBinderReceivedListener)
            Shizuku.removeBinderDeadListener(shizukuBinderDeadListener)
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        }
        super.onCleared()
    }
}
