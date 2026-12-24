# 阅美（YueMei）开发交接文档

> 最后更新：2026-12-24 · 当前版本 **v1.16.2（versionCode 28）**
> 仓库：https://github.com/cone97218-alt/yuemei （默认分支 `main`）
> 安装包：`dist/yuemei-latest.apk` · 更新清单：`update.json`

---

## 1. 项目是什么

一个 Android 原生（Kotlin + Jetpack Compose）主题转换与网盘导入工具，核心能力：

1. **主题互转**：开源阅读 MD3 / 阅读 ARC / Reeden / Readingo 四类阅读美化主题互相转换（底层直接运行 Orange v2.10 同源的 `theme-converter.js`，打包在 `assets/converter/`，在无头 WebView 里执行）。
2. **主题库与预览**：导入后本地保存、书架 / 阅读页等比预览（还原 MD3 真实观感）、收藏、多选删除、主题编辑器。
3. **链接收件箱**：粘贴分享链接 → 识别网盘 → 内置目录浏览器 → 直接下载主题并自动导入；支持百度/夸克/UC/123/阿里/迅雷/115/天翼/移动/蓝奏/飞鸡等。
4. **应用内更新**：读 `update.json` → 下载 APK → 校验 → 调起系统安装器。

**重要历史决策（不要"好心"改回去）**
- 只保留 Orange 同源高精度转换，**已删除"普通转换"**。
- **已删除模板工坊、内置样例、高亮规则工具页、底部导航栏、"工具" Tab**；主题库右上角 `+` 进导入页。
- 预览的 MD3 顶栏模糊参数保持 Orange 默认：`topBarBlurRadius = 29`、`topBarBlurAlpha = 73`，不要擅自改。
- MD3 主题与阅读排版包**合并为一条主题记录**（详情页分「主题 / 文字排版」两个 Tab，可分别导入）。

---

## 2. 仓库结构

```
yuemei/
├── README.md                 # 用户向说明（功能、发版步骤）
├── HANDOFF.md                # 本文件（开发交接）
├── update.json               # App 内更新清单（版本号/说明/APK 地址）
├── dist/                     # 发布产物 yuemei-<ver>.apk、yuemei-latest.apk
├── samples/                  # 各格式样例主题
└── YueMei/                   # Gradle 工程根目录（git 仓库根也是 yuemei/）
    ├── app/build.gradle.kts  # versionCode / versionName 在这里改
    └── app/src/main/java/com/yuemei/themebridge/
        ├── MainActivity.kt           # 单 Activity，承载 Library/Inbox/Detail/Editor + Snackbar
        ├── AppViewModel.kt           # 全局状态 UiState + 几乎所有业务逻辑（最大的文件）
        ├── InstallResultReceiver.kt  # PackageInstaller 安装结果广播
        ├── model/Models.kt           # UnifiedTheme、ModeColors、ThemeAssets、Md3UiStyle、ReaderStyle、InboxLink 等
        ├── format/                   # 各格式解析/编码（纯 Kotlin，可单测）
        │   ├── ThemeDecoder.kt       # 统一入口：按文件内容魔数/结构分发
        │   ├── Md3Codec.kt / Md3Bundle.kt / ReaderLayout.kt
        │   ├── ReedenCodec.kt / RedPrivateCodec.kt（RED10）
        │   ├── ArcCodec.kt / ReadingoCodec.kt / ReadingoExporter.kt / ReadingoExtractor.kt
        │   ├── ThemeEncoder.kt / Derive.kt / ColorUtils.kt / JsonExt.kt / ZipUtils.kt
        ├── engine/JsThemeEngine.kt   # 无头 WebView 运行 assets/converter/theme-converter.js
        ├── store/
        │   ├── ThemeRepository.kt    # 导入→解码→入库、MD3 合并、转换产物落盘
        │   └── ThemeStore.kt         # 主题 JSON/资源文件存取、缓存、字体查找
        ├── net/
        │   ├── LinkParser.kt         # 链接识别、提取码提取、legado:// 处理
        │   ├── Downloader.kt / Md3Handoff.kt / UpdateChecker.kt / LocalShareServer.kt
        │   └── drive/                # 网盘
        │       ├── DriveManager.kt   # 网盘元数据、登录判定、Cookie 域名表、客户端工厂
        │       ├── DriveHttp.kt      # CookieStore / CookieVault / HTTP / 下载（流式 + 校验）
        │       ├── DriveModels.kt    # DriveNode、ShareContext、异常类型
        │       ├── BaiduClient.kt    # 百度完整链路（重点，改动最多）
        │       ├── PanClients.kt / MiscClients.kt  # 夸克/UC/123/阿里/迅雷/115/天翼/移动/蓝奏/飞鸡
        │       ├── DriveDedupe.kt    # 同主题不同版本去重
        ├── ui/
        │   ├── screens/              # LibraryScreen / InboxScreen / ThemeDetailScreen / ThemeEditorScreen
        │   │                         # DriveDialogs.kt（网盘目录弹窗 + 内置网页弹窗）
        │   │                         # RedMappingDialog.kt
        │   ├── components/           # ThemePreview.kt（预览核心）、Controls.kt、EditorControls.kt、ResultSection.kt、UpdateDialog.kt
        │   ├── widget/LoginViewportView.kt  # 桌面网页登录用的 375×675 虚拟视口（拖动/缩放/定位登录区）
        │   └── theme/AppTheme.kt
        └── assets/converter/         # Orange 同源转换引擎（theme-converter.js、jszip.js、progress-svg.js、host.html/js）
```

