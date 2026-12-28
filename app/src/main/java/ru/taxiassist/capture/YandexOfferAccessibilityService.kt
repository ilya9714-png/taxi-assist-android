package ru.taxiassist.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import ru.taxiassist.core.OfferRoute
import ru.taxiassist.core.OfferDecisionEngine
import ru.taxiassist.core.OfferDecisionStatus
import ru.taxiassist.core.DrivingRouteLookup
import ru.taxiassist.core.TariffForecastEngine
import ru.taxiassist.core.TariffRateStore
import java.text.NumberFormat
import java.util.Locale

/**
 * Reads Yandex Pro offer text through Accessibility first, then uses on-device OCR.
 * The service never taps, accepts, rejects or otherwise controls orders.
 */
class YandexOfferAccessibilityService : AccessibilityService() {
    private var windowManager: WindowManager? = null
    private var overlay: TextView? = null
    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private var ocrInProgress = false
    private var lastOcrAt = 0L
    private var lastOverlayMessage = ""
    private var routeRequestInProgress = false
    private var lastRouteRequestKey: String? = null
    // Keep the newest distinct offer while an OSRM lookup is running; don't silently drop it.
    private var pendingOfferText: String? = null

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

        val content = texts.distinct().joinToString("\n").take(MAX_CONTENT_LENGTH)
        if (content.isNotBlank()) {
            processRecognizedOffer(content)
        } else {
            showOverlay("TAXI ASSIST  •  СКАНИРУЮ ЗАКАЗ\nОжидаю распознавание карточки…")
        }
        // Keep OCR as a fallback/enrichment path even when accessibility exposes partial text.
        requestOcr(event)
    }

    private fun requestOcr(event: AccessibilityEvent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            showOverlay("TAXI ASSIST\nДля OCR требуется Android 11 или новее")
            return
        }
        val now = System.currentTimeMillis()
        if (ocrInProgress || now - lastOcrAt < OCR_INTERVAL_MS) return

        ocrInProgress = true
        lastOcrAt = now

        // On Android 11–13 the display screenshot can include our own overlay.
        // Remove it briefly before capture; Android 14+ captures only Yandex's window.
        val restoreOverlay = Build.VERSION.SDK_INT < 34
        if (restoreOverlay) hideOverlay()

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
                    showOverlay("TAXI ASSIST\nНе удалось обработать снимок экрана")
                    return
                }

                textRecognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        val recognizedText = result.text.take(MAX_CONTENT_LENGTH)
                        // OCR and Accessibility must feed the same offer parser and forecast path.
                        // A visible fare must never short-circuit the A/B route and net-profit estimate.
                        processRecognizedOffer(recognizedText)
                    }
                    .addOnFailureListener {
                        showOverlay("TAXI ASSIST\nОшибка OCR — заказ не рассчитан")
                    }
                    .addOnCompleteListener {
                        bitmap.recycle()
                        ocrInProgress = false
                    }
            }

            override fun onFailure(errorCode: Int) {
                ocrInProgress = false
                showOverlay("TAXI ASSIST\nНе удалось прочитать экран (код $errorCode)")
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
            showOverlay("TAXI ASSIST\nЗахват экрана недоступен")
        }
    }

    private fun processRecognizedOffer(text: String) {
        showOverlay(buildOcrSummary(text))
        val pickupKm = Regex("""(?i)(\d+(?:[.,]\d+)?)\s*км""").find(text)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        val pickupMinutes = Regex("""(?i)(\d+)\s*мин""").find(text)?.groupValues?.get(1)?.toIntOrNull()
        val multiplier = Regex("""(?i)[xх×]\s*(\d+(?:[.,]\d+)?)""").find(text)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        val paidPickupRub = Regex("""(?is)платн\w*\s+подач\w*[^0-9]{0,12}\+?\s*(\d+)\s*(?:₽|руб)""")
            .find(text)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val tariff = when {
            text.contains("Комфорт+", ignoreCase = true) -> "Комфорт+"
            text.contains("Комфорт", ignoreCase = true) -> "Комфорт"
            text.contains("Эконом", ignoreCase = true) -> "Эконом"
            else -> null
        }
        val rates = TariffRateStore.load(this)
        val addresses = extractOfferAddresses(text)
        if (pickupKm == null || pickupMinutes == null || multiplier == null || tariff == null ||
            rates == null || addresses == null) return

        val key = addresses.first + "|" + addresses.second + "|" + pickupKm + "|" + pickupMinutes + "|" + multiplier + "|" + tariff + "|" + paidPickupRub
        if (key == lastRouteRequestKey) return
        if (routeRequestInProgress) {
            // Accessibility and OCR can report the same card repeatedly. Ignore duplicates,
            // but retain the newest different card and process it after the active lookup.
            pendingOfferText = text
            return
        }
        routeRequestInProgress = true
        lastRouteRequestKey = key
        showOverlay("TAXI ASSIST  •  СТРОЮ МАРШРУТ\nСчитаю расстояние А–Б и прогноз стоимости…")

        DrivingRouteLookup.estimate(this, addresses.first, addresses.second) { result ->
            Handler(Looper.getMainLooper()).post {
                routeRequestInProgress = false
                result.fold(
                    onSuccess = { route ->
                        val forecast = runCatching {
                            TariffForecastEngine.calculate(
                                OfferRoute(
                                    pickupKm = pickupKm,
                                    pickupMinutes = pickupMinutes,
                                    tripKm = route.distanceKm,
                                    tripMinutes = route.durationMinutes,
                                    multiplier = multiplier,
                                    tariffName = tariff,
                                    paidPickupRub = paidPickupRub
                                ),
                                rates
                            )
                        }.getOrNull()
                        if (forecast == null) {
                            showOverlay("TAXI ASSIST\nНе удалось рассчитать прогноз — проверь ставки тарифа")
                        } else {
                            val money = NumberFormat.getNumberInstance(Locale("ru", "RU")).apply {
                                maximumFractionDigits = 0
                            }
                            val decision = OfferDecisionEngine.evaluate(forecast)
                            val recommendation = when (decision.status) {
                                OfferDecisionStatus.TAKE -> "РЕКОМЕНДАЦИЯ: БРАТЬ"
                                OfferDecisionStatus.SKIP -> "РЕКОМЕНДАЦИЯ: НЕ БРАТЬ"
                                OfferDecisionStatus.INSUFFICIENT_DATA -> "РЕКОМЕНДАЦИЯ: НЕДОСТАТОЧНО ДАННЫХ"
                            }
                            val hourlyText = decision.netPerHourRub?.let { money.format(it) + " ₽/ч" } ?: "—"
                            val beforeFixedText = decision.netBeforeFixedVehicleCostsRub?.let { money.format(it) + " ₽" } ?: "—"
                            showOverlay(
                                "TAXI ASSIST  •  ПРЕДВАРИТЕЛЬНЫЙ РАСЧЁТ\n" +
                                    recommendation + "\n" +
                                    "Пассажиру ≈ " + money.format(forecast.passengerFareRub) + " ₽\n" +
                                    "До расходов на авто ≈ " + beforeFixedText + "\n" +
                                    "После распределённых расходов ≈ " + money.format(forecast.driverNetRub) + " ₽\n" +
                                    "Доходность: " + hourlyText + " • цель " + money.format(decision.targetPerHourRub) + " ₽/ч\n" +
                                    decision.reason + "\n" +
                                    (if (paidPickupRub > 0) "Платная подача: +" + money.format(paidPickupRub) + " ₽\n" else "") +
                                    money.format(forecast.totalKm) + " км • " + forecast.totalMinutes + " мин • маршрут OSM\n*По введённым ставкам; решение предварительное"
                            )
                        }
                    },
                    onFailure = {
                        showOverlay("TAXI ASSIST\nНе удалось построить маршрут А–Б: " + (it.message ?: "ошибка адреса"))
                        lastRouteRequestKey = null
                    }
                )
                // Process a newer offer captured while this route was being resolved.
                val pending = pendingOfferText
                pendingOfferText = null
                if (pending != null) processRecognizedOffer(pending)
            }
        }
    }

    private fun extractOfferAddresses(text: String): Pair<String, String>? {
        val lines = text.lines().map { it.trim() }
            .filter { it.length >= 5 }
            .filterNot { line ->
                line.matches(Regex("""(?i)^(?:комфорт\+?|эконом|экспресс|\d+(?:[.,]\d+)?\s*км|\d+\s*мин|[xх×]\s*\d+(?:[.,]\d+)?)$"""))
            }

        fun markedAddress(label: Char): String? {
            for (index in lines.indices) {
                val line = lines[index]
                val first = line.firstOrNull()?.uppercaseChar() ?: continue
                if (first != label && !(label == 'A' && first == 'А') && !(label == 'B' && first == 'Б')) continue
                val inline = line.drop(1).trim().trimStart(':', '.', ')', '-')
                val value = if (inline.length >= 5) inline else lines.getOrNull(index + 1)?.trim().orEmpty()
                if (looksLikeAddress(value)) return "Москва, " + value
            }
            return null
        }
        val markedA = markedAddress('A')
        val markedB = markedAddress('B')
        if (markedA != null && markedB != null && markedA != markedB) return markedA to markedB

        // Yandex Pro often exposes route stops as plain text without A/B markers.
        val addressLines = lines.filter(::looksLikeAddress)
            .map { it.removePrefix("Москва,").trim() }
            .distinct()
        if (addressLines.size >= 2) {
            return "Москва, " + addressLines[0] to "Москва, " + addressLines[1]
        }
        return null
    }

    private fun looksLikeAddress(value: String): Boolean {
        val streetPattern = Regex(
            """(?i)(улиц|\bул\.?|бульвар|\bб-р\b|шоссе|проспект|\bпр-т\b|проезд|переулок|набережн|хорд|площадь|аллея|тупик|\bвладен|\bвл\.?\s*\d)"""
        )
        return value.length >= 7 && streetPattern.containsMatchIn(value)
    }

    private fun buildOcrSummary(text: String): String {
        if (text.isBlank()) return "TAXI ASSIST\nOCR не получил текст карточки"

        val pickupKm = Regex("""(?i)(\d+(?:[.,]\d+)?)\s*км""").find(text)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        val pickupMinutes = Regex("""(?i)(\d+)\s*мин""").find(text)?.groupValues?.get(1)?.toIntOrNull()
        val tripKm = Regex("""(?i)(?:маршрут|поездка|расстояние\s*а\s*[—-]\s*б)[^0-9]{0,30}(\d+(?:[.,]\d+)?)\s*км""")
            .find(text)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        val tripMinutes = Regex("""(?i)(?:маршрут|поездка|в пути)[^0-9]{0,35}(\d+)\s*мин""")
            .find(text)?.groupValues?.get(1)?.toIntOrNull()
        val multiplier = Regex("""(?i)[xх×]\s*(\d+(?:[.,]\d+)?)""").find(text)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        val tariff = when {
            text.contains("Комфорт+", ignoreCase = true) -> "Комфорт+"
            text.contains("Комфорт", ignoreCase = true) -> "Комфорт"
            text.contains("Эконом", ignoreCase = true) -> "Эконом"
            else -> null
        }
        val rating = Regex("""(?i)(?:★|рейтинг)?\s*(4[.,]\d{1,2}|5[.,]0{1,2})""").find(text)?.groupValues?.get(1)
        val details = listOfNotNull(
            pickupKm?.let { "Подача $it км" },
            pickupMinutes?.let { "$it мин подачи" },
            tariff,
            multiplier?.let { "×$it" },
            rating?.let { "★$it" },
            tripKm?.let { "Поездка $it км" },
            tripMinutes?.let { "$it мин в пути" }
        )
        val routeReady = pickupKm != null && pickupMinutes != null &&
            tripKm != null && tripMinutes != null && multiplier != null && tariff != null
        if (routeReady) {
            val rates = TariffRateStore.load(this)
            if (rates != null) {
                val forecast = runCatching {
                    TariffForecastEngine.calculate(
                        OfferRoute(pickupKm, pickupMinutes, tripKm, tripMinutes, multiplier, tariff),
                        rates
                    )
                }.getOrNull()
                if (forecast != null) {
                    val money = NumberFormat.getNumberInstance(Locale("ru", "RU")).apply {
                        maximumFractionDigits = 0
                    }
                    return "TAXI ASSIST  •  ПРОГНОЗ\nПассажиру ≈ ${money.format(forecast.passengerFareRub)} ₽\nВодителю чистыми ≈ ${money.format(forecast.driverNetRub)} ₽\n${money.format(forecast.totalKm)} км • ${forecast.totalMinutes} мин"
                }
            }
        }
        val summary = if (details.isEmpty()) "Карточка найдена, поля не извлечены" else details.joinToString(" • ")
        val missing = when {
            tripKm == null || tripMinutes == null -> "Нужны длина и время маршрута А–Б"
            multiplier == null -> "Не найден коэффициент заказа"
            tariff == null -> "Не распознан тариф"
            TariffRateStore.load(this) == null -> "Сначала заполни ставки тарифа в настройках"
            else -> "Не хватает данных для прогноза"
        }
        return "TAXI ASSIST  •  OCR\n$summary\n$missing — прибыль пока не рассчитываю"
    }

    private fun formatFare(fare: Double, source: String): String {
        val formatted = NumberFormat.getNumberInstance(Locale("ru", "RU")).apply {
            maximumFractionDigits = 0
        }.format(fare)
        return "TAXI ASSIST  •  ЗАКАЗ\nЦена: $formatted ₽ • $source\nПроверяю маршрут и удержания"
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
                textSize = 11f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(12, 8, 12, 8)
                background = GradientDrawable().apply {
                    setColor(Color.argb(58, 12, 18, 30))
                    cornerRadius = 16f
                    setStroke(1, Color.argb(65, 255, 255, 255))
                }
                alpha = 0.96f
                maxLines = 4
                isClickable = false
                isFocusable = false
                setShadowLayer(1.5f, 0f, 1f, Color.BLACK)
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP
                x = 0
                y = 38
                width = (resources.displayMetrics.widthPixels * 0.92f).toInt()
            }
            var downRawX = 0f
            var downRawY = 0f
            var startX = 0
            var startY = 0
            view.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = params.x
                        startY = params.y
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = startX + (event.rawX - downRawX).toInt()
                        params.y = (startY + (event.rawY - downRawY).toInt()).coerceAtLeast(0)
                        runCatching { wm.updateViewLayout(view, params) }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                    else -> false
                }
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
        if (message != lastOverlayMessage) {
            view.text = message
            lastOverlayMessage = message
        }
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
        lastOverlayMessage = ""
    }

    override fun onInterrupt() = hideOverlay()

    override fun onDestroy() {
        hideOverlay()
        textRecognizer.close()
        super.onDestroy()
    }

    companion object {
        private const val TARGET_PACKAGE = "ru.yandex.taximeter"
        private const val MAX_CONTENT_LENGTH = 5000
        private const val OCR_INTERVAL_MS = 1200L
    }
}
