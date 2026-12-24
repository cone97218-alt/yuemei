package com.yuemei.themebridge.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** 支持的美化来源/目标软件。 */
@Serializable
enum class AppKind(val label: String, val short: String) {
    MD3("开源阅读 MD3 版", "MD3"),
    ARC("阅读 ARC / Sigma", "ARC"),
    REEDEN("Reeden", "Reeden"),
    READINGO("Readingo", "Readingo"),
    UNKNOWN("未知来源", "未知");

    companion object {
        fun fromName(name: String): AppKind = entries.firstOrNull { it.name == name } ?: UNKNOWN
    }
}

/** 应用界面的一套配色（浅色或深色）。颜色统一存为 #AARRGGBB 或 #RRGGBB 字符串。 */
@Immutable
@Serializable
data class ModeColors(
    val primary: String? = null,
    val secondary: String? = null,
    val background: String? = null,
    val surface: String? = null,
    val onBackground: String? = null,
    val onSurfaceVariant: String? = null,
    val outline: String? = null,
    val bottomBar: String? = null,
    /** 书架底色（Reeden shelfColor / ARC shelfColor / MD3 bookshelfCardColor）。 */
    val shelf: String? = null,
    /** 分割线颜色（Reeden dividerColor / MD3 itemDividerColor）。 */
    val divider: String? = null,
    /** 输入框/搜索框底色（Reeden inputBackgroundColor / searchFieldBackgroundColor）。 */
    val inputBackground: String? = null,
    /** 背景透明（MD3 的 themeBackgroundColor=0 表示透明底，由背景图/壁纸透出）。 */
    val backgroundTransparent: Boolean = false,
) {
    fun isEmpty(): Boolean = listOf(
        primary, secondary, background, surface, onBackground, onSurfaceVariant, outline, bottomBar,
        shelf, divider, inputBackground,
    ).all { it.isNullOrBlank() }
}

/** 阅读页（正文）单套配色。 */
@Immutable
@Serializable
data class ReaderMode(
    val bgColor: String? = null,
    val bgImage: String? = null,
    val textColor: String? = null,
    val accentColor: String? = null,
    val bgAlpha: Int = 100,
)

/** 阅读页样式（日/夜）。 */
@Immutable
@Serializable
data class ReaderStyle(
    val light: ReaderMode = ReaderMode(),
    val dark: ReaderMode = ReaderMode(),
    val fontSize: Int? = null,
    val lineSpacing: Int? = null,
    val paragraphSpacing: Int? = null,
    val bold: Boolean? = null,
    val paddingLeft: Int? = null,
    val paddingRight: Int? = null,
    /** 字间距（em，即相对字号倍率，0.05 表示 0.05em；MD3/legado letterSpacing 原生单位）。 */
    val letterSpacing: Float? = null,
    /** 段首缩进字符串（MD3 paragraphIndent，如 "　　"）。 */
    val paragraphIndent: String? = null,
    /** 章节标题位置：0 居左 / 1 居中 / 2 隐藏（MD3 titleMode）。 */
    val titleMode: Int? = null,
    /** 标题字号：titleSizeRelative 为 true 时是相对正文的偏移，否则是绝对 sp（MD3 titleSize）。 */
    val titleSize: Int? = null,
    val titleSizeRelative: Boolean? = null,
    val titleBold: Boolean? = null,
    /** 翻页动画（MD3 PageAnim：0 覆盖 1 滑动 2 仿真 3 滚动 4 淡入 5 无）。 */
    val pageAnim: Int? = null,
    /** 正文字重 100..900（如 400/700），优先于 bold 写入 textBold。 */
    val textWeight: Int? = null,
    /** 标题字重 100..900，优先于 titleBold 写入 titleBold。 */
    val titleWeight: Int? = null,
    val paddingTop: Int? = null,
    val paddingBottom: Int? = null,
    val titleTopSpacing: Int? = null,
    val titleBottomSpacing: Int? = null,
    val bgAlphaNight: Int? = null,
    val headerMode: Int? = null,
    val footerMode: Int? = null,
    val headerFontSize: Int? = null,
    val footerFontSize: Int? = null,
    val tipHeaderColor: String? = null,
    val tipFooterColor: String? = null,
    val tipHeaderColorNight: String? = null,
    val tipFooterColorNight: String? = null,
    val titleColor: String? = null,
    val titleColorNight: String? = null,
    val underlineColor: String? = null,
    val underlineColorNight: String? = null,
    /** 下划线模式：0 无 1 实线 2 虚线（同时兼容 MD3 underline/dottedLine）。 */
    val underlineMode: Int? = null,
    val underlineStrokeWidth: Float? = null,
    val underlineDashLength: Float? = null,
    val underlineExtend: Boolean? = null,
    /** 原始 readConfig.json 文本（MD3 或 ARC 排版），用于保留 highlightRules、页眉页脚栏位等未展开字段。 */
    val rawLayoutJson: String? = null,
    /** rawLayoutJson 所属排版格式：MD3 或 ARC。 */
    val rawLayoutKind: AppKind? = null,
) {
    fun isEmpty(): Boolean =
        light == ReaderMode() && dark == ReaderMode() && fontSize == null && lineSpacing == null &&
            paragraphSpacing == null && bold == null && paddingLeft == null && paddingRight == null &&
            letterSpacing == null && paragraphIndent == null && titleMode == null && titleSize == null &&
            titleSizeRelative == null && titleBold == null && pageAnim == null && rawLayoutJson == null &&
            textWeight == null && titleWeight == null && underlineMode == null
}

