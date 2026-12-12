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
import ru.taxiassist.core.OfferDetailsParser
import ru.taxiassist.core.ParsedOfferDetails
import ru.taxiassist.data.OrderEntity
import ru.taxiassist.data.TaxiDatabase
import java.text.NumberFormat
import java.util.Locale

/** Reads only visible Yandex Pro accessibility text. Never taps or accepts orders. */
class YandexOfferAccessibilityService : AccessibilityService() {
    private var windowManager: WindowManager? = null
    private var overlay: TextView? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val database by lazy { TaxiDatabase.get(applicationContext) }
    private var lastSignature: String? = null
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
        val root = rootInActiveWindow ?: run { hideOverlay(); return }
        val texts = mutableListOf<String>()
        try { collectText(root, texts) } finally { root.recycle() }
        val content = texts.distinct().joinToString(" · ").take(MAX_CONTENT_LENGTH).trim()
        if (content.isBlank()) {
            hideOverlay()
            return
        }
        val details = OfferDetailsParser.parse(content)
        if (details.explicitFareRub != null || details.pickupKm != null ||
            details.tariff != null || details.surgeMultiplier != null ||
            details.pickupAddress != null || details.destinationAddress != null) recordOffer(details)

        val money = NumberFormat.getNumberInstance(Locale("ru", "RU")).apply { maximumFractionDigits = 0 }
        val lines = mutableListOf("TAXI ASSIST  •  ЯНДЕКС ПРО")
        details.explicitFareRub?.let { lines += "Цена на карточке: ${money.format(it)} ₽" }
        details.tariff?.let { lines += "Тариф: ${it.title}" }
        details.pickupKm?.let { km ->
            lines += "Подача: ${String.format(Locale.US, "%.2f", km)} км${details.pickupMinutes?.let { " · $it мин" } ?: ""}"
        }
        details.tripKm?.let { km ->
            lines += "Поездка: ${String.format(Locale.US, "%.1f", km)} км${details.tripMinutes?.let { " · $it мин" } ?: ""}"
        }
        details.pickupAddress?.let { lines += "A: ${it.take(75)}" }
        details.destinationAddress?.let { lines += "Б: ${it.take(75)}" }
        details.surgeMultiplier?.let { lines += "Коэффициент: ×${money.format(it)}" }
        details.yandexCommissionPercent?.let { lines += "Комиссия Яндекса: ${money.format(it)}%" }
        details.destinationSurchargeRub?.let { lines += "Доплата точки Б: +${money.format(it)} ₽" }
        lines += when {
            details.explicitFareRub != null -> "Цена распознана"
            details.pickupKm != null || details.pickupAddress != null || details.destinationAddress != null -> "Данные карточки считываются"
            else -> "Текст карточки недоступен для чтения"
        }
        lines += "Прогноз прибыли: недостаточно данных"
        showOverlay(lines.joinToString("\n"))
    }

    private fun recordOffer(details: ParsedOfferDetails) {
        val now = System.currentTimeMillis()
        val signature = listOf(details.explicitFareRub, details.pickupKm, details.tariff,
            details.surgeMultiplier, details.destinationSurchargeRub,
            details.pickupAddress, details.destinationAddress).joinToString("|")
        if (lastSignature == signature && now - lastSeenAtMillis < OFFER_DEBOUNCE_MS) return
        lastSignature = signature
        lastSeenAtMillis = now
        serviceScope.launch {
            val fare = details.explicitFareRub
            val since = now - DUPLICATE_WINDOW_MS
            if (fare == null || database.orderDao().countRecentMatchingOffers(fare, since) == 0) {
                database.orderDao().insert(OrderEntity(
                    passengerFareRub = fare,
                    driverAccrualRub = null,
                    totalVehicleKm = null,
                    createdAtMillis = now,
                    status = "OFFERED",
                    tariff = details.tariff?.title,
                    pickupAddress = details.pickupAddress,
                    destinationAddress = details.destinationAddress,
                    pickupKm = details.pickupKm,
                    pickupMinutes = details.pickupMinutes
                ))
            }
        }
    }

    private fun collectText(node: AccessibilityNodeInfo, out: MutableList<String>) {
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try { collectText(child, out) } finally { child.recycle() }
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
            ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 72 }
            try { wm.addView(view, params); overlay = view }
            catch (_: WindowManager.BadTokenException) { return }
            catch (_: SecurityException) { return }
        }
        view.text = message
    }

    private fun hideOverlay() {
        val view = overlay ?: return
        try { windowManager?.removeView(view) }
        catch (_: IllegalArgumentException) { }
        catch (_: SecurityException) { }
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
