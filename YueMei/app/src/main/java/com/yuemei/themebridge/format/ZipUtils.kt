package com.yuemei.themebridge.format

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object ZipUtils {

    private const val MAX_ENTRIES = 4096
    private const val MAX_ENTRY_BYTES = 64 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 256 * 1024 * 1024

    fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            (bytes[2] == 3.toByte() || bytes[2] == 5.toByte() || bytes[2] == 7.toByte())

    fun isGzip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()

    fun gunzip(bytes: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }

    /** 解压 zip；跳过目录与 __MACOSX 垃圾条目，返回 条目名 -> 字节。 */
    fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            var count = 0
            while (entry != null) {
                count++
                if (count > MAX_ENTRIES) throw IllegalArgumentException("压缩包条目过多")
                val name = entry.name.replace('\\', '/').removePrefix("./")
                if (!entry.isDirectory && !name.startsWith("__MACOSX/") && !name.substringAfterLast('/').startsWith("._")) {
                    val data = readLimited(zip, MAX_ENTRY_BYTES)
                    total += data.size
                    if (total > MAX_TOTAL_BYTES) throw IllegalArgumentException("压缩包解压后体积过大")
                    out[name] = data
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return out
    }

    private fun readLimited(input: ZipInputStream, max: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var n: Int
        while (true) {
            n = input.read(buf)
            if (n < 0) break
            bos.write(buf, 0, n)
            if (bos.size() > max) throw IllegalArgumentException("压缩包内单个文件过大")
        }
        return bos.toByteArray()
    }

    fun zip(entries: Map<String, ByteArray>, storeNames: Set<String> = emptySet()): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            for ((name, data) in entries) {
                val entry = ZipEntry(name)
                if (name in storeNames) {
                    // Reeden 的封面图集使用未压缩（STORE）条目并期望 CRC 预填
                    entry.method = ZipEntry.STORED
                    entry.size = data.size.toLong()
                    entry.compressedSize = data.size.toLong()
                    val crc = java.util.zip.CRC32()
                    crc.update(data)
                    entry.crc = crc.value
                }
                zip.putNextEntry(entry)
                zip.write(data)
                zip.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    /** 按文件头猜测图片扩展名。 */
    fun imageExt(bytes: ByteArray, fallback: String = ".img"): String = when {
        bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> ".png"
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> ".jpg"
        bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[8] == 'W'.code.toByte() -> ".webp"
        bytes.size >= 4 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() -> ".gif"
        bytes.size >= 2 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte() -> ".bmp"
        else -> fallback
    }

    fun isImage(bytes: ByteArray): Boolean = imageExt(bytes) != ".img"

    /** 是否是 SVG 矢量图（部分 MD3 / ARC 主题的底栏图标是 SVG）。 */
    fun isSvg(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val head = String(bytes, 0, minOf(256, bytes.size), Charsets.UTF_8).trimStart()
        return head.startsWith("<svg", true) || (head.startsWith("<?xml", true) && String(bytes, 0, minOf(1024, bytes.size), Charsets.UTF_8).contains("<svg", true))
    }

    fun imageExtOrSvg(bytes: ByteArray): String = if (isSvg(bytes)) ".svg" else imageExt(bytes)

    fun looksLikeFont(bytes: ByteArray, name: String): Boolean {
        val lower = name.lowercase()
        if (lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc")) return true
        if (bytes.size < 4) return false
        val tag = String(bytes, 0, 4, Charsets.ISO_8859_1)
        return tag == "OTTO" || tag == "ttcf" || bytes[0] == 0x00.toByte() && bytes[1] == 0x01.toByte() && bytes[2] == 0x00.toByte()
    }
}

/** 解析阶段把主题里的图片/字体写入主题资源目录，返回保存后的文件名。 */
fun interface AssetSink {
    fun save(key: String, bytes: ByteArray, extHint: String?): String
}

/** 导出阶段按资源文件名读取字节。 */
fun interface AssetSource {
    fun load(name: String): ByteArray?
}
