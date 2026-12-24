package com.yuemei.themebridge.ui.widget

import android.content.Context
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.webkit.WebView
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 登录网页视口（参考 Orange 的 DriveLoginViewport）：
 * 百度等桌面版登录页在手机上很小，这里把 WebView 按固定虚拟尺寸（375dp × 675dp）布局，
 * 支持双指缩放与拖动，并可一键「定位登录区域」（放大到登录框位置）或「查看完整网页」。
 */
class LoginViewportView(
    context: Context,
    val webView: WebView,
    private val onFullChanged: (Boolean) -> Unit = {},
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private var pageW = 375f * density
    private var pageH = 675f * density
    private var focusX = 187.5f * density
    private var focusY = 432f * density

    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var desktopMode = true
    private var full = true

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (!desktopMode) return false
            val newScale = (scale * detector.scaleFactor).coerceIn(minScale(), maxScale())
            scaleAround(newScale, detector.focusX, detector.focusY)
            return true
        }
    })

    init {
        clipChildren = true
        webView.pivotX = 0f
        webView.pivotY = 0f
        addView(webView, LayoutParams(pageW.toInt(), pageH.toInt()))
    }

    /** 切到桌面版登录页：WebView 按 375×675dp 虚拟尺寸布局并定位到登录框区域。 */
    fun useDesktopPage() {
        desktopMode = true
        webView.pivotX = 0f
        webView.pivotY = 0f
        val lp = webView.layoutParams ?: LayoutParams(0, 0)
        lp.width = pageW.toInt()
        lp.height = pageH.toInt()
        webView.layoutParams = lp
        if (width > 0 && height > 0) focusArea(false) else post { focusArea(false) }
    }

    /** 切到手机版页面（如短信登录页）：WebView 铺满并恢复默认缩放。 */
    fun useFullPage() {
        desktopMode = false
        scale = 1f
        tx = 0f
        ty = 0f
        webView.scaleX = 1f
        webView.scaleY = 1f
        webView.translationX = 0f
        webView.translationY = 0f
        val lp = webView.layoutParams ?: LayoutParams(0, 0)
        lp.width = LayoutParams.MATCH_PARENT
        lp.height = LayoutParams.MATCH_PARENT
        webView.layoutParams = lp
        setFull(true)
    }

    fun isFull(): Boolean = full

    fun toggleFocus() {
        if (desktopMode) focusArea(!full) else useFullPage()
    }

    /** full=true 显示完整网页；false 定位到登录框。 */
    fun focusArea(fullPage: Boolean) {
        if (width <= 0 || height <= 0) {
            post { focusArea(fullPage) }
            return
        }
        if (!desktopMode) {
            useFullPage()
            return
        }
        val fullScale = min(width / pageW, height / pageH)
        if (fullPage) {
            val s = fullScale
            val x = (width - pageW * s) / 2f
            val y = (height - pageH * s) / 2f
            applyTransform(s, x, y)
            setFull(true)
        } else {
            val s = max(width / pageW, fullScale * 1.3f).coerceIn(fullScale, maxOf(1.5f, fullScale))
            val x = clamp(width / 2f - focusX * s, width.toFloat(), pageW * s)
            val y = clamp(height / 2f - focusY * s, height.toFloat(), pageH * s)
            applyTransform(s, x, y)
            setFull(false)
        }
    }

    private fun minScale(): Float = if (width > 0 && height > 0) min(width / pageW, height / pageH) else 0.3f
    private fun maxScale(): Float = max(2.5f, minScale() * 4f)

    private fun scaleAround(newScale: Float, pivotViewX: Float, pivotViewY: Float) {
        // 以双指中心为锚点缩放
        val ratio = newScale / scale
        val contentX = (pivotViewX - tx) / scale
        val contentY = (pivotViewY - ty) / scale
        val nx = pivotViewX - contentX * newScale
        val ny = pivotViewY - contentY * newScale
        val cx = clamp(nx, width.toFloat(), pageW * newScale)
        val cy = clamp(ny, height.toFloat(), pageH * newScale)
        applyTransform(newScale, cx, cy)
        setFull(newScale <= minScale() + 0.001f)
    }

    private fun panBy(dx: Float, dy: Float) {
        val cx = clamp(tx + dx, width.toFloat(), pageW * scale)
        val cy = clamp(ty + dy, height.toFloat(), pageH * scale)
        applyTransform(scale, cx, cy)
    }

    private fun clamp(value: Float, viewSize: Float, contentSize: Float): Float {
        return if (contentSize <= viewSize) (viewSize - contentSize) / 2f
        else value.coerceIn(viewSize - contentSize, 0f)
    }

    private fun applyTransform(s: Float, x: Float, y: Float) {
        scale = s
        tx = x
        ty = y
        webView.scaleX = s
        webView.scaleY = s
        webView.translationX = x
        webView.translationY = y
    }

    private fun setFull(value: Boolean) {
        if (full != value) {
            full = value
            onFullChanged(value)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (desktopMode) scaleDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!desktopMode) return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; lastX = ev.x; lastY = ev.y; dragging = false
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                dragging = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) return true
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (max(abs(dx), abs(dy)) > slop) {
                    dragging = true
                    lastX = ev.x; lastY = ev.y
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!desktopMode) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; lastX = ev.x; lastY = ev.y
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                dragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress) {
                    val dx = ev.x - lastX
                    val dy = ev.y - lastY
                    panBy(dx, dy)
                }
                lastX = ev.x; lastY = ev.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
            }
        }
        return true
    }
}
