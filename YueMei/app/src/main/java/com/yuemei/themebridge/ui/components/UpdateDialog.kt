package com.yuemei.themebridge.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.UiState
import java.io.File

/** 在线更新弹窗：显示最新版本说明，一键下载并调起系统安装器。 */
@Composable
fun UpdateDialog(state: UiState, currentVersion: String, vm: AppViewModel) {
    val info = state.updateInfo ?: return
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { vm.dismissUpdateDialog() },
        icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
        title = { Text("发现新版本 v${info.versionName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "当前版本 v$currentVersion  →  最新版本 v${info.versionName}",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (info.notes.isNotBlank()) {
                    Text(info.notes, fontSize = 13.sp, lineHeight = 19.sp)
                }
                if (state.updateError != null) NoteCard(state.updateError, isWarning = true)
                if (state.updateApkPath != null) {
                    NoteCard("安装包已下载完成：${File(state.updateApkPath).name}（${formatSize(File(state.updateApkPath).length())}），点「安装更新」即可")
                }
                Text(
                    "更新包托管在 GitHub：github.com/${AppViewModel.REPO}",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            if (state.updateApkPath != null) {
                Button(onClick = { vm.installUpdate(context) }) { Text("安装更新", fontWeight = FontWeight.Bold) }
            } else {
                Button(onClick = { vm.downloadUpdate() }, enabled = !state.updateDownloading) {
                    if (state.updateDownloading) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(if (state.updateDownloading) "正在下载…" else "下载更新")
                }
            }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val manualUrl = info.pageUrl ?: info.apkUrls.firstOrNull()
                if (manualUrl != null) {
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(manualUrl))) }
                    }) { Text("浏览器打开") }
                }
                TextButton(onClick = { vm.dismissUpdateDialog() }) { Text("稍后") }
            }
        },
    )
}
