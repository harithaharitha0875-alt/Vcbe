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
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import androidx.webkit.WebViewAssetLoader

class VoiceService : Service() {
    private var webView: WebView? = null
    private var activeSlot = 0
    private var muted = false
    private var connected = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        restorePersistedState()
        when (intent?.action) {
            ACTION_JOIN -> {
                activeSlot = intent.getIntExtra(EXTRA_SLOT, 0)
                muted = false
                openSlot(activeSlot)
            }
            ACTION_MUTE -> setMuted(true)
            ACTION_UNMUTE -> setMuted(false)
            ACTION_DISCONNECT -> disconnect()
            ACTION_RESTORE_NOTIFICATION, ACTION_STANDBY -> {
                if (connected) {
                    startMicrophoneForeground()
                    updateConnected()
                } else {
                    postStandby()
                    stopSelf(startId)
                }
            }
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun restorePersistedState() {
        val prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        connected = prefs.getBoolean(KEY_CONNECTED, false)
        activeSlot = prefs.getInt(KEY_ACTIVE_SLOT, 0)
        muted = prefs.getBoolean(KEY_MUTED, false)
    }

    private fun persistState() {
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putBoolean(KEY_CONNECTED, connected)
            .putInt(KEY_ACTIVE_SLOT, activeSlot)
            .putBoolean(KEY_MUTED, muted)
            .apply()
        syncTile(this)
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
        val url = prefs.getString("slot${slot}_url", "").orEmpty()
        val player = prefs.getString("slot${slot}_player", "").orEmpty()
        if (url.isBlank()) {
            disconnect()
            return
        }
        connected = true
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putString(KEY_PLAYERS, "[]")
            .putBoolean(KEY_GAME_CONNECTED, false)
            .apply()
        persistState()
        startMicrophoneForeground()
        updateConnected()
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
            addJavascriptInterface(VoiceStatusBridge(), "EnviroVoiceAndroid")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (request.url.scheme == "https" && request.url.host == "appassets.androidplatform.net") return false
                    if (request.url.scheme == "minecraft") {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (error: android.content.ActivityNotFoundException) {
                            android.util.Log.w(TAG, "No Minecraft app can open the server link", error)
                        }
                    }
                    return true
                }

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
        if (!connected) return
        muted = value
        persistState()
        webView?.evaluateJavascript(
            "if(window.enviroVoiceSetMuted){window.enviroVoiceSetMuted($value)}",
            null
        )
        updateConnected()
    }

    private fun updateConnected() {
        val prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        val label = prefs.getString("slot${activeSlot}_label", "").orEmpty().ifBlank { "Slot $activeSlot" }
        val url = prefs.getString("slot${activeSlot}_url", "").orEmpty()
        val status = if (muted) "Muted" else "Mic On"
        val title = "Slot $activeSlot: $label ($status)"
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("EnviroVoice")
            .setContentText(title)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$title\nServer: $url"))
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
        connected = false
        activeSlot = 0
        muted = false
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putString(KEY_PLAYERS, "[]")
            .putBoolean(KEY_GAME_CONNECTED, false)
            .apply()
        persistState()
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
        syncTile(this)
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

    private inner class VoiceStatusBridge {
        @JavascriptInterface
        fun updateGameStatus(isInGame: Boolean) {
            getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
                .putBoolean(KEY_GAME_CONNECTED, isInGame)
                .apply()
        }

        @JavascriptInterface
        fun updatePlayers(playersJson: String) {
            if (playersJson.length > MAX_PLAYERS_JSON_LENGTH) return
            try {
                val players = org.json.JSONArray(playersJson)
                val normalized = org.json.JSONArray()
                for (index in 0 until players.length()) {
                    val player = players.optJSONObject(index) ?: continue
                    val name = player.optString("name").take(32)
                    if (name.isBlank()) continue
                    normalized.put(org.json.JSONObject()
                        .put("name", name)
                        .put("self", player.optBoolean("self"))
                        .put("volume", player.optDouble("volume", 0.0).coerceIn(0.0, 1.0))
                        .put("distance", player.optInt("distance", 0).coerceAtLeast(0)))
                    if (normalized.length() == MAX_PLAYERS) break
                }
                getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
                    .putString(KEY_PLAYERS, normalized.toString())
                    .apply()
            } catch (error: org.json.JSONException) {
                android.util.Log.w(TAG, "Ignoring malformed participant update", error)
            }
        }
    }

    companion object {
        const val PREFERENCES = "envirovoice_slots"
        const val KEY_CONNECTED = "voice_connected"
        const val KEY_ACTIVE_SLOT = "voice_active_slot"
        const val KEY_MUTED = "voice_muted"
        const val KEY_PLAYERS = "voice_players"
        const val KEY_GAME_CONNECTED = "game_connected"
        private const val MAX_PLAYERS = 100
        private const val MAX_PLAYERS_JSON_LENGTH = 16_384
        private const val TAG = "EnviroVoice"
        private const val CHANNEL_ID = "envirovoice_controls"
        private const val NOTIFICATION_ID = 8701
        private const val EXTRA_SLOT = "slot"
        private const val ACTION_JOIN = "com.envirovoice.app.JOIN"
        private const val ACTION_MUTE = "com.envirovoice.app.MUTE"
        private const val ACTION_UNMUTE = "com.envirovoice.app.UNMUTE"
        private const val ACTION_DISCONNECT = "com.envirovoice.app.DISCONNECT"
        private const val ACTION_STANDBY = "com.envirovoice.app.STANDBY"
        const val ACTION_RESTORE_NOTIFICATION = "com.envirovoice.app.RESTORE_NOTIFICATION"

        fun showStandby(context: Context) {
            restoreNotification(context)
        }

        fun restoreNotification(context: Context) {
            context.startService(
                Intent(context, VoiceService::class.java).setAction(ACTION_RESTORE_NOTIFICATION)
            )
        }

        fun joinSlot(context: Context, slot: Int) {
            androidx.core.content.ContextCompat.startForegroundService(
                context,
                Intent(context, VoiceService::class.java)
                    .setAction(ACTION_JOIN)
                    .putExtra(EXTRA_SLOT, slot)
            )
        }

        fun isConnected(context: Context): Boolean =
            context.getSharedPreferences(PREFERENCES, MODE_PRIVATE).getBoolean(KEY_CONNECTED, false)

        private fun syncTile(context: Context) {
            android.service.quicksettings.TileService.requestListeningState(
                context,
                android.content.ComponentName(context, EnviroVoiceTileService::class.java)
            )
        }
    }
}