测试在 `app/src/test/java/com/yuemei/themebridge/`：
`ConversionTest`、`AdvancedFeaturesTest`、`DownloaderTest`、`Md3StyleDebugTest`、`Md3BundleTest`、`DriveLoginTest`、`DriveDedupeTest`（共 38 个 JVM 单测，当前全部通过）。

---

## 3. 构建与发版

### 3.1 环境

- JDK 17：`C:/Program Files/Microsoft/jdk-17.0.20.101-hotspot`
- Android SDK：`C:/Users/dday9/AppData/Local/Android/Sdk`（platform 35 / build-tools 35.0.0）
- Gradle 8.14.3（本机在 `research/gradle-dist/gradle-8.14.3/bin/gradle.bat`，或自行安装 gradle）
- 工程里 `local.properties` 的 `sdk.dir` 可能失效，用环境变量 `ANDROID_HOME` 即可。

```bash
cd yuemei/YueMei
JAVA_HOME="C:/Program Files/Microsoft/jdk-17.0.20.101-hotspot" \
ANDROID_HOME="C:/Users/dday9/AppData/Local/Android/Sdk" \
"C:/Users/dday9/WorkBuddy AI/2026-12-24-12-37-06/research/gradle-dist/gradle-8.14.3/bin/gradle.bat" \
  testDebugUnitTest assembleDebug --offline
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

> 发布用的 APK 就是 `assembleDebug` 产物（调试签名，和手机上已装版本签名一致，才能覆盖安装）。`release` 未配置签名，不要用。

### 3.2 发版步骤（每次照做）

1. 改 `YueMei/app/build.gradle.kts`：`versionCode +1`、`versionName` 递增（例如 28 → 29 / 1.16.2 → 1.16.3）。
2. 跑测试 + 构建 `assembleDebug`。
3. 复制 APK：
   ```bash
   cp app/build/outputs/apk/debug/app-debug.apk ../dist/yuemei-<ver>.apk
   cp ../dist/yuemei-<ver>.apk ../dist/yuemei-latest.apk
   cp ../dist/yuemei-<ver>.apk ../yuemei-latest.apk
   ```
4. 更新根目录 `update.json`：`versionCode`、`versionName`、`publishedAt`、`notes`（用户看到的更新说明）、`apkUrl`、`apkUrls` 四个镜像里的文件名和 tag 改成新版本。文件名必须纯 ASCII。
5. `git add -A && git commit -m "release: vX.Y.Z ..." && git push origin main`。
6. `gh release create vX.Y.Z dist/yuemei-X.Y.Z.apk --repo cone97218-alt/yuemei --title "vX.Y.Z" --notes "..."`。
7. 写工作区日志（`.workbuddy-ai/memory/YYYY-MM-DD.md`，仅本地）。

注意：
- 本仓库 git 身份已设为 `cone97218-alt <cone97218@gmail.com>`（仓库级 config）。
- 用户手机上需要**手动装一次新版**后，App 内自动更新才会正常工作；之后靠 `update.json`。
- `update.json` 检查顺序：GitHub Contents API（无 CDN 缓存，发版立刻生效）→ jsDelivr → raw.githubusercontent，取 `versionCode` 最大的一份。

---

## 4. 核心数据流

```
文件字节 ──ThemeDecoder.decode()──► UnifiedTheme（含 ThemeAssets 资源文件名）
   │                                   │
   │  按内容识别：RED 头 / gzip JSON / zip / 图片 / JSON
   │                                   ▼
   │                            ThemeRepository.importBytes()
   │                              ├─ 合并 MD3 主题包 + 排版包（同名自动合并 / 手动合并）
   │                              ├─ ThemeStore 保存 JSON + assets 资源文件到主题目录
   │                              └─ 返回 UnifiedTheme 列表 → UiState.themes → 主题库
   │
   └─ 转换：ThemeDetailScreen → AppViewModel.convertHighFidelity()
         └─ ThemeRepository.convertHighFidelity() → JsThemeEngine（无头 WebView 跑 theme-converter.js）
              └─ 输出 GeneratedFile 列表（MD3 主题包 + 排版包等）→ 自动入库/保存
