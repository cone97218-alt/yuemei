package com.yuemei.themebridge.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.RedImageUi
import com.yuemei.themebridge.RedMappingState
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.ui.components.Caption
import com.yuemei.themebridge.ui.components.GhostButton
import com.yuemei.themebridge.ui.components.PillChip
import com.yuemei.themebridge.ui.components.PrimaryButton

private val RED_ROLES = listOf(
    "lightBg" to "日间背景",
    "darkBg" to "夜间背景",
    "lightCard" to "日间卡片",
    "darkCard" to "夜间卡片",
    "readerBg" to "阅读背景",
    "cover" to "封面",
    "splash" to "启动图",
    "home.normal" to "首页",
    "home.selected" to "首页选",
    "bookshelf.normal" to "书架",
    "bookshelf.selected" to "书架选",
    "feature.normal" to "发现",
    "feature.selected" to "发现选",
    "statistics.normal" to "统计",
    "statistics.selected" to "统计选",
    "notes.normal" to "笔记",
    "notes.selected" to "笔记选",
    "settings.normal" to "我的",
    "settings.selected" to "我的选",
)

private fun roleLabel(key: String): String = RED_ROLES.firstOrNull { it.first == key }?.second ?: key

@Composable
fun RedMappingHost(state: UiState, vm: AppViewModel) {
    val r = state.redMapping ?: return
    RedMappingDialog(r, vm)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RedMappingDialog(r: RedMappingState, vm: AppViewModel) {
    var role by remember(r.themeId) { mutableStateOf("lightBg") }

    Dialog(
        onDismissRequest = { vm.closeRedMapping() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.88f),
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("图片映射", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Caption("${r.themeName} · ${r.images.size} 张图")
                    }
                    IconButton(onClick = { vm.closeRedMapping() }) { Icon(Icons.Default.Close, contentDescription = "关闭") }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((key, label) in RED_ROLES) {
                        PillChip(label, selected = role == key, onClick = { role = key })
                    }
                }

                val assigned = r.roles.entries.filter { it.value in r.images.map { i -> i.index } }
                if (assigned.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for ((k, idx) in assigned) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.clickable { vm.clearRedRole(k) },
                            ) {
                                Text(
                                    "${roleLabel(k)} ← #$idx  ×",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                    items(r.images, key = { it.index }) { img ->
                        val usedFor = r.roles.filterValues { it == img.index }.keys.map { roleLabel(it) }
                        ImageRow(img, usedFor, roleLabel(role)) { vm.assignRedRole(role, img.index) }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GhostButton(
                        text = "重置",
                        onClick = { for (k in r.roles.keys.toList()) vm.clearRedRole(k) },
                        enabled = r.roles.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        height = 42.dp,
                    )
                    PrimaryButton(
                        text = "应用",
                        onClick = { vm.applyRedMapping() },
                        modifier = Modifier.weight(1.4f),
                        height = 42.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageRow(img: RedImageUi, usedFor: List<String>, selectedRole: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (usedFor.isNotEmpty()) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(6.dp)) {
                Text("#${img.index}", fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "${img.width}×${img.height} · ${img.format.uppercase()} · ${sizeLabel(img.size)}",
                fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (usedFor.isEmpty()) "设为$selectedRole" else usedFor.joinToString("、"),
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
        }
    }
}

private fun sizeLabel(b: Int): String = when {
    b >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1fMB", b / 1024.0 / 1024.0)
    b >= 1024 -> "${b / 1024}KB"
    else -> "${b}B"
}
