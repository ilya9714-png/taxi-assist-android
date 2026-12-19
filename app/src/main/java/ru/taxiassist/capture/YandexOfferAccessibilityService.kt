package ru.taxiassist.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.Intent
import android.net.Uri
import android.widget.Button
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
import ru.taxiassist.core.OfferRoute
import ru.taxiassist.core.OfferDetailsParser
import ru.taxiassist.core.OfflineRussianOcr
import ru.taxiassist.core.DrivingRouteLookup
import ru.taxiassist.core.TariffForecastEngine
import ru.taxiassist.core.TariffRateStore
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Reads Yandex Pro offer text through Accessibility first, then uses on-device OCR.
 * The service never taps, accepts, rejects or otherwise controls orders.
 */
class YandexOfferAccessibilityService : AccessibilityService() {
    private var windowManager: WindowManager? = null
    private var overlay: TextView? = null
    private var goButton: Button? = null
    private var goButtonUrl: String? = null
    private var ocrInProgress = false
    private var lastOcrAt = 0L
    private var lastOverlayMessage = ""
    private var routeRequestInProgress = false
    private var lastRouteRequestKey: String? = null
    // Keep the newest distinct offer while an OSRM lookup is running; don't silently drop it.
    private var pendingOfferText: String? = null
    private var returningFromYandexGo = false
    private var lastPassengerFareRub: Int? = null
    private var lastPassengerFareAt = 0L
    private var lastDriverNetRub: Double? = null
    private var lastOfferTariff: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val activePackage = event?.packageName?.toString()
        if (activePackage == YANDEX_GO_PACKAGE) {
            val goRoot = rootInActiveWindow
            val goTexts = mutableListOf<String>()
            if (goRoot != null) {
                try { collectText(goRoot, goTexts) } finally { goRoot.recycle() }
            }
            val goContent = goTexts.distinct().joinToString("\n").take(MAX_CONTENT_LENGTH)
            if (goContent.isNotBlank()) processYandexGoScreen(goContent)
            requestOcr(event)
            return
        }
        if (activePackage != TARGET_PACKAGE) {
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

                CoroutineScope(Dispatchers.IO).launch {
                    val recognizedText = runCatching {
                        OfflineRussianOcr.recognizeBitmap(this@YandexOfferAccessibilityService, bitmap)
                    }.getOrElse { "Ошибка русского OCR: ${it.message ?: "неизвестная ошибка"}" }
                    bitmap.recycle()
                    Handler(Looper.getMainLooper()).post {
                        if (recognizedText.startsWith("Ошибка русского OCR:")) {
                            showOverlay("TAXI ASSIST\\n$recognizedText")
                        } else if (rootInActiveWindow?.packageName?.toString() == YANDEX_GO_PACKAGE) {
                            processYandexGoScreen(recognizedText.take(MAX_CONTENT_LENGTH))
                        } else {
                            processRecognizedOffer(recognizedText.take(MAX_CONTENT_LENGTH))
                        }
                        ocrInProgress = false
                    }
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
        if (text.isBlank()) {
            showOverlay("TAXI ASSIST  •  РУССКИЙ OCR\nНе удалось прочитать текст карточки")
            return
        }
        // Do not interpret the active navigation route (e.g. 11 km / 16 min)
        // as a new offer. Only a card with pickup category, pickup metric and accept action qualifies.
        if (!OfferDetailsParser.isIncomingOffer(text)) {
            hideOverlay()
            return
        }
        val parsed = OfferDetailsParser.parse(text)
        val pickupKm = parsed.pickupKm
        val pickupMinutes = parsed.pickupMinutes
        val selectedTariff = getSharedPreferences("taxi-assist-settings", MODE_PRIVATE)
            .getString("tariff", "Комфорт+") ?: "Комфорт+"
        val tariff = parsed.tariff?.title ?: selectedTariff
        val multiplier = parsed.surgeMultiplier ?: 1.0
        val paidPickupRub = parsed.destinationSurchargeRub ?: 0.0
        val addressPair = if (parsed.pickupAddress != null && parsed.destinationAddress != null) {
            ("Москва, " + parsed.pickupAddress) to ("Москва, " + parsed.destinationAddress)
        } else extractOfferAddresses(text)
        if (pickupKm == null || pickupMinutes == null) {
            showOverlay("TAXI ASSIST  •  OCR РАБОТАЕТ\nПодача и время не распознаны — не буду придумывать цифры.")
            return
        }
        if (addressPair == null) {
            showOverlay("TAXI ASSIST  •  OCR РАБОТАЕТ\nПодача $pickupKm км • $pickupMinutes мин\nАдреса А–Б не распознаны. Увеличь карточку заказа.")
            return
        }
        val rates = TariffRateStore.load(this)
        if (rates == null) {
            showOverlay("TAXI ASSIST\nНе удалось загрузить тарифные ставки")
            return
        }
        val key = addressPair.first + "|" + addressPair.second + "|" + pickupKm + "|" +
            pickupMinutes + "|" + multiplier + "|" + tariff + "|" + paidPickupRub
        if (key == lastRouteRequestKey) return
        if (routeRequestInProgress) {
            pendingOfferText = text
            return
        }
        routeRequestInProgress = true
        lastRouteRequestKey = key
        showOverlay("TAXI ASSIST  •  РУССКИЙ OCR\nА–Б распознаны • подача $pickupKm км / $pickupMinutes мин\nОбновляю тарифы Яндекса и строю маршрут…")

        CoroutineScope(Dispatchers.IO).launch {
            val yandexGoLink = runCatching {
                ru.taxiassist.core.YandexGoLinkBuilder.build(
                    this@YandexOfferAccessibilityService,
                    addressPair.first,
                    addressPair.second,
                    tariff
                )
            }.getOrNull()
            TariffRateStore.refreshPublicMoscowRates(this@YandexOfferAccessibilityService)
            val currentRates = TariffRateStore.load(this@YandexOfferAccessibilityService) ?: rates
            DrivingRouteLookup.estimate(this@YandexOfferAccessibilityService,
                addressPair.first, addressPair.second) { result ->
                Handler(Looper.getMainLooper()).post {
                    routeRequestInProgress = false
                    result.fold(
                        onSuccess = { route ->
                            val forecast = runCatching {
                                TariffForecastEngine.calculate(
                                    OfferRoute(pickupKm, pickupMinutes, route.distanceKm,
                                        route.durationMinutes, multiplier, tariff, paidPickupRub),
                                    currentRates
                                )
                            }.getOrNull()
                            if (forecast == null) {
                                showOverlay("TAXI ASSIST\nНе удалось рассчитать прогноз по текущим ставкам")
                            } else {
                                val money = NumberFormat.getNumberInstance(Locale("ru", "RU")).apply {
                                    maximumFractionDigits = 0
                                }
                                lastDriverNetRub = forecast.driverNetRub
                                lastOfferTariff = tariff
                                val updatedAt = TariffRateStore.publicRatesUpdatedAt(this@YandexOfferAccessibilityService)
                                val rateStatus = if (updatedAt > 0L) "Тариф Яндекса обновлён" else "Публичные ставки из кэша"
                                showOverlay(
                                    "TAXI ASSIST  •  ПРОВЕРКА ЦЕНЫ\nМаршрут распознан • $tariff\n" +
                                        "Запрашиваю ориентировочную цену в Яндекс Go…\n" +
                                        "Расчётная модель: ≈ ${money.format(forecast.passengerFareRub)} ₽ (не цена Яндекса)\n" +
                                        "Тебе чистыми по модели ≈ ${money.format(forecast.driverNetRub)} ₽\n" +
                                        "${money.format(forecast.totalKm)} км • ${forecast.totalMinutes} мин • $rateStatus"
                                )
                                if (yandexGoLink != null) openYandexGoForFare(yandexGoLink)
                                else showOverlay("TAXI ASSIST\nНе удалось построить ссылку Яндекс Go. Проверь адреса и геокодирование.")
                            }
                        },
                        onFailure = {
                            showOverlay("TAXI ASSIST\nНе построен маршрут А–Б: ${it.message ?: "проверь адреса"}")
                            lastRouteRequestKey = null
                        }
                    )
                    val pending = pendingOfferText
                    pendingOfferText = null
                    if (pending != null) processRecognizedOffer(pending)
                }
            }
        }
    }

    /** Opens the passenger route in the installed Yandex Go app; the user must already be signed in there. */
    private fun openYandexGoForFare(url: String) {
        if (returningFromYandexGo) return
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            returningFromYandexGo = true
            startActivity(intent)
            Handler(Looper.getMainLooper()).postDelayed({
                if (returningFromYandexGo && lastPassengerFareAt < System.currentTimeMillis() - 12_000L) {
                    returningFromYandexGo = false
                    showOverlay("TAXI ASSIST\nЯндекс Go не вернул цену автоматически. Проверь маршрут и тариф вручную.")
                }
            }, 12_000L)
        } catch (error: Exception) {
            returningFromYandexGo = false
            showOverlay("TAXI ASSIST\nНе удалось открыть Яндекс Go: ${error.message ?: "ошибка запуска"}")
        }
    }

