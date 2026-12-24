package com.yuemei.themebridge.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caverock.androidsvg.SVG
import com.yuemei.themebridge.format.ColorUtils
import com.yuemei.themebridge.model.Md3UiStyle
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
import com.yuemei.themebridge.model.UnifiedTheme
import com.yuemei.themebridge.store.ThemeStore
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun String?.toComposeColor(fallback: Color = Color(0xFF888888)): Color {
    val argb = ColorUtils.parse(this) ?: return fallback
    return Color(argb)
}

/** 预览图片内存缓存，避免列表滚动时反复解码同一张图。 */
private object PreviewBitmaps {
    private val cache = object : android.util.LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

/** 异步从主题资源目录读取图片（带内存缓存与按文件信息失效）。 */
@Composable
fun rememberAssetImage(store: ThemeStore, themeId: String, assetName: String?, sampleSize: Int = 2): ImageBitmap? {
    val file = remember(themeId, assetName) { store.assetFile(themeId, assetName) }
    val key = remember(file, sampleSize) { file?.let { "${it.absolutePath}:${it.lastModified()}:${it.length()}:$sampleSize" } }
    val cached = remember(key) { key?.let { PreviewBitmaps.get(it) }?.asImageBitmap() }
    // 命中缓存直接返回，不再启动协程
    if (cached != null) return cached
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key) {
        if (key == null || file == null) {
            value = null
            return@produceState
        }
        val decoded = withContext(Dispatchers.IO) { decodeBitmapFile(file, sampleSize) }
        if (decoded != null) PreviewBitmaps.put(key, decoded)
        value = decoded?.asImageBitmap()
    }
    return bitmap
}

/** 预览字体缓存（按文件路径+修改时间）。 */
private object PreviewFonts {
    private val cache = android.util.LruCache<String, Typeface>(8)

    fun get(key: String, file: File): Typeface? {
        cache.get(key)?.let { return it }
        val typeface = runCatching { Typeface.createFromFile(file) }.getOrNull() ?: return null
        cache.put(key, typeface)
        return typeface
    }
}

/** 读取主题携带的字体文件并转成 Compose FontFamily（预览用）。 */
@Composable
fun rememberThemeFont(store: ThemeStore, themeId: String, fontName: String?): FontFamily? {
    val file = remember(themeId, fontName) { store.assetFile(themeId, fontName) ?: store.findFontFile(themeId) }
    val key = remember(file) { file?.let { "${it.absolutePath}:${it.lastModified()}:${it.length()}" } }
    val family by produceState<FontFamily?>(initialValue = null, key) {
        if (key == null || file == null) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching { PreviewFonts.get(key, file)?.let { FontFamily(it) } }.getOrNull()
        }
    }
    return family
}

/** 解码主题资源图片：位图直接解码，SVG（部分主题的底栏图标）用 androidsvg 光栅化。 */
private fun decodeBitmapFile(file: File, sampleSize: Int): Bitmap? {
    val bitmap = runCatching {
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize.coerceAtLeast(1) }
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()
    if (bitmap != null) return bitmap
    return renderSvgFile(file)
}

/**
 * 光栅化 SVG 图标。
 * 注意：某些主题的 SVG 用了 currentColor 或 androidsvg 不支持的写法，渲染出来是透明空白；
 * 这种情况下必须返回 null，让底栏回退到内置图标，而不是用一张空白位图把内置图标也盖掉。
 */
private fun renderSvgFile(file: File): Bitmap? {
    val raw = runCatching { file.readBytes() }.getOrNull() ?: return null
    if (raw.isEmpty()) return null
    val head = String(raw, 0, minOf(512, raw.size), Charsets.UTF_8)
    if (!head.contains("<svg", true)) return null
    val variants = ArrayList<ByteArray>()
    variants.add(raw)
    val text = String(raw, Charsets.UTF_8)
    if (text.contains("currentColor")) {
        variants.add(text.replace("currentColor", "#000000").toByteArray(Charsets.UTF_8))
    }
    for (bytes in variants) {
        val bmp = runCatching { renderSvgBytes(bytes) }.getOrNull() ?: continue
        if (hasVisiblePixels(bmp)) return bmp
    }
    return null
}

