package com.envirovoice.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : android.app.Activity() {
    private val fields = mutableListOf<SlotFields>()
    private val slotCards = mutableListOf<ViewGroup>()
    private val slotButtons = mutableListOf<Button>()
    private lateinit var cardHost: FrameLayout
    private lateinit var connectionStatus: TextView
    private lateinit var connectionDetail: TextView
    private lateinit var joinButton: Button
    private lateinit var muteButton: Button
    private lateinit var disconnectButton: Button
    private lateinit var permissionCard: LinearLayout
    private lateinit var playerList: LinearLayout
    private lateinit var playerCount: TextView
    private lateinit var microphoneSelector: Spinner
    private lateinit var outputSelector: Spinner
    private val slotErrors = mutableListOf<TextView>()
    private val slotStateLabels = mutableListOf<TextView>()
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
    private val cardColor get() = if (darkMode) Color.rgb(24, 30, 48) else Color.WHITE
    private val textColor get() = if (darkMode) Color.rgb(241, 245, 249) else Color.rgb(30, 41, 59)
    private val mutedColor get() = if (darkMode) Color.rgb(148, 163, 184) else Color.rgb(100, 116, 139)
    private val accentColor get() = if (darkMode) Color.rgb(167, 139, 250) else Color.rgb(109, 82, 214)
    private val dividerColor get() = if (darkMode) Color.rgb(51, 59, 78) else Color.rgb(226, 232, 240)
    private val minecraftFont by lazy { Typeface.createFromAsset(assets, "fonts/1_Minecraft-Regular.otf") }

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
        slotErrors.clear()
        slotStateLabels.clear()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 12.dp, 16.dp, 20.dp)
            setBackgroundColor(backgroundColor)
        }

        val topRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        topRow.addView(ImageView(this).apply {
            setImageBitmap(assets.open("img/icon.png").use { BitmapFactory.decodeStream(it) })
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "EnviroVoice logo"
        }, LinearLayout.LayoutParams(42.dp, 42.dp).apply { marginEnd = 10.dp })
        val identity = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        identity.addView(TextView(this).apply {
            text = "ENVIROVOICE"
            textSize = 21f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(textColor)
            letterSpacing = 0.02f
        })
        identity.addView(TextView(this).apply {
            text = "GAMING VOICE CHAT"
            textSize = 10f
            typeface = minecraftFont
            setTextColor(mutedColor)
            setPadding(1.dp, 3.dp, 0, 0)
        })
        topRow.addView(identity, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(actionButton(if (darkMode) "☀" else "☾") {
            saveSlotFields()
            preferences.edit().putBoolean(KEY_DARK_MODE, !darkMode).apply()
            recreate()
        }.apply {
            textSize = 18f
            contentDescription = if (darkMode) "Switch to light theme" else "Switch to dark theme"
            background = rounded(cardColor, 14, borderColor = dividerColor, borderWidth = 1)
            setTextColor(textColor)
            minWidth = 0
            minHeight = 0
            stateListAnimator = null
        }, LinearLayout.LayoutParams(44.dp, 44.dp))
        page.addView(topRow, cardParams(bottom = 12))

        val connectionCard = card().apply { setPadding(14.dp, 14.dp, 14.dp, 12.dp) }
        val statusHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusHeader.addView(title("VOICE").apply {
            textSize = 12f
            setPadding(0, 0, 0, 0)
        })
        connectionStatus = TextView(this).apply {
            textSize = 12f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(10.dp, 6.dp, 10.dp, 6.dp)
        }
        statusHeader.addView(connectionStatus, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        connectionCard.addView(statusHeader)
        connectionDetail = body("")
        connectionDetail.textSize = 11f
        connectionDetail.setPadding(0, 5.dp, 0, 0)
        connectionCard.addView(connectionDetail)
        val voiceControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 12.dp, 0, 12.dp)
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
            button.textSize = 11f
            button.setPadding(4.dp, 0, 4.dp, 0)
            button.minHeight = 0
            button.background = if (index == 0) primaryButtonBackground() else secondaryButtonBackground()
            button.setTextColor(if (index == 0) Color.WHITE else textColor)
            voiceControls.addView(button, LinearLayout.LayoutParams(0, 42.dp, if (index == 0) 1.15f else 1f).apply {
                if (index < 2) marginEnd = 8.dp
            })
        }
        connectionCard.addView(voiceControls)
        connectionCard.addView(sectionHeading("AUDIO SETTINGS"))
        val audioSettings = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val micColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        micColumn.addView(fieldLabel("Microphone"))
        microphoneSelector = Spinner(this)
        styleSpinner(microphoneSelector)
        micColumn.addView(microphoneSelector, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 46.dp))
        audioSettings.addView(micColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = 8.dp
        })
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
        val outputColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        outputColumn.addView(fieldLabel("Audio output"))
        outputSelector = Spinner(this)
        styleSpinner(outputSelector)
        outputColumn.addView(outputSelector, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 46.dp))
        audioSettings.addView(outputColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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
        connectionCard.addView(audioSettings)
        playerCount = body("Participants (0)").apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(textColor)
            setPadding(0, 12.dp, 0, 6.dp)
        }
        connectionCard.addView(playerCount)
        playerList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 4.dp, 0, 0)
        }
        connectionCard.addView(playerList)
        page.addView(connectionCard, cardParams(bottom = 12))
        refreshConnectionInfo()

        val slotSection = card()
        slotSection.addView(title("SERVER SLOTS"))
        val selector = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 2.dp, 0, 12.dp)
        }
        repeat(3) { index ->
            val slot = index + 1
            val label = input("Name (optional)", preferences.getString("slot${slot}_label", "").orEmpty())
            label.filters = arrayOf(android.text.InputFilter.LengthFilter(12))
            label.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateSlotSelectorLabels()
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
            val link = input("https://voice-server/room", preferences.getString("slot${slot}_url", "").orEmpty())
            link.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            link.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
            val player = input("Minecraft name", preferences.getString("slot${slot}_player", "").orEmpty())
            player.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            val slotCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 2.dp, 0, 0)
            }
            val slotState = body("").apply {
                textSize = 12f
                setPadding(0, 0, 0, 12.dp)
            }
            slotCard.addView(slotState)
            slotCard.addView(fieldLabel("Slot label"))
            slotCard.addView(label)
            slotCard.addView(fieldLabel("Voice channel URL"))
            slotCard.addView(link)
            val validation = TextView(this).apply {
                text = "Enter a voice channel URL to join this slot."
                textSize = 11f
                setTextColor(Color.rgb(248, 113, 113))
                visibility = android.view.View.GONE
                setPadding(2.dp, 0, 0, 8.dp)
            }
            slotErrors.add(validation)
            slotStateLabels.add(slotState)
            slotCard.addView(validation)
            link.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (s?.isNotBlank() == true) validation.visibility = android.view.View.GONE
                    updateSlotSelectorLabels()
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
            slotCard.addView(fieldLabel("Minecraft player name"))
            slotCard.addView(player)
            slotCard.addView(actionButton("JOIN VOICE") { joinSlot(slot) }.apply {
                textSize = 12f
                background = primaryButtonBackground()
            })
            slotCards.add(slotCard)
            fields.add(SlotFields(label, link, player))
            val button = actionButton("0$slot") {
                selectedSlot = slot
                preferences.edit().putInt(KEY_SELECTED_SLOT, slot).apply()
                showSelectedCard()
            }.apply {
                textSize = 11f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                minHeight = 0
                setPadding(4.dp, 0, 4.dp, 0)
            }
            slotButtons.add(button)
            selector.addView(button, LinearLayout.LayoutParams(0, 40.dp, 1f).apply {
                marginEnd = if (slot < 3) 6.dp else 0
            })
        }
        slotSection.addView(selector)
        cardHost = FrameLayout(this)
        slotSection.addView(cardHost)
        page.addView(slotSection, cardParams(bottom = 12))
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
        save.textSize = 11f
        save.setPadding(12.dp, 0, 12.dp, 0)
        save.background = secondaryButtonBackground()
        save.setTextColor(textColor)
        page.addView(save, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 42.dp).apply {
            bottomMargin = 12.dp
        })

        permissionCard = card()
        permissionCard.addView(title("PERMISSIONS").apply {
            textSize = 12f
            setPadding(0, 0, 0, 8.dp)
        })
        refreshPermissionCard()
        page.addView(permissionCard, cardParams(bottom = 12))
        page.addView(body("Voice controls are also available from your notification.").apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(8.dp, 2.dp, 8.dp, 4.dp)
        })

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            addView(page)
        }
        setContentView(scroll)
        updateSlotSelectorLabels()
    }

    private fun refreshPermissionCard() {
        if (!::permissionCard.isInitialized) return
        while (permissionCard.childCount > 1) permissionCard.removeViewAt(1)
        addPermissionRow(
            "Microphone",
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            "Grant",
            REQUEST_MIC
        )
        val notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        addPermissionRow("Notifications", notificationsGranted, "Allow", REQUEST_NOTIFICATIONS)
    }

    private fun addPermissionRow(label: String, granted: Boolean, actionLabel: String, requestCode: Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 6.dp, 0, 6.dp)
        }
        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        details.addView(TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(textColor)
        })
        details.addView(TextView(this).apply {
            text = if (granted) "Granted" else "Permission needed"
            textSize = 11f
            setTextColor(if (granted) Color.rgb(74, 222, 128) else mutedColor)
            setPadding(0, 2.dp, 0, 0)
        })
        row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!granted) {
            row.addView(actionButton(actionLabel) {
                val permission = if (requestCode == REQUEST_MIC) Manifest.permission.RECORD_AUDIO
                    else Manifest.permission.POST_NOTIFICATIONS
                ActivityCompat.requestPermissions(this, arrayOf(permission), requestCode)
            }.apply {
                textSize = 10f
                minHeight = 0
                setPadding(12.dp, 0, 12.dp, 0)
                background = secondaryButtonBackground()
                setTextColor(accentColor)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 36.dp))
        }
        permissionCard.addView(row)
    }

    private fun updateSlotSelectorLabels() {
        if (slotButtons.size != 3 || fields.size != 3) return
        val active = preferences.getInt(VoiceService.KEY_ACTIVE_SLOT, 0)
        val connected = preferences.getBoolean(VoiceService.KEY_CONNECTED, false)
        slotButtons.forEachIndexed { index, button ->
            val configured = fields[index].server.text.toString().isNotBlank()
            val label = fields[index].label.text.toString().trim().ifBlank { "Slot ${index + 1}" }
            val isActive = connected && active == index + 1
            button.text = "$label  ${if (isActive) "●" else if (configured) "✓" else "+"}"
            slotStateLabels.getOrNull(index)?.text = when {
                isActive -> "Connected"
                configured -> "Ready to connect"
                else -> "Not configured"
            }
        }
    }

    private fun input(hintText: String, value: String) = EditText(this).apply {
        hint = hintText
        setText(value)
        setTextColor(textColor)
        setHintTextColor(mutedColor)
        setSingleLine(true)
        textSize = 14f
        setPadding(12.dp, 0, 12.dp, 0)
        background = rounded(if (darkMode) Color.rgb(15, 23, 42) else Color.rgb(248, 250, 252), 10, borderColor = dividerColor, borderWidth = 1)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 46.dp).apply {
            bottomMargin = 10.dp
        }
    }

    private fun actionButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 12f
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = primaryButtonBackground()
        stateListAnimator = null
        minHeight = 42.dp
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 42.dp).apply {
            bottomMargin = 8.dp
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(14.dp, 14.dp, 14.dp, 10.dp)
        background = rounded(cardColor, 16, borderColor = dividerColor, borderWidth = 1)
    }

    private fun title(value: String) = TextView(this).apply {
        text = value
        textSize = 13f
        typeface = minecraftFont
        setTextColor(accentColor)
        setPadding(0, 0, 0, 10.dp)
    }

    private fun body(value: String) = TextView(this).apply {
        text = value
        textSize = 13f
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setTextColor(mutedColor)
    }

    private fun fieldLabel(value: String) = TextView(this).apply {
        text = value
        textSize = 11f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(mutedColor)
        setPadding(2.dp, 0, 0, 5.dp)
    }

    private fun sectionHeading(value: String) = TextView(this).apply {
        text = value
        textSize = 10f
        typeface = minecraftFont
        setTextColor(mutedColor)
        setPadding(0, 0, 0, 2.dp)
    }

    private fun showSelectedCard() {
        cardHost.removeAllViews()
        cardHost.addView(slotCards[selectedSlot - 1])
        slotButtons.forEachIndexed { index, button ->
            val selected = index + 1 == selectedSlot
            button.alpha = 1f
            button.background = rounded(
                if (selected) androidx.core.graphics.ColorUtils.setAlphaComponent(accentColor, 42)
                else if (darkMode) Color.rgb(15, 23, 42) else Color.rgb(248, 250, 252),
                10,
                borderColor = if (selected) accentColor else dividerColor,
                borderWidth = 1
            )
            button.background = rippleBackground(button.background, if (darkMode) Color.WHITE else Color.BLACK, 10)
            button.setTextColor(if (selected) accentColor else mutedColor)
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
                "CONNECTING"
            }
            VoiceService.STATE_CONNECTED -> {
                color = Color.rgb(34, 197, 94)
                "CONNECTED · $label"
            }
            VoiceService.STATE_FAILED -> {
                color = Color.rgb(239, 68, 68)
                "FAILED · ${error.ifBlank { "Server unavailable" }}"
            }
            else -> {
                color = Color.rgb(245, 158, 11)
                "OFFLINE"
            }
        }
        connectionStatus.setTextColor(color)
        connectionStatus.background = rounded(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 28), 10)
        connectionDetail.text = when (state) {
            VoiceService.STATE_CONNECTED -> "${players.length()} players online${if (isMuted) " · Microphone muted" else ""}"
            VoiceService.STATE_FAILED -> error.ifBlank { "Voice server unavailable" }
            VoiceService.STATE_CONNECTING -> "Starting voice connection…"
            else -> "Choose a server slot to connect"
        }
        connectionDetail.visibility = if (connectionDetail.text.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE

        joinButton.text = when (state) {
            VoiceService.STATE_FAILED -> "RETRY"
            VoiceService.STATE_CONNECTING -> "CONNECTING"
            else -> "JOIN"
        }
        joinButton.isEnabled = !isActive || state == VoiceService.STATE_FAILED
        muteButton.text = if (isMuted) "UNMUTE" else "MUTE"
        muteButton.isEnabled = state == VoiceService.STATE_CONNECTED
        disconnectButton.isEnabled = isActive
        muteButton.alpha = if (muteButton.isEnabled) 1f else 0.48f
        disconnectButton.alpha = if (disconnectButton.isEnabled) 1f else 0.48f
        joinButton.alpha = if (joinButton.isEnabled) 1f else 0.6f
        playerCount.visibility = if (state == VoiceService.STATE_CONNECTED) android.view.View.VISIBLE else android.view.View.GONE
        playerList.visibility = playerCount.visibility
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
        updateSlotSelectorLabels()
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
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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

    private fun spinnerAdapter(labels: List<String>) = object : android.widget.ArrayAdapter<String>(
        this, android.R.layout.simple_spinner_item, labels
    ) {
        init {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        override fun getView(position: Int, convertView: android.view.View?, parent: ViewGroup): android.view.View =
            (super.getView(position, convertView, parent) as TextView).apply {
                setTextColor(textColor)
                textSize = 13f
                setPadding(8.dp, 0, 8.dp, 0)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }

        override fun getDropDownView(position: Int, convertView: android.view.View?, parent: ViewGroup): android.view.View =
            (super.getDropDownView(position, convertView, parent) as TextView).apply {
                setTextColor(textColor)
                textSize = 14f
                setPadding(12.dp, 12.dp, 12.dp, 12.dp)
                background = rounded(cardColor, 0)
            }
    }

    private fun styleSpinner(spinner: Spinner) {
        spinner.backgroundTintList = ColorStateList.valueOf(dividerColor)
        spinner.popupBackground = rounded(cardColor, 12, borderColor = dividerColor, borderWidth = 1)
    }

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
        if (slot !in 1..fields.size) return
        if (fields[slot - 1].server.text.toString().isBlank()) {
            slotErrors.getOrNull(slot - 1)?.visibility = android.view.View.VISIBLE
            fields[slot - 1].server.requestFocus()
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

    private fun primaryButtonBackground() = rippleBackground(rounded(accentColor, 12), Color.WHITE, 12)

    private fun secondaryButtonBackground() = rippleBackground(
        rounded(
            if (darkMode) Color.rgb(36, 43, 62) else Color.rgb(241, 245, 249),
            12,
            borderColor = dividerColor,
            borderWidth = 1
        ),
        if (darkMode) Color.WHITE else Color.BLACK,
        12
    )

    private fun rippleBackground(content: android.graphics.drawable.Drawable, color: Int, radius: Int) =
        RippleDrawable(
            ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 32)),
            content,
            rounded(Color.WHITE, radius)
        )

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
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionCard()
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
