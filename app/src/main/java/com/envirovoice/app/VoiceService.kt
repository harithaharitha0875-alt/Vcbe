package com.envirovoice.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import androidx.webkit.WebViewAssetLoader

class VoiceService : Service() {
    private var webView: WebView? = null
    private var activeSlot = 0
    private var muted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        when (intent?.action) {
            ACTION_JOIN -> {
                activeSlot = intent.getIntExtra(EXTRA_SLOT, 0)
                muted = false
                startMicrophoneForeground()
                openSlot(activeSlot)
            }
            ACTION_MUTE -> setMuted(true)
            ACTION_UNMUTE -> setMuted(false)
            ACTION_DISCONNECT -> disconnect()
            else -> {
                postStandby()
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun startMicrophoneForeground() {
        val notification = connectedNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun openSlot(slot: Int) {
        if (slot !in 1..3) {
            disconnect()
            return
        }
        val prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        val label = prefs.getString("slot${slot}_label", "").orEmpty().ifBlank { "Slot $slot" }
        val url = prefs.getString("slot${slot}_url", "").orEmpty()
        val player = prefs.getString("slot${slot}_player", "").orEmpty()
        if (url.isBlank()) {
            disconnect()
            return
        }
        updateConnected(label)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        webView?.destroy()
        webView = WebView(this@VoiceService).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    loader.shouldInterceptRequest(request.url)

                override fun onPageFinished(view: WebView, url: String) {
                    val jsonUrl = org.json.JSONObject.quote(url)
                    val jsonPlayer = org.json.JSONObject.quote(player)
                    view.evaluateJavascript(
                        """
                        (function(){
                          const connect=function(){
                            if(!window.enviroVoiceConnect){setTimeout(connect,250);return;}
                            window.enviroVoiceConnect($jsonUrl,$jsonPlayer);
                          };
                          connect();
                        })();
                        """.trimIndent(),
                        null
                    )
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    val audio = request.resources.filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
                    if (request.origin.scheme == "https" &&
                        request.origin.host == "appassets.androidplatform.net" &&
                        audio.isNotEmpty() &&
                        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) request.grant(audio.toTypedArray()) else request.deny()
                }
            }
            loadUrl("https://appassets.androidplatform.net/assets/index.html")
        }
    }

    private fun setMuted(value: Boolean) {
        muted = value
        webView?.evaluateJavascript(
            "if(window.enviroVoiceSetMuted){window.enviroVoiceSetMuted($value)}",
            null
        )
        val label = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
            .getString("slot${activeSlot}_label", "").orEmpty().ifBlank { "Slot $activeSlot" }
        updateConnected(label)
    }

    private fun updateConnected(label: String) {
        val title = if (muted) "Connected: $label (Muted)" else "Connected: $label (Mic On)"
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("EnviroVoice")
            .setContentText(title)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .addAction(
                android.R.drawable.ic_lock_silent_mode,
                if (muted) "Unmute" else "Mute",
                servicePendingIntent(if (muted) ACTION_UNMUTE else ACTION_MUTE)
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Disconnect",
                servicePendingIntent(ACTION_DISCONNECT)
            )
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
    }

    private fun connectedNotification(): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
        .setContentTitle("EnviroVoice")
        .setContentText("Connecting microphone…")
        .setOngoing(true)
        .setSilent(true)
        .build()

    private fun disconnect() {
        webView?.evaluateJavascript("document.getElementById('exitBtn')?.click()", null)
        webView?.stopLoading()
        webView?.destroy()
        webView = null
        activeSlot = 0
        stopForeground(STOP_FOREGROUND_REMOVE)
        postStandby()
        stopSelf()
    }

    private fun postStandby() {
        val prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("EnviroVoice Ready")
            .setContentText("Tap a server to join")
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
        for (slot in 1..3) {
            if (prefs.getString("slot${slot}_url", "").orEmpty().isNotBlank()) {
                val label = prefs.getString("slot${slot}_label", "").orEmpty().ifBlank { "Slot $slot" }
                builder.addAction(
                    android.R.drawable.ic_media_play,
                    "Join: $label",
                    servicePendingIntent(ACTION_JOIN, slot)
                )
            }
        }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
    }

    private fun servicePendingIntent(action: String, slot: Int = 0): PendingIntent {
        val intent = Intent(this, VoiceService::class.java).setAction(action).putExtra(EXTRA_SLOT, slot)
        return PendingIntent.getForegroundService(
            this,
            action.hashCode() + slot,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "EnviroVoice", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Silent controls for EnviroVoice"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    companion object {
        const val PREFERENCES = "envirovoice_slots"
        private const val CHANNEL_ID = "envirovoice_controls"
        private const val NOTIFICATION_ID = 8701
        private const val EXTRA_SLOT = "slot"
        private const val ACTION_JOIN = "com.envirovoice.app.JOIN"
        private const val ACTION_MUTE = "com.envirovoice.app.MUTE"
        private const val ACTION_UNMUTE = "com.envirovoice.app.UNMUTE"
        private const val ACTION_DISCONNECT = "com.envirovoice.app.DISCONNECT"
        private const val ACTION_STANDBY = "com.envirovoice.app.STANDBY"

        fun showStandby(context: Context) {
            context.startService(Intent(context, VoiceService::class.java).setAction(ACTION_STANDBY))
        }

        fun joinActionForTile(context: Context) = Intent(context, VoiceService::class.java).setAction(ACTION_STANDBY)
    }
}
