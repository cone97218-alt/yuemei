package com.yuemei.themebridge.net

import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * 临时本地 HTTP 服务：只监听 127.0.0.1 的随机端口，把内存里的文件提供给 MD3 的
 * `legado://import/...?src=http://127.0.0.1:port/xxx` 拉取。
 * 每次 [serve] 会替换上一次的内容，空闲 [idleMillis] 后自动关闭。
 */
object LocalShareServer {

    data class Entry(val path: String, val bytes: ByteArray, val contentType: String)
    data class Session(val baseUrl: String, val entries: List<Entry>)

    private val files = ConcurrentHashMap<String, Entry>()
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    @Volatile
    private var lastAccess = 0L

    @Synchronized
    fun serve(entries: List<Entry>, idleMillis: Long = 120_000L): Session {
        stopLocked()
        entries.forEach { files[it.path] = it }
        val ss = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        server = ss
        lastAccess = System.currentTimeMillis()
        thread(name = "yuemei-share-accept", isDaemon = true) {
            try {
                while (!ss.isClosed) {
                    val client = ss.accept()
                    pool.execute { handle(client) }
                }
            } catch (_: Exception) {
                // 服务关闭
            }
        }
        pool.execute {
            try {
                while (!ss.isClosed) {
                    Thread.sleep(5_000)
                    if (System.currentTimeMillis() - lastAccess > idleMillis) {
                        stopLocked()
                        break
                    }
                }
            } catch (_: Exception) {
            }
        }
        return Session("http://127.0.0.1:${ss.localPort}", entries)
    }

    @Synchronized
    private fun stopLocked() {
        runCatching { server?.close() }
        server = null
        files.clear()
    }

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 10_000
            lastAccess = System.currentTimeMillis()
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            val path = requestLine.split(" ").getOrNull(1)?.substringBefore('?')?.trimStart('/').orEmpty()
            val entry = files[path]
            val out = BufferedOutputStream(client.getOutputStream())
            if (entry == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            } else {
                val head = "HTTP/1.1 200 OK\r\nContent-Type: ${entry.contentType}\r\nContent-Length: ${entry.bytes.size}\r\n" +
                    "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
                out.write(head.toByteArray(Charsets.US_ASCII))
                out.write(entry.bytes)
            }
            out.flush()
        } catch (_: Exception) {
        } finally {
            runCatching { client.close() }
        }
    }
}
