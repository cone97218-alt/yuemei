package com.yuemei.themebridge.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.yuemei.themebridge.format.ThemeEncoder
import com.yuemei.themebridge.format.str
import com.yuemei.themebridge.model.AppKind
import com.yuemei.themebridge.model.ConversionOutcome
import com.yuemei.themebridge.model.GeneratedFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 高精度主题转换引擎：在无界面 WebView 中运行打包的 Orange 同源转换脚本
 * （theme-converter.js + host.js + jszip.js + progress-svg.js）。
 *
 * 原理（与 Orange Android 实现一致）：
 * - WebView 通过 https://appassets.androidplatform.net/assets/converter/host.html 加载，
 *   用 WebViewClient.shouldInterceptRequest 提供 assets 脚本和 `/convert-in/` 下的输入包字节，
 *   同源 https 环境保证 `crypto.subtle`（AES-GCM 解密 .rgshare2 / redKey RED10）可用。
 * - 原生侧以 `@JavascriptInterface` 暴露名为 `ConvertNative` 的桥：
 *   `lineHeightRatio()` / `titleBoundsRatio()` / `readerInsets()` 提供真机字体行高与状态栏 inset（保证行距换算精确）；
 *   `begin / chunk / done / fail` 以 3 的倍数分块 Base64 流式落盘，避免大文件一次性 Base64 字符串截断或 OOM。
 */
object JsThemeEngine {

    private const val HOST_URL = "https://appassets.androidplatform.net/assets/converter/host.html"
    private const val DEFAULT_TIMEOUT_MS = 180_000L

    private val globalMutex = Mutex()
    private val activeInputs = ConcurrentHashMap<String, List<ByteArray>>()

    data class Options(
        val layoutMode: String = "config", // "config" 普通排版包 / "template" Archive 阅读模板包
        val templateScheme: String = "auto",
        val nativeSpacing: Boolean = true,
        val includeHighlights: Boolean = true,
        val exportFonts: Boolean = false,
        val password: String = "",
        val redKey: String = "",
        val privateMapping: Map<String, Any?>? = null,
        val progressUrl: String = "",
        val progressSvg: String = "",
    ) {
        fun toJson(): String {
            val o = JSONObject()
            o.put("layoutMode", layoutMode)
            o.put("templateScheme", templateScheme)
            o.put("nativeSpacing", nativeSpacing)
            o.put("includeHighlights", includeHighlights)
            o.put("exportFonts", exportFonts)
            o.put("password", password)
            o.put("redKey", redKey)
            if (privateMapping != null) o.put("privateMapping", JSONObject(privateMapping as Map<*, *>))
            o.put("progressUrl", progressUrl)
            o.put("progressSvg", progressSvg)
            o.put("progressName", "")
            return o.toString()
        }
    }

    fun sourceCode(kind: AppKind): String? = when (kind) {
        AppKind.REEDEN -> "RED"
        AppKind.READINGO -> "RG"
        AppKind.ARC -> "ARC"
        AppKind.MD3 -> "MD3"
        AppKind.UNKNOWN -> null
    }

    /**
     * 执行 source → target 转换（支持 source/target ∈ RED / RG / ARC / MD3，包含全部 12 个跨格式方向）。
     * @param inputs 输入文件字节列表。单文件直接传 1 个；ARC / MD3 若要同时带「应用主题包 + 阅读排版包」可传 2 个（顺序 theme 在前或 layout 在前均可，JS 侧按内容自动识别单文件场景）。
     */
    suspend fun convert(
        context: Context,
        sourceKind: AppKind,
        targetKind: AppKind,
        inputs: List<ByteArray>,
        options: Options = Options(),
        outDir: File,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): ConversionOutcome {
        val source = sourceCode(sourceKind) ?: throw IllegalArgumentException("不支持源格式 ${sourceKind.label}")
        val target = sourceCode(targetKind) ?: throw IllegalArgumentException("不支持目标格式 ${targetKind.label}")
        require(inputs.isNotEmpty()) { "缺少输入文件" }

        return globalMutex.withLock {
            val jobId = UUID.randomUUID().toString().replace("-", "")
            activeInputs[jobId] = inputs
            val outCache = File(context.cacheDir, "js-convert/$jobId")
            outCache.mkdirs()
            try {
                val outcome = withContext(Dispatchers.Main.immediate) {
                    runWebViewJob(context.applicationContext, jobId, source, target, options, outCache, timeoutMs)
                }
                // 把流式写好的 part 文件复制/重命名为正式导出文件
                val finalDir = File(outDir, "${ThemeEncoder.safeName(sourceKind.short)}2${targetKind.short}_${System.currentTimeMillis()}")
                finalDir.mkdirs()
                val files = ArrayList<GeneratedFile>()
                for (part in outcome.first) {
                    val dest = uniqueFile(finalDir, safeNameKeepExt(part.first))
                    part.second.copyTo(dest, overwrite = true)
                    files.add(GeneratedFile(dest.name, dest.absolutePath, mimeOf(dest.name), labelOf(dest.name)))
                }
                ConversionOutcome(files, outcome.second)
            } finally {
                activeInputs.remove(jobId)
                runCatching { outCache.deleteRecursively() }
            }
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        val f = File(dir, name)
        if (!f.exists()) return f
        val stem = name.substringBeforeLast('.')
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var i = 2
        while (File(dir, "${stem}_$i$ext").exists()) i++
        return File(dir, "${stem}_$i$ext")
    }

    private fun safeNameKeepExt(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot in 1 until name.length - 1) {
            val stem = ThemeEncoder.safeName(name.substring(0, dot))
            val ext = name.substring(dot + 1).replace(Regex("[^A-Za-z0-9]"), "").take(8).ifBlank { "bin" }
            "$stem.$ext"
        } else ThemeEncoder.safeName(name)
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "zip" -> "application/zip"
        "json", "txt" -> "application/json"
        "red", "rgshare", "rgshare2" -> "application/octet-stream"
        else -> "application/octet-stream"
    }

