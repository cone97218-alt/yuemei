package com.yuemei.themebridge

import com.yuemei.themebridge.net.drive.DriveDedupe
import com.yuemei.themebridge.net.drive.DriveNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveDedupeTest {

    private fun node(name: String, size: Long = 100, id: String = name) = DriveNode(id = id, name = name, size = size, isDir = false)

    @Test
    fun themeKey_stripsFormatsVersionsAndBrackets() {
        assertEquals("暖阳", DriveDedupe.themeKey("暖阳_Readingo Go 1.2.rgshare"))
        assertEquals("暖阳", DriveDedupe.themeKey("暖阳-Readingo.rgshare"))
        assertEquals("暖阳", DriveDedupe.themeKey("暖阳 v2.red"))
        assertEquals("暖阳", DriveDedupe.themeKey("暖阳 (重制版).zip"))
        assertEquals("暖阳", DriveDedupe.themeKey("暖阳_MD3主题包.zip"))
        assertEquals("小镇来信", DriveDedupe.themeKey("小镇来信_ReadingoGo.rgshare2"))
        assertFalse(DriveDedupe.themeKey("暖阳") == DriveDedupe.themeKey("青苹果"))
    }

    @Test
    fun pickUnique_keepsOnePerThemeAndPrefersHigherVersion() {
        val files = listOf(
            node("暖阳_Readingo.rgshare", 1000),
            node("暖阳_Readingo Go v1.2.rgshare", 1200),
            node("暖阳_Readingo Go v1.3.rgshare", 1300),
            node("青苹果_Reeden.red", 900),
            node("青苹果_MD3.zip", 800),
        )
        val unique = DriveDedupe.pickUnique(files)
        assertEquals(2, unique.size)
        assertTrue(unique.any { it.name == "暖阳_Readingo Go v1.3.rgshare" })
        val dup = DriveDedupe.duplicateIds(files)
        assertEquals(3, dup.size)
        assertTrue("暖阳_Readingo Go v1.3.rgshare" !in dup)
    }
}
