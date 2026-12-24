# 阅美 · 阅读美化转换站（YueMei）

一个 Android 应用：把开源阅读系各版本（MD3 / 阅读 ARC / Reeden / Readingo）的「美化」统一解析、预览、归档，并优先转换成 **MD3（legado-with-MD3）** 可用的主题包与阅读样式包。

> 包名 `com.yuemei.themebridge`，Kotlin + Jetpack Compose（Material 3），minSdk 26 / targetSdk 35。

---

## 1. 先说调研结论：这四款软件的「美化」到底长什么样

| 软件 | 实际项目 | 美化体系 | 可导入的格式 | 关键结论 |
|---|---|---|---|---|
| **MD3** | `HapeLee/legado-with-MD3`（开源阅读的 Material Design 3 重绘版） | ① 应用界面主题（Material You 自定义配色/背景/导航图标/封面图集/字体）② 阅读页样式（正文背景、文字色、强调色、排版） | ① 主题包 `.zip`（`manifest.json` + `assets/…`）② 旧版主题 `.json`（`ThemeExportData`，资源 base64 内嵌）③ 阅读样式包 `.zip`（`readConfig.json` + 背景图） | `appTheme="12"` 才是自定义配色；`themeMode` 0=跟随系统 1=浅色 2=深色；自定义配色需 Android 12+ |
| **阅读 ARC** | 阅读 Archive → 现 `rimvoid/legado`（阅读 Sigma）；`refgd/legado`（阅读 R）继承其主题体系 | 应用界面主题（主色/强调色/背景/底栏/卡片/面板背景/字体/圆角） | ① 主题包 `.zip`（`theme.json` = `Package{name, dirName, isNightTheme, updatedAt, config}` + `background.*` 等资源）② 配色 JSON（`ThemeConfig.Config` 对象或数组） | 一个主题包只能是**日间或夜间单模式**；它自带 Reeden `.red` 导入器（见下文） |
| **Reeden** | `reeden-org/reeden-app`（闭源跨平台阅读器） | ① 应用主题（配色/壁纸/卡片/弹窗/底栏…）② 阅读主题（独立的一套，另有 reader_schema） | `.red` 主题包：4 字节魔数 `RED4` + zip（`theme.json{name, light, dark}` + `light/theme_bg.img`、`dark/theme_bg.img`、`cover_gallery/…`、`navbar_pack/…`、`reader_schema/…`）；或 4 字节头 + gzip(JSON) 分享包（`{version,type:"theme",data:[…]}`，背景图 base64 内嵌） | 主题包**不包含字体**（只记字体名）；有 `RED\x10` 私有加密包，工具无法解析 |
| **Readingo**（用户说的 Reading Go） | `me.zhj.reading`（AnyView 重制版，闭源） | 24 套内置「颜色+纹理」阅读主题、自定义背景/字体/UI 主题 | **没有公开的主题导出/导入格式**，社区美化基本是「截图 + 背景图 + 字体」 | 只能通过截图/预览图**自动取色**近似还原配色，无法做到无损迁移 |

补充：

- 「官方版」开源阅读（gedoor/legado）的主题是另一套 `ReadTheme` JSON，和 MD3 互不兼容；本工具不处理官方版主题。
- 小红书上所谓「MD3 主题」「ARC 主题」多数是上面格式的 zip 包或 JSON，部分作者会把多套主题打成一个外层 zip，本工具会自动在压缩包里找 `manifest.json` / `theme.json` / `readConfig.json`。
- 网盘（百度/夸克/迅雷/阿里/123/蓝奏）分享页需要登录和客户端，本工具**不绕过也不破解**，只做链接识别、直达对应 App、下载后一键归档。

### 统一模型（IR）

所有来源都先解析成 `UnifiedTheme`：

```
UnifiedTheme
├─ light / dark : ModeColors（primary, secondary, background, surface, onBackground, onSurfaceVariant, outline, bottomBar）
├─ reader       : ReaderStyle（light/dark 的 bgColor、bgImage、textColor、accentColor、bgAlpha + 字号/行距/段距/加粗）
├─ assets       : bgLight/bgDark、panelLight/panelDark、bookInfoLight/Dark、navIcons[10 个导航位]、coverLight/Dark、font
└─ notes        : 解析/降级说明（哪些字段没映射、哪些是自动派生）
```

### 字段映射（→ MD3）

