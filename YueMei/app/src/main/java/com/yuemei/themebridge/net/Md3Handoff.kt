package com.yuemei.themebridge.net

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import com.yuemei.themebridge.format.AssetSource
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.model.UnifiedTheme

/**
 * 和 MD3（开源阅读 MD3 版）打交道的便捷入口。
 *
 * MD3 能接收的「链接导入」只有 `legado://import/{path}?src={url}` 这一套（OnLineImportActivity）：
 * - `/readConfig`：把字节交给 ReadStyleGateway.importOrReplaceStyle，支持 readConfig.json + 背景图（+字体）的 zip，
 *   导入后直接出现在阅读页的主题列表里 —— 这条是真正可用的，本工具用它「一键导入阅读样式」。
 * - `/theme`：导入的是 ARC 遗留的 ThemeConfigStore.Config 配色列表（MD3 里没有界面入口），
 *   导入后看不到也改不了当前主题，属于「假导入」，所以本工具不再提供这个入口。
 * - 完整主题包（manifest.json + 背景图 + 毛玻璃 + 封面 + 底栏图标）只能走 MD3「主题管理 → 导入主题」选文件，
 *   MD3 没有对应的链接入口；本工具的做法是把 zip 存到手机（结果卡片的「保存」），再给出导入步骤。
 *
 * MD3 只能从 URL 拉取，所以用 127.0.0.1 的临时本地服务（[LocalShareServer]）提供文件。
 */
object Md3Handoff {

    sealed class Result {
        data object Ok : Result()
        data class Failed(val message: String) : Result()
    }

    /** MD3 的包名（HapeLee/legado-with-MD3，applicationId = io.legato.kazusa）。 */
    private val MD3_PACKAGES = listOf("io.legato.kazusa", "io.legato.kazusa.debug", "io.legado.app")

    /** 一键导入「阅读样式」到 MD3（readConfig.json + 背景图 + 字体 zip）。 */
    fun importReadStyle(context: Context, theme: UnifiedTheme, assets: AssetSource): Result {
        val zip = ThemeEncoder.md3ReadStyleZip(theme, assets)
            ?: return Result.Failed("这个主题没有阅读样式")
        return importReadStyleZip(context, zip)
    }

    /** 用已经生成好的 readConfig zip 一键导入（主题详情走 Orange 引擎时直接传引擎产物）。 */
    fun importReadStyleZip(context: Context, zip: ByteArray): Result {
        val session = LocalShareServer.serve(
            listOf(LocalShareServer.Entry("readstyle.zip", zip, "application/zip"))
        )
        return launch(context, "legado://import/readConfig?src=${session.baseUrl}/readstyle.zip", "阅读样式")
    }

    /**
     * 把 MD3 应用主题包保存到「下载/阅美」，方便在 MD3 的主题管理里用文件选择器导入
     * （MD3 没有导入主题包的链接协议，只能选文件）。返回保存位置描述，失败返回 null。
     */
    fun saveToDownloads(context: Context, fileName: String, bytes: ByteArray): String? = runCatching {
        val safe = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safe)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/阅美")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法写入下载目录")
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("无法写入下载目录")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            "下载/阅美/$safe"
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "阅美")
            dir.mkdirs()
            val f = File(dir, safe)
            f.writeBytes(bytes)
            f.absolutePath
        }
    }.getOrNull()

    /** 尝试打开 MD3（没装则返回 false）。 */
    fun openMd3(context: Context): Boolean {
        val pm = context.packageManager
        for (pkg in MD3_PACKAGES) {
            val intent = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        // 包名对不上时（不同构建/渠道），用 legado:// 协议反查能接收导入的 App 再打开它
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("legado://import/readConfig")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved = runCatching {
            pm.queryIntentActivities(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull().orEmpty()
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            val launch = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (runCatching { context.startActivity(launch) }.isSuccess) return true
            }
            val direct = Intent().setClassName(pkg, info.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(direct) }.isSuccess) return true
        }
        return false
    }

    private fun launch(context: Context, link: String, what: String): Result = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Result.Ok
    } catch (_: Exception) {
        Result.Failed("没有找到能接收「$what」的 MD3 阅读，请确认已安装 MD3 版")
    }
}
