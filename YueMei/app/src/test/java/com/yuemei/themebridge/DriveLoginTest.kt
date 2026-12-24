package com.yuemei.themebridge

import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.net.drive.CookieStore
import com.yuemei.themebridge.net.drive.DriveManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveLoginTest {

    @Test
    fun baiduLoginRequiresBdussCookie() {
        val cs = CookieStore()
        assertFalse(DriveManager.loggedIn(LinkKind.BAIDU, cs))
        cs.absorb(listOf("STOKEN=abc; Domain=.baidu.com; Path=/"), "pan.baidu.com")
        assertFalse(DriveManager.loggedIn(LinkKind.BAIDU, cs))
        cs.absorb(listOf("BDUSS=xyz123; Domain=.baidu.com; Path=/"), "pan.baidu.com")
        assertTrue(DriveManager.loggedIn(LinkKind.BAIDU, cs))
    }

    @Test
    fun quarkAndXunleiLoginCookies() {
        val quark = CookieStore()
        assertFalse(DriveManager.loggedIn(LinkKind.QUARK, quark))
        quark.absorb(listOf("__pus=token; Domain=.quark.cn; Path=/"), "pan.quark.cn")
        assertTrue(DriveManager.loggedIn(LinkKind.QUARK, quark))

        val xunlei = CookieStore()
        assertFalse(DriveManager.loggedIn(LinkKind.XUNLEI, xunlei))
        xunlei.absorb(listOf("xluser-ssl=abc; Domain=.xunlei.com; Path=/"), "pan.xunlei.com")
        assertTrue(DriveManager.loggedIn(LinkKind.XUNLEI, xunlei))
    }
}