| 统一模型 | MD3 主题字段 |
|---|---|
| `light.primary` / `dark.primary` | `themeColor` / `themeColorNight`，同时写 `cPrimary` / `cNPrimary` |
| `light.bottomBar` / `dark.bottomBar`（各来源的栏色） | `secondaryThemeColor` / `secondaryThemeColorNight`（MD3 实际用 secondary 画顶栏与底栏） |
| 有背景图时 | `enableBlur=true`、`enableProgressiveBlur=true`、`bottomBarOpacity=35`、`topBarBlurAlpha=73` → 顶/底栏毛玻璃 |
| `light.background` / `dark.background` | `themeBackgroundColor` / `themeBackgroundColorNight` |
| `light.surface` / `dark.surface` | `labelContainerColor` / `labelContainerColorNight` |
| `light.onBackground` / `dark.onBackground` | `primaryTextColor` / `primaryTextColorNight` |
| `light.onSurfaceVariant` / `dark.onSurfaceVariant` | `secondaryTextColor` / `secondaryTextColorNight` |
| `assets.bgLight/bgDark` | `assets/background/light.*`、`assets/background/dark.*`（键 `background.light/dark`） |
| `assets.panelLight/Dark` | `assets/container/large/…`（键 `container.large.light/dark`） |
| `assets.navIcons` | `assets/navigation/home[-selected].*` 等 10 个键 |
| `assets.coverLight/Dark` | `coverAlbums[0]` + `cover-albums/album_0/{light,dark}/image_N.*` |
| `assets.font` | `assets/fonts/app.*`（键 `font.app`） |
| `reader` | 单独的阅读样式包 `readConfig.json`：`bgStr/bgStrNight`、`textColor/textColorNight`、`textAccentColor/textAccentColorNight`、`bgType`、`bgAlpha`、`textSize`、`lineSpacingExtra`、`paragraphSpacing`、`textBold`、`darkStatusIcon*` |

MD3 导出会固定写 `appTheme="12"`（Custom 自定义配色）、`themeMode="0"`（跟随系统）、`enableDeepPersonalization=true`，并补全 `ThemeExportData` 的全部字段（Gson 反序列化不会用 Kotlin 默认值，缺字段会变 null/0，所以必须写全）。

### 各来源 → MD3 的降级说明

