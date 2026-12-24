# 阅美 · 阅读美化转换站（YueMei）

把 **开源阅读 MD3 / 阅读 ARC / Reeden / Readingo** 的美化互相转换的 Android App，重点是把 Reeden 等主题高质量地转成 **MD3（legado-with-MD3）** 主题包与阅读样式包；同时提供主题库预览、链接收件箱和 App 内检查更新。

- 最新安装包：[dist/yuemei-latest.apk](dist/yuemei-latest.apk)（v1.17.0，约 10 MB）
- 版本清单：[update.json](update.json)（App 的「检查更新」读的就是它）
- 详细说明（格式调研、字段映射、工程结构、已知限制）：[YueMei/README.md](YueMei/README.md)
- **开发交接文档（架构、模块、发版流程、踩坑记录）**：[HANDOFF.md](HANDOFF.md)
- 样例主题：[samples/](samples/)


## v1.17.0 更新

- **小红书 Word 提取网盘链接**：收件箱（导入页）新增「扫描 Word 找链接」入口。
  - **方案 2（推荐，Shizuku）**：接入 Shizuku，以 shell 身份扫描小红书私有目录 `/sdcard/Android/data/com.xingin.xhs` 里最近 7 / 30 / 90 天的 `.docx` / `.doc`，批量提取网盘链接与提取码；显示「正在扫描第 x/y 个文档」，支持取消、逐条「加入收件箱」/「浏览网盘」，以及「全选加入收件箱」。页面按未安装 / 未运行 / 未授权 / 已授权显示引导（手机重启后 Shizuku 需重新用无线调试启动，一般不用重新配对）。
  - **方案 1（零权限兜底）**：阅美注册为 Word 文档的打开方式，在小红书或文件管理器里长按 Word →「用其他应用打开」→「阅美」即可直接解析；也可在页面里手动选择 Word 文件或整个目录（SAF）扫描。
  - **解析能力**：`.docx` 同时读取可见文字与隐藏文字（白色/同色文字、`w:vanish`、白色高亮），隐藏文字里的提取码优先；支持链接中间插汉字/空格（如 `pan.baidu.com/s/1abc中文def` 自动还原为完整链接）、提取码插空格（`提 取 码：a 1 2 3` → `a123`）；旧版 `.doc` 尽力启发式提取；结果按最终 URL 去重，保留来源文档名与原文片段，链接和提取码都可一键复制。
- 依赖新增 `dev.rikka.shizuku:api:13.1.0` / `provider:13.1.0`；新增 7 个解析单测（共 45 个全部通过）。

## v1.16.2 更新

- 内置网页下载不再关闭网页：下载后台排队，弹窗顶部显示下载任务面板（正在下载 / 已导入 / 失败与进度），可连续点多个文件。
- 补上网页 JS 弹窗（alert / confirm）处理，修复百度页面提示显示成空白条的问题。

## v1.16.1 更新

- 修复预览底栏图标被空白 SVG 位图盖掉的问题（渲染结果为空时回退内置图标，兼容 currentColor）。
- 百度批量下载改用账号 bdstoken、目录并行展开、块内 3 并发下载、错误显示真实原因（errno / HTTP 状态 / 响应片段）、列表支持翻页。

## v1.16.0 更新

- 修复百度转存「文件已存在」与「直链未返回 sign」；已登录列表优先 share/list 提速。
- 网盘目录缓存：进出文件夹秒开并后台刷新。
- 批量下载支持勾选文件夹递归展开 + 同主题去重（Readingo/Readingo Go/Reeden/MD3/版本号只留一个）+ 百度批量转存与一次取直链。
- 预览支持 SVG 底栏图标（部分主题此前预览不显示图标）。

## v1.15.1 更新

- 百度登录改为 Orange 同款：桌面 UA 打开 pan.baidu.com 网页版登录，375×675 视口 + 拖动/双指缩放 + 「定位登录区域/完整网页」切换，自动点「短信/账号登录」标签，另保留手机版短信/密码登录入口。
- Cookie 采集改为遍历全部相关域名合并去重（对齐 Orange），登录校验规则同步对齐。

## v1.15.0 更新