```

- `UnifiedTheme` 是统一模型：`light/dark`（ModeColors）、`reader`（ReaderStyle）、`assets`（背景/底栏图标/封面/字体文件名）、`md3`（Md3UiStyle，MD3 来源时保留 UI 设置）、`source`/`sourceFormat`、`notes`。
- `ThemeStore` 里每个主题一个目录（JSON + assets），资源文件名由 `AssetSink` 生成（背景图必须用唯一文件名，否则同主题多背景会互相覆盖——这是踩过的坑）。
- `AppViewModel` 是唯一业务入口：`UiState` 是单一 state flow，UI 只读 state + 调 vm 方法。

---

## 5. 格式模块要点

| 格式 | 识别 | 关键点 |
|---|---|---|
| Reeden `.red` | `RED` + 第 4 字节 `0x04`（旧版误写 ASCII `'RED4'` 也兼容） | 第 4 字节 `0x10` 是私有加密包 `RED10`：有 `redKey`（64 hex / 32 字节 Base64）走 AES-256-GCM 解密；没有则 `RedPrivateCodec` 扫描明文图片边界 + 相邻 JSON 重建，支持 `PrivateMapping` 手动映射图片槽位 |
| Readingo | `.rgshare` / `.rgshare2`（HKDF + AES-GCM，可带密码） | 密码包导入弹密码框；导出明文/加密包；整型排版字段要取整 |
| ARC | zip 含 `appearance_kit.json`（主题）或 `readConfig.json`（排版） | 主题包内嵌多组件 zip；底栏图标支持 SVG；排版保留原始 `rawLayoutJson` 供回导 |
| MD3 | zip 含 `manifest.json`（主题包）或 `readConfig.json`（排版包） | `manifest.assets` 键名如 `navigation.home`、`font.app`、`background.light`；也兼容旧字段 `navIconHome`、`bgImageLight`；`themeBackgroundColor=0` 表示透明背景；封面 5:7；`labelVisibilityMode`、`useFloatingBottomBar` 等决定底栏样式 |
| SVG 图标 | `ZipUtils.isSvg()`（内容以 `<svg` 或 `<?xml ... <svg` 开头） | 各 Codec 用 `imageExtOrSvg()` 保存为 `.svg`，不能丢弃 |

字段换算、间距物理模型（`textHeight = size × lineHeightRatio`、Readingo `1.1×fontSize`、字距 px→em 等）见 `format/Derive.kt`、`ReadingoExporter.kt` 和 `YueMei/README.md` 的映射表；相关单测在 `ConversionTest` / `AdvancedFeaturesTest`。

### 5.1 MD3 合并与一键导入

- `Md3Bundle.baseName()/sameTheme()` 按名字归一匹配同主题的应用主题包与排版包。
- 转换 MD3 时：`convertHighFidelity` 同时产出主题包和排版包 → `repo.saveMd3Bundle()` 合并成一条记录 → `remapResultThemeId`。
- 一键导入 MD3（详情页）：`Md3Handoff` 通过包可见性 `<queries>` 查 MD3 包 + `legado://` 协议打开；主题包/排版包自动存到 `下载/阅美`。

---

## 6. 预览系统（`ui/components/ThemePreview.kt`）

- `PhoneFrame` 手机外框；`BookshelfMock` 书架（状态栏、顶栏、搜索框、3 列 5:7 封面、底栏）；`ReaderMock` 阅读页；按 360dp 宽等比缩放（`scaleOf`）。
- **MD3 底栏** `Md3BottomBar` + `BarTab`：悬浮胶囊 / 普通底栏、`labelVisibilityMode`、选中项图标+文字整组居中并随文字出现上浮（约 8.5dp，对应 MD3 `FloatingBottomBar` 24dp 图标 + 11sp/16sp 文字）；非 MD3 用 `GenericBottomBar`。
- **图标优先级**：主题资源 `nav["key.selected"] ?: nav["key"]` → 解码失败/空白时回退 `fallbackNavIcon(key)`（Material 图标，按选中态 tint）。
- **SVG 解码**：`renderSvgFile()` 用 androidsvg 1.4 光栅化，并做 `hasVisiblePixels()` 检查；空白/失败返回 `null` 回退内置图标；`currentColor` 会替换成 `#000000` 再试一次。
  ⚠️ 教训：v1.16.0 只加渲染不做空白检查，空白位图把兜底图标也盖掉了，用户看到"底栏图标全没了"。**改这里务必保留空白检测与 null 回退。**
- 缓存：`PreviewBitmaps`（32MB LruCache，key=路径:修改时间:大小:采样）、`PreviewFonts`；封面 `sampleSize=4`、小图采样；`rememberAssetImage` 命中缓存不启协程。
- 字体：`rememberThemeFont` 读 `theme.assets.font` 或 `store.findFontFile()`，`Typeface.createFromFile` → `FontFamily`。
- 透明背景主题用 `wallpaperBrush` 柔和渐变代替白底；封面不足循环复用；作者名一律不显示；书名按 `md3.coverShowName`。

---

## 7. 网盘模块（`net/drive/`）

### 7.1 通用

