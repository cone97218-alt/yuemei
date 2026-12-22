package com.yuemei.themebridge.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.UnifiedTheme
import com.yuemei.themebridge.store.ThemeStore
import com.yuemei.themebridge.ui.components.BookshelfMock
import com.yuemei.themebridge.ui.components.SourceBadge

@Composable
fun LibraryScreen(
    themes: List<UnifiedTheme>,
    store: ThemeStore,
    onOpenTheme: (UnifiedTheme) -> Unit,
    onToggleFavorite: (UnifiedTheme) -> Unit,
    onGoImport: () -> Unit,
    modifier: Modifier = Modifier,
    hasUpdate: Boolean = false,
    updateChecking: Boolean = false,
    onCheckUpdate: () -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }

    val filters = listOf("全部", "收藏", "MD3", "ARC", "Reeden", "Readingo")
    val filtered = themes.filter { t ->
        val matchFilter = when (filter) {
            "全部" -> true
            "收藏" -> t.favorite
            else -> t.source.short == filter
        }
        val q = query.trim()
        matchFilter && (q.isEmpty() || t.name.contains(q, true) || t.author.contains(q, true) ||
            t.sourceFormat.contains(q, true) || t.tags.any { it.contains(q, true) })
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(2) }) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("阅美", fontSize = 28.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.size(8.dp))
                    Text(
                        "阅读美化转换 · 主题库", fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                    )
                    // 检查更新：有新版本时图标右上角出现红点
                    Box {
                        IconButton(onClick = onCheckUpdate, enabled = !updateChecking) {
                            Icon(
                                Icons.Default.Refresh, contentDescription = "检查更新",
                                tint = if (hasUpdate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (hasUpdate) {
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp)
                                    .size(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text("搜索主题名、作者、格式", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true, shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (f in filters) {
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f, fontSize = 12.sp) })
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "共 ${themes.size} 套主题" + if (filtered.size != themes.size) " · 当前筛选 ${filtered.size} 套" else "",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (filtered.isEmpty()) {
            item(span = { GridItemSpan(2) }) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                ) {
                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (themes.isEmpty()) "主题库还是空的" else "没有匹配的主题",
                            fontWeight = FontWeight.Bold, fontSize = 16.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (themes.isEmpty()) {
                                "把 MD3 / 阅读 ARC / Reeden 的主题包、Reeden 的 .red、或者 Readingo 的截图导入进来，这里会自动识别来源并生成预览。"
                            } else "换个关键词或筛选条件试试。",
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 19.sp,
                        )
                        if (themes.isEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = onGoImport) { Text("去导入主题") }
                        }
                    }
                }
            }
        }

        items(filtered, key = { it.id }) { theme ->
            ThemeCard(theme, store, onClick = { onOpenTheme(theme) }, onToggleFavorite = { onToggleFavorite(theme) })
        }
    }
}

@Composable
private fun ThemeCard(
    theme: UnifiedTheme,
    store: ThemeStore,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(8.dp)) {
            Box {
                BookshelfMock(theme = theme, dark = false, store = store, modifier = Modifier.fillMaxWidth().height(150.dp))
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(30.dp),
                ) {
                    Icon(
                        if (theme.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "收藏",
                        tint = if (theme.favorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                theme.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp),
            )
            Spacer(Modifier.height(4.dp))
            Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                SourceBadge(theme)
                Spacer(Modifier.size(6.dp))
                Text(
                    theme.sourceFormat.substringBefore(" (") + if (theme.reader != null) " · 含阅读样式" else "",
                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