    private fun processYandexGoScreen(text: String) {
        if (text.isBlank()) return
        when (val screen = ru.taxiassist.core.YandexGoScreenParser.parse(text)) {
            ru.taxiassist.core.YandexGoScreenState.LoginRequired -> {
                returningFromYandexGo = false
                showOverlay("TAXI ASSIST  •  НУЖЕН ВХОД\nВойди в аккаунт в официальном Яндекс Go. После входа вернись к заказу.")
            }
            ru.taxiassist.core.YandexGoScreenState.Waiting -> {
                showOverlay("TAXI ASSIST  •  ЯНДЕКС GO\nМаршрут открыт. Жду цену выбранного тарифа…")
            }
            is ru.taxiassist.core.YandexGoScreenState.Fare -> {
                val amount = screen.amountRub
                lastPassengerFareRub = amount
                lastPassengerFareAt = System.currentTimeMillis()
                val money = NumberFormat.getNumberInstance(Locale("ru", "RU")).format(amount)
                val driverNet = lastDriverNetRub
                val comparison = if (driverNet == null) "" else "\nВодителю по модели: " + NumberFormat.getNumberInstance(Locale("ru", "RU")).format(driverNet) + " ₽"
                showOverlay("TAXI ASSIST  •  ЦЕНА ЯНДЕКС GO\nПассажирская цена: " + money + " ₽" + comparison + "\nТариф: " + lastOfferTariff + "\nВозвращаюсь в Яндекс Про…")
                if (returningFromYandexGo) Handler(Looper.getMainLooper()).postDelayed({
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    returningFromYandexGo = false
                }, 900L)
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

    private fun showOverlay(message: String, routeUrl: String? = null) {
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
        if (!routeUrl.isNullOrBlank() && routeUrl != goButtonUrl) {
            goButton?.let { runCatching { wm.removeView(it) } }
            val button = Button(this).apply {
                text = "ПРОВЕРИТЬ ЦЕНУ В ЯНДЕКС GO"
                isAllCaps = false
                setOnClickListener {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(routeUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure { showOverlay("TAXI ASSIST\\nНе удалось открыть Яндекс Go: ${it.message}") }
                }
            }
            val buttonParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 112
            }
            runCatching { wm.addView(button, buttonParams) }.onSuccess {
                goButton = button
                goButtonUrl = routeUrl
            }
        } else if (routeUrl.isNullOrBlank()) {
            goButton?.let { runCatching { wm.removeView(it) } }
            goButton = null
            goButtonUrl = null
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
        goButton?.let { runCatching { windowManager?.removeView(it) } }
        goButton = null
        goButtonUrl = null
        lastOverlayMessage = ""
    }

    override fun onInterrupt() = hideOverlay()

    override fun onDestroy() {
        hideOverlay()
        super.onDestroy()
    }

    companion object {
        private const val TARGET_PACKAGE = "ru.yandex.taximeter"
        private const val YANDEX_GO_PACKAGE = "ru.yandex.taxi"
        private const val MAX_CONTENT_LENGTH = 5000
        private const val OCR_INTERVAL_MS = 1200L
    }
}
