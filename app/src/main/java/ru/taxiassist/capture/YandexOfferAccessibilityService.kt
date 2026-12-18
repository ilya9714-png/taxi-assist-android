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
import ru.taxiassist.core.TariffForecastEngine
import ru.taxiassist.core.TariffForecastInput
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
        val mapMultipliers = parseTariffMapMultipliers(content)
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
        if (mapMultipliers.isNotEmpty()) {
            lines += "КОЭФФИЦИЕНТЫ НА КАРТЕ"
            listOf("Эконом", "Комфорт", "Комфорт+").forEach { tariffName ->
                val value = mapMultipliers[tariffName]
                lines += "$tariffName: ${value?.let { "×${money.format(it)}" } ?: "не распознан"}"
            }
        } else {
            lines += "Коэффициенты карты: нет доступного текста"
        }
        details.surgeMultiplier?.let { lines += "Коэффициент заказа: ×${money.format(it)}" }
        details.yandexCommissionPercent?.let { lines += "Комиссия Яндекса: ${money.format(it)}%" }
        details.destinationSurchargeRub?.let { lines += "Доплата точки Б: +${money.format(it)} ₽" }
        lines += when {
            details.explicitFareRub != null -> "Цена распознана"
            details.pickupKm != null || details.pickupAddress != null || details.destinationAddress != null -> "Данные карточки считываются"
            else -> "Текст карточки недоступен для чтения"
        }
        lines += buildProfitForecast(details)
        showOverlay(lines.joinToString("\n"))
    }

    /**
     * Reads tariff-labelled multiplier text exposed by Yandex Pro accessibility nodes.
     * If the map is rendered as pixels/canvas, this reports unavailable rather than guessing.
     */
    private fun parseTariffMapMultipliers(text: String): Map<String, Double> {
        val result = linkedMapOf<String, Double>()
        val normalized = text.replace(',', '.')
        val tariff = "(?:комфорт\\s*плюс|комфорт\\s*\\+|комфорт|эконом|эко)"
        val patterns = listOf(
            Regex("(?iu)($tariff)[^\\d×xх]{0,24}[×xх]?\\s*([0-9]+(?:\\.[0-9]+)?)"),
            Regex("(?iu)[×xх]\\s*([0-9]+(?:\\.[0-9]+)?)[^\\p{L}]{0,12}($tariff)")
        )
        for (pattern in patterns) {
            for (match in pattern.findAll(normalized)) {
                val name: String
                val raw: String
                if (match.groupValues[1].firstOrNull()?.isLetter() == true) {
                    name = match.groupValues[1]
                    raw = match.groupValues[2]
                } else {
                    raw = match.groupValues[1]
                    name = match.groupValues[2]
                }
                val key = when {
                    name.contains("плюс", true) || name.contains("+") -> "Комфорт+"
                    name.contains("комфорт", true) -> "Комфорт"
                    else -> "Эконом"
                }
                val value = raw.toDoubleOrNull()?.takeIf { it in 1.0..5.0 } ?: continue
                result[key] = value
            }
        }
        return result
    }

    /**
     * Indicative only: the app cannot see hidden Yandex/park deductions or actual driver accrual.
     * All assumptions are read from the same editable preferences as the main settings screen.
     */
    private fun buildProfitForecast(details: ParsedOfferDetails): String {
        val prefs = getSharedPreferences("taxi-assist-settings", MODE_PRIVATE)
        fun setting(key: String, fallback: Double): Double =
            (prefs.getString(key, fallback.toString())?.replace(',', '.')?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback)

        val tripKm = details.tripKm
        val pickupKm = details.pickupKm ?: 0.0
        val tripMinutes = details.tripMinutes
        val tariff = details.tariff
        val multiplier = details.surgeMultiplier ?: 1.0
        val fare = details.explicitFareRub ?: if (tripKm != null && tripMinutes != null && tariff != null) {
            TariffForecastEngine.calculate(
                TariffForecastInput(tripKm, tripMinutes.toDouble(), tariff, multiplier,
                    details.destinationSurchargeRub ?: 0.0)
            ).estimatedPassengerFareRub
        } else null

        if (fare == null || tripKm == null) return "Прогноз прибыли: недостаточно данных"
        val commissionPercent = (details.yandexCommissionPercent ?: setting("yandexCommission", 23.0))
            .coerceIn(0.0, 100.0)
        val yandexNet = fare * (1.0 - commissionPercent / 100.0)
        val tax = yandexNet * 0.06
        val fuelPerKm = setting("fuelPrice", 65.0) * setting("fuelConsumption", 8.72) / 100.0
        val vehicleKm = tripKm + pickupKm
        val fuel = vehicleKm * fuelPerKm
        val plannedOrders = setting("plannedOrders", 10.0).coerceAtLeast(1.0)
        val fixedPerOrder = (setting("rent", 3500.0) + setting("park", 290.0) +
            setting("insurance", 440.0)) / plannedOrders
        val destinationAccessFee = if (details.destinationAddress != null)
            fare * setting("destinationFee", 4.0).coerceIn(0.0, 100.0) / 100.0 else 0.0
        val profit = yandexNet - tax - fuel - fixedPerOrder - destinationAccessFee
        val money = NumberFormat.getNumberInstance(Locale("ru", "RU")).apply { maximumFractionDigits = 0 }
        val prefix = if (details.explicitFareRub == null) "Оценка по тарифной модели" else "Расчёт по цене карточки"
        return "$prefix: ${money.format(profit)} ₽\n" +
            "После Яндекса и налога, топлива и расходов на смену"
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
