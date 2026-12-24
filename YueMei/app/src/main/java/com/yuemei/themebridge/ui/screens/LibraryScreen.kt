package com.yuemei.themebridge.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.model.UnifiedTheme
import com.yuemei.themebridge.store.ThemeStore
import com.yuemei.themebridge.ui.components.BookshelfMock
import com.yuemei.themebridge.ui.components.Caption
import com.yuemei.themebridge.ui.components.PillChip
import com.yuemei.themebridge.ui.components.PrimaryButton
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
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(2) }) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("主题库", fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "共 ${themes.size} 套" + if (filtered.size != themes.size) " · 筛选出 ${filtered.size} 套" else "",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // 导入入口：点加号进入导入页
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                        IconButton(onClick = onGoImport, modifier = Modifier.size(44.dp)) {
                            Icon(
                                Icons.Default.Add, contentDescription = "导入",
                                tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    // 检查更新：有新版本时图标右上角出现红点
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    ) {
                        Box {
                            IconButton(onClick = onCheckUpdate, enabled = !updateChecking, modifier = Modifier.size(44.dp)) {
                                Icon(
                                    Icons.Default.Refresh, contentDescription = "检查更新",
                                    tint = if (hasUpdate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            if (hasUpdate) {
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp)
                                        .size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                SearchField(query = query, onQueryChange = { query = it })
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (f in filters) {
                        PillChip(label = f, selected = filter == f, onClick = { filter = f })
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }

        if (filtered.isEmpty()) {
            item(span = { GridItemSpan(2) }) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 48.dp, bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (themes.isEmpty()) Icons.Default.Star else Icons.Default.Search,
                            contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (themes.isEmpty()) "还没有主题" else "没有匹配的主题",
                        fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Caption(if (themes.isEmpty()) "导入主题包或截图" else "换个关键词或筛选条件试试")
                    if (themes.isEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        PrimaryButton(text = "导入主题", onClick = onGoImport, modifier = Modifier.fillMaxWidth(0.55f))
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
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Search, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(8.dp))
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text("搜索主题、作者", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f))
                        }
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { onQueryChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Close, contentDescription = "清除", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                }
            }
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
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(8.dp)) {
            Box {
                BookshelfMock(theme = theme, dark = false, store = store, modifier = Modifier.fillMaxWidth().height(156.dp))
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp)
                        .clip(CircleShape).background(Color.Black.copy(alpha = 0.26f))
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (theme.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "收藏",
                        tint = if (theme.favorite) Color(0xFFFF6B6B) else Color.White,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                theme.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(5.dp))
            Row(
                Modifier.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SourceBadge(theme)
                if (theme.reader != null && !theme.reader!!.isEmpty()) {
                    Spacer(Modifier.size(6.dp))
                    Text(
                        "含阅读样式", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, softWrap = false,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}
