package com.yuemei.themebridge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.UnifiedTheme
import com.yuemei.themebridge.store.ThemeStore
import com.yuemei.themebridge.ui.components.BookshelfMock
import com.yuemei.themebridge.ui.components.ColorDots
import com.yuemei.themebridge.ui.components.NoteCard
import com.yuemei.themebridge.ui.components.ReaderMock
import com.yuemei.themebridge.ui.components.ResultSection
import com.yuemei.themebridge.ui.components.SectionLabel
import com.yuemei.themebridge.ui.components.SourceBadge
import com.yuemei.themebridge.ui.components.formatTime
import com.yuemei.themebridge.ui.components.paletteOf

const val MD3_GUIDE =
    "MD3 导入步骤：\n" +
        "1. 先点「分享/保存」把 *MD3主题包.zip 发到手机文件、微信/QQ 文件传输助手或直接保存；\n" +
        "2. 打开 MD3 版阅读 →「我的」→「主题设置」→「主题管理」→ 导入主题，选中刚保存的 zip；\n" +
        "3. 主题包里带阅读样式（*MD3阅读样式.zip）时：打开一本书 → 阅读界面 → 样式/主题列表 → 导入样式，选择该 zip；\n" +
        "4. 自定义配色与动态取色需要 Android 12 及以上；若界面颜色没变，确认主题设置里已选中导入的主题。"

@Composable
fun ThemeDetailScreen(
    theme: UnifiedTheme,
    store: ThemeStore,
    state: UiState,
    vm: AppViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dark by remember(theme.id) { mutableStateOf(false) }
    var previewKind by remember(theme.id) { mutableStateOf(0) } // 0 书架 1 阅读页
    var confirmDelete by remember(theme.id) { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") }
            Text(theme.name, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f), maxLines = 1)
            IconButton(onClick = { vm.toggleFavorite(theme) }) {
                Icon(
                    if (theme.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "收藏",
                    tint = if (theme.favorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { confirmDelete = true }) {
                Icon(Icons.Default.Delete, contentDescription = "删除", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SourceBadge(theme)
                Spacer(Modifier.size(8.dp))
                Text(theme.sourceFormat, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(formatTime(theme.updatedAt), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // 预览
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = previewKind == 0, onClick = { previewKind = 0 }, label = { Text("书架界面", fontSize = 12.sp) })
                        FilterChip(selected = previewKind == 1, onClick = { previewKind = 1 }, label = { Text("阅读页面", fontSize = 12.sp) })
                        Spacer(Modifier.weight(1f))
                        FilterChip(selected = dark, onClick = { dark = !dark }, label = { Text(if (dark) "夜间" else "日间", fontSize = 12.sp) })
                    }
                    Spacer(Modifier.height(8.dp))
                    if (previewKind == 0) {
                        BookshelfMock(theme, dark, store, Modifier.fillMaxWidth().height(280.dp))
                    } else {
                        ReaderMock(theme, dark, store, Modifier.fillMaxWidth().height(280.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("日间色板", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.size(8.dp))
                        ColorDots(paletteOf(theme, false), 18.dp)
                        Spacer(Modifier.weight(1f))
                        Text("夜间色板", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.size(8.dp))
                        ColorDots(paletteOf(theme, true), 18.dp)
                    }
                }
            }

            // 转换操作
            SectionLabel("转换")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { vm.convert(theme, AppKind.MD3, true) },
                    modifier = Modifier.weight(1.4f),
                ) { Text("转换为 MD3", fontWeight = FontWeight.Bold) }
                OutlinedButton(
                    onClick = { vm.convert(theme, AppKind.ARC, true) },
                    modifier = Modifier.weight(1f),
                ) { Text("转 ARC") }
                OutlinedButton(
                    onClick = { vm.convert(theme, AppKind.REEDEN, true) },
                    modifier = Modifier.weight(1f),
                ) { Text("转 Reeden") }
            }
            if (theme.source == AppKind.MD3) {
                NoteCard("这个主题本身就来自 MD3：转换会重新打包成标准 MD3 主题包，可用于备份、改名或把阅读样式单独拆出来。")
            }

            if (state.outcome != null && state.outcomeThemeName == theme.name) {
                SectionLabel("转换结果 · ${state.outcomeTarget?.label ?: ""}")
                ResultSection(state.outcome!!)
                if (state.outcomeTarget == AppKind.MD3) {
                    NoteCard(MD3_GUIDE, isWarning = true)
                }
            }

            // 主题信息
            SectionLabel("主题信息")
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoRow("来源软件", theme.source.label)
                    InfoRow("识别格式", theme.sourceFormat)
                    InfoRow("界面配色", "浅色 ${if (theme.light.isEmpty()) "无" else "已还原"} · 深色 ${if (theme.dark.isEmpty()) "无" else "已还原"}")
                    InfoRow("阅读样式", if (theme.reader == null || theme.reader.isEmpty()) "无" else "有（正文底色/文字/强调色${if (theme.reader.fontSize != null) " · 字号 ${theme.reader.fontSize}" else ""}）")
                    InfoRow(
                        "图片资源",
                        buildList {
                            if (theme.assets.bgLight != null || theme.assets.bgDark != null) add("背景图 日${if (theme.assets.bgLight != null) "✓" else "✗"} 夜${if (theme.assets.bgDark != null) "✓" else "✗"}")
                            if (theme.assets.panelLight != null || theme.assets.panelDark != null) add("卡片背景")
                            if (theme.assets.coverLight.isNotEmpty() || theme.assets.coverDark.isNotEmpty()) add("封面 ${theme.assets.coverLight.size + theme.assets.coverDark.size} 张")
                            if (theme.assets.navIcons.isNotEmpty()) add("导航图标 ${theme.assets.navIcons.size} 个")
                            if (theme.assets.font != null) add("字体")
                        }.joinToString(" · ").ifEmpty { "无" },
                    )
                }
            }

            if (theme.notes.isNotEmpty()) {
                SectionLabel("解析说明 / 注意事项")
                for (n in theme.notes) NoteCard("· $n")
            }

            SectionLabel("导入到 MD3 的步骤")
            NoteCard(MD3_GUIDE)
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除主题") },
            text = { Text("确定从主题库删除「${theme.name}」吗？已导出的文件不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteTheme(theme)
                    onBack()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(width = 72.dp, height = 20.dp))
        Text(value, fontSize = 12.sp, modifier = Modifier.weight(1f), lineHeight = 18.sp)
    }
}
