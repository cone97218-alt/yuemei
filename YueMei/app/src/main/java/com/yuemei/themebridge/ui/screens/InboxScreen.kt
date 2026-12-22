package com.yuemei.themebridge.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.model.InboxLink
import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.ui.components.NoteCard
import com.yuemei.themebridge.ui.components.SectionLabel
import com.yuemei.themebridge.ui.components.openExternalLink

@Composable
fun InboxScreen(
    state: UiState,
    vm: AppViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importUris(uris)
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        Text("导入 · 收件箱", fontSize = 24.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
        Text(
            "主题散落在网盘、QQ 群、小红书里？把文件或链接丢进来，这里负责收、识别、归档。",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 19.sp,
        )

        // 文件导入
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("从文件导入")
                Text(
                    "支持一次选多个文件，自动识别：\n" +
                        "· MD3：主题包 .zip、主题 .json、阅读样式包 .zip\n" +
                        "· 阅读 ARC：主题包 .zip、配色 .json\n" +
                        "· Reeden：.red 主题包、gzip/json 分享包\n" +
                        "· Readingo：截图 / 预览图（自动取色还原配色）\n" +
                        "也可以在其他 App 里长按文件 → 分享 → 选择「阅美」直接导入。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Text("选择主题文件", fontWeight = FontWeight.Bold)
                }
            }
        }

        // 内置测试样例
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("内置测试样例（4 个）")
                Text(
                    "App 里内置了 4 个测试主题：阅读 ARC 主题包、Reeden .red 主题包、MD3 主题 JSON、Readingo 截图。用来验证「导入 → 识别 → 预览 → 转换 MD3」整条链路。\n" +
                        "导入后它们就是普通主题，随时可以在主题库里删除；不需要了也可以叫我从后续版本里移除。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { vm.importBundledSamples() },
                    enabled = state.busy == null,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                ) { Text("一键导入内置测试样例", fontWeight = FontWeight.SemiBold) }
            }
        }

        // 链接 / 文本
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("粘贴链接 / 分享文本 / 主题 JSON")
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    placeholder = { Text("例：https://pan.baidu.com/s/… 提取码 1234；或 legado://import/theme?src=…；或直链 .zip/.red", fontSize = 12.sp) },
                    minLines = 3, maxLines = 6, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            if (clip.isNotBlank()) text = clip else vm.toast("剪贴板是空的")
                        },
                        modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                    ) { Text("读取剪贴板", fontSize = 13.sp) }
                    Button(
                        onClick = {
                            vm.handleText(text)
                            text = ""
                        },
                        enabled = text.isNotBlank(), modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                    ) { Text("识别并处理", fontSize = 13.sp) }
                }
                Text(
                    "直链和 legado:// 链接会直接下载并导入；百度、夸克、迅雷、阿里、123、蓝奏等网盘链接会进收件箱，一键跳到对应 App 下载后再回来导入。",
                    fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 收件箱
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("链接收件箱（${state.inbox.size}）")
            Spacer(Modifier.weight(1f))
            if (state.inbox.isNotEmpty()) {
                TextButton(onClick = { vm.clearInbox() }) { Text("清空", fontSize = 12.sp) }
            }
        }
        if (state.inbox.isEmpty()) {
            NoteCard("收件箱是空的。粘贴一条网盘分享链接或 legado:// 链接试试。")
        } else {
            for (link in state.inbox) {
                InboxCard(link, state.busy != null, context, onDownload = { vm.downloadAndImport(link) }, onRemove = { vm.removeInboxLink(link.url) })
            }
        }

        NoteCard(
            "关于网盘：百度 / 夸克 / 迅雷等网盘的分享页需要登录和客户端才能下载，本 App 不破解也不绕过它们的限制；它的做法是帮你把链接归类、直达对应 App，下载完回到这里一键归档。直链、GitHub、legado:// 链接可以直接下载导入。",
            isWarning = true,
        )
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun InboxCard(
    link: InboxLink,
    busy: Boolean,
    context: Context,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    val canDirect = link.kind == LinkKind.DIRECT_FILE || link.kind == LinkKind.LEGADO_SCHEME || link.kind == LinkKind.OTHER
    val badge = when (link.kind) {
        LinkKind.DIRECT_FILE -> "直链"
        LinkKind.LEGADO_SCHEME -> "legado://"
        LinkKind.BAIDU -> "百度网盘"
        LinkKind.QUARK -> "夸克网盘"
        LinkKind.XUNLEI -> "迅雷网盘"
        LinkKind.ALIYUN -> "阿里云盘"
        LinkKind.PAN123 -> "123 云盘"
        LinkKind.LANZOU -> "蓝奏云"
        LinkKind.OTHER -> "网页"
    }
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(6.dp)) {
                    Text(badge, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(link.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconButton(onClick = onRemove) { Icon(Icons.Default.Close, contentDescription = "移除", modifier = Modifier.size(16.dp)) }
            }
            Text(link.url, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 8.dp))
            Spacer(Modifier.height(4.dp))
            Text(link.hint, fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canDirect) {
                    FilledTonalButton(onClick = onDownload, enabled = !busy) { Text("直接下载并导入", fontSize = 12.sp) }
                }
                OutlinedButton(onClick = { openExternalLink(context, link) }) {
                    Text(
                        when (link.kind) {
                            LinkKind.BAIDU -> "用百度网盘打开"
                            LinkKind.QUARK -> "打开夸克"
                            LinkKind.XUNLEI -> "用迅雷打开"
                            LinkKind.ALIYUN -> "打开阿里云盘"
                            LinkKind.PAN123 -> "打开 123 云盘"
                            LinkKind.LANZOU -> "浏览器打开"
                            else -> "浏览器打开"
                        },
                        fontSize = 12.sp,
                    )
                }
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("link", link.url))
                }) { Text("复制", fontSize = 12.sp) }
            }
        }
    }
}