- `DriveManager`：`clientFor(kind)`、`loginUrlFor(kind)`、`needsDesktopUa`（百度/夸克/UC 用桌面 UA）、`cookieDomains(kind)`、`loggedIn(kind, cs)`（百度看 `BDUSS` 等）、`newSession()` 从 `CookieVault` 载入 Cookie。
- `CookieVault`：按网盘存 SharedPreferences `netdisk_cookies_v1`，同时同步注入 WebView `CookieManager`；`syncFromWebViewAll` 先 `flush()` 再遍历相关域名合并。
- `DriveHttp`：`request()`（自动带 Cookie、吸收 Set-Cookie、跟重定向）；`downloadCandidates()` 按候选通道依次 `streamDownload`（**不再单独 probe**，在流式下载开头校验状态码、Content-Type、文件头是否 HTML/JSON 错误页，失败换下一个候选）；`uniqueFile` 防重名。
- 异常：`PasswordRequiredException`、`LoginRequiredException`、`WebViewTakeoverException`。

### 7.2 百度（`BaiduClient.kt`，重点）

**会话上下文 `ShareContext.ctx`**：`surl`、`shareid`、`uk`、`bdstoken`、`acct_bdstoken`、`sekey`、`verified`、`ownDirReady`。

- **目录 `list()`**：`ensureMeta`（抓分享页 shareid/uk/bdstoken）→ 有提取码则 `ensureVerified`（`/share/verify` 拿 `BDCLND`）→ 已登录优先 `share/list`，未登录优先 `wxlist`，互备；**自动翻页**（每页 100，最多 10 页）。
- **账号 bdstoken**：`accountBdstoken()` 用 `gettemplatevariable` 取当前登录账号 token（分享页抓到的可能是匿名/旧值，转存会失败）；失败 errno -6/-7/3/-20 抛登录失效。
- **单文件下载 `download()`**：已登录 → 临时转存到 `/阅美临时下载` → `filemetas` 取 dlink → `locatedownload`/直接 PCS 备用 → `downloadCandidates`；失败回退 `sharedownload`；`finally` 异步删除临时文件。未登录 → `sharedownload` 失败则提示登录。
- **批量 `downloadBatch()`**：
  - 每块 20 个文件调用 `transferBatch()`；整块失败时**拆半递归重试**定位问题文件；登录失效/受限/空间不足立即置 `fatal` 停止，不再空转。
  - 转存成功后 `listOwnDir` 建立 path→fs_id、name→对象映射（转存响应缺 `extra.list` 时按文件名兜底）；`fetchFileMetas` 一次取全部 dlink；块内 **3 并发** `Semaphore(3)` + `Dispatchers.IO` 下载。
  - `report()` 保证每个节点恰好回调一次 `onNodeDone`；结束时未上报节点补失败（统计完整）。
  - 取消：`isCancelled()` 每步检查。
- **错误文案**：统一 `Throwable.errText()`（message 为空回退类名），转存错误带 errno/HTTP 状态/响应片段，不要退回只显示 `null`。
- `ensureOwnDir`：`create` 返回 0/-8/2 或提示"已存在"视为就绪；否则 `listOwnDir` 成功也视为就绪（**不要用 `msg.contains("存在")`**，会误匹配"文件不存在"）。
- 批量入口在 `AppViewModel.startBatchDownload()`：并行展开目录（`expandDriveFolderTree`，`Semaphore(5)` + 写回 `folderCache`）→ 可选 `DriveDedupe.pickUnique()` 去重 → `BaiduClient.downloadBatch` 或通用逐个下载 → `handleDone` 解析导入（`repo.importBytes`）→ 汇总成功/失败数。

### 7.3 内置网页（`DriveDialogs.kt` 的 `WebViewOverlayDialog` + `LoginViewportView`）

- **登录模式**（`forLogin=true`）：百度打开桌面版 `https://pan.baidu.com/`，桌面 UA，`LoginViewportView` 提供 375×675 虚拟视口（拖动/双指缩放/聚焦登录区，`useDesktopPage`/`useFullPage`/`toggleFocus`）；自动点"短信/账号登录"标签；每 700ms 轮询 Cookie，检测到登录态自动 `onLoginDetected` 保存并关网页。另有手机版短信/密码登录入口。
- **网页下载模式**（`forLogin=false`）：
  - `DownloadListener` → `vm.onWebViewDownloadCaptured()`：**不关闭网页**，任务进 `UiState.webDownloads`（`WebDownloadTask`：queued/downloading/importing/done/failed），`webDownloadMutex` 串行后台下载 → `repo.importBytes` 导入 → 更新任务与全局 message。
  - 弹窗顶部 `WebDownloadPanel` 显示进行中/已完成任务（最多 3 条、可清除已完成）；同一 URL 进行中会去重。
  - `WebChromeClient` 处理 `onJsAlert`/`onJsConfirm` → Compose `AlertDialog` 显示（之前没处理导致百度页面弹窗变成"很宽很矮的空白条"）。
  - 其他拦截：不跳网盘 App 协议；登录时拦截 `/disk` 首页；拦截百度 App 下载引导。
