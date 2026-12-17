package io.opendive.android

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * A user-invoked floating assistant hosted by the enabled AccessibilityService.
 * It reads the foreground app's accessibility tree and can optionally share one
 * screenshot for the current request. All device actions require an explicit tap
 * on the approval button.
 */
class FloatingAssistant(private val service: AgentAccessibilityService) : LiveSessionObserver {
    private val context: Context = service
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val blue = Color.rgb(99, 166, 255)
    private val page = Color.rgb(11, 17, 27)
    private val surface = Color.rgb(24, 35, 51)
    private val white = Color.WHITE
    private val muted = Color.rgb(180, 193, 210)

    private var bubble: TextView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panel: LinearLayout? = null
    private var promptInput: EditText? = null
    private var statusView: TextView? = null
    private var outputView: TextView? = null
    private var screenshotCheck: CheckBox? = null
    private var liveScreenCheck: CheckBox? = null
    private var liveButton: Button? = null
    private var approveButton: Button? = null
    private var pendingActions = JSONArray()
    private val liveTranscriptLines = mutableListOf<String>()
    private var recognizer: SpeechRecognizer? = null

    fun showBubble() {
        if (bubble != null) return
        mainHandler.post {
            if (bubble != null) return@post
            val view = TextView(context).apply {
                text = "OD"
                textSize = 17f
                setTextColor(Color.BLACK)
                gravity = Gravity.CENTER
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = rounded(blue, 100)
                elevation = dp(8).toFloat()
                contentDescription = "Open OpenDive assistant"
            }
            val params = WindowManager.LayoutParams(
                dp(58),
                dp(58),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
                x = dp(12)
                y = 0
            }
            var downX = 0f
            var downY = 0f
            var startX = 0
            var startY = 0
            var moved = false
            view.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        startX = params.x
                        startY = params.y
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (kotlin.math.abs(dx) > dp(5) || kotlin.math.abs(dy) > dp(5)) moved = true
                        if (moved) {
                            params.x = (startX - dx.toInt()).coerceAtLeast(0)
                            params.y = startY + dy.toInt()
                            try { windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) showPanel()
                        true
                    }
                    else -> true
                }
            }
            try {
                windowManager.addView(view, params)
                bubble = view
                bubbleParams = params
            } catch (error: Exception) {
                Toast.makeText(context, "OpenDive floating control could not start.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showPanel() {
        if (panel != null) return
        LiveSessionService.observer = this
        bubble?.visibility = View.GONE

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(page, 22)
            elevation = dp(18).toFloat()
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "OPENDIVE  •  ASSISTANT"
            textSize = 15f
            setTextColor(blue)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(42), 1f))
        val close = makeButton("×", surface, white)
        header.addView(close, LinearLayout.LayoutParams(dp(44), dp(42)))
        root.addView(header)

        val hintLabel = makeText("Tell me what to do. In Live mode, OpenDive can automatically open apps, tap readable controls, type in normal fields, scroll and go Back. Sensitive actions stay blocked.", 12f, muted)
        root.addView(hintLabel)