private fun renderSvgBytes(bytes: ByteArray): Bitmap {
    val svg = java.io.ByteArrayInputStream(bytes).use { SVG.getFromInputStream(it) }
    val w = if (svg.documentWidth > 0f) svg.documentWidth else 96f
    val h = if (svg.documentHeight > 0f) svg.documentHeight else 96f
    val scale = (96f / maxOf(w, h)).coerceAtMost(4f)
    val bw = (w * scale).roundToInt().coerceAtLeast(1)
    val bh = (h * scale).roundToInt().coerceAtLeast(1)
    svg.setDocumentWidth(bw.toFloat())
    svg.setDocumentHeight(bh.toFloat())
    val out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
    svg.renderToCanvas(Canvas(out))
    return out
}

private fun hasVisiblePixels(bmp: Bitmap): Boolean {
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return false
    val pixels = IntArray(w * h)
    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
    for (p in pixels) if ((p ushr 24) > 8) return true
    return false
}

private val SAMPLE_TITLES = listOf("山海旧事", "长夜将明", "风从谷底来", "北岛手记", "人间草木", "归途", "夜航船", "南山南", "小镇来信")

private val NAV_LABELS = mapOf(
    "home" to "首页", "bookshelf" to "书架", "explore" to "发现", "rss" to "订阅", "my" to "我的",
)

private fun fallbackNavIcon(key: String): ImageVector = when (key) {
    "home" -> Icons.Default.Home
    "bookshelf" -> Icons.Default.List
    "explore" -> Icons.Default.Search
    "rss" -> Icons.Default.Notifications
    else -> Icons.Default.Person
}

private fun md3Destinations(style: Md3UiStyle): List<String> {
    val order = style.navOrder.ifEmpty { listOf("home", "bookshelf", "explore", "rss", "my") }
    return order.filter { key ->
        when (key) {
            "home" -> style.showHome
            "explore" -> style.showDiscovery
            "rss" -> style.showRss
            else -> true
        }
    }.distinct()
}

/** 透明背景主题的「壁纸」底：用主色与表面色调出柔和渐变，代替生硬的纯白底。 */
private fun wallpaperBrush(primary: Color, surface: Color, dark: Boolean): Brush {
    val p = ColorUtils.parse(primary.toArgbHex()) ?: 0xFF6750A4.toInt()
    val white = 0xFFFFFFFF.toInt()
    val black = 0xFF101012.toInt()
    val a = Color(if (dark) ColorUtils.mix(p, black, 0.62f) else ColorUtils.mix(p, white, 0.55f))
    val b = Color(if (dark) ColorUtils.mix(p, black, 0.84f) else ColorUtils.mix(p, white, 0.84f))
    return Brush.linearGradient(listOf(a, b, surface.copy(alpha = 0.9f)))
}

private fun Color.toArgbHex(): String = String.format("#%08X", toArgb())

/** 按 360dp 手机宽度等比缩放的系数，让预览与真机比例一致。 */
private fun scaleOf(widthDp: Float): Float = (widthDp / 360f).coerceIn(0.25f, 1.4f)

/** 手机外框：把预览包在一台圆角手机里，比例与真机一致。 */
@Composable
fun PhoneFrame(
    modifier: Modifier = Modifier,
    dark: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val bezel = if (dark) Color(0xFF17171A) else Color(0xFF232327)
    Box(
        modifier
            .clip(RoundedCornerShape(30.dp))
            .background(bezel)
            .padding(5.dp)
            .clip(RoundedCornerShape(25.dp)),
        content = content,
    )
}