- **已知限制**：百度网页版里的"批量下载"是百度页面自身脚本/接口限制（报 `network online thread exception`），App 无法绕过；批量请用目录弹窗的 API 批量（已登录时）或网页里逐个点文件。

### 7.4 其他网盘

`PanClients.kt`（夸克/UC、123、阿里、迅雷、115）、`MiscClients.kt`（天翼、移动、蓝奏、飞鸡）：各自实现 `list()`/`download()`；蓝奏含 `acw_sc__v2` 计算。改动这些需真机验证，单测覆盖有限。

---

## 8. 更新与安装

- `UpdateChecker` 并行请求三个 `update.json` 地址取最高 `versionCode`；`UpdateDialog` 展示说明与进度。
- `downloadUpdate` 下载到 `files/updates/` → `verifyUpdateApk` 校验长度、包名、versionCode 更高 → 主路径 `FileProvider` `ACTION_VIEW` 从 Activity 拉起系统安装器（`attachActivity`），兜底 `PackageInstaller` 会话（`EXTRA_INTENT` 拉起确认界面 + `InstallResultReceiver` + 6 秒无回调切换 FileProvider）。
- `res/xml/file_paths.xml` 已映射 `updates/`；`AndroidManifest.xml` 有 `REQUEST_INSTALL_PACKAGES`、`InstallResultReceiver`、`<queries>`（MD3 包、legado scheme）。

---

## 9. 测试

```bash
gradle -p YueMei testDebugUnitTest --offline
```
- `ConversionTest`：RED/MD3/ARC/Readingo 互转、字段映射、间距/字重/字距等。
- `AdvancedFeaturesTest`：高级选项、RED 图片映射、高亮规则、输入检查。
- `Md3BundleTest` / `Md3StyleDebugTest`：MD3 合并与 UI 样式解析。
- `DriveLoginTest`：登录判定、Cookie 域名、链接解析等。
- `DriveDedupeTest`：同主题去重 key/评分。
- `DownloaderTest`：下载器。

改核心逻辑（尤其字段换算、去重、登录判定）先跑测试；新增逻辑尽量补纯 Kotlin 单测（Android 依赖用 `org.json` 测试实现）。

---

## 10. 踩过的坑 / 注意事项

1. **预览底栏图标**：SVG 渲染结果可能全透明，必须检测可见像素并回退内置图标（v1.16.0 回归、v1.16.1 修复）。
2. **百度转存 token**：不要用分享页抓的 `bdstoken` 做转存，必须用账号级 `gettemplatevariable`；token 失效要清缓存重试一次。
3. **百度临时目录**：`/阅美临时下载`，转存 `ondup=newcopy`，下载/失败后清理；`ensureOwnDir` 不要宽松匹配错误文案。
4. **异常 message 可能为 null**：所有面向用户的错误都要 `errText()`，否则显示 "null"。
5. **下载不要每个文件先 Range 探测**：直接流式下载并在开头校验内容，省一次 RTT。
6. **内置网页 JS 弹窗**：必须设置 `WebChromeClient` 处理 alert/confirm，否则空白条。
7. **背景图重名**：导出/保存资源必须唯一文件名。
8. **Gradle 增量缓存**：偶尔出现改动后仍显示 UP-TO-DATE，用 `--rerun-tasks` 强制重编译。
9. **发布 APK 用 debug 签名**，保证能覆盖安装；`versionCode` 每次必须递增。
10. **不要恢复已删除的功能**（普通转换、模板工坊、工具页、底栏导航、内置样例）。

---

## 11. 已知限制 / 后续可做

- 网页版百度批量下载不可用（百度页面限制）；API 批量依赖登录态与账号权限（非会员大文件/限流可能失败，会给出具体错误）。
- Readingo 只能截图取色，无法导出回 Readingo；ARC 阅读样式 `ReadBookConfig` 未单独解析，用配色近似。
- 主题库标签/分组/备份、WebDAV 同步、多主题合集拆分界面、真机 UI 回归测试尚未做。
- **候选新功能（待实现，用户要求优先做方案 2 Shizuku）**：小红书 Word 文档网盘链接提取，详见第 13 节。

---

## 12. 版本历史（简）