- **ARC → MD3**：ARC 单模式包会派生另一模式（`ColorUtils.deriveFrom`）；背景模糊、透明导航栏、圆角缩放等 ARC 专有项在 MD3 没有对应字段，会在主题详情里列出来。卡片色 → `labelContainerColor`，`uiFontColor` → `primaryTextColor`，`panelBorderColor` → `outline`。
- **Reeden → MD3**（v1.1.0 重写，依据真实主题包结构：`RED`+版本号的 zip、`light/dark` variant、固定路径图片、MD5 图片引用、`reader_schema/<id>/schema.json`）：

  | Reeden 字段 | MD3 字段 | 说明 |
  |---|---|---|
  | `primaryColor` | `themeColor` / `themeColorNight`、`cPrimary` / `cNPrimary` | Reeden 用它填充按钮和选中态，对应 MD3 主色；对比度不足时自动调明度 |
  | `accentColor` | 阅读样式 `textAccentColor` / `...Night` | MD3 自定义配色没有独立强调色字段，界面强调色用 `primaryColor`；accent 只进阅读样式与 IR |
  | `backgroundColor` | `themeBackgroundColor` / `...Night` | 带透明度时先合成到不透明底色 |
  | `foregroundColor` | `primaryTextColor` / `...Night` | 与背景对比度 < 4.5 时换成可读前景 |
  | `mutedForegroundColor` | `secondaryTextColor` / `...Night` | 对比度 < 3 时向正文色靠拢 |
  | `cardColor`（`mutedColor` 兜底） | `labelContainerColor` / `...Night` | **保留半透明**（Reeden 常见 `#9FFFECEF` 浮在壁纸上，MD3 自定义配色下卡片/容器就是 labelContainer） |
  | `tabBackgroundColor`（`mutedColor`、`cardColor` 兜底） | `secondaryThemeColor` / `...Night` | **MD3 顶栏/底栏底色**（`GlassDefaults.secondaryColorOr`、`AppNavigationBar.hasCustomSecondary`）；带背景图时再叠加 `enableBlur` 毛玻璃 |
  | `borderColor`（`dividerColor` 兜底） | `outline`（IR） | MD3 自定义配色的 outline 固定，仅影响预览/ARC 导出 |
  | `shelfColor` | `bookshelfCardColor` / `...Dark` | 书架底色 |
  | `dividerColor` | `enableItemDivider=true` + `itemDividerColor` | |
  | `inputBackgroundColor` / `searchFieldBackgroundColor` | `bookInfoInputColor` | |
  | `cardRadius` | `overrideBaseCardCornerRadius=true` + `baseCardCornerRadius` | 0–40 之间才采用 |
  | （MD3 → MD3） | `containerOpacity`、`bgImageBlurring`、`overrideBaseCardBorder`、`appColumnBackgroundOpacity` 往返保留 | |
  | `cardBorder` + `borderColor` | `overrideBaseCardBorder=true` + `baseCardBorderColor` / `...Night` | 卡片描边 |
  | `backgroundImageBlur` | `bgImageBlurring` / `bgImageNBlurring` | 应用背景图模糊（0–30） |
  | `layoutConfig.letterSpacing` | 阅读样式 `letterSpacing` | |
  | `layoutConfig.paragraphIndent` | 阅读样式 `paragraphIndent` | defaults/double→"　　"、single→"　"、none→"" |
  | `layoutConfig.titleAlign` / `txtTitleFontSizeDiff` / `titleBoldEnabled` | `titleMode` / `titleSize`+`titleSizeRelative` / `titleBold` | 标题位置、相对字号、粗细 |
  | `layoutConfig.turnPageType` | `pageAnim` | simulation→2、cover→0、slide→1、scroll→3、fade→4、none→5 |
  | `layoutConfig.textFontWeight` / `fontBold` | `textBold` | ≥600 视为粗体 |
  | `backgroundImage` + `light|dark/theme_bg.img` | `background.light` / `background.dark` 资源 | 字段为 null 才视为无图 |
  | `cardBackgroundImage` + `light|dark/card_bg.img` | `container.large.light/dark` + `enableContainerBackgroundImage=true` | 卡片背景图（不开开关不显示） |
  | `coverGalleryId` + `cover_gallery/<id>/` | `coverAlbums` | 按文件名数字序（1、2、10），跳过 json |
  | `navbarPackId` + `navbar_pack/<id>/<tab>_normal|_selected` | `navigation.*`（10 个键） | bookshelf→bookshelf、home→explore、feature→rss、settings→my；SVG 跳过并提示；MD3「首页」无对应图标 |
  | `readerColorSchemaId` + `reader_schema/<id>/schema.json` | MD3 阅读样式包 `readConfig.json` | `backgroundColor→bgStr`、`textColor→textColor`、`primaryColor→textAccentColor`、`bg.img→bgType=2`、`backgroundImageOpacity→bgAlpha`、`layoutConfig.fontSize→textSize`、`lineSpacing→lineSpacingExtra`、`paragraphSpacing→paragraphSpacing`、`paddingLeft/Right` |
  | `dark.enabled=false` | — | 残留色不可用，按浅色自动派生深色 |
  | 弹窗/菜单配色、动效、听书皮肤、启动图、卡片阴影、轮播图、字体编号 | — | MD3 无对应项，在主题详情里逐条说明 |

  反向 **MD3 → Reeden**：写入 `enabled`、MD5 大写图片引用（`backgroundImage`/`cardBackgroundImage`）、`reader_schema/<id>/schema.json + bg.img`，可被 Reeden、ARC 的导入器以及本 App 回读。
- **Readingo → MD3**：截图量化取色（4bit/通道分桶 + 频率/饱和度/对比度打分），背景色取最高频色，主色取高饱和且出现较多的色，正文色取与背景对比度 ≥4.5 的最强候选，夜间模式由浅色派生。属于近似还原。
- **MD3 → MD3**：等价于重新打包（可用于备份、改名、拆出阅读样式）。

---

## 2. 功能

1. **主题库**：导入的主题自动识别来源、生成书架/阅读页预览（日/夜切换）、色板、资源清单；支持搜索、按来源/收藏筛选、收藏、删除。
2. **转换（优先 MD3）**：
   - 转 MD3：`xxx_MD3主题包.zip` + `xxx_MD3主题.json` + `xxx_MD3阅读样式.zip`
   - 转 ARC：`xxx_ARC日间.zip`、`xxx_ARC夜间.zip`、`xxx_ARC配色.json`
   - 转 Reeden：`xxx_Reeden.red`
   - 每个产物都可一键「分享/保存」，并给出目标软件的导入步骤与降级说明。
3. **导入 / 收件箱**（解决美化分散在网盘、QQ 群的问题）：
   - 多选文件导入（`OpenMultipleDocuments`），支持系统「分享 → 阅美」与「打开方式 → 阅美」；
   - 粘贴文本/链接：自动提取 `http(s)://` 与 `legado://` 链接并归类（百度/夸克/迅雷/阿里/123/蓝奏/直链/legado）；
   - 直链、`legado://import/theme?src=…` 直接下载并导入；网盘链接一键跳到对应 App，下载后回来导入；
   - 粘贴的内容本身是主题 JSON 时直接当主题导入。