/** 主题携带的图片/字体资源，值为主题目录内的文件名。 */
@Immutable
@Serializable
data class ThemeAssets(
    val bgLight: String? = null,
    val bgDark: String? = null,
    val panelLight: String? = null,
    val panelDark: String? = null,
    val bookInfoLight: String? = null,
    val bookInfoDark: String? = null,
    /** 键为 navigation.home / bookshelf / explore / rss / my（及 *.selected）。 */
    val navIcons: Map<String, String> = emptyMap(),
    val coverLight: List<String> = emptyList(),
    val coverDark: List<String> = emptyList(),
    val font: String? = null,
)

/** MD3 应用外观设置（底栏/顶栏/封面等，用于预览与还原 MD3 实际观感）。 */
@Immutable
@Serializable
data class Md3UiStyle(
    val showHome: Boolean = true,
    val showDiscovery: Boolean = true,
    val showRss: Boolean = true,
    val showBottomView: Boolean = true,
    val navOrder: List<String> = listOf("home", "bookshelf", "explore", "rss", "my"),
    /** auto 仅选中项显示文字 / labeled 全部显示 / unlabeled 只显示图标。 */
    val labelVisibilityMode: String = "auto",
    val useFloatingBottomBar: Boolean = true,
    val liquidGlass: Boolean = true,
    val bottomBarOpacity: Int = 94,
    val bottomBarBlurAlpha: Int = 40,
    val topBarBlurRadius: Int = 29,
    val topBarBlurAlpha: Int = 73,
    val topBarOpacity: Int = 100,
    val showStatusBar: Boolean = true,
    val coverShowName: Boolean = false,
    val coverShowAuthor: Boolean = false,
    val coverShowShadow: Boolean = false,
    val coverShowStroke: Boolean = true,
    val defaultHomePage: String = "bookshelf",
)

/** 统一主题模型：所有软件的美化先解析成它，再导出成目标软件格式。 */
@Immutable
@Serializable
data class UnifiedTheme(
    val id: String,
    val name: String,
    val author: String = "",
    val description: String = "",
    val source: AppKind = AppKind.UNKNOWN,
    val sourceFormat: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val light: ModeColors = ModeColors(),
    val dark: ModeColors = ModeColors(),
    val reader: ReaderStyle? = null,
    val assets: ThemeAssets = ThemeAssets(),
    val tags: List<String> = emptyList(),
    val favorite: Boolean = false,
    /** 导入/转换时产生的提示、降级说明或丢失项。 */
    val notes: List<String> = emptyList(),
    /** 卡片圆角（dp），来自 Reeden cardRadius；null 表示不覆盖 MD3 默认圆角。 */
    val cardRadius: Float? = null,
    /** 卡片描边：Reeden cardBorder / MD3 overrideBaseCardBorder。 */
    val cardBorder: Boolean = false,
    /** 卡片描边颜色；null 时用 outline。 */
    val cardBorderColor: String? = null,
    /** 应用背景图模糊半径（Reeden backgroundImageBlur / MD3 bgImageBlurring）。 */
    val bgBlur: Int? = null,
    /** 容器背景图不透明度 0..100（MD3 appColumnBackgroundOpacity）。 */
    val containerBgOpacity: Int? = null,
    /** 卡片容器不透明度 0..100（MD3 containerOpacity）。 */
    val containerOpacity: Int? = null,
    /** 原始导入包文件名（用于把原始主题包交给高精度转换引擎，避免 IR 往返丢失高亮规则等细节）。 */
    val sourceFileName: String? = null,
    /** 原始 MD3 主题 manifest.config 的 themeMode（"0" 跟随系统 / "1" 仅日间 / "2" 仅夜间）。 */
    val themeModeHint: String? = null,
    /** MD3 应用主题包文件名（主题目录内，如 md3_theme.zip）。 */
    val md3ThemePkg: String? = null,
    /** MD3 阅读排版包文件名（主题目录内，如 md3_layout.zip）。 */
    val md3LayoutPkg: String? = null,
    /** MD3 外观设置（仅 MD3 来源主题有值）。 */
    val md3: Md3UiStyle? = null,
) {
    /** 是否携带 MD3 包（应用主题 / 阅读排版）。 */
    fun hasMd3Packages(): Boolean = source == AppKind.MD3 && (!md3ThemePkg.isNullOrBlank() || !md3LayoutPkg.isNullOrBlank())
}

/** 转换产物。 */
data class GeneratedFile(
    val name: String,
    val path: String,
    val mime: String,
    val label: String,
)

data class ConversionOutcome(
    val files: List<GeneratedFile>,
    val notes: List<String>,
)

/** 链接收件箱里的一条记录。 */
data class InboxLink(
    val raw: String,
    val url: String,
    val kind: LinkKind,
    val title: String,
    val hint: String,
    /** 分享提取码/密码（从 URL 的 pwd 参数或分享文案“提取码：xxxx”中自动识别）。 */
    val password: String? = null,
)

enum class LinkKind {
    DIRECT_FILE, LEGADO_SCHEME, BAIDU, QUARK, XUNLEI, ALIYUN, PAN123, LANZOU, OTHER,
    UC, LANZOU_YX, C189, C139, PAN115, FEIJIPAN, FEISHU,
}