| 版本 | versionCode | 主要内容 |
|---|---|---|
| v1.7.0 | - | 对标 Orange v2.10：高精度引擎、加密包、RED10、全字段映射、网盘直下 |
| v1.8.0 | - | 高级选项、输入检查、RED 图片映射、高亮规则、模板工坊、编辑器 |
| v1.9.0 | - | 修复应用内更新安装（PackageInstaller + 校验）；导入改为 `+` 入口 |
| v1.10.0 | - | 统一 Orange 引擎、删除普通转换/模板工坊/内置样例、主题库多选 |
| v1.11.0 | - | 删除工具页与底部导航 |
| v1.11.1 | - | 一键导入 MD3 用排版包 + 唯一背景名；`<queries>` 修复打开 MD3 |
| v1.12.0 | - | MD3 主题+排版合并；预览重做；FileProvider 更新安装 |
| v1.13.0/1 | - | 预览还原 MD3 底栏/5:7 封面/透明背景、缓存、字体、滚动位置 |
| v1.14.0/1 | - | 底栏上浮、隐藏作者、字体兜底、性能；百度短信登录 |
| v1.15.0/1 | - | 百度登录自动完成、批量下载、桌面网页版登录对齐 Orange |
| v1.16.0 | 26 | 转存已存在修复、目录缓存、跨文件夹批量+去重、SVG 底栏图标 |
| v1.16.1 | 27 | 修复 SVG 空白位图盖兜底图标；百度账号 bdstoken、并行展开、并发下载、错误明细、列表翻页 |
| v1.16.2 | 28 | 内置网页下载不关页面+任务面板；WebChromeClient 修复 JS 弹窗空白条 |

更详细的历史更新说明见根目录 `README.md`。

---

## 13. 候选新功能：小红书 Word 文档网盘链接提取

### 13.1 背景与需求

很多美化作者在小红书发 Word 文档（`.docx` / `.doc`），里面放网盘分享链接和提取码。小红书里预览不能直接复制，用户需要去文件管理器找到下载的文件、选 WPS 打开才能复制，很麻烦。目标：让阅美自动读到这些文档里的网盘链接，一键加入收件箱/打开网盘目录。

两个额外难点（作者故意藏内容，必须处理）：
1. **链接中间插汉字**（如 `pan.baidu.com/s/1abc中文def`）：需要跳过中文/空白字符，只保留 URL 合法字符拼回完整链接；提取码同理（`提 取 码：a 1 2 3` 这类也要归一化）。
2. **同背景色文字 / 隐藏文字**（如白色字、`<w:vanish/>` 隐藏属性）：普通复制会漏掉，但 `.docx` 是 zip + XML，直接解析 `word/document.xml` 能拿到所有 run 的文字和属性（`<w:color w:val="FFFFFF"/>`、`<w:highlight>`、`<w:vanish/>`），可见文字和隐藏文字都要提取，按「提取码/密码/链接」上下文优先匹配。

### 13.2 存储位置与 Android 限制

- 小红书下载的 Word 通常在**自己的私有目录**：`/storage/emulated/0/Android/data/com.xingin.xhs/...`（具体子目录需真机确认，常见在 `files/`、`cache/`、`files/Download/` 下，用 `find` 按 `.doc`/`.docx` 后缀和修改时间搜）。
- Android 11+ 分区存储：普通 App（包括申请 `MANAGE_EXTERNAL_STORAGE`）**无法访问其他 App 的 `Android/data/`**；SAF 文件选择器也会屏蔽该目录。所以"直接读私有目录"普通权限做不到。

### 13.3 三种可行方案

| 方案 | 做法 | 权限/门槛 | 体验 | 结论 |
|---|---|---|---|---|
| 方案 1：注册为 Word 打开方式 | 给阅美加 `.docx`/`.doc` 的 `ACTION_VIEW`（及 `ACTION_SEND` 分享）intent-filter；用户在小红书/文件管理器里「用其他应用打开 → 阅美」，系统通过 content URI 临时授权，阅美直接解析文档 | 零存储权限，最稳 | 每次要手动选一次「阅美」 | 必做兜底 |
| 方案 2：Shizuku / ADB 增强（**用户想先试这个**） | 用户安装并启动 Shizuku（无线调试授权），App 以 shell 身份执行命令（`Shizuku.newProcess` 跑 `sh -c`），shell 可以读 `/sdcard/Android/data/`，于是能扫描小红书私有目录里最近的所有 Word 并批量列出链接 | 需装 Shizuku；**手机重启后 Shizuku 服务会停止，要重新用无线调试启动**（通常不用重新配对，打开无线调试点启动即可；Android 11+ 每次重启都要重新开启无线调试） | 最好：一键扫描全部文档 | 优先实现，带降级 |
| 方案 3：Root | 直接以 root 读私有目录 | 仅 root 用户 | 最好 | 不作为主方案，Shizuku 不可用时可选探测 `su` |

其他备选：公共目录（若某版本小红书存到 `Download/`）可用 SAF `ACTION_OPEN_DOCUMENT_TREE` 授权后扫描；但当前确认是私有目录，只作附带能力。

### 13.4 方案 2 实现要点（Shizuku）