/** 模拟系统状态栏（时间 + 信号 + 电量）。 */
@Composable
private fun StatusBarMock(color: Color, s: Float, time: String = "9:41") {
    Row(
        Modifier.fillMaxWidth().height((26 * s).dp).padding(horizontal = (20 * s).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(time, color = color, fontSize = (11.5f * s).sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy((2 * s).dp)) {
            for (i in 0..3) {
                Box(
                    Modifier.width((2.6f * s).dp).height(((3.5f + i * 1.8f) * s).dp)
                        .clip(RoundedCornerShape((1 * s).dp)).background(color)
                )
            }
        }
        Spacer(Modifier.width((5 * s).dp))
        Box(
            Modifier.width((19 * s).dp).height((9.5f * s).dp)
                .clip(RoundedCornerShape((3 * s).dp)).background(color.copy(alpha = 0.32f))
        ) {
            Box(
                Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(0.72f)
                    .clip(RoundedCornerShape((2 * s).dp)).background(color)
            )
        }
    }
}

/**
 * 书架预览：按真机布局等比缩放绘制（状态栏、顶栏、搜索框、书封、底栏）。
 * MD3 主题按 MD3 的实际设置渲染：5:7 封面、按开关决定是否显示书名、悬浮胶囊底栏与标签显示规则。
 */
@Composable
fun BookshelfMock(
    theme: UnifiedTheme,
    dark: Boolean,
    store: ThemeStore,
    modifier: Modifier = Modifier,
    showChrome: Boolean = true,
    cornerRadius: Dp = 16.dp,
    maxRows: Int = 3,
) {
    val mode = if (dark) theme.dark else theme.light
    val md3 = theme.md3
    val transparentBg = mode.backgroundTransparent
    val bg = mode.background.toComposeColor(if (dark) Color(0xFF121214) else Color(0xFFFAF8F4))
    val onBg = mode.onBackground.toComposeColor(if (dark) Color(0xFFE8E6E2) else Color(0xFF282624))
    val surface = mode.surface.toComposeColor(Color(0xFFE8E4DC))
    val shelf = mode.shelf.toComposeColor(surface)
    val barColor = mode.bottomBar.toComposeColor(surface)
    val primary = mode.primary.toComposeColor(Color(0xFF6750A4))
    val secondary = mode.secondary.toComposeColor(primary)
    val onVar = mode.onSurfaceVariant.toComposeColor(onBg.copy(alpha = 0.62f))
    val bgImage = rememberAssetImage(store, theme.id, if (dark) theme.assets.bgDark else theme.assets.bgLight)
    val imageAlpha = ((theme.containerBgOpacity ?: 100) / 100f).coerceIn(0f, 1f)
    val coverNames = (if (dark) theme.assets.coverDark.ifEmpty { theme.assets.coverLight } else theme.assets.coverLight.ifEmpty { theme.assets.coverDark }).take(9)
    val covers = coverNames.map { name -> rememberAssetImage(store, theme.id, name, sampleSize = 4) }
    val nav = theme.assets.navIcons
    val fontFamily = rememberThemeFont(store, theme.id, theme.assets.font)

    val showBar = showChrome && (md3 == null || md3.showBottomView)
    val showStatus = showChrome && (md3 == null || md3.showStatusBar)
    val dests = remember(md3) { md3?.let { md3Destinations(it) } ?: listOf("bookshelf", "explore", "rss", "my") }
    val selectedKey = md3?.defaultHomePage?.takeIf { it in dests } ?: dests.firstOrNull() ?: "bookshelf"
    val navIcons = dests.map { key ->
        rememberAssetImage(
            store, theme.id,
            if (key == selectedKey) (nav["$key.selected"] ?: nav[key]) else nav[key],
            sampleSize = 4,
        )
    }
    val floating = md3 == null || md3.useFloatingBottomBar
    // 书名按 MD3 设置显示；作者一律不显示
    val showTitle = md3 == null || md3.coverShowName

    BoxWithConstraints(
        modifier.clip(RoundedCornerShape(cornerRadius))
            .background(if (transparentBg) Color.Transparent else bg)
    ) {
        val s = scaleOf(maxWidth.value)
        val virtualH = if (s > 0f) maxHeight.value / s else 760f
        if (transparentBg) {
            Box(Modifier.fillMaxSize().background(wallpaperBrush(primary, surface, dark)))
        }
        if (bgImage != null) {
            Image(
                bitmap = bgImage, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(), alpha = imageAlpha,
            )
        }
        val coverRatio = 5f / 7f
        val sidePad = 16f
        val gap = 8f
        val cellW = (360f - sidePad * 2 - gap * 2) / 3f
        val coverH = cellW / coverRatio
        val textH = if (showTitle) 21f else 0f
        val barReserve = when {
            !showBar -> 6f
            floating -> 80f
            else -> 64f
        }
        val topChrome = (if (showStatus) 26f else 0f) + 44f + 38f
        val availGrid = (virtualH - topChrome - barReserve).coerceAtLeast(80f)
        val rowH = coverH + textH + 4f
        val rows = (((availGrid + gap) / (rowH + gap)).toInt()).coerceIn(1, maxRows.coerceIn(1, 3))

        Column(Modifier.fillMaxSize()) {
            if (showStatus) StatusBarMock(onBg.copy(alpha = 0.88f), s)
            // 顶栏
            Row(
                Modifier.fillMaxWidth().padding(horizontal = (16 * s).dp, vertical = (2 * s).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("书架", color = onBg, fontSize = (21 * s).sp, fontWeight = FontWeight.Bold, fontFamily = fontFamily)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.Search, contentDescription = null, tint = onBg.copy(alpha = 0.85f), modifier = Modifier.size((20 * s).dp))
                Spacer(Modifier.width((14 * s).dp))
                Icon(Icons.Default.MoreVert, contentDescription = null, tint = onBg.copy(alpha = 0.85f), modifier = Modifier.size((20 * s).dp))
            }
            Spacer(Modifier.height((5 * s).dp))
            // 搜索框
            Row(
                Modifier.padding(horizontal = (16 * s).dp).fillMaxWidth().height((32 * s).dp)
                    .clip(RoundedCornerShape((16 * s).dp))
                    .background(surface.copy(alpha = if (transparentBg) 0.72f else 0.9f))
                    .padding(horizontal = (12 * s).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = onVar, modifier = Modifier.size((14 * s).dp))
                Spacer(Modifier.width((6 * s).dp))
                Text("搜索书名或作者", color = onVar, fontSize = (11 * s).sp, fontFamily = fontFamily, maxLines = 1)
            }
            Spacer(Modifier.height((10 * s).dp))
            // 三列书封（5:7 比例，按可用高度决定行数）
            Column(
                Modifier.fillMaxWidth().padding(horizontal = (sidePad * s).dp),
                verticalArrangement = Arrangement.spacedBy((gap * s).dp),
            ) {
                for (row in 0 until rows) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy((gap * s).dp),
                    ) {
                        for (col in 0..2) {
                            val idx = row * 3 + col
                            // 封面不足时按实际行为循环复用（MD3 里封面会轮流出现）
                            val cover = if (covers.isEmpty()) null else covers[idx % covers.size]
                            Column(Modifier.weight(1f)) {
                                Box(
                                    Modifier.fillMaxWidth().aspectRatio(coverRatio)
                                        .clip(RoundedCornerShape((4 * s).dp))
                                        .then(if (cover == null) Modifier.background(shelf) else Modifier)
                                ) {
                                    if (cover != null) {
                                        Image(
                                            bitmap = cover, contentDescription = null,
                                            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Box(
                                            Modifier.fillMaxSize().background(
                                                Brush.linearGradient(
                                                    listOf(
                                                        if (idx % 2 == 0) primary.copy(alpha = 0.82f) else secondary.copy(alpha = 0.68f),
                                                        primary.copy(alpha = 0.48f),
                                                    )
                                                )
                                            )
                                        )
                                        Text(
                                            SAMPLE_TITLES[idx % SAMPLE_TITLES.size], color = Color.White,
                                            fontSize = (10.5f * s).sp, fontWeight = FontWeight.Bold,
                                            lineHeight = (13 * s).sp, fontFamily = fontFamily,
                                            modifier = Modifier.padding((7 * s).dp),
                                        )
                                    }
                                }
                                if (showTitle) {
                                    Spacer(Modifier.height((3 * s).dp))
                                    Text(
                                        SAMPLE_TITLES[idx % SAMPLE_TITLES.size], color = onBg, fontSize = (10.5f * s).sp,
                                        fontWeight = FontWeight.Medium, fontFamily = fontFamily,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showBar) {
            if (md3 != null) {
                Md3BottomBar(
                    modifier = Modifier.align(Alignment.BottomCenter),
                    style = md3,
                    dests = dests,
                    selectedKey = selectedKey,
                    icons = navIcons,
                    s = s,
                    maxWidthDp = maxWidth.value,
                    surface = surface,
                    primary = primary,
                    onSurface = onBg,
                    onSurfaceVariant = onVar,
                    dark = dark,
                    glassy = bgImage != null || transparentBg || md3.liquidGlass,
                    fontFamily = fontFamily,
                )
            } else {
                GenericBottomBar(
                    modifier = Modifier.align(Alignment.BottomCenter),
                    dests = dests,
                    selectedKey = selectedKey,
                    icons = navIcons,
                    s = s,
                    barColor = barColor.copy(alpha = if (bgImage != null) 0.9f else 1f),
                    primary = primary,
                    onVar = onVar,
                    fontFamily = fontFamily,
                )
            }
        }
    }
}

/** MD3 底栏：悬浮胶囊（液态玻璃）或普通底栏，标签按 labelVisibilityMode 显示。 */
@Composable
private fun Md3BottomBar(
    modifier: Modifier,
    style: Md3UiStyle,
    dests: List<String>,
    selectedKey: String,
    icons: List<ImageBitmap?>,
    s: Float,
    maxWidthDp: Float,
    surface: Color,
    primary: Color,
    onSurface: Color,
    onSurfaceVariant: Color,
    dark: Boolean,
    glassy: Boolean,
    fontFamily: FontFamily?,
) {
    val n = dests.size.coerceAtLeast(1)
    val showLabel = style.labelVisibilityMode != "unlabeled"
    val alwaysLabel = style.labelVisibilityMode == "labeled"
    val indicatorColor = if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)
    val barBg = if (glassy) surface.copy(alpha = (style.bottomBarBlurAlpha / 100f).coerceIn(0.35f, 1f)) else surface
    if (style.useFloatingBottomBar) {
        val barWidthVirtual = (76f * n + 8f).coerceAtMost(360f - 32f)
        val barW = ((maxWidthDp - 32f * s).coerceAtMost(barWidthVirtual * s)).coerceAtLeast(120f * s)
        Row(
            modifier.padding(bottom = (10 * s).dp)
                .width(barW.dp).height((64 * s).dp)
                .clip(RoundedCornerShape((32 * s).dp))
                .background(barBg)
                .border(
                    (0.6f * s).dp,
                    Color.White.copy(alpha = if (dark) 0.10f else 0.35f),
                    RoundedCornerShape((32 * s).dp),
                )
                .padding(horizontal = (4 * s).dp, vertical = (4 * s).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            dests.forEachIndexed { i, key ->
                BarTab(
                    key = key, icon = icons.getOrNull(i), selected = key == selectedKey,
                    showLabel = showLabel && (alwaysLabel || key == selectedKey),
                    s = s, indicatorColor = indicatorColor, primary = primary,
                    onSurface = onSurface, onSurfaceVariant = onSurfaceVariant, floating = true,
                    fontFamily = fontFamily,
                )
            }
        }
    } else {
        Row(
            modifier.fillMaxWidth().height((58 * s).dp)
                .background(barBg.copy(alpha = (style.bottomBarOpacity / 100f).coerceIn(0.3f, 1f))),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            dests.forEachIndexed { i, key ->
                BarTab(
                    key = key, icon = icons.getOrNull(i), selected = key == selectedKey,
                    showLabel = showLabel && (alwaysLabel || key == selectedKey),
                    s = s, indicatorColor = indicatorColor, primary = primary,
                    onSurface = onSurface, onSurfaceVariant = onSurfaceVariant, floating = false,
                    fontFamily = fontFamily,
                )
            }
        }
    }
}

@Composable
private fun RowScope.BarTab(
    key: String,
    icon: ImageBitmap?,
    selected: Boolean,
    showLabel: Boolean,
    s: Float,
    indicatorColor: Color,
    primary: Color,
    onSurface: Color,
    onSurfaceVariant: Color,
    floating: Boolean,
    fontFamily: FontFamily?,
) {
    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
        if (selected) {
            Box(
                Modifier.fillMaxWidth()
                    .padding(horizontal = ((if (floating) 2f else 8f) * s).dp, vertical = ((if (floating) 3f else 5f) * s).dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(((if (floating) 28f else 14f) * s).dp))
                    .background(if (floating) indicatorColor else primary.copy(alpha = 0.14f))
            )
        }
        // 按 MD3 实际布局：图标 + 文字作为一组垂直居中；选中项出现文字时整组一起向上浮动约 8dp
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val iconSize = (if (floating) 24f else 22f) * s
            if (icon != null) {
                Image(
                    bitmap = icon, contentDescription = null, contentScale = ContentScale.Fit,
                    modifier = Modifier.size(iconSize.dp),
                )
            } else {
                Icon(
                    fallbackNavIcon(key), contentDescription = null,
                    tint = if (selected) onSurface else onSurfaceVariant,
                    modifier = Modifier.size(iconSize.dp),
                )
            }
            if (showLabel) {
                Spacer(Modifier.height((1 * s).dp))
                Text(
                    NAV_LABELS[key] ?: key, color = if (selected) onSurface else onSurfaceVariant,
                    fontSize = (11 * s).sp,
                    lineHeight = (16 * s).sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    fontFamily = fontFamily,
                    maxLines = 1, softWrap = false,
                )
            }
        }
    }
}

/** 非 MD3 来源（Reeden / ARC / Readingo）的书架底栏：平铺，图标优先用主题自带资源。 */
@Composable
private fun GenericBottomBar(
    modifier: Modifier,
    dests: List<String>,
    selectedKey: String,
    icons: List<ImageBitmap?>,
    s: Float,
    barColor: Color,
    primary: Color,
    onVar: Color,
    fontFamily: FontFamily?,
) {
    Row(
        modifier.fillMaxWidth().background(barColor)
            .padding(vertical = (6 * s).dp, horizontal = (8 * s).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        dests.forEachIndexed { i, key ->
            val selected = key == selectedKey
            val tint = if (selected) primary else onVar
            val icon = icons.getOrNull(i)
            Column(
                Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy((2 * s).dp),
            ) {
                Box(
                    Modifier.width((44 * s).dp).height((24 * s).dp)
                        .clip(RoundedCornerShape((12 * s).dp))
                        .background(if (selected) primary.copy(alpha = 0.16f) else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    if (icon != null) {
                        Image(
                            bitmap = icon, contentDescription = null, contentScale = ContentScale.Fit,
                            modifier = Modifier.size((18 * s).dp),
                        )
                    } else {
                        Icon(fallbackNavIcon(key), contentDescription = null, tint = tint, modifier = Modifier.size((18 * s).dp))
                    }
                }
                Text(
                    NAV_LABELS[key] ?: key, color = tint, fontSize = (9.5f * s).sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    fontFamily = fontFamily, maxLines = 1, softWrap = false,
                )
            }
        }
    }
}

/** 阅读页预览：按主题的阅读排版（字号、行距、段距、缩进、边距、标题、页眉页脚、背景图透明度）等比渲染。 */
@Composable
fun ReaderMock(
    theme: UnifiedTheme,
    dark: Boolean,
    store: ThemeStore,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
) {
    val reader = theme.reader
    val appMode: ModeColors = if (dark) theme.dark else theme.light
    val mode: ReaderMode = reader?.let { if (dark) it.dark else it.light }
        ?: ReaderMode(bgColor = appMode.background, textColor = appMode.onBackground, accentColor = appMode.primary)
    val bgColorParsed = mode.bgColor?.let { ColorUtils.parse(it) }
    val transparent = appMode.backgroundTransparent && bgColorParsed == null
    val bg = if (transparent) Color.Transparent else (mode.bgColor ?: appMode.background).toComposeColor(if (dark) Color(0xFF121212) else Color(0xFFF2EFE9))
    val text = (mode.textColor ?: appMode.onBackground).toComposeColor(Color(0xFF333333))
    val accent = (mode.accentColor ?: appMode.primary).toComposeColor(Color(0xFF8A5A00))
    val bgImage = rememberAssetImage(store, theme.id, mode.bgImage)
    val imageAlpha = (mode.bgAlpha.coerceIn(0, 100)) / 100f

    val fontSize = (reader?.fontSize ?: 17).coerceIn(12, 30)
    val lineSpacing = (reader?.lineSpacing ?: 12).coerceIn(0, 60)
    val paraSpacing = (reader?.paragraphSpacing ?: 0).coerceIn(0, 40)
    val padL = (reader?.paddingLeft ?: 16).coerceIn(0, 60)
    val padR = (reader?.paddingRight ?: 16).coerceIn(0, 60)
    val padT = (reader?.paddingTop ?: 8).coerceIn(0, 80)
    val indent = reader?.paragraphIndent ?: "　　"
    val titleMode = reader?.titleMode ?: 0
    val titleSize = reader?.titleSize?.let { if (reader.titleSizeRelative == true) fontSize + it else it }?.coerceIn(10, 48) ?: (fontSize + 3)
    val titleWeight = reader?.titleWeight?.let { FontWeight(it.coerceIn(100, 900)) }
        ?: if (reader?.titleBold == false) FontWeight.Normal else FontWeight.Bold
    val bodyWeight = reader?.textWeight?.let { FontWeight(it.coerceIn(100, 900)) }
        ?: if (reader?.bold == true) FontWeight.Medium else FontWeight.Normal
    val titleColor = ((if (dark) reader?.titleColorNight ?: reader?.titleColor else reader?.titleColor)?.toComposeColor()) ?: text
    val headerColor = ((if (dark) reader?.tipHeaderColorNight ?: reader?.tipHeaderColor else reader?.tipHeaderColor)?.toComposeColor()) ?: text.copy(alpha = 0.55f)
    val footerColor = ((if (dark) reader?.tipFooterColorNight ?: reader?.tipFooterColor else reader?.tipFooterColor)?.toComposeColor()) ?: text.copy(alpha = 0.55f)
    val showHeader = reader?.headerMode != 2
    val showFooter = reader?.footerMode != 1
    val headerSize = (reader?.headerFontSize ?: 12).coerceIn(8, 24)
    val footerSize = (reader?.footerFontSize ?: 12).coerceIn(8, 24)
    val underlineMode = reader?.underlineMode ?: 0
    val letterSpacingEm = (reader?.letterSpacing ?: 0f).coerceIn(0f, 0.3f)
    val lineHeightSp = fontSize * 1.2f + lineSpacing
    val surface = appMode.surface.toComposeColor(Color(0xFFE8E4DC))
    val primary = appMode.primary.toComposeColor(Color(0xFF6750A4))
    val fontFamily = rememberThemeFont(store, theme.id, theme.assets.font)

    val paras = listOf(
        "傍晚的时候，云层压得很低，远处的山脊像被人用淡墨轻轻描过一遍。他合上书，听见屋檐下的风铃响了两声，又慢慢安静下来。",
        "「明天一早就走。」他对自己说。桌上的灯还亮着，光落在纸页上，把那些读过的句子照得格外温柔。",
        "窗外的雨终于落了下来，细细密密，像谁在低声说话。远处的灯火一盏盏亮起，把湿漉漉的街面映成一条长长的河。",
        "他起身去关窗，风带着凉意涌进来，吹动了桌上的书页。那些字迹在灯下微微发亮，像是等了很久，终于等到有人把它们读完。",
        "夜深了，楼下的路灯把树影投在墙上，一晃一晃的。他重新坐下来，翻到折角的那一页，接着往下读。",
        "故事里的人还在赶路，翻过一座山，又遇见一条河。而他忽然觉得，这样的夜晚，安静得刚刚好。",
    )

    BoxWithConstraints(modifier.clip(RoundedCornerShape(cornerRadius)).background(bg)) {
        val s = scaleOf(maxWidth.value)
        if (transparent) {
            Box(Modifier.fillMaxSize().background(wallpaperBrush(primary, surface, dark)))
        }
        if (bgImage != null) {
            Image(
                bitmap = bgImage, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(), alpha = imageAlpha,
            )
        }
        Column(Modifier.fillMaxSize()) {
            StatusBarMock(text.copy(alpha = 0.62f), s, time = "21:36")
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(
                    start = (padL * s).dp, end = (padR * s).dp, top = (padT * s).dp,
                )
            ) {
                if (showHeader) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "第一章  远行", color = headerColor, fontSize = (headerSize * s).sp,
                            fontFamily = fontFamily,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Text("21:36", color = headerColor, fontSize = (headerSize * s).sp, fontFamily = fontFamily)
                    }
                    Spacer(Modifier.height((10 * s).dp))
                }
                if (titleMode != 2) {
                    Text(
                        "第一章  远行",
                        color = titleColor,
                        fontSize = (titleSize * s).sp,
                        lineHeight = (titleSize * 1.35f * s).sp,
                        fontWeight = titleWeight,
                        fontFamily = fontFamily,
                        textAlign = if (titleMode == 1) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(((titleSize * 0.5f + (reader?.titleBottomSpacing ?: 0)) * s).dp))
                }
                for ((i, p) in paras.withIndex()) {
                    val content = buildAnnotatedString {
                        append(indent)
                        if (i == 0) {
                            val mark = "云层压得很低"
                            val at = p.indexOf(mark)
                            append(p.substring(0, at))
                            withStyle(
                                SpanStyle(
                                    color = accent,
                                    textDecoration = if (underlineMode == 1) TextDecoration.Underline else null,
                                )
                            ) { append(mark) }
                            append(p.substring(at + mark.length))
                        } else {
                            append(p)
                        }
                    }
                    Text(
                        content,
                        color = text,
                        fontSize = (fontSize * s).sp,
                        lineHeight = (lineHeightSp * s).sp,
                        fontWeight = bodyWeight,
                        fontFamily = fontFamily,
                        letterSpacing = (fontSize * letterSpacingEm * s).sp,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (i != paras.lastIndex) Spacer(Modifier.height((((paraSpacing + 2) * s).dp)))
                }
            }
            if (showFooter) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = ((padL + 4) * s).dp, vertical = (8 * s).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("12%", color = footerColor, fontSize = (footerSize * s).sp, fontFamily = fontFamily)
                    Spacer(Modifier.weight(1f))
                    Text("第 3/24 页", color = footerColor, fontSize = (footerSize * s).sp, fontFamily = fontFamily)
                    Spacer(Modifier.weight(1f))
                    Text("21:36", color = footerColor, fontSize = (footerSize * s).sp, fontFamily = fontFamily)
                }
            }
        }
    }
}

@Composable
fun ColorDots(colors: List<Color>, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        for (c in colors) {
            Box(
                Modifier.size(size).clip(CircleShape).background(c)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f), CircleShape)
            )
        }
    }
}

