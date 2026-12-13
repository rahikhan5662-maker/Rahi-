package com.jarvis.assistant

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private val models = listOf("gemini-3.5-flash-lite", "gemini-2.5-flash", "gemini-2.5-pro")
    private val languages = listOf("English (India)" to "en-IN", "Hindi (India)" to "hi-IN")

    private lateinit var etKey: EditText
    private lateinit var spModel: Spinner
    private lateinit var spLang: Spinner
    private lateinit var tvStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        supportActionBar?.title = "JARVIS Settings"

        etKey = findViewById(R.id.etApiKey)
        spModel = findViewById(R.id.spModel)
        spLang = findViewById(R.id.spLang)
        tvStatus = findViewById(R.id.tvSettingsStatus)

        spModel.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, models)
        spLang.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, languages.map { it.first }
        )

        etKey.setText(SettingsManager.getApiKey(this))
        spModel.setSelection(models.indexOf(SettingsManager.getModel(this)).coerceAtLeast(0))
        spLang.setSelection(
            languages.indexOfFirst { it.second == SettingsManager.getLanguage(this) }.coerceAtLeast(0)
        )

        findViewById<Button>(R.id.btnSave).setOnClickListener { save() }
        findViewById<Button>(R.id.btnTest).setOnClickListener { testConnection() }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnNotifAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    override fun onResume() {
        super.onResume()
        val acc = if (JarvisAccessibilityService.instance != null) "✅" else "❌"
        val notif = if (JarvisNotificationListener.isEnabled(this)) "✅" else "❌"
        val overlay = if (Settings.canDrawOverlays(this)) "✅" else "❌"
        findViewById<TextView>(R.id.tvPermState).text =
            "Accessibility $acc   Notification $notif   Overlay $overlay\n" +
            "Battery: App info > Battery > Unrestricted chunein."
    }

    private fun save() {
        SettingsManager.save(
            this,
            etKey.text.toString().trim(),
            models[spModel.selectedItemPosition],
            languages[spLang.selectedItemPosition].second
        )
        tvStatus.text = "Settings save ho gayi (encrypted storage)."
    }

    private fun testConnection() {
        val key = etKey.text.toString().trim()
        val model = models[spModel.selectedItemPosition]
        tvStatus.text = "Testing..."
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { GeminiManager.testConnection(key, model) }
            tvStatus.text = result.fold(
                onSuccess = { "✅ Connection OK ($model): $it" },
                onFailure = { "❌ ${it.message}" }
            )
        }
    }
}
