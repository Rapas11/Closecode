package com.closecode.device

import android.app.Notification
import com.closecode.device.ScreenshotController.Result
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Holds one MediaProjection across screenshot requests.
 *
 * Android asks for screen-capture consent per projection, not per frame. Keeping the
 * projection, virtual display and reader alive in a foreground service means the first
 * screenshot asks once and the rest of the session is silent. Android 11+ usually takes
 * the accessibility path instead, so this service is the fallback for older phones or a
 * device with accessibility disabled.
 */
class ScreenshotService : Service() {

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var width = 0
    private var height = 0
    private val lock = Mutex()
    private var pending: CompletableDeferred<Result>? = null
    private var pendingOutput: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSession()
            ACTION_START -> startSession(intent)
            ACTION_CAPTURE -> captureNow(intent)
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startSession(intent: Intent) {
        if (reader != null) {
            captureNow(intent)
            return
        }
        // Started with startForegroundService, so claim the notification before any early
        // return; otherwise Android 12+ kills the service for never going foreground.
        startForeground(NOTIFICATION_ID, notification())
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (data == null) {
            failFirst(intent, "Screen capture data is missing.")
            return
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        width = metrics.widthPixels.coerceAtLeast(1)
        height = metrics.heightPixels.coerceAtLeast(1)
        val density = metrics.densityDpi
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val mediaProjection = runCatching {
            manager?.getMediaProjection(resultCode, data)
        }.getOrNull()
        if (mediaProjection == null) {
            failFirst(intent, "Android did not return a screen-capture session.")
            return
        }
        val imageReader = runCatching {
            ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        }.getOrNull()
        if (imageReader == null) {
            runCatching { mediaProjection.stop() }
            failFirst(intent, "The screen-capture buffer could not be created.")
            return
        }
        mediaProjection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                release()
                stopSelf()
            }
        }, Handler(Looper.getMainLooper()))
        val virtual = runCatching {
            mediaProjection.createVirtualDisplay(
                "closecode-screenshot",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.surface,
                null,
                null,
            )
        }.getOrNull()
        if (virtual == null) {
            runCatching { imageReader.close() }
            runCatching { mediaProjection.stop() }
            failFirst(intent, "The screen-capture display could not be created.")
            return
        }
        projection = mediaProjection
        reader = imageReader
        display = virtual
        instance = this
        imageReader.setOnImageAvailableListener({ source -> onFrame(source) }, Handler(Looper.getMainLooper()))
        // The consent activity handed us the first request; answer it once the display is live.
        val firstOutput = intent.getStringExtra(EXTRA_OUTPUT)?.let(::File)
        if (firstOutput != null) {
            val requestId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()
            Thread {
                val result = runBlockingCapture(firstOutput) ?: Result(false, "The screen did not produce a frame.")
                if (requestId.isNotBlank()) ScreenshotController.complete(requestId, result)
            }.start()
        }
    }

    private fun captureNow(intent: Intent) {
        val output = intent.getStringExtra(EXTRA_OUTPUT)?.let(::File) ?: return
        val requestId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()
        Thread {
            val result = runBlockingCapture(output) ?: Result(false, "The screen did not produce a frame.")
            if (requestId.isNotBlank()) ScreenshotController.complete(requestId, result)
        }.start()
    }

    private fun failFirst(intent: Intent, message: String) {
        val requestId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()
        if (requestId.isNotBlank()) ScreenshotController.complete(requestId, Result(false, message))
        stopSelf()
    }

    private fun onFrame(source: ImageReader) {
        val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return
        val request = synchronized(this) {
            val current = pending
            val target = pendingOutput
            if (current == null || target == null) {
                image.close()
                return
            }
            pending = null
            pendingOutput = null
            current to target
        }
        val result = runCatching {
            save(image, request.second)
            Result(true, request.second.absolutePath)
        }.getOrElse { Result(false, "Could not save the screenshot: ${it.message ?: it.javaClass.simpleName}") }
        image.close()
        request.first.complete(result)
    }

    private fun save(image: Image, target: File) {
        val plane = image.planes.firstOrNull() ?: error("The captured frame has no pixels.")
        val pixelStride = plane.pixelStride
        if (pixelStride <= 0) error("The captured frame has an invalid pixel stride.")
        val rowPadding = plane.rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        val bitmap = if (paddedWidth == image.width) {
            padded
        } else {
            Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        }
        try {
            writeScreenshot(bitmap, target)
        } finally {
            if (bitmap !== padded) bitmap.recycle()
            padded.recycle()
        }
    }

    private suspend fun captureInternal(output: File): Result = lock.withLock {
        if (reader == null) return@withLock Result(false, "The screen-capture session is not running.")
        val answer = CompletableDeferred<Result>()
        synchronized(this) {
            pending = answer
            pendingOutput = output
        }
        runCatching {
            withTimeout(5_000) { answer.await() }
        }.getOrElse {
            synchronized(this) {
                pending = null
                pendingOutput = null
            }
            Result(false, "Timed out waiting for the screen to produce a frame.")
        }
    }

    /**
     * A blocking bridge used from the service's worker thread. The first request is answered
     * through [captureInternal] from a coroutine; this helper keeps that call out of the main
     * thread without making the service own a scope.
     */
    private fun runBlockingCapture(output: File): Result? {
        if (reader == null) return null
        return kotlinx.coroutines.runBlocking { captureInternal(output) }
    }

    private fun stopSession() {
        release()
        stopSelf()
    }

    private fun release() {
        if (instance === this) instance = null
        runCatching { display?.release() }
        display = null
        runCatching { reader?.close() }
        reader = null
        val stopping = projection
        projection = null
        // Stopping fires MediaProjection.Callback.onStop synchronously on some versions;
        // clearing the field first keeps that callback from re-entering this method.
        runCatching { stopping?.stop() }
        synchronized(this) {
            pending?.complete(Result(false, "The screen-capture session stopped."))
            pending = null
            pendingOutput = null
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    "Screenshots",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { description = "Keeps one screen-capture permission for screenshots." },
            )
        }
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, ScreenshotService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Screenshots ready")
            .setContentText("CloseCode keeps this permission for this session.")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .addAction(
                @Suppress("DEPRECATION")
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Stop",
                    stop,
                ).build(),
            )
            .build()
    }

    companion object {
        private const val CHANNEL = "closecode-screenshots"
        private const val NOTIFICATION_ID = 4302
        const val ACTION_START = "com.closecode.screenshots.START"
        const val ACTION_CAPTURE = "com.closecode.screenshots.CAPTURE"
        const val ACTION_STOP = "com.closecode.screenshots.STOP"
        const val EXTRA_RESULT_CODE = "com.closecode.screenshots.RESULT_CODE"
        const val EXTRA_RESULT_DATA = "com.closecode.screenshots.RESULT_DATA"
        const val EXTRA_OUTPUT = "com.closecode.screenshots.OUTPUT"
        const val EXTRA_REQUEST_ID = "com.closecode.screenshots.REQUEST_ID"

        @Volatile
        private var instance: ScreenshotService? = null

        /** Captures directly when the session is alive; null means "ask for consent instead". */
        suspend fun capture(output: File): ScreenshotController.Result? {
            val service = instance ?: return null
            if (service.reader == null) return null
            return service.captureInternal(output)
        }

        fun stop(context: Context) {
            runCatching { context.startService(Intent(context, ScreenshotService::class.java).setAction(ACTION_STOP)) }
        }
    }
}
