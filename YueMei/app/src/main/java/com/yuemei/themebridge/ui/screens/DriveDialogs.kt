package com.yuemei.themebridge.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.DriveBrowserState
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.WebDownloadTask
import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.net.drive.BROWSER_UA
import com.yuemei.themebridge.net.drive.CookieVault
import com.yuemei.themebridge.net.drive.DriveDedupe
import com.yuemei.themebridge.net.drive.DriveManager
import com.yuemei.themebridge.net.drive.DriveNode
import com.yuemei.themebridge.ui.components.Caption
import com.yuemei.themebridge.ui.components.GhostButton
import com.yuemei.themebridge.ui.components.PrimaryButton
import com.yuemei.themebridge.ui.components.TonalButton
import com.yuemei.themebridge.ui.widget.LoginViewportView

@Composable
fun DriveBrowserHost(state: UiState, vm: AppViewModel) {
    state.driveBrowser?.let { db -> DriveBrowserDialog(db, vm) }
    state.webViewOverlay?.let { ov -> WebViewOverlayDialog(ov.url, ov.title, ov.kind, ov.forLogin, ov.message, state.webDownloads, vm) }
    if (state.passwordPrompt != null) {
        val prompt = state.passwordPrompt!!
        var pwd by remember(prompt.fileName) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { vm.dismissPasswordPrompt() },
            title = { Text("输入密码") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${prompt.fileName}：${prompt.message}", fontSize = 13.sp, maxLines = 3)
                    OutlinedTextField(value = pwd, onValueChange = { pwd = it }, label = { Text("密码") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { vm.retryPasswordPrompt(pwd) }, enabled = pwd.isNotBlank()) { Text("确定") } },
            dismissButton = { TextButton(onClick = { vm.dismissPasswordPrompt() }) { Text("取消") } },
        )
    }
}

