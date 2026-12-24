package com.yuemei.themebridge.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.core.content.FileProvider
import com.yuemei.themebridge.model.ConversionOutcome
import com.yuemei.themebridge.model.GeneratedFile
import com.yuemei.themebridge.model.InboxLink
import com.yuemei.themebridge.model.LinkKind
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatTime(ts: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ts))

fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

fun shareGeneratedFile(context: Context, file: GeneratedFile) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(file.path))
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = file.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享 / 保存 ${file.name}"))
    }
}

/** 打开网盘链接：优先尝试对应 App，没有就交给浏览器/系统选择。 */
fun openExternalLink(context: Context, link: InboxLink) {
    val pkg = when (link.kind) {
        LinkKind.BAIDU -> "com.baidu.netdisk"
        LinkKind.QUARK -> "com.quark.clouddrive"
        LinkKind.XUNLEI -> "com.xunlei.downloadprovider"
        LinkKind.ALIYUN -> "com.alicloud.databox"
        LinkKind.PAN123 -> "com.mfcloudcalculate.networkdisk"
        else -> null
    }
    val uri = Uri.parse(link.url)
    if (pkg != null) {
        val ok = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).apply { setPackage(pkg) })
        }.isSuccess
        if (ok) return
    }
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        .onFailure { /* 没有浏览器可用时忽略 */ }
}

@Composable
fun ResultSection(outcome: ConversionOutcome, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var pendingSave by remember { mutableStateOf<GeneratedFile?>(null) }
    // 用系统「保存到…」对话框存到下载目录（不需要存储权限），存完就能在 MD3 的主题管理里选到
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = pendingSave
        pendingSave = null
        if (uri != null && file != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out -> out.write(File(file.path).readBytes()) }
                    ?: error("无法写入目标文件")
            }.onSuccess {
                Toast.makeText(context, "已保存：${file.name}", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "保存失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (file in outcome.files) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            file.label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            file.name + " · " + formatSize(File(file.path).length()),
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    TonalButton(
                        text = "保存",
                        onClick = {
                            pendingSave = file
                            saveLauncher.launch(file.name)
                        },
                        height = 38.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                    GhostButton(
                        text = "分享",
                        onClick = { shareGeneratedFile(context, file) },
                        icon = Icons.Default.Share,
                        height = 38.dp,
                    )
                }
            }
        }
        if (outcome.notes.isNotEmpty()) {
            CollapsibleCard("转换说明（${outcome.notes.size}）") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (note in outcome.notes) HintLine(note)
                }
            }
        }
    }
}
