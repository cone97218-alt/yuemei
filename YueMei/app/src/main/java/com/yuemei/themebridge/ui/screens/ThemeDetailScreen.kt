package com.yuemei.themebridge.ui.screens

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.InspectSummary
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.engine.JsThemeEngine
import com.yuemei.themebridge.format.ColorUtils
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
import com.yuemei.themebridge.ui.components.PhoneFrame
import com.yuemei.themebridge.ui.components.PrimaryButton
import com.yuemei.themebridge.ui.components.ReaderMock
import com.yuemei.themebridge.ui.components.ResultSection
import com.yuemei.themebridge.ui.components.SectionHeader
import com.yuemei.themebridge.ui.components.SegmentedControl
import com.yuemei.themebridge.ui.components.SourceBadge
import com.yuemei.themebridge.ui.components.TonalButton
import com.yuemei.themebridge.ui.components.ToggleRow
import com.yuemei.themebridge.ui.components.paletteOf

private val MD3_STEPS = listOf(
    "主题：点「保存主题包」→ 打开 MD3 → 主题管理 → 导入主题",
    "文字排版：点「导入到 MD3」→ 阅读页 → 主题 里选用",
    "自定义配色需 Android 12+",
)

@Composable
fun ThemeDetailScreen(
    theme: UnifiedTheme,
    store: ThemeStore,
    state: UiState,
    vm: AppViewModel,
    onBack: () -> Unit,
    onEdit: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var dark by remember(theme.id) { mutableStateOf(false) }
    var previewKind by remember(theme.id) { mutableStateOf("shelf") }
    var confirmDelete by remember(theme.id) { mutableStateOf(false) }

    val md3Bundled = theme.hasMd3Packages()
    val hasMd3Theme = theme.md3ThemePkg != null
    val hasMd3Layout = theme.md3LayoutPkg != null
    var md3Tab by remember(theme.id) { mutableStateOf(if (hasMd3Layout && !hasMd3Theme) "layout" else "theme") }
    val activeMd3Tab = when {
        md3Tab == "theme" && hasMd3Theme -> "theme"
        md3Tab == "layout" && hasMd3Layout -> "layout"
        hasMd3Theme -> "theme"
        else -> "layout"
    }

    var hfTarget by remember(theme.id) { mutableStateOf(if (theme.source == AppKind.MD3) AppKind.ARC else AppKind.MD3) }
    var hfMode by remember(theme.id) { mutableStateOf("config") }
    var hfScheme by remember(theme.id) { mutableStateOf("auto") }
    var hfKey by remember(theme.id) { mutableStateOf("") }
    var hfHighlights by remember(theme.id) { mutableStateOf(true) }
    var hfFonts by remember(theme.id) { mutableStateOf(false) }
    var progressSvg by remember(theme.id) { mutableStateOf("") }
    var progressName by remember(theme.id) { mutableStateOf("") }

    val svgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "progress.svg"
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                if (text.contains("<svg", ignoreCase = true)) {
                    progressSvg = text
                    progressName = name
                } else vm.toast("请选择 SVG 文件")
            }
        }
    }

    fun buildOptions(): JsThemeEngine.Options {
        val isKey = hfKey.trim().length > 32
        return JsThemeEngine.Options(
            layoutMode = if (hfTarget == AppKind.ARC) hfMode else "config",
            templateScheme = hfScheme,
            includeHighlights = hfHighlights,
            exportFonts = hfFonts,
            password = if (!isKey) hfKey.trim() else "",
            redKey = if (isKey) hfKey.trim() else "",
            progressSvg = if (hfTarget == AppKind.ARC && hfMode == "template") progressSvg else "",
            progressName = if (hfTarget == AppKind.ARC && hfMode == "template") progressName else "",
        )
    }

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
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "编辑", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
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
            // 预览 + MD3 导入
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (md3Bundled) {
                            val tabs = buildList {
                                if (hasMd3Theme) add("theme" to "主题")
                                if (hasMd3Layout) add("layout" to "文字排版")
                            }
                            SegmentedControl(tabs, activeMd3Tab, onSelect = { md3Tab = it })
                        } else {
                            SegmentedControl(listOf("shelf" to "书架", "reader" to "阅读"), previewKind, onSelect = { previewKind = it })
                        }
                        Spacer(Modifier.weight(1f))
                        SegmentedControl(listOf("light" to "日间", "dark" to "夜间"), if (dark) "dark" else "light", onSelect = { dark = it == "dark" })
                    }
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        PhoneFrame(
                            modifier = Modifier.height(390.dp).aspectRatio(0.5f),
                            dark = dark,
                        ) {
                            val showShelf = if (md3Bundled) activeMd3Tab == "theme" else previewKind == "shelf"
                            if (showShelf) {
                                BookshelfMock(theme, dark, store, Modifier.fillMaxSize(), showChrome = true, cornerRadius = 0.dp)
                            } else {
                                ReaderMock(theme, dark, store, Modifier.fillMaxSize(), cornerRadius = 0.dp)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Caption("日间")
                        Spacer(Modifier.width(6.dp))
                        ColorDots(paletteOf(theme, false), 14.dp)
                        Spacer(Modifier.weight(1f))
                        Caption("夜间")
                        Spacer(Modifier.width(6.dp))
                        ColorDots(paletteOf(theme, true), 14.dp)
                    }

                    if (md3Bundled) {
                        Spacer(Modifier.height(12.dp))
                        if (activeMd3Tab == "theme") {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                PrimaryButton(
                                    text = "保存主题包",
                                    onClick = { vm.exportMd3ThemePackage(theme) },
                                    enabled = state.busy == null,
                                    modifier = Modifier.weight(1.5f),
                                    height = 42.dp,
                                )
                                GhostButton(
                                    text = "打开 MD3",
                                    onClick = { vm.openMd3() },
                                    modifier = Modifier.weight(1f),
                                    height = 42.dp,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Caption("保存到 下载/阅美，在 MD3 主题管理里选它导入", modifier = Modifier.padding(horizontal = 4.dp))
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                PrimaryButton(
                                    text = "导入到 MD3",
                                    onClick = { vm.importMd3LayoutToMd3(theme) },
                                    enabled = state.busy == null,
                                    modifier = Modifier.weight(1.5f),
                                    height = 42.dp,
                                )
                                GhostButton(
                                    text = "打开 MD3",
                                    onClick = { vm.openMd3() },
                                    modifier = Modifier.weight(1f),
                                    height = 42.dp,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Caption("一键导入 MD3 阅读页的主题列表", modifier = Modifier.padding(horizontal = 4.dp))
                        }
                        if (!hasMd3Theme || !hasMd3Layout) {
                            Spacer(Modifier.height(6.dp))
                            GhostButton(
                                text = if (hasMd3Theme) "合并阅读排版包" else "合并应用主题包",
                                onClick = { vm.openMd3Merge(theme) },
                                enabled = state.busy == null,
                                modifier = Modifier.fillMaxWidth(),
                                height = 36.dp,
                            )
                        }
                    }
                }
            }

            // 转换
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("转换")
                    val targets = listOf(AppKind.MD3, AppKind.ARC, AppKind.REEDEN, AppKind.READINGO).filter { it != theme.source }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        for (k in targets) {
                            val selected = hfTarget == k
                            if (selected) {
                                PrimaryButton(
                                    text = k.short, onClick = { hfTarget = k },
                                    enabled = state.busy == null, modifier = Modifier.weight(1f), height = 40.dp,
                                )
                            } else {
                                GhostButton(
                                    text = k.short, onClick = { hfTarget = k },
                                    enabled = state.busy == null, modifier = Modifier.weight(1f), height = 40.dp,
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        GhostButton(
                            text = "检查",
                            onClick = { vm.inspectTheme(theme, buildOptions()) },
                            enabled = state.busy == null,
                            modifier = Modifier.weight(1f),
                            height = 42.dp,
                        )
                        PrimaryButton(
                            text = "转换为 ${hfTarget.short}",
                            onClick = { vm.convertHighFidelity(theme, hfTarget, buildOptions()) },
                            enabled = state.busy == null,
                            modifier = Modifier.weight(1.6f),
                            height = 42.dp,
                        )
                    }
                    if (hfTarget == AppKind.MD3) {
                        Caption("会同时生成 MD3 应用主题与阅读排版，合并成一个条目")
                    }
                    state.inspect?.let { ins ->
                        InspectCard(ins, onClear = { vm.clearInspect() })
                    }
                    CollapsibleCard("选项") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (hfTarget == AppKind.ARC) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Caption("模式", modifier = Modifier.width(40.dp))
                                    SegmentedControl(listOf("config" to "排版", "template" to "模板"), hfMode, onSelect = { hfMode = it })
                                }
                                if (hfMode == "template") {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Caption("配色", modifier = Modifier.width(40.dp))
                                        SegmentedControl(listOf("auto" to "自动", "light" to "浅", "dark" to "深"), hfScheme, onSelect = { hfScheme = it })
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Caption("进度条", modifier = Modifier.width(46.dp))
                                        GhostButton(
                                            text = if (progressName.isBlank()) "选择 SVG" else progressName.take(14),
                                            onClick = { svgPicker.launch(arrayOf("*/*")) },
                                            enabled = state.busy == null,
                                            modifier = Modifier.weight(1f),
                                            height = 34.dp,
                                        )
                                        if (progressName.isNotBlank()) {
                                            Spacer(Modifier.width(6.dp))
                                            GhostButton(
                                                text = "清除",
                                                onClick = { progressSvg = ""; progressName = "" },
                                                height = 34.dp,
                                            )
                                        }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                ToggleRow("保留高亮", hfHighlights, Modifier.weight(1f)) { hfHighlights = it }
                                ToggleRow("导出字体", hfFonts, Modifier.weight(1f)) { hfFonts = it }
                            }
                            OutlinedTextField(
                                value = hfKey,
                                onValueChange = { hfKey = it },
                                label = { Text("密码 / redKey（加密包才需要）", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            // 发送到 MD3（非 MD3 包条目）
            if (!md3Bundled) {
                SectionHeader("发送到 MD3")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TonalButton(
                        text = "导入阅读样式",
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
            }

            if (state.outcome != null && state.outcomeThemeName == theme.name) {
                SectionHeader("转换结果")
                ResultSection(state.outcome!!)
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
                    InfoRow("阅读") {
                        val r = theme.reader
                        Text(
                            if (r == null || r.isEmpty()) "无" else buildString {
                                append("有")
                                r.fontSize?.let { append(" · 字号 $it") }
                                if (r.light.bgImage != null || r.dark.bgImage != null) append(" · 背景图")
                            },
                            fontSize = 12.sp,
                        )
                    }
                    InfoRow("图片") {
                        Text(
                            buildList {
                                if (theme.assets.bgLight != null || theme.assets.bgDark != null) add("背景")
                                if (theme.assets.panelLight != null || theme.assets.panelDark != null) add("卡片")
                                if (theme.assets.coverLight.isNotEmpty() || theme.assets.coverDark.isNotEmpty()) {
                                    add("封面 ${theme.assets.coverLight.size + theme.assets.coverDark.size}")
                                }
                                if (theme.assets.navIcons.isNotEmpty()) add("图标 ${theme.assets.navIcons.size}")
                                if (theme.assets.font != null) add("字体")
                            }.joinToString(" · ").ifEmpty { "无" },
                            fontSize = 12.sp, lineHeight = 18.sp,
                        )
                    }
                    if (theme.notes.any { it.contains("图片资源区") || it.contains("手动映射") }) {
                        GhostButton(
                            text = "图片映射",
                            onClick = { vm.openRedMapping(theme) },
                            modifier = Modifier.fillMaxWidth(),
                            height = 36.dp,
                        )
                    }
                }
            }

            if (theme.notes.isNotEmpty()) {
                CollapsibleCard("解析说明") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (n in theme.notes) HintLine(n)
                    }
                }
            }
            CollapsibleCard("导入到 MD3") {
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
            text = { Text("删除「${theme.name}」？") },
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

    val merge = state.md3Merge
    if (merge != null) {
        AlertDialog(
            onDismissRequest = { vm.closeMd3Merge() },
            title = { Text("合并 MD3 包") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("选一个条目合并进「${merge.themeName}」", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    for ((id, label) in merge.candidates) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { vm.mergeMd3(id) },
                        ) {
                            Text(
                                label, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.closeMd3Merge() }) { Text("取消") } },
        )
    }
}

@Composable
private fun InspectCard(ins: InspectSummary, onClear: () -> Unit) {
    val colors = ins.colors.mapNotNull { (_, hex) -> ColorUtils.parse(hex)?.let { Color(it) } }
    val bitmap = remember(ins.previewBase64) {
        ins.previewBase64?.let { b64 ->
            runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()?.let { bytes ->
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOf(ins.format, ins.name).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onClear) { Text("收起", fontSize = 11.sp) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(54.dp).clip(RoundedCornerShape(8.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (colors.isNotEmpty()) ColorDots(colors, 14.dp)
                    if (ins.details.isNotEmpty()) Caption(ins.details.joinToString(" · "))
                }
            }
            if (ins.warnings.isNotEmpty()) {
                Text(
                    ins.warnings.joinToString("；"),
                    fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(52.dp),
        )
        Column(Modifier.weight(1f)) { value() }
    }
}
