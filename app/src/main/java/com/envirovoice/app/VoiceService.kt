package com.envirovoice.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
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
    private val connectionHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val connectionTimeout = Runnable {
        val prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        if (prefs.getString(KEY_CONNECTION_STATE, STATE_DISCONNECTED) == STATE_CONNECTING) {
            updateConnectionState(STATE_FAILED, "Timed out waiting for the voice server")
        }
    }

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
            ACTION_TOGGLE_MUTE -> setMuted(!muted)
            ACTION_DISCONNECT -> disconnect()
            ACTION_SELECT_MICROPHONE -> selectMicrophone(intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty())
            ACTION_SELECT_OUTPUT -> selectOutput(intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty())
            ACTION_RESTORE_NOTIFICATION, ACTION_STANDBY -> {
                if (connected) {
                    if (webView == null && activeSlot in 1..3) openSlot(activeSlot)
                    else {
                        startMicrophoneForeground()
                        updateActiveNotification()
                    }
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
        webView?.evaluateJavascript("document.getElementById('exitBtn')?.click()", null)
        webView?.stopLoading()
        webView?.destroy()
        webView = null
        connectionHandler.removeCallbacks(connectionTimeout)
        connected = true
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putString(KEY_PLAYERS, "[]")
            .putBoolean(KEY_GAME_CONNECTED, false)
            .putString(KEY_CONNECTION_STATE, STATE_CONNECTING)
            .putString(KEY_CONNECTION_ERROR, "")
            .apply()
        persistState()
        connectionHandler.postDelayed(connectionTimeout, CONNECTION_TIMEOUT_MS)
        startMicrophoneForeground()
        updateActiveNotification()
        val savedOutput = prefs.getString(KEY_AUDIO_OUTPUT, OUTPUT_AUTO).orEmpty()
        if (savedOutput != OUTPUT_AUTO) selectOutput(savedOutput)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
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
        if (!connected || getSharedPreferences(PREFERENCES, MODE_PRIVATE)
                .getString(KEY_CONNECTION_STATE, STATE_DISCONNECTED) != STATE_CONNECTED
        ) return
        muted = value
        persistState()
        webView?.evaluateJavascript(
            "if(window.enviroVoiceSetMuted){window.enviroVoiceSetMuted($value)}",
            null
        )
        updateActiveNotification()
    }

    private fun selectMicrophone(deviceId: String) {
        if (deviceId.isBlank()) return
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putString(KEY_SELECTED_AUDIO_INPUT, deviceId)
            .apply()
        val quotedId = org.json.JSONObject.quote(deviceId)
        webView?.evaluateJavascript(
            "if(window.enviroVoiceSelectMicrophone){window.enviroVoiceSelectMicrophone($quotedId)}",
            null
        )
    }

    private fun selectOutput(deviceId: String) {
        val audioManager = getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val device = audioManager.availableCommunicationDevices.firstOrNull {
                it.id.toString() == deviceId || outputDeviceKey(it) == deviceId
            }
            if (device == null && deviceId != OUTPUT_AUTO) return
            if (deviceId == OUTPUT_AUTO) audioManager.clearCommunicationDevice()
            else if (!audioManager.setCommunicationDevice(device!!)) {
                android.util.Log.w(TAG, "Unable to select audio output device: $deviceId")
                return
            }
        } else {
            audioManager.isSpeakerphoneOn = deviceId == OUTPUT_SPEAKER
        }
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putString(KEY_AUDIO_OUTPUT, deviceId)
            .apply()
    }

    private fun updateActiveNotification() {
        val prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        val label = prefs.getString("slot${activeSlot}_label", "").orEmpty().ifBlank { "Slot $activeSlot" }
        val url = prefs.getString("slot${activeSlot}_url", "").orEmpty()
        val status = if (muted) "Muted" else "Mic On"
        val state = prefs.getString(KEY_CONNECTION_STATE, STATE_CONNECTING)
        val error = prefs.getString(KEY_CONNECTION_ERROR, "").orEmpty()
        val title = when (state) {
            STATE_FAILED -> "Connection failed · $label"
            STATE_CONNECTING -> "Connecting · $label"
            else -> "Slot $activeSlot: $label ($status)"
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("EnviroVoice")
            .setContentText(title)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$title${if (error.isBlank()) "" else "\n$error"}\nServer: $url"))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
        if (state == STATE_FAILED) {
            builder.addAction(
                android.R.drawable.ic_media_play,
                "Retry",
                servicePendingIntent(ACTION_JOIN, activeSlot)
            )
        } else if (state == STATE_CONNECTED) {
            builder.addAction(
                android.R.drawable.ic_lock_silent_mode,
                if (muted) "Unmute" else "Mute",
                servicePendingIntent(if (muted) ACTION_UNMUTE else ACTION_MUTE)
            )
        }
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", servicePendingIntent(ACTION_DISCONNECT))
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
        connectionHandler.removeCallbacks(connectionTimeout)
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putString(KEY_CONNECTION_STATE, STATE_DISCONNECTED)
            .putString(KEY_CONNECTION_ERROR, "")
            .apply()
        webView?.evaluateJavascript("document.getElementById('exitBtn')?.click()", null)
        webView?.stopLoading()
        webView?.destroy()
        webView = null
        connected = false
        activeSlot = 0
        muted = false
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putString(KEY_PLAYERS, "[]")
            .putString(KEY_AUDIO_INPUTS, "[]")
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
        fun updateConnectionState(state: String, reason: String) {
            if (state !in setOf(STATE_CONNECTING, STATE_CONNECTED, STATE_FAILED, STATE_DISCONNECTED)) return
            this@VoiceService.updateConnectionState(state, reason.take(160))
        }

        @JavascriptInterface
        fun updateAudioInputs(inputsJson: String) {
            if (inputsJson.length > MAX_AUDIO_INPUTS_JSON_LENGTH) return
            try {
                val inputs = org.json.JSONArray(inputsJson)
                val normalized = org.json.JSONArray()
                for (index in 0 until inputs.length()) {
                    val item = inputs.optJSONObject(index) ?: continue
                    val id = item.optString("id").take(256)
                    val label = item.optString("label").take(80)
                    if (id.isBlank()) continue
                    normalized.put(org.json.JSONObject().put("id", id).put("label", label))
                    if (normalized.length() == MAX_AUDIO_INPUTS) break
                }
                getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
                    .putString(KEY_AUDIO_INPUTS, normalized.toString())
                    .apply()
            } catch (error: org.json.JSONException) {
                android.util.Log.w(TAG, "Ignoring malformed microphone list", error)
            }
        }

        @JavascriptInterface
        fun getSelectedMicrophone(): String =
            getSharedPreferences(PREFERENCES, MODE_PRIVATE)
                .getString(KEY_SELECTED_AUDIO_INPUT, "").orEmpty()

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
                        .put("distance", player.optInt("distance", 0).coerceAtLeast(0))
                        .put("skinUrl", player.optString("skinUrl").take(512))
                        .put("speaking", player.optBoolean("speaking", false))
                        .put("muted", player.optBoolean("muted", false))
                        .put("filter", player.optString("filter", "normal").take(24)))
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

    private fun updateConnectionState(state: String, reason: String) {
        val prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        if (prefs.getString(KEY_CONNECTION_STATE, STATE_DISCONNECTED) == STATE_DISCONNECTED &&
            state != STATE_DISCONNECTED
        ) return
        connectionHandler.removeCallbacks(connectionTimeout)
        prefs.edit()
            .putString(KEY_CONNECTION_STATE, state)
            .putString(KEY_CONNECTION_ERROR, if (state == STATE_FAILED) reason.ifBlank { "Voice server unavailable" } else "")
            .apply()
        syncTile(this)
        if (state == STATE_CONNECTED || state == STATE_FAILED) updateActiveNotification()
    }

    private fun outputDeviceKey(device: AudioDeviceInfo): String = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OUTPUT_SPEAKER
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> OUTPUT_EARPIECE
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "device:${device.id}"
        else -> "device:${device.id}"
    }

    companion object {
        const val PREFERENCES = "envirovoice_slots"
        const val KEY_CONNECTED = "voice_connected"
        const val KEY_ACTIVE_SLOT = "voice_active_slot"
        const val KEY_MUTED = "voice_muted"
        const val KEY_PLAYERS = "voice_players"
        const val KEY_GAME_CONNECTED = "game_connected"
        const val KEY_CONNECTION_STATE = "voice_connection_state"
        const val KEY_CONNECTION_ERROR = "voice_connection_error"
        const val KEY_AUDIO_INPUTS = "voice_audio_inputs"
        const val KEY_AUDIO_OUTPUT = "voice_audio_output"
        const val KEY_SELECTED_AUDIO_INPUT = "selected_audio_input"
        const val STATE_DISCONNECTED = "disconnected"
        const val STATE_CONNECTING = "connecting"
        const val STATE_CONNECTED = "connected"
        const val STATE_FAILED = "failed"
        const val OUTPUT_AUTO = "auto"
        const val OUTPUT_SPEAKER = "speaker"
        const val OUTPUT_EARPIECE = "earpiece"
        private const val MAX_PLAYERS = 100
        private const val MAX_PLAYERS_JSON_LENGTH = 16_384
        private const val MAX_AUDIO_INPUTS = 32
        private const val MAX_AUDIO_INPUTS_JSON_LENGTH = 8_192
        private const val CONNECTION_TIMEOUT_MS = 30_000L
        private const val TAG = "EnviroVoice"
        private const val CHANNEL_ID = "envirovoice_controls"
        private const val NOTIFICATION_ID = 8701
        private const val EXTRA_SLOT = "slot"
        private const val ACTION_JOIN = "com.envirovoice.app.JOIN"
        private const val ACTION_MUTE = "com.envirovoice.app.MUTE"
        private const val ACTION_UNMUTE = "com.envirovoice.app.UNMUTE"
        private const val ACTION_DISCONNECT = "com.envirovoice.app.DISCONNECT"
        private const val ACTION_TOGGLE_MUTE = "com.envirovoice.app.TOGGLE_MUTE"
        private const val ACTION_SELECT_MICROPHONE = "com.envirovoice.app.SELECT_MICROPHONE"
        private const val ACTION_SELECT_OUTPUT = "com.envirovoice.app.SELECT_OUTPUT"
        private const val ACTION_STANDBY = "com.envirovoice.app.STANDBY"
        private const val EXTRA_DEVICE_ID = "device_id"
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

        fun toggleMute(context: Context) {
            androidx.core.content.ContextCompat.startForegroundService(
                context, Intent(context, VoiceService::class.java).setAction(ACTION_TOGGLE_MUTE)
            )
        }

        fun disconnectVoice(context: Context) {
            androidx.core.content.ContextCompat.startForegroundService(
                context, Intent(context, VoiceService::class.java).setAction(ACTION_DISCONNECT)
            )
        }

        fun selectMicrophone(context: Context, deviceId: String) {
            context.startService(Intent(context, VoiceService::class.java)
                .setAction(ACTION_SELECT_MICROPHONE).putExtra(EXTRA_DEVICE_ID, deviceId))
        }

        fun selectOutput(context: Context, deviceId: String) {
            context.startService(Intent(context, VoiceService::class.java)
                .setAction(ACTION_SELECT_OUTPUT).putExtra(EXTRA_DEVICE_ID, deviceId))
        }

        fun isConnected(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFERENCES, MODE_PRIVATE)
            return prefs.getBoolean(KEY_CONNECTED, false) &&
                prefs.getString(KEY_CONNECTION_STATE, STATE_DISCONNECTED) == STATE_CONNECTED
        }

        private fun syncTile(context: Context) {
            android.service.quicksettings.TileService.requestListeningState(
                context,
                android.content.ComponentName(context, EnviroVoiceTileService::class.java)
            )
        }
    }
}
