package com.closecode.overlay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.closecode.MainActivity

/**
 * A tiny OpenCode handle over other apps. Tapping "OC" opens the page; tapping the live button
 * asks MainActivity for picture-in-picture. The AI server keeps running in this process, so
 * the bubble is only a shortcut, never a second server or a second WebView.
 */
class OpenCodeFloatService : Service() {

    private lateinit var windowManager: WindowManager
    private var view: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(ID_NOTIFICATION, notification())
        windowManager = getSystemService(WindowManager::class.java)
        addBubble()
    }

    override fun onDestroy() {
        view?.let { runCatching { windowManager.removeView(it) } }
        view = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun addBubble() {
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded()
            elevation = dp(8).toFloat()
            setPadding(dp(10), 0, dp(6), 0)
            addView(
                TextView(this@OpenCodeFloatService).apply {
                    text = "OC"
                    setTextColor(Color.WHITE)
                    textSize = 12f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    setPadding(dp(4), 0, dp(8), 0)
                    setOnClickListener { open(enterPip = false) }
                },
            )
            addView(
                TextView(this@OpenCodeFloatService).apply {
                    text = "▣"
                    setTextColor(Color.WHITE)
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setPadding(dp(6), 0, dp(6), 0)
                    setOnClickListener { open(enterPip = true) }
                },
            )
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            dp(38),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            y = dp(120)
        }
        runCatching { windowManager.addView(bubble, params) }
            .onFailure { stopSelf() }
        view = bubble
    }

    private fun open(enterPip: Boolean) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_OPEN_CODE, true)
            .putExtra(MainActivity.EXTRA_ENTER_OPEN_CODE_PIP, enterPip)
        runCatching { startActivity(intent) }
        stopSelf()
    }

    private fun rounded(): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor("#1A1F2B"))
        cornerRadius = dp(19).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun createChannel() {
        runCatching {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    "OpenCode floating",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "The floating OpenCode handle over other apps."
                    setShowBadge(false)
                },
            )
        }
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentTitle("OpenCode is floating")
        .setContentText("Tap the handle to reopen it.")
        .setOngoing(true)
        .setContentIntent(openCloseCode())
        .build()

    private fun openCloseCode(): PendingIntent = PendingIntent.getActivity(
        this,
        9,
        Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_OPEN_CODE, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CHANNEL = "opencode_floating"
        private const val ID_NOTIFICATION = 72
        const val ACTION_STOP = "com.closecode.overlay.OPEN_CODE_STOP"

        fun allowed(context: Context): Boolean = Settings.canDrawOverlays(context)

        fun start(context: Context) {
            if (!allowed(context)) return
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, OpenCodeFloatService::class.java),
                )
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, OpenCodeFloatService::class.java))
            }
        }
    }
}
