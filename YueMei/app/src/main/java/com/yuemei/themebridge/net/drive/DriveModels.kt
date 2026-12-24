package com.yuemei.themebridge.net.drive

import android.content.Context
import com.yuemei.themebridge.model.InboxLink
import java.io.File

data class DriveNode(
    val id: String,
    val name: String,
    val size: Long,
    val isDir: Boolean,
    /** 用于子目录浏览或下载定位的参数（path / fidToken / s3KeyFlag / etag / parentId 等）。 */
    val extra: Map<String, String> = emptyMap(),
)

class ShareContext(
    val link: InboxLink,
    val cookies: CookieStore,
    var password: String = "",
    val ctx: MutableMap<String, String> = LinkedHashMap(),
)

class PasswordRequiredException(message: String) : IllegalStateException(message)

class LoginRequiredException(val webUrl: String, message: String) : IllegalStateException(message)

/** 触发风控/安全验证或需要内置网页点击下载时抛出，UI 捕获后弹出内置 WebView 接管。 */
class WebViewTakeoverException(val webUrl: String, message: String, val autoClick: Boolean = false) : IllegalStateException(message)

interface DriveClient {
    suspend fun list(session: ShareContext, parentKey: String?): List<DriveNode>
    suspend fun download(context: Context, session: ShareContext, node: DriveNode, destDir: File, onProgress: (Long, Long) -> Unit): File
}
