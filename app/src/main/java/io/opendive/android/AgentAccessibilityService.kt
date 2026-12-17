package io.opendive.android

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Rect
import android.provider.Settings
import android.text.InputType
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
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
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                out.append("bounds=").append(bounds.flattenToString()).append(" ")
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

    fun executeLiveAction(action: JSONObject, callback: (JSONObject) -> Unit) {
        mainHandler.post {
            try {
                callback(runLiveAction(action))
            } catch (failure: Exception) {
                callback(JSONObject()
                    .put("success", false)
                    .put("result", "Action failed safely: " + failure.javaClass.simpleName))
            }
        }
    }

    private fun runLiveAction(action: JSONObject): JSONObject {
        val actionName = action.optString("action").trim().lowercase()
        val root = rootInActiveWindow
        fun ok(message: String) = JSONObject().put("success", true).put("result", message)
        fun blocked(message: String) = JSONObject()
            .put("success", false)
            .put("blocked", true)
            .put("result", message)

        when (actionName) {
            "tap_text" -> {
                val requested = action.optString("text").trim().take(100)
                if (requested.isBlank()) return blocked("No button or text label was provided.")
                if (isSensitiveActionLabel(requested)) {
                    return blocked("This looks like a sensitive or irreversible action. I will not tap it automatically. Ask the user to perform or confirm it manually.")
                }
                val matches = root?.findAccessibilityNodeInfosByText(requested).orEmpty()
                for (match in matches) {
                    val actual = (match.text?.toString().orEmpty() + " " + match.contentDescription?.toString().orEmpty()).trim()
                    if (actual.isNotBlank() && isSensitiveActionLabel(actual)) {
                        return blocked("The target appears to be a sensitive action. Automatic execution is blocked.")
                    }
                    var clickable: AccessibilityNodeInfo? = match
                    var hops = 0
                    while (clickable != null && !clickable.isClickable && hops < 6) {
                        clickable = clickable.parent
                        hops++
                    }
                    if (clickable != null && clickable.isClickable) {
                        val label = (clickable.text?.toString().orEmpty() + " " + clickable.contentDescription?.toString().orEmpty() + " " + requested).trim()
                        if (isSensitiveActionLabel(label)) {
                            return blocked("The selected control may send, delete, pay, purchase, share, or change security settings. It was not tapped.")
                        }
                        val success = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        return if (success) ok("Tapped the visible control: " + requested) else blocked("Android could not activate the control: " + requested)
                    }
                }
                return blocked("No visible clickable control matching '" + requested + "' was found.")
            }

            "tap" -> {
                val metrics = resources.displayMetrics
                val xNorm = action.optDouble("x", -1.0)
                val yNorm = action.optDouble("y", -1.0)
                if (xNorm !in 0.0..1000.0 || yNorm !in 0.0..1000.0) return blocked("Screen coordinates were invalid.")
                val x = (xNorm / 1000.0 * metrics.widthPixels).toInt()
                val y = (yNorm / 1000.0 * metrics.heightPixels).toInt()
                val target = findClickableAt(root, x, y)
                    ?: return blocked("The coordinate did not match a visible clickable accessibility control.")
                val label = (target.text?.toString().orEmpty() + " " + target.contentDescription?.toString().orEmpty()).trim()
                if (label.isBlank()) return blocked("The target control has no readable label, so it cannot be safely tapped automatically.")
                if (isSensitiveActionLabel(label)) return blocked("The target looks sensitive or irreversible. Automatic tapping is blocked.")
                val success = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return if (success) ok("Tapped visible control: " + label.take(100)) else blocked("Android could not activate the selected control.")
            }

            "type_text" -> {
                val value = action.optString("text").take(300)
                if (value.isBlank()) return blocked("There is no text to enter.")
                val target = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?: return blocked("There is no focused input field.")
                if (!target.isEditable) return blocked("The focused element is not an editable field.")
                val inputType = target.inputType
                val inputClass = inputType and InputType.TYPE_MASK_CLASS
                val variation = inputType and InputType.TYPE_MASK_VARIATION
                val passwordField =
                    (inputClass == InputType.TYPE_CLASS_TEXT && variation in setOf(
                        InputType.TYPE_TEXT_VARIATION_PASSWORD,
                        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    )) ||
                    (inputClass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
                val fieldLabel = listOf(
                    target.text?.toString().orEmpty(),
                    target.contentDescription?.toString().orEmpty(),
                    target.hintText?.toString().orEmpty()
                ).joinToString(" ")
                if (passwordField || isSensitiveActionLabel(fieldLabel)) {
                    return blocked("This looks like a password, PIN, OTP, payment, or security field. I will not type into it automatically.")
                }
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }
                val success = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                return if (success) ok("Entered text into the currently focused, non-sensitive field.")
                    else blocked("Android rejected text entry.")
            }

            "scroll" -> {
                val direction = action.optString("direction", "down").lowercase()
                if (direction != "up" && direction != "down") return blocked("Only up and down scrolling are supported.")
                val target = findScrollable(root) ?: return blocked("No scrollable area was found.")
                val success = target.performAction(
                    if (direction == "down") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                )
                return if (success) ok("Scrolled " + direction + ".") else blocked("Android could not scroll this area.")
            }

            "back" -> {
                val success = performGlobalAction(GLOBAL_ACTION_BACK)
                return if (success) ok("Pressed Android Back.") else blocked("Android Back action failed.")
            }

            "open_app" -> {
                val appName = action.optString("app_name").trim().take(80)
                if (appName.isBlank()) return blocked("No app name was provided.")
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val matches = packageManager.queryIntentActivities(launcherIntent, 0)
                    .filter { it.loadLabel(packageManager).toString().contains(appName, ignoreCase = true) }
                val exact = matches.filter { it.loadLabel(packageManager).toString().equals(appName, ignoreCase = true) }
                val candidates = if (exact.isNotEmpty()) exact else matches
                if (candidates.isEmpty()) return blocked("No installed app matching '" + appName + "' was found.")
                if (candidates.size > 1) {
                    val names = candidates.take(5).joinToString(", ") { it.loadLabel(packageManager).toString() }
                    return blocked("More than one app matches. Ask the user which one: " + names)
                }
                val packageName = candidates.first().activityInfo.packageName
                val launch = packageManager.getLaunchIntentForPackage(packageName)
                    ?: return blocked("The selected app does not expose a launch activity.")
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
                return ok("Opened " + candidates.first().loadLabel(packageManager).toString() + ".")
            }

            "open_settings" -> {
                val section = action.optString("section", "main").lowercase()
                val settingsIntent = when (section) {
                    "wifi", "wi-fi", "internet" -> Intent(Settings.ACTION_WIFI_SETTINGS)
                    "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
                    "sound", "audio" -> Intent(Settings.ACTION_SOUND_SETTINGS)
                    "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    "main", "general", "settings" -> Intent(Settings.ACTION_SETTINGS)
                    else -> return blocked("Unsupported Settings section.")
                }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(settingsIntent)
                return ok("Opened Android " + section + " Settings.")
            }

            else -> return blocked("Unsupported phone action: " + actionName)
        }
    }

    private fun findClickableAt(node: AccessibilityNodeInfo?, x: Int, y: Int): AccessibilityNodeInfo? {
        if (node == null) return null
        for (index in 0 until node.childCount) {
            val child = findClickableAt(node.getChild(index), x, y)
            if (child != null) return child
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return if (node.isClickable && bounds.contains(x, y)) node else null
    }

    private fun isSensitiveActionLabel(value: String): Boolean {
        val normalized = value.lowercase()
        val blockedTerms = listOf(
            "send", "delete", "remove", "pay", "payment", "purchase", "buy", "add to cart", "cart",
            "checkout", "transfer", "withdraw", "order", "book now", "subscribe",
            "unsubscribe", "publish", "post now", "share", "upload", "install",
            "uninstall", "factory reset", "clear data", "log out", "logout",
            "password", "passcode", "pin code", "otp", "verification code", "confirm",
            "proceed", "submit", "approve", "complete payment", "accept and continue",
            "bank account", "upi", "card number", "cvv", "account number", "amount",
            "security", "grant permission", "allow access", "அனுப்பு", "அழி",
            "நீக்கு", "பணம் செலுத்து", "கட்டணம்", "வாங்கு", "பரிமாற்றம்",
            "கடவுச்சொல்", "அனுமதி"
        )
        return blockedTerms.any { normalized.contains(it) }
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
