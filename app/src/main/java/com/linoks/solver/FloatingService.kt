package com.linoks.solver

import android.animation.ValueAnimator
import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.Base64
import android.view.*
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import kotlin.math.abs

class FloatingService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var floatingView: SquareBorderView
    private lateinit var floatingParams: WindowManager.LayoutParams
    private lateinit var edgeBarView: View
    private lateinit var edgeBarParams: WindowManager.LayoutParams

    private var isSquareHidden = false
    private var answerView: TextView? = null
    private var hideRunnable: Runnable? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var isProcessing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra("DATA", Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra("DATA")
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            virtualDisplay?.release()
            mediaProjection?.stop()
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mpm.getMediaProjection(resultCode, data)
            mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    virtualDisplay?.release()
                    virtualDisplay = null
                }
            }, mainHandler)
            setupVirtualDisplay()
        }

        setupFloatingSquare()
        setupEdgeStealthBar()
        if (::floatingView.isInitialized) floatingView.invalidate()
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "linoks_channel"
        val channel = NotificationChannel(channelId, "Linoks Service", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("Linoks працює")
            .setContentText("Натисни на квадратик для відповіді")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notification)
    }

    private fun setupVirtualDisplay() {
        val m = resources.displayMetrics
        imageReader?.close()
        imageReader = ImageReader.newInstance(m.widthPixels, m.heightPixels, PixelFormat.RGBA_8888, 3)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "LinoksScreen", m.widthPixels, m.heightPixels, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, mainHandler
        )
    }

    private fun grabFreshScreenshot(): Bitmap? {
        val reader = imageReader ?: return null
        while (true) {
            val stale = try { reader.acquireNextImage() } catch (e: Exception) { null }
            if (stale != null) stale.close() else break
        }
        mainHandler.post { floatingView.invalidate() }
        Thread.sleep(90)

        var fresh = try { reader.acquireLatestImage() } catch (e: Exception) { null }
        if (fresh == null) {
            Thread.sleep(110)
            fresh = try { reader.acquireLatestImage() } catch (e: Exception) { null }
        }
        if (fresh == null) return null

        return try {
            val plane = fresh.planes.first()
            val rowPadding = plane.rowStride - plane.pixelStride * fresh.width
            val raw = Bitmap.createBitmap(fresh.width + rowPadding / plane.pixelStride, fresh.height, Bitmap.Config.ARGB_8888)
            raw.copyPixelsFromBuffer(plane.buffer)
            val clean = Bitmap.createBitmap(raw, 0, 0, fresh.width, fresh.height)
            if (raw != clean) raw.recycle()
            clean
        } catch (e: Exception) { null } finally { fresh.close() }
    }

    private fun setupEdgeStealthBar() {
        if (::edgeBarView.isInitialized) return
        val d = resources.displayMetrics.density
        val hitW = (24 * d).toInt()
        val barH = (76 * d).toInt()

        val container = FrameLayout(this)
        val line = View(this).apply {
            background = GradientDrawable().apply { setColor(Color.parseColor("#CCFFFFFF")); cornerRadius = 4 * d }
        }
        container.addView(line, FrameLayout.LayoutParams((4 * d).toInt(), barH).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL; rightMargin = (2 * d).toInt()
        })
        edgeBarView = container

        edgeBarParams = WindowManager.LayoutParams(
            hitW, barH, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - hitW
            y = (resources.displayMetrics.heightPixels * 0.76f).toInt()
        }

        var startX = 0f
        edgeBarView.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) startX = e.rawX
            if (e.action == MotionEvent.ACTION_UP && (e.rawX - startX) < -25f && isSquareHidden) revealSquare()
            true
        }
        windowManager.addView(edgeBarView, edgeBarParams)
    }

    private fun hideSquareToEdge() {
        if (isSquareHidden) return
        isSquareHidden = true
        hideAnswer()
        val screenW = resources.displayMetrics.widthPixels
        ValueAnimator.ofInt(floatingParams.x, screenW + 10).apply {
            duration = 200
            addUpdateListener {
                floatingParams.x = it.animatedValue as Int
                try { windowManager.updateViewLayout(floatingView, floatingParams) } catch (e: Exception) {}
            }
            start()
        }
        mainHandler.postDelayed({ if (isSquareHidden) floatingView.visibility = View.GONE }, 210)
    }

    private fun revealSquare() {
        isSquareHidden = false
        val d = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val targetX = screenW - floatingParams.width - (28 * d).toInt()
        floatingParams.x = screenW
        floatingParams.y = edgeBarParams.y
        floatingView.visibility = View.VISIBLE
        try { windowManager.updateViewLayout(floatingView, floatingParams) } catch (e: Exception) {}
        ValueAnimator.ofInt(screenW, targetX).apply {
            duration = 220
            addUpdateListener {
                floatingParams.x = it.animatedValue as Int
                try { windowManager.updateViewLayout(floatingView, floatingParams) } catch (e: Exception) {}
            }
            start()
        }
    }

    private fun setupFloatingSquare() {
        if (::floatingView.isInitialized) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val d = resources.displayMetrics.density
        val sizePx = (64 * d).toInt()
        floatingView = SquareBorderView(this)

        floatingParams = WindowManager.LayoutParams(
            sizePx, sizePx, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 100; y = 300 }

        var initX = 0; var initY = 0; var touchX = 0f; var touchY = 0f
        floatingView.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { initX = floatingParams.x; initY = floatingParams.y; touchX = e.rawX; touchY = e.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    floatingParams.x = initX + (e.rawX - touchX).toInt()
                    floatingParams.y = initY + (e.rawY - touchY).toInt()
                    windowManager.updateViewLayout(floatingView, floatingParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = e.rawX - touchX; val dy = e.rawY - touchY
                    if (abs(dx) < 15 && abs(dy) < 15) {
                        if (!isProcessing) processScreenQuestion()
                    } else if ((floatingParams.x + sizePx) >= (resources.displayMetrics.widthPixels - (24 * d).toInt()) && dx > 25f) {
                        hideSquareToEdge()
                    }
                    true
                }
                else -> false
            }
        }
        windowManager.addView(floatingView, floatingParams)
    }

    private fun processScreenQuestion() {
        isProcessing = true
        floatingView.startLoading()
        hideAnswer()
serviceScope.launch {
try {
val bmp = withContext(Dispatchers.IO) { grabFreshScreenshot() }
if (bmp == null) {
showAnswerTop("Прокрути сторінку або перезапусти Linoks")
return@launch
}
val answer = withContext(Dispatchers.IO) { askGemini(bmp) }
bmp.recycle()
if (!isSquareHidden) showAnswerTop(answer)
} finally {
floatingView.stopLoading()
isProcessing = false
}
}
}
private fun askGemini(bitmap: Bitmap): String {
val prefs = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
val apiKey = prefs.getString("api_key", "") ?: ""
val isRu = prefs.getString("lang", "uk") == "ru"
if (apiKey.isEmpty()) return if (isRu) "Нет API ключа" else "Немає API ключа"
return try {
val scale = if (bitmap.width > 1080) 1080f / bitmap.width else 0.85f
val scaled = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
val stream = ByteArrayOutputStream()
scaled.compress(Bitmap.CompressFormat.JPEG, 85, stream)
val base64Img = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
val host = "generativelanguage" + ".googleapis" + ".com"
val path = "/v1beta/models/gemini-3.5-flash-lite:generateContent"
val conn = URI("https", host, path, "key=$apiKey", null).toURL().openConnection() as HttpURLConnection
conn.requestMethod = "POST"
conn.setRequestProperty("Content-Type", "application/json")
conn.connectTimeout = 15000; conn.readTimeout = 15000; conn.doOutput = true
val langRule = if (isRu) "Отвечай на русском языке." else "Відповідай українською мовою."
val prompt = "Уважно прочитай питання та ВСІ варіанти відповіді на цьому скріншоті. Не вигадуй варіанти, яких немає на екрані! " +
"1) Якщо це тест із варіантами — вибери правильний варіант серед тих, що є на екрані, і перепиши ТОЧНО ту саму літеру (не замінюй A, B, C, D на А, Б, В, Г і навпаки!) у форматі 'Буква - Текст варіанту з екрану'. " +
"2) Якщо це математичний приклад або задача — напиши тільки кінцеве число або результат. " +
"3) Якщо це відкрите питання без варіантів — напиши тільки точну коротку відповідь. Без пояснень. $langRule"
val body = JSONObject().apply {
put("contents", JSONArray().put(JSONObject().apply {
put("parts", JSONArray().apply {
put(JSONObject().put("text", prompt))
put(JSONObject().put("inline_data", JSONObject().apply {
put("mime_type", "image/jpeg"); put("data", base64Img)
}))
})
}))
put("generationConfig", JSONObject().put("temperature", 0.1))
}
conn.outputStream.use { it.write(body.toString().toByteArray()) }
val resp = if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().readText() else conn.errorStream?.bufferedReader()?.readText() ?: "HTTP ${conn.responseCode}"
val json = JSONObject(resp)
if (json.has("error")) return "Помилка API: " + json.getJSONObject("error").optString("message", "Помилка ключа")
json.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text").trim()
} catch (e: Exception) {
"Помилка: ${e.localizedMessage ?: "Збій мережі"}"
}
}
private fun showAnswerTop(text: String) {
hideAnswer()
val tv = TextView(this).apply {
this.text = text; setTextColor(Color.WHITE); textSize = 16f; setPadding(48, 28, 48, 28)
background = GradientDrawable().apply { setColor(Color.parseColor("#F212121A")); cornerRadius = 36f; setStroke(3, Color.parseColor("#668AB4F8")) }
setOnClickListener { hideAnswer() }
}
val params = WindowManager.LayoutParams(
WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 100 }
answerView = tv
windowManager.addView(tv, params)
val r = Runnable { if (answerView === tv) hideAnswer() }
hideRunnable = r
mainHandler.postDelayed(r, 5000)
}
private fun hideAnswer() {
hideRunnable?.let { mainHandler.removeCallbacks(it) }
hideRunnable = null
answerView?.let { try { windowManager.removeView(it) } catch (e: Exception) {}; answerView = null }
}
override fun onDestroy() {
super.onDestroy(); serviceScope.cancel(); hideAnswer()
if (::floatingView.isInitialized) try { windowManager.removeView(floatingView) } catch (e: Exception) {}
if (::edgeBarView.isInitialized) try { windowManager.removeView(edgeBarView) } catch (e: Exception) {}
virtualDisplay?.release(); imageReader?.close(); mediaProjection?.stop()
}
inner class SquareBorderView(context: Context) : FrameLayout(context) {
private var angle = 0f; private var isLoading = false
private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9f }
private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF0B0B0F"); style = Paint.Style.FILL }
private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
duration = 1100; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
addUpdateListener { angle = it.animatedValue as Float; invalidate() }
}
init { setWillNotDraw(false) }
fun startLoading() { isLoading = true; animator.start(); invalidate() }
fun stopLoading() { isLoading = false; animator.cancel(); invalidate() }
override fun dispatchDraw(canvas: Canvas) {
val hex = context.getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE).getString("square_bg_color", "#FF0B0B0F") ?: "#FF0B0B0F"
bgPaint.color = try { Color.parseColor(hex) } catch (e: Exception) { Color.parseColor("#FF0B0B0F") }
starPaint.color = if (hex.equals("#FFF5F5F7", true) || hex.equals("#FFFBC02D", true)) Color.parseColor("#FF0B0B0F") else Color.WHITE
val rect = RectF(5f, 5f, width - 5f, height - 5f)
canvas.drawRoundRect(rect, 28f, 28f, bgPaint)
val cx = width / 2f; val cy = height / 2f; val o = width * 0.28f
val path = Path().apply { moveTo(cx, cy - o); quadTo(cx, cy, cx + o, cy); quadTo(cx, cy, cx, cy + o); quadTo(cx, cy, cx - o, cy); quadTo(cx, cy, cx, cy - o); close() }
canvas.drawPath(path, starPaint)
super.dispatchDraw(canvas)
if (isLoading) {
val matrix = Matrix().apply { setRotate(angle, width / 2f, height / 2f) }
paint.shader = SweepGradient(width / 2f, height / 2f, intArrayOf(Color.TRANSPARENT, Color.parseColor("#4285F4"), Color.parseColor("#9B72CB"), Color.WHITE, Color.TRANSPARENT), null).apply { setLocalMatrix(matrix) }
canvas.drawRoundRect(rect, 28f, 28f, paint)
}
}
}
}