- 百度登录：检测到登录态自动完成并提示「已登录」；网盘弹窗与导入页显示已登录状态。
- 下载：未登录不再跳白屏网页而是提示登录；已登录优先临时转存下载并自动刷新 bdstoken；错误直接显示在弹窗内。
- 批量下载：文件夹内「批量」→ 勾选/全选 →「下载所选」，逐个下载导入并显示进度，可停止。
- 弹窗加上系统栏安全区；网页下载百度改桌面 UA 并拦截下载 App 的引导链接。

## v1.14.1 更新

- 百度网盘登录改为直接进入百度账号「短信验证码登录」页，顶部可切换短信 / 账号密码登录，并自动避开百度 App 一键登录引导页；登录后同步 pan.baidu.com 与 passport.baidu.com 的 Cookie。

## v1.14.0 更新

- 底栏选中项图标与文字按 MD3 实际整组上浮（约 8dp），不再溢出。
- 预览不显示作者名；书名按 MD3 设置决定。
- 字体识别兜底（未登记字体键 / 排版包附带字体 / 目录内字体），预览应用主题字体。
- 性能：小图 1/4 采样、缓存命中不再启协程、筛选结果记忆化。

## v1.13.1 更新

- 底栏图标固定居中，文字贴底显示，切换选中项不再上下跳动。
- 预览封面不足时循环复用（不再留空位），透明封面保持透明。
- 预览加载主题字体文件，书架与阅读页按主题字体渲染。

## v1.13.0 更新

- **预览修复**：封面 5:7 比例完整显示；MD3 底栏按实际设置渲染（悬浮胶囊 / 标签规则 / 五个入口）；透明背景主题不再出现白底。
- **默认项**：保留高亮、导出字体默认开启。
- **性能**：主题索引与预览图片内存缓存，减少重复解码与重组。
- **滚动位置**：主题库进出详情页后保持滚动位置、搜索与筛选。
- **一键导入 MD3**：主题包自动存到 下载/阅美，阅读排版自动导入并打开 MD3。

## v1.12.0 更新

- **MD3 主题 + 排版合并**：转换为 MD3 时同时生成应用主题包与阅读排版包并合成一条记录，详情页可切换「主题 / 文字排版」分别导入；手动导入排版 zip 或主题包会按名字自动合并，也可手动合并。
- **预览重做**：手机外框等比预览，书架 / 阅读 / 编辑器 / 主题库卡片统一。
- **修复自动更新安装**：改为 FileProvider 直接从 Activity 打开系统安装器，会话方式作兜底。

## v1.11.1 更新

- 一键导入 MD3 阅读样式改用 Orange 转换引擎生成的「MD3 排版.zip」，背景图用唯一文件名，修复导入后背景图不显示。
- 修复「打开 MD3」：Android 11+ 包可见性 `<queries>` 声明 + legado:// 协议反查。

## v1.11.0 更新

- 删除「工具」页（高亮规则）与底部导航栏，只保留主题库、导入页和主题详情；主题库右上角「+」导入，长按卡片多选。

## v1.10.1 更新

- **修复应用内更新下载完没反应**：PackageInstaller 会话提交后系统会回传「待用户确认」状态，需 App 自己拉起其中附带的安装确认界面；之前漏了这步。现在收到即打开系统安装确认界面，并加了 6 秒无回调自动改用 FileProvider 方式的兜底。

## v1.10.0 更新

- **转换统一**：去掉普通转换，只保留 Orange 同源转换引擎；主题详情只有「转换」+ 目标格式（自动隐藏同源格式），选项折叠。
- **预览重做**：书架 / 阅读预览按真机比例与主题排版参数渲染，底栏图标与封面优先用主题资源。
- **多选操作**：长按主题卡片进入多选，可批量收藏、取消收藏、删除。
- **精简**：删除模板工坊、内置样例；高亮规则工具文案改为「选文件 / 附排版包」。

## v1.9.0 更新

- **修复应用内更新安装**：安装包先写临时文件并校验长度与包信息（包名一致、版本更高），安装改走系统 `PackageInstaller` 会话；失败时显示具体原因，并可「另存到下载目录」手动安装。
- **界面精简**：去掉底部「导入」页，改为主题库右上角「+」进入导入页；底部导航精简为「主题库 / 工具」。

## v1.8.0 更新

