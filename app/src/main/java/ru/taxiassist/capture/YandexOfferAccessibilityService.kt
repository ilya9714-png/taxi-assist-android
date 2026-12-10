package ru.taxiassist.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import ru.taxiassist.core.OfferFareParser
import ru.taxiassist.data.OrderEntity
import ru.taxiassist.data.TaxiDatabase
import java.text.NumberFormat
import java.util.Locale

/**
 * Reads visible accessibility text only from Yandex Pro.
 * Automatically journals detected offer fares. It never takes screenshots,
 * presses buttons, accepts trips, or sends captured data over the network.
 */
class YandexOfferAccessibilityService : AccessibilityService() {
    private var windowManager: WindowManager? = null
    private var overlay: TextView? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val database by lazy { TaxiDatabase.get(applicationContext) }
    private var lastSeenFare: Double? = null
    private var lastSeenAtMillis: Long = 0L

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
        if (root == null) {
            hideOverlay()
            return
        }

        val texts = mutableListOf<String>()
        try {
            collectText(root, texts)
        } finally {
            root.recycle()
        }

        val content = texts.distinct().joinToString(" · ").take(MAX_CONTENT_LENGTH)
        val fare = OfferFareParser.extractFare(content)
        if (fare != null) recordOfferFare(fare)

        val message = when {
            content.isBlank() -> "TAXI ASSIST\nКарточка пока не распознана"
            fare != null -> {
                val formatted = NumberFormat.getNumberInstance(Locale("ru", "RU")).apply {
                    maximumFractionDigits = 0
                }.format(fare)
                "TAXI ASSIST  •  ЯНДЕКС ПРО\nЦена предложения: $formatted ₽\nЗаказ записан автоматически"
            }
            else -> "TAXI ASSIST  •  ЯНДЕКС ПРО\nКарточка обнаружена\nЦена не распознана"
        }
        showOverlay(message)
    }

    private fun recordOfferFare(fare: Double) {
        val now = System.currentTimeMillis()
        if (lastSeenFare == fare && now - lastSeenAtMillis < OFFER_DEBOUNCE_MS) return
        lastSeenFare = fare
        lastSeenAtMillis = now

        serviceScope.launch {
            val since = now - DUPLICATE_WINDOW_MS
            if (database.orderDao().countRecentMatchingOffers(fare, since) == 0) {
                database.orderDao().insert(
                    OrderEntity(
                        passengerFareRub = fare,
                        driverAccrualRub = null,
                        totalVehicleKm = null,
                        createdAtMillis = now,
                        status = "OFFERED"
                    )
                )
            }
        }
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
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TARGET_PACKAGE = "ru.yandex.taximeter"
        private const val MAX_CONTENT_LENGTH = 5000
        private const val OFFER_DEBOUNCE_MS = 8_000L
        private const val DUPLICATE_WINDOW_MS = 3 * 60 * 1000L
    }
}