@Composable
private fun DriveBrowserDialog(db: DriveBrowserState, vm: AppViewModel) {
    val busy = db.downloadingId != null || db.batchRunning
    Dialog(
        onDismissRequest = { if (!busy) vm.closeDriveBrowser() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.9f),
        ) {
            Column(
                Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (db.folderStack.size > 1) {
                        IconButton(onClick = { vm.goUpDriveFolder() }, enabled = !busy) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "上一级")
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(db.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Caption(db.folderStack.joinToString(" / ") { it.first })
                    }
                    if (db.items.isNotEmpty() && !db.batchRunning) {
                        TextButton(onClick = { vm.toggleDriveBatchMode() }) {
                            Text(if (db.batchMode) "完成" else "批量", fontSize = 12.sp)
                        }
                    }
                    IconButton(onClick = { vm.closeDriveBrowser() }, enabled = !busy) {
                        Icon(Icons.Default.Close, contentDescription = "关闭")
                    }
                }

                // 提取码栏
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = db.password,
                        onValueChange = { vm.updateDriveBrowserPassword(it) },
                        label = { Text("提取码", fontSize = 11.sp) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                    GhostButton(text = "验证", onClick = { vm.submitDriveBrowserPassword() }, enabled = !db.loading && !busy, height = 42.dp)
                }

                // 备用操作栏
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TonalButton(
                        text = if (db.loggedIn) "已登录" else "登录",
                        onClick = { vm.openNetdiskLogin(db.link.kind, db.link) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f), height = 38.dp,
                    )
                    GhostButton(
                        text = "网页下载",
                        onClick = { vm.openWebViewDownload(db.link.url, db.title, db.link.kind) },
                        enabled = !busy,
                        modifier = Modifier.weight(1.2f), height = 38.dp,
                    )
                    GhostButton(
                        text = "浏览器",
                        onClick = { vm.openBrowserUrl(db.link.url) },
                        enabled = !busy,
                        height = 38.dp,
                    )
                }
                if (db.loggedIn) {
                    Text("网盘账号已登录，可直接点文件下载", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                }

                db.error?.let {
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, lineHeight = 17.sp)
                }
                db.statusNote?.let {
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 17.sp)
                }

                if (db.batchRunning) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { if (db.batchTotal > 0) (db.batchDone + db.downloadProgress).coerceAtMost(db.batchTotal.toFloat()) / db.batchTotal else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "已处理 ${db.batchDone}/${db.batchTotal}" + (db.batchCurrent?.let { " · $it" } ?: ""),
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { vm.cancelBatchDownload() }) { Text("停止", fontSize = 12.sp) }
                        }
                    }
                }

                if (db.loading) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 24.dp)) {
                        CircularProgressIndicator(modifier = Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("读取目录…", fontSize = 13.sp)
                    }
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                    items(db.items, key = { it.id + it.name }) { node ->
                        DriveNodeRow(
                            node = node,
                            downloading = db.downloadingId == node.id,
                            anyDownloading = busy,
                            progress = db.downloadProgress,
                            batchMode = db.batchMode,
                            selected = node.id in db.selectedIds,
                            onClick = {
                                when {
                                    db.batchMode -> vm.toggleDriveSelection(node.id)
                                    node.isDir -> vm.enterDriveFolder(node)
                                    else -> vm.downloadDriveNode(node)
                                }
                            },
                        )
                    }
                }

                if (db.batchMode && !db.batchRunning) {
                    val files = db.items.filter { !it.isDir }
                    val allSelected = db.items.isNotEmpty() && db.items.all { it.id in db.selectedIds }
                    val dupCount = if (db.dedupe) DriveDedupe.duplicateIds(files).size else 0
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            GhostButton(
                                text = if (allSelected) "取消全选" else "全选",
                                onClick = { vm.selectAllDriveFiles() },
                                modifier = Modifier.weight(1f),
                                height = 38.dp,
                            )
                            GhostButton(
                                text = if (db.dedupe) "去重：开" else "去重：关",
                                onClick = { vm.toggleDriveDedupe() },
                                modifier = Modifier.weight(1f),
                                height = 38.dp,
                            )
                        }
                        if (db.dedupe && dupCount > 0) {
                            Caption("已自动合并 $dupCount 个同主题不同版本/格式文件")
                        }
                        PrimaryButton(
                            text = "下载所选 (${db.selectedIds.size})",
                            onClick = { vm.startBatchDownload() },
                            enabled = db.selectedIds.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                            height = 42.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DriveNodeRow(
    node: DriveNode,
    downloading: Boolean,
    anyDownloading: Boolean,
    progress: Float,
    batchMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().clickable(enabled = !anyDownloading || batchMode) { onClick() },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (batchMode) {
                    Box(
                        Modifier.size(20.dp).clip(CircleShape)
                            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Icon(Icons.Default.Check, contentDescription = "已选", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(13.dp))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Surface(
                    color = if (node.isDir) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(5.dp),
                ) {
                    Text(
                        if (node.isDir) "目录" else "文件", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        color = if (node.isDir) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(node.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (node.isDir) "进入 >" else formatSizeLabel(node.size),
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
                )
            }
            if (downloading) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

private fun formatSizeLabel(b: Long): String = when {
    b <= 0L -> "下载"
    b >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", b / 1024.0 / 1024.0)
    b >= 1024 -> String.format(java.util.Locale.US, "%.0f KB", b / 1024.0)
    else -> "$b B"
}

private class BridgeCallbacks(
    val onToken: (String, String) -> Unit,
)

private class NetdiskJsBridge(private val cb: BridgeCallbacks) {
    @JavascriptInterface
    fun onXunleiToken(token: String?) {
        cb.onToken("xunlei", token.orEmpty())
    }

    @JavascriptInterface
    fun onAlipanToken(token: String?) {
        cb.onToken("alipan", token.orEmpty())
    }
}

private data class JsDialogState(
    val title: String,
    val message: String,
    val showCancel: Boolean,
    val onOk: () -> Unit,
    val onCancel: () -> Unit,
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebViewOverlayDialog(
    initialUrl: String,
    title: String,
    kind: LinkKind,
    forLogin: Boolean,
    message: String,
    tasks: List<WebDownloadTask>,
    vm: AppViewModel,
) {
    var jsDialog by remember { mutableStateOf<JsDialogState?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var viewportRef by remember { mutableStateOf<LoginViewportView?>(null) }
    var currentUrl by remember { mutableStateOf(initialUrl) }
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val initiallyLogged = remember(kind, forLogin) { forLogin && DriveManager.isLoggedIn(appCtx, kind) }
    var loggedIn by remember { mutableStateOf(initiallyLogged) }
    // 已经登录过（用户主动点进来切换账号）时不自动关闭
    var loginHandled by remember { mutableStateOf(initiallyLogged) }
    // 百度登录：默认用桌面网页版（Orange 同款），可切到手机版短信/密码登录页
    var desktopMode by remember(kind, forLogin) { mutableStateOf(forLogin && kind == LinkKind.BAIDU) }
    var fullView by remember { mutableStateOf(false) }
    var defaultUa by remember { mutableStateOf("") }

    fun switchBaiduMode(desktop: Boolean) {
        val wv = webViewRef ?: return
        desktopMode = desktop
        if (desktop) {
            wv.settings.userAgentString = BROWSER_UA
            viewportRef?.useDesktopPage()
            wv.loadUrl("https://pan.baidu.com/")
        }
    }

    fun switchBaiduMobile(url: String) {
        val wv = webViewRef ?: return
        desktopMode = false
        if (defaultUa.isNotBlank()) wv.settings.userAgentString = defaultUa
        viewportRef?.useFullPage()
        wv.loadUrl(url)
    }

    // 登录模式：定时检查 Cookie，一旦检测到登录态（如百度 BDUSS）立即自动完成登录并关闭网页
    LaunchedEffect(forLogin, kind) {
        if (!forLogin || initiallyLogged) return@LaunchedEffect
        while (!loginHandled) {
            delay(700)
            val wv = webViewRef ?: continue
            val cs = CookieVault.load(wv.context, DriveManager.vaultKey(kind))
            runCatching { CookieVault.syncFromWebViewAll(kind, cs) }
            if (DriveManager.loggedIn(kind, cs)) {
                loggedIn = true
                loginHandled = true
                CookieVault.save(wv.context, DriveManager.vaultKey(kind), cs)
                vm.onLoginDetected(kind)
                break
            }
        }
    }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) wv.goBack() else {
            vm.closeWebViewOverlay()
        }
    }

    Dialog(
        onDismissRequest = { vm.closeWebViewOverlay() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { vm.closeWebViewOverlay() }) {
                        Icon(Icons.Default.Close, contentDescription = "关闭网页")
                    }
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (forLogin && kind == LinkKind.BAIDU && desktopMode) {
                        TextButton(onClick = { viewportRef?.toggleFocus() }) {
                            Text(if (fullView) "定位登录区域" else "完整网页", fontSize = 12.sp)
                        }
                    }
                    if (forLogin && loggedIn) {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(8.dp)) {
                            Text(
                                "已登录", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    TextButton(onClick = { vm.openBrowserUrl(currentUrl) }) { Text("浏览器", fontSize = 12.sp) }
                    PrimaryButton(
                        text = if (forLogin) "完成登录" else "保存Cookie返回",
                        onClick = {
                            val wv = webViewRef
                            if (wv != null) {
                                val cs = CookieVault.load(wv.context, DriveManager.vaultKey(kind))
                                CookieVault.syncFromWebViewAll(kind, cs)
                                CookieVault.syncFromWebView(wv.url ?: currentUrl, cs)
                                CookieVault.save(wv.context, DriveManager.vaultKey(kind), cs)
                            }
                            if (forLogin) vm.finishWebViewLogin() else vm.closeWebViewOverlay()
                        },
                        height = 38.dp,
                    )
                }
                Text(
                    message.ifBlank { if (forLogin) "登录后点右上角完成" else "在网页里点文件即可下载，可连续点多个；进度和结果会显示在下方，不用关闭本页" },
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp), lineHeight = 16.sp,
                )
                if (!forLogin && tasks.isNotEmpty()) {
                    WebDownloadPanel(tasks = tasks, onClear = { vm.clearFinishedWebDownloads() })
                }
                if (forLogin && kind == LinkKind.BAIDU) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GhostButton(
                            text = "短信验证码登录",
                            onClick = { switchBaiduMobile(DriveManager.BAIDU_SMS_LOGIN) },
                            modifier = Modifier.weight(1f),
                            height = 32.dp,
                        )
                        if (desktopMode) {
                            GhostButton(
                                text = "账号密码登录",
                                onClick = { switchBaiduMobile(DriveManager.BAIDU_PASSWORD_LOGIN) },
                                modifier = Modifier.weight(1f),
                                height = 32.dp,
                            )
                        } else {
                            GhostButton(
                                text = "网页版登录",
                                onClick = { switchBaiduMode(true) },
                                modifier = Modifier.weight(1f),
                                height = 32.dp,
                            )
                        }
                    }
                }

                val bridge = remember {
                    BridgeCallbacks { which, token ->
                        when (which) {
                            "xunlei" -> vm.onXunleiTokenFromJs(token)
                            "alipan" -> vm.onAlipanTokenFromJs(token)
                        }
                    }
                }

                AndroidView(
                    factory = { ctx ->
                        CookieManager.getInstance().setAcceptCookie(true)
                        val wv = WebView(ctx)
                        webViewRef = wv
                        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
                        wv.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            setSupportZoom(true)
                            builtInZoomControls = true
                            displayZoomControls = false
                            setSupportMultipleWindows(false)
                            javaScriptCanOpenWindowsAutomatically = true
                            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        }
                        defaultUa = wv.settings.userAgentString
                        // 与 Orange 一致：百度/夸克/UC 登录与百度网页下载使用桌面 UA
                        if (DriveManager.needsDesktopUa(kind) && (forLogin || kind == LinkKind.BAIDU)) {
                            wv.settings.userAgentString = BROWSER_UA
                        }
                        wv.addJavascriptInterface(NetdiskJsBridge(bridge), "YmNetdiskBridge")

                        val cookies = CookieVault.load(ctx, DriveManager.vaultKey(kind))
                        CookieVault.syncToWebView(cookies)

                        wv.webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                if (url != null) currentUrl = url
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (url != null) {
                                    currentUrl = url
                                    vm.onOverlayPageFinished(url)
                                    if (forLogin && kind == LinkKind.BAIDU) {
                                        // 桌面登录页默认停在扫码，自动点一下“短信登录 / 账号登录”标签；手机页落在百度 App 引导页时也自动切换
                                        view?.evaluateJavascript(
                                            """
                                            (function(){
                                              function trySwitch(){
                                                try {
                                                  var mobile = location.pathname.indexOf('sms_login_new') >= 0 || location.pathname.indexOf('password_login') >= 0;
                                                  if (mobile) return;
                                                  var kws = ['短信登录','短信验证码登录','账号密码登录','账号登录','其他登录方式','其他方式登录','境内账号登录','密码登录'];
                                                  var els = document.querySelectorAll('a,span,div,button,li,p');
                                                  for (var i=0;i<els.length;i++){
                                                    var el = els[i];
                                                    if (el.children.length > 2) continue;
                                                    var t = (el.innerText || '').trim();
                                                    if (!t || t.length > 14) continue;
                                                    for (var j=0;j<kws.length;j++){
                                                      if (t === kws[j] || t.indexOf(kws[j]) >= 0) { el.click(); return; }
                                                    }
                                                  }
                                                } catch(e) {}
                                              }
                                              setTimeout(trySwitch, 1200);
                                              setTimeout(trySwitch, 2600);
                                              setTimeout(trySwitch, 4500);
                                            })();
                                            """.trimIndent(), null
                                        )
                                    }
                                    // 从 localStorage 尝试提取迅雷 / 阿里云盘 token
                                    view?.evaluateJavascript(
                                        """
                                        (function(){
                                          try {
                                            var keys = Object.keys(localStorage);
                                            for (var i=0;i<keys.length;i++) {
                                              var k = keys[i];
                                              var v = localStorage.getItem(k) || '';
                                              if (k.indexOf('credentials') >= 0 || k.indexOf('token') >= 0) {
                                                var m = v.match(/"access_token"\s*:\s*"([^"]+)"/);
                                                if (m) { if (window.location.host.indexOf('xunlei')>=0) YmNetdiskBridge.onXunleiToken(m[1]); else YmNetdiskBridge.onAlipanToken(m[1]); }
                                              }
                                            }
                                          } catch(e) {}
                                        })();
                                        """.trimIndent(), null
                                    )
                                }
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val u = request?.url?.toString() ?: return false
                                if (!u.startsWith("http://") && !u.startsWith("https://")) {
                                    // 不跳转网盘 App（让用户留在内置网页里）
                                    return true
                                }
                                val uri = android.net.Uri.parse(u)
                                val host = uri.host.orEmpty().lowercase()
                                val path = uri.path.orEmpty().lowercase()
                                // 百度：登录成功后不要加载桌面版网盘首页（会长时间白屏，登录态轮询会自动收尾）
                                if (forLogin && kind == LinkKind.BAIDU && host.endsWith("baidu.com") && path.startsWith("/disk")) {
                                    return true
                                }
                                // 百度：拦截“下载百度网盘 App”的引导地址
                                if (kind == LinkKind.BAIDU && (path.endsWith(".apk") || (host.contains("pan.baidu.com") && path.startsWith("/download")))) {
                                    return true
                                }
                                return false
                            }
                        }
                        wv.webChromeClient = object : WebChromeClient() {
                            override fun onJsAlert(view: WebView?, url: String?, msg: String?, result: JsResult?): Boolean {
                                jsDialog = JsDialogState(
                                    title = "网页提示", message = msg.orEmpty(), showCancel = false,
                                    onOk = { result?.confirm(); jsDialog = null },
                                    onCancel = { result?.cancel(); jsDialog = null },
                                )
                                return true
                            }

                            override fun onJsConfirm(view: WebView?, url: String?, msg: String?, result: JsResult?): Boolean {
                                jsDialog = JsDialogState(
                                    title = "网页提示", message = msg.orEmpty(), showCancel = true,
                                    onOk = { result?.confirm(); jsDialog = null },
                                    onCancel = { result?.cancel(); jsDialog = null },
                                )
                                return true
                            }
                        }
                        wv.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                            vm.onWebViewDownloadCaptured(url, userAgent, contentDisposition, mimeType)
                        })
                        wv.loadUrl(initialUrl)
                        if (forLogin && kind == LinkKind.BAIDU) {
                            val container = LoginViewportView(ctx, wv) { isFull -> fullView = isFull }
                            viewportRef = container
                            container.post { if (desktopMode) container.useDesktopPage() else container.useFullPage() }
                            container
                        } else {
                            wv
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                DisposableEffect(Unit) {
                    onDispose {
                        runCatching {
                            webViewRef?.stopLoading()
                            webViewRef?.clearHistory()
                            webViewRef?.destroy()
                            webViewRef = null
                        }
                    }
                }
            }
        }
    }

    jsDialog?.let { d ->
        AlertDialog(
            onDismissRequest = { d.onCancel() },
            title = { Text(d.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text(d.message, fontSize = 13.sp, lineHeight = 19.sp) },
            confirmButton = { TextButton(onClick = { d.onOk() }) { Text("确定") } },
            dismissButton = if (d.showCancel) {
                { TextButton(onClick = { d.onCancel() }) { Text("取消") } }
            } else null,
        )
    }
}

