package com.yuemei.themebridge.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.net.LinkParser
import com.yuemei.themebridge.ui.components.AppCard
import com.yuemei.themebridge.ui.components.Caption
import com.yuemei.themebridge.ui.components.GhostButton
import com.yuemei.themebridge.ui.components.HintLine
import com.yuemei.themebridge.ui.components.PrimaryButton
import com.yuemei.themebridge.ui.components.ScreenTitle
import com.yuemei.themebridge.ui.components.SectionHeader
import com.yuemei.themebridge.ui.components.SegmentedControl
import com.yuemei.themebridge.word.ShizukuScanner
import com.yuemei.themebridge.word.ShizukuStatus
import com.yuemei.themebridge.word.WordDocResult
import com.yuemei.themebridge.word.WordLink
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WordScanScreen(
    state: UiState,
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val ws = state.wordScan
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.handleWordUris(uris)
    }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.scanWordFromTree(uri)
    }
    BackHandler { onBack() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.ArrowBack, contentDescription = "返回")
            }
            Spacer(Modifier.width(2.dp))
            ScreenTitle("Word 提取链接")
        }

        // Shizuku 状态与扫描
        AppCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionHeader("Shizuku 扫描（推荐）", modifier = Modifier.weight(1f))
                    StatusBadge(ws.status)
                }
                when (ws.status) {
                    ShizukuStatus.NOT_INSTALLED -> {
                        Caption("未检测到 Shizuku。安装并启动 Shizuku 后，阅美可以以 shell 身份读取小红书私有目录里的 Word 文档。")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            PrimaryButton(
                                text = "去安装 Shizuku",
                                onClick = { openUrl(context, "https://github.com/RikkaApps/Shizuku/releases") },
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                            GhostButton(
                                text = "刷新状态",
                                onClick = { vm.refreshShizukuStatus() },
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                        }
                    }
                    ShizukuStatus.NOT_RUNNING -> {
                        Caption("Shizuku 已安装但服务未运行。请打开 Shizuku，开启「无线调试」后点「启动」；手机重启后需要重新用无线调试启动（一般不用重新配对）。")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            PrimaryButton(
                                text = "打开 Shizuku",
                                onClick = { openShizuku(context) },
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                            GhostButton(
                                text = "刷新状态",
                                onClick = { vm.refreshShizukuStatus() },
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                        }
                    }
                    ShizukuStatus.NOT_GRANTED -> {
                        Caption("已连接 Shizuku，但还没有授权阅美。点下面按钮申请，在 Shizuku 弹窗里选择「允许」。")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            PrimaryButton(
                                text = "申请 Shizuku 权限",
                                onClick = { vm.requestShizukuPermission() },
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                            GhostButton(
                                text = "刷新状态",
                                onClick = { vm.refreshShizukuStatus() },
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                        }
                    }
                    ShizukuStatus.GRANTED, ShizukuStatus.UNKNOWN -> {
                        Caption("已连接 Shizuku。将扫描小红书私有目录里最近下载的 Word 文档（.docx / .doc），自动提取网盘链接和提取码。")
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Caption("时间范围")
                            SegmentedControl(
                                options = listOf("7" to "7 天", "30" to "30 天", "90" to "90 天"),
                                selected = ws.days.toString(),
                                onSelect = { vm.setWordScanDays(it.toIntOrNull() ?: 30) },
                            )
                        }
                        if (ws.scanning) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    ws.progress.ifBlank { "正在扫描…" },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            GhostButton(
                                text = "取消扫描",
                                onClick = { vm.cancelWordScan() },
                                modifier = Modifier.fillMaxWidth(),
                                height = 40.dp,
                            )
                        } else {
                            PrimaryButton(
                                text = "开始扫描小红书 Word",
                                onClick = { vm.startWordScan() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (ws.status == ShizukuStatus.UNKNOWN) {
                            GhostButton(
                                text = "刷新状态",
                                onClick = { vm.refreshShizukuStatus() },
                                modifier = Modifier.fillMaxWidth(),
                                height = 40.dp,
                            )
                        }
                    }
                }
                if (!ws.sourceNote.isNullOrBlank()) {
                    Caption("来源：${ws.sourceNote}")
                }
            }
        }

        // 状态 / 结果提示
        if (!ws.message.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (ws.messageIsError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    ws.message,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = if (ws.messageIsError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }

        // 方案 1 / 手动兜底
        AppCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader("没有 Shizuku？也可以提取")
                HintLine("方法 1：在小红书或文件管理器里长按 Word 文档 →「用其他应用打开」→ 选择「阅美」，会直接解析出链接。")
                HintLine("方法 2：手动选择 Word 文件，或授权一个目录（系统文件选择器）后扫描里面的 Word 文档。")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    GhostButton(
                        text = "选择 Word 文件",
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f),
                        height = 40.dp,
                    )
                    GhostButton(
                        text = "选择目录扫描",
                        onClick = { treePicker.launch(null) },
                        modifier = Modifier.weight(1f),
                        height = 40.dp,
                    )
                }
            }
        }

        // 结果列表
        val allLinks = ws.results.flatMap { it.links }
        if (ws.results.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionHeader("识别结果（${allLinks.size} 条链接）", modifier = Modifier.weight(1f))
                if (allLinks.isNotEmpty()) {
                    TextButton(onClick = { vm.addAllWordResultsToInbox() }) {
                        Text("全选加入收件箱", fontSize = 12.sp)
                    }
                }
            }
            for (doc in ws.results) {
                WordDocCard(doc = doc, vm = vm, context = context)
            }
        } else if (!ws.scanning && ws.scannedAt > 0L) {
            Caption("还没有识别到网盘链接", modifier = Modifier.padding(horizontal = 4.dp))
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun StatusBadge(status: ShizukuStatus) {
    val text: String
    val bg: Color
    val fg: Color
    when (status) {
        ShizukuStatus.GRANTED -> {
            text = "已授权"
            bg = MaterialTheme.colorScheme.primaryContainer
            fg = MaterialTheme.colorScheme.onPrimaryContainer
        }
        ShizukuStatus.NOT_GRANTED -> {
            text = "未授权"
            bg = MaterialTheme.colorScheme.errorContainer
            fg = MaterialTheme.colorScheme.onErrorContainer
        }
        ShizukuStatus.NOT_RUNNING -> {
            text = "未运行"
            bg = MaterialTheme.colorScheme.errorContainer
            fg = MaterialTheme.colorScheme.onErrorContainer
        }
        ShizukuStatus.NOT_INSTALLED -> {
            text = "未安装"
            bg = MaterialTheme.colorScheme.surfaceContainerHighest
            fg = MaterialTheme.colorScheme.onSurfaceVariant
        }
        ShizukuStatus.UNKNOWN -> {
            text = "检测中"
            bg = MaterialTheme.colorScheme.surfaceContainerHighest
            fg = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }
    Surface(color = bg, shape = RoundedCornerShape(6.dp)) {
        Text(
            text, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun WordDocCard(doc: WordDocResult, vm: AppViewModel, context: Context) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    doc.docName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (doc.mtimeMs > 0L) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        formatTime(doc.mtimeMs), fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (doc.error != null) {
                Text("读取失败：${doc.error}", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            }
            if (!doc.warning.isNullOrBlank()) {
                Caption(doc.warning)
            }
            if (doc.links.isEmpty() && doc.error == null && doc.warning == null) {
                Caption("这个文档里没有识别到网盘链接")
            }
            for (link in doc.links) {
                WordLinkCard(link = link, vm = vm, context = context)
            }
        }
    }
}

@Composable
private fun WordLinkCard(link: WordLink, vm: AppViewModel, context: Context) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(6.dp)) {
                    Text(
                        kindBadge(link.kind), fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (link.fromHidden) {
                    Spacer(Modifier.width(6.dp))
                    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(6.dp)) {
                        Text(
                            "隐藏文字", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            maxLines = 1, softWrap = false,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    link.title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                link.url, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (!link.password.isNullOrBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "提取码：${link.password}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "复制提取码", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            copyToClipboard(context, link.password, "已复制提取码")
                        },
                    )
                }
            }
            if (link.snippet.isNotBlank()) {
                Text(
                    "原文：${link.snippet}", fontSize = 10.sp, lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(
                    text = "加入收件箱",
                    onClick = { vm.addWordLinkToInbox(link) },
                    modifier = Modifier.weight(1f),
                    height = 36.dp,
                )
                if (LinkParser.isNetdisk(link.kind)) {
                    GhostButton(
                        text = "浏览网盘",
                        onClick = { vm.openDriveBrowser(link.toInboxLink(), link.password) },
                        modifier = Modifier.weight(1f),
                        height = 36.dp,
                    )
                }
                GhostButton(
                    text = "复制链接",
                    onClick = { copyToClipboard(context, link.url, "已复制链接") },
                    height = 36.dp,
                )
            }
        }
    }
}

private fun kindBadge(kind: LinkKind): String = when (kind) {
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

private fun formatTime(ms: Long): String =
    runCatching { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms)) }.getOrDefault("")

private fun copyToClipboard(context: Context, text: String, toast: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("word_link", text))
    Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
}

private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        .onFailure { Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show() }
}

private fun openShizuku(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(ShizukuScanner.SHIZUKU_PACKAGE)
    if (intent != null) {
        runCatching { context.startActivity(intent) }
            .onFailure { openUrl(context, "https://github.com/RikkaApps/Shizuku/releases") }
    } else {
        openUrl(context, "https://github.com/RikkaApps/Shizuku/releases")
    }
}