- 依赖：`dev.rikka.shizuku:api` 与 `dev.rikka.shizuku:provider`（13.x，具体版本以当时 maven 可用为准）；Manifest 注册 `rikka.shizuku.ShizukuProvider`（authorities `${applicationId}.shizuku`）及 Shizuku 所需权限声明。
- 权限：`Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED` 判断；否则 `Shizuku.requestPermission(requestCode)` + `addRequestPermissionResultListener` 处理结果；监听 `addBinderDeadListener`/`addBinderReceivedListener` 更新 UI 状态（Shizuku 未安装/未运行/已授权/已拒绝）。
- 执行命令：`Shizuku.newProcess(arrayOf("sh", "-c", cmd), null, null)` 读 stdout/stderr；注意超时、取消、单引号转义路径。
- 扫描命令建议：
  - 先定位：`find /sdcard/Android/data/com.xingin.xhs -type f \( -iname '*.docx' -o -iname '*.doc' \) -mtime -30 2>/dev/null`（也可先 `ls` 常用子目录探测结构，避免全量遍历慢；限制结果数量如 200，按 mtime 倒序）。
  - 读取文件：小文件可直接 `cat` 转 base64 传回（`base64` 在 Android toybox 可用），避免落临时文件权限问题；或复制到 App 可读目录（`/sdcard/Android/data/<our pkg>/...` 或 app cache）再读。注意二进制经 stdout 传输的编码与大小限制（docx 一般几十 KB～几 MB，可接受）。
- 解析器（纯 Kotlin，放 `format/` 或新包 `word/`，可单测）：
  - `.docx`：`ZipUtils.unzip` → 取 `word/document.xml`（及可选 `word/footnotes.xml`、`header*.xml`）→ 用轻量 XML 解析/正则提取所有 `<w:t>` 文本，同时记录 run 属性（color/highlight/vanish）；段落 `<w:p>` 之间加换行；XML 实体反转义。
  - `.doc`：OLE 二进制，UTF-16LE 与 ASCII 字符串启发式提取（尽力而为，失败给提示）。
  - 链接识别：复用 `LinkParser.extract()`，再对"插字"做归一化：定位网盘域名前缀（`pan.baidu.com/s/`、`pan.quark.cn/s/`、`pan.xunlei.com/s/`、`www.aliyundrive.com/s/`、`www.alipan.com/s/`、`cloud.189.cn/...`、`caiyun.139.com/...`、`115.com/s/`、`123pan.com/s/`、`lanzou*.com/...` 等），向后收集字符时跳过 CJK 与空白、只保留 URL 合法字符，遇到句末标点/换行停止；提取码：在"提取码/密码/访问码/口令"等关键词后取 4 位字母数字（允许中间夹空白/汉字）；隐藏文字优先作为提取码候选。
  - 去重：按最终 URL 去重，保留来源文档名；同一文档同时给"原文片段"供用户核对。
- UI：
  - 收件箱页新增入口卡片「扫描小红书 Word 找链接」（或叫「Word 提取网盘链接」）；进入后显示 Shizuku 状态（未安装→引导去装/去启动；未授权→申请权限按钮；已授权→扫描按钮 + 目录/天数选项）。
  - 扫描结果列表：文档名（时间）+ 识别出的链接/提取码（可复制），每条可「加入收件箱」/「直接浏览网盘」（复用 `openDriveBrowser`）；支持全选加入收件箱。
  - 方案 1 作为兜底同时实现：`AndroidManifest.xml` 加 `.docx`/`.doc` 的 `ACTION_VIEW` 与 `ACTION_SEND` intent-filter，`MainActivity` 处理 `Intent` 的 `content://` URI，走同一套解析器，解析结果直接进收件箱/弹结果列表。
  - 如果 Shizuku 不可用，提示可用方案 1（分享/用其他应用打开）或手动选公共目录（SAF）。
- 测试：新增纯 Kotlin 单测覆盖：docx 正文提取（含隐藏 run/同色 run）、插汉字链接还原、提取码归一化、`.doc` 启发式、结果去重。
- 发版：按第 3 节流程升 versionCode/versionName，`update.json` 写更新说明。

### 13.5 实现提示词（给下一个 AI 工作室，可直接粘贴）

见文末附录。

---

## 附录：给下一个 AI 的实现提示词（方案 2 Shizuku + 方案 1 兜底）

