package com.yuemei.themebridge.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import com.yuemei.themebridge.ui.components.HintLine
import com.yuemei.themebridge.ui.components.PrimaryButton
import com.yuemei.themebridge.ui.components.ResultSection
import com.yuemei.themebridge.ui.components.ScreenTitle
import com.yuemei.themebridge.ui.components.SectionHeader

private data class Target(val kind: AppKind, val title: String, val sub: String, val hint: String)

private val TARGETS = listOf(
    Target(AppKind.MD3, "MD3", "推荐", "主题包 + 主题 JSON + 阅读样式包"),
    Target(AppKind.ARC, "ARC", "日间 + 夜间", "日间 / 夜间两个主题包 + 配色 JSON"),
    Target(AppKind.REEDEN, "Reeden", ".red 包", "应用配色 + 背景图 + 阅读配色"),
)

@Composable
fun ConvertScreen(
    state: UiState,
    store: ThemeStore,
    vm: AppViewModel,
    onGoImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedId by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf(AppKind.MD3) }
    var includeReader by remember { mutableStateOf(true) }
    val selected = state.themes.firstOrNull { it.id == selectedId } ?: state.themes.firstOrNull()
    val hasReader = selected?.reader?.isEmpty() == false
    val targetInfo = TARGETS.first { it.kind == target }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(2.dp))
        ScreenTitle("转换")

        SectionHeader("选择主题")
        if (state.themes.isEmpty()) {
            AppCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("主题库是空的", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Caption("先导入一套主题，再回来转换")
                    PrimaryButton(text = "去导入", onClick = onGoImport, modifier = Modifier.fillMaxWidth())
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                items(state.themes, key = { it.id }) { t ->
                    ThemeThumb(
                        theme = t,
                        store = store,
                        selected = t.id == selected?.id,
                        onClick = { selectedId = t.id },
                    )
                }
            }
        }

        SectionHeader("目标格式")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            for (t in TARGETS) {
                val isSel = target == t.kind
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        if (isSel) 1.5.dp else 1.dp,
                        if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    ),
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { target = t.kind },
                ) {
                    Column(
                        Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            t.title, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1, softWrap = false,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            t.sub, fontSize = 10.sp,
                            color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        Caption(targetInfo.hint, modifier = Modifier.padding(horizontal = 4.dp))

        if (target == AppKind.MD3) {
            AppCard(padding = PaddingValues(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("同时生成阅读样式包", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Caption(if (hasReader) "正文配色与排版" else "此主题没有阅读样式")
                    }
                    Switch(checked = includeReader && hasReader, onCheckedChange = { includeReader = it }, enabled = hasReader)
                }
            }
        }

        PrimaryButton(
            text = when {
                selected == null -> "请先导入主题"
                else -> "转换为 ${targetInfo.title}"
            },
            onClick = { selected?.let { vm.convert(it, target, includeReader) } },
            enabled = selected != null && state.busy == null,
            modifier = Modifier.fillMaxWidth(),
            height = 50.dp,
        )

        val outcome = state.outcome
        if (outcome != null) {
            SectionHeader("转换结果 · ${state.outcomeThemeName}")
            ResultSection(outcome)
            val steps = when (state.outcomeTarget) {
                AppKind.MD3 -> MD3_STEPS
                AppKind.ARC -> listOf(
                    "主题管理 → 导入主题包，分别导入日间包与夜间包",
                    "配色 JSON 可粘贴到导入主题的文本框",
                )
                AppKind.REEDEN -> listOf(
                    "把 .red 发到手机，点开选择用 Reeden 打开",
                    "或在「主题配色 → 右上角 … → 导入文件」里选择",
                )
                else -> emptyList()
            }
            if (steps.isNotEmpty()) {
                CollapsibleCard("导入方法") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (s in steps) HintLine(s)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ThemeThumb(
    theme: UnifiedTheme,
    store: ThemeStore,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier.width(104.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color.Transparent,
            border = BorderStroke(
                if (selected) 2.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(Modifier.padding(if (selected) 2.dp else 3.dp)) {
                BookshelfMock(
                    theme = theme, dark = false, store = store,
                    modifier = Modifier.fillMaxWidth().height(92.dp),
                    showChrome = false,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            theme.name, fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}
