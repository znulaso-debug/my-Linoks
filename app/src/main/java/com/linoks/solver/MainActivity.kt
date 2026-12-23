package com.linoks.solver

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var apiKeyInput: EditText
    private lateinit var statusText: TextView

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
                .edit().putString("icon_uri", uri.toString()).apply()
            Toast.makeText(this, "Картинку збережено!", Toast.LENGTH_SHORT).show()
        }
    }

    private val screenCaptureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = Intent(this, FloatingService::class.java).apply {
                putExtra("RESULT_CODE", result.resultCode)
                putExtra("DATA", result.data)
            }
            startForegroundService(intent)
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, "Потрібен дозвіл на запис екрана", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(50, 80, 50, 50)
        }

        val title = TextView(this).apply {
            text = "Linoks"
            textSize = 28f
            setPadding(0, 0, 0, 30)
        }

        apiKeyInput = EditText(this).apply {
            hint = "Встав Gemini API Key (AIza...)"
            setText(prefs.getString("api_key", ""))
        }

        val btnPickIcon = Button(this).apply {
            text = "Вибрати картинку для квадратика"
            setOnClickListener { pickImageLauncher.launch("image/*") }
        }

        val btnStart = Button(this).apply {
            text = "ЗАПУСТИТИ LINOKS"
            setOnClickListener {
                val key = apiKeyInput.text.toString().trim()
                if (key.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Спочатку встав API-ключ!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                prefs.edit().putString("api_key", key).apply()

                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    startActivity(intent)
                    Toast.makeText(this@MainActivity, "Дозволь показ поверх інших вікон і натисни ще раз", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }

                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
            }
        }

        val btnStop = Button(this).apply {
            text = "Зупинити"
            setOnClickListener {
                stopService(Intent(this@MainActivity, FloatingService::class.java))
            }
        }

        statusText = TextView(this).apply {
            text = "\nІнструкція:\n1. Встав ключ з Google AI Studio\n2. Вибери свою картинку (за бажанням)\n3. Натисни Запустити та дай дозволи"
            setPadding(0, 30, 0, 0)
        }

        layout.addView(title)
        layout.addView(apiKeyInput)
        layout.addView(btnPickIcon)
        layout.addView(btnStart)
        layout.addView(btnStop)
        layout.addView(statusText)

        setContentView(layout)
    }
}
