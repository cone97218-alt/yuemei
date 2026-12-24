package com.yuemei.themebridge

import com.yuemei.themebridge.format.AssetSink
import com.yuemei.themebridge.format.AssetSource
import com.yuemei.themebridge.format.DecodeContext
import com.yuemei.themebridge.format.ThemeDecoder
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.format.ZipUtils
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Md3StyleDebugTest {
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

    @Test
    fun redSource_md3ReadStyleZipKeepsReaderBackground() {
        val f = File("../../../research/tmp-red-bg.red")
        if (!f.isFile) return
        val mem = Mem()
        val t = ThemeDecoder.decode(f.name, f.readBytes(), mem.ctx).single()
        println("RED reader light bg=${t.reader?.light?.bgImage} alpha=${t.reader?.light?.bgAlpha}")
        assertNotNull(t.reader?.light?.bgImage)
        val zip = ThemeEncoder.md3ReadStyleZip(t, mem.source)!!
        val entries = ZipUtils.unzip(zip)
        val cfg = JSONObject(entries.getValue("readConfig.json").toString(Charsets.UTF_8))
        println("RED->style entries=${entries.keys} bgType=${cfg.opt("bgType")} bgStr=${cfg.opt("bgStr")} bgAlpha=${cfg.opt("bgAlpha")}")
        assertEquals(2, cfg.optInt("bgType"))
        assertTrue(entries.containsKey(cfg.optString("bgStr")))
    }

    @Test
    fun md3LayoutSource_md3ReadStyleZipKeepsReaderBackground() {
        val f = File("../../../research/tmp-md3-layout.zip")
        if (!f.isFile) return
        val mem = Mem()
        val t = ThemeDecoder.decode(f.name, f.readBytes(), mem.ctx).single()
        println("MD3 layout theme source=${t.source} reader light bg=${t.reader?.light?.bgImage} dark bg=${t.reader?.dark?.bgImage}")
        assertNotNull(t.reader?.light?.bgImage)
        assertNotNull(t.reader?.dark?.bgImage)
        val zip = ThemeEncoder.md3ReadStyleZip(t, mem.source)!!
        val entries = ZipUtils.unzip(zip)
        val cfg = JSONObject(entries.getValue("readConfig.json").toString(Charsets.UTF_8))
        println("MD3->style entries=${entries.keys} bgType=${cfg.opt("bgType")} bgStr=${cfg.opt("bgStr")} bgTypeNight=${cfg.opt("bgTypeNight")} bgStrNight=${cfg.opt("bgStrNight")}")
        assertEquals(2, cfg.optInt("bgType"))
        assertTrue(entries.containsKey(cfg.optString("bgStr")))
        assertEquals(2, cfg.optInt("bgTypeNight"))
        assertTrue(entries.containsKey(cfg.optString("bgStrNight")))
    }
}
