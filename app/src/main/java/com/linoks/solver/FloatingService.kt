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
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
import java.net.URL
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

    @Volatile
    private var isProcessing = false

    @Volatile
    private var latestBitmap: Bitmap? = null
    private val bitmapLock = Any()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()

        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra("DATA", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra("DATA")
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
        if (::floatingView.isInitialized) {
            floatingView.invalidate()
        }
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
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels

        imageReader?.close()
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            val image = try { reader.acquireLatestImage() } catch (_: Exception) { null }
            if (image != null) {
                try {
                    val plane = image.planes.first()
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * image.width

                    val raw = Bitmap.createBitmap(
                        image.width + rowPadding / pixelStride,
                        image.height,
                        Bitmap.Config.ARGB_8888
                    )
                    raw.copyPixelsFromBuffer(buffer)
                    val clean = Bitmap.createBitmap(raw, 0, 0, image.width, image.height)
                    if (raw != clean) raw.recycle()

                    synchronized(bitmapLock) {
                        latestBitmap?.recycle()
                        latestBitmap = clean
                    }
                } catch (_: Exception) {
                } finally {
                    image.close()
                }
            }
        }, mainHandler)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "LinoksScreen",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            mainHandler
        )
    }

    private fun setupEdgeStealthBar() {
        if (::edgeBarView.isInitialized) return
        val d = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels

        // Зона захоплення пальцем ширша (24dp), щоб зручно тягнути, а сама лінія тонка (4dp)
        val hitWidth = (24 * d).toInt()
        val barHeight = (76 * d).toInt()

        val container = FrameLayout(this)
        val visibleLine = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CCFFFFFF"))
                cornerRadius = 4 * d
            }
        }
        val lineLp = FrameLayout.LayoutParams((4 * d).toInt(), barHeight).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            rightMargin = (2 * d).toInt()
        }
        container.addView(visibleLine, lineLp)
        edgeBarView = container

        edgeBarParams = WindowManager.LayoutParams(
            hitWidth,
            barHeight,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - hitWidth
            y = (screenH * 0.76f).toInt()
        }

        var startTouchX = 0f
        edgeBarView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startTouchX = event.rawX
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - startTouchX
                    // Якщо потягнули вліво (dx < -25px) — дістаємо квадратик
                    if (dx < -25f && isSquareHidden) {
                        revealSquare()
                    }
                    true
                }
                else -> true
            }
        }

        windowManager.addView(edgeBarView, edgeBarParams)
    }

    private fun hideSquareToEdge() {
        if (isSquareHidden) return
        isSquareHidden = true
        hideAnswer()
        val screenW = resources.displayMetrics.widthPixels
        val sizePx = floatingParams.width

        val anim = ValueAnimator.ofInt(floatingParams.x, screenW + 10).apply {
            duration = 200
            addUpdateListener {
                floatingParams.x = it.animatedValue as Int
                try { windowManager.updateViewLayout(floatingView, floatingParams) } catch (_: Exception) {}
            }
        }
        anim.start()
        mainHandler.postDelayed({
            if (isSquareHidden) {
                floatingView.visibility = View.GONE
            }
        }, 210)
    }

    private fun revealSquare() {
        isSquareHidden = false
        val d = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val sizePx = floatingParams.width
        val targetX = screenW - sizePx - (28 * d).toInt()

        floatingParams.x = screenW
        floatingParams.y = edgeBarParams.y
        floatingView.visibility = View.VISIBLE
        try { windowManager.updateViewLayout(floatingView, floatingParams) } catch (_: Exception) {}

        ValueAnimator.ofInt(screenW, targetX).apply {
            duration = 220
            addUpdateListener {
                floatingParams.x = it.animatedValue as Int
                try { windowManager.updateViewLayout(floatingView, floatingParams) } catch (_: Exception) {}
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
            sizePx, sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 300
        }

        var initialX = 0
        var initialY = 0
var initialTouchX = 0f
var initialTouchY = 0f
floatingView.setOnTouchListener { _, event ->
when (event.action) {
MotionEvent.ACTION_DOWN -> {
initialX = floatingParams.x
initialY = floatingParams.y
initialTouchX = event.rawX
initialTouchY = event.rawY
true
}
MotionEvent.ACTION_MOVE -> {
floatingParams.x = initialX + (event.rawX - initialTouchX).toInt()
floatingParams.y = initialY + (event.rawY - initialTouchY).toInt()
windowManager.updateViewLayout(floatingView, floatingParams)
true
}
MotionEvent.ACTION_UP -> {
val dx = event.rawX - initialTouchX
val dy = event.rawY - initialTouchY
val screenW = resources.displayMetrics.widthPixels
if (abs(dx) < 15 && abs(dy) < 15) {
if (!isProcessing) {
processScreenQuestion()
}
} else {
// Якщо підтягнули квадратик до правого краю біля лінії і штовхнули вправо — ховаємо!
val nearRightEdge = (floatingParams.x + sizePx) >= (screenW - (24 * d).toInt())
if (nearRightEdge && dx > 25f) {
hideSquareToEdge()
}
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
delay(100)
val bitmapCopy: Bitmap? = synchronized(bitmapLock) {
latestBitmap?.copy(Bitmap.Config.ARGB_8888, false)
}
if (bitmapCopy == null) {
showAnswerTop("Перезапусти Linoks у програмі")
return@launch
}
val answer = withContext(Dispatchers.IO) { askGemini(bitmapCopy) }
bitmapCopy.recycle()
if (!isSquareHidden) {
showAnswerTop(answer)
}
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
val targetW = (bitmap.width / 2).coerceAtLeast(360)
val targetH = (bitmap.height / 2).coerceAtLeast(640)
val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
val stream = ByteArrayOutputStream()
scaled.compress(Bitmap.CompressFormat.JPEG, 75, stream)
val base64Img = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
val host = "generativelanguage" + ".googleapis" + ".com"
val path = "/v1beta/models/gemini-3.5-flash-lite:generateContent?key=$apiKey"
val url = URL("https://$host$path")
val conn = url.openConnection() as HttpURLConnection
conn.requestMethod = "POST"
conn.setRequestProperty("Content-Type", "application/json")
conn.connectTimeout = 15000
conn.readTimeout = 15000
conn.doOutput = true
val langRule = if (isRu) "Отвечай на русском языке." else "Відповідай українською мовою."
val prompt = "Подивись на завдання на екрані. Дай відповідь суворо за правилами без жодних зайвих слів і пояснень: " +
"1) Якщо це тест із варіантами відповіді — перепиши ТОЧНО ту саму літеру (не замінюй латинські A, B, C, D на кириличні А, Б, В, Г і навпаки!) у форматі 'Буква - Текст правильного варіанту' (наприклад: D - Індекс або Г - Індекс). " +
"2) Якщо це математичний приклад або задача на обчислення — напиши тільки кінцеве число або результат (наприклад: 4). " +
"3) Якщо це відкрите питання, де треба вписати відповідь — напиши тільки точну коротку відповідь. $langRule"
val body = JSONObject().apply {
put("contents", JSONArray().put(JSONObject().apply {
put("parts", JSONArray().apply {
put(JSONObject().put("text", prompt))
put(JSONObject().put("inline_data", JSONObject().apply {
put("mime_type", "image/jpeg")
put("data", base64Img)
}))
})
}))
}
conn.outputStream.use { it.write(body.toString().toByteArray()) }
val code = conn.responseCode
val responseText = if (code in 200..299) {
conn.inputStream.bufferedReader().readText()
} else {
conn.errorStream?.bufferedReader()?.readText() ?: "HTTP $code"
}
val json = JSONObject(responseText)
if (json.has("error")) {
return "Помилка API: " + json.getJSONObject("error").optString("message", "Помилка ключа")
}
json.getJSONArray("candidates")
.getJSONObject(0)
.getJSONObject("content")
.getJSONArray("parts")
.getJSONObject(0)
.getString("text")
.trim()
} catch (e: Exception) {
"Помилка: ${e.localizedMessage ?: "Збій мережі"}"
}
}
private fun showAnswerTop(text: String) {
hideAnswer()
val bg = GradientDrawable().apply {
setColor(Color.parseColor("#F212121A"))
cornerRadius = 36f
setStroke(3, Color.parseColor("#668AB4F8"))
}
val tv = TextView(this).apply {
this.text = text
setTextColor(Color.WHITE)
textSize = 16f
setPadding(48, 28, 48, 28)
background = bg
setOnClickListener { hideAnswer() }
}
val params = WindowManager.LayoutParams(
WindowManager.LayoutParams.WRAP_CONTENT,
WindowManager.LayoutParams.WRAP_CONTENT,
WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
PixelFormat.TRANSLUCENT
).apply {
gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
y = 100
}
answerView = tv
windowManager.addView(tv, params)
val runnable = Runnable {
if (answerView === tv) {
hideAnswer()
}
}
hideRunnable = runnable
mainHandler.postDelayed(runnable, 5000)
}
private fun hideAnswer() {
hideRunnable?.let { mainHandler.removeCallbacks(it) }
hideRunnable = null
answerView?.let {
try { windowManager.removeView(it) } catch (_: Exception) {}
answerView = null
}
}
override fun onDestroy() {
super.onDestroy()
serviceScope.cancel()
hideAnswer()
if (::floatingView.isInitialized) {
try { windowManager.removeView(floatingView) } catch (: Exception) {}
}
if (::edgeBarView.isInitialized) {
try { windowManager.removeView(edgeBarView) } catch (: Exception) {}
}
virtualDisplay?.release()
imageReader?.close()
mediaProjection?.stop()
synchronized(bitmapLock) {
latestBitmap?.recycle()
latestBitmap = null
}
}
inner class SquareBorderView(context: Context) : FrameLayout(context) {
private var angle = 0f
private var isLoading = false
private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
style = Paint.Style.STROKE
strokeWidth = 9f
}
private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
color = Color.parseColor("#FF0B0B0F")
style = Paint.Style.FILL
}
private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
color = Color.WHITE
style = Paint.Style.FILL
}
private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
duration = 1100
repeatCount = ValueAnimator.INFINITE
interpolator = LinearInterpolator()
addUpdateListener {
angle = it.animatedValue as Float
invalidate()
}
}
init { setWillNotDraw(false) }
fun startLoading() {
isLoading = true
animator.start()
invalidate()
}
fun stopLoading() {
isLoading = false
animator.cancel()
invalidate()
}
override fun dispatchDraw(canvas: Canvas) {
val prefs = context.getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE)
val hex = prefs.getString("square_bg_color", "#FF0B0B0F") ?: "#FF0B0B0F"
bgPaint.color = try { Color.parseColor(hex) } catch (_: Exception) { Color.parseColor("#FF0B0B0F") }
val isLightBg = hex.equals("#FFF5F5F7", true) || hex.equals("#FFFBC02D", true)
starPaint.color = if (isLightBg) Color.parseColor("#FF0B0B0F") else Color.WHITE
val r = 28f
val rect = RectF(5f, 5f, width - 5f, height - 5f)
canvas.drawRoundRect(rect, r, r, bgPaint)
val cx = width / 2f
val cy = height / 2f
val outer = width * 0.28f
val path = Path().apply {
moveTo(cx, cy - outer)
quadTo(cx, cy, cx + outer, cy)
quadTo(cx, cy, cx, cy + outer)
quadTo(cx, cy, cx - outer, cy)
quadTo(cx, cy, cx, cy - outer)
close()
}
canvas.drawPath(path, starPaint)
super.dispatchDraw(canvas)
if (isLoading) {
val matrix = Matrix()
matrix.setRotate(angle, width / 2f, height / 2f)
val gradient = SweepGradient(
width / 2f,
height / 2f,
intArrayOf(Color.TRANSPARENT, Color.parseColor("#4285F4"), Color.parseColor("#9B72CB"), Color.WHITE, Color.TRANSPARENT),
null
)
gradient.setLocalMatrix(matrix)
paint.shader = gradient
canvas.drawRoundRect(rect, r, r, paint)
}
}
}
}