```text
你在接手 Android 项目「阅美（YueMei）」的开发。先读仓库根目录的 HANDOFF.md（开发交接文档）和 README.md，再动手。

仓库：https://github.com/cone97218-alt/yuemei （分支 main，工程在 YueMei/，包名 com.yuemei.themebridge，Kotlin + Jetpack Compose，minSdk 26 / targetSdk 35）。当前版本 v1.16.2（versionCode 28）。

【任务】新增功能：提取小红书下载的 Word 文档（.docx/.doc）里的网盘分享链接和提取码，让用户不用找文件用 WPS 打开复制。优先实现「方案 2：Shizuku 扫描小红书私有目录」，同时实现「方案 1：注册为 Word 打开方式」作为零权限兜底。

【背景】
- 小红书把 Word 存在自己的私有目录 /storage/emulated/0/Android/data/com.xingin.xhs/...（具体子目录用 find 搜 .doc/.docx 确认）。
- Android 11+ 普通 App（含 MANAGE_EXTERNAL_STORAGE）不能读其他 App 的 Android/data；但 Shizuku 的 shell 身份（adb shell）可以读。
- 用户明确想先试方案 2。Shizuku 需用户安装并启动（无线调试授权）；手机重启后 Shizuku 服务会停，需要重新用无线调试启动（不用重新配对）。
- 作者会故意藏内容，必须处理：
  1) 链接中间插汉字/空格（如 pan.baidu.com/s/1abc中文def），要跳过中文和空白、只保留 URL 合法字符拼回完整链接；提取码同理（"提 取 码：a 1 2 3"）。
  2) 同背景色文字 / 隐藏文字（docx 里 <w:color w:val="FFFFFF"/>、<w:highlight>、<w:vanish/>），普通复制看不到，但直接解析 word/document.xml 能拿到；可见文字和隐藏文字都要提取，隐藏文字优先作为提取码候选。

【必须遵守的项目约定】
- 不要恢复已删除功能（普通转换、模板工坊、工具页、底部导航、内置样例）。
- 复用现有代码：LinkParser（链接识别/提取码）、ZipUtils.unzip、ThemeRepository.importBytes、AppViewModel.openDriveBrowser、收件箱 UiState.inbox、DriveDialogs 的 UI 组件风格。
- 错误提示用可读中文，不要出现 null；保持现有 UI 风格（Material3，主题库/收件箱同款卡片）。
- 新增纯 Kotlin 解析逻辑放新文件（如 format/WordLinkExtractor.kt 或 word/ 包），并补 JVM 单测（现有 38 个测试必须继续全过）。
- 构建/发版按 HANDOFF.md 第 3 节：gradle testDebugUnitTest assembleDebug --offline，APK 是 debug 签名；versionCode +1（29）、versionName 1.17.0；同步 dist/yuemei-1.17.0.apk、dist/yuemei-latest.apk、yuemei-latest.apk、update.json；commit + push + gh release。

【实现要求】
1. 解析器 WordLinkExtractor（纯 Kotlin，可单测）：
   - .docx：解压取 word/document.xml（及 footnotes/header 可选），解析 <w:p>/<w:r>/<w:t> 文本，保留段落换行，XML 实体反转义；记录 run 属性（color/highlight/vanish）区分可见/隐藏文本；两套文本都参与链接/提取码识别。
   - .doc：OLE 二进制用 UTF-16LE 与 ASCII 字符串启发式提取（尽力而为）。
   - 链接识别复用 LinkParser.extract()，再做"插字"归一化：定位常见网盘域名前缀（百度/夸克/UC/迅雷/阿里/天翼/移动/115/123/蓝奏等），向后收集字符时跳过 CJK 与空白、只保留 URL 合法字符，遇句末标点/换行停止；提取码在"提取码/密码/访问码/口令"关键词后取 4 位字母数字（允许夹空白/汉字）；按最终 URL 去重，保留来源文档名和原文片段。
   - 单测覆盖：普通 docx、隐藏/同色文字里的提取码、插汉字链接、提取码空格、.doc 启发式、去重。
2. Shizuku 扫描（方案 2）：
   - 接入 dev.rikka.shizuku:api 与 :provider（13.x，版本按 maven 实际可用），Manifest 注册 ShizukuProvider；处理未安装/未运行/未授权/已授权状态，申请权限、binder 死亡监听。
   - 用 Shizuku.newProcess(arrayOf("sh","-c",cmd), null, null) 执行：先 find /sdcard/Android/data/com.xingin.xhs -type f \( -iname '*.docx' -o -iname '*.doc' \) -mtime -30 2>/dev/null（限制数量如 200，按 mtime 倒序；目录结构不确定时先 ls 探测）；读取文件用 base64 输出回传（或复制到可读目录），设超时、支持取消、正确转义路径。
   - 扫描在 IO 协程执行，结果进 UiState；进度提示"正在扫描第 x/y 个文档"。
3. UI：
   - 收件箱页新增入口「扫描 Word 找链接」；页面显示 Shizuku 状态与引导（未安装→提示去装 Shizuku；未运行→提示开启无线调试启动；未授权→申请按钮；已授权→扫描按钮 + 天数选择）。
   - 结果列表：文档名+时间、识别出的链接与提取码（可复制）、每条「加入收件箱」「直接浏览网盘」（复用 openDriveBrowser）；支持全选加入收件箱；无结果/失败有明确提示。
   - Shizuku 不可用时提示可用方案 1 或手动选目录（SAF）。
4. 方案 1 兜底：
   - AndroidManifest 给 MainActivity 加 .docx/.doc 的 ACTION_VIEW 与 ACTION_SEND intent-filter（mime application/msword、application/vnd.openxmlformats-officedocument.wordprocessingml.document，以及 */* + 后缀判断）。
   - MainActivity 处理 content:// URI（读字节走同一解析器），解析结果直接弹结果列表/加入收件箱。
5. 完成后：跑测试、构建、发版、把新功能说明写进 HANDOFF.md 第 13 节（改为已实现并补充实际目录/用法）与 README 更新日志，然后汇报改动文件、测试结果、Release 链接。
```
