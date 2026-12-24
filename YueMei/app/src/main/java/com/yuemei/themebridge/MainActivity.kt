package com.yuemei.themebridge

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuemei.themebridge.ui.components.UpdateDialog
import com.yuemei.themebridge.ui.screens.DriveBrowserHost
import com.yuemei.themebridge.ui.screens.RedMappingHost
import com.yuemei.themebridge.ui.screens.InboxScreen
import com.yuemei.themebridge.ui.screens.LibraryScreen
import com.yuemei.themebridge.ui.screens.ThemeDetailScreen
import com.yuemei.themebridge.ui.screens.ThemeEditorScreen
import com.yuemei.themebridge.ui.theme.YueMeiTheme

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm.attachActivity(this)
        handleIntent(intent)
        setContent {
            YueMeiTheme {
                AppRoot(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // 从「安装未知应用」授权页回来时自动继续安装更新
        vm.onActivityResume()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val stream: Uri? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (stream != null) {
                    routeUris(listOf(stream))
                } else {
                    intent.getStringExtra(Intent.EXTRA_TEXT)?.let { vm.handleText(it) }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris: List<Uri> = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                }
                routeUris(uris)
            }
            Intent.ACTION_VIEW -> intent.data?.let { routeUris(listOf(it)) }
        }
    }

    /** Word 文档走网盘链接提取（方案 1 兜底），其他文件仍按主题文件导入。 */
    private fun routeUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val word = uris.filter { vm.isWordUri(it) }
        val others = uris.filterNot { vm.isWordUri(it) }
        if (word.isNotEmpty()) vm.handleWordUris(word)
        if (others.isNotEmpty()) vm.importUris(others)
    }
}

@Composable
private fun AppRoot(vm: AppViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var importOpen by rememberSaveable { mutableStateOf(false) }
    // 主题库的滚动位置、搜索词与筛选条件提升到这里，进出详情页后不会回到顶部
    val libraryGridState = rememberLazyGridState()
    var libraryQuery by rememberSaveable { mutableStateOf("") }
    var libraryFilter by rememberSaveable { mutableStateOf("全部") }
    val openTheme = remember { { t: com.yuemei.themebridge.model.UnifiedTheme -> detailId = t.id; vm.clearOutcome() } }
    val toggleFavorite = remember { { t: com.yuemei.themebridge.model.UnifiedTheme -> vm.toggleFavorite(t) } }
    val openImport = remember { { importOpen = true } }
    val checkUpdate = remember { { vm.openUpdateDialog() } }
    val deleteThemes = remember { { ids: List<String> -> vm.deleteThemes(ids) } }
    val favoriteThemes = remember { { ids: List<String>, fav: Boolean -> vm.setFavoriteThemes(ids, fav) } }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        val msg = state.message
        if (msg != null) {
            vm.consumeMessage()
            snackbar.showSnackbar(msg)
        }
    }

    LaunchedEffect(state.remapResultThemeId) {
        val id = state.remapResultThemeId
        if (id != null) {
            detailId = id
            editorId = null
            vm.consumeRemapResult()
        }
    }

    // 从外部「用其他应用打开 / 分享」Word 文档进来时，自动打开导入页承载 Word 结果页
    LaunchedEffect(state.wordScan.open) {
        if (state.wordScan.open) importOpen = true
    }

    val detail = state.themes.firstOrNull { it.id == detailId }
    if (detailId != null && detail == null) detailId = null
    val editorTheme = state.themes.firstOrNull { it.id == editorId }
    if (editorId != null && editorTheme == null) editorId = null

    BackHandler(enabled = editorTheme != null) {
        editorId = null
    }
    BackHandler(enabled = editorTheme == null && detail != null) {
        detailId = null
        vm.clearOutcome()
    }
    BackHandler(enabled = editorTheme == null && detail == null && importOpen) {
        importOpen = false
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (editorTheme != null) {
                ThemeEditorScreen(
                    theme = editorTheme,
                    store = vm.repo.store,
                    vm = vm,
                    onBack = { editorId = null },
                )
            } else if (detail != null) {
                ThemeDetailScreen(
                    theme = detail,
                    store = vm.repo.store,
                    state = state,
                    vm = vm,
                    onBack = {
                        detailId = null
                        vm.clearOutcome()
                    },
                    onEdit = { editorId = detail.id },
                )
            } else if (importOpen) {
                InboxScreen(state = state, vm = vm, onBack = { importOpen = false })
            } else {
                LibraryScreen(
                    themes = state.themes,
                    store = vm.repo.store,
                    onOpenTheme = openTheme,
                    onToggleFavorite = toggleFavorite,
                    onGoImport = openImport,
                    hasUpdate = state.updateInfo != null,
                    updateChecking = state.updateChecking,
                    onCheckUpdate = checkUpdate,
                    onDeleteThemes = deleteThemes,
                    onFavoriteThemes = favoriteThemes,
                    gridState = libraryGridState,
                    query = libraryQuery,
                    onQueryChange = { libraryQuery = it },
                    filter = libraryFilter,
                    onFilterChange = { libraryFilter = it },
                )
            }

            DriveBrowserHost(state = state, vm = vm)
            RedMappingHost(state = state, vm = vm)

            if (state.updateDialog && state.updateInfo != null) {
                UpdateDialog(state = state, currentVersion = vm.currentVersionName, vm = vm)
            }

            if (state.busy != null) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shadowElevation = 8.dp,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(state.busy ?: "", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}
