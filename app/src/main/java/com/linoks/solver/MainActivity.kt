package com.linoks.solver

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var apiKeyInput: EditText
    private var isRu = false

    private val screenCaptureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = Intent(this, FloatingService::class.java).apply {
                putExtra("RESULT_CODE", result.resultCode)
                putExtra("DATA", result.data)
            }
            startForegroundService(intent)
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, if (isRu) "Нужен доступ к экрану" else "Потрібен дозвіл на запис екрана", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
        isRu = prefs.getString("lang", "uk") == "ru"
        renderUI()
    }

    private fun makeCardBg(colorHex: String, strokeHex: String = "#22FFFFFF", radius: Float = 36f): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = radius
            setStroke(2, Color.parseColor(strokeHex))
        }
    }

    private fun showSettingsDialog() {
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
        val currentHex = prefs.getString("square_bg_color", "#FF0B0B0F") ?: "#FF0B0B0F"

        val colors = listOf(
            Triple("#FF0B0B0F", if (isRu) "Чёрный (стандарт)" else "Чорний (стандарт)", "#FFFFFF"),
            Triple("#FFD32F2F", if (isRu) "Красный" else "Червоний", "#FFFFFF"),
            Triple("#FFF5F5F7", if (isRu) "Белый" else "Білий", "#0B0B0F"),
            Triple("#FF1976D2", if (isRu) "Синий" else "Синій", "#FFFFFF"),
            Triple("#FFFBC02D", if (isRu) "Жёлтый" else "Жовтий", "#0B0B0F")
        )

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 36, 48, 24)
            setBackgroundColor(Color.parseColor("#12121A"))
        }

        val subtitle = TextView(this).apply {
            text = if (isRu) "Цвет фона квадратика:" else "Колір фону квадратика:"
            setTextColor(Color.parseColor("#CCFFFFFF"))
            textSize = 15f
            setPadding(0, 0, 0, 24)
        }
        container.addView(subtitle)

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (isRu) "⚙ Настройки" else "⚙ Налаштування")
            .setView(container)
            .setNegativeButton(if (isRu) "Закрыть" else "Закрити", null)
            .create()

        for ((hex, name, textHex) in colors) {
            val isSelected = currentHex.equals(hex, ignoreCase = true)
            val btn = TextView(this).apply {
                text = if (isSelected) "✓  $name" else name
                setTextColor(Color.parseColor(textHex))
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                setPadding(36, 26, 36, 26)
                background = makeCardBg(hex, if (isSelected) "#FF8AB4F8" else "#44FFFFFF", 24f)
                setOnClickListener {
                    prefs.edit().putString("square_bg_color", hex).apply()
                    Toast.makeText(
                        this@MainActivity,
                        if (isRu) "Цвет квадратика обновлён!" else "Колір квадратика оновлено!",
                        Toast.LENGTH_SHORT
                    ).show()
                    dialog.dismiss()
                }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 18 }
            container.addView(btn, lp)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(makeCardBg("#12121A", "#33FFFFFF", 36f))
    }

    private fun renderUI() {
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#09090D"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 70, 48, 60)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(this).apply {
            text = "✦ LINOKS"
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val langBtn = TextView(this).apply {
            text = if (isRu) "🌐 РУС" else "🌐 УКР"
            setTextColor(Color.parseColor("#8AB4F8"))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(30, 16, 30, 16)
            background = makeCardBg("#161622", "#448AB4F8", 24f)
            setOnClickListener {
                isRu = !isRu
                prefs.edit().putString("lang", if (isRu) "ru" else "uk").apply()
                renderUI()
            }
        }
        header.addView(title)
        header.addView(langBtn)
        root.addView(header)

        val keyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 32, 36, 32)
            background = makeCardBg("#12121A")
        }

        val keyLabel = TextView(this).apply {
            text = "Google Gemini API Ключ"
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
        }

        apiKeyInput = EditText(this).apply {
            hint = "AQ.Ab8RN6... / AIzaSy..."
            setHintTextColor(Color.parseColor("#66FFFFFF"))
            setTextColor(Color.WHITE)
            setText(prefs.getString("api_key", ""))
            setPadding(28, 24, 28, 24)
            background = makeCardBg("#1A1A26", "#33FFFFFF", 24f)
        }

        val siteName = "aistudio.google" + ".com"
        val howToKeyBtn = TextView(this).apply {
            text = if (isRu) "❓ Где бесплатно взять ключ (1 мин)" else "❓ Де безкоштовно взяти ключ (1 хв)"
            setTextColor(Color.parseColor("#8AB4F8"))
            textSize = 13f
            setPadding(0, 20, 0, 0)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(if (isRu) "Как получить ключ" else "Як отримати ключ")
                    .setMessage(if (isRu)
                        "1. Открой в браузере $siteName\n2. Войди через Google-аккаунт\n3. Нажми Get API key -> Create API key\n4. Скопируй код и вставь сюда."
                    else
                        "1. Відкрий у браузері $siteName\n2. Увійди через Google-акаунт\n3. Натисни Get API key -> Create API key\n4. Скопіюй код та встав сюди.")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }

        keyCard.addView(keyLabel)
        keyCard.addView(apiKeyInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 20 })
        keyCard.addView(howToKeyBtn)
        root.addView(keyCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 32 })

        val btnStart = TextView(this).apply {
            text = if (isRu) "▶ ЗАПУСТИТЬ LINOKS" else "▶ ЗАПУСТИТИ LINOKS"
            setTextColor(Color.BLACK)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            textSize = 17f
            setPadding(32, 36, 32, 36)
            background = makeCardBg("#8AB4F8", "#8AB4F8", 32f)
            setOnClickListener {
                val key = apiKeyInput.text.toString().trim()
                if (key.isEmpty()) {
                    Toast.makeText(this@MainActivity, if (isRu) "Вставьте API-ключ!" else "Вставте API-ключ!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                prefs.edit().putString("api_key", key).apply()

                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    startActivity(intent)
                    Toast.makeText(this@MainActivity, if (isRu) "Разрешите показ поверх окон" else "Дозвольте показ поверх вікон", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }

                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
            }
        }
        root.addView(btnStart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 28 })

        val btnStop = TextView(this).apply {
            text = if (isRu) "⏹ Остановить квадратик" else "⏹ Зупинити квадратик"
setTextColor(Color.parseColor("#F28B82"))
gravity = Gravity.CENTER
textSize = 15f
setPadding(32, 28, 32, 28)
background = makeCardBg("#1A1215", "#44F28B82", 28f)
setOnClickListener {
stopService(Intent(this@MainActivity, FloatingService::class.java))
Toast.makeText(this@MainActivity, if (isRu) "Остановлено" else "Зупинено", Toast.LENGTH_SHORT).show()
}
}
root.addView(btnStop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 20 })
val btnSettings = TextView(this).apply {
text = if (isRu) "⚙  Настройки" else "⚙  Налаштування"
setTextColor(Color.WHITE)
typeface = Typeface.DEFAULT_BOLD
gravity = Gravity.CENTER
textSize = 16f
setPadding(32, 30, 32, 30)
background = makeCardBg("#161622", "#33FFFFFF", 28f)
setOnClickListener { showSettingsDialog() }
}
root.addView(btnSettings, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 28 })
scroll.addView(root)
setContentView(scroll)
}
}
