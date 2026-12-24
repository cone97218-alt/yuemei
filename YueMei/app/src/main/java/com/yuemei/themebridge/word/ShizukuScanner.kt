package com.yuemei.themebridge.word

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.CancellationException
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class RemoteDoc(
    val path: String,
    val name: String,
    val mtimeSec: Long,
    val size: Long,
)

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
    val cancelled: Boolean = false,
)

/**
 * Shizuku（shell 身份）扫描小红书私有目录里的 Word 文档。
 * 普通 App 在 Android 11+ 无法读取其他 App 的 Android/data，Shizuku 的 shell 身份可以。
 */
object ShizukuScanner {
    const val XHS_PACKAGE = "com.xingin.xhs"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val XHS_BASE = "/sdcard/Android/data/com.xingin.xhs"
    const val MAX_DOCS = 200
    const val REQUEST_CODE = 4217
    const val MAX_FILE_BYTES = 30L * 1024 * 1024

    fun isShizukuInstalled(context: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun status(context: Context): ShizukuStatus {
        if (!isShizukuInstalled(context)) return ShizukuStatus.NOT_INSTALLED
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return ShizukuStatus.NOT_RUNNING
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
            .getOrDefault(false)
        return if (granted) ShizukuStatus.GRANTED else ShizukuStatus.NOT_GRANTED
    }

    /** 用单引号安全转义 shell 路径（路径里可能有空格、单引号、中文）。 */
    fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun probeCommand(base: String = XHS_BASE): String = "ls -d ${shellQuote(base)} 2>&1"

    fun listSubDirsCommand(base: String = XHS_BASE): String =
        "ls -1 ${shellQuote(base)} 2>/dev/null | head -n 12"

    /**
     * 查找最近 days 天内修改过的 .doc/.docx（排除 Word 临时锁文件 ~$*），
     * 用 stat 取修改时间与大小，按时间倒序取前 limit 个。
     */
    fun findDocsCommand(days: Int, base: String = XHS_BASE, limit: Int = MAX_DOCS): String {
        val d = days.coerceIn(1, 3650)
        return "find ${shellQuote(base)} -type f \\( -iname '*.docx' -o -iname '*.doc' \\) " +
            "! -name '~\$*' -mtime -$d 2>/dev/null " +
            "| head -n 600 " +
            "| while IFS= read -r f; do stat -c '%Y|%s|%n' \"\$f\" 2>/dev/null; done " +
            "| sort -t'|' -k1,1nr | head -n $limit"
    }

    fun base64Command(path: String): String = "base64 ${shellQuote(path)} 2>/dev/null"

    fun parseDocList(stdout: String): List<RemoteDoc> {
        val out = ArrayList<RemoteDoc>()
        for (line in stdout.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            val parts = t.split('|', limit = 3)
            if (parts.size < 3) continue
            val mtime = parts[0].toLongOrNull() ?: continue
            val size = parts[1].toLongOrNull() ?: 0L
            val path = parts[2].trim()
            if (path.isEmpty()) continue
            val name = path.substringAfterLast('/')
            if (name.startsWith("~$")) continue
            out.add(RemoteDoc(path, name, mtime, size))
        }
        return out
    }

    /**
     * 以 shell 身份执行一条命令：`Shizuku.newProcess(arrayOf("sh", "-c", cmd), null, null)`。
     * 支持超时与取消（每 50ms 检查一次，取消/超时会销毁进程）。
     */
    fun exec(
        cmd: String,
        timeoutMs: Long = 15000,
        shouldStop: () -> Boolean = { false },
    ): ShellResult {
        val process: Process = try {
            Shizuku.newProcess(arrayOf("sh", "-c", cmd), null, null)
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() && it != "null" }
            throw IllegalStateException("Shizuku 服务未运行或没有权限" + if (msg != null) "：$msg" else "")
        }
        val outBuf = ByteArrayOutputStream()
        val errBuf = ByteArrayOutputStream()
        val outThread = Thread {
            runCatching { process.inputStream.use { it.copyTo(outBuf) } }
        }.apply { isDaemon = true; name = "shizuku-stdout"; start() }
        val errThread = Thread {
            runCatching { process.errorStream.use { it.copyTo(errBuf) } }
        }.apply { isDaemon = true; name = "shizuku-stderr"; start() }

        var exit = -1
        var timedOut = false
        var cancelled = false
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (shouldStop()) {
                cancelled = true
                runCatching { process.destroy() }
                break
            }
            val exited = runCatching { process.waitFor(50, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            if (exited) {
                exit = runCatching { process.exitValue() }.getOrDefault(0)
                break
            }
            if (System.currentTimeMillis() > deadline) {
                timedOut = true
                runCatching { process.destroy() }
                break
            }
        }
        if (timedOut || cancelled) {
            runCatching { process.destroyForcibly() }
        }
        runCatching { outThread.join(900) }
        runCatching { errThread.join(900) }
        return ShellResult(
            exitCode = exit,
            stdout = outBuf.toString("UTF-8"),
            stderr = errBuf.toString("UTF-8"),
            timedOut = timedOut,
            cancelled = cancelled,
        )
    }

    /** 读取远程文件并 base64 解码回字节（通过 stdout 回传，不落临时文件）。 */
    fun readFile(path: String, timeoutMs: Long = 25000, shouldStop: () -> Boolean = { false }): ByteArray {
        val res = exec(base64Command(path), timeoutMs, shouldStop)
        if (res.cancelled) throw CancellationException("已取消扫描")
        if (res.timedOut) throw IllegalStateException("读取超时（文件可能过大）")
        val clean = res.stdout.filterNot { it.isWhitespace() }
        if (clean.isEmpty()) {
            val err = res.stderr.trim().lines().firstOrNull { it.isNotBlank() }
            throw IllegalStateException(
                when {
                    err != null -> "读取失败：${err.take(100)}"
                    res.exitCode != 0 -> "读取失败（退出码 ${res.exitCode}）"
                    else -> "文件为空或无法读取"
                }
            )
        }
        return try {
            Base64.decode(clean, Base64.DEFAULT)
        } catch (e: Exception) {
            throw IllegalStateException("文件内容解码失败")
        }
    }
}
