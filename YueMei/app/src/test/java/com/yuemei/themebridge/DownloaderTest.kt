package com.yuemei.themebridge

import com.yuemei.themebridge.net.Downloader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files

class DownloaderTest {

    /** 起一个只应答一次的极简 HTTP 服务：返回本地端口，后台线程写响应。 */
    private fun oneShotServer(body: ByteArray, declaredLength: Int = body.size): ServerSocket {
        val server = ServerSocket(0)
        Thread {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val head = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n" +
                        "Content-Length: $declaredLength\r\nConnection: close\r\n\r\n"
                    val out = sock.getOutputStream()
                    out.write(head.toByteArray(Charsets.ISO_8859_1))
                    out.write(body)
                    out.flush()
                }
            }
        }.apply { isDaemon = true }.start()
        return server
    }

    private fun urlOf(server: ServerSocket) = "http://127.0.0.1:${server.localPort}/file"

    @Test
    fun downloadTo_writesWholeBodyAndDetectsTruncatedResponse() {
        val payload = ByteArray(300_000) { (it % 251).toByte() }
        val dir = Files.createTempDirectory("yuemei-dl").toFile()

        val ok = File(dir, "ok.apk")
        var lastProgress = 0L
        var lastTotal = 0L
        val s1 = oneShotServer(payload)
        val bytes = Downloader.downloadTo(urlOf(s1), ok) { done, total ->
            lastProgress = done
            lastTotal = total
        }
        s1.close()
        assertEquals(payload.size.toLong(), bytes)
        assertEquals(payload.size.toLong(), ok.length())
        assertEquals(payload.size.toLong(), lastProgress)
        assertEquals(payload.size.toLong(), lastTotal)

        // 服务器声明长度却提前断开：必须报错，不能留下半截包
        val short = File(dir, "short.apk")
        val s2 = oneShotServer(payload.copyOf(payload.size / 2), declaredLength = payload.size)
        var shortFailed = false
        try {
            Downloader.downloadTo(urlOf(s2), short)
        } catch (e: Exception) {
            shortFailed = true
        }
        s2.close()
        assertTrue("截断的下载应当抛异常", shortFailed)

        // 错误页不是 ZIP，isZip 应识别出来
        val html = File(dir, "html.bin")
        val s3 = oneShotServer("<html>error</html>".toByteArray())
        Downloader.downloadTo(urlOf(s3), html)
        s3.close()
        assertTrue(!Downloader.isZip(html))
    }
}
