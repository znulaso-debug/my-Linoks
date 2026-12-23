package com.linoks.solver

import android.animation.ValueAnimator
import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.IBinder
import android.util.Base64
import android.view.*
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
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
    private var answerView: TextView? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()

        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = intent?.getParcelableExtra("DATA")

        if (resultCode == Activity.RESULT_OK && data != null) {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mpm.getMediaProjection(resultCode, data)
            setupVirtualDisplay()
        }

        setupFloatingSquare()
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
        imageReader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "LinoksScreen",
            metrics.widthPixels,
            metrics.heightPixels,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )
    }

    private fun setupFloatingSquare() {
        if (::floatingView.isInitialized) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val sizePx = (64 * resources.displayMetrics.density).toInt()
        floatingView = SquareBorderView(this)

        val imageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            val uriStr = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE).getString("icon_uri", null)
            if (uriStr != null) {
                try {
                    setImageURI(Uri.parse(uriStr))
                } catch (_: Exception) {
                    setImageResource(android.R.drawable.ic_menu_search)
                }
            } else {
                setImageResource(android.R.drawable.ic_menu_search)
            }
        }
        val pad = (6 * resources.displayMetrics.density).toInt()
        floatingView.setPadding(pad, pad, pad, pad)
        floatingView.addView(imageView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val params = WindowManager.LayoutParams(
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
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(floatingView, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (abs(event.rawX - initialTouchX) < 15 && abs(event.rawY - initialTouchY) < 15) {
                        processScreenQuestion()
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(floatingView, params)
    }

    private fun processScreenQuestion() {
        floatingView.startLoading()
        hideAnswer()

        serviceScope.launch {
            val bitmap = withContext(Dispatchers.IO) { captureScreen() }
            if (bitmap == null) {
                floatingView.stopLoading()
                showAnswerTop("Помилка скріншоту")
                return@launch
            }

            val answer = withContext(Dispatchers.IO) { askGemini(bitmap) }
            floatingView.stopLoading()
            showAnswerTop(answer)
        }
    }

    private fun captureScreen(): Bitmap? {
        val image = imageReader?.acquireLatestImage() ?: return null
        val planes = image.planes
        val buffer = planes[0].buffer
        val pixelStride = planes[0].pixelStride
        val rowStride = planes[0].rowStride
        val rowPadding = rowStride - pixelStride * image.width

        val bitmap = Bitmap.createBitmap(image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(buffer)
        image.close()
        return Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
    }

    private fun askGemini(bitmap: Bitmap): String {
        val apiKey = getSharedPreferences("linoks_prefs", Context.MODE_PRIVATE).getString("api_key", "") ?: ""
        if (apiKey.isEmpty()) return "Немає API ключа"

        return try {
            val scaled = Bitmap.createScaledBitmap(bitmap, bitmap.width / 2, bitmap.height / 2, true)
            val stream = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, stream)
            val base64Img = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)

            val url = URL("https://googleapis.com")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true

            val prompt = "Подивись на питання або тест на екрані. Дай максимально коротку і точну відповідь: тільки букву правильного варіанту (якщо це тест) або одне коротке речення. Без пояснень."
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
            val responseText = conn.inputStream.bufferedReader().readText()
            val json = JSONObject(responseText)
            json.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .trim()
        } catch (e: Exception) {
            "Помилка: ${e.localizedMessage}"
        }
    }

    private fun showAnswerTop(text: String) {
        hideAnswer()
        val tv = TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(36, 24, 36, 24)
            setBackgroundColor(Color.parseColor("#DD1E1E2E"))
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
            y = 80
        }

        answerView = tv
        windowManager.addView(tv, params)
    }

    private fun hideAnswer() {
        answerView?.let {
try { windowManager.removeView(it) } catch (_: Exception) {}
answerView = null
}
}
override fun onDestroy() {
super.onDestroy()
serviceScope.cancel()
hideAnswer()
if (::floatingView.isInitialized) windowManager.removeView(floatingView)
virtualDisplay?.release()
mediaProjection?.stop()
}
inner class SquareBorderView(context: Context) : FrameLayout(context) {
private var angle = 0f
private var isLoading = false
private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
style = Paint.Style.STROKE
strokeWidth = 10f
}
private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
color = Color.parseColor("#CC14141F")
style = Paint.Style.FILL
}
private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
duration = 1200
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
val r = 24f
val rect = RectF(5f, 5f, width - 5f, height - 5f)
canvas.drawRoundRect(rect, r, r, bgPaint)
super.dispatchDraw(canvas)
if (isLoading) {
val matrix = Matrix()
matrix.setRotate(angle, width / 2f, height / 2f)
val gradient = SweepGradient(width / 2f, height / 2f, intArrayOf(Color.TRANSPARENT, Color.CYAN, Color.MAGENTA, Color.TRANSPARENT), null)
gradient.setLocalMatrix(matrix)
paint.shader = gradient
canvas.drawRoundRect(rect, r, r, paint)
}
}
}
}
