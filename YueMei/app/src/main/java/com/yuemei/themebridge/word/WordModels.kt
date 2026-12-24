package com.yuemei.themebridge.word

import com.yuemei.themebridge.model.InboxLink
import com.yuemei.themebridge.model.LinkKind

/** Shizuku 当前可用状态（用于界面引导）。 */
enum class ShizukuStatus(val label: String) {
    UNKNOWN("检测中"),
    NOT_INSTALLED("未安装 Shizuku"),
    NOT_RUNNING("Shizuku 未运行"),
    NOT_GRANTED("未授权"),
    GRANTED("已授权"),
}

/** 从 Word 文档里提取出来的一条网盘分享链接。 */
data class WordLink(
    val url: String,
    val password: String?,
    val kind: LinkKind,
    val title: String,
    val hint: String,
    /** 来源 Word 文档名。 */
    val docName: String,
    /** 原文片段，方便用户核对。 */
    val snippet: String,
    /** 链接是否只出现在隐藏文字里。 */
    val fromHidden: Boolean = false,
) {
    fun toInboxLink(): InboxLink = InboxLink(
        raw = url,
        url = url,
        kind = kind,
        title = title,
        hint = hint,
        password = password,
    )
}

/** 单个 Word 文档的解析结果（纯 Kotlin，可单测）。 */
data class WordExtractResult(
    val docName: String,
    /** docx / doc / text */
    val format: String,
    val links: List<WordLink>,
    val warnings: List<String> = emptyList(),
    val visibleChars: Int = 0,
    val hiddenChars: Int = 0,
)

/** 扫描结果里的一份文档。 */
data class WordDocResult(
    val docName: String,
    val path: String = "",
    val mtimeMs: Long = 0L,
    val size: Long = 0L,
    val links: List<WordLink> = emptyList(),
    val warning: String? = null,
    val error: String? = null,
)

/** 收件箱里「扫描 Word 找链接」页面的状态。 */
data class WordScanState(
    val open: Boolean = false,
    val status: ShizukuStatus = ShizukuStatus.UNKNOWN,
    val scanning: Boolean = false,
    val progress: String = "",
    val days: Int = 30,
    val results: List<WordDocResult> = emptyList(),
    val message: String? = null,
    val messageIsError: Boolean = false,
    val scannedAt: Long = 0L,
    /** 来源说明（例如来自分享打开 / 手动选择目录）。 */
    val sourceNote: String? = null,
)