        promptInput = EditText(context).apply {
            hint = "Example: Open Settings and show Wi-Fi options"
            setHintTextColor(muted)
            setTextColor(white)
            textSize = 15f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(surface, 12)
        }
        root.addView(promptInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        screenshotCheck = CheckBox(context).apply {
            text = "Share one screenshot with Gemini for this request"
            setTextColor(muted)
            textSize = 12f
            isChecked = false
        }
        root.addView(screenshotCheck)

        val commandRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val voice = makeButton("Speak", surface, white)
        val ask = makeButton("Ask Gemini", blue, Color.BLACK)
        commandRow.addView(voice, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(5) })
        commandRow.addView(ask, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(5) })
        root.addView(commandRow)

        liveScreenCheck = CheckBox(context).apply {
            text = "Send live screen frames to Google Gemini (about 1 frame/sec)"
            setTextColor(muted)
            textSize = 12f
            isChecked = false
        }
        root.addView(liveScreenCheck)
        root.addView(makeText("Live mode streams microphone audio while active. Screen frames are shared only when this option is checked. Low-risk phone actions run automatically after your spoken request. Payments, sending, deleting, sharing and security changes are blocked.", 11f, muted))
        liveButton = makeButton(
            if (LiveSessionService.instance != null) "Stop Live Voice + Screen" else "Start Live Voice + Screen",
            blue,
            Color.BLACK
        )
        root.addView(liveButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(5) })

        statusView = makeText(
            if (LiveSessionService.instance != null) "Gemini Live is running." else "Ready. Screen sharing is OFF unless you enable it.",
            12f,
            muted
        )
        root.addView(statusView)

        outputView = makeText(if (liveTranscriptLines.isEmpty()) "Assistant response will appear here." else liveTranscriptLines.joinToString("\n\n"), 14f, white).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(surface, 12)
        }
        root.addView(outputView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        approveButton = makeButton("Approve and run actions", blue, Color.BLACK).apply {
            visibility = View.GONE
            isEnabled = false
        }
        root.addView(approveButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(8) })

        val bottom = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val cancel = makeButton("Cancel pending", surface, white)
        val stop = makeButton("Stop", surface, white)
        val done = makeButton("Close", surface, white)
        bottom.addView(cancel, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(3) })
        bottom.addView(stop, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        bottom.addView(done, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(3) })
        root.addView(bottom, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(42)
        ).apply { topMargin = dp(8) })

        val width = (context.resources.displayMetrics.widthPixels - dp(28)).coerceAtLeast(dp(280))
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        close.setOnClickListener { closePanel() }
        done.setOnClickListener { closePanel() }
        cancel.setOnClickListener {
            pendingActions = JSONArray()
            approveButton?.visibility = View.GONE
            approveButton?.isEnabled = false
            statusView?.text = "Pending actions cancelled."
        }
        stop.setOnClickListener {
            service.stopApprovedActions()
            LiveSessionService.stopLive()
            statusView?.text = "Stop requested for the live session and approved actions."
        }
        liveButton?.setOnClickListener { startOrStopLive() }
        voice.setOnClickListener { startVoiceInput() }
        ask.setOnClickListener { submitTask() }
        approveButton?.setOnClickListener { approvePendingActions() }

        try {
            windowManager.addView(root, params)
            panel = root
        } catch (error: Exception) {
            panel = null
            bubble?.visibility = View.VISIBLE
            Toast.makeText(context, "Could not open assistant panel: " + (error.message ?: "permission issue"), Toast.LENGTH_LONG).show()
        }
    }

    private fun submitTask() {
        val task = promptInput?.text?.toString()?.trim().orEmpty()
        if (task.isBlank()) {
            statusView?.text = "Type a task or tap Speak."
            return
        }
        val liveSession = LiveSessionService.instance
        if (liveSession != null) {
            liveSession.sendText(task)
            promptInput?.setText("")
            statusView?.text = "Text sent to the active Gemini Live conversation."
            return
        }
        val key = SecureKeyStore.load(context)
        if (key.isBlank()) {
            statusView?.text = "Gemini API key missing. Open the OpenDive app and save your key."
            return
        }
        val screenContext = service.describeScreen().take(9000)
        pendingActions = JSONArray()
        approveButton?.visibility = View.GONE
        approveButton?.isEnabled = false
        statusView?.text = "Reading the current app and contacting Gemini…"
        outputView?.text = "Working…"

        if (screenshotCheck?.isChecked == true) {
            statusView?.text = "Capturing the one-time screenshot…"
            service.captureScreenshot { image ->
                mainHandler.post {
                    requestGemini(task, screenContext, image)
                }
            }
        } else {
            requestGemini(task, screenContext, null)
        }
    }

    private fun requestGemini(task: String, screenContext: String, imageData: String?) {
        thread {
            var connection: HttpURLConnection? = null
            try {
                val instruction = """
                    You are OpenDive, a careful Android screen-control assistant.
                    Reply in the same language as the user; for Tamil or Tanglish requests, use clear natural Tamil.
                    Understand the user's goal and the current Android screen. Return ONLY valid JSON:
                    {"reply":"short helpful response","actions":[{"type":"tap_text","text":"exact visible label"}]}
                    Allowed actions:
                    tap_text: {"type":"tap_text","text":"exact visible label"}
                    tap: {"type":"tap","x":500,"y":500} with x and y normalized from 0 to 1000
                    type_text: {"type":"type_text","text":"text for the currently focused field"}
                    scroll: {"type":"scroll","direction":"up"} or direction "down"
                    back: {"type":"back"}
                    Maximum 3 actions. Prefer tap_text. Never invent labels absent from screen context.
                    Do not propose sending messages, making purchases, payments, money transfers, deleting content,
                    changing passwords/security settings, granting permissions, or accessing private accounts.
                    Do not ask for passwords, PINs, one-time codes or authentication secrets.
                    If the request is sensitive, ambiguous, or unsupported, explain it and return no actions.
                    The user must explicitly approve every proposed batch in the app.
                    USER TASK:
                    """ + task + """
                    CURRENT ANDROID ACCESSIBILITY CONTEXT:
                    """ + screenContext
                val parts = JSONArray().put(JSONObject().put("text", instruction))
                if (imageData != null) {
                    parts.put(JSONObject().put("inline_data", JSONObject()
                        .put("mime_type", "image/jpeg").put("data", imageData)))
                }
                val body = JSONObject()
                    .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                    .put("generationConfig", JSONObject()
                        .put("responseMimeType", "application/json")
                        .put("temperature", 0.2))

                connection = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 20000
                connection.readTimeout = 60000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("x-goog-api-key", SecureKeyStore.load(context))
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IllegalStateException("Gemini API error (" + code + "): " + raw.take(500))

                val response = JSONObject(raw)
                val modelText = response.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text").orEmpty()
                val start = modelText.indexOf('{')
                val end = modelText.lastIndexOf('}') + 1
                if (start < 0 || end <= start) throw IllegalStateException("Gemini returned an unreadable response.")
                val parsed = JSONObject(modelText.substring(start, end))
                val reply = parsed.optString("reply", "Gemini completed the request.")
                val actions = validateActions(parsed.optJSONArray("actions") ?: JSONArray())

                mainHandler.post {
                    pendingActions = actions
                    outputView?.text = reply + if (actions.length() > 0) {
                        "\n\nProposed actions (" + actions.length() + "):\n" + describeActions(actions)
                    } else {
                        "\n\nNo device actions proposed."
                    }
                    if (imageData != null) {
                        statusView?.text = "Response ready. One screenshot was sent to Google Gemini."
                    } else {
                        statusView?.text = "Response ready. Screenshot sharing was not used."
                    }
                    approveButton?.visibility = if (actions.length() > 0) View.VISIBLE else View.GONE
                    approveButton?.isEnabled = actions.length() > 0
                }
            } catch (error: Exception) {
                mainHandler.post {
                    outputView?.text = error.message ?: "Request failed. Check internet and Gemini API key."
                    statusView?.text = "Could not complete the request."
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun validateActions(source: JSONArray): JSONArray {
        val safe = JSONArray()
        for (i in 0 until minOf(source.length(), 3)) {
            val action = source.optJSONObject(i) ?: continue
            when (action.optString("type")) {
                "tap_text" -> {
                    val text = action.optString("text").trim().take(100)
                    if (text.isNotBlank()) safe.put(JSONObject().put("type", "tap_text").put("text", text))
                }
                "tap" -> safe.put(JSONObject()
                    .put("type", "tap")
                    .put("x", action.optInt("x", 500).coerceIn(0, 1000))
                    .put("y", action.optInt("y", 500).coerceIn(0, 1000)))
                "type_text" -> {
                    val text = action.optString("text").take(300)
                    if (text.isNotBlank()) safe.put(JSONObject().put("type", "type_text").put("text", text))
                }
                "scroll" -> {
                    val direction = action.optString("direction", "down")
                    if (direction == "up" || direction == "down") {
                        safe.put(JSONObject().put("type", "scroll").put("direction", direction))
                    }
                }
                "back" -> safe.put(JSONObject().put("type", "back"))
            }
        }
        return safe
    }

    private fun describeActions(actions: JSONArray): String {
        val lines = mutableListOf<String>()
        for (i in 0 until actions.length()) {
            val action = actions.optJSONObject(i) ?: continue
            lines += when (action.optString("type")) {
                "tap_text" -> "• Tap: " + action.optString("text")
                "tap" -> "• Tap screen position (" + action.optInt("x") + ", " + action.optInt("y") + ")"
                "type_text" -> "• Enter text: " + action.optString("text").take(70)
                "scroll" -> "• Scroll " + action.optString("direction")
                "back" -> "• Android Back"
                else -> "• Unsupported action"
            }
        }
        return lines.joinToString("\n")
    }

    private fun approvePendingActions() {
        if (pendingActions.length() == 0) {
            statusView?.text = "There are no pending actions."
            return
        }
        val actions = JSONArray(pendingActions.toString())
        pendingActions = JSONArray()
        approveButton?.visibility = View.GONE
        approveButton?.isEnabled = false
        statusView?.text = "Closing the overlay and running your approved actions…"
        // Remove our input panel first so the target app can regain keyboard focus.
        closePanel()
        mainHandler.postDelayed({
            service.executeApprovedActions(actions) { result ->
                mainHandler.post {
                    Toast.makeText(context, "OpenDive: " + result, Toast.LENGTH_LONG).show()
                }
            }
        }, 350)
    }

    private fun startOrStopLive() {
        if (LiveSessionService.instance != null) {
            LiveSessionService.stopLive()
            statusView?.text = "Stopping Gemini Live…"
            return
        }
        if (SecureKeyStore.load(context).isBlank()) {
            statusView?.text = "Gemini API key missing. Save your key in OpenDive first."
            return
        }
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            statusView?.text = "Microphone permission is required. Open OpenDive and allow it first."
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val shareScreen = liveScreenCheck?.isChecked == true
        LiveSessionService.observer = this
        statusView?.text = if (shareScreen) {
            "Starting live microphone and screen sharing…"
        } else {
            "Starting live microphone. Screen sharing remains OFF."
        }
        closePanel()
        val launch = Intent(context, LiveLaunchActivity::class.java)
            .putExtra(LiveSessionService.EXTRA_SHARE_SCREEN, shareScreen)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(launch)
        } catch (failure: Exception) {
            statusView?.text = "Could not open Live launcher: " + failure.javaClass.simpleName
            bubble?.visibility = View.VISIBLE
        }
    }

    override fun onLiveStatus(message: String) {
        statusView?.text = message
        liveButton?.text = if (LiveSessionService.instance != null) "Stop Live Voice + Screen" else "Start Live Voice + Screen"
    }

    override fun onLiveTranscript(speaker: String, text: String) {
        val line = speaker + ": " + text
        liveTranscriptLines.add(line)
        while (liveTranscriptLines.size > 30) liveTranscriptLines.removeAt(0)
        outputView?.text = liveTranscriptLines.joinToString("\n\n")
    }

    private fun startVoiceInput() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            statusView?.text = "Speech recognition is not available on this phone."
            return
        }
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            statusView?.text = "Open the OpenDive app once and allow microphone permission first."
            return
        }
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    statusView?.text = "Listening… Speak your instruction in Tamil or English."
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { statusView?.text = "Processing your voice…" }
                override fun onError(error: Int) {
                    statusView?.text = "Voice input stopped. Tap Speak and try again."
                }
                override fun onResults(results: Bundle?) {
                    val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!phrase.isNullOrBlank()) {
                        promptInput?.setText(phrase)
                        statusView?.text = "Voice captured. Review the instruction, then tap Ask Gemini."
                    } else {
                        statusView?.text = "No speech detected. Try again."
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ta-IN")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ta-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer?.startListening(intent)
        } catch (error: Exception) {
            statusView?.text = "Could not start voice input: " + (error.message ?: "speech service error")
        }
    }

    private fun closePanel() {
        mainHandler.post {
            val current = panel
            panel = null
            try { if (current != null) windowManager.removeView(current) } catch (_: Exception) {}
            bubble?.visibility = View.VISIBLE
        }
    }

    fun dispose() {
        if (LiveSessionService.observer === this) LiveSessionService.observer = null
        LiveSessionService.stopLive()
        mainHandler.post {
            try { recognizer?.cancel() } catch (_: Exception) {}
            try { recognizer?.destroy() } catch (_: Exception) {}
            recognizer = null
            try { panel?.let { windowManager.removeView(it) } } catch (_: Exception) {}
            try { bubble?.let { windowManager.removeView(it) } } catch (_: Exception) {}
            panel = null
            bubble = null
        }
    }

    private fun makeText(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun makeButton(value: String, backgroundColor: Int, textColor: Int) = Button(context).apply {
        text = value
        isAllCaps = false
        textSize = 13f
        setTextColor(textColor)
        background = rounded(backgroundColor, 12)
        minHeight = dp(42)
        stateListAnimator = null
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
