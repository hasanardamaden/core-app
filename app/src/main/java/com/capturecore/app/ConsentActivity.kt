package com.capturecore.app

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

/**
 * Invisible: shows Android's "Start now?" screen-capture question and hands the answer to
 * [CaptureService]. Opened by Snap Note / Float AI when capture is off, or by the status screen.
 */
class ConsentActivity : Activity() {
    private var answered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (CaptureService.isOn()) {
            answered = true
            close()
            return
        }
        // Android delivers the pending activity result to the replacement activity after rotation.
        if (savedInstanceState != null) return
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val ask = try {
            if (Build.VERSION.SDK_INT >= 34) {
                // Whole screen only (no "single app" choice).
                mpm?.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                mpm?.createScreenCaptureIntent()
            }
        } catch (_: Throwable) {
            null
        }
        if (ask == null) {
            answer(RESULT_CANCELED, null)
            return
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(ask, 1)
        } catch (_: Exception) {
            answer(RESULT_CANCELED, null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        answer(resultCode, data)
    }

    private fun answer(code: Int, data: Intent?) {
        if (!answered) {
            answered = true
            try {
                if (code == RESULT_OK && data != null) {
                    startForegroundService(
                        Intent(this, CaptureService::class.java)
                            .setAction(CaptureService.ACTION_START)
                            .putExtra(CaptureService.EXTRA_CODE, code)
                            .putExtra(CaptureService.EXTRA_DATA, data),
                    )
                } else {
                    startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_DENIED))
                }
            } catch (_: Throwable) {
            }
        }
        close()
    }

    private fun close() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        // Closed without an answer.
        if (!answered && !isChangingConfigurations) {
            answered = true
            try {
                startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_DENIED))
            } catch (_: Throwable) {
            }
        }
        super.onDestroy()
    }
}
