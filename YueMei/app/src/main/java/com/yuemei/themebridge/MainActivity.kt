package com.yuemei.themebridge

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuemei.themebridge.ui.components.UpdateDialog
import com.yuemei.themebridge.ui.screens.ConvertScreen
import com.yuemei.themebridge.ui.screens.InboxScreen
import com.yuemei.themebridge.ui.screens.LibraryScreen
import com.yuemei.themebridge.ui.screens.ThemeDetailScreen
import com.yuemei.themebridge.ui.theme.YueMeiTheme

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                    vm.importUris(listOf(stream))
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
                vm.importUris(uris)
            }
            Intent.ACTION_VIEW -> intent.data?.let { vm.importUris(listOf(it)) }
        }
    }
}

@Composable
private fun AppRoot(vm: AppViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        val msg = state.message
        if (msg != null) {
            vm.consumeMessage()
            snackbar.showSnackbar(msg)
        }
    }

    val detail = state.themes.firstOrNull { it.id == detailId }
    if (detailId != null && detail == null) detailId = null

    BackHandler(enabled = detail != null) {
        detailId = null
        vm.clearOutcome()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (detail == null) {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0, onClick = { tab = 0 },
                        icon = { Icon(Icons.Default.Home, contentDescription = null) },
                        label = { Text("主题库", fontSize = 11.sp) },
                    )
                    NavigationBarItem(
                        selected = tab == 1, onClick = { tab = 1 },
                        icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                        label = { Text("转换", fontSize = 11.sp) },
                    )
                    NavigationBarItem(
                        selected = tab == 2, onClick = { tab = 2 },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        label = { Text("导入", fontSize = 11.sp) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (detail != null) {
                ThemeDetailScreen(
                    theme = detail,
                    store = vm.repo.store,
                    state = state,
                    vm = vm,
                    onBack = {
                        detailId = null
                        vm.clearOutcome()
                    },
                )
            } else {
                when (tab) {
                    0 -> LibraryScreen(
                        themes = state.themes,
                        store = vm.repo.store,
                        onOpenTheme = { detailId = it.id; vm.clearOutcome() },
                        onToggleFavorite = { vm.toggleFavorite(it) },
                        onGoImport = { tab = 2 },
                        hasUpdate = state.updateInfo != null,
                        updateChecking = state.updateChecking,
                        onCheckUpdate = { vm.openUpdateDialog() },
                    )
                    1 -> ConvertScreen(
                        state = state,
                        store = vm.repo.store,
                        vm = vm,
                        onGoImport = { tab = 2 },
                    )
                    else -> InboxScreen(state = state, vm = vm)
                }
            }

            if (state.updateDialog && state.updateInfo != null) {
                UpdateDialog(state = state, currentVersion = vm.currentVersionName, vm = vm)
            }

            if (state.busy != null) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                        Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                            Box(Modifier.width(12.dp))
                            Text(state.busy ?: "", fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
