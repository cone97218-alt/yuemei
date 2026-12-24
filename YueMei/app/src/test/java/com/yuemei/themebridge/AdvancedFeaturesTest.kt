package com.yuemei.themebridge

import com.yuemei.themebridge.format.AssetSink
import com.yuemei.themebridge.format.AssetSource
import com.yuemei.themebridge.format.ColorUtils
import com.yuemei.themebridge.format.DecodeContext
import com.yuemei.themebridge.format.ReedenCodec
import com.yuemei.themebridge.format.ReadingoExporter
import com.yuemei.themebridge.format.ThemeDecoder
import com.yuemei.themebridge.format.TemplatePack
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.format.ZipUtils
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.net.LinkParser
import com.yuemei.themebridge.net.drive.NetdiskPure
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
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class AdvancedFeaturesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // 构造一个带真实 PNG 结构（含 IHDR/IEND 尺寸）的最小位图字节
    private fun png(w: Int, h: Int, seed: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        bos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            val len = data.size
            bos.write(byteArrayOf((len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
            bos.write(type.toByteArray(StandardCharsets.US_ASCII))
            bos.write(data)
            bos.write(byteArrayOf(0, 0, 0, 0)) // CRC 占位
        }
        val ihdr = ByteArray(13)
        ihdr[0] = (w ushr 24).toByte(); ihdr[1] = (w ushr 16).toByte(); ihdr[2] = (w ushr 8).toByte(); ihdr[3] = w.toByte()
        ihdr[4] = (h ushr 24).toByte(); ihdr[5] = (h ushr 16).toByte(); ihdr[6] = (h ushr 8).toByte(); ihdr[7] = h.toByte()
        ihdr[8] = 8; ihdr[9] = 2
        chunk("IHDR", ihdr)
        chunk("IDAT", byteArrayOf(seed.toByte(), 9, 8, 7))
        chunk("IEND", ByteArray(0))
        return bos.toByteArray()
    }

    private inner class Mem {
        val assets = HashMap<String, ByteArray>()
        val files = HashMap<String, ByteArray>()
        val ctx = DecodeContext(
            newId = { java.util.UUID.randomUUID().toString() },
            sinkFor = { id ->
                AssetSink { key, bytes, ext ->
                    val name = "${id}_${key}${ext ?: ".png"}"
                    assets[name] = bytes
                    name
                }
            },
        )
        val source = AssetSource { name -> assets[name] }
    }

    private fun sampleMd3Theme(mem: Mem): com.yuemei.themebridge.model.UnifiedTheme {
        val bgL = png(600, 1000, 1)
        val bgD = png(600, 1000, 2)
        val nav = png(96, 96, 3)
        val cover = png(200, 300, 4)
        val root = JSONObject()
            .put("name", "高精度测试主题")
            .put("themeColor", ColorUtils.parse("#FF3366CC"))
            .put("themeColorNight", ColorUtils.parse("#FF6699FF"))
            .put("themeBackgroundColor", ColorUtils.parse("#FFF4F6FA"))
            .put("themeBackgroundColorNight", ColorUtils.parse("#FF12161E"))
            .put("labelContainerColor", ColorUtils.parse("#FFFFFFFF"))
            .put("primaryTextColor", ColorUtils.parse("#FF222222"))
            .put("textSize", 18)
            .put("lineSpacingExtra", 14)
            .put("letterSpacing", 0.05)
            .put("underline", true)
            .put("dottedLine", true)
            .put("underlineHeight", 2)
            .put("underlineStrokeWidth", 1.5)
            .put("bgType", 2)
            .put("bgStr", "bg_light.png")
            .put("bgTypeNight", 2)
            .put("bgStrNight", "bg_dark.png")
        val zip = ZipUtils.zip(
            mapOf(
                "readConfig.json" to root.toString().toByteArray(),
                "bg_light.png" to bgL,
                "bg_dark.png" to bgD,
            )
        )
        // 附带 navIcons / cover 通过 theme.json
        val t = ThemeDecoder.decode("testReadConfig.zip", zip, mem.ctx).single()
        return t
    }

    @Test
    fun redExport_writesStandardRed04Magic() {
        val mem = Mem()
        val t = sampleMd3Theme(mem)
        val out = ThemeEncoder.convert(t, AppKind.REEDEN, mem.source, tmp.newFolder("red"), true)
        val bytes = java.io.File(out.files.single().path).readBytes()
        assertTrue(bytes[3] == 0x04.toByte())
        val themes = ThemeDecoder.decode("x.red", bytes, mem.ctx)
        assertEquals(1, themes.size)
        assertNotNull(themes[0].reader!!.light.bgImage)
        assertEquals(0.05f, themes[0].reader!!.letterSpacing!!, 0.001f)
    }

    @Test
    fun readingoExport_rgshareAndEncryptedRgshare2Roundtrip() {
        val mem = Mem()
        val t = sampleMd3Theme(mem)
        val rg1 = ThemeEncoder.readingoRgshare(t, mem.source, encrypt = false)
        val decoded1 = ThemeDecoder.decode("export.rgshare", rg1, mem.ctx)
        assertEquals(1, decoded1.size)
        assertEquals("高精度测试主题", decoded1[0].name)
        assertEquals(AppKind.READINGO, decoded1[0].source)
        assertNotNull(decoded1[0].reader)
        assertNotNull(decoded1[0].reader!!.light.bgImage)

        val rg2 = ThemeEncoder.readingoRgshare(t, mem.source, encrypt = true, password = "mypw123")
        // 不带密码导入应抛出密码提示异常
        var threw = false
        try {
            ThemeDecoder.decode("export.rgshare2", rg2, mem.ctx)
        } catch (e: Exception) {
            threw = true
        }
        assertTrue("密码保护的 rgshare2 无密码导入必须失败", threw)
        val decoded2 = ThemeDecoder.decode("export.rgshare2", rg2, mem.ctx, password = "mypw123")
        assertEquals(1, decoded2.size)
        assertNotNull(decoded2[0].reader)
        assertEquals(18, decoded2[0].reader!!.fontSize)
    }

    @Test
    fun archiveFullKit_exportAndReimportPreservesNavAndReader() {
        val mem = Mem()
        val t0 = sampleMd3Theme(mem)
        // 注入底栏与封面资源
        val navRef = mem.source.run { assetsKey(mem, png(80, 80, 9)) }
        val coverRef = assetsKey(mem, png(200, 300, 10))
        val t = t0.copy(
            assets = t0.assets.copy(
                navIcons = mapOf("bookshelf" to navRef, "bookshelf.selected" to navRef, "my" to navRef),
                coverLight = listOf(coverRef),
            ),
        )
        val zipBytes = ThemeEncoder.arcAppearanceKitZip(t, mem.source)
        val entries = ZipUtils.unzip(zipBytes)
        assertTrue(entries.containsKey("appearance_kit.json"))
        val back = ThemeDecoder.decode("fullkit.zip", zipBytes, mem.ctx)
        assertEquals(1, back.size)
        assertEquals("高精度测试主题", back[0].name)
        assertTrue(back[0].assets.navIcons.containsKey("bookshelf"))
        assertEquals(1, back[0].assets.coverLight.size)
        val conv = ThemeEncoder.convert(t, AppKind.ARC, mem.source, tmp.newFolder("arcout"), true)
        val layoutFile = conv.files.first { it.name.endsWith("_ARC阅读排版.zip") }
        val lback = ThemeDecoder.decode("layout.zip", java.io.File(layoutFile.path).readBytes(), Mem().ctx)
        assertNotNull(lback[0].reader)
        assertEquals(18, lback[0].reader!!.fontSize)
    }

    private fun assetsKey(mem: Mem, bytes: ByteArray): String {
        val name = "asset_${mem.assets.size}.png"
        mem.assets[name] = bytes
        return name
    }

    private fun sampleReedenThemeJson(): JSONObject = JSONObject().apply {
        val md5 = ReedenCodec.md5Upper(png(600, 1000, 21))
        put("name", "RED10测试")
        put("light", JSONObject().apply {
            put("primaryColor", "#FF3366CC")
            put("backgroundColor", "#FFF5F7FA")
            put("backgroundImage", md5)
            put("readerColorSchemaId", "s1")
        })
        put("dark", JSONObject().apply {
            put("primaryColor", "#FF6699FF")
            put("backgroundColor", "#FF111111")
        })
    }

    private fun sampleReedenSchemaJson(): JSONObject = JSONObject().apply {
        put("name", "阅读配色")
        put("backgroundColor", "#FFF5F7FA")
        put("textColor", "#FF222222")
        put("layoutConfig", JSONObject().put("fontSize", 18))
        put("backgroundImageUrl", "bg.img")
    }

    @Test
    fun red10_withRedKey_decryptsAndDecodes() {
        val keyBytes = ByteArray(32) { (it * 3 + 7).toByte() }
        val redKeyHex = keyBytes.joinToString("") { "%02x".format(it) }
        val nonce = ByteArray(12) { (it + 100).toByte() }

        val themeJson = sampleReedenThemeJson().toString().toByteArray(Charsets.UTF_8)
        val bgImg = png(600, 1000, 21)
        val schemaJson = sampleReedenSchemaJson().toString().toByteArray(Charsets.UTF_8)
        val schemaBg = png(600, 1000, 22)

        val entriesMap = LinkedHashMap<String, ByteArray>()
        entriesMap["theme.json"] = themeJson
        entriesMap["reader_schema/s1/schema.json"] = schemaJson
        entriesMap["reader_schema/s1/bg.img"] = schemaBg

        // 资源区：连续无间隔拼接
        val resBos = ByteArrayOutputStream()
        val entryArr = JSONArray()
        var cursor = 0L
        for ((path, data) in entriesMap) {
            resBos.write(data)
            entryArr.put(JSONObject().apply {
                put("path", path)
                put("offset", cursor)
                put("length", data.size)
                put("sha256", MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) })
            })
            cursor += data.size
        }
        val manifest = JSONObject().put("version", 2).put("payloadKind", "directory").put("entries", entryArr).toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
        val encManifest = cipher.doFinal(manifest)

        val header = JSONObject().apply {
            put("version", 2)
            put("algorithm", "aes-256-gcm-manifest")
            put("resourceType", "themeBundle")
            put("payloadType", "directory")
            put("assetMode", "plain-sequential")
            put("manifestLength", encManifest.size)
            put("manifestNonce", Base64.getEncoder().encodeToString(nonce))
        }.toString().toByteArray(Charsets.UTF_8)

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('R'.code.toByte(), 'E'.code.toByte(), 'D'.code.toByte(), 0x10))
        out.write(byteArrayOf((header.size ushr 24).toByte(), (header.size ushr 16).toByte(), (header.size ushr 8).toByte(), header.size.toByte()))
        out.write(header)
        out.write(encManifest)
        out.write(resBos.toByteArray())

        val red10 = out.toByteArray()
        val mem = Mem()
        val decoded = ThemeDecoder.decode("enc.red", red10, mem.ctx, redKey = redKeyHex)
        assertEquals(1, decoded.size)
        assertEquals("RED10测试", decoded[0].name)
        assertNotNull(decoded[0].reader)

        // 解密导出的标准 RED\x04 也可直接导入
        val pair = com.yuemei.themebridge.format.RedPrivateCodec.decryptToStandardRed(red10, redKeyHex)
        assertTrue(pair.first[3] == 0x04.toByte())
        val decoded2 = ThemeDecoder.decode("dec.red", pair.first, Mem().ctx)
        assertEquals("RED10测试", decoded2[0].name)
    }

    @Test
    fun red10_withoutRedKey_scansPlainResourcesAndRebuilds() {
        val bgImg = png(600, 1000, 31)
        val themeJson = sampleReedenThemeJson().toString().toByteArray(Charsets.UTF_8)
        val header = JSONObject().put("manifestLength", 0).toString().toByteArray(Charsets.UTF_8)

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('R'.code.toByte(), 'E'.code.toByte(), 'D'.code.toByte(), 0x10))
        out.write(byteArrayOf((header.size ushr 24).toByte(), (header.size ushr 16).toByte(), (header.size ushr 8).toByte(), header.size.toByte()))
        out.write(header)
        // 资源区：图片在前，明文 theme.json 在图片之后（扫描器会在尾部提取 JSON）
        out.write(bgImg)
        out.write(themeJson)

        val red10 = out.toByteArray()
        val themes = ThemeDecoder.decode("plain10.red", red10, Mem().ctx)
        assertEquals(1, themes.size)
        assertTrue(themes[0].notes.any { it.contains("RED 10") })
    }

    @Test
    fun linkParser_strictHostsAndPasswords() {
        // 正常网盘
        assertEquals(LinkKind.BAIDU, LinkParser.classify("https://pan.baidu.com/s/1AbCdEfGh?pwd=abcd").kind)
        assertEquals("abcd", LinkParser.classify("https://pan.baidu.com/s/1AbCdEfGh?pwd=abcd").password)
        assertEquals(LinkKind.QUARK, LinkParser.classify("https://pan.quark.cn/s/abcdef123456").kind)
        assertEquals(LinkKind.PAN123, LinkParser.classify("https://www.123pan.com/s/AbCd-Vxyz").kind)
        assertEquals(LinkKind.PAN123, LinkParser.classify("https://www.123865.com/s/AbCd-Vxyz").kind)
        assertEquals(LinkKind.ALIYUN, LinkParser.classify("https://www.alipan.com/s/abc123").kind)
        assertEquals(LinkKind.XUNLEI, LinkParser.classify("https://pan.xunlei.com/s/VNxyz").kind)
        assertEquals(LinkKind.LANZOU, LinkParser.classify("https://wwp.lanzoup.com/iABCDEF").kind)
        assertEquals(LinkKind.C189, LinkParser.classify("https://cloud.189.cn/t/abc123").kind)
        assertEquals(LinkKind.PAN115, LinkParser.classify("https://115.com/s/sw123").kind)

        // 仿冒域名 / 路径包含网盘关键词不能误判
        assertEquals(LinkKind.OTHER, LinkParser.classify("https://pan.baidu.com.evil.com/s/123").kind)
        assertEquals(LinkKind.OTHER, LinkParser.classify("https://evil.com/pan.baidu.com/s/123").kind)
        assertEquals(LinkKind.OTHER, LinkParser.classify("https://notquark.com/pan.quark.cn/s/x").kind)
        assertEquals(LinkKind.OTHER, LinkParser.classify("https://123pan.com.evil.cn/s/123").kind)

        // 分享文案中的提取码自动关联到链接
        val links = LinkParser.extract("分享主题给大家 https://pan.baidu.com/s/1HelloWorld 提取码：k9p2 复制这段内容打开")
        assertEquals(1, links.size)
        assertEquals(LinkKind.BAIDU, links[0].kind)
        assertEquals("k9p2", links[0].password)
    }

    @Test
    fun netdiskPure_123panUrlAndAcwCookie() {
        val dl = "https://vip-download-cdn.123pan.com/abc.zip?token=xyz"
        val b64 = Base64.getEncoder().encodeToString(dl.toByteArray(Charsets.UTF_8))
        val raw = "params=" + java.net.URLEncoder.encode(b64, "UTF-8")
        assertEquals(dl, NetdiskPure.decode123DownloadUrl(raw))

        val arg1 = "0123456789abcdef0123456789abcdef01234567"
        val cookie = NetdiskPure.computeAcwScV2(arg1)
        assertEquals(40, cookie.length)
        assertTrue(cookie.all { it in "0123456789abcdef" })
        // 已知向量稳定性验证
        assertEquals(cookie, NetdiskPure.computeAcwScV2(arg1))
    }

    @Test
    fun md3Export_preservesUnderlineAndBasenameBgStr() {
        val mem = Mem()
        val t = sampleMd3Theme(mem)
        val zipBytes = ThemeEncoder.md3ReadStyleZip(t, mem.source)!!
        val entries = ZipUtils.unzip(zipBytes)
        val rc = JSONObject(String(entries.getValue("readConfig.json"), StandardCharsets.UTF_8))
        assertFalse(rc.getString("bgStr").contains("/"))
        assertTrue(rc.getInt("lineSpacingExtra") is Int)
        assertEquals(2, rc.getInt("underlineMode"))
        assertTrue(rc.getBoolean("underline"))
        assertTrue(rc.getBoolean("dottedLine"))
    }

    @Test
    fun templatePack_parseEditAndRebuildZip() {
        val raw = JSONObject()
            .put("id", "abc")
            .put("name", "暖阳")
            .put("description", "desc")
            .put("type", "paged")
            .put("schemaVersion", 1)
            .put("css", ":root { --reader-font-size: 17px; }")
            .put("firstPageHtml", "<div class='head'>{{title}}</div>")
            .put("otherPageHtml", "<div class='body'>{{content}}</div>")
            .put("javascript", "console.log('runtime')")
        val zip = ZipUtils.zip(mapOf("readerTemplate.json" to raw.toString().toByteArray(Charsets.UTF_8)))
        val draft = TemplatePack.parseZip("暖阳_Archive阅读模板.zip", zip)
        assertNotNull(draft)
        assertEquals("暖阳", draft!!.name)
        assertEquals("paged", draft.raw.optString("type"))
        val edited = draft.copy(name = "新模板", css = ":root { --reader-font-size: 20px; }", description = "新描述")
        val rebuilt = TemplatePack.buildZip(edited)
        val back = TemplatePack.parseZip("x.zip", rebuilt)!!
        assertEquals("新模板", back.name)
        assertEquals(":root { --reader-font-size: 20px; }", back.css)
        assertEquals("新描述", back.description)
        // 未编辑字段（javascript/id）保留
        assertEquals("abc", back.raw.optString("id"))
        assertEquals("console.log('runtime')", back.raw.optString("javascript"))
    }
}