---

## 3. 工程结构

```
YueMei/
├─ app/src/main/java/com/yuemei/themebridge/
│  ├─ model/Models.kt           统一主题模型、AppKind、产物/收件箱模型
│  ├─ format/
│  │  ├─ ColorUtils.kt          颜色解析/归一化/派生（纯 Kotlin，可单测）
│  │  ├─ ZipUtils.kt            zip/gzip/图片魔数 + AssetSink/AssetSource
│  │  ├─ JsonExt.kt             org.json 扩展 + Base64（java.util.Base64）
│  │  ├─ Md3Codec.kt            MD3 主题包 / 旧 JSON / 混淆 JSON / 阅读样式解析
│  │  ├─ ArcCodec.kt            阅读 ARC 主题包 / 配色 JSON 解析
│  │  ├─ ReedenCodec.kt         Reeden .red / gzip 分享包解析
│  │  ├─ ReadingoExtractor.kt   Readingo 截图量化取色
│  │  ├─ Derive.kt              应用配色 → 阅读样式近似
│  │  ├─ ThemeDecoder.kt        按文件内容自动识别来源
│  │  └─ ThemeEncoder.kt        导出 MD3 / ARC / Reeden
│  ├─ store/ThemeStore.kt       主题库（index.json + 每主题资源目录）
│  ├─ store/ThemeRepository.kt  导入/更新/删除/转换
│  ├─ net/LinkParser.kt         链接提取与网盘分类
│  ├─ net/Downloader.kt         直链下载
│  ├─ AppViewModel.kt           状态与业务调度
│  ├─ MainActivity.kt           入口、分享/打开意图、底部导航
│  └─ ui/…                      Compose 界面（主题库/详情/转换/导入收件箱）与预览组件
├─ app/src/test/…/ConversionTest.kt   12 个转换链路单元测试（JVM，不依赖模拟器）
├─ samples/                     4 个可直接导入 App 的样例主题（ARC zip / Reeden .red / MD3 JSON / Readingo 截图）
└─ README.md
```

### 样例文件（用来快速体验）

| 文件 | 识别为 | 用途 |
|---|---|---|
| `samples/青苹果_ARC主题包.zip` | 阅读 ARC 主题包 | 体验 ARC → MD3（带背景图，自动派生夜间配色） |
| `samples/暖阳_Reeden.red` | Reeden 主题包 | 体验 Reeden → MD3（带日/夜背景与卡片背景） |
| `samples/紫调_MD3主题.json` | MD3 旧版主题 JSON | 体验 MD3 备份/重打包 |
| `samples/Readingo截图示例.png` | Readingo 截图取色 | 体验从截图还原配色 |

把文件传到手机后，在「导入」页选择文件，或直接分享给「阅美」即可。

## 4. 构建

环境：JDK 17、Android SDK（platform 35、build-tools 35.0.0）、Gradle 8.14.3。

```bash
export ANDROID_HOME=<你的 Android SDK 路径>
gradle -p YueMei assembleDebug          # 产物：YueMei/app/build/outputs/apk/debug/app-debug.apk
gradle -p YueMei testDebugUnitTest      # 跑转换链路单元测试
```

## 5. 在线更新

主题库右上角刷新按钮 → 读取 `update.json`（jsDelivr 镜像优先、raw.githubusercontent 兜底）→ 有新版本时弹窗展示更新说明 → 下载 APK 到 `Android/data/com.yuemei.themebridge/files/updates/` → 调起系统安装器（首次需允许「安装未知应用」）。

发布新版本：改 `versionCode/versionName` → 构建并覆盖 `dist/yuemei-latest.apk` → 更新根目录 `update.json` → push。

## 6. 已知限制 / 后续可做

- Readingo 只能截图取色，无法导出回 Readingo；ARC 的阅读样式（`ReadBookConfig`）尚未单独解析，用 ARC 主题配色近似生成。
- Reeden `RED\x10` 私有加密包、带密码的网盘分享、QQ 群文件无法自动处理（群文件请下载后「分享 → 阅美」）。
- Reeden 阅读背景图模糊、翻页方式、字体文件（包里只有编号）、弹窗/动效等未迁移，会在主题详情里说明。
- 后续：主题库标签/分组/导入导出备份、WebDAV 同步、ARC 阅读样式解析、多主题合集 zip 的批量拆分界面、真机 UI 回归。