@Composable
private fun WebDownloadPanel(tasks: List<WebDownloadTask>, onClear: () -> Unit) {
    val activeCount = tasks.count { it.active }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (activeCount > 0) "网页下载中（$activeCount 个进行中）" else "网页下载记录",
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (tasks.any { !it.active }) {
                    TextButton(onClick = onClear, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                        Text("清除已完成", fontSize = 10.sp)
                    }
                }
            }
            // 只展示最近 3 条，进行中的优先，避免挤占网页区域
            val shown = (tasks.filter { it.active } + tasks.filterNot { it.active }.takeLast(2)).distinctBy { it.id }.takeLast(3)
            for (t in shown) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (t.status) {
                        "done" -> Icon(Icons.Default.Check, contentDescription = "完成", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
                        "failed" -> Text("!", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                        else -> CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.6.dp)
                    }
                    val line = when (t.status) {
                        "done" -> "${t.name} · ${t.detail.ifBlank { "已导入" }}"
                        "failed" -> "${t.name} · 失败：${t.detail}"
                        "importing" -> "${t.name} · 解析导入中…"
                        "queued" -> "${t.name} · 排队中…"
                        else -> "${t.name} · 正在下载 ${t.progressText}".trim()
                    }
                    Text(
                        line, fontSize = 10.5.sp,
                        color = if (t.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
