package com.envirovoice.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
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
    private lateinit var playerList: LinearLayout
    private var logoView: WebView? = null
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
    private val cardColor get() = if (darkMode) Color.rgb(30, 41, 59) else Color.WHITE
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
            background = rounded(Color.rgb(240, 244, 248), 12)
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
        connectionStatus = body("")
        connectionCard.addView(connectionStatus)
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
        val isConnected = preferences.getBoolean(VoiceService.KEY_CONNECTED, false)
        val isMuted = preferences.getBoolean(VoiceService.KEY_MUTED, false)
        val activeSlot = preferences.getInt(VoiceService.KEY_ACTIVE_SLOT, 0)
        val players = try {
            org.json.JSONArray(preferences.getString(VoiceService.KEY_PLAYERS, "[]").orEmpty())
        } catch (error: org.json.JSONException) {
            android.util.Log.w(TAG, "Ignoring malformed saved player list", error)
            org.json.JSONArray()
        }
        val gameConnected = preferences.getBoolean(VoiceService.KEY_GAME_CONNECTED, false)
        connectionStatus.text = when {
            !isConnected -> "●  Not connected · Join from the EnviroVoice notification"
            isMuted -> "●  Voice connected · Slot $activeSlot · Muted${if (gameConnected) " · In game" else ""}"
            else -> "●  Voice connected · Slot $activeSlot · Mic on${if (gameConnected) " · In game" else ""}"
        }
        connectionStatus.setTextColor(when {
            !isConnected -> mutedColor
            isMuted -> Color.rgb(245, 158, 11)
            else -> Color.rgb(34, 197, 94)
        })
        playerList.removeAllViews()
        if (players.length() == 0) {
            playerList.addView(body(if (isConnected) "Waiting for players…" else "Players and voice activity appear here when connected."))
        } else {
            for (index in 0 until players.length()) {
                val player = players.optJSONObject(index) ?: continue
                val name = player.optString("name", "").take(32)
                if (name.isBlank()) continue
                val volume = player.optDouble("volume", 0.0).coerceIn(0.0, 1.0)
                val self = player.optBoolean("self", false)
                val distance = player.optInt("distance", 0).coerceAtLeast(0)
                val row = TextView(this).apply {
                    text = "${if (volume > 0.05 && !self && !isMuted) "🔊" else "🔇"}  $name${if (self) " (You)" else " · ${distance}m"}"
                    textSize = 13f
                    setTextColor(textColor)
                    setPadding(12.dp, 10.dp, 12.dp, 10.dp)
                    background = rounded(if (darkMode) Color.rgb(15, 23, 42) else Color.rgb(240, 244, 248), 10)
                }
                playerList.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 6.dp
                })
            }
        }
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

    companion object {
        private const val TAG = "EnviroVoice"
        private const val KEY_DARK_MODE = "ui_dark_mode"
        private const val KEY_SELECTED_SLOT = "selected_slot"
        private const val REQUEST_MIC = 1
        private const val REQUEST_NOTIFICATIONS = 2
    }
}
