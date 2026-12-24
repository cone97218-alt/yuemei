package com.yuemei.themebridge.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.UiState
import java.io.File

/** 在线更新弹窗：显示最新版本说明，应用内下载（带进度），下载完自动调起安装器。 */
@Composable
fun UpdateDialog(state: UiState, currentVersion: String, vm: AppViewModel) {
    val info = state.updateInfo ?: return
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { if (!state.updateDownloading) vm.dismissUpdateDialog() },
        icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
        title = { Text("发现新版本 v${info.versionName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "当前 v$currentVersion  →  最新 v${info.versionName}",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (info.notes.isNotBlank()) {
                    Column(
                        Modifier.heightIn(max = 210.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(info.notes, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                }
                if (state.updateDownloading) {
                    val p = state.updateProgress
                    if (p > 0f) {
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        Text(
                            "正在下载 ${(p * 100).toInt()}% · ${formatSize(state.updateBytes)}",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            "正在下载… ${formatSize(state.updateBytes)}",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (state.updateError != null) NoteCard(state.updateError, isWarning = true)
                if (state.updateApkPath != null && !state.updateDownloading) {
                    val size = if (state.updateApkSize > 0L) state.updateApkSize else File(state.updateApkPath).length()
                    NoteCard(
                        "已下载（${formatSize(size)}）" + if (state.updateError == null) " · 没弹出安装界面就点「安装更新」" else ""
                    )
                    TextButton(onClick = { vm.saveUpdateApkToDownloads() }) { Text("另存到下载目录") }
                }
                Text(
                    "GitHub：github.com/${AppViewModel.REPO}",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            if (state.updateApkPath != null) {
                Button(onClick = { vm.installUpdate(context) }) { BtnText("安装更新") }
            } else {
                Button(onClick = { vm.downloadUpdate() }, enabled = !state.updateDownloading) {
                    if (state.updateDownloading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp), strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    BtnText(if (state.updateDownloading) "正在下载…" else "下载并安装")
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
