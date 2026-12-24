package com.yuemei.themebridge.net

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.yuemei.themebridge.format.AssetSource
import com.yuemei.themebridge.format.ColorUtils
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.UnifiedTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * 通过 MD3 支持的导入链接，把主题直接送进 MD3（不用先存文件）：
 *
 * - `legado://import/theme?src=<url>`：导入「主题配色」。MD3 拉取 URL 后按 ARC 风格的
 *   `ThemeConfigStore.Config`（themeName / isNightTheme / primaryColor / accentColor /
 *   backgroundColor / bottomBackground / backgroundImgPath / backgroundImgBlur）解析，日/夜两套一起送去。
 * - `legado://import/readConfig?src=<url>`：导入「阅读样式」。MD3 拉取字节后交给
 *   ReadStyleGateway.importOrReplaceStyle，支持 readConfig.json + 背景图的 zip。
 *
 * MD3 只能从 URL 拉取，所以用 127.0.0.1 的临时本地服务（[LocalShareServer]）提供文件。
 * 完整主题包（背景图 / 毛玻璃 / 封面 / 底栏图标 / 阅读样式）不在 MD3 的链接导入范围内，
 * 仍需要「转 MD3」后在 MD3 的主题管理里选文件导入。
 */
object Md3Handoff {

    sealed class Result {
        data object Ok : Result()
        data class Failed(val message: String) : Result()
    }

    private fun hex(v: String?): String? = ColorUtils.parse(v)?.let { ColorUtils.hex(it) }

    /** 生成 MD3「主题配色」用的日/夜两套 Config JSON（与 ARC 主题配色 JSON 同构）。 */
    fun colorsJson(theme: UnifiedTheme): ByteArray {
        val arr = JSONArray()
        fun one(mode: ModeColors, night: Boolean) {
            val o = JSONObject()
            o.put("themeName", theme.name + if (night) " 夜间" else "")
            o.put("isNightTheme", night)
            o.put("primaryColor", hex(mode.primary) ?: "#FF6750A4")
            o.put("accentColor", hex(mode.secondary) ?: hex(mode.primary) ?: "#FF6750A4")
            o.put("backgroundColor", hex(mode.background) ?: "#FFFEF7FF")
            o.put("bottomBackground", hex(mode.bottomBar) ?: hex(mode.surface) ?: "#FFEEEBE3")
            o.put("backgroundImgPath", JSONObject.NULL)
            o.put("backgroundImgBlur", 0)
            arr.put(o)
        }
        one(theme.light, false)
        one(theme.dark, true)
        return arr.toString(2).toByteArray(Charsets.UTF_8)
    }

    /** 一键导入「主题配色」到 MD3。 */
    fun importColors(context: Context, theme: UnifiedTheme): Result {
        val session = LocalShareServer.serve(
            listOf(LocalShareServer.Entry("colors.json", colorsJson(theme), "application/json"))
        )
        return launch(context, "legado://import/theme?src=${session.baseUrl}/colors.json", "主题配色")
    }

    /** 一键导入「阅读样式」到 MD3（readConfig.json + 背景图 zip）。 */
    fun importReadStyle(context: Context, theme: UnifiedTheme, assets: AssetSource): Result {
        val zip = ThemeEncoder.md3ReadStyleZip(theme, assets)
            ?: return Result.Failed("这个主题没有阅读样式")
        val session = LocalShareServer.serve(
            listOf(LocalShareServer.Entry("readstyle.zip", zip, "application/zip"))
        )
        return launch(context, "legado://import/readConfig?src=${session.baseUrl}/readstyle.zip", "阅读样式")
    }

    private fun launch(context: Context, link: String, what: String): Result = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Result.Ok
    } catch (_: Exception) {
        Result.Failed("没有找到能接收「$what」的 MD3 阅读，请确认已安装 MD3 版")
    }
}
