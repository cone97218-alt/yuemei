package com.yuemei.themebridge.format

import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
import com.yuemei.themebridge.model.ReaderStyle

/** 用应用界面配色近似出一套阅读页样式（源软件没有单独提供阅读样式时使用）。 */
fun readerFromApp(
    light: ModeColors,
    dark: ModeColors,
    bgLight: String? = null,
    bgDark: String? = null,
    fontSize: Int? = null,
    lineSpacing: Int? = null,
    paragraphSpacing: Int? = null,
    bold: Boolean? = null,
): ReaderStyle {
    fun mode(c: ModeColors, bg: String?) = ReaderMode(
        bgColor = c.background,
        bgImage = bg,
        textColor = c.onBackground,
        accentColor = c.secondary ?: c.primary,
        bgAlpha = 100,
    )
    return ReaderStyle(
        light = mode(light, bgLight),
        dark = mode(dark, bgDark),
        fontSize = fontSize,
        lineSpacing = lineSpacing,
        paragraphSpacing = paragraphSpacing,
        bold = bold,
    )
}
