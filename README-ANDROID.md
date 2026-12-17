# OpenDive for Android

An Android-native, turn-based screen assistant built from the OpenDive project. The original Swift/macOS app remains unchanged.

## Features

- Gemini 3.8 Flash assistant.
- Draggable floating OpenDive bubble available over other apps after Accessibility is enabled.
- Floating assistant panel for typed tasks and Tamil/English voice input through Android speech recognition.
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
3. Allow microphone permission when asked. The floating **OD** bubble should appear over the screen.
4. Open another app, tap the floating **OD** bubble, then type a task or tap **Speak**.
5. Enable one-time screenshot sharing only when the current screen is safe to send to Google. It is OFF by default.
6. Tap **Ask Gemini**, review the response and proposed actions, then tap **Approve and run actions** only when they are correct.
7. The assistant closes its panel before running approved actions so the target app can regain focus.

## Privacy and safety

- The API key is encrypted with Android Keystore and is not written to app logs.
- The task and visible accessibility text are sent to Google's Gemini API. If screenshot sharing is enabled, one current screenshot is also sent.
- Do not share banking screens, passwords, one-time codes, private messages or other sensitive information.
- Accessibility is used for user-requested assistive controls. Each batch is capped at three actions and requires explicit approval.
- This is a sideloadable prototype, not a Play Store release. Some secure, DRM-protected or custom-drawn screens may not be readable or controllable.

## Current limitations

- Turn-based assistant, not the original desktop app's continuous live video/audio session. It does not reproduce Skydive's real-time streaming speed.
- Voice recognition availability and accuracy depend on the phone's speech service.
- Screen understanding uses accessibility text by default; screenshot analysis is opt-in and sent only for that request.
- The floating overlay is user-invoked. Android system screens, secure windows and some custom-drawn apps may block reading or control.
- No background unattended operation, purchases, payments, message sending, account/security changes or destructive actions are supported.
