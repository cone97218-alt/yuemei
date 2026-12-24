package com.yuemei.themebridge.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.HighlightToolState
import com.yuemei.themebridge.TemplateDraftState
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.ui.components.Caption
import com.yuemei.themebridge.ui.components.CollapsibleCard
import com.yuemei.themebridge.ui.components.GhostButton
import com.yuemei.themebridge.ui.components.PillChip
import com.yuemei.themebridge.ui.components.PrimaryButton
import com.yuemei.themebridge.ui.components.ResultSection
import com.yuemei.themebridge.ui.components.ScreenTitle
import com.yuemei.themebridge.ui.components.SectionHeader
import com.yuemei.themebridge.ui.components.SegmentedControl
import com.yuemei.themebridge.ui.components.ToggleRow
import java.io.ByteArrayOutputStream

private fun readUri(context: Context, uri: Uri): Pair<String, ByteArray> {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val bos = ByteArrayOutputStream()
        input.copyTo(bos)
        bos.toByteArray()
    } ?: ByteArray(0)
    return name to bytes
}

@Composable
fun ToolsScreen(state: UiState, vm: AppViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var layoutPick by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var rulePick by remember { mutableStateOf<List<Pair<String, ByteArray>>>(emptyList()) }

    val rulePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val files = uris.mapNotNull { u -> runCatching { readUri(context, u) }.getOrNull() }
            rulePick = files
            vm.parseHighlightRules(files, layoutPick)
        }
    }
    val layoutPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { readUri(context, uri) }.getOrNull()?.let { picked ->
                layoutPick = picked
                if (rulePick.isNotEmpty()) vm.parseHighlightRules(rulePick, picked)
            }
        }
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(2.dp))
        ScreenTitle("工具")

        // 高亮规则
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader("高亮规则")
                if (state.highlightTool == null) Caption("支持 Reeden 主题与规则 JSON")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    PrimaryButton(
                        text = if (rulePick.isEmpty()) "选择规则" else "重选规则",
                        onClick = { rulePicker.launch(arrayOf("*/*")) },
                        enabled = state.busy == null,
                        modifier = Modifier.weight(1f),
                        height = 38.dp,
                    )
                    GhostButton(
                        text = layoutPick?.first?.let { "已选排版" } ?: "排版包",
                        onClick = { layoutPicker.launch(arrayOf("*/*")) },
                        enabled = state.busy == null,
                        modifier = Modifier.weight(1f),
                        height = 38.dp,
                    )
                    if (state.highlightTool != null) {
                        GhostButton(
                            text = "清除",
                            onClick = { layoutPick = null; rulePick = emptyList(); vm.clearHighlightTool() },
                            height = 38.dp,
                        )
                    }
                }
                if (layoutPick != null) {
                    Caption("排版：${layoutPick!!.first}")
                }
                state.highlightTool?.let { tool ->
                    HighlightEditor(tool, vm)
                }
            }
        }

        // 模板工坊
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader("模板工坊")
                val draft = state.templateDraft
                if (draft == null) {
                    ThemePicker(state, vm)
                } else {
                    TemplateEditor(draft, vm)
                }
            }
        }

        if (state.toolOutcome != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionHeader("导出结果", modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.clearToolOutcome() }) {
                    Text("清除", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            ResultSection(state.toolOutcome)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HighlightEditor(tool: HighlightToolState, vm: AppViewModel) {
    if (tool.parsing) {
        Caption("解析中…")
        return
    }
    Caption("规则：${tool.ruleFileNames.joinToString("、")}")
    if (tool.items.isEmpty()) {
        Caption(if (tool.warnings.isNotEmpty()) tool.warnings.joinToString("；") else "没有可转换的规则")
        return
    }
    val selectedCount = tool.items.count { it.selected }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Caption("已选 $selectedCount / ${tool.items.size}", modifier = Modifier.weight(1f))
        TextButton(onClick = { vm.selectAllHighlights(true) }) { Text("全选", fontSize = 12.sp) }
        TextButton(onClick = { vm.selectAllHighlights(false) }) { Text("全不选", fontSize = 12.sp) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (item in tool.items) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = item.selected,
                        onCheckedChange = { vm.toggleHighlightItem(item.key) },
                        enabled = item.canEnable,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.name.ifBlank { item.pattern.take(24) },
                            fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            item.pattern,
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (item.inlineFallback) {
                        Caption("行内", modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
    }
    OutlinedTextField(
        value = tool.groupName,
        onValueChange = { vm.updateHighlightTool(groupName = it) },
        label = { Text("组名", fontSize = 11.sp) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    SegmentedControl(
        listOf("json" to "规则组", "txt" to "文本", "zip" to "MD3包", "archive" to "Archive包"),
        tool.exportMode, onSelect = { vm.updateHighlightTool(exportMode = it) })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ToggleRow("启用所选", tool.enableSelected, Modifier.weight(1f)) { vm.updateHighlightTool(enableSelected = it) }
        if (tool.exportMode == "zip" || tool.exportMode == "archive") {
            ToggleRow("同步标题", tool.syncTitleAlignment, Modifier.weight(1f)) { vm.updateHighlightTool(syncTitleAlignment = it) }
        }
    }
    PrimaryButton(
        text = "导出",
        onClick = { vm.exportHighlights() },
        enabled = selectedCount > 0 && tool.groupName.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
        height = 40.dp,
    )
    if (tool.warnings.isNotEmpty()) Caption(tool.warnings.joinToString("；"))
}

@Composable
private fun ThemePicker(state: UiState, vm: AppViewModel) {
    var pickedId by remember { mutableStateOf(state.themes.firstOrNull()?.id) }
    if (state.themes.isEmpty()) {
        Caption("主题库为空")
        return
    }
    val picked = state.themes.firstOrNull { it.id == pickedId } ?: state.themes.first()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (t in state.themes) {
                PillChip(t.name, selected = t.id == picked.id, onClick = { pickedId = t.id })
            }
        }
        PrimaryButton(
            text = "生成模板",
            onClick = { vm.generateTemplateDraft(picked) },
            enabled = state.busy == null,
            modifier = Modifier.fillMaxWidth(),
            height = 40.dp,
        )
    }
}

@Composable
private fun TemplateEditor(draft: TemplateDraftState, vm: AppViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption("主题：${draft.themeName}", modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.clearTemplateDraft() }) { Text("关闭", fontSize = 12.sp) }
        }
        OutlinedTextField(
            value = draft.name,
            onValueChange = { vm.updateTemplateDraft(name = it) },
            label = { Text("模板名", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = draft.description,
            onValueChange = { vm.updateTemplateDraft(description = it) },
            label = { Text("描述", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = draft.css,
            onValueChange = { vm.updateTemplateDraft(css = it) },
            label = { Text("CSS", fontSize = 11.sp) },
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
            minLines = 8,
            maxLines = 14,
            modifier = Modifier.fillMaxWidth(),
        )
        CollapsibleCard("页面 HTML") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = draft.firstPageHtml,
                    onValueChange = { vm.updateTemplateDraft(firstPageHtml = it) },
                    label = { Text("首页 HTML", fontSize = 11.sp) },
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.otherPageHtml,
                    onValueChange = { vm.updateTemplateDraft(otherPageHtml = it) },
                    label = { Text("正文 HTML", fontSize = 11.sp) },
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        PrimaryButton(
            text = "保存导出",
            onClick = { vm.saveTemplateDraft() },
            modifier = Modifier.fillMaxWidth(),
            height = 40.dp,
        )
    }
}