    private fun labelOf(name: String): String {
        val lower = name.lowercase()
        return when {
            "阅读模板" in name -> "Archive 阅读模板包（保留高亮/装饰框）"
            "应用主题" in name && "md3" in lower -> "MD3 应用主题包"
            "应用主题" in name && "archive" in lower -> "Archive 应用主题包（appearance_kit）"
            "排版" in name && "md3" in lower -> "MD3 阅读排版包"
            "排版" in name && "archive" in lower -> "Archive 阅读排版包"
            lower.endsWith(".red") -> "Reeden 主题包 (.red)"
            lower.endsWith(".rgshare") || lower.endsWith(".rgshare2") -> "Readingo 主题包"
            lower.endsWith(".json") || lower.endsWith(".txt") -> "高亮规则 / 配置文件"
            lower.endsWith(".zip") -> "主题 / 排版压缩包"
            else -> "转换产物"
        }
    }

    private class JobSink(private val dir: File) {
        private val streams = HashMap<Int, FileOutputStream>()
        val files = LinkedHashMap<Int, Pair<String, File>>()
        val lock = Any()

        fun begin(index: Int, name: String) = synchronized(lock) {
            closeQuietly(streams.remove(index))
            val f = File(dir, "part_$index.bin")
            f.parentFile?.mkdirs()
            streams[index] = FileOutputStream(f)
            files[index] = name to f
        }

        fun chunk(index: Int, b64: String) = synchronized(lock) {
            val s = streams[index] ?: return@synchronized
            val bytes = Base64.getDecoder().decode(b64)
            s.write(bytes)
        }

        fun closeAll(): List<Pair<String, File>> = synchronized(lock) {
            for ((_, s) in streams) closeQuietly(s)
            streams.clear()
            files.entries.sortedBy { it.key }.map { it.value }
        }

        private fun closeQuietly(s: FileOutputStream?) = runCatching { s?.close() }
    }

    private class Bridge(
        private val jobId: String,
        private val context: Context,
        private val sink: JobSink,
        private val deferred: CompletableDeferred<Pair<List<Pair<String, File>>, List<String>>>,
    ) {
        private val lineRatio: String by lazy {
            runCatching {
                val p = Paint()
                p.textSize = 100f
                val fm = p.fontMetrics
                String.format(Locale.US, "%.6f", (fm.descent - fm.ascent + fm.leading) / 100.0)
            }.getOrDefault(String.format(Locale.US, "%.6f", 2400.0 / 2048.0))
        }

        @JavascriptInterface
        fun lineHeightRatio(): String = lineRatio

        @JavascriptInterface
        fun titleBoundsRatio(): String {
            return runCatching {
                val p = Paint()
                p.textSize = 100f
                val fmi = p.fontMetricsInt
                val ratio = (fmi.bottom - fmi.top) / 100.0
                String.format(Locale.US, "%.6f", ratio)
            }.getOrDefault("1.326")
        }

        @JavascriptInterface
        fun readerInsets(): String {
            val topDp = runCatching {
                val res = context.resources
                val id = res.getIdentifier("status_bar_height", "dimen", "android")
                if (id > 0) Math.round(res.getDimensionPixelSize(id) / res.displayMetrics.density).toInt() else 24
            }.getOrDefault(24)
            return JSONObject().put("top", topDp).put("bottom", 0).toString()
        }

        @JavascriptInterface
        fun begin(job: String, index: Int, name: String) {
            if (job == jobId) runCatching { sink.begin(index, name) }
        }

        @JavascriptInterface
        fun chunk(job: String, index: Int, b64: String) {
            if (job == jobId) runCatching { sink.chunk(index, b64) }
        }

        @JavascriptInterface
        fun done(job: String, summaryJson: String) {
            if (job != jobId) return
            val closed = runCatching { sink.closeAll() }.getOrDefault(emptyList())
            val parsed = runCatching { JSONObject(summaryJson) }.getOrNull()
            val warnings = ArrayList<String>()
            parsed?.optJSONArray("warnings")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { warnings.add(it) }
            }
            if (closed.isEmpty()) {
                deferred.completeExceptionally(IllegalStateException("转换器未生成任何文件" + (if (warnings.isNotEmpty()) "：${warnings.joinToString("；")}" else "")))
            } else {
                deferred.complete(closed to warnings)
            }
        }

