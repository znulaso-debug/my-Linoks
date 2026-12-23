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
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var apiKeyInput: EditText
    private lateinit var subStatusText: TextView
    private var isRu = false

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
                .edit().putString("icon_uri", uri.toString()).apply()
            Toast.makeText(this, if (isRu) "Картинка сохранена!" else "Картинку збережено!", Toast.LENGTH_SHORT).show()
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
            Toast.makeText(this, if (isRu) "Нужен доступ к экрану" else "Потрібен дозвіл на запис екрана", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)

        if (!prefs.contains("first_launch")) {
            prefs.edit().putLong("first_launch", System.currentTimeMillis()).apply()
        }

        isRu = prefs.getString("lang", "uk") == "ru"
        renderUI()
    }

    private fun isSubscriptionActive(): Pair<Boolean, String> {
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
        val proUntil = prefs.getLong("pro_until", 0L)
        val now = System.currentTimeMillis()

        if (proUntil > now) {
            val days = TimeUnit.MILLISECONDS.toDays(proUntil - now) + 1
            return Pair(true, if (isRu) "PRO активен ($days дн.)" else "PRO активний ($days дн.)")
        }

        val firstLaunch = prefs.getLong("first_launch", now)
        val trialEnd = firstLaunch + TimeUnit.DAYS.toMillis(7)
        if (now < trialEnd) {
            val days = TimeUnit.MILLISECONDS.toDays(trialEnd - now) + 1
            return Pair(true, if (isRu) "Пробный период: $days дн." else "Пробний період: $days дн.")
        }

        return Pair(false, if (isRu) "Подписка истекла" else "Підписка закінчилась")
    }

    private fun activatePromoCode(code: String): Boolean {
        val clean = code.trim().uppercase()
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val addMillis = when {
            clean == "LINOKSPRO" -> TimeUnit.DAYS.toMillis(3650)
            clean.startsWith("LINOKS30-") || clean == "LINOKS30" -> TimeUnit.DAYS.toMillis(30)
            clean.startsWith("LINOKS7-") -> TimeUnit.DAYS.toMillis(7)
            else -> 0L
        }
        if (addMillis > 0L) {
            val currentEnd = maxOf(now, prefs.getLong("pro_until", 0L))
            prefs.edit().putLong("pro_until", currentEnd + addMillis).apply()
            return true
        }
        return false
    }

    private fun makeCardBg(colorHex: String, strokeHex: String = "#22FFFFFF", radius: Float = 36f): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = radius
            setStroke(2, Color.parseColor(strokeHex))
        }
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

        val (active, statusStr) = isSubscriptionActive()
        subStatusText = TextView(this).apply {
            text = statusStr
            setTextColor(if (active) Color.parseColor("#81C995") else Color.parseColor("#F28B82"))
            textSize = 14f
            setPadding(0, 12, 0, 32)
        }
        root.addView(subStatusText)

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
            hint = "AIzaSy..."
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
        root.addView(keyCard)

        val btnPickIcon = TextView(this).apply {
            text = if (isRu) "🖼 Выбрать свою картинку (или ромб Gemini)" else "🖼 Вибрати свою картинку (або ромб Gemini)"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            textSize = 15f
            setPadding(32, 32, 32, 32)
            background = makeCardBg("#161622")
            setOnClickListener { pickImageLauncher.launch("image/*") }
        }
        root.addView(btnPickIcon, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 28 })

        val btnStart = TextView(this).apply {
            text = if (isRu) "▶ ЗАПУСТИТЬ LINOKS" else "▶ ЗАПУСТИТИ LINOKS"
            setTextColor(Color.BLACK)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            textSize = 17f
            setPadding(32, 36, 32, 36)
            background = makeCardBg("#8AB4F8", "#8AB4F8", 32f)
            setOnClickListener {
                val (canUse, _) = isSubscriptionActive()
                if (!canUse) {
                    Toast.makeText(this@MainActivity, if (isRu) "Пробный период окончен! Введите код активации ниже." else "Пробний період закінчився! Введіть код активації нижче.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }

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
val promoCard = LinearLayout(this).apply {
orientation = LinearLayout.HORIZONTAL
gravity = Gravity.CENTER_VERTICAL
setPadding(24, 20, 24, 20)
background = makeCardBg("#12121A")
}
val promoInput = EditText(this).apply {
hint = if (isRu) "Код подписки..." else "Код підписки..."
setHintTextColor(Color.parseColor("#66FFFFFF"))
setTextColor(Color.WHITE)
background = null
layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
}
val promoBtn = TextView(this).apply {
text = "OK"
setTextColor(Color.BLACK)
typeface = Typeface.DEFAULT_BOLD
setPadding(36, 18, 36, 18)
background = makeCardBg("#81C995", "#81C995", 20f)
setOnClickListener {
if (activatePromoCode(promoInput.text.toString())) {
Toast.makeText(this@MainActivity, if (isRu) "Подписка активирована!" else "Підписку активовано!", Toast.LENGTH_SHORT).show()
renderUI()
} else {
Toast.makeText(this@MainActivity, if (isRu) "Неверный код" else "Невірний код", Toast.LENGTH_SHORT).show()
}
}
}
promoCard.addView(promoInput)
promoCard.addView(promoBtn)
root.addView(promoCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 32 })
scroll.addView(root)
setContentView(scroll)
}
}