@Composable
fun NoteCard(text: String, modifier: Modifier = Modifier, isWarning: Boolean = false) {
    val container = if (isWarning) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f) else MaterialTheme.colorScheme.surfaceContainer
    val content = if (isWarning) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = container, shape = RoundedCornerShape(14.dp), modifier = modifier.fillMaxWidth()) {
        Text(text, color = content, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
    }
}

/** 主题来源的小徽标。 */
@Composable
fun SourceBadge(theme: UnifiedTheme, modifier: Modifier = Modifier) {
    val color = when (theme.source) {
        com.yuemei.themebridge.model.AppKind.MD3 -> Color(0xFF1F6B57)
        com.yuemei.themebridge.model.AppKind.ARC -> Color(0xFF7A4B9E)
        com.yuemei.themebridge.model.AppKind.REEDEN -> Color(0xFFB4532A)
        com.yuemei.themebridge.model.AppKind.READINGO -> Color(0xFF2C6B9E)
        else -> Color(0xFF666666)
    }
    Surface(color = color.copy(alpha = 0.12f), shape = RoundedCornerShape(6.dp), modifier = modifier) {
        Text(
            theme.source.short, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 主题的迷你色板（主色 / 背景 / 卡片 / 文字 / 顶底栏）。 */
fun paletteOf(theme: UnifiedTheme, dark: Boolean): List<Color> {
    val m = if (dark) theme.dark else theme.light
    return listOf(
        m.primary.toComposeColor(Color(0xFF6750A4)),
        m.background.toComposeColor(Color(0xFFFAF8F4)),
        m.surface.toComposeColor(Color(0xFFE8E4DC)),
        m.onBackground.toComposeColor(Color(0xFF282624)),
        m.bottomBar.toComposeColor(Color(0xFFE0DDD6)),
    )
}
