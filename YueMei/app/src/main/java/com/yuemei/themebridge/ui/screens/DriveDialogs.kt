package com.yuemei.themebridge.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.DriveBrowserState
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.net.drive.CookieVault
import com.yuemei.themebridge.net.drive.DriveManager
import com.yuemei.themebridge.net.drive.DriveNode
import com.yuemei.themebridge.ui.components.Caption
import com.yuemei.themebridge.ui.components.GhostButton
import com.yuemei.themebridge.ui.components.PrimaryButton
import com.yuemei.themebridge.ui.components.TonalButton

@Composable
fun DriveBrowserHost(state: UiState, vm: AppViewModel) {
    state.driveBrowser?.let { db -> DriveBrowserDialog(db, vm) }
    state.webViewOverlay?.let { ov -> WebViewOverlayDialog(ov.url, ov.title, ov.kind, ov.forLogin, ov.message, vm) }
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
    Dialog(
        onDismissRequest = { if (db.downloadingId == null) vm.closeDriveBrowser() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.88f),
        ) {
            Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (db.folderStack.size > 1) {
                        IconButton(onClick = { vm.goUpDriveFolder() }, enabled = db.downloadingId == null) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "上一级")
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(db.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Caption(db.folderStack.joinToString(" / ") { it.first })
                    }
                    IconButton(onClick = { vm.closeDriveBrowser() }, enabled = db.downloadingId == null) {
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
                        enabled = db.downloadingId == null,
                        modifier = Modifier.weight(1f),
                    )
                    GhostButton(text = "验证", onClick = { vm.submitDriveBrowserPassword() }, enabled = !db.loading && db.downloadingId == null, height = 42.dp)
                }

                // 备用操作栏
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TonalButton(
                        text = "登录",
                        onClick = { vm.openNetdiskLogin(db.link.kind, db.link) },
                        enabled = db.downloadingId == null,
                        modifier = Modifier.weight(1f), height = 38.dp,
                    )
                    GhostButton(
                        text = "网页下载",
                        onClick = {
                            val curFolderWeb = if (db.folderStack.size > 1 && db.link.kind == LinkKind.BAIDU) db.link.url else db.link.url
                            vm.openWebViewDownload(curFolderWeb, db.title, db.link.kind)
                        },
                        enabled = db.downloadingId == null,
                        modifier = Modifier.weight(1.2f), height = 38.dp,
                    )
                    GhostButton(
                        text = "浏览器",
                        onClick = { vm.openBrowserUrl(db.link.url) },
                        enabled = db.downloadingId == null,
                        height = 38.dp,
                    )
                }

                db.error?.let {
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, lineHeight = 17.sp)
                }
                db.statusNote?.let {
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 17.sp)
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
                            anyDownloading = db.downloadingId != null,
                            progress = db.downloadProgress,
                            onClick = {
                                if (node.isDir) vm.enterDriveFolder(node) else vm.downloadDriveNode(node)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DriveNodeRow(node: DriveNode, downloading: Boolean, anyDownloading: Boolean, progress: Float, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().clickable(enabled = !anyDownloading) { onClick() },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebViewOverlayDialog(
    initialUrl: String,
    title: String,
    kind: LinkKind,
    forLogin: Boolean,
    message: String,
    vm: AppViewModel,
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(initialUrl) }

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
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { vm.closeWebViewOverlay() }) {
                        Icon(Icons.Default.Close, contentDescription = "关闭网页")
                    }
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.openBrowserUrl(currentUrl) }) { Text("浏览器", fontSize = 12.sp) }
                    PrimaryButton(
                        text = if (forLogin) "完成登录" else "保存Cookie返回",
                        onClick = {
                            val wv = webViewRef
                            if (wv != null) {
                                val cs = CookieVault.load(wv.context, DriveManager.vaultKey(kind))
                                CookieVault.syncFromWebView(wv.url ?: currentUrl, cs)
                                if (kind == LinkKind.BAIDU) {
                                    CookieVault.syncFromWebView("https://pan.baidu.com/", cs)
                                    CookieVault.syncFromWebView("https://passport.baidu.com/", cs)
                                }
                                CookieVault.save(wv.context, DriveManager.vaultKey(kind), cs)
                            }
                            if (forLogin) vm.finishWebViewLogin() else vm.closeWebViewOverlay()
                        },
                        height = 38.dp,
                    )
                }
                Text(
                    message.ifBlank { if (forLogin) "登录后点右上角完成" else "在网页中点击下载，自动导入" },
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp), lineHeight = 16.sp,
                )
                if (forLogin && kind == LinkKind.BAIDU) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GhostButton(
                            text = "短信验证码登录",
                            onClick = { webViewRef?.loadUrl(DriveManager.BAIDU_SMS_LOGIN) },
                            modifier = Modifier.weight(1f),
                            height = 32.dp,
                        )
                        GhostButton(
                            text = "账号密码登录",
                            onClick = { webViewRef?.loadUrl(DriveManager.BAIDU_PASSWORD_LOGIN) },
                            modifier = Modifier.weight(1f),
                            height = 32.dp,
                        )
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
                            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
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
                                        // 如果页面落在百度 App 一键登录引导页，自动切到短信验证码 / 账号登录
                                        view?.evaluateJavascript(
                                            """
                                            (function(){
                                              function trySwitch(){
                                                try {
                                                  if (location.pathname.indexOf('sms_login_new') >= 0 || location.pathname.indexOf('password_login') >= 0) return;
                                                  var kws = ['短信验证码登录','账号密码登录','其他登录方式','其他方式登录','境内账号登录','账号登录','密码登录'];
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
                                              setTimeout(trySwitch, 600);
                                              setTimeout(trySwitch, 1800);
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
                                    // 不跳转网盘 App（让用户留在内置网页里直接下载）
                                    return true
                                }
                                return false
                            }
                        }
                        wv.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                            vm.onWebViewDownloadCaptured(url, userAgent, contentDisposition, mimeType)
                        })
                        wv.loadUrl(initialUrl)
                        wv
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
}