        @JavascriptInterface
        fun fail(job: String, message: String) {
            if (job != jobId) return
            runCatching { sink.closeAll() }
            deferred.completeExceptionally(IllegalStateException(message.ifBlank { "转换失败" }))
        }

        @JavascriptInterface
        fun jsonDone(job: String, json: String) {
            if (job != jobId) return
            runCatching { sink.closeAll() }
            deferred.completeExceptionally(IllegalStateException("该操作不是文件导出模式（jsonDone）"))
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private suspend fun runWebViewJob(
        context: Context,
        jobId: String,
        source: String,
        target: String,
        options: Options,
        outDir: File,
        timeoutMs: Long,
    ): Pair<List<Pair<String, File>>, List<String>> {
        val deferred = CompletableDeferred<Pair<List<Pair<String, File>>, List<String>>>()
        val sink = JobSink(outDir)
        val handler = Handler(Looper.getMainLooper())
        var webView: WebView? = null

        fun destroyWebView() {
            val wv = webView ?: return
            webView = null
            handler.post {
                runCatching {
                    wv.stopLoading()
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
        }

        val result = withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main.immediate) {
                val wv = WebView(context)
                webView = wv
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    builtInZoomControls = false
                    displayZoomControls = false
                }
                wv.addJavascriptInterface(Bridge(jobId, context, sink, deferred), "ConvertNative")
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val uri = request.url
                        if (uri.host != "appassets.androidplatform.net") return null
                        val path = uri.path.orEmpty()
                        return when {
                            path.startsWith("/assets/converter/") -> {
                                val rel = path.removePrefix("/assets/converter/").substringBefore('?')
                                val fileName = rel.substringAfterLast('/')
                                if (fileName.isBlank() || fileName.contains("..")) return notFound()
                                runCatching {
                                    val mime = when (fileName.substringAfterLast('.', "").lowercase()) {
                                        "html" -> "text/html"
                                        "js" -> "application/javascript"
                                        else -> "application/octet-stream"
                                    }
                                    val stream = context.assets.open("converter/$fileName")
                                    WebResourceResponse(mime, "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"), stream)
                                }.getOrElse { notFound() }
                            }
                            path.startsWith("/convert-in/") -> {
                                val rest = path.removePrefix("/convert-in/")
                                val parts = rest.split('/')
                                val jid = parts.getOrNull(0).orEmpty()
                                val idx = parts.getOrNull(1)?.toIntOrNull() ?: -1
                                val bytes = activeInputs[jid]?.getOrNull(idx) ?: return notFound()
                                WebResourceResponse(
                                    "application/octet-stream", null, 200, "OK",
                                    mapOf("Content-Length" to bytes.size.toString(), "Cache-Control" to "no-store"),
                                    ByteArrayInputStream(bytes),
                                )
                            }
                            else -> notFound()
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (url != null && url.startsWith(HOST_URL)) {
                            val urls = JSONArray()
                            // 由 WebView 内存中的 inputs 数量生成
                            val count = activeInputs[jobId]?.size ?: 0
                            for (i in 0 until count) urls.put("https://appassets.androidplatform.net/convert-in/$jobId/$i")
                            val script = "window.runConvert(${JSONObject.quote(jobId)}, ${JSONObject.quote(source)}, ${JSONObject.quote(target)}, ${urls}, ${options.toJson()})"
                            view?.evaluateJavascript(script, null)
                        }
                    }
                }
                wv.loadUrl(HOST_URL)
            }
            deferred.await()
        }
        destroyWebView()
        if (result == null) {
            runCatching { sink.closeAll() }
            throw IllegalStateException("高精度转换超时（超过 ${timeoutMs / 1000} 秒），可在「高精度引擎」重试或改用普通转换")
        }
        return result
    }

    private fun notFound() = WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}
