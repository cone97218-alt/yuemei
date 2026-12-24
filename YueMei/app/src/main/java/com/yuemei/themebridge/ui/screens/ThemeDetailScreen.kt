package com.yuemei.themebridge.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.UnifiedTheme
import com.yuemei.themebridge.store.ThemeStore
import com.yuemei.themebridge.ui.components.AppCard
import com.yuemei.themebridge.ui.components.BookshelfMock
import com.yuemei.themebridge.ui.components.Caption
import com.yuemei.themebridge.ui.components.CollapsibleCard
import com.yuemei.themebridge.ui.components.ColorDots
import com.yuemei.themebridge.ui.components.GhostButton
import com.yuemei.themebridge.ui.components.HintLine
import com.yuemei.themebridge.ui.components.PrimaryButton
import com.yuemei.themebridge.ui.components.ReaderMock
import com.yuemei.themebridge.ui.components.ResultSection
import com.yuemei.themebridge.ui.components.SectionHeader
import com.yuemei.themebridge.ui.components.SegmentedControl
import com.yuemei.themebridge.ui.components.SourceBadge
import com.yuemei.themebridge.ui.components.TonalButton
import com.yuemei.themebridge.ui.components.paletteOf

/** 导入 MD3 的简短步骤（主题详情与转换页共用）。 */
val MD3_STEPS = listOf(
    "完整主题包：在转换结果里点「保存」存到手机，打开 MD3 →「我的」→ 主题设置 → 主题管理 → 导入主题，选中刚保存的 zip",
    "阅读样式：直接点上面的「一键导入阅读样式」，导入后到阅读页 →「主题」列表里选用",
    "自定义配色需要 Android 12 及以上",
)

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
    var previewKind by remember(theme.id) { mutableStateOf("shelf") }
    var confirmDelete by remember(theme.id) { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") }
            Text(
                theme.name, fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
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
            // 预览
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SegmentedControl(
                            options = listOf("shelf" to "书架", "reader" to "阅读"),
                            selected = previewKind,
                            onSelect = { previewKind = it },
                        )
                        Spacer(Modifier.weight(1f))
                        SegmentedControl(
                            options = listOf("light" to "日间", "dark" to "夜间"),
                            selected = if (dark) "dark" else "light",
                            onSelect = { dark = it == "dark" },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (previewKind == "shelf") {
                        BookshelfMock(theme, dark, store, Modifier.fillMaxWidth().height(300.dp))
                    } else {
                        ReaderMock(theme, dark, store, Modifier.fillMaxWidth().height(300.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Caption("日间")
                        Spacer(Modifier.width(6.dp))
                        ColorDots(paletteOf(theme, false), 15.dp)
                        Spacer(Modifier.weight(1f))
                        Caption("夜间")
                        Spacer(Modifier.width(6.dp))
                        ColorDots(paletteOf(theme, true), 15.dp)
                    }
                }
            }

            // 转换操作：三个按钮等宽、单行文字
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                PrimaryButton(
                    text = "转 MD3",
                    onClick = { vm.convert(theme, AppKind.MD3, true) },
                    enabled = state.busy == null,
                    modifier = Modifier.weight(1f),
                )
                GhostButton(
                    text = "转 ARC",
                    onClick = { vm.convert(theme, AppKind.ARC, true) },
                    enabled = state.busy == null,
                    modifier = Modifier.weight(1f),
                )
                GhostButton(
                    text = "转 Reeden",
                    onClick = { vm.convert(theme, AppKind.REEDEN, true) },
                    enabled = state.busy == null,
                    modifier = Modifier.weight(1f),
                )
            }

            var hfTarget by remember(theme.id) { mutableStateOf(if (theme.source == AppKind.MD3) AppKind.ARC else AppKind.MD3) }
            var hfKey by remember(theme.id) { mutableStateOf("") }
            CollapsibleCard("高精度转换（高亮规则 / 阅读模板 / 加密包）") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Caption("使用内置成熟转换引擎处理原导入包，保留内置快速转换难以迁移的高亮规则、页面装饰、Archive 阅读模板与字体等资源（产物可保存/分享，并自动入库首个主题包）。")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        for (k in listOf(AppKind.MD3, AppKind.ARC, AppKind.REEDEN, AppKind.READINGO)) {
                            val selected = hfTarget == k
                            if (selected) {
                                PrimaryButton(text = k.short, onClick = { hfTarget = k }, modifier = Modifier.weight(1f), height = 38.dp)
                            } else {
                                GhostButton(text = k.short, onClick = { hfTarget = k }, modifier = Modifier.weight(1f), height = 38.dp)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = hfKey, onValueChange = { hfKey = it },
                        label = { Text("密码 / redKey（仅加密包需要）", fontSize = 11.sp) },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    PrimaryButton(
                        text = "高精度转换为 ${hfTarget.short}",
                        onClick = {
                            val isKey = hfKey.length > 32
                            vm.convertHighFidelity(theme, hfTarget, redKey = if (isKey) hfKey.trim() else "", password = if (!isKey) hfKey else "")
                        },
                        enabled = state.busy == null,
                        modifier = Modifier.fillMaxWidth(), height = 42.dp,
                    )
                }
            }

            // 发送到 MD3：阅读样式可以直接送进 MD3 的阅读主题列表
            SectionHeader("发送到 MD3")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TonalButton(
                    text = "一键导入阅读样式",
                    onClick = { vm.importReadStyleToMd3(theme) },
                    enabled = theme.reader?.isEmpty() == false,
                    modifier = Modifier.weight(1.3f),
                    height = 42.dp,
                )
                GhostButton(
                    text = "打开 MD3",
                    onClick = { vm.openMd3() },
                    modifier = Modifier.weight(1f),
                    height = 42.dp,
                )
            }
            Caption(
                if (theme.reader?.isEmpty() == false) {
                    "阅读样式会直接送进 MD3 的阅读主题列表；完整主题包（背景图、毛玻璃、封面、底栏图标）需「转 MD3」后保存，再到 MD3 主题管理导入"
                } else {
                    "这个主题没有阅读样式；完整主题包需「转 MD3」后保存，再到 MD3 主题管理导入"
                }
            )

            if (state.outcome != null && state.outcomeThemeName == theme.name) {
                SectionHeader("转换结果 · ${state.outcomeTarget?.short ?: ""}")
                ResultSection(state.outcome!!)
                if (state.outcomeTarget != null) {
                    HintLine("转换结果已存入主题库，可在主题库里继续预览、再次转换或发送到 MD3")
                }
            }

            // 主题信息
            SectionHeader("主题信息")
            AppCard {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    InfoRow("来源") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SourceBadge(theme)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                theme.sourceFormat, fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    InfoRow("阅读样式") {
                        val r = theme.reader
                        Text(
                            if (r == null || r.isEmpty()) "无" else buildString {
                                append("有")
                                r.fontSize?.let { append(" · 字号 $it") }
                                if (r.light.bgImage != null || r.dark.bgImage != null) append(" · 带背景图")
                            },
                            fontSize = 12.sp,
                        )
                    }
                    InfoRow("图片资源") {
                        Text(
                            buildList {
                                if (theme.assets.bgLight != null || theme.assets.bgDark != null) add("背景图")
                                if (theme.assets.panelLight != null || theme.assets.panelDark != null) add("卡片背景")
                                if (theme.assets.coverLight.isNotEmpty() || theme.assets.coverDark.isNotEmpty()) {
                                    add("封面 ${theme.assets.coverLight.size + theme.assets.coverDark.size} 张")
                                }
                                if (theme.assets.navIcons.isNotEmpty()) add("导航图标 ${theme.assets.navIcons.size} 个")
                                if (theme.assets.font != null) add("字体")
                            }.joinToString(" · ").ifEmpty { "无" },
                            fontSize = 12.sp, lineHeight = 18.sp,
                        )
                    }
                }
            }

            if (theme.notes.isNotEmpty()) {
                CollapsibleCard("解析说明（${theme.notes.size}）") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (n in theme.notes) HintLine(n)
                    }
                }
            }

            CollapsibleCard("导入到 MD3 的步骤") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in MD3_STEPS) HintLine(s)
                }
            }
            Spacer(Modifier.height(12.dp))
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
private fun InfoRow(label: String, value: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(64.dp),
        )
        Column(Modifier.weight(1f)) { value() }
    }
}
