package com.closecode.device

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File

/**
 * The one-time consent screen for screenshot fallback. It has no visible UI of its own;
 * Android's MediaProjection dialog is the UI. On approval it hands the projection to
 * [ScreenshotService], which keeps it for the rest of the session, so later screenshots
 * reuse the permission instead of asking again.
 */
class ScreenshotActivity : ComponentActivity() {

    private var completed = false
    private var output: File? = null
    private var requestId = ""

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) {
            finishWithError("Screen capture was cancelled.")
        } else {
            startService(result.resultCode, data)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_OUTPUT)
        requestId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()
        if (path.isNullOrBlank() || requestId.isBlank()) {
            finishWithError("No screenshot request was supplied.")
            return
        }
        output = File(path)
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (manager == null) {
            finishWithError("This Android version has no screen-capture service.")
            return
        }
        runCatching { consent.launch(manager.createScreenCaptureIntent()) }
            .onFailure {
                finishWithError(
                    "Android did not open the screen-capture permission dialog: " +
                        (it.message ?: it.javaClass.simpleName),
                )
            }
    }

    private fun startService(resultCode: Int, data: Intent) {
        val target = output
        if (target == null) {
            finishWithError("No screenshot path.")
            return
        }
        val service = Intent(this, ScreenshotService::class.java)
            .setAction(ScreenshotService.ACTION_START)
            .putExtra(ScreenshotService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(ScreenshotService.EXTRA_RESULT_DATA, data)
            .putExtra(ScreenshotService.EXTRA_OUTPUT, target.absolutePath)
            .putExtra(ScreenshotService.EXTRA_REQUEST_ID, requestId)
        val started = runCatching { startForegroundService(service) }.isSuccess
        if (started) {
            completed = true
            finish()
        } else {
            finishWithError("Could not start the screenshot service.")
        }
    }

    private fun finishWithError(message: String) {
        if (completed) return
        completed = true
        ScreenshotController.complete(requestId, ScreenshotController.Result(false, message))
        finish()
    }

    override fun onDestroy() {
        if (!completed && !isChangingConfigurations) {
            completed = true
            ScreenshotController.complete(
                requestId,
                ScreenshotController.Result(false, "The screenshot activity closed before capture."),
            )
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OUTPUT = "com.closecode.device.SCREENSHOT_OUTPUT"
        const val EXTRA_REQUEST_ID = "com.closecode.device.SCREENSHOT_REQUEST_ID"
    }
}
