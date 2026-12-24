package com.yuemei.themebridge.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.model.InboxLink
import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.net.LinkParser
import com.yuemei.themebridge.ui.components.AppCard
import com.yuemei.themebridge.ui.components.Caption
import com.yuemei.themebridge.ui.components.GhostButton
import com.yuemei.themebridge.ui.components.PrimaryButton
import com.yuemei.themebridge.ui.components.ScreenTitle
import com.yuemei.themebridge.ui.components.SectionHeader
import com.yuemei.themebridge.ui.components.TonalButton
import com.yuemei.themebridge.ui.components.openExternalLink

@Composable
fun InboxScreen(
    state: UiState,
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importUris(uris)
    }

    if (state.wordScan.open) {
        WordScanScreen(state = state, vm = vm, onBack = { vm.closeWordScan() })
        return
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                }
                Spacer(Modifier.width(2.dp))
            }
            ScreenTitle("导入")
        }

        // 文件导入 + 内置样例
        AppCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(
                    text = "选择文件",
                    onClick = { picker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Caption("支持 MD3 / ARC / Reeden / Readingo 主题包与截图")
            }
        }

        // Word 提取网盘链接入口
        AppCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader("Word 提取网盘链接")
                Caption("扫描小红书下载的 Word 文档（.docx / .doc），自动提取里面的网盘分享链接和提取码；支持隐藏文字、同色文字和链接中插字。")
                PrimaryButton(
                    text = "扫描 Word 找链接",
                    onClick = { vm.openWordScan() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 链接 / 文本
        AppCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader("粘贴链接或文本")
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    placeholder = { Text("网盘链接、直链或 legado://", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)) },
                    minLines = 3, maxLines = 5,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    GhostButton(
                        text = "剪贴板",
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            if (clip.isNotBlank()) text = clip else vm.toast("剪贴板是空的")
                        },
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryButton(
                        text = "识别",
                        onClick = {
                            vm.handleText(text)
                            text = ""
                        },
                        enabled = text.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    )
                }
                Caption("直链与网盘均可直接下载导入")
            }
        }

        // 收件箱
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
            SectionHeader("收件箱 ${state.inbox.size}", modifier = Modifier.weight(1f))
            if (state.inbox.isNotEmpty()) {
                TextButton(onClick = { vm.clearInbox() }) {
                    Text("清空", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state.inbox.isEmpty()) {
            Caption("暂无链接", modifier = Modifier.padding(horizontal = 4.dp))
        } else {
            for (link in state.inbox) {
                InboxCard(
                    link = link,
                    busy = state.busy != null,
                    context = context,
                    vm = vm,
                    onDownload = { vm.downloadAndImport(link) },
                    onBrowseDrive = { vm.openDriveBrowser(link, link.password) },
                    onWebViewDownload = { vm.openWebViewDownload(link.url, link.title, link.kind) },
                    onLogin = { vm.openNetdiskLogin(link.kind, link) },
                    onRemove = { vm.removeInboxLink(link.url) },
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun InboxCard(
    link: InboxLink,
    busy: Boolean,
    context: Context,
    vm: AppViewModel,
    onDownload: () -> Unit,
    onBrowseDrive: () -> Unit,
    onWebViewDownload: () -> Unit,
    onLogin: () -> Unit,
    onRemove: () -> Unit,
) {
    val isDrive = LinkParser.isNetdisk(link.kind)
    val canDirect = link.kind == LinkKind.DIRECT_FILE || link.kind == LinkKind.LEGADO_SCHEME || link.kind == LinkKind.OTHER
    val badge = when (link.kind) {
        LinkKind.DIRECT_FILE -> "直链"
        LinkKind.LEGADO_SCHEME -> "legado://"
        LinkKind.BAIDU -> "百度网盘"
        LinkKind.QUARK -> "夸克网盘"
        LinkKind.UC -> "UC网盘"
        LinkKind.XUNLEI -> "迅雷云盘"
        LinkKind.ALIYUN -> "阿里云盘"
        LinkKind.PAN123 -> "123 云盘"
        LinkKind.LANZOU -> "蓝奏云"
        LinkKind.LANZOU_YX -> "蓝奏优享"
        LinkKind.C189 -> "天翼云盘"
        LinkKind.C139 -> "移动云盘"
        LinkKind.PAN115 -> "115 网盘"
        LinkKind.FEIJIPAN -> "飞鸡盘"
        LinkKind.FEISHU -> "飞书"
        LinkKind.OTHER -> "网页"
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(6.dp)) {
                    Text(
                        badge, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    link.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Box(
                    Modifier.size(24.dp).clip(CircleShape).clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Close, contentDescription = "移除",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp),
                    )
                }
            }
            Text(
                link.url, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!link.password.isNullOrBlank()) {
                Text("提取码：${link.password}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            }
            if (isDrive) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PrimaryButton(
                        text = "浏览下载", onClick = onBrowseDrive, enabled = !busy,
                        modifier = Modifier.weight(1.4f), height = 40.dp,
                    )
                    GhostButton(
                        text = "网页下载", onClick = onWebViewDownload, enabled = !busy,
                        modifier = Modifier.weight(1f), height = 40.dp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val logged = vm.isLoggedIn(link.kind)
                    TonalButton(
                        text = if (logged) "已登录" else "登录", onClick = onLogin, enabled = !busy,
                        modifier = Modifier.weight(1f), height = 34.dp,
                    )
                    GhostButton(
                        text = "网盘 App", onClick = { openExternalLink(context, link) },
                        modifier = Modifier.weight(1f), height = 34.dp,
                    )
                    GhostButton(
                        text = "复制",
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("link", link.url))
                            Toast.makeText(context, "已复制链接", Toast.LENGTH_SHORT).show()
                        },
                        height = 34.dp,
                    )
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (canDirect) {
                        PrimaryButton(
                            text = "下载并导入", onClick = onDownload, enabled = !busy,
                            modifier = Modifier.weight(1f), height = 40.dp,
                        )
                    } else {
                        GhostButton(
                            text = "浏览器打开", onClick = { openExternalLink(context, link) },
                            modifier = Modifier.weight(1f), height = 40.dp,
                        )
                    }
                    GhostButton(
                        text = "复制",
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("link", link.url))
                            Toast.makeText(context, "已复制链接", Toast.LENGTH_SHORT).show()
                        },
                        height = 40.dp,
                    )
                }
            }
        }
    }
}