- **高精度转换**：目标格式、ARC 排版/模板、模板配色、进度条 SVG、保留高亮、导出字体，以及转换前「检查」（格式、配色、预览）。
- **图片映射**：RED 10 重建主题可为背景、卡片、阅读底色、封面、底栏手动指定图片。
- **工具页**：高亮规则解析与导出（MD3 规则组 / 文本 / 含排版包 / Archive 包）；模板工坊在线编辑 `readerTemplate.json` 的 CSS 与页面 HTML 后导出。
- **主题编辑器**：日/夜配色、阅读排版、卡片外观实时预览并保存。
- 界面文案精简。

## v1.7.0 更新：对标 Orange v2.10 全面学习升级

本次对 Orange v2.10 的 `theme-converter.js` 与原生网盘/桥接类做了逆向与源码级分析，并把成果落地到阅美：

### 1. 各格式与加密格式解析/转换
- **内置高精度转换引擎**（主题详情 →「高精度转换」）：直接打包并在无头 WebView 中运行 Orange 同源 `theme-converter.js`，覆盖 **RED / MD3 / ARC / RG 全 12 个跨格式方向**、高亮规则、Archive 阅读模板包（含进度条 SVG 注入）。
- **Reeden `.red` 魔数修复**：标准头是 `RED` + `0x04`（旧版误写成 ASCII `'RED4'` 的 `0x34`），现在导出严格写 `0x04`，旧错误头文件仍兼容导入。
- **RED10 私有加密包（`RED\x10`）**：支持两种模式：
  1. 提供 `redKey`（64 位 Hex 或 32 字节 Base64）：AES-256-GCM 解密清单（`manifestNonce` + AES/GCM/128bit tag），逐文件 SHA-256 校验后还原原始 ZIP，并校验/保留 `THEMESHARE-WM-V1` 尾部水印；
  2. 不提供 `redKey`：利用未加密的资源区扫描 PNG/JPEG/WebP/GIF 精确边界和相邻明文 JSON，自动重建 `theme.json`、`reader_schema`、底栏与封面结构；支持 `PrivateMapping` 手动指定图片槽位。
- **Readingo**：新增导出明文 `.rgshare` 与 AES-GCM+HKDF 加密的 `.rgshare2`（支持自定义密码加密导出接口），密码包导入会自动弹窗索要密码；整型排版字段全部取整以符合 Readingo 1.61。
- **Archive (ARC)**：导出新增 `appearance_kit.json` 完整主题包（日/夜主题 zip、底栏图标 zip、封面合集 zip）与独立 `_ARC阅读排版.zip`；支持导入 `readConfig.json` 排版包并保留原始字段供回导。

### 2. 字段准确映射（按 Orange 物理模型校准）
- **间距模型**：Reeden `lineSpacing` 是字号之上的基线间距，Legado `lineSpacingExtra` 是行高的十分之一；统一按 `textHeight = size × lineHeightRatio`（TextPaint `descent-ascent+leading`，默认 2400/2048）换算；段距按基线间距差值折算。Readingo `linePadding` 按 `1.1×fontSize` 行距模型换算。
- **字距与字重**：`letterSpacing` 在 Reeden 中单位是 px，转 Legado 时除以字号变为 `em`（导出 Reeden 时乘回字号）；`textFontWeight` 与 CSS `font-weight` 统一归一到 100..900 写入 `textBold` / `titleBold`；解析 `boundTitleStyle.titleCss` 里的 `font-weight` / `color` 与 `display:none`。
- **其余字段**：页眉/页脚模式（`headerMode`/`footerMode`）、字号、内边距、`titleSize`（现代 MD3 默认绝对字号 + `titleSizeRelative=false`）、下划线 `underlineMode`/`underline`/`dottedLine`/`underlineStrokeWidth`/`underlineDashLength`、`bgAlpha`、`bgStr` 仅写纯文件名（防目录嵌套找不到图）、`darkStatusIcon`/`darkStatusIconNight` 按背景亮度计算、MD3 `labelContainerColor`/`bookshelfCardColor`/`modePresence`、高亮规则 `highlightRules` 通过原始 `readConfig.json` 原样透传。

