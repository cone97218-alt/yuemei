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
- **候选新功能（待评估）**：扫描小红书等 App 下载的 Word 文档，提取其中的网盘链接（实现思路见下）。
  - Android 11+ 无法直接读其他 App 的 `Android/data/` 目录；若文档落在公共 `Download/`、`Documents/` 或 MediaStore，可用 SAF 目录授权（`ACTION_OPEN_DOCUMENT_TREE` + 持久化 URI 权限）读取。
  - `.docx` 本质是 zip，解压 `word/document.xml` 去标签即可拿全文；旧 `.doc` 是 OLE 二进制，可用 UTF-16LE/ASCII 字符串启发式提取。
  - 提取文本后复用 `LinkParser.extract()` 识别网盘链接，列出结果一键加入收件箱/直接打开网盘目录；按修改时间增量扫描 + URL 去重。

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
