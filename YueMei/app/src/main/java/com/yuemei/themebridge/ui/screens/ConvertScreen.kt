package com.yuemei.themebridge.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.UiState
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.UnifiedTheme
import com.yuemei.themebridge.store.ThemeStore
import com.yuemei.themebridge.ui.components.BookshelfMock
import com.yuemei.themebridge.ui.components.NoteCard
import com.yuemei.themebridge.ui.components.ResultSection
import com.yuemei.themebridge.ui.components.SectionLabel
import com.yuemei.themebridge.ui.components.SourceBadge

private val TARGETS = listOf(
    Triple(AppKind.MD3, "MD3（推荐）", "生成 MD3 主题包 zip + 主题 JSON + 阅读样式包。颜色、背景图、卡片背景、导航图标、封面图集、字体能带上的都会带上。"),
    Triple(AppKind.ARC, "阅读 ARC", "生成日间/夜间两个 ARC 主题包 zip + 配色 JSON。ARC 的主题包是单模式的，所以分两个文件。"),
    Triple(AppKind.REEDEN, "Reeden", "生成 Reeden 的 .red 主题包（应用配色 + 日/夜背景 + 卡片背景）。Reeden 的阅读配色需在 App 里单独设置。"),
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

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        Text("美化转换", fontSize = 24.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
        Text(
            "选一套主题库里的美化，一键转成目标软件的格式。默认优先转 MD3。",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SectionLabel("① 选择要转换的主题")
        if (state.themes.isEmpty()) {
            NoteCard("主题库还是空的，先去「导入」页添加主题。")
            Button(onClick = onGoImport) { Text("去导入主题") }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                items(state.themes, key = { it.id }) { t ->
                    val isSel = t.id == selected?.id
                    Column(
                        Modifier.width(116.dp).clip(RoundedCornerShape(14.dp))
                            .border(
                                width = if (isSel) 2.dp else 1.dp,
                                color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(14.dp),
                            )
                            .clickable { selectedId = t.id }
                            .padding(6.dp),
                    ) {
                        BookshelfMock(t, false, store, Modifier.fillMaxWidth().height(104.dp), showChrome = false)
                        Spacer(Modifier.height(6.dp))
                        Text(t.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SourceBadge(t)
                            if (t.reader != null) {
                                Spacer(Modifier.size(4.dp))
                                Text("含阅读样式", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        SectionLabel("② 目标格式")
        for ((kind, title, desc) in TARGETS) {
            val isSel = target == kind
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth().clickable { target = kind },
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(18.dp).clip(CircleShape)
                            .border(2.dp, if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                            .padding(4.dp)
                    ) {
                        if (isSel) Box(Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(desc, fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (target == AppKind.MD3) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("同时生成 MD3 阅读样式包", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(
                        if (selected?.reader == null) "这套主题没有阅读页配色信息，开启后也只会生成界面主题" else "把正文背景、文字颜色、强调色打包成阅读样式 zip",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = includeReader, onCheckedChange = { includeReader = it })
            }
        }

        Button(
            onClick = { selected?.let { vm.convert(it, target, includeReader) } },
            enabled = selected != null && state.busy == null,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(
                if (selected == null) "请先导入主题" else "开始转换：${selected.name} → ${target.short}",
                fontWeight = FontWeight.Bold,
            )
        }

        val outcome = state.outcome
        if (outcome != null) {
            SectionLabel("③ 转换结果 · ${state.outcomeThemeName} → ${state.outcomeTarget?.short ?: ""}")
            ResultSection(outcome)
            if (state.outcomeTarget == AppKind.MD3) NoteCard(MD3_GUIDE, isWarning = true)
            if (state.outcomeTarget == AppKind.ARC) {
                NoteCard("ARC 导入：打开阅读 ARC → 主题管理 → 导入主题包，分别选择日间包和夜间包；配色 JSON 可在导入主题的文本框里直接粘贴。")
            }
            if (state.outcomeTarget == AppKind.REEDEN) {
                NoteCard("Reeden 导入：把 .red 文件发到手机后，点开文件选择用 Reeden 打开；或在「主题配色 → 右上角 … → 导入文件」里选择它。")
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}
