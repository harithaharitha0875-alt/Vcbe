package com.envirovoice.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : android.app.Activity() {
    private val fields = mutableListOf<SlotFields>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(15, 23, 42)
        window.navigationBarColor = Color.rgb(15, 23, 42)

        val preferences = getSharedPreferences(VoiceService.PREFERENCES, MODE_PRIVATE)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 24.dp, 20.dp, 24.dp)
            setBackgroundColor(Color.rgb(15, 23, 42))
        }
        page.addView(TextView(this).apply {
            text = "EnviroVoice"
            textSize = 28f
            setTextColor(Color.WHITE)
        })
        page.addView(TextView(this).apply {
            text = "Set up your server buttons. Your microphone stays off until you join."
            textSize = 15f
            setTextColor(Color.LTGRAY)
            setPadding(0, 8.dp, 0, 16.dp)
        })
        page.addView(actionButton("Grant Microphone Permission") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            } else {
                Toast.makeText(this, "Microphone permission is already allowed.", Toast.LENGTH_SHORT).show()
            }
        })
        page.addView(actionButton("Grant Notification Permission") {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            } else {
                Toast.makeText(this, "Notifications are ready.", Toast.LENGTH_SHORT).show()
            }
        })

        repeat(3) { index ->
            val slot = index + 1
            page.addView(TextView(this).apply {
                text = "Saved Server Slot $slot"
                textSize = 18f
                setTextColor(Color.rgb(174, 138, 193))
                setPadding(0, 18.dp, 0, 6.dp)
            })
            val label = input("Slot Label (up to 12 characters)", preferences.getString("slot${slot}_label", "") ?: "")
            label.filters = arrayOf(android.text.InputFilter.LengthFilter(12))
            val link = input("Server Link", preferences.getString("slot${slot}_url", "") ?: "")
            link.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            val player = input("Minecraft Player Name", preferences.getString("slot${slot}_player", "") ?: "")
            page.addView(label)
            page.addView(link)
            page.addView(player)
            fields.add(SlotFields(label, link, player))
        }
        page.addView(actionButton("Save & Enable Notification") {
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
            val editor = preferences.edit()
            fields.forEachIndexed { index, slot ->
                val slotNumber = index + 1
                editor.putString("slot${slotNumber}_label", slot.label.text.toString().trim())
                editor.putString("slot${slotNumber}_url", slot.server.text.toString().trim())
                editor.putString("slot${slotNumber}_player", slot.player.text.toString().trim())
            }
            editor.apply()
            VoiceService.restoreNotification(this)
            Toast.makeText(this, "Saved. EnviroVoice is ready in your notifications.", Toast.LENGTH_LONG).show()
        })

        val scroll = ScrollView(this).apply { addView(page) }
        setContentView(scroll)
    }

    private fun input(hintText: String, value: String) = EditText(this).apply {
        hint = hintText
        setText(value)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.LTGRAY)
        setSingleLine(true)
        setPadding(12.dp, 10.dp, 12.dp, 10.dp)
        setBackgroundColor(Color.rgb(30, 41, 59))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = 8.dp
        }
    }

    private fun actionButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = 8.dp
        }
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    private data class SlotFields(val label: EditText, val server: EditText, val player: EditText)

    companion object {
        private const val REQUEST_MIC = 1
        private const val REQUEST_NOTIFICATIONS = 2
    }
}