### 3. 网盘直接导入与 App 内下载
- **链接解析**：按 URI 主机名严格匹配（拒绝仿冒子域），自动提取 `pwd` / `提取码`；支持百度、夸克、UC、123、阿里云盘、迅雷、115、天翼、移动云盘、蓝奏云/优享、飞鸡盘。
- **内置网盘文件浏览器**（导入 → 粘贴链接 →「浏览并直接下载」）：直接在 App 内列出分享目录、输入提取码、进入子文件夹、点击文件下载并自动导入主题库，无需跳转外部网盘 App。
  - **123 云盘**：公开分享免登录获取 `/b/api/share/download/info` 直链（`params=` URLDecode + Base64 解码）。
  - **百度网盘**：`/share/verify` 拿 `BDCLND`（sekey）→ `wxlist`/`share/list` 目录 → `sharedownload`（`tplconfig` sign+timestamp）与登录后的临时转存 `/阅美临时下载`（`/share/transfer` + `filemetas` + `locatedownload` + PCS 下载，多 UA `netdisk;P2SP;3.0.0.8`/浏览器探测真实文件后下载，下载完自动删除临时转存文件）。
  - **夸克 / 阿里云盘 / 迅雷**：支持 Cookie/Token 登录后「临时转存 → 下载 → 清理」；迅雷优先尝试分享直链 `web_content_link` 免登录下载。
  - **蓝奏云**：原生计算 `acw_sc__v2` Cookie，支持密码页、`filemoreajax.php` 文件夹列表、`ajaxm.php` 解析与中转页真实链接提取。
- **内置网页登录与下载接管**：触发风控、验证码或未登录限制时自动打开内置 WebView；「登录网盘Cookie」登录后 Cookie 自动同步给 API 客户端；在网页里点击下载会被 `DownloadListener` 接管，带相同 Cookie/UA 直接下载并导入主题库。

### 4. 单元测试与构建
- 全部 **25 个 JVM 单元测试**通过（原 17 个 + 新增 8 个覆盖 RED\x04 魔数、Readingo 密码包往返、appearance_kit 往返、RED10 有/无 redKey、严格域名与提取码解析、123pan 直链与 acw 算法）。

## 安装

1. 下载 [dist/yuemei-latest.apk](dist/yuemei-latest.apk) 传到手机安装（调试签名，首次需允许安装未知应用）。
2. 打开 App →「导入」→「一键导入内置测试样例」或选择自己的主题文件。
3. 点开任意主题 →「转换为 MD3」→ 把生成的 `*_MD3主题包.zip` 导入 MD3 版阅读。

## 检查更新 / 拉取最新版本

App 主题库右上角有一个刷新按钮：

- 启动时会静默检查一次，有新版本时按钮右上角出现红点；
- 点按钮 → 弹窗显示最新版本号和更新说明 →「下载更新」→ 下载完成点「安装更新」调起系统安装器；
- 检查地址（三个来源都请求，取 `versionCode` 最高的一份；GitHub API 不走 CDN 缓存，发版后立刻生效）：
  - `https://api.github.com/repos/cone97218-alt/yuemei/contents/update.json`
  - `https://cdn.jsdelivr.net/gh/cone97218-alt/yuemei@main/update.json`
  - `https://raw.githubusercontent.com/cone97218-alt/yuemei/main/update.json`
- 下载 APK 时使用带版本号的文件地址（`dist/yuemei-<版本>.apk`），不会拿到 CDN 缓存的旧包。

### 以后怎么发新版本

1. 改 `YueMei/app/build.gradle.kts` 里的 `versionCode`（+1）和 `versionName`；
2. 构建并把新 APK 放到 `dist/yuemei-<versionName>.apk`（纯 ASCII 文件名），同时覆盖 `dist/yuemei-latest.apk` 方便手动下载；
3. 更新根目录 `update.json` 的 `versionCode`、`versionName`、`notes`，并把 `apkUrl` / `apkUrls` 指向新的 `dist/yuemei-<versionName>.apk`（每次换新文件名，避免 CDN 缓存到旧 APK）；
4. `git add -A && git commit -m "release vX.Y.Z" && git push`。

手机端打开 App 点刷新按钮即可看到新版本并更新。

## 仓库结构

```
.
├─ YueMei/                 Android 工程（Kotlin + Jetpack Compose Material 3）
│  ├─ app/src/main/java/com/yuemei/themebridge/
│  │  ├─ format/           各软件主题解析/导出（Md3Codec、ArcCodec、ReedenCodec、ReadingoExtractor、ThemeEncoder…）
│  │  ├─ store/            主题库（index.json + 每主题资源目录）
│  │  ├─ net/              链接识别、直链下载、更新检查
│  │  └─ ui/               主题库 / 详情预览 / 转换 / 导入收件箱 / 更新弹窗
│  ├─ app/src/test/        12 个 JVM 单元测试（转换链路 + 真实结构 Reeden 包字段核对）
│  ├─ samples/             4 个样例主题
│  └─ README.md            详细文档（含 Reeden ↔ MD3 字段对应表）
├─ samples/                同上样例（根目录一份方便下载）
├─ dist/                   yuemei-latest.apk 与带版本号的 APK
└─ update.json             在线更新清单
```

