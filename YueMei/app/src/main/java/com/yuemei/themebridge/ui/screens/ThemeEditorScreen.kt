package com.yuemei.themebridge.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.AppViewModel
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderStyle
import com.yuemei.themebridge.model.UnifiedTheme
import com.yuemei.themebridge.store.ThemeStore
import com.yuemei.themebridge.ui.components.BookshelfMock
import com.yuemei.themebridge.ui.components.ColorEditRow
import com.yuemei.themebridge.ui.components.PrimaryButton
import com.yuemei.themebridge.ui.components.PhoneFrame
import com.yuemei.themebridge.ui.components.ReaderMock
import com.yuemei.themebridge.ui.components.SegmentedControl
import com.yuemei.themebridge.ui.components.SliderRow
import com.yuemei.themebridge.ui.components.ToggleRow

@Composable
fun ThemeEditorScreen(
    theme: UnifiedTheme,
    store: ThemeStore,
    vm: AppViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by remember(theme.id) { mutableStateOf(theme) }
    var section by remember(theme.id) { mutableStateOf("color") }
    var dark by remember(theme.id) { mutableStateOf(false) }
    var preview by remember(theme.id) { mutableStateOf("shelf") }

    fun editMode(isDark: Boolean, block: (ModeColors) -> ModeColors) {
        draft = if (isDark) draft.copy(dark = block(draft.dark)) else draft.copy(light = block(draft.light))
    }

    fun editReader(block: (ReaderStyle) -> ReaderStyle) {
        draft = draft.copy(reader = block(draft.reader ?: ReaderStyle()))
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") }
            Text("编辑主题", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.weight(1f))
            PrimaryButton(
                text = "保存",
                onClick = { vm.saveEditedTheme(draft); onBack() },
                height = 36.dp,
            )
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SegmentedControl(listOf("shelf" to "书架", "reader" to "阅读"), preview, onSelect = { preview = it })
                        Spacer(Modifier.weight(1f))
                        SegmentedControl(listOf("light" to "日间", "dark" to "夜间"), if (dark) "dark" else "light", onSelect = { dark = it == "dark" })
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        PhoneFrame(modifier = Modifier.height(330.dp).aspectRatio(0.5f), dark = dark) {
                            if (preview == "shelf") {
                                BookshelfMock(draft, dark, store, Modifier.fillMaxSize(), showChrome = true, cornerRadius = 0.dp)
                            } else {
                                ReaderMock(draft, dark, store, Modifier.fillMaxSize(), cornerRadius = 0.dp)
                            }
                        }
                    }
                }
            }

            SegmentedControl(
                listOf("color" to "配色", "reader" to "阅读", "look" to "外观"),
                section,
                { section = it },
            )

            when (section) {
                "color" -> {
                    val isDark = dark
                    val mode = if (isDark) draft.dark else draft.light
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            ColorEditRow("主色", mode.primary) { editMode(isDark) { m -> m.copy(primary = it.ifBlank { null }) } }
                            ColorEditRow("背景", mode.background) { editMode(isDark) { m -> m.copy(background = it.ifBlank { null }) } }
                            ColorEditRow("卡片", mode.surface) { editMode(isDark) { m -> m.copy(surface = it.ifBlank { null }) } }
                            ColorEditRow("文字", mode.onBackground) { editMode(isDark) { m -> m.copy(onBackground = it.ifBlank { null }) } }
                            ColorEditRow("底栏", mode.bottomBar) { editMode(isDark) { m -> m.copy(bottomBar = it.ifBlank { null }) } }
                        }
                    }
                }
                "reader" -> {
                    val r = draft.reader ?: ReaderStyle()
                    val isDark = dark
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            val mode = if (isDark) r.dark else r.light
                            ColorEditRow("底色", mode.bgColor) { v ->
                                editReader { s ->
                                    val m = if (isDark) s.dark.copy(bgColor = v.ifBlank { null }) else s.light.copy(bgColor = v.ifBlank { null })
                                    if (isDark) s.copy(dark = m) else s.copy(light = m)
                                }
                            }
                            ColorEditRow("文字", mode.textColor) { v ->
                                editReader { s ->
                                    val m = if (isDark) s.dark.copy(textColor = v.ifBlank { null }) else s.light.copy(textColor = v.ifBlank { null })
                                    if (isDark) s.copy(dark = m) else s.copy(light = m)
                                }
                            }
                            ColorEditRow("强调", mode.accentColor) { v ->
                                editReader { s ->
                                    val m = if (isDark) s.dark.copy(accentColor = v.ifBlank { null }) else s.light.copy(accentColor = v.ifBlank { null })
                                    if (isDark) s.copy(dark = m) else s.copy(light = m)
                                }
                            }
                            SliderRow("字号", (r.fontSize ?: 17).toFloat(), 12f..30f, "sp") { v -> editReader { it.copy(fontSize = v.toInt()) } }
                            SliderRow("行距", (r.lineSpacing ?: 12).toFloat(), 0f..60f) { v -> editReader { it.copy(lineSpacing = v.toInt()) } }
                            SliderRow("段距", (r.paragraphSpacing ?: 2).toFloat(), 0f..40f) { v -> editReader { it.copy(paragraphSpacing = v.toInt()) } }
                            SliderRow("左边距", (r.paddingLeft ?: 16).toFloat(), 0f..48f, "dp") { v -> editReader { it.copy(paddingLeft = v.toInt()) } }
                            SliderRow("右边距", (r.paddingRight ?: 16).toFloat(), 0f..48f, "dp") { v -> editReader { it.copy(paddingRight = v.toInt()) } }
                            SliderRow("字距", r.letterSpacing ?: 0f, 0f..0.3f, "em") { v ->
                                editReader { it.copy(letterSpacing = (Math.round(v * 100f) / 100f).takeIf { x -> x > 0f }) }
                            }
                            SliderRow("背景透明度", mode.bgAlpha.toFloat(), 0f..100f, "%") { v ->
                                editReader { s ->
                                    if (isDark) s.copy(dark = s.dark.copy(bgAlpha = v.toInt())) else s.copy(light = s.light.copy(bgAlpha = v.toInt()))
                                }
                            }
                            ToggleRow("正文加粗", r.bold == true) { v -> editReader { it.copy(bold = v, textWeight = if (v) 700 else 400) } }
                            Spacer(Modifier.height(4.dp))
                            Text("标题", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            SegmentedControl(
                                listOf("0" to "居左", "1" to "居中", "2" to "隐藏"),
                                (r.titleMode ?: 0).toString(), onSelect = { v -> editReader { it.copy(titleMode = v.toInt()) } })
                            Spacer(Modifier.height(6.dp))
                            SliderRow("标题字号", (r.titleSize ?: 20).toFloat(), 12f..36f, "sp") { v ->
                                editReader { it.copy(titleSize = v.toInt(), titleSizeRelative = false) }
                            }
                            ToggleRow("标题加粗", r.titleBold == true || (r.titleWeight ?: 0) >= 600) { v ->
                                editReader { it.copy(titleBold = v, titleWeight = if (v) 700 else 400) }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text("下划线", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            SegmentedControl(
                                listOf("0" to "无", "1" to "实线", "2" to "虚线"),
                                (r.underlineMode ?: 0).toString(), onSelect = { v -> editReader { it.copy(underlineMode = v.toInt()) } })
                        }
                    }
                }
                else -> {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = draft.name,
                                onValueChange = { draft = draft.copy(name = it) },
                                label = { Text("主题名", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SliderRow("卡片圆角", draft.cardRadius ?: 14f, 0f..28f, "dp") { v ->
                                draft = draft.copy(cardRadius = Math.round(v).toFloat())
                            }
                            SliderRow("背景模糊", (draft.bgBlur ?: 0).toFloat(), 0f..40f) { v ->
                                draft = draft.copy(bgBlur = Math.round(v))
                            }
                            ToggleRow("卡片描边", draft.cardBorder) { v -> draft = draft.copy(cardBorder = v) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
