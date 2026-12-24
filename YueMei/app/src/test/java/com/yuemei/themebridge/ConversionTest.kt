package com.yuemei.themebridge

import com.yuemei.themebridge.format.AssetSink
import com.yuemei.themebridge.format.AssetSource
import com.yuemei.themebridge.format.ColorUtils
import com.yuemei.themebridge.format.DecodeContext
import com.yuemei.themebridge.format.ThemeDecoder
import com.yuemei.themebridge.format.ReedenCodec
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.format.ZipUtils
import com.yuemei.themebridge.format.b64Encode
import com.yuemei.themebridge.format.b64Decode
import com.yuemei.themebridge.format.parseJson
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.net.Downloader
import com.yuemei.themebridge.net.LocalShareServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class ConversionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
    private val png2 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 9, 8, 7, 6)

    private class Mem {
        val assets = HashMap<String, ByteArray>()
        var n = 0
        val ctx = DecodeContext(
            newId = { "t" + (++n) },
            sinkFor = { id ->
                AssetSink { key, bytes, ext ->
                    val name = "$id/${key.replace('.', '_')}" + (ext ?: ZipUtils.imageExt(bytes))
                    assets[name] = bytes
                    name
                }
            },
        )
        val source = AssetSource { name -> assets[name] }
    }

    private fun gzip(bytes: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(bytes) }
        return bos.toByteArray()
    }

    // ------------------------------------------------------------------ ARC

    private fun arcZip(): ByteArray {
        val cfg = JSONObject().apply {
            put("themeName", "青苹果")
            put("isNightTheme", false)
            put("primaryColor", "#FF4E7A5B")
            put("accentColor", "#FFD97757")
            put("backgroundColor", "#FFF3F7EE")
            put("bottomBackground", "#FFE3EDDD")
            put("transparentNavBar", true)
            put("backgroundImgPath", "background.png")
            put("backgroundImgBlur", 4)
            put("cardColor", "#FFFAFFF7")
            put("panelBorderColor", "#FFB5C9B0")
            put("panelBorderAlpha", 100)
            put("uiFontColor", "#FF2F3A2E")
        }
        val pkg = JSONObject().apply {
            put("name", "青苹果")
            put("dirName", "theme_1")
            put("isNightTheme", false)
            put("updatedAt", 1700000000000L)
            put("config", cfg)
        }
        return ZipUtils.zip(mapOf("theme.json" to pkg.toString().toByteArray(), "background.png" to png))
    }

    @Test
    fun arcZip_toMd3_generatesValidPackageAndReadStyle() {
        val mem = Mem()
        val themes = ThemeDecoder.decode("青苹果.zip", arcZip(), mem.ctx)
        assertEquals(1, themes.size)
        val t = themes[0]
        assertEquals(AppKind.ARC, t.source)
        assertEquals("青苹果", t.name)
        assertEquals("#FFF3F7EE", t.light.background)
        assertEquals("#FF4E7A5B", t.light.primary)
        assertEquals("#FFD97757", t.light.secondary)
        assertEquals("#FFFAFFF7", t.light.surface)
        assertEquals("#FFE3EDDD", t.light.bottomBar)
        assertEquals("#FF2F3A2E", t.light.onBackground)
        assertEquals("#FFB5C9B0", t.light.outline)
        // 夜间自动派生
        assertTrue(ColorUtils.isDark(ColorUtils.parse(t.dark.background)!!))
        assertNotNull(t.assets.bgLight)
        assertNull(t.assets.bgDark)
        assertNotNull(t.reader)
        assertEquals("#FFF3F7EE", t.reader!!.light.bgColor)
        assertTrue(t.notes.any { it.contains("模糊") })

        val out = ThemeEncoder.convert(t, AppKind.MD3, mem.source, tmp.newFolder("arc2md3"), true)
        assertEquals(3, out.files.size)
        val zipFile = out.files.first { it.name.endsWith("_MD3主题包.zip") }
        val entries = ZipUtils.unzip(java.io.File(zipFile.path).readBytes())
        val manifest = parseJson(entries.getValue("manifest.json")) as JSONObject
        assertEquals(1, manifest.getInt("formatVersion"))
        assertEquals("青苹果", manifest.getString("name"))
        val cfg = manifest.getJSONObject("config")
        assertEquals("12", cfg.getString("appTheme"))
        assertEquals("0", cfg.getString("themeMode"))
        assertTrue(cfg.getBoolean("enableDeepPersonalization"))
        assertEquals(ColorUtils.parse("#FFF3F7EE"), cfg.getInt("themeBackgroundColor"))
        assertEquals(ColorUtils.parse("#FF4E7A5B"), cfg.getInt("themeColor"))
        // secondaryThemeColor 是 MD3 顶栏/底栏底色：应取 ARC 的 bottomBackground，而不是 accentColor
        assertEquals(ColorUtils.parse("#FFE3EDDD"), cfg.getInt("secondaryThemeColor"))
        assertEquals(ColorUtils.parse("#FF2F3A2E"), cfg.getInt("primaryTextColor"))
        assertEquals(ColorUtils.parse("#FFFAFFF7"), cfg.getInt("labelContainerColor"))
        // 顶/底栏毛玻璃、悬浮胶囊底栏、标准顶栏（对齐成熟转换工具的默认观感）
        assertTrue(cfg.getBoolean("enableBlur"))
        assertTrue(cfg.getBoolean("enableProgressiveBlur"))
        assertEquals(29, cfg.getInt("topBarBlurRadius"))
        assertEquals(10, cfg.getInt("bottomBarBlurRadius"))
        assertEquals(94, cfg.getInt("bottomBarOpacity"))
        assertTrue(cfg.getBoolean("useFloatingBottomBar"))
        assertTrue(cfg.getBoolean("useFloatingBottomBarLiquidGlass"))
        assertFalse(cfg.getBoolean("useFlexibleTopAppBar"))
        assertTrue(ColorUtils.isDark(cfg.getInt("themeBackgroundColorNight")))
        val assetMap = manifest.getJSONObject("assets")
        val bgPath = assetMap.getString("background.light")
        assertEquals("assets/background/light.png", bgPath)
        assertTrue(entries.getValue(bgPath).contentEquals(png))

        // 旧版 JSON：背景图 base64 内嵌
        val jsonFile = out.files.first { it.name.endsWith("_MD3主题.json") }
        val legacy = parseJson(java.io.File(jsonFile.path).readBytes()) as JSONObject
        assertTrue(legacy.getJSONObject("assets").getString("bgImageLight").isNotEmpty())

        // 阅读样式包
        val styleFile = out.files.first { it.name.endsWith("_MD3阅读样式.zip") }
        val styleEntries = ZipUtils.unzip(java.io.File(styleFile.path).readBytes())
        val readCfg = parseJson(styleEntries.getValue("readConfig.json")) as JSONObject
        // 源主题带背景图：阅读样式以图片为底（bgType=2），文字颜色仍需映射
        assertEquals(2, readCfg.getInt("bgType"))
        assertTrue(readCfg.getString("bgStr").let { it.startsWith("reader_bg_day") || it.startsWith("bg_light") })
        assertTrue(styleEntries.containsKey(readCfg.getString("bgStr")))
        assertEquals("#FF2F3A2E", readCfg.getString("textColor"))
        assertEquals("#FFD97757", readCfg.getString("textAccentColor"))
        assertEquals(0, readCfg.getInt("bgTypeNight"))
        assertTrue(ColorUtils.isDark(ColorUtils.parse(readCfg.getString("bgStrNight"))!!))
        assertTrue(!readCfg.getBoolean("darkStatusIconNight")) // 深色夜间背景对应浅色状态栏图标

        // 再导入 MD3 主题包，颜色保持一致
        val mem2 = Mem()
        val back = ThemeDecoder.decode("青苹果_MD3主题包.zip", java.io.File(zipFile.path).readBytes(), mem2.ctx)
        assertEquals(1, back.size)
        assertEquals(AppKind.MD3, back[0].source)
        assertEquals(t.light.background, back[0].light.background)
        assertEquals(t.light.primary, back[0].light.primary)
        assertEquals(t.dark.background, back[0].dark.background)
        assertNotNull(back[0].assets.bgLight)
        assertNull(back[0].assets.bgDark)
    }

    // ------------------------------------------------------------------ Reeden

    @Test
    fun reedenRedZip_toMd3() {
        val light = JSONObject().apply {
            put("primaryColor", "#D97757")
            put("backgroundColor", "#FAF9F6")
            put("foregroundColor", "#1C1917")
            put("mutedForegroundColor", "#78716C")
            put("cardColor", "#EEEBE3")
            put("mutedColor", "#E7E2D8")
            put("borderColor", "#D6D3D1")
            put("accentColor", "#B4532A")
            put("cardBackgroundImage", "light/card_bg.img")
        }
        val dark = JSONObject().apply {
            put("primaryColor", "#FFD97757")
            put("backgroundColor", "#FF1C1917")
            put("foregroundColor", "#FFFAF9F6")
            put("mutedForegroundColor", "#FFA8A29E")
            put("cardColor", "#FF312E2B")
            put("mutedColor", "#FF292524")
            put("borderColor", "#FF44403C")
            put("accentColor", "#FFF0A070")
        }
        val root = JSONObject().apply {
            put("name", "暖阳")
            put("light", light)
            put("dark", dark)
        }
        val red = "RED4".toByteArray() + ZipUtils.zip(
            mapOf(
                "theme.json" to root.toString().toByteArray(),
                "light/theme_bg.img" to png,
                "dark/theme_bg.img" to png2,
                "light/card_bg.img" to png,
            )
        )
        val mem = Mem()
        val themes = ThemeDecoder.decode("暖阳.red", red, mem.ctx)
        assertEquals(1, themes.size)
        val t = themes[0]
        assertEquals(AppKind.REEDEN, t.source)
        assertEquals("#FFD97757", t.light.primary)
        assertEquals("#FFFAF9F6", t.light.background)
        assertEquals("#FFEEEBE3", t.light.surface)
        assertEquals("#FFE7E2D8", t.light.bottomBar)
        assertEquals("#FFD6D3D1", t.light.outline)
        assertEquals("#FF1C1917", t.light.onBackground)
        assertEquals("#FFB4532A", t.light.secondary)
        assertEquals("#FF1C1917", t.dark.background)
        assertNotNull(t.assets.bgLight)
        assertNotNull(t.assets.bgDark)
        assertNotNull(t.assets.panelLight)
        assertNotNull(t.reader)

        val out = ThemeEncoder.convert(t, AppKind.MD3, mem.source, tmp.newFolder("red2md3"), true)
        val entries = ZipUtils.unzip(java.io.File(out.files.first { it.name.endsWith(".zip") }.path).readBytes())
        val cfg = (parseJson(entries.getValue("manifest.json")) as JSONObject).getJSONObject("config")
        assertEquals(ColorUtils.parse("#FFFAF9F6"), cfg.getInt("themeBackgroundColor"))
        assertEquals(ColorUtils.parse("#FF1C1917"), cfg.getInt("themeBackgroundColorNight"))
        assertEquals(ColorUtils.parse("#FFD97757"), cfg.getInt("themeColor"))
        // 顶栏/底栏底色取 Reeden 的栏色（mutedColor #E7E2D8），而不是 accentColor
        assertEquals(ColorUtils.parse("#FFE7E2D8"), cfg.getInt("secondaryThemeColor"))
        assertTrue(ColorUtils.isDark(cfg.getInt("secondaryThemeColorNight")))
        assertTrue(cfg.getBoolean("enableBlur"))
        assertEquals(94, cfg.getInt("bottomBarOpacity"))
        assertTrue(entries.keys.any { it.startsWith("assets/container/large/light") })
    }

    @Test
    fun reedenGzipPackageJson_withInlineImages() {
        val item = JSONObject().apply {
            put("name", "夜航")
            put("light", JSONObject().apply {
                put("primaryColor", "#3B6EA5")
                put("backgroundColor", "#F4F7FB")
                put("foregroundColor", "#1B2430")
                put("cardColor", "#E6EEF7")
                put("accentColor", "#C8553D")
            })
            put("dark", JSONObject().apply {
                put("primaryColor", "#8FB8E8")
                put("backgroundColor", "#0F1720")
                put("foregroundColor", "#E6EDF5")
                put("cardColor", "#1A2530")
                put("accentColor", "#E8927C")
            })
            put("lightBackgroundImage", b64Encode(png))
            put("darkBackgroundImage", b64Encode(png2))
        }
        val pkg = JSONObject().apply {
            put("version", 1)
            put("type", "theme")
            put("data", JSONArray().put(item))
        }
        val bytes = "RED4".toByteArray() + gzip(pkg.toString().toByteArray())
        val mem = Mem()
        val t = ThemeDecoder.decode("夜航.red", bytes, mem.ctx).single()
        assertEquals(AppKind.REEDEN, t.source)
        assertEquals("夜航", t.name)
        // 原主色 #3B6EA5 与正文色对比度略低于 3，会被轻微提亮；色相不变、对比度达标
        assertEquals("#FFF4F7FB", t.light.background)
        assertTrue(ColorUtils.distance(ColorUtils.parse(t.light.primary)!!, ColorUtils.parse("#FF3B6EA5")!!) < 80)
        assertTrue(ColorUtils.contrast(ColorUtils.parse(t.light.primary)!!, ColorUtils.parse(t.light.onBackground)!!) >= 3.0)
        assertEquals("#FFC8553D", t.light.secondary)
        assertNotNull(t.assets.bgLight)
        assertTrue(mem.assets.values.any { it.contentEquals(png) })
        assertTrue(mem.assets.values.any { it.contentEquals(png2) })
    }

    // ------------------------------------------------------------------ MD3

    @Test
    fun md3LegacyJson_roundTrip_andObfuscated() {
        val legacy = JSONObject().apply {
            put("appTheme", "12")
            put("themeMode", "0")
            put("enableDeepPersonalization", true)
            put("themeColor", ColorUtils.parse("#FF6750A4"))
            put("secondaryThemeColor", ColorUtils.parse("#FF625B71"))
            put("primaryTextColor", ColorUtils.parse("#FF1D1B20"))
            put("secondaryTextColor", ColorUtils.parse("#FF49454F"))
            put("themeBackgroundColor", ColorUtils.parse("#FFFEF7FF"))
            put("labelContainerColor", ColorUtils.parse("#FFE7E0EC"))
            put("themeColorNight", ColorUtils.parse("#FFD0BCFF"))
            put("secondaryThemeColorNight", ColorUtils.parse("#FFCCC2DC"))
            put("primaryTextColorNight", ColorUtils.parse("#FFE6E0E9"))
            put("secondaryTextColorNight", ColorUtils.parse("#FFCAC4D0"))
            put("themeBackgroundColorNight", ColorUtils.parse("#FF141218"))
            put("labelContainerColorNight", ColorUtils.parse("#FF4A4458"))
            put("bgImageLight", "/storage/emulated/0/Pictures/a.jpg")
            put("assets", JSONObject().apply { put("bgImageDark", b64Encode(png)) })
        }
        val mem = Mem()
        val t = ThemeDecoder.decode("紫调.json", legacy.toString().toByteArray(), mem.ctx).single()
        assertEquals(AppKind.MD3, t.source)
        assertEquals("#FF6750A4", t.light.primary)
        assertEquals("#FFFEF7FF", t.light.background)
        assertEquals("#FFD0BCFF", t.dark.primary)
        assertEquals("#FF141218", t.dark.background)
        assertNotNull(t.assets.bgDark)
        assertNull(t.assets.bgLight)
        assertTrue(t.notes.any { it.contains("未内嵌") })

        val out = ThemeEncoder.convert(t, AppKind.MD3, mem.source, tmp.newFolder("md3rt"), false)
        val back = ThemeDecoder.decode("x.zip", java.io.File(out.files.first { it.name.endsWith(".zip") }.path).readBytes(), Mem().ctx).single()
        assertEquals(t.light.primary, back.light.primary)
        assertEquals(t.dark.surface, back.dark.surface)
        assertEquals(t.light.onSurfaceVariant, back.light.onSurfaceVariant)
        // MD3 的 secondaryThemeColor 作为栏色在往返中保留
        assertEquals("#FF625B71", t.light.bottomBar)
        assertEquals("#FF625B71", back.light.bottomBar)
        assertEquals("#FFCCC2DC", back.dark.bottomBar)
        assertNotNull(back.assets.bgDark)
    }

    @Test
    fun md3ObfuscatedJson_isDecoded() {
        val obf = JSONObject().apply {
            put("a", "12")
            put("b", "0")
            put("A", true)
            put("y0", JSONObject().apply { put("bgImageLight", b64Encode(png)) })
            put("o", ColorUtils.parse("#FF336699"))
            put("p", ColorUtils.parse("#FFCC6633"))
            put("q", ColorUtils.parse("#FF101010"))
            put("r", ColorUtils.parse("#FF606060"))
            put("s", ColorUtils.parse("#FFF0F4F8"))
            put("t", ColorUtils.parse("#FFE0E8F0"))
        }
        val t = ThemeDecoder.decode("old.json", obf.toString().toByteArray(), Mem().ctx).single()
        assertEquals("#FF336699", t.light.primary)
        assertEquals("#FFF0F4F8", t.light.background)
        assertNotNull(t.assets.bgLight)
    }

    @Test
    fun md3ReadStyleZip_isDecoded() {
        val cfg = JSONObject().apply {
            put("name", "护眼绿")
            put("bgType", 2)
            put("bgStr", "bg_light.jpg")
            put("bgTypeNight", 0)
            put("bgStrNight", "#FF000000")
            put("textColor", "#FF2E3A2E")
            put("textColorNight", "#FFADADAD")
            put("textAccentColor", "#FF2E7D32")
            put("textAccentColorNight", "#FF80CBC4")
            put("textSize", 22)
            put("lineSpacingExtra", 14)
            put("paragraphSpacing", 3)
            put("textBold", 700)
            put("bgAlpha", 80)
        }
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2)
        val zip = ZipUtils.zip(mapOf("readConfig.json" to cfg.toString().toByteArray(), "bg_light.jpg" to jpg))
        val t = ThemeDecoder.decode("护眼绿.zip", zip, Mem().ctx).single()
        assertEquals(AppKind.MD3, t.source)
        assertEquals("MD3 阅读样式包", t.sourceFormat)
        assertEquals(22, t.reader!!.fontSize)
        assertEquals(14, t.reader!!.lineSpacing)
        assertEquals(true, t.reader!!.bold)
        assertEquals(80, t.reader!!.light.bgAlpha)
        assertNotNull(t.reader!!.light.bgImage)
        assertEquals("#FF000000", t.reader!!.dark.bgColor)
        assertTrue(t.reader!!.dark.bgImage == null)

        val out = ThemeEncoder.convert(t, AppKind.MD3, Mem().let { m -> m.also { t.assets.bgLight?.let { n -> m.assets[n] = jpg } } }.source, tmp.newFolder("style"), true)
        val entries = ZipUtils.unzip(java.io.File(out.files.first { it.name.endsWith("阅读样式.zip") }.path).readBytes())
        val rc = parseJson(entries.getValue("readConfig.json")) as JSONObject
        assertEquals(2, rc.getInt("bgType"))
        assertEquals(22, rc.getInt("textSize"))
        assertTrue(entries.keys.any { it.startsWith("reader_bg_day") || it.startsWith("bg_light") })
    }

    // ------------------------------------------------------------------ ARC JSON / 其他

    @Test
    fun arcJsonArray_yieldsMultipleThemes_andArcExport() {
        val a = JSONObject().apply {
            put("themeName", "日间A")
            put("isNightTheme", false)
            put("primaryColor", "#FF795548")
            put("accentColor", "#FFE53935")
            put("backgroundColor", "#FFF5F5F5")
            put("bottomBackground", "#FFEEEEEE")
        }
        val b = JSONObject().apply {
            put("themeName", "夜间B")
            put("isNightTheme", true)
            put("primaryColor", "#FF303030")
            put("accentColor", "#FFE0E0E0")
            put("backgroundColor", "#FF000000")
            put("bottomBackground", "#FF000000")
        }
        val mem = Mem()
        val themes = ThemeDecoder.decode("themes.json", JSONArray().put(a).put(b).toString().toByteArray(), mem.ctx)
        assertEquals(2, themes.size)
        assertEquals("日间A", themes[0].name)
        assertEquals("夜间B", themes[1].name)
        assertTrue(ColorUtils.isDark(ColorUtils.parse(themes[1].dark.background)!!))

        // 导出回 ARC
        val out = ThemeEncoder.convert(themes[0], AppKind.ARC, mem.source, tmp.newFolder("arcout"), true)
        assertTrue(out.files.size >= 4) // 新增 appearance_kit 完整包与阅读排版包
        // 单文件主题配色：日间 + 夜间两套在同一个 JSON 里（ARC 按系统日夜自动切换）
        val colorsFile = out.files.first { it.name.endsWith("_ARC主题配色.json") }
        val colorsArr = parseJson(java.io.File(colorsFile.path).readBytes()) as JSONArray
        assertEquals(2, colorsArr.length())
        assertEquals("日间A", colorsArr.getJSONObject(0).getString("themeName"))
        assertEquals(false, colorsArr.getJSONObject(0).getBoolean("isNightTheme"))
        assertEquals("日间A", colorsArr.getJSONObject(1).getString("themeName"))
        assertEquals(true, colorsArr.getJSONObject(1).getBoolean("isNightTheme"))
        assertTrue(ColorUtils.isDark(ColorUtils.parse(colorsArr.getJSONObject(1).getString("backgroundColor"))!!))
        val lightZip = out.files.first { it.name.endsWith("_ARC日间包.zip") }
        val entries = ZipUtils.unzip(java.io.File(lightZip.path).readBytes())
        val pkg = parseJson(entries.getValue("theme.json")) as JSONObject
        assertEquals("日间A", pkg.getString("name"))
        assertEquals(false, pkg.getBoolean("isNightTheme"))
        val cfg = pkg.getJSONObject("config")
        assertEquals("#FFF5F5F5", cfg.getString("backgroundColor"))
        assertEquals("#FF795548", cfg.getString("primaryColor"))
        assertEquals("#FFEEEEEE", cfg.getString("bottomBackground"))
        val nightZip = out.files.first { it.name.endsWith("_ARC夜间包.zip") }
        val nightPkg = parseJson(ZipUtils.unzip(java.io.File(nightZip.path).readBytes()).getValue("theme.json")) as JSONObject
        assertTrue(nightPkg.getBoolean("isNightTheme"))
        assertTrue(ColorUtils.isDark(ColorUtils.parse(nightPkg.getJSONObject("config").getString("backgroundColor"))!!))
    }

    @Test
    fun reedenExport_isAcceptedByOurOwnDecoder() {
        val mem = Mem()
        val t = ThemeDecoder.decode("青苹果.zip", arcZip(), mem.ctx).single()
        val out = ThemeEncoder.convert(t, AppKind.REEDEN, mem.source, tmp.newFolder("redout"), true)
        val redFile = out.files.single()
        assertTrue(redFile.name.endsWith(".red"))
        val bytes = java.io.File(redFile.path).readBytes()
        assertTrue(bytes.copyOfRange(0, 4).contentEquals(byteArrayOf('R'.code.toByte(), 'E'.code.toByte(), 'D'.code.toByte(), 0x04.toByte())))
        val redEntries = ZipUtils.unzip(bytes.copyOfRange(4, bytes.size))
        val redJson = parseJson(redEntries.getValue("theme.json")) as JSONObject
        assertEquals(ReedenCodec.md5Upper(png), redJson.getJSONObject("light").getString("backgroundImage"))
        assertTrue(redJson.getJSONObject("light").isNull("cardBackgroundImage"))   // 该主题没有卡片背景图，应写 null 而不是假路径
        assertEquals("yuemei_light", redJson.getJSONObject("light").getString("readerColorSchemaId"))
        assertTrue(redEntries.containsKey("reader_schema/yuemei_light/schema.json"))
        val schema = parseJson(redEntries.getValue("reader_schema/yuemei_light/schema.json")) as JSONObject
        assertEquals("#FFF3F7EE", schema.getString("backgroundColor"))
        assertEquals("#FF2F3A2E", schema.getString("textColor"))

        val back = ThemeDecoder.decode(redFile.name, bytes, Mem().ctx).single()
        assertEquals(AppKind.REEDEN, back.source)
        assertTrue(ColorUtils.distance(ColorUtils.parse(back.light.primary)!!, ColorUtils.parse(t.light.primary)!!) < 80)
        assertTrue(ColorUtils.contrast(ColorUtils.parse(back.light.primary)!!, ColorUtils.parse(back.light.onBackground)!!) >= 3.0)
        assertEquals(t.light.background, back.light.background)
        assertEquals(t.dark.background, back.dark.background)
        assertNotNull(back.assets.bgLight)
        assertNull(back.assets.bgDark)
        // 阅读样式随 reader_schema 一起带过去
        assertEquals(t.reader!!.light.bgColor, back.reader!!.light.bgColor)
        assertEquals(t.reader!!.light.textColor, back.reader!!.light.textColor)
        assertNotNull(back.reader!!.light.bgImage)
    }

    @Test
    fun reedenRealWorldPackage_fullMappingToMd3() {
        val schemaJson = JSONObject().apply {
            put("name", "护眼")
            put("backgroundColor", "#FFF3F7EE")
            put("textColor", "#FF2F3A2E")
            put("primaryColor", "#FF4E7A5B")
            put("backgroundImageUrl", "0123456789ABCDEF0123456789ABCDEF")
            put("backgroundImageOpacity", 0.8)
            put("backgroundImageFit", "cover")
            put("backgroundImageBlur", 2.0)
            put("layoutConfig", JSONObject().apply {
                put("fontSize", 17.5)
                put("lineSpacing", 12.0)
                put("paragraphSpacing", 3.0)
                put("paddingLeft", 18.0)
                put("paddingRight", 18.0)
                put("letterSpacing", 0.5)
                put("paragraphIndent", "double")
                put("titleAlign", "center")
                put("txtTitleFontSizeDiff", 3.0)
                put("titleBoldEnabled", true)
                put("fontBold", 700.0)
                put("fontFamily", "12")
                put("turnPageType", "simulation")
            }.toString())
            put("themeMode", "light")
        }
        val light = JSONObject().apply {
            put("enabled", true)
            put("author", "测试作者")
            put("description", "真实结构的 Reeden 主题包")
            put("primaryColor", "#FFD97757")
            put("accentColor", "#FFB4532A")
            put("backgroundColor", "#FFFAF9F6")
            put("foregroundColor", "#FF1C1917")
            put("mutedForegroundColor", "#FF78716C")
            put("cardColor", "#9FFFECEF")       // 半透明卡片
            put("cardForegroundColor", "#FF1C1917")
            put("mutedColor", "#FFE7E2D8")
            put("borderColor", "#FFD6D3D1")
            put("dividerColor", "#33D6D3D1")
            put("shelfColor", "#FFF0EDE6")
            put("inputBackgroundColor", "#FFF3F1EA")
            put("backgroundImage", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")
            put("cardBackgroundImage", "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB")
            put("coverGalleryId", "g1")
            put("navbarPackId", "n1")
            put("readerColorSchemaId", "r1")
            put("cardRadius", 12.0)
            put("cardBorder", true)
            put("backgroundImageBlur", 6.0)
            put("dialogBackgroundColor", "#FF000000")
            put("themeEffectType", "snow")
        }
        val dark = JSONObject().apply {
            put("enabled", false)               // 作者没做深色，颜色是残留值
            put("backgroundColor", "#FF000000")
            put("foregroundColor", "#FF00FF00")
            put("primaryColor", "#FF00FF00")
        }
        val root = JSONObject().apply {
            put("name", "铭 · 粉色小窝")
            put("light", light)
            put("dark", dark)
        }
        val c1 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 1, 1)
        val c2 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 2, 2, 2)
        val c10 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 10, 10, 10)
        val svg = "<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()
        val entries = mapOf(
            "theme.json" to root.toString().toByteArray(),
            "light/theme_bg.img" to png,
            "light/card_bg.img" to png2,
            "cover_gallery/g1/meta.json" to JSONObject().put("name", "封面").toString().toByteArray(),
            "cover_gallery/g1/1.jpg" to c1,
            "cover_gallery/g1/2.jpg" to c2,
            "cover_gallery/g1/10.jpg" to c10,
            "navbar_pack/n1/bookshelf_normal.png" to png,
            "navbar_pack/n1/bookshelf_selected.png" to png2,
            "navbar_pack/n1/home_normal.png" to png,
            "navbar_pack/n1/feature_normal.png" to png,
            "navbar_pack/n1/settings_normal.png" to png,
            "navbar_pack/n1/notes_normal.png" to png,
            "navbar_pack/n1/feature_normal.svg" to svg,
            "reader_schema/r1/schema.json" to schemaJson.toString().toByteArray(),
            "reader_schema/r1/bg.img" to png2,
        )
        val red = ReedenCodec.RED4_HEADER + ZipUtils.zip(entries)
        val mem = Mem()
        val t = ThemeDecoder.decode("粉色小窝.red", red, mem.ctx).single()

        // 元数据
        assertEquals("铭 · 粉色小窝", t.name)
        assertEquals("测试作者", t.author)
        assertEquals(12f, t.cardRadius)
        // 浅色配色：逐字段核对
        assertEquals("#FFD97757", t.light.primary)
        assertEquals("#FFB4532A", t.light.secondary)
        assertEquals("#FFFAF9F6", t.light.background)
        assertEquals("#9FFFECEF", t.light.surface)        // 卡片透明度保留
        assertEquals("#FF1C1917", t.light.onBackground)
        assertEquals("#FF78716C", t.light.onSurfaceVariant)
        assertEquals("#FFE7E2D8", t.light.bottomBar)
        assertEquals("#FFD6D3D1", t.light.outline)
        assertEquals("#FFF0EDE6", t.light.shelf)
        assertEquals("#33D6D3D1", t.light.divider)
        assertEquals("#FFF3F1EA", t.light.inputBackground)
        // 深色：enabled=false 的残留色不能用，必须按浅色派生
        assertTrue(t.notes.any { it.contains("未启用深色模式") })
        assertTrue(ColorUtils.isDark(ColorUtils.parse(t.dark.background)!!))
        assertTrue(ColorUtils.contrast(ColorUtils.parse(t.dark.onBackground)!!, ColorUtils.parse(t.dark.background)!!) >= 4.5)
        assertTrue(ColorUtils.distance(ColorUtils.parse(t.dark.primary)!!, ColorUtils.parse("#FF00FF00")!!) > 100)

        // 资源
        assertNotNull(t.assets.bgLight)
        assertNotNull(t.assets.panelLight)
        assertNull(t.assets.bgDark)
        assertEquals(3, t.assets.coverLight.size)
        assertTrue(mem.assets[t.assets.coverLight[0]]!!.contentEquals(c1))
        assertTrue(mem.assets[t.assets.coverLight[1]]!!.contentEquals(c2))
        assertTrue(mem.assets[t.assets.coverLight[2]]!!.contentEquals(c10))
        assertEquals(3, t.assets.coverDark.size)
        assertEquals("bookshelf", "bookshelf")
        assertNotNull(t.assets.navIcons["bookshelf"])
        assertNotNull(t.assets.navIcons["bookshelf.selected"])
        assertNotNull(t.assets.navIcons["explore"])
        assertNotNull(t.assets.navIcons["rss"])
        assertNotNull(t.assets.navIcons["my"])
        assertNull(t.assets.navIcons["notes"])
        assertTrue(t.notes.any { it.contains("SVG") })
        assertTrue(t.notes.any { it.contains("首页") })

        // 阅读样式：来自 reader_schema
        val r = t.reader!!
        assertEquals("#FFF3F7EE", r.light.bgColor)
        assertEquals("#FF2F3A2E", r.light.textColor)
        assertEquals("#FF4E7A5B", r.light.accentColor)
        assertNotNull(r.light.bgImage)
        assertEquals(80, r.light.bgAlpha)
        assertEquals(18, r.fontSize)      // 17.5 四舍五入
        assertEquals(14, r.lineSpacing)      // Orange 物理行高模型换算：(17.5+12)*10/(17.5*2400/2048)
        assertEquals(0, r.paragraphSpacing)  // 段距 3 < 行间距 12，折算额外段距为 0
        assertEquals(18, r.paddingLeft)
        assertEquals(18, r.paddingRight)
        // 新增的排版字段
        assertEquals(0.5f / 17.5f, r.letterSpacing!!, 0.001f) // 已换算为 em
        assertEquals("　　", r.paragraphIndent)
        assertEquals(1, r.titleMode)
        assertEquals(3, r.titleSize)
        assertEquals(true, r.titleSizeRelative)
        assertEquals(true, r.titleBold)
        assertEquals(2, r.pageAnim)
        assertEquals(true, r.bold)
        // 卡片描边 / 背景模糊
        assertTrue(t.cardBorder)
        assertEquals("#FFD6D3D1", t.cardBorderColor)
        assertEquals(6, t.bgBlur)
        assertTrue(t.notes.any { it.contains("reader_schema") })
        assertTrue(t.notes.any { it.contains("模糊") })
        assertTrue(t.notes.any { it.contains("动态特效") })

        // 转 MD3 主题包
        val out = ThemeEncoder.convert(t, AppKind.MD3, mem.source, tmp.newFolder("real2md3"), true)
        val zip = ZipUtils.unzip(java.io.File(out.files.first { it.name.endsWith("_MD3主题包.zip") }.path).readBytes())
        val manifest = parseJson(zip.getValue("manifest.json")) as JSONObject
        val cfg = manifest.getJSONObject("config")
        assertEquals(ColorUtils.parse("#FFFAF9F6"), cfg.getInt("themeBackgroundColor"))
        assertEquals(ColorUtils.parse("#9FFFECEF"), cfg.getInt("labelContainerColor"))
        assertEquals(ColorUtils.parse("#FFD97757"), cfg.getInt("themeColor"))
        // 栏色 = mutedColor（该主题没有 tabBackgroundColor），夜间由浅色派生
        assertEquals(ColorUtils.parse("#FFE7E2D8"), cfg.getInt("secondaryThemeColor"))
        assertTrue(ColorUtils.isDark(cfg.getInt("secondaryThemeColorNight")))
        assertTrue(cfg.getBoolean("enableBlur"))
        assertTrue(cfg.getBoolean("enableProgressiveBlur"))
        assertEquals(94, cfg.getInt("bottomBarOpacity"))
        assertEquals(ColorUtils.parse("#FF1C1917"), cfg.getInt("primaryTextColor"))
        assertEquals(ColorUtils.parse("#FF78716C"), cfg.getInt("secondaryTextColor"))
        assertEquals(ColorUtils.parse("#FFF0EDE6"), cfg.getInt("bookshelfCardColor"))
        assertTrue(cfg.getBoolean("enableItemDivider"))
        assertEquals(ColorUtils.parse("#33D6D3D1"), cfg.getInt("itemDividerColor"))
        assertEquals(ColorUtils.parse("#FFF3F1EA"), cfg.getInt("bookInfoInputColor"))
        assertTrue(cfg.getBoolean("overrideBaseCardCornerRadius"))
        assertEquals(12f, cfg.getDouble("baseCardCornerRadius").toFloat(), 0.01f)
        // 卡片背景图必须打开 enableContainerBackgroundImage 才会显示
        assertTrue(cfg.getBoolean("enableContainerBackgroundImage"))
        // 卡片描边与背景模糊
        assertTrue(cfg.getBoolean("overrideBaseCardBorder"))
        assertEquals(ColorUtils.parse("#FFD6D3D1"), cfg.getInt("baseCardBorderColor"))
        assertEquals(6, cfg.getInt("bgImageBlurring"))
        assertEquals(6, cfg.getInt("bgImageNBlurring"))
        assertEquals("0", cfg.getString("themeMode"))
        val assetMap = manifest.getJSONObject("assets")
        assertTrue(zip.containsKey(assetMap.getString("background.light")))
        assertTrue(zip.containsKey(assetMap.getString("container.large.light")))
        assertTrue(zip.containsKey(assetMap.getString("navigation.bookshelf")))
        assertTrue(zip.containsKey(assetMap.getString("navigation.bookshelf.selected")))
        assertTrue(zip.containsKey(assetMap.getString("navigation.explore")))
        assertTrue(zip.containsKey(assetMap.getString("navigation.rss")))
        assertTrue(zip.containsKey(assetMap.getString("navigation.my")))
        val albums = manifest.getJSONArray("coverAlbums")
        assertEquals(1, albums.length())
        assertEquals(3, albums.getJSONObject(0).getJSONArray("lightImages").length())

        // 转 MD3 阅读样式包
        val styleZip = ZipUtils.unzip(java.io.File(out.files.first { it.name.endsWith("_MD3阅读样式.zip") }.path).readBytes())
        val rc = parseJson(styleZip.getValue("readConfig.json")) as JSONObject
        assertEquals(2, rc.getInt("bgType"))
        assertTrue(styleZip.containsKey(rc.getString("bgStr")))
        assertEquals(80, rc.getInt("bgAlpha"))
        assertEquals("#FF2F3A2E", rc.getString("textColor"))
        assertEquals("#FF4E7A5B", rc.getString("textAccentColor"))
        assertEquals(18, rc.getInt("textSize"))
        assertEquals(14, rc.getInt("lineSpacingExtra"))
        assertEquals(0, rc.getInt("paragraphSpacing"))
        assertEquals(18, rc.getInt("paddingLeft"))
        assertEquals(18, rc.getInt("paddingRight"))
        assertEquals(0, rc.getInt("bgTypeNight"))
        assertTrue(ColorUtils.isDark(ColorUtils.parse(rc.getString("bgStrNight"))!!))
        // 阅读样式的扩展排版字段
        assertEquals(0.5f / 17.5f, rc.getDouble("letterSpacing").toFloat(), 0.001f) // Reeden 字距单位 px -> em
        assertEquals("　　", rc.getString("paragraphIndent"))
        assertEquals(1, rc.getInt("titleMode"))
        assertEquals(21, rc.getInt("titleSize")) // Orange 默认归一化为绝对 titleSize + titleSizeRelative=false
        assertTrue(!rc.getBoolean("titleSizeRelative"))
        assertEquals(700, rc.getInt("titleBold"))
        assertEquals(2, rc.getInt("pageAnim"))

        // 再导出为 Reeden，回读后阅读样式与配色仍在
        val redOut = ThemeEncoder.convert(t, AppKind.REEDEN, mem.source, tmp.newFolder("real2red"), true)
        val backBytes = java.io.File(redOut.files.single().path).readBytes()
        val back = ThemeDecoder.decode("back.red", backBytes, Mem().ctx).single()
        assertEquals(t.light.primary, back.light.primary)
        assertEquals(t.light.surface, back.light.surface)
        assertEquals(t.light.shelf, back.light.shelf)
        assertEquals(t.reader!!.fontSize, back.reader!!.fontSize)
        assertTrue(back.cardBorder)
        assertEquals(12f, back.cardRadius)
        assertEquals(6, back.bgBlur)
        assertEquals(t.reader!!.light.bgColor, back.reader!!.light.bgColor)
        assertEquals(t.reader!!.light.textColor, back.reader!!.light.textColor)
        assertNotNull(back.reader!!.light.bgImage)
        assertNotNull(back.assets.bgLight)
        assertNotNull(back.assets.panelLight)
    }

    @Test
    fun readingoScreenshotPalette_isExtractedReasonably() {
        // 模拟一张 Readingo 截图：米绿背景 + 绿色标题带 + 深色正文 + 橙色按钮
        val w = 60
        val h = 100
        val bg = ColorUtils.rgb(243, 247, 238)
        val green = ColorUtils.rgb(78, 122, 91)
        val ink = ColorUtils.rgb(47, 58, 46)
        val orange = ColorUtils.rgb(217, 119, 87)
        val pixels = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                y in 6..14 && x in 4..55 -> green
                y in 30..34 && x in 6..53 -> ink
                y in 44..48 && x in 6..53 -> ink
                y in 58..62 && x in 6..53 -> ink
                y in 84..94 && x in 4..22 -> orange
                else -> bg
            }
        }
        val t = com.yuemei.themebridge.format.ReadingoExtractor.extractFromPixels(pixels, w, h, "截图", Mem().ctx)
        assertEquals(AppKind.READINGO, t.source)
        assertEquals("#FFF3F7EE", t.light.background)
        // 主色应当是高饱和的绿色或橙色之一，且不是背景色
        val primary = ColorUtils.parse(t.light.primary)!!
        assertTrue(ColorUtils.saturation(primary) >= 0.22f)
        assertTrue(ColorUtils.distance(primary, bg) >= 70)
        // 正文色与背景对比度应当足够高
        assertTrue(ColorUtils.contrast(ColorUtils.parse(t.light.onBackground)!!, bg) >= 4.5)
        assertTrue(ColorUtils.isDark(ColorUtils.parse(t.dark.background)!!))
        assertNotNull(t.reader)
        assertTrue(t.notes.any { it.contains("近似") })
    }

    @Test
    fun bundledSampleFiles_areRecognizedAndConvertibleToMd3() {
        val dir = java.io.File("../samples")
        assertTrue("samples 目录不存在: ${dir.absolutePath}", dir.isDirectory)
        val expected = mapOf(
            "青苹果_ARC主题包.zip" to AppKind.ARC,
            "暖阳_Reeden.red" to AppKind.REEDEN,
            "紫调_MD3主题.json" to AppKind.MD3,
        )
        for ((fileName, kind) in expected) {
            val f = java.io.File(dir, fileName)
            assertTrue("缺少样例 $fileName", f.isFile)
            val mem = Mem()
            val t = ThemeDecoder.decode(fileName, f.readBytes(), mem.ctx).single()
            assertEquals("$fileName 来源识别错误", kind, t.source)
            val out = ThemeEncoder.convert(t, AppKind.MD3, mem.source, tmp.newFolder("sample_" + kind.name), true)
            assertTrue(out.files.isNotEmpty())
            val zip = out.files.first { it.name.endsWith("_MD3主题包.zip") }
            val entries = ZipUtils.unzip(java.io.File(zip.path).readBytes())
            val manifest = parseJson(entries.getValue("manifest.json")) as JSONObject
            assertTrue(manifest.getJSONObject("config").getBoolean("enableDeepPersonalization"))
            assertEquals("12", manifest.getJSONObject("config").getString("appTheme"))
        }
    }

    @Test
    fun readStylePackage_carriesThemeFont() {
        val mem = Mem()
        val t = ThemeDecoder.decode("青苹果.zip", arcZip(), mem.ctx).single()
        val fontBytes = byteArrayOf(0, 1, 0, 0, 0x54, 0x54, 0x46, 0x41, 9, 9, 9)
        mem.assets["font.ttf"] = fontBytes
        val withFont = t.copy(assets = t.assets.copy(font = "font.ttf"))
        val zip = ThemeEncoder.md3ReadStyleZip(withFont, mem.source)!!
        val entries = ZipUtils.unzip(zip)
        val rc = parseJson(entries.getValue("readConfig.json")) as JSONObject
        val fontName = rc.getString("textFont")
        assertTrue(fontName.endsWith(".ttf"))
        assertTrue(entries.containsKey(fontName))
        assertTrue(entries.getValue(fontName).contentEquals(fontBytes))
        assertEquals(fontName, rc.getString("titleFont"))

        // 回读：阅读样式包里的字体应被识别成主题字体
        val mem2 = Mem()
        val back = ThemeDecoder.decode("style.zip", zip, mem2.ctx).single()
        assertNotNull(back.assets.font)
        assertTrue(mem2.assets[back.assets.font]!!.contentEquals(fontBytes))
    }

    @Test
    fun downloaderPlace_keepsFileWhenNamesMatch_andMovesOtherwise() {
        val dir = tmp.newFolder("upd")
        // 回归：下载文件名与目标名相同（yuemei-1.4.0.apk）时，之前会先删 dest 再判断是否改名，把刚下好的包删成 0 字节
        val same = java.io.File(dir, "yuemei-1.4.0.apk")
        same.writeBytes(ByteArray(1024) { 1 })
        val placedSame = Downloader.place(same, java.io.File(dir, "yuemei-1.4.0.apk"))
        assertTrue(placedSame.isFile)
        assertEquals(1024L, placedSame.length())
        // 不同名：移动到目标名并覆盖旧文件
        val other = java.io.File(dir, "download.bin")
        other.writeBytes(ByteArray(2048) { 2 })
        val dest = java.io.File(dir, "yuemei-1.5.0.apk")
        dest.writeBytes(ByteArray(10))
        val placed = Downloader.place(other, dest)
        assertEquals(2048L, placed.length())
        assertTrue(!other.exists())
    }

    @Test
    fun localShareServer_servesRegisteredFile_and404() {
        val bytes = "{\"hello\":1}".toByteArray()
        val session = LocalShareServer.serve(
            listOf(LocalShareServer.Entry("a.json", bytes, "application/json")),
            idleMillis = 5_000,
        )
        val conn = java.net.URL("${session.baseUrl}/a.json").openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        assertEquals(200, conn.responseCode)
        assertEquals("application/json", conn.contentType.substringBefore(';'))
        assertTrue(conn.inputStream.use { it.readBytes() }.contentEquals(bytes))
        conn.disconnect()
        val miss = java.net.URL("${session.baseUrl}/missing").openConnection() as java.net.HttpURLConnection
        miss.connectTimeout = 5000
        miss.readTimeout = 5000
        assertEquals(404, miss.responseCode)
        miss.disconnect()
    }

    // ------------------------------------------------------------------ Readingo

    private fun readingoZip(): ByteArray {
        val lightColors = JSONObject().apply {
            put("brand", "#FCA9BEFF")
            put("background", "#F0F0F0FF")
            put("surface", "#FFE0E0FF")
            put("surfaceElevated", "#FFFFFFFF")
            put("textPrimary", "#303030FF")
            put("textSecondary", "#666666FF")
            put("textTertiary", "#999999FF")
            put("onBrand", "#FFFFFFFF")
            put("divider", "#CFC4C5FF")
            put("outline", "#FCA9BE3F")
        }
        val darkColors = JSONObject().apply {
            put("brand", "#CCCCCCFF")
            put("background", "#131313FF")
            put("surface", "#1F1F1FFF")
            put("surfaceElevated", "#343434FF")
            put("textPrimary", "#CCCCCCFF")
            put("textSecondary", "#787878FF")
            put("divider", "#716768FF")
            put("outline", "#0000003F")
        }
        val theme = JSONObject().apply {
            put("0", "t_abc123")
            put("1", "桃桃")
            put("ver", 1)
            put("platform", "android")
            put("androidExt", JSONObject().apply {
                put("ver", 2)
                put("light", JSONObject().apply {
                    put("colors", lightColors)
                    put("backgroundImage", "t_abc123_light.bg")
                })
                put("dark", JSONObject().apply { put("colors", darkColors) })
            })
        }
        val lightReader = JSONObject().apply {
            put("name", "桃桃")
            put("bgColor", ColorUtils.parse("#FFF2EFE9"))
            put("textColor", ColorUtils.parse("#FF33302C"))
            put("highlightColor", ColorUtils.parse("#FFD97757"))
            put("fontSize", 17.5)
            put("linePadding", 14)
            put("paraPadding", 4)
            put("leftPadding", 20)
            put("rightPadding", 20)
            put("chapterTitleAlignment", "center")
            put("chapterTitleFontSize", 22)
            put("isFakeBoldText", true)
            put("charSpace", 1.2)
            put("bgName", "bg_light.jpg")
        }
        val darkReader = JSONObject().apply {
            put("name", "桃桃")
            put("bgColor", ColorUtils.parse("#FF1B1B1B"))
            put("textColor", ColorUtils.parse("#FFCCCCCC"))
            put("highlightColor", ColorUtils.parse("#FFE0A070"))
            put("fontSize", 17.5)
        }
        val android = JSONObject().apply {
            put("platform", "android")
            put("readerTheme", JSONObject().apply {
                put("lightConfigPath", "android/reader/config_light.json")
                put("darkConfigPath", "android/reader/config_dark.json")
            })
            put("coverLight", JSONObject().apply { put("files", JSONArray().put("android/covers/c1/cover_1.jpg")) })
            put("tabBarProfileLight", JSONObject().apply {
                put("files", JSONArray()
                    .put("android/tab/light/icon_shelf_normal.png")
                    .put("android/tab/light/icon_shelf_selected.png")
                    .put("android/tab/light/icon_statistic_normal.png"))
            })
        }
        return ZipUtils.zip(
            mapOf(
                "theme.json" to theme.toString().toByteArray(),
                "android.json" to android.toString().toByteArray(),
                "t_abc123_light.bg" to png,
                "android/reader/config_light.json" to lightReader.toString().toByteArray(),
                "android/reader/config_dark.json" to darkReader.toString().toByteArray(),
                "android/reader/bg_light.jpg" to png2,
                "android/covers/c1/cover_1.jpg" to png,
                "android/tab/light/icon_shelf_normal.png" to png,
                "android/tab/light/icon_shelf_selected.png" to png2,
                "android/tab/light/icon_statistic_normal.png" to png,
            )
        )
    }

    private fun hkdfForTest(secret: String, salt: ByteArray, info: String): ByteArray {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(secret.toByteArray())
        mac.init(javax.crypto.spec.SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < 32) {
            mac.reset(); mac.update(t); mac.update(info.toByteArray()); mac.update(i.toByte()); t = mac.doFinal(); out.write(t); i++
        }
        return out.toByteArray().copyOf(32)
    }

    /** 按 Readingo .rgshare2 规范加密（无密码，使用内置分享密钥）。 */
    private fun encryptReadingo2(payload: ByteArray): ByteArray {
        val salt = ByteArray(32) { (it + 1).toByte() }
        val nonce = ByteArray(12) { (it + 7).toByte() }
        val key = hkdfForTest("Readingo.ThemeShare2.BuiltinKey.v1.20260607", salt, "theme-share2")
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.GCMParameterSpec(128, nonce))
        val enc = cipher.doFinal(payload)
        val meta = JSONObject().apply {
            put("encryption", JSONObject().apply {
                put("algorithm", "AES.GCM")
                put("keyDerivation", "builtin-v1")
                put("nonce", b64Encode(nonce))
                put("passwordProtected", false)
                put("salt", b64Encode(salt))
            })
            put("format", "rgshare2")
            put("shareType", "theme")
            put("version", 1)
        }
        val metaBytes = meta.toString().toByteArray()
        val out = ByteArrayOutputStream()
        out.write("RGSHARE2".toByteArray(Charsets.US_ASCII))
        out.write(1)
        out.write((metaBytes.size ushr 24) and 0xFF)
        out.write((metaBytes.size ushr 16) and 0xFF)
        out.write((metaBytes.size ushr 8) and 0xFF)
        out.write(metaBytes.size and 0xFF)
        out.write(metaBytes)
        out.write(enc)
        return out.toByteArray()
    }

    @Test
    fun readingoZip_mapsColorsReaderCoversAndTabs() {
        val mem = Mem()
        val t = ThemeDecoder.decode("桃桃.rgshare", readingoZip(), mem.ctx).single()
        assertEquals(AppKind.READINGO, t.source)
        assertEquals("桃桃", t.name)
        // RGBA → ARGB
        assertEquals("#FFFCA9BE", t.light.primary)
        assertEquals("#FFF0F0F0", t.light.background)
        assertEquals("#FFFFFFFF", t.light.surface)          // surfaceElevated（卡片）
        assertEquals("#FFFFE0E0", t.light.bottomBar)        // surface（栏）
        assertEquals("#FF303030", t.light.onBackground)
        assertEquals("#FF666666", t.light.onSurfaceVariant)
        assertEquals("#FFCFC4C5", t.light.divider)
        assertEquals("#3FFCA9BE", t.light.outline)
        assertEquals("#FFCCCCCC", t.dark.primary)
        assertEquals("#FF131313", t.dark.background)
        assertEquals("#FF343434", t.dark.surface)
        // 资源
        assertNotNull(t.assets.bgLight)
        assertNull(t.assets.bgDark)
        assertEquals(1, t.assets.coverLight.size)
        assertNotNull(t.assets.navIcons["bookshelf"])
        assertNotNull(t.assets.navIcons["bookshelf.selected"])
        assertNull(t.assets.navIcons["rss"])                 // statistic 在 MD3 没有对应位
        assertTrue(t.notes.any { it.contains("statistic") })
        // 阅读样式
        val r = t.reader!!
        assertEquals("#FFF2EFE9", r.light.bgColor)
        assertEquals("#FF33302C", r.light.textColor)
        assertEquals("#FFD97757", r.light.accentColor)
        assertNotNull(r.light.bgImage)
        assertEquals(18, r.fontSize)                          // 17.5 四舍五入
        assertEquals(16, r.lineSpacing)                        // Orange physicalLayoutFromReadingo 校准换算
        assertEquals(0, r.paragraphSpacing)                    // max(0, 4-14) = 0
        assertEquals(20, r.paddingLeft)
        assertEquals(20, r.paddingRight)
        assertEquals(1, r.titleMode)
        assertEquals(22, r.titleSize)
        assertEquals(false, r.titleSizeRelative)
        assertEquals(0.2f, r.letterSpacing!!, 0.001f)
        assertEquals(true, r.bold)
        assertEquals("#FF1B1B1B", r.dark.bgColor)

        // 转 MD3：主题包能生成，阅读样式包带背景图
        val out = ThemeEncoder.convert(t, AppKind.MD3, mem.source, tmp.newFolder("rg2md3"), true)
        val zip = ZipUtils.unzip(java.io.File(out.files.first { it.name.endsWith("_MD3主题包.zip") }.path).readBytes())
        val cfg = (parseJson(zip.getValue("manifest.json")) as JSONObject).getJSONObject("config")
        assertEquals(ColorUtils.parse("#FFF0F0F0"), cfg.getInt("themeBackgroundColor"))
        assertEquals(ColorUtils.parse("#FFFCA9BE"), cfg.getInt("themeColor"))
        val styleZip = ZipUtils.unzip(java.io.File(out.files.first { it.name.endsWith("_MD3阅读样式.zip") }.path).readBytes())
        val rc = parseJson(styleZip.getValue("readConfig.json")) as JSONObject
        // 阅读样式带背景图：bgType=2，bgStr 指向包内图片；正文文字色仍是原样
        assertEquals(2, rc.getInt("bgType"))
        assertTrue(rc.getString("bgStr").let { it.startsWith("reader_bg_day") || it.startsWith("bg_light") })
        assertTrue(styleZip.containsKey(rc.getString("bgStr")))
        assertEquals("#FF33302C", rc.getString("textColor"))
        assertEquals(18, rc.getInt("textSize"))
    }

    @Test
    fun readingoShare2_decryptsWithBuiltinKey_andPasswordPackIsReported() {
        val zip = readingoZip()
        val enc = encryptReadingo2(zip)
        assertEquals("RGSHARE2", String(enc, 0, 8, Charsets.US_ASCII))
        val mem = Mem()
        val t = ThemeDecoder.decode("桃桃.rgshare2", enc, mem.ctx).single()
        assertEquals(AppKind.READINGO, t.source)
        assertEquals("#FFFCA9BE", t.light.primary)
        assertEquals("Readingo 主题包 (.rgshare2)", t.sourceFormat)
        // 密文被篡改 → 明确报错
        val bad = enc.copyOf()
        bad[bad.size - 1] = (bad[bad.size - 1].toInt() xor 0x55).toByte()
        val err = runCatching { ThemeDecoder.decode("坏.rgshare2", bad, Mem().ctx) }.exceptionOrNull()
        assertTrue(err is com.yuemei.themebridge.format.UnsupportedThemeException)
        assertTrue(err!!.message!!.contains("解密失败"))
    }

    @Test
    fun unknownFile_throwsFriendlyError() {
        try {
            ThemeDecoder.decode("readme.txt", "hello world".toByteArray(), Mem().ctx)
            throw AssertionError("应当抛出异常")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("无法识别"))
        }
    }
}
