package ru.taxiassist.capture

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import com.googlecode.tesseract.android.TessBaseAPI

/**
 * User-consented screen capture. Frames are processed in memory/on-device; no video is stored
 * or transmitted. OCR extracts visible multiplier labels; missing values remain unknown.
 */
class MapCoefficientCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private var overlay: TextView? = null
    private var tess: TessBaseAPI? = null
    private val busy = AtomicBoolean(false)
    private var lastRun = 0L
    private var lastText = ""

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        startForeground(NOTIFICATION_ID, notification())
        val resultCode = intent?.getIntExtra(EXTRA_RESULT, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
        if (resultCode != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }
        startCapture(resultCode, data)
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(resultCode, data)
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi
        worker = HandlerThread("taxi-map-ocr").also { it.start() }
        handler = Handler(worker!!.looper)
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader!!.setOnImageAvailableListener({ source ->
            val now = System.currentTimeMillis()
            if (now - lastRun < 1600 || !busy.compareAndSet(false, true)) {
                source.acquireLatestImage()?.close()
                return@setOnImageAvailableListener
            }
            lastRun = now
            val image = source.acquireLatestImage() ?: run { busy.set(false); return@setOnImageAvailableListener }
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val full = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
                full.copyPixelsFromBuffer(buffer)
                val frame = Bitmap.createBitmap(full, 0, 0, width, height)
                full.recycle()
                image.close()
                handler?.post {
                    try { scanFrame(frame) } finally { frame.recycle(); busy.set(false) }
                } ?: run { frame.recycle(); busy.set(false) }
            } catch (_: Exception) {
                image.close()
                busy.set(false)
            }
        }, handler)
        display = projection?.createVirtualDisplay(
            "TaxiAssistMapScan", width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler
        )
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, handler)
        showOverlay("СКАНЕР КАРТЫ\nОжидание коэффициентов…")
    }

    private fun scanFrame(bitmap: Bitmap) {
        try {
            val api = tess ?: createTesseract().also { tess = it }
            api.setImage(bitmap)
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
            val text = api.getUTF8Text().orEmpty()
            val found = parseMultipliers(text)
            val nf = NumberFormat.getNumberInstance(Locale("ru", "RU")).apply { maximumFractionDigits = 2 }
            val lines = listOf("КОЭФФИЦИЕНТЫ НА КАРТЕ") + listOf("Эконом", "Комфорт", "Комфорт+").map { name ->
                "$name: " + (found[name]?.let { "×" + nf.format(it) } ?: "не распознан")
            } + if (found.isEmpty()) listOf("На кадре нет читаемых подписей") else listOf("Обновление в реальном времени")
            val result = lines.joinToString("\n")
            if (result != lastText) { lastText = result; showOverlay(result) }
        } catch (_: Exception) {
            showOverlay("СКАНЕР КАРТЫ\nНе удалось обработать кадр")
        }
    }

    private fun createTesseract(): TessBaseAPI {
        val root = File(filesDir, "tesseract")
        val data = File(root, "tessdata")
        data.mkdirs()
        val trained = File(data, "rus.traineddata")
        if (!trained.exists()) assets.open("tessdata/rus.traineddata").use { input -> trained.outputStream().use(input::copyTo) }
        return TessBaseAPI().also {
            check(it.init(root.absolutePath + File.separator, "rus", TessBaseAPI.OEM_LSTM_ONLY))
        }
    }

    private fun parseMultipliers(raw: String): Map<String, Double> {
        val text = raw.replace(',', '.')
        val result = linkedMapOf<String, Double>()
        val pattern = Regex("(?iu)(эконом|комфорт\\s*\\+|комфорт\\s*плюс|комфорт)[^0-9]{0,18}[×xх]?\\s*([1-5](?:\\.[0-9]{1,2})?)")
        pattern.findAll(text).forEach { m ->
            val label = m.groupValues[1].lowercase(Locale.ROOT)
            val key = when { label.contains("эконом") -> "Эконом"; label.contains("плюс") || label.contains("+") -> "Комфорт+"; else -> "Комфорт" }
            result[key] = m.groupValues[2].toDoubleOrNull() ?: return@forEach
        }
        val reverse = Regex("(?iu)[×xх]\\s*([1-5](?:\\.[0-9]{1,2})?)[^\\p{L}]{0,8}(эконом|комфорт\\s*\\+|комфорт\\s*плюс|комфорт)")
        reverse.findAll(text).forEach { m ->
            val label = m.groupValues[2].lowercase(Locale.ROOT)
            val key = when { label.contains("эконом") -> "Эконом"; label.contains("плюс") || label.contains("+") -> "Комфорт+"; else -> "Комфорт" }
            result[key] = m.groupValues[1].toDoubleOrNull() ?: return@forEach
        }
        return result
    }

    private fun showOverlay(text: String) {
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = overlay ?: TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(18, 13, 18, 13); setBackgroundColor(Color.rgb(21, 38, 61)); elevation = 14f
            isClickable = false; isFocusable = false
        }.also {
            val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
            params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; params.y = 72
            wm.addView(it, params); overlay = it
        }
        view.text = text
    }

    private fun notification(): Notification {
        val channel = "taxi_map_scan"
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(channel, "Сканер коэффициентов", NotificationManager.IMPORTANCE_LOW))
        }
        return NotificationCompat.Builder(this, channel).setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Taxi Assist: сканер карты активен")
            .setContentText("Кадры анализируются локально на устройстве")
            .setOngoing(true).build()
    }

    override fun onDestroy() {
        display?.release(); reader?.close(); projection?.stop()
        tess?.clear(); tess?.recycle(); worker?.quitSafely()
        overlay?.let { try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {} }
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "ru.taxiassist.MAP_SCAN_START"
        const val ACTION_STOP = "ru.taxiassist.MAP_SCAN_STOP"
        const val EXTRA_RESULT = "projection_result"
        const val EXTRA_DATA = "projection_data"
        private const val NOTIFICATION_ID = 7312
    }
}
