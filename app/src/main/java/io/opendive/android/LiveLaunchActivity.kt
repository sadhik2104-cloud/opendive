package io.opendive.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * Short visible Activity used to satisfy Android's while-in-use microphone
 * foreground-service start requirement after the user taps Start Live.
 */
class LiveLaunchActivity : Activity() {
    private var started = false
    private var shareScreen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        shareScreen = intent.getBooleanExtra(LiveSessionService.EXTRA_SHARE_SCREEN, false)
    }

    override fun onResume() {
        super.onResume()
        if (started) return
        started = true
        window.decorView.postDelayed({
            startLiveService()
        }, 120L)
    }

    private fun startLiveService() {
        if (isFinishing) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "OpenDive needs microphone permission. Open the app and allow it first.", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }

        try {
            val serviceIntent = Intent(this, LiveSessionService::class.java)
                .putExtra(LiveSessionService.EXTRA_SHARE_SCREEN, shareScreen)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            Toast.makeText(
                this,
                if (shareScreen) "OpenDive Live: microphone + screen streaming started." else "OpenDive Live: microphone streaming started.",
                Toast.LENGTH_SHORT
            ).show()
        } catch (failure: Exception) {
            Toast.makeText(this, "Could not start Live: " + failure.javaClass.simpleName, Toast.LENGTH_LONG).show()
        }
        window.decorView.postDelayed({ finish() }, 650L)
    }
}
