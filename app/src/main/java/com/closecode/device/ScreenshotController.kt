package com.closecode.device

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * One screenshot request at a time.
 *
 * On Android 11+ the accessibility service takes the frame directly, so the user is not asked
 * for MediaProjection consent at all. Older Android, or a phone where accessibility is off,
 * falls back to MediaProjection: the activity asks once, the service keeps the projection alive,
 * and later captures reuse it.
 */
object ScreenshotController {

    data class Result(val ok: Boolean, val message: String)

    private val lock = Any()
    private var pending: CompletableDeferred<Result>? = null
    private var pendingId: String? = null

    suspend fun capture(context: Context, output: File): Result {
        val service = CloseCodeAccessibilityService.current()
        if (service != null) {
            val bitmap = service.screenshot()
            if (bitmap != null) {
                return runCatching {
                    writeScreenshot(bitmap, output)
                    Result(true, output.absolutePath)
                }.getOrElse { error ->
                    bitmap.recycle()
                    Result(false, "Could not save the screenshot: ${error.message ?: error.javaClass.simpleName}")
                }
            }
        }
        val fromService = ScreenshotService.capture(output)
        if (fromService != null) return fromService
        return captureWithProjection(context, output)
    }

    /** The consent flow used when no accessibility frame and no live projection are available. */
    private suspend fun captureWithProjection(context: Context, output: File): Result {
        val answer = CompletableDeferred<Result>()
        val requestId = UUID.randomUUID().toString()
        synchronized(lock) {
            if (pending != null) {
                return Result(false, "A screenshot is already waiting for permission.")
            }
            pending = answer
            pendingId = requestId
        }
        val intent = Intent(context, ScreenshotActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(ScreenshotActivity.EXTRA_OUTPUT, output.absolutePath)
            .putExtra(ScreenshotActivity.EXTRA_REQUEST_ID, requestId)
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (!started) {
            complete(requestId, Result(false, "Android did not open the screen-capture permission dialog."))
        }
        return try {
            withTimeout(120_000) { answer.await() }
        } catch (_: TimeoutCancellationException) {
            complete(requestId, Result(false, "The screen-capture request timed out."))
            answer.await()
        }
    }

    fun complete(requestId: String, result: Result) {
        synchronized(lock) {
            if (pendingId != requestId) return
            pending?.complete(result)
            pending = null
            pendingId = null
        }
    }
}

/** Encodes one frame as a PNG, in the private screenshot folder the bridge already owns. */
internal fun writeScreenshot(bitmap: Bitmap, target: File) {
    target.parentFile?.mkdirs()
    target.outputStream().buffered().use { stream ->
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
            "PNG encoding failed."
        }
    }
}
