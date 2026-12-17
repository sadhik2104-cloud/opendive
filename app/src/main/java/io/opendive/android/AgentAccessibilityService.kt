package io.opendive.android

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import java.io.ByteArrayOutputStream

class AgentAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var stopRequested = false
    private var floatingAssistant: FloatingAssistant? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        floatingAssistant = FloatingAssistant(this).also { it.showBubble() }
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() {
        if (instance === this) instance = null
        floatingAssistant?.dispose()
        floatingAssistant = null
        super.onDestroy()
    }

    fun describeScreen(): String {
        val root = rootInActiveWindow ?: return "No active window is available."
        val out = StringBuilder()
        var count = 0
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || count >= 90 || depth > 12) return
            count++
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName.orEmpty()
            if (text.isNotBlank() || desc.isNotBlank() || node.isClickable || node.isScrollable || id.isNotBlank()) {
                out.append("  ".repeat(depth.coerceAtMost(6)))
                if (text.isNotBlank()) out.append("text=").append(text.take(100)).append(' ')
                if (desc.isNotBlank()) out.append("description=").append(desc.take(80)).append(' ')
                if (id.isNotBlank()) out.append("id=").append(id.substringAfterLast('/')).append(' ')
                if (node.isClickable) out.append("[clickable] ")
                if (node.isEditable) out.append("[editable] ")
                if (node.isScrollable) out.append("[scrollable] ")
                out.append('\n')
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out.toString().ifBlank { "The active window contains no readable labels." }
    }

    fun captureScreenshot(callback: (String?) -> Unit) {
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onFailure(errorCode: Int) { callback(null) }
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    var bitmap: Bitmap? = null
                    try {
                        val buffer = screenshot.hardwareBuffer
                        bitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        buffer.close()
                        if (bitmap == null) { callback(null); return }
                        val scaled = if (bitmap.width > 1280) {
                            Bitmap.createScaledBitmap(bitmap, 1280, (bitmap.height * 1280f / bitmap.width).toInt(), true)
                        } else bitmap
                        val stream = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 72, stream)
                        if (scaled !== bitmap) scaled.recycle()
                        callback(android.util.Base64.encodeToString(stream.toByteArray(), android.util.Base64.NO_WRAP))
                    } catch (_: Exception) {
                        callback(null)
                    } finally {
                        bitmap?.recycle()
                    }
                }
            })
        } catch (_: Exception) { callback(null) }
    }

    fun stopApprovedActions() {
        stopRequested = true
    }

    fun executeApprovedActions(actions: JSONArray, callback: (String) -> Unit) {
        stopRequested = false
        val results = mutableListOf<String>()
        val limit = minOf(actions.length(), 3)
        fun runAt(index: Int) {
            if (index >= limit) {
                stopRequested = false
                callback(results.joinToString("\n").ifBlank { "No actions were run." })
                return
            }
            if (stopRequested) {
                stopRequested = false
                val completed = results.joinToString("\n").ifBlank { "No actions completed." }
                callback(completed + "\nStopped by user.")
                return
            }
            val action = actions.optJSONObject(index)
            if (action == null) {
                results += "Skipped invalid action."
                runAt(index + 1)
                return
            }
            when (action.optString("type")) {
                "tap_text" -> {
                    val query = action.optString("text").take(100)
                    val target = if (query.isNotBlank()) rootInActiveWindow?.findAccessibilityNodeInfosByText(query)?.firstOrNull() else null
                    var clickable = target
                    var hops = 0
                    while (clickable != null && !clickable.isClickable && hops < 5) {
                        clickable = clickable.parent
                        hops++
                    }
                    val ok = clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                    results += if (ok) "Tapped text: " + query else "Could not tap text: " + query
                    mainHandler.postDelayed({ runAt(index + 1) }, 450)
                }
                "tap" -> {
                    val metrics = resources.displayMetrics
                    val x = (action.optDouble("x", 500.0).coerceIn(0.0, 1000.0) / 1000.0 * metrics.widthPixels).toFloat()
                    val y = (action.optDouble("y", 500.0).coerceIn(0.0, 1000.0) / 1000.0 * metrics.heightPixels).toFloat()
                    val path = Path().apply { moveTo(x, y) }
                    val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 90)).build()
                    val sent = dispatchGesture(gesture, object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            results += "Tap sent."
                            mainHandler.postDelayed({ runAt(index + 1) }, 450)
                        }
                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            results += "Tap cancelled."
                            mainHandler.postDelayed({ runAt(index + 1) }, 450)
                        }
                    }, mainHandler)
                    if (!sent) {
                        results += "Android rejected the tap."
                        mainHandler.postDelayed({ runAt(index + 1) }, 450)
                    }
                }
                "type_text" -> {
                    val value = action.optString("text").take(500)
                    val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                    val ok = field?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) == true
                    results += if (ok) "Text entered in focused field." else "No focused editable field; nothing entered."
                    mainHandler.postDelayed({ runAt(index + 1) }, 450)
                }
                "scroll" -> {
                    val forward = action.optString("direction", "down") != "up"
                    val target = findScrollable(rootInActiveWindow)
                    val ok = target?.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true
                    results += if (ok) "Scrolled." else "No scrollable element found."
                    mainHandler.postDelayed({ runAt(index + 1) }, 450)
                }
                "back" -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_BACK)
                    results += if (ok) "Back action sent." else "Back action failed."
                    mainHandler.postDelayed({ runAt(index + 1) }, 450)
                }
                else -> {
                    results += "Blocked unsupported action."
                    mainHandler.postDelayed({ runAt(index + 1) }, 150)
                }
            }
        }
        runAt(0)
    }

    private fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val found = findScrollable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile var instance: AgentAccessibilityService? = null
            private set
    }
}