## 当前版本要点（v1.6.0）

- v1.6.0：MD3 输出默认观感对齐成熟转换工具（悬浮液态玻璃底栏、标准顶栏、模糊半径 29/10、底栏不透明度 94、渐进模糊常开）；底栏图标缺选中态时按主色自动生成。
- v1.5.0：新增 Readingo 主题包导入（`.rgshare2` 解密、`.rgshare` / zip：配色、背景图、阅读样式、封面、底栏图标）。
- v1.4.1：修复更新下载后文件被误删（同名时先删目标再跳过改名）导致「已下载完成（0 B）」且无法安装的问题，并加回归测试。
- v1.4.0：修复更新下载/安装（内部目录 + ClipData 授权 + 安装器兜底 + 弹窗内/系统 Toast 报错）；去掉假导入的「一键导入配色」，保留真正可用的「一键导入阅读样式」并新增「打开 MD3」；ARC 导出改为单文件 `_ARC主题配色.json`（日+夜自动切换）；阅读样式包支持打包字体；MD3 containerOpacity 往返。
- v1.3.0：更新改为应用内下载（带进度）+ 自动调起安装器（含未知来源授权后自动继续）；APK 源增加 GitHub API 直链与 Release 附件；转换结果自动存入主题库；去掉「转换」页（底部只剩「主题库 / 导入」）；新增「发送到 MD3」一键导入配色与阅读样式（legado://import 链接 + 本机临时服务），结果卡片新增「保存」；Reeden 映射补全卡片描边、卡片背景图启用、背景模糊、阅读排版扩展字段。
- v1.2.0 界面重做：中性底色 + 白色卡片 + 悬浮胶囊底栏；说明文字收进可展开卡片；按钮文字统一单行不换行。
- v1.2.0 修复 MD3 顶栏/底栏纯色不透明：`secondaryThemeColor` 改取 Reeden 的 `tabBackgroundColor/mutedColor`、ARC 的 `bottomBackground`（MD3 实际拿它画顶/底栏）；带背景图时自动开启 `enableBlur + enableProgressiveBlur`、`bottomBarOpacity=35`，得到半透明毛玻璃栏。
- Reeden → MD3 深度映射：
  - 应用界面：`primaryColor→themeColor`、`accentColor→阅读强调色`、`backgroundColor→themeBackgroundColor`、`foregroundColor→primaryTextColor`、`mutedForegroundColor→secondaryTextColor`、`cardColor→labelContainerColor`（保留半透明）、`tabBackgroundColor/mutedColor→secondaryThemeColor（顶/底栏底色）`、`borderColor→outline`、`shelfColor→bookshelfCardColor`、`dividerColor→分割线`、`inputBackgroundColor→bookInfoInputColor`、`cardRadius→卡片圆角`；
  - 阅读页：解析 `reader_schema/<id>/schema.json` 得到真正的阅读背景/文字/强调色、背景图、透明度与字号/行距/段距/左右边距；
  - 资源：`light|dark/theme_bg.img`、`light|dark/card_bg.img`、`cover_gallery/<id>/`（按 1、2、10 数字序）、`navbar_pack/<id>/`（`_normal/_selected`，SVG 跳过并提示）；
  - `dark.enabled=false` 的主题不再误用残留色，按浅色自动派生深色；
  - 对比度兜底：主色/次色/正文/次要文字对比度不足时自动微调。
- Reeden 导出：写入 `enabled`、MD5 图片引用、`reader_schema`，可被 Reeden 与 ARC 的导入器识别，也能被本 App 无损回读。
- 检查更新 + 内置测试样例（可在主题库随时删除）。
- v1.1.1：修复 Reeden 卡片几乎全透明（alpha < 24）时 MD3 卡片/输入框消失的问题。
- v1.1.2：更新检查同时查询两个镜像并取版本号更高的一份，避免 jsDelivr 缓存旧清单。
- v1.1.3：新增 GitHub Contents API 清单源（不走 CDN 缓存），发版后 App 立刻能检查到。


