package com.yuemei.themebridge

import com.yuemei.themebridge.format.ZipUtils
import com.yuemei.themebridge.model.LinkKind
import com.yuemei.themebridge.word.WordLinkExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class WordLinkExtractorTest {

    private fun docx(body: String, extra: Map<String, String> = emptyMap()): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        entries["word/document.xml"] = (
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">""" +
                """<w:body>$body</w:body></w:document>"""
            ).toByteArray(Charsets.UTF_8)
        for ((k, v) in extra) entries[k] = v.toByteArray(Charsets.UTF_8)
        return ZipUtils.zip(entries)
    }

    @Test
    fun normalDocxExtractsVisibleLinkAndPassword() {
        val bytes = docx(
            """
            <w:p><w:r><w:t>资料链接：https://pan.quark.cn/s/abc123def456</w:t></w:r></w:p>
            <w:p><w:r><w:t>提取码：qwer</w:t></w:r></w:p>
            """.trimIndent()
        )
        val res = WordLinkExtractor.extract("资料.docx", bytes)
        assertEquals("docx", res.format)
        assertEquals(1, res.links.size)
        val l = res.links[0]
        assertEquals("https://pan.quark.cn/s/abc123def456", l.url)
        assertEquals("qwer", l.password)
        assertEquals(LinkKind.QUARK, l.kind)
        assertFalse(l.fromHidden)
        assertTrue(l.snippet.contains("资料链接"))
        assertEquals("资料.docx", l.docName)
    }

    @Test
    fun hiddenAndWhiteTextPasswordsAreExtractedAndPreferred() {
        val bytes = docx(
            """
            <w:p><w:r><w:t>链接：https://pan.baidu.com/s/1VisibleAbc</w:t></w:r></w:p>
            <w:p><w:r><w:rPr><w:color w:val="FFFFFF"/></w:rPr><w:t>提取码：h1d3</w:t></w:r></w:p>
            <w:p><w:r><w:rPr><w:vanish/></w:rPr><w:t>备用 https://pan.xunlei.com/s/VHidden123 提取码：x9y8</w:t></w:r></w:p>
            <w:p><w:r><w:rPr><w:highlight w:val="white"/></w:rPr><w:t>https://www.123pan.com/s/HlWhite</w:t></w:r></w:p>
            """.trimIndent()
        )
        val res = WordLinkExtractor.extract("隐藏.docx", bytes)
        assertEquals(3, res.links.size)
        val baidu = res.links.first { it.kind == LinkKind.BAIDU }
        assertEquals("h1d3", baidu.password)
        assertFalse(baidu.fromHidden)
        val xunlei = res.links.first { it.kind == LinkKind.XUNLEI }
        assertTrue(xunlei.fromHidden)
        assertEquals("x9y8", xunlei.password)
        val pan123 = res.links.first { it.kind == LinkKind.PAN123 }
        assertTrue(pan123.fromHidden)
        assertTrue(res.hiddenChars > 0)
        assertTrue(res.visibleChars > 0)
    }

    @Test
    fun linkWithInsertedChineseAndSpacesIsReassembled() {
        val bytes = docx(
            """
            <w:p><w:r><w:t>链接1：pan.baidu.com/s/1abc中文def</w:t></w:r></w:p>
            <w:p><w:r><w:t>链接2：https://pan.quark.cn/s/AbC 复制打开</w:t></w:r></w:p>
            <w:p><w:r><w:t>链接3：pan.xunlei.com/s/VNa b c?pwd=1234</w:t></w:r></w:p>
            <w:p><w:r><w:t>提 取 码：a 1 2 3</w:t></w:r></w:p>
            """.trimIndent()
        )
        val res = WordLinkExtractor.extract("插字.docx", bytes)
        assertEquals(3, res.links.size)
        val baidu = res.links.first { it.kind == LinkKind.BAIDU }
        assertEquals("https://pan.baidu.com/s/1abcdef", baidu.url)
        assertEquals("a123", baidu.password)
        val quark = res.links.first { it.kind == LinkKind.QUARK }
        assertEquals("https://pan.quark.cn/s/AbC", quark.url)
        assertEquals("a123", quark.password)
        val xunlei = res.links.first { it.kind == LinkKind.XUNLEI }
        assertEquals("https://pan.xunlei.com/s/VNabc?pwd=1234", xunlei.url)
        assertEquals("1234", xunlei.password)
    }

    @Test
    fun passwordWithSpacesAndSplitKeyword() {
        val text = "链接：pan.quark.cn/s/AbCdEf\n提 取 码：a 1 2 3"
        val links = WordLinkExtractor.extractFromText("t.docx", text)
        assertEquals(1, links.size)
        assertEquals("https://pan.quark.cn/s/AbCdEf", links[0].url)
        assertEquals("a123", links[0].password)
    }

    @Test
    fun docxEntitiesAndFootnoteHiddenPassword() {
        val bytes = docx(
            """<w:p><w:r><w:t>https://pan.baidu.com/s/1EntLink?from=word&amp;x=1</w:t></w:r></w:p>""",
            mapOf(
                "word/footnotes.xml" to
                    """<w:footnotes><w:p><w:r><w:rPr><w:vanish/></w:rPr><w:t>提取码：f00t</w:t></w:r></w:p></w:footnotes>"""
            ),
        )
        val res = WordLinkExtractor.extract("脚注.docx", bytes)
        assertEquals(1, res.links.size)
        assertEquals("https://pan.baidu.com/s/1EntLink?from=word&x=1", res.links[0].url)
        assertEquals("f00t", res.links[0].password)
    }

    @Test
    fun docBinaryHeuristicExtractsLinksAndPassword() {
        val bos = ByteArrayOutputStream()
        bos.write(
            byteArrayOf(
                0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
                0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(),
            )
        )
        bos.write(ByteArray(16))
        bos.write("链接：https://pan.quark.cn/s/DocHeuristic 提取码：ab12".toByteArray(Charsets.UTF_16LE))
        bos.write(ByteArray(5))
        bos.write("https://www.123pan.com/s/abc-def".toByteArray(Charsets.US_ASCII))
        val res = WordLinkExtractor.extract("旧版.doc", bos.toByteArray())
        assertEquals("doc", res.format)
        val quark = res.links.firstOrNull { it.kind == LinkKind.QUARK }
        assertNotNull(quark)
        assertEquals("ab12", quark!!.password)
        val pan123 = res.links.firstOrNull { it.kind == LinkKind.PAN123 }
        assertNotNull(pan123)
        assertTrue(pan123!!.url.contains("123pan.com/s/abc-def"))
        assertTrue(res.warnings.isNotEmpty())
    }

    @Test
    fun duplicateLinksAreDedupedByFinalUrl() {
        val bytes = docx(
            """
            <w:p><w:r><w:t>1. https://pan.baidu.com/s/1abc中文def</w:t></w:r></w:p>
            <w:p><w:r><w:t>2. pan.baidu.com/s/1abcdef</w:t></w:r></w:p>
            <w:p><w:r><w:t>3. http://pan.baidu.com/s/1abcdef</w:t></w:r></w:p>
            """.trimIndent()
        )
        val res = WordLinkExtractor.extract("重复.docx", bytes)
        assertEquals(1, res.links.size)
        assertEquals("https://pan.baidu.com/s/1abcdef", res.links[0].url)
    }
}
