package ru.taxiassist.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.hardware.HardwareBuffer
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import ru.taxiassist.core.OfferFareParser
import java.text.NumberFormat
import java.util.Locale

/**
 * Reads Yandex Pro offer text through Accessibility first, then uses an on-device
 * screenshot OCR fallback when the app exposes no fare text. No taps or network transmission.
 */
class YandexOfferAccessibilityService : AccessibilityService() {
    private var windowManager: WindowManager? = null
    private var overlay: TextView? = null
    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private var ocrInProgress = false
    private var lastOcrAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != TARGET_PACKAGE) {
            hideOverlay()
            return
        }

        val root = rootInActiveWindow
        val texts = mutableListOf<String>()
        if (root != null) {
            try {
                collectText(root, texts)
            } finally {
                root.recycle()
            }
        }

        val content = texts.distinct().joinToString(" · ").take(MAX_CONTENT_LENGTH)
        val fare = OfferFareParser.extractFare(content)
        if (fare != null) {
            showOverlay(formatFare(fare, "Цена получена через Accessibility"))
            return
        }

        showOverlay(
            if (content.isBlank()) {
                "TAXI ASSIST  •  ЯНДЕКС ПРО\nТекст карточки недоступен — пробуем распознавание экрана"
            } else {
                "TAXI ASSIST  •  ЯНДЕКС ПРО\nКарточка обнаружена, цена не найдена — пробуем OCR"
            }
        )
        requestOcr(event)
    }

    private fun requestOcr(event: AccessibilityEvent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val now = System.currentTimeMillis()
        if (ocrInProgress || now - lastOcrAt < OCR_INTERVAL_MS) return

        ocrInProgress = true
        lastOcrAt = now

        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val hardwareBuffer = screenshot.hardwareBuffer
                val bitmap = try {
                    Bitmap.wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                        ?.copy(Bitmap.Config.ARGB_8888, false)
                } catch (_: Exception) {
                    null
                } finally {
                    hardwareBuffer.close()
                }

                if (bitmap == null) {
                    ocrInProgress = false
                    showOverlay("TAXI ASSIST\nНе удалось подготовить изображение для OCR")
                    return
                }

                textRecognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        val recognizedText = result.text.take(MAX_CONTENT_LENGTH)
                        val recognizedFare = OfferFareParser.extractFare(recognizedText)
                        if (recognizedFare != null) {
                            showOverlay(formatFare(recognizedFare, "Цена найдена через OCR"))
                        } else {
                            showOverlay(
                                "TAXI ASSIST  •  ЯНДЕКС ПРО\nOCR выполнен, цена не распознана. Нужен снимок карточки для настройки."
                            )
                        }
                    }
                    .addOnFailureListener {
                        showOverlay("TAXI ASSIST\nОшибка распознавания экрана")
                    }
                    .addOnCompleteListener {
                        bitmap.recycle()
                        ocrInProgress = false
                    }
            }

            override fun onFailure(errorCode: Int) {
                ocrInProgress = false
                showOverlay("TAXI ASSIST\nНе удалось получить экран (код $errorCode)")
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= 34) {
                takeScreenshotOfWindow(event.windowId, mainExecutor, callback)
            } else {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, callback)
            }
        } catch (_: Exception) {
            ocrInProgress = false
            showOverlay("TAXI ASSIST\nЗахват экрана недоступен на этом устройстве")
        }
    }

    private fun formatFare(fare: Double, source: String): String {
        val formatted = NumberFormat.getNumberInstance(Locale("ru", "RU")).apply {
            maximumFractionDigits = 0
        }.format(fare)
        return "TAXI ASSIST  •  ЯНДЕКС ПРО\nЦена в карточке: $formatted ₽\n$source\nМаршрут и чистый доход: ожидают распознавания"
    }

    private fun collectText(node: AccessibilityNodeInfo, out: MutableList<String>) {
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                collectText(child, out)
            } finally {
                child.recycle()
            }
        }
    }

    private fun showOverlay(message: String) {
        if (!Settings.canDrawOverlays(this)) return
        val wm = windowManager ?: return
        var view = overlay
        if (view == null) {
            view = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(18, 13, 18, 13)
                setBackgroundColor(Color.rgb(21, 38, 61))
                elevation = 12f
                isClickable = false
                isFocusable = false
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 72
            }
            try {
                wm.addView(view, params)
                overlay = view
            } catch (_: WindowManager.BadTokenException) {
                return
            } catch (_: SecurityException) {
                return
            }
        }
        view.text = message
    }

    private fun hideOverlay() {
        val view = overlay ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: IllegalArgumentException) {
            // The window may already have been removed by the system.
        } catch (_: SecurityException) {
            // Permission can be revoked while the service is active.
        }
        overlay = null
    }

    override fun onInterrupt() = hideOverlay()

    override fun onDestroy() {
        hideOverlay()
        if (::textRecognizer.isInitialized) {
            textRecognizer.close()
        }
        super.onDestroy()
    }

    companion object {
        private const val TARGET_PACKAGE = "ru.yandex.taximeter"
        private const val MAX_CONTENT_LENGTH = 5000
        private const val OCR_INTERVAL_MS = 1500L
    }
}
