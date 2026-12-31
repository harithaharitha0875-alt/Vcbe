package com.envirovoice.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : android.app.Activity() {
    private val fields = mutableListOf<SlotFields>()
    private val slotCards = mutableListOf<ViewGroup>()
    private val slotButtons = mutableListOf<Button>()
    private lateinit var cardHost: FrameLayout
    private lateinit var connectionStatus: TextView
    private lateinit var joinButton: Button
    private lateinit var muteButton: Button
    private lateinit var disconnectButton: Button
    private lateinit var playerList: LinearLayout
    private lateinit var playerCount: TextView
    private lateinit var microphoneSelector: Spinner
    private lateinit var outputSelector: Spinner
    private var logoView: WebView? = null
    private var renderedPlayersJson = ""
    private var renderedAudioInputsJson = ""
    private var renderedOutputChoices = ""
    private val avatarCache = mutableMapOf<String, Bitmap>()
    private val avatarExecutor = Executors.newSingleThreadExecutor()
    private var selectedSlot = 1
    private var darkMode = true
    private val preferences by lazy { getSharedPreferences(VoiceService.PREFERENCES, MODE_PRIVATE) }
    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusRefresh = object : Runnable {
        override fun run() {
            if (::connectionStatus.isInitialized) refreshConnectionInfo()
            statusHandler.postDelayed(this, 1000)
        }
    }

    private val backgroundColor get() = if (darkMode) Color.rgb(15, 23, 42) else Color.rgb(240, 244, 248)
    private val cardColor get() = if (darkMode) Color.rgb(30, 30, 46) else Color.WHITE
    private val textColor get() = if (darkMode) Color.WHITE else Color.rgb(30, 41, 59)
    private val mutedColor get() = if (darkMode) Color.rgb(148, 163, 184) else Color.rgb(100, 116, 139)
    private val accentColor get() = if (darkMode) Color.rgb(174, 138, 193) else Color.rgb(87, 105, 204)
    private val minecraftFont by lazy { Typeface.createFromAsset(assets, "fonts/1_Minecraft-Regular.otf") }
    private val minecraftTitleFont by lazy { Typeface.createFromAsset(assets, "fonts/MinecraftTen-VGORe.ttf") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        darkMode = preferences.getBoolean(KEY_DARK_MODE, true)
        selectedSlot = preferences.getInt(KEY_SELECTED_SLOT, 1).coerceIn(1, 3)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (darkMode) 0 else
            android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        buildScreen()
    }

    private fun buildScreen() {
        fields.clear()
        slotCards.clear()
        slotButtons.clear()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 12.dp, 20.dp, 24.dp)
            setBackgroundColor(backgroundColor)
        }

        val topRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        val logo = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            settings.javaScriptEnabled = false
            webViewClient = WebViewClient()
            loadDataWithBaseURL(
                "file:///android_asset/",
                "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><style>html,body{width:100%;height:100%;margin:0}body{display:flex;align-items:center;justify-content:center;background:transparent;overflow:hidden}img{width:100%;height:100%;object-fit:contain}</style></head><body><img src='img/envirovoice-logo.svg' alt='EnviroVoice'></body></html>",
                "text/html",
                "UTF-8",
                null
            )
        }
        logoView = logo
        val logoPlate = FrameLayout(this).apply {
            background = rounded(cardColor, 12)
            setPadding(8.dp, 4.dp, 8.dp, 4.dp)
            addView(logo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        topRow.addView(logoPlate, LinearLayout.LayoutParams(0, 74.dp, 1f).apply {
            marginEnd = 10.dp
        })
        topRow.addView(actionButton(if (darkMode) "☀" else "☾") {
            saveSlotFields()
            preferences.edit().putBoolean(KEY_DARK_MODE, !darkMode).apply()
            recreate()
        }.apply {
            textSize = 20f
            minWidth = 48.dp
            setPadding(8.dp, 4.dp, 8.dp, 4.dp)
        }, LinearLayout.LayoutParams(48.dp, 48.dp))
        page.addView(topRow)
        page.addView(TextView(this).apply {
            text = "VOICE CHAT · SERVER SETUP"
            textSize = 12f
            typeface = minecraftFont
            setTextColor(mutedColor)
            setPadding(4.dp, 0, 0, 20.dp)
        })

        val connectionCard = card()
        connectionCard.addView(title("VOICE STATUS"))
        connectionStatus = TextView(this).apply {
            textSize = 13f
            typeface = minecraftFont
            setPadding(12.dp, 12.dp, 12.dp, 12.dp)
        }
        connectionCard.addView(connectionStatus)
        val voiceControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        joinButton = actionButton("JOIN") {
            val currentState = preferences.getString(VoiceService.KEY_CONNECTION_STATE, VoiceService.STATE_DISCONNECTED)
            joinSlot(if (currentState == VoiceService.STATE_FAILED) {
                preferences.getInt(VoiceService.KEY_ACTIVE_SLOT, selectedSlot)
            } else selectedSlot)
        }
        muteButton = actionButton("MUTE") { VoiceService.toggleMute(this@MainActivity) }
        disconnectButton = actionButton("DISCONNECT") { VoiceService.disconnectVoice(this@MainActivity) }
        listOf(joinButton, muteButton, disconnectButton).forEachIndexed { index, button ->
            button.textSize = 10f
            button.setPadding(2.dp, 6.dp, 2.dp, 6.dp)
            voiceControls.addView(button, LinearLayout.LayoutParams(0, 48.dp, 1f).apply {
                if (index < 2) marginEnd = 6.dp
            })
        }
        connectionCard.addView(voiceControls)

        connectionCard.addView(fieldLabel("Microphone"))
        microphoneSelector = Spinner(this)
        connectionCard.addView(microphoneSelector, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 48.dp
        ).apply { bottomMargin = 10.dp })
        microphoneSelector.onItemSelectedListener = spinnerSelection { position ->
            val inputs = readAudioInputs()
            val input = inputs.getOrNull(position) ?: return@spinnerSelection
            if (preferences.getString(KEY_SELECTED_AUDIO_INPUT, "").orEmpty() != input.first) {
                preferences.edit().putString(KEY_SELECTED_AUDIO_INPUT, input.first).apply()
                if (preferences.getBoolean(VoiceService.KEY_CONNECTED, false)) {
                    VoiceService.selectMicrophone(this, input.first)
                }
            }
        }

        connectionCard.addView(fieldLabel("Audio output"))
        outputSelector = Spinner(this)
        connectionCard.addView(outputSelector, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 48.dp
        ).apply { bottomMargin = 10.dp })
        outputSelector.onItemSelectedListener = spinnerSelection { position ->
            val outputs = availableOutputs()
            val selected = outputs.getOrNull(position) ?: return@spinnerSelection
            if (preferences.getString(VoiceService.KEY_AUDIO_OUTPUT, VoiceService.OUTPUT_AUTO) != selected.id) {
                preferences.edit().putString(VoiceService.KEY_AUDIO_OUTPUT, selected.id).apply()
                if (preferences.getBoolean(VoiceService.KEY_CONNECTED, false)) {
                    VoiceService.selectOutput(this, selected.id)
                }
            }
        }

        playerCount = body("Participants (0)").apply {
            typeface = minecraftFont
            setTextColor(textColor)
            setPadding(0, 10.dp, 0, 6.dp)
        }
        connectionCard.addView(playerCount)
        playerList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8.dp, 0, 0)
        }
        connectionCard.addView(playerList)
        page.addView(connectionCard, cardParams(bottom = 14))
        refreshConnectionInfo()

        val intro = card()
        intro.addView(title("Your servers"))
        intro.addView(body("Choose a slot, add its voice link and Minecraft name. Your mic stays off until you join."))
        page.addView(intro, cardParams(bottom = 14))

        val permissionCard = card()
        permissionCard.addView(title("Permissions"))
        permissionCard.addView(body("Allow these once to enable voice chat and its notification controls.").apply {
            setPadding(0, 0, 0, 12.dp)
        })
        permissionCard.addView(actionButton("🎙  Grant Microphone Permission") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            } else {
                Toast.makeText(this, "Microphone permission is already allowed.", Toast.LENGTH_SHORT).show()
            }
        })
        permissionCard.addView(actionButton("◉  Grant Notification Permission") {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            } else {
                Toast.makeText(this, "Notifications are ready.", Toast.LENGTH_SHORT).show()
            }
        })
        page.addView(permissionCard, cardParams(bottom = 14))

        repeat(3) { index ->
            val slot = index + 1
            val label = input("Slot label (up to 12 characters)", preferences.getString("slot${slot}_label", "").orEmpty())
            label.filters = arrayOf(android.text.InputFilter.LengthFilter(12))
            val link = input("Voice channel URL", preferences.getString("slot${slot}_url", "").orEmpty())
            link.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            val player = input("Minecraft player name", preferences.getString("slot${slot}_player", "").orEmpty())
            val slotCard = card()
            slotCard.addView(title("SERVER SLOT 0$slot"))
            slotCard.addView(body(if (preferences.getString("slot${slot}_url", "").orEmpty().isBlank()) {
                "Not configured · Add a voice channel link"
            } else {
                "Ready · This slot is available in your notification"
            }).apply {
                setPadding(0, 0, 0, 14.dp)
            })
            slotCard.addView(fieldLabel("Slot label"))
            slotCard.addView(label)
            slotCard.addView(fieldLabel("Voice channel URL"))
            slotCard.addView(link)
            slotCard.addView(fieldLabel("Minecraft player name"))
            slotCard.addView(player)
            slotCard.addView(actionButton("JOIN SLOT 0$slot") { joinSlot(slot) })
            slotCards.add(slotCard)
            fields.add(SlotFields(label, link, player))
        }

        val selector = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        repeat(3) { index ->
            val slot = index + 1
            val button = actionButton("SLOT 0$slot") {
                selectedSlot = slot
                preferences.edit().putInt(KEY_SELECTED_SLOT, slot).apply()
                showSelectedCard()
            }.apply {
                textSize = 12f
                setPadding(4.dp, 10.dp, 4.dp, 10.dp)
            }
            slotButtons.add(button)
            selector.addView(button, LinearLayout.LayoutParams(0, 48.dp, 1f).apply {
                marginEnd = if (slot < 3) 8.dp else 0
            })
        }
        page.addView(selector, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = 10.dp
        })
        cardHost = FrameLayout(this)
        page.addView(cardHost)
        showSelectedCard()

        val save = actionButton("SAVE & ENABLE NOTIFICATION") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Tap Grant Microphone Permission first.", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                Toast.makeText(this, "Tap Grant Notification Permission first.", Toast.LENGTH_LONG).show()
                return@actionButton
            }
            saveSlotFields()
            VoiceService.restoreNotification(this)
            Toast.makeText(this, "Saved. EnviroVoice is ready in your notifications.", Toast.LENGTH_LONG).show()
        }
        save.textSize = 13f
        save.setPadding(12.dp, 16.dp, 12.dp, 16.dp)
        page.addView(save, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = 14.dp
            bottomMargin = 10.dp
        })
        page.addView(body("Join, mute or disconnect anytime from the EnviroVoice notification.").apply {
            gravity = Gravity.CENTER
            setPadding(8.dp, 8.dp, 8.dp, 0)
        })

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(page)
        }
        setContentView(scroll)
    }

    private fun input(hintText: String, value: String) = EditText(this).apply {
        hint = hintText
        setText(value)
        setTextColor(textColor)
        setHintTextColor(mutedColor)
        setSingleLine(true)
        textSize = 14f
        setPadding(14.dp, 13.dp, 14.dp, 13.dp)
        background = rounded(if (darkMode) Color.rgb(15, 23, 42) else Color.rgb(240, 244, 248), 10, borderColor = mutedColor, borderWidth = 1)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = 12.dp
        }
    }

    private fun actionButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        typeface = minecraftFont
        textSize = 12f
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = pixelButtonBackground()
        stateListAnimator = null
        minHeight = 48.dp
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = 8.dp
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(16.dp, 16.dp, 16.dp, 8.dp)
        background = rounded(cardColor, 16, borderColor = if (darkMode) Color.rgb(51, 65, 85) else Color.rgb(220, 226, 234), borderWidth = 1)
    }

    private fun title(value: String) = TextView(this).apply {
        text = value
        textSize = 18f
        typeface = minecraftTitleFont
        setTextColor(accentColor)
        setPadding(0, 0, 0, 8.dp)
    }

    private fun body(value: String) = TextView(this).apply {
        text = value
        textSize = 13f
        setTextColor(mutedColor)
    }

    private fun fieldLabel(value: String) = TextView(this).apply {
        text = value
        textSize = 12f
        typeface = minecraftFont
        setTextColor(textColor)
        setPadding(2.dp, 0, 0, 4.dp)
    }

    private fun showSelectedCard() {
        cardHost.removeAllViews()
        cardHost.addView(slotCards[selectedSlot - 1])
        slotButtons.forEachIndexed { index, button ->
            button.alpha = if (index + 1 == selectedSlot) 1f else 0.58f
        }
    }

    private fun refreshConnectionInfo() {
        val isActive = preferences.getBoolean(VoiceService.KEY_CONNECTED, false)
        val state = preferences.getString(
            VoiceService.KEY_CONNECTION_STATE,
            if (isActive) VoiceService.STATE_CONNECTED else VoiceService.STATE_DISCONNECTED
        ).orEmpty()
        val isMuted = preferences.getBoolean(VoiceService.KEY_MUTED, false)
        val activeSlot = preferences.getInt(VoiceService.KEY_ACTIVE_SLOT, 0)
        val playersJson = preferences.getString(VoiceService.KEY_PLAYERS, "[]").orEmpty()
        val players = try {
            org.json.JSONArray(playersJson)
        } catch (error: org.json.JSONException) {
            android.util.Log.w(TAG, "Ignoring malformed saved player list", error)
            org.json.JSONArray()
        }
        val label = preferences.getString("slot${activeSlot}_label", "").orEmpty().ifBlank { "Slot $activeSlot" }
        val error = preferences.getString(VoiceService.KEY_CONNECTION_ERROR, "").orEmpty()
        val color: Int
        connectionStatus.text = when (state) {
            VoiceService.STATE_CONNECTING -> {
                color = Color.rgb(59, 130, 246)
                "Connecting to voice server..."
            }
            VoiceService.STATE_CONNECTED -> {
                color = Color.rgb(34, 197, 94)
                "Connected to $label • ${players.length()} players online"
            }
            VoiceService.STATE_FAILED -> {
                color = Color.rgb(239, 68, 68)
                "Connection failed: ${error.ifBlank { "Voice server unavailable" }}"
            }
            else -> {
                color = Color.rgb(245, 158, 11)
                "Not connected"
            }
        }
        connectionStatus.setTextColor(color)
        connectionStatus.background = rounded(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 32), 10, borderColor = color, borderWidth = 1)

        joinButton.text = if (state == VoiceService.STATE_FAILED) "RETRY" else "JOIN"
        joinButton.isEnabled = !isActive || state == VoiceService.STATE_FAILED
        muteButton.text = if (isMuted) "UNMUTE" else "MUTE"
        muteButton.isEnabled = state == VoiceService.STATE_CONNECTED
        disconnectButton.isEnabled = isActive
        playerCount.text = "Participants (${if (state == VoiceService.STATE_CONNECTED) players.length() else 0})"
        if (playersJson != renderedPlayersJson) {
            renderedPlayersJson = playersJson
            renderParticipants(players)
        }
        val audioInputsJson = preferences.getString(VoiceService.KEY_AUDIO_INPUTS, "[]").orEmpty()
        if (audioInputsJson != renderedAudioInputsJson) {
            renderedAudioInputsJson = audioInputsJson
            updateMicrophoneChoices()
        }
        updateOutputChoices()
    }

    private fun renderParticipants(players: org.json.JSONArray) {
        playerList.removeAllViews()
        if (players.length() == 0) {
            playerList.addView(body("Players and voice activity appear here when connected."))
            return
        }
        for (index in 0 until players.length()) {
            val player = players.optJSONObject(index) ?: continue
            val name = player.optString("name", "").take(32)
            if (name.isBlank()) continue
            val self = player.optBoolean("self", false)
            val speaking = player.optBoolean("speaking", false)
            val muted = player.optBoolean("muted", false)
            val filter = when (player.optString("filter", "normal").lowercase()) {
                "", "none", "normal" -> "Normal"
                else -> player.optString("filter").replaceFirstChar { it.uppercase() }
            }
            val distance = player.optInt("distance", 0).coerceAtLeast(0)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(10.dp, 8.dp, 10.dp, 8.dp)
                background = rounded(if (darkMode) Color.rgb(15, 23, 42) else Color.rgb(240, 244, 248), 10)
            }
            val avatar = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(42.dp, 42.dp).apply { marginEnd = 10.dp }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageDrawable(android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (darkMode) Color.rgb(51, 65, 85) else Color.rgb(220, 226, 234))
                    cornerRadius = 6.dp.toFloat()
                })
                tag = player.optString("skinUrl").take(512)
            }
            row.addView(avatar)
            loadAvatar(avatar, player.optString("skinUrl").take(512))
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val playerName = TextView(this).apply {
                text = "$name${if (self) " (You)" else " · ${distance}m"}"
                textSize = 13f
                setTextColor(textColor)
                typeface = minecraftFont
            }
            val metadata = TextView(this).apply {
                text = "$filter · ${if (muted) "Muted" else "Unmuted"}"
                textSize = 11f
                setTextColor(mutedColor)
            }
            details.addView(playerName)
            details.addView(metadata)
            row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = if (speaking) "●" else "○"
                textSize = 18f
                setTextColor(if (speaking) Color.rgb(34, 197, 94) else mutedColor)
                contentDescription = if (speaking) "Speaking" else "Not speaking"
            })
            playerList.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 6.dp })
        }
    }

    private fun loadAvatar(view: ImageView, imageUrl: String) {
        if (!imageUrl.startsWith("https://")) return
        synchronized(avatarCache) {
            avatarCache[imageUrl]?.let {
                view.setImageBitmap(it)
                return
            }
        }
        avatarExecutor.execute {
            val bitmap = try {
                val connection = URL(imageUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 4000
                connection.readTimeout = 4000
                connection.useCaches = true
                connection.inputStream.use { BitmapFactory.decodeStream(it) }.also { connection.disconnect() }
            } catch (error: Exception) {
                android.util.Log.w(TAG, "Unable to load player avatar", error)
                null
            }
            if (bitmap != null) {
                synchronized(avatarCache) { avatarCache[imageUrl] = bitmap }
                runOnUiThread {
                    if (view.tag == imageUrl) view.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun readAudioInputs(): List<Pair<String, String>> = try {
        val inputs = org.json.JSONArray(preferences.getString(VoiceService.KEY_AUDIO_INPUTS, "[]").orEmpty())
        (0 until inputs.length()).mapNotNull { index ->
            val item = inputs.optJSONObject(index) ?: return@mapNotNull null
            item.optString("id").takeIf { it.isNotBlank() }?.let { it to item.optString("label").ifBlank { "Microphone" } }
        }
    } catch (error: org.json.JSONException) {
        emptyList()
    }

    private fun updateMicrophoneChoices() {
        val inputs = readAudioInputs()
        val choices = if (inputs.isEmpty()) listOf("Microphone choices appear when connected") else inputs.map { it.second }
        microphoneSelector.adapter = spinnerAdapter(choices)
        val selected = preferences.getString(KEY_SELECTED_AUDIO_INPUT, "").orEmpty()
        val index = inputs.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        if (choices.isNotEmpty()) microphoneSelector.setSelection(index, false)
        microphoneSelector.isEnabled = inputs.isNotEmpty()
    }

    private fun updateOutputChoices() {
        val outputs = availableOutputs()
        val selected = preferences.getString(VoiceService.KEY_AUDIO_OUTPUT, VoiceService.OUTPUT_AUTO)
        val signature = outputs.joinToString("|") { "${it.id}:${it.label}" }
        if (signature != renderedOutputChoices) {
            renderedOutputChoices = signature
            outputSelector.adapter = spinnerAdapter(outputs.map { it.label })
        }
        val index = outputs.indexOfFirst { it.id == selected }.coerceAtLeast(0)
        outputSelector.setSelection(index, false)
    }

    private fun availableOutputs(): List<OutputChoice> {
        val result = mutableListOf(OutputChoice("Automatic", VoiceService.OUTPUT_AUTO))
        val audioManager = getSystemService(AudioManager::class.java)
        val devices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.availableCommunicationDevices
        } else {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        }
        if (devices.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }) {
            result.add(OutputChoice("Speakerphone", VoiceService.OUTPUT_SPEAKER))
        }
        if (devices.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }) {
            result.add(OutputChoice("Earpiece", VoiceService.OUTPUT_EARPIECE))
        }
        devices.filter {
            it.type in setOf(
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            ) || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }.forEach { device ->
            result.add(OutputChoice("Headset${device.productName.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}", "device:${device.id}"))
        }
        return result
    }

    private fun spinnerAdapter(labels: List<String>) = android.widget.ArrayAdapter(
        this, android.R.layout.simple_spinner_item, labels
    ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

    private fun spinnerSelection(onSelected: (Int) -> Unit) =
        object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: android.view.View?,
                position: Int,
                id: Long
            ) = onSelected(position)
        }

    private fun saveSlotFields() {
        val editor = preferences.edit()
        fields.forEachIndexed { index, slot ->
            val slotNumber = index + 1
            editor.putString("slot${slotNumber}_label", slot.label.text.toString().trim())
            editor.putString("slot${slotNumber}_url", slot.server.text.toString().trim())
            editor.putString("slot${slotNumber}_player", slot.player.text.toString().trim())
        }
        editor.apply()
    }

    private fun joinSlot(slot: Int) {
        if (slot !in 1..fields.size || fields[slot - 1].server.text.toString().isBlank()) {
            Toast.makeText(this, "Add a voice channel URL to this slot first.", Toast.LENGTH_LONG).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Tap Grant Microphone Permission first.", Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, "Tap Grant Notification Permission first.", Toast.LENGTH_LONG).show()
            return
        }
        saveSlotFields()
        VoiceService.joinSlot(this, slot)
    }

    private fun pixelButtonBackground(): android.graphics.drawable.LayerDrawable {
        val depthColor = if (darkMode) Color.rgb(112, 82, 132) else Color.rgb(69, 86, 182)
        val base = rounded(depthColor, 12)
        val face = rounded(accentColor, 12)
        return android.graphics.drawable.LayerDrawable(arrayOf(base, face)).apply {
            setLayerInset(1, 0, 0, 0, 4.dp)
        }
    }

    private fun cardParams(bottom: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = bottom.dp }

    private fun rounded(color: Int, radius: Int, borderColor: Int? = null, borderWidth: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.dp.toFloat()
            if (borderColor != null && borderWidth > 0) setStroke(borderWidth.dp, borderColor)
        }

    override fun onDestroy() {
        avatarExecutor.shutdown()
        logoView?.destroy()
        logoView = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        statusHandler.removeCallbacks(statusRefresh)
        statusHandler.post(statusRefresh)
    }

    override fun onPause() {
        statusHandler.removeCallbacks(statusRefresh)
        super.onPause()
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    private data class SlotFields(val label: EditText, val server: EditText, val player: EditText)
    private data class OutputChoice(val label: String, val id: String) {
        override fun toString(): String = label
    }

    companion object {
        private const val TAG = "EnviroVoice"
        private const val KEY_DARK_MODE = "ui_dark_mode"
        private const val KEY_SELECTED_SLOT = "selected_slot"
        private const val KEY_SELECTED_AUDIO_INPUT = "selected_audio_input"
        private const val REQUEST_MIC = 1
        private const val REQUEST_NOTIFICATIONS = 2
    }
}
