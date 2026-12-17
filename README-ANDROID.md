# OpenDive for Android

An Android-native, turn-based screen assistant built from the OpenDive project. The original Swift/macOS app remains unchanged.

## Features

- Gemini 4 Live real-time, bidirectional voice conversation over WebSocket.
- Continuous microphone input (16 kHz PCM) and spoken Gemini responses (24 kHz PCM).
- Optional live screen streaming to Gemini using JPEG frames at approximately 1 frame per second. OFF by default.
- Live input/output speech transcription, interruption handling and session reconnect/resumption.
- Draggable floating OpenDive bubble available over other apps after Accessibility is enabled.
- Floating assistant panel for typed tasks, turn-based Tamil/English voice input and Live session controls.
- Reads the foreground app's accessibility labels and view hierarchy while enabled.
- Optional one-time screenshot sharing; OFF by default.
- Reads the active app's accessibility labels and view hierarchy when enabled.
- Proposes limited tap, text-entry, scroll and Back actions.
- No proposed action runs until the user explicitly approves it.
- API key encrypted on-device with an Android Keystore AES-GCM key.

## Get the APK

A GitHub Actions workflow builds a debug APK whenever Android project files change on `main`.

1. Open the repository's **Actions** tab.
2. Select **Android APK** and open the latest successful run.
3. Under **Artifacts**, download `OpenDive-Android-debug`.
4. Extract the ZIP and install `app-debug.apk` on an Android 11+ phone. Android may ask you to allow installation from that source.

Local build requirements: JDK 17, Android SDK 35 and Gradle 8.9.

```bash
gradle :app:assembleDebug
```

## First-time setup

1. Paste a Gemini API key created in Google AI Studio and tap **Save API key securely**.
2. Tap **Enable OpenDive Accessibility**, then enable **OpenDive Assistant** in Android Accessibility settings.
3. Allow microphone permission and (when asked) notification permission. The floating **OD** bubble should appear over the screen.
4. Open another app and tap the floating **OD** bubble.
5. For turn-based tasks, type a task or tap **Speak**. One-time screenshot sharing is OFF by default. Review proposed actions and approve only actions you understand.
6. For continuous conversation, leave **Send live screen frames to Google Gemini** OFF for microphone-only mode, or enable it to share the current display at about 1 frame per second. Tap **Start Live Voice + Screen**.
7. The assistant panel closes and the Gemini Live session starts. Return to the app you want to discuss and speak naturally. Reopen the OD bubble to send text or stop Live. The foreground-service notification also has a **Stop** action.

## Privacy and safety

- The API key is encrypted with Android Keystore and is not written to app logs.
- Turn-based tasks and visible accessibility text are sent to Google's Gemini API. A one-time screenshot is sent only when the one-time screenshot option is enabled.
- During Live mode, microphone audio is continuously streamed to Google Gemini. If live screen sharing is enabled, the display is sent as JPEG frames at approximately 1 frame per second until Live is stopped.
- Do not share banking screens, passwords, one-time codes, private messages or other sensitive information.
- Accessibility is used for user-requested assistive controls. Each batch is capped at three actions and requires explicit approval.
- Live mode uses Gemini 4 Live. It needs network access and a Gemini API key with Live API access. Use headphones to reduce speaker-to-microphone echo.
- Live mode is currently for real-time conversation and screen understanding. Device actions remain in the separate turn-based flow and require explicit approval.
- This is a sideloadable prototype, not a Play Store release. Some secure, DRM-protected or custom-drawn screens may not be readable or controllable.

## Current limitations

- Android Live sessions use approximately 1 screen frame per second, not desktop-grade continuous full-frame video. Session reconnects use Gemini's session-resumption support; network changes can still interrupt a session.
- Voice recognition availability and accuracy depend on the phone's speech service.
- Screen understanding uses accessibility text by default; screenshot analysis is opt-in and sent only for that request.
- The floating overlay is user-invoked. Android system screens, secure windows and some custom-drawn apps may block reading or control.
- No background unattended operation, purchases, payments, message sending, account/security changes or destructive actions are supported.
