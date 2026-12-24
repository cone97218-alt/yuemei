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
 * 高精度引擎：在无头 WebView 中运行内置的 theme-converter.js（Orange 同源）。
 * 负责：跨格式转换、输入检查、高亮规则解析/导出。
 */
object JsThemeEngine {

    private const val HOST_URL = "https://appassets.androidplatform.net/assets/converter/host.html"
    private const val DEFAULT_TIMEOUT_MS = 180_000L

    private val globalMutex = Mutex()
    private val activeInputs = ConcurrentHashMap<String, List<ByteArray>>()

    data class Options(
        val layoutMode: String = "config", // config 普通排版 / template Archive 阅读模板
        val templateScheme: String = "auto",
        val nativeSpacing: Boolean = true,
        val includeHighlights: Boolean = true,
        val exportFonts: Boolean = false,
        val password: String = "",
        val redKey: String = "",
        val privateMapping: Map<String, Any?>? = null,
        val progressUrl: String = "",
        val progressSvg: String = "",
        val progressName: String = "",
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
            o.put("progressName", progressName)
            return o.toString()
        }
    }

    data class HighlightFile(val name: String, val bytes: ByteArray)

    fun sourceCode(kind: AppKind): String? = when (kind) {
        AppKind.REEDEN -> "RED"
        AppKind.READINGO -> "RG"
        AppKind.ARC -> "ARC"
        AppKind.MD3 -> "MD3"
        AppKind.UNKNOWN -> null
    }

    /** 跨格式转换（12 个方向）。 */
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
                val (parts, warnings) = runFileJob(context.applicationContext, jobId, inputs, options, outCache, timeoutMs) { urls ->
                    "window.runConvert(${JSONObject.quote(jobId)}, ${JSONObject.quote(source)}, ${JSONObject.quote(target)}, $urls, ${options.toJson()})"
                }
                val finalDir = File(outDir, "${ThemeEncoder.safeName(sourceKind.short)}2${targetKind.short}_${System.currentTimeMillis()}")
                finalDir.mkdirs()
                val files = ArrayList<GeneratedFile>()
                for (part in parts) {
                    val dest = uniqueFile(finalDir, safeNameKeepExt(part.first))
                    part.second.copyTo(dest, overwrite = true)
                    files.add(GeneratedFile(dest.name, dest.absolutePath, mimeOf(dest.name), labelOf(dest.name)))
                }
                ConversionOutcome(files, warnings)
            } finally {
                activeInputs.remove(jobId)
                runCatching { outCache.deleteRecursively() }
            }
        }
    }

    /** 转换前检查输入：返回 JSON 摘要（格式、名称、配色、预览图等）。 */
    suspend fun inspect(
        context: Context,
        sourceKind: AppKind,
        inputs: List<ByteArray>,
        options: Options = Options(),
        timeoutMs: Long = 60_000L,
    ): String {
        val source = sourceCode(sourceKind) ?: throw IllegalArgumentException("不支持检查该格式")
        require(inputs.isNotEmpty()) { "缺少输入文件" }
        return globalMutex.withLock {
            val jobId = UUID.randomUUID().toString().replace("-", "")
            activeInputs[jobId] = inputs
            try {
                runJsonJob(context.applicationContext, jobId, inputs, timeoutMs) { urls ->
                    "window.runInspect(${JSONObject.quote(jobId)}, ${JSONObject.quote(source)}, $urls, ${options.toJson()})"
                }
            } finally {
                activeInputs.remove(jobId)
            }
        }
    }

    /** 解析 Reeden 高亮规则文件（可同时传 MD3 排版包作为基础排版）。返回 JSON 摘要。 */
    suspend fun inspectHighlights(
        context: Context,
        ruleFiles: List<HighlightFile>,
        layout: HighlightFile? = null,
        timeoutMs: Long = 90_000L,
    ): String {
        require(ruleFiles.isNotEmpty()) { "请先选择规则文件" }
        return globalMutex.withLock {
            val jobId = UUID.randomUUID().toString().replace("-", "")
            val inputs = ruleFiles.map { it.bytes } + listOfNotNull(layout?.bytes)
            activeInputs[jobId] = inputs
            try {
                runJsonJob(context.applicationContext, jobId, inputs, timeoutMs) { urls ->
                    val rules = JSONArray()
                    for (i in ruleFiles.indices) {
                        rules.put(JSONObject().put("name", ruleFiles[i].name).put("url", urls.optString(i)))
                    }
                    val layoutInfo = if (layout != null) {
                        JSONObject().put("name", layout.name).put("url", urls.optString(ruleFiles.size))
                    } else null
                    "window.runInspectHighlights(${JSONObject.quote(jobId)}, $rules, ${layoutInfo ?: "null"})"
                }
            } finally {
                activeInputs.remove(jobId)
            }
        }
    }

    /**
     * 导出高亮规则。
     * @param exportMode "json" MD3 规则组 JSON / "txt" 文本 / "zip" MD3 含排版包 / "archive" Archive 高亮 zip
     */
    suspend fun exportHighlights(
        context: Context,
        ruleFiles: List<HighlightFile>,
        layout: HighlightFile?,
        exportMode: String,
        selectedKeys: List<String>,
        groupName: String,
        options: JSONObject = JSONObject(),
        outDir: File,
        timeoutMs: Long = 90_000L,
    ): ConversionOutcome {
        require(ruleFiles.isNotEmpty()) { "请先选择规则文件" }
        require(selectedKeys.isNotEmpty()) { "请至少选择一条规则" }
        require(groupName.isNotBlank()) { "请填写组名" }
        return globalMutex.withLock {
            val jobId = UUID.randomUUID().toString().replace("-", "")
            val inspectJobId = "inspect_$jobId"
            val inputs = ruleFiles.map { it.bytes } + listOfNotNull(layout?.bytes)
            activeInputs[jobId] = inputs
            val outCache = File(context.cacheDir, "js-highlight/$jobId")
            outCache.mkdirs()
            try {
                val (parts, warnings) = runFileJob(
                    context.applicationContext, jobId, inputs, Options(), outCache, timeoutMs,
                    extraFailJobIds = setOf(inspectJobId),
                ) { urls ->
                    val rules = JSONArray()
                    for (i in ruleFiles.indices) {
                        rules.put(JSONObject().put("name", ruleFiles[i].name).put("url", urls.optString(i)))
                    }
                    val layoutInfo = if (layout != null) {
                        JSONObject().put("name", layout.name).put("url", urls.optString(ruleFiles.size))
                    } else null
                    val keys = JSONArray()
                    selectedKeys.forEach { keys.put(it) }
                    val opts = JSONObject()
                    options.keys().forEach { k -> opts.put(k, options.get(k)) }
                    opts.put("groupName", groupName)
                    "(async function(){ await window.runInspectHighlights(${JSONObject.quote(inspectJobId)}, $rules, ${layoutInfo ?: "null"}); " +
                        "await window.runExportHighlights(${JSONObject.quote(jobId)}, ${JSONObject.quote(exportMode)}, $keys, $opts); })()"
                }
                val finalDir = File(outDir, "highlight_${System.currentTimeMillis()}")
                finalDir.mkdirs()
                val files = ArrayList<GeneratedFile>()
                for (part in parts) {
                    val dest = uniqueFile(finalDir, safeNameKeepExt(part.first))
                    part.second.copyTo(dest, overwrite = true)
                    files.add(GeneratedFile(dest.name, dest.absolutePath, mimeOf(dest.name), labelOf(dest.name)))
                }
                ConversionOutcome(files, warnings)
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
        "json" -> "application/json"
        "txt" -> "text/plain"
        "red", "rgshare", "rgshare2" -> "application/octet-stream"
        else -> "application/octet-stream"
    }

    private fun labelOf(name: String): String {
        val lower = name.lowercase()
        return when {
            "阅读模板" in name -> "Archive 阅读模板包"
            "应用主题" in name && "md3" in lower -> "MD3 应用主题包"
            "应用主题" in name && "archive" in lower -> "Archive 应用主题包"
            "排版" in name && "md3" in lower -> "MD3 阅读排版包"
            "排版" in name && "archive" in lower -> "Archive 阅读排版包"
            "高亮" in name || "highlight" in lower -> "高亮规则"
            lower.endsWith(".red") -> "Reeden 主题包"
            lower.endsWith(".rgshare") || lower.endsWith(".rgshare2") -> "Readingo 主题包"
            lower.endsWith(".json") || lower.endsWith(".txt") -> "规则 / 配置"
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
        private val sink: JobSink?,
        private val fileDeferred: CompletableDeferred<Pair<List<Pair<String, File>>, List<String>>>?,
        private val jsonDeferred: CompletableDeferred<String>?,
        private val extraFailJobIds: Set<String>,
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
            if (job == jobId) runCatching { sink?.begin(index, name) }
        }

        @JavascriptInterface
        fun chunk(job: String, index: Int, b64: String) {
            if (job == jobId) runCatching { sink?.chunk(index, b64) }
        }

        @JavascriptInterface
        fun done(job: String, summaryJson: String) {
            if (job != jobId) return
            val closed: List<Pair<String, File>> = runCatching { sink?.closeAll() }.getOrNull().orEmpty()
            val parsed = runCatching { JSONObject(summaryJson) }.getOrNull()
            val warnings = ArrayList<String>()
            parsed?.optJSONArray("warnings")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { warnings.add(it) }
            }
            if (fileDeferred == null) return
            if (closed.isEmpty()) {
                fileDeferred.completeExceptionally(IllegalStateException("未生成任何文件" + (if (warnings.isNotEmpty()) "：${warnings.joinToString("；")}" else "")))
            } else {
                fileDeferred.complete(closed to warnings)
            }
        }

        @JavascriptInterface
        fun fail(job: String, message: String) {
            if (job != jobId && job !in extraFailJobIds) return
            runCatching { sink?.closeAll() }
            val err = IllegalStateException(message.ifBlank { "处理失败" })
            if (fileDeferred != null && !fileDeferred.isCompleted) fileDeferred.completeExceptionally(err)
            else if (jsonDeferred != null && !jsonDeferred.isCompleted) jsonDeferred.completeExceptionally(err)
        }

        @JavascriptInterface
        fun jsonDone(job: String, json: String) {
            if (job != jobId || jsonDeferred == null) return
            runCatching { sink?.closeAll() }
            jsonDeferred.complete(json)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun createHostWebView(
        context: Context,
        jobId: String,
        sink: JobSink?,
        fileDeferred: CompletableDeferred<Pair<List<Pair<String, File>>, List<String>>>?,
        jsonDeferred: CompletableDeferred<String>?,
        extraFailJobIds: Set<String>,
        scriptFor: (JSONArray) -> String,
    ): Pair<WebView, Handler> {
        val handler = Handler(Looper.getMainLooper())
        val wv = WebView(context)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = false
            displayZoomControls = false
        }
        wv.addJavascriptInterface(Bridge(jobId, context, sink, fileDeferred, jsonDeferred, extraFailJobIds), "ConvertNative")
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
                    val count = activeInputs[jobId]?.size ?: 0
                    for (i in 0 until count) urls.put("https://appassets.androidplatform.net/convert-in/$jobId/$i")
                    view?.evaluateJavascript(scriptFor(urls), null)
                }
            }
        }
        wv.loadUrl(HOST_URL)
        return wv to handler
    }

    private fun destroyWebView(handler: Handler, wv: WebView?) {
        if (wv == null) return
        handler.post {
            runCatching {
                wv.stopLoading()
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            }
        }
    }

    private suspend fun runFileJob(
        context: Context,
        jobId: String,
        inputs: List<ByteArray>,
        options: Options,
        outDir: File,
        timeoutMs: Long,
        extraFailJobIds: Set<String> = emptySet(),
        scriptFor: (JSONArray) -> String,
    ): Pair<List<Pair<String, File>>, List<String>> {
        val deferred = CompletableDeferred<Pair<List<Pair<String, File>>, List<String>>>()
        val sink = JobSink(outDir)
        var webView: WebView? = null
        var handler: Handler? = null
        val result = withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main.immediate) {
                val (wv, h) = createHostWebView(context, jobId, sink, deferred, null, extraFailJobIds, scriptFor)
                webView = wv
                handler = h
            }
            deferred.await()
        }
        handler?.let { destroyWebView(it, webView) }
        if (result == null) {
            runCatching { sink.closeAll() }
            throw IllegalStateException("处理超时（${timeoutMs / 1000} 秒）")
        }
        return result
    }

    private suspend fun runJsonJob(
        context: Context,
        jobId: String,
        inputs: List<ByteArray>,
        timeoutMs: Long,
        scriptFor: (JSONArray) -> String,
    ): String {
        val deferred = CompletableDeferred<String>()
        var webView: WebView? = null
        var handler: Handler? = null
        val result = withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main.immediate) {
                val (wv, h) = createHostWebView(context, jobId, null, null, deferred, emptySet(), scriptFor)
                webView = wv
                handler = h
            }
            deferred.await()
        }
        handler?.let { destroyWebView(it, webView) }
        if (result == null) throw IllegalStateException("处理超时（${timeoutMs / 1000} 秒）")
        return result
    }

    private fun notFound() = WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}
