package io.opendive.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var output: TextView
    private lateinit var prompt: EditText
    private lateinit var apiKey: EditText
    private lateinit var shareScreen: CheckBox
    private var lastActions = JSONArray()
    private val blue = Color.rgb(99, 166, 255)
    private val white = Color.WHITE
    private val muted = Color.rgb(170, 184, 203)
    private val pageBackgroundColor = Color.rgb(11, 17, 27)
    private val panel = Color.rgb(21, 31, 46)
    private val voiceRequest = 731

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        apiKey.setText(SecureKeyStore.load(this))
        refreshServiceStatus()
        val permissionsToRequest = mutableListOf<String>()
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(android.Manifest.permission.RECORD_AUDIO)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        if (permissionsToRequest.isNotEmpty()) requestPermissions(permissionsToRequest.toTypedArray(), 732)
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(22))
            setBackgroundColor(pageBackgroundColor)
        }
        setContentView(ScrollView(this).apply { addView(page) })

        page.addView(label("OPENDIVE", 28f, white, true))
        page.addView(label("Your Android AI assistant", 15f, muted))
        page.addView(label("Gemini • Voice • Screen understanding • Assisted controls", 12f, muted))
        page.addView(spacer(18))
        page.addView(section("1  CONNECT GEMINI"))
        apiKey = EditText(this).apply {
            hint = "Paste your Gemini API key"
            setSingleLine(true)
            inputType = 0x00000081
            setTextColor(white)
            setHintTextColor(muted)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(panel)
        }
        page.addView(apiKey, matchWrap())
        page.addView(spacer(8))
        page.addView(button("Save API key securely", blue) {
            val key = apiKey.text.toString().trim()
            if (key.isBlank()) {
                SecureKeyStore.clear(this)
                status.text = "Saved API key cleared."
            } else {
                SecureKeyStore.save(this, key)
                status.text = "API key encrypted and saved on this phone."
            }
            hideKeyboard()
        })

        page.addView(spacer(16))
        page.addView(section("2  DEVICE PERMISSIONS"))
        status = label("Checking permissions…", 13f, muted)
        page.addView(status)
        page.addView(spacer(8))
        page.addView(button("Enable OpenDive Accessibility", panel) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        page.addView(label("Enable “OpenDive Assistant” in Android Accessibility settings. Required for screen context and approved device controls.", 12f, muted))

        page.addView(spacer(16))
        page.addView(section("3  ASK THE ASSISTANT"))
        prompt = EditText(this).apply {
            hint = "Example: Open Settings and show me Wi-Fi options"
            setTextColor(white)
            setHintTextColor(muted)
            minLines = 3
            gravity = Gravity.TOP
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(panel)
        }
        page.addView(prompt, matchWrap())
        shareScreen = CheckBox(this).apply {
            text = "Share a one-time screen screenshot with Gemini"
            setTextColor(muted)
            isChecked = false
        }
        page.addView(shareScreen)
        page.addView(label("Off by default. When enabled, the current screen image is sent to Google for this request only. Avoid banking, passwords, private chats and other sensitive screens.", 12f, muted))
        page.addView(spacer(8))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(button("Speak", panel) { startVoiceInput() },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        row.addView(button("Ask Gemini", blue) { askGemini() },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(6) })
        page.addView(row)

        page.addView(spacer(16))
        page.addView(section("ASSISTANT RESPONSE"))
        output = label("Your answer and proposed actions will appear here.", 14f, white)
        output.setPadding(dp(14), dp(14), dp(14), dp(14))
        output.setBackgroundColor(panel)
        page.addView(output, matchWrap())
        page.addView(spacer(10))
        page.addView(button("Review and approve actions", blue) { confirmActions() })
        page.addView(spacer(16))
        page.addView(label("Safety: AI actions never run automatically. Review and approve each proposed batch. Some secure or custom app screens may restrict accessibility controls.", 12f, muted))
    }

    private fun askGemini() {
        val key = apiKey.text.toString().trim().ifBlank { SecureKeyStore.load(this) }
        if (key.isBlank()) {
            status.text = "Add a Gemini API key first. Create one in Google AI Studio."
            return
        }
        val task = prompt.text.toString().trim()
        if (task.isBlank()) {
            status.text = "Type a task or use Speak."
            return
        }
        val service = AgentAccessibilityService.instance
        val contextText = service?.describeScreen() ?: "Accessibility service is not enabled. No live screen context is available."
        status.text = "Preparing screen context…"
        output.text = "Contacting Gemini…"
        if (shareScreen.isChecked && service != null) {
            service.captureScreenshot { imageData ->
                runOnUiThread { sendRequest(key, task, contextText, imageData) }
            }
        } else {
            sendRequest(key, task, contextText, null)
        }
    }

    private fun sendRequest(key: String, task: String, screenContext: String, imageData: String?) {
        thread {
            try {
                val safeContext = screenContext.take(9000)
                val instruction = """
                    You are OpenDive, a careful Android assistant. Help with the user's task using the current Android UI context.
                    Return ONLY valid JSON with this exact shape:
                    {"reply":"short helpful response","actions":[{"type":"tap_text","text":"visible label"}]}
                    Allowed action types only:
                    tap_text: {"type":"tap_text","text":"exact visible text"}
                    tap: {"type":"tap","x":0,"y":0} where x and y are normalized from 0 to 1000
                    type_text: {"type":"type_text","text":"text to enter in the currently focused field"}
                    scroll: {"type":"scroll","direction":"up"} or direction "down"
                    back: {"type":"back"}
                    Maximum 3 actions. Prefer tap_text over coordinates. Do not invent labels absent from screen context.
                    Never request passwords, PINs, one-time codes or security bypasses. Never execute purchases, send messages, delete data, transfer money, or change account/security settings.
                    If task needs a sensitive or unsupported action, explain that and return an empty actions array.
                    User must approve all proposed actions in the app before anything happens.
                    User task: $task
                    Android UI accessibility context:
                    $safeContext
                """.trimIndent()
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
                val connection = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 20000
                connection.readTimeout = 60000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("x-goog-api-key", key)
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                connection.disconnect()
                if (code !in 200..299) throw IllegalStateException("Gemini API error (" + code + "): " + raw.take(700))
                val response = JSONObject(raw)
                val modelText = response.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text").orEmpty()
                if (modelText.isBlank()) throw IllegalStateException("Gemini returned an empty response.")
                val start = modelText.indexOf('{').coerceAtLeast(0)
                val end = modelText.lastIndexOf('}') + 1
                val parsed = JSONObject(modelText.substring(start, end))
                val reply = parsed.optString("reply", "Gemini completed the request.")
                val actions = validateActions(parsed.optJSONArray("actions") ?: JSONArray())
                runOnUiThread {
                    lastActions = actions
                    output.text = reply + if (actions.length() > 0) {
                        "\n\nProposed actions (" + actions.length() + "):\n" + describeActions(actions)
                    } else "\n\nNo device actions proposed."
                    status.text = if (imageData != null) "Response ready. One screenshot was shared." else "Gemini response ready."
                }
            } catch (error: Exception) {
                runOnUiThread {
                    output.text = error.message ?: "Request failed. Check internet and API key."
                    status.text = "Could not complete the request."
                }
            }
        }
    }

    private fun validateActions(source: JSONArray): JSONArray {
        val safe = JSONArray()
        for (i in 0 until minOf(source.length(), 3)) {
            val item = source.optJSONObject(i) ?: continue
            when (item.optString("type")) {
                "tap_text" -> if (item.optString("text").isNotBlank()) safe.put(item)
                "tap", "scroll", "back" -> safe.put(item)
                "type_text" -> if (item.optString("text").isNotBlank()) safe.put(item)
            }
        }
        return safe
    }

    private fun describeActions(actions: JSONArray): String =
        (0 until actions.length()).joinToString("\n") { i ->
            val action = actions.getJSONObject(i)
            when (action.optString("type")) {
                "tap_text" -> "• Tap: " + action.optString("text")
                "tap" -> "• Tap screen position (" + action.optInt("x") + ", " + action.optInt("y") + ")"
                "type_text" -> "• Enter text: " + action.optString("text").take(80)
                "scroll" -> "• Scroll " + action.optString("direction")
                "back" -> "• Android Back"
                else -> "• Unsupported action"
            }
        }

    private fun confirmActions() {
        if (lastActions.length() == 0) {
            status.text = "There are no pending actions."
            return
        }
        val service = AgentAccessibilityService.instance
        if (service == null) {
            status.text = "Enable OpenDive Assistant in Accessibility settings first."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Approve device actions?")
            .setMessage(describeActions(lastActions) + "\n\nOnly approve actions you understand. Up to 3 actions will run.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Approve and run") { _, _ ->
                val approved = JSONArray(lastActions.toString())
                lastActions = JSONArray()
                status.text = "Running approved actions…"
                service.executeApprovedActions(approved) { result ->
                    runOnUiThread {
                        output.append("\n\nAction results:\n" + result)
                        status.text = "Approved action batch finished."
                    }
                }
            }.show()
    }

    private fun startVoiceInput() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ta-IN")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your task")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            startActivityForResult(intent, voiceRequest)
        } catch (_: Exception) {
            status.text = "Voice input is not available on this device."
        }
    }

    @Deprecated("Uses Android's speech recognition activity.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == voiceRequest && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) prompt.setText(spoken)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refreshServiceStatus()
    }

    private fun refreshServiceStatus() {
        if (!::status.isInitialized) return
        status.text = if (AgentAccessibilityService.instance != null) {
            "Accessibility connected • ready for screen context and approved controls"
        } else {
            "Accessibility not enabled • AI chat works, device controls need permission"
        }
    }

    private fun hideKeyboard() {
        val manager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(apiKey.windowToken, 0)
    }

    private fun section(text: String) = label(text, 13f, blue, true)
    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(6))
        }

    private fun button(text: String, color: Int, onClick: () -> Unit) =
        Button(this).apply {
            this.text = text
            setTextColor(if (color == blue) Color.BLACK else white)
            setBackgroundColor(color)
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { onClick() }
        }

    private fun spacer(height: Int) = android.view.View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
