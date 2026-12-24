package com.yuemei.themebridge

import com.yuemei.themebridge.format.Md3Bundle
import com.yuemei.themebridge.format.Md3PkgKind
import com.yuemei.themebridge.format.ZipUtils
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Md3BundleTest {

    @Test
    fun baseName_stripsFormatSuffixesAndDuplicates() {
        assertEquals("暖阳", Md3Bundle.baseName("暖阳_MD3应用主题.zip"))
        assertEquals("暖阳", Md3Bundle.baseName("暖阳 MD3 排版.zip"))
        assertEquals("暖阳", Md3Bundle.baseName("暖阳 · MD3"))
        assertEquals("暖阳", Md3Bundle.baseName("暖阳 (2)"))
        assertEquals("暖阳", Md3Bundle.baseName("暖阳_MD3主题包 (2).zip"))
        assertEquals("暖阳", Md3Bundle.baseName("暖阳_阅读排版.zip"))
        assertEquals("暖阳", Md3Bundle.baseName("暖阳_Reeden.red"))
        assertEquals("my theme", Md3Bundle.baseName("My Theme_MD3主题包.zip"))
    }

    @Test
    fun sameTheme_matchesThemeAndLayoutNames() {
        assertTrue(Md3Bundle.sameTheme("暖阳 · MD3", "暖阳_MD3排版"))
        assertTrue(Md3Bundle.sameTheme("暖阳", "暖阳_MD3应用主题.zip"))
        assertTrue(Md3Bundle.sameTheme("暖阳主题", "暖阳"))
        assertFalse(Md3Bundle.sameTheme("暖阳", "青苹果"))
        assertFalse(Md3Bundle.sameTheme("测试RED", "测试阅读"))
        assertFalse(Md3Bundle.sameTheme("", "暖阳"))
    }

    @Test
    fun classify_detectsThemeLayoutAndOthers() {
        val themeZip = ZipUtils.zip(
            mapOf(
                "manifest.json" to JSONObject().put("name", "测试").put("config", JSONObject()).toString().toByteArray(),
                "assets/background/light.png" to byteArrayOf(1, 2, 3),
            )
        )
        assertEquals(Md3PkgKind.THEME, Md3Bundle.classify(themeZip))

        val md3Layout = JSONObject()
            .put("name", "测试")
            .put("bgType", 0).put("bgStr", "#FFF5F5F5")
            .put("textColor", "#FF222222").put("textSize", 17)
            .put("titleSize", 21).put("titleSizeRelative", false)
            .put("highlightRules", JSONArray())
        val layoutZip = ZipUtils.zip(mapOf("readConfig.json" to md3Layout.toString().toByteArray()))
        assertEquals(Md3PkgKind.LAYOUT, Md3Bundle.classify(layoutZip))

        val arcLayout = JSONObject()
            .put("name", "ARC排版")
            .put("bgType", 0).put("bgStr", "/storage/emulated/0/bg.png")
            .put("textColor", "#FF222222").put("textSize", 17)
            .put("titleSizeDiff", 3).put("underlineMode", 1)
        val arcZip = ZipUtils.zip(mapOf("readConfig.json" to arcLayout.toString().toByteArray()))
        assertEquals(Md3PkgKind.NONE, Md3Bundle.classify(arcZip))

        val plainZip = ZipUtils.zip(mapOf("readme.txt" to "hi".toByteArray()))
        assertEquals(Md3PkgKind.NONE, Md3Bundle.classify(plainZip))
        assertEquals(Md3PkgKind.NONE, Md3Bundle.classify("not a zip".toByteArray()))
    }
}
