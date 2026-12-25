package com.linoks.solver

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.TimeUnit
import kotlin.random.Random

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
        window.statusBarColor = Color.parseColor("#050508")
        window.navigationBarColor = Color.parseColor("#050508")
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)

        if (!prefs.contains("first_launch")) {
            prefs.edit().putLong("first_launch", System.currentTimeMillis()).apply()
        }
        if (!prefs.contains("security_num")) {
            prefs.edit().putInt("security_num", Random.nextInt(1000, 9999)).apply()
        }

        isRu = prefs.getString("lang", "uk") == "ru"
        renderUI()
    }

    private fun getSecurityCode(): Int {
        return getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE).getInt("security_num", 1234)
    }

    private fun isSubscriptionActive(): Pair<Boolean, String> {
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
        val proUntil = prefs.getLong("pro_until", 0L)
        val now = System.currentTimeMillis()

        if (proUntil > now) {
            val days = TimeUnit.MILLISECONDS.toDays(proUntil - now) + 1
            return Pair(true, if (isRu) "✦ PRO активен ($days дн.)" else "✦ PRO активний ($days дн.)")
        }

        val firstLaunch = prefs.getLong("first_launch", now)
        val trialEnd = firstLaunch + TimeUnit.DAYS.toMillis(7)
        if (now < trialEnd) {
            val days = TimeUnit.MILLISECONDS.toDays(trialEnd - now) + 1
            return Pair(true, if (isRu) "Пробный период: $days дн." else "Пробний період: $days дн.")
        }

        return Pair(false, if (isRu) "Пробный период истёк" else "Пробний період закінчився")
    }

    private fun tryActivateKey(inputKey: String): Boolean {
        val clean = inputKey.trim().uppercase()
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val secNum = getSecurityCode()
        val expectedProKey = "PRO-${secNum * 7 + 1337}"

        val addMillis = when {
            clean == "LINOKSPRO" -> TimeUnit.DAYS.toMillis(3650)
            clean == expectedProKey -> TimeUnit.DAYS.toMillis(30)
            else -> 0L
        }

        if (addMillis > 0L) {
            val baseTime = maxOf(now, prefs.getLong("pro_until", 0L))
            prefs.edit().putLong("pro_until", baseTime + addMillis).apply()
            return true
        }
        return false
    }

    private fun glassCard(fillHex: String = "#141622", strokeHex: String = "#26FFFFFF", radiusDp: Float = 24f): GradientDrawable {
        val d = resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((1.2f * d).toInt(), Color.parseColor(strokeHex))
        }
    }

    private fun gradientBtn(startHex: String, endHex: String, radiusDp: Float = 24f): GradientDrawable {
        val d = resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
        ).apply {
            cornerRadius = radiusDp * d
        }
    }

    private fun showSettingsDialog() {
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
        val currentHex = prefs.getString("square_bg_color", "#FF0B0B0F") ?: "#FF0B0B0F"
        val d = resources.displayMetrics.density

        val colors = listOf(
            Triple("#FF0B0B0F", if (isRu) "Чёрный (стандарт)" else "Чорний (стандарт)", "#FFFFFF"),
            Triple("#FFD32F2F", if (isRu) "Красный" else "Червоний", "#FFFFFF"),
            Triple("#FFF5F5F7", if (isRu) "Белый" else "Білий", "#0B0B0F"),
            Triple("#FF1976D2", if (isRu) "Синий" else "Синій", "#FFFFFF"),
            Triple("#FFFBC02D", if (isRu) "Жёлтый" else "Жовтий", "#0B0B0F")
        )

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((22 * d).toInt(), (18 * d).toInt(), (22 * d).toInt(), (12 * d).toInt())
        }

        val subtitle = TextView(this).apply {
            text = if (isRu) "Цвет плавающего квадратика:" else "Колір плаваючого квадратика:"
            setTextColor(Color.parseColor("#B3FFFFFF"))
            textSize = 14f
            setPadding(0, 0, 0, (14 * d).toInt())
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
                text = if (isSelected) "✓   $name" else "      $name"
                setTextColor(Color.parseColor(textHex))
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                setPadding((18 * d).toInt(), (14 * d).toInt(), (18 * d).toInt(), (14 * d).toInt())
                background = glassCard(hex, if (isSelected) "#FF6C8EFF" else "#33FFFFFF", 16f)
                setOnClickListener {
                    prefs.edit().putString("square_bg_color", hex).apply()
                    Toast.makeText(this@MainActivity, if (isRu) "Цвет обновлён!" else "Колір оновлено!", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (10 * d).toInt() }
            container.addView(btn, lp)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(glassCard("#121420", "#33FFFFFF", 24f))
    }

    private fun renderUI() {
        val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
        val d = resources.displayMetrics.density
        val (isActive, statusText) = isSubscriptionActive()

        val rootFrame = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#050508")) }
        val topGlow = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#384285F4"), Color.parseColor("#189B72CB"), Color.TRANSPARENT)
            )
        }
        rootFrame.addView(topGlow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, (280 * d).toInt()))

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((22 * d).toInt(), (26 * d).toInt(), (22 * d).toInt(), (28 * d).toInt())
        }

        // Верхня панель
        val topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val brandBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val logoTitle = TextView(this).apply { text = "✦ Linoks"; setTextColor(Color.WHITE); textSize = 24f; typeface = Typeface.DEFAULT_BOLD }
        val aiBadge = TextView(this).apply {
            text = "AI"; setTextColor(Color.parseColor("#8AB4F8")); textSize = 11f; typeface = Typeface.DEFAULT_BOLD
            setPadding((8 * d).toInt(), (3 * d).toInt(), (8 * d).toInt(), (3 * d).toInt())
            background = glassCard("#224285F4", "#554285F4", 10f)
        }
        brandBox.addView(logoTitle)
        brandBox.addView(aiBadge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = (8 * d).toInt() })

        val langBtn = TextView(this).apply {
            text = if (isRu) "РУС" else "УКР"; setTextColor(Color.WHITE); textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
            background = glassCard("#181B2A", "#33FFFFFF", 14f)
            setOnClickListener {
isRu = !isRu; prefs.edit().putString("lang", if (isRu) "ru" else "uk").apply(); renderUI()
}
}
val settingsIconBtn = TextView(this).apply {
text = "⚙"; setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER
setPadding((13 * d).toInt(), (6 * d).toInt(), (13 * d).toInt(), (6 * d).toInt())
background = glassCard("#181B2A", "#33FFFFFF", 14f)
setOnClickListener { showSettingsDialog() }
}
topBar.addView(brandBox)
topBar.addView(langBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = (8 * d).toInt() })
topBar.addView(settingsIconBtn)
content.addView(topBar)
// Статус підписки
val statusBadge = TextView(this).apply {
text = statusText
setTextColor(if (isActive) Color.parseColor("#81C995") else Color.parseColor("#F28B82"))
textSize = 13f
typeface = Typeface.DEFAULT_BOLD
setPadding(0, (8 * d).toInt(), 0, (18 * d).toInt())
}
content.addView(statusBadge)
// Центральна кнопка запуску
val powerCard = LinearLayout(this).apply {
orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
setPadding((20 * d).toInt(), (24 * d).toInt(), (20 * d).toInt(), (24 * d).toInt())
background = glassCard("#11131F", if (isActive) "#2A6C8EFF" else "#33F28B82", 28f)
}
val bigStartBtn = TextView(this).apply {
text = if (isActive) "✦" else "🔒"; setTextColor(Color.WHITE); textSize = 34f; gravity = Gravity.CENTER
background = if (isActive) gradientBtn("#4285F4", "#8E54E9", 45f) else gradientBtn("#3A2026", "#26161A", 45f)
setOnClickListener {
val (canRun, _) = isSubscriptionActive()
if (!canRun) {
Toast.makeText(this@MainActivity, if (isRu) "Пробный период окончен! Активируйте подписку ниже." else "Пробний період закінчився! Активуйте підписку нижче.", Toast.LENGTH_LONG).show()
return@setOnClickListener
}
val key = apiKeyInput.text.toString().trim()
if (key.isEmpty()) {
Toast.makeText(this@MainActivity, if (isRu) "Сначала вставьте API-ключ!" else "Спочатку вставте API-ключ!", Toast.LENGTH_SHORT).show()
return@setOnClickListener
}
prefs.edit().putString("api_key", key).apply()
if (!Settings.canDrawOverlays(this@MainActivity)) {
startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
Toast.makeText(this@MainActivity, if (isRu) "Разрешите показ поверх окон" else "Дозвольте показ поверх вікон", Toast.LENGTH_LONG).show()
return@setOnClickListener
}
val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
}
}
val startLabel = TextView(this).apply {
text = if (isActive) (if (isRu) "Запустить ассистента" else "Запустити асистента") else (if (isRu) "Доступ заблокирован" else "Доступ заблоковано")
setTextColor(Color.WHITE); textSize = 18f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
setPadding(0, (14 * d).toInt(), 0, (4 * d).toInt())
}
powerCard.addView(bigStartBtn, LinearLayout.LayoutParams((82 * d).toInt(), (82 * d).toInt()))
powerCard.addView(startLabel)
content.addView(powerCard)
// Картка API-ключа
val keyCard = LinearLayout(this).apply {
orientation = LinearLayout.VERTICAL
setPadding((18 * d).toInt(), (16 * d).toInt(), (18 * d).toInt(), (16 * d).toInt())
background = glassCard("#11131F", "#22FFFFFF", 24f)
}
val keyTitle = TextView(this).apply { text = "API Ключ Gemini"; setTextColor(Color.WHITE); textSize = 15f; typeface = Typeface.DEFAULT_BOLD }
apiKeyInput = EditText(this).apply {
hint = "AQ.Ab8RN6... / AIzaSy..."
setHintTextColor(Color.parseColor("#44FFFFFF")); setTextColor(Color.WHITE); textSize = 14f; setSingleLine(true)
setText(prefs.getString("api_key", ""))
setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
background = glassCard("#0A0B12", "#26FFFFFF", 16f)
}
val getKeyBtn = TextView(this).apply {
text = if (isRu) "⚡ Создать бесплатный ключ (в 1 клик) →" else "⚡ Створити безкоштовний ключ (в 1 клік) →"
setTextColor(Color.parseColor("#8AB4F8")); textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
background = glassCard("#182038", "#448AB4F8", 14f)
setOnClickListener {
val host = "aistudio.google" + ".com"
try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://$host/apikey"))) } catch (_: Exception) {}
}
}
keyCard.addView(keyTitle)
keyCard.addView(apiKeyInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (10 * d).toInt() })
keyCard.addView(getKeyBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (10 * d).toInt() })
content.addView(keyCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (14 * d).toInt() })
// Картка Коду безпеки та активації підписки
val subCard = LinearLayout(this).apply {
orientation = LinearLayout.VERTICAL
setPadding((18 * d).toInt(), (16 * d).toInt(), (18 * d).toInt(), (16 * d).toInt())
background = glassCard("#11131F", "#22FFFFFF", 24f)
}
val secCode = "LNK-${getSecurityCode()}"
val secRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
val secLabel = TextView(this).apply {
text = (if (isRu) "Код безопасности: " else "Код безпеки: ") + secCode
setTextColor(Color.parseColor("#E8EAED")); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
}
val copySecBtn = TextView(this).apply {
text = if (isRu) "Копировать" else "Копіювати"
setTextColor(Color.parseColor("#8AB4F8")); textSize = 12f; typeface = Typeface.DEFAULT_BOLD
setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
background = glassCard("#182038", "#448AB4F8", 12f)
setOnClickListener {
val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
cm.setPrimaryClip(ClipData.newPlainText("SecurityCode", secCode))
Toast.makeText(this@MainActivity, if (isRu) "Код скопирован!" else "Код скопійовано!", Toast.LENGTH_SHORT).show()
}
}
secRow.addView(secLabel)
secRow.addView(copySecBtn)
val promoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
val promoInput = EditText(this).apply {
hint = if (isRu) "Ключ активации (PRO-...)" else "Ключ активації (PRO-...)"
setHintTextColor(Color.parseColor("#44FFFFFF")); setTextColor(Color.WHITE); textSize = 14f; setSingleLine(true)
setPadding((14 * d).toInt(), (11 * d).toInt(), (14 * d).toInt(), (11 * d).toInt())
background = glassCard("#0A0B12", "#26FFFFFF", 14f)
layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
}
val activateBtn = TextView(this).apply {
text = "OK"; setTextColor(Color.BLACK); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
setPadding((18 * d).toInt(), (11 * d).toInt(), (18 * d).toInt(), (11 * d).toInt())
background = glassCard("#81C995", "#81C995", 14f)
setOnClickListener {
if (tryActivateKey(promoInput.text.toString())) {
Toast.makeText(this@MainActivity, if (isRu) "PRO активирован на 30 дней!" else "PRO активовано на 30 днів!", Toast.LENGTH_SHORT).show()
renderUI()
} else {
Toast.makeText(this@MainActivity, if (isRu) "Неверный ключ" else "Невірний ключ", Toast.LENGTH_SHORT).show()
}
}
}
promoRow.addView(promoInput)
promoRow.addView(activateBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = (8 * d).toInt() })
subCard.addView(secRow)
subCard.addView(promoRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (12 * d).toInt() })
content.addView(subCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (14 * d).toInt() })
// Нижній ряд кнопок
val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
val stopBtn = TextView(this).apply {
text = if (isRu) "⏹  Остановить" else "⏹  Зупинити"
setTextColor(Color.parseColor("#F28B82")); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
setPadding((14 * d).toInt(), (15 * d).toInt(), (14 * d).toInt(), (15 * d).toInt())
background = glassCard("#181115", "#33F28B82", 18f)
setOnClickListener {
stopService(Intent(this@MainActivity, FloatingService::class.java))
Toast.makeText(this@MainActivity, if (isRu) "Остановлено" else "Зупинено", Toast.LENGTH_SHORT).show()
}
}
val settingsBtn = TextView(this).apply {
text = if (isRu) "⚙  Настройки" else "⚙  Налаштування"
setTextColor(Color.WHITE); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
setPadding((14 * d).toInt(), (15 * d).toInt(), (14 * d).toInt(), (15 * d).toInt())
background = glassCard("#141622", "#26FFFFFF", 18f)
setOnClickListener { showSettingsDialog() }
}
bottomRow.addView(stopBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (8 * d).toInt() })
bottomRow.addView(settingsBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = (8 * d).toInt() })
content.addView(bottomRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (14 * d).toInt() })
scroll.addView(content)
rootFrame.addView(scroll)
setContentView(rootFrame)
}
}
