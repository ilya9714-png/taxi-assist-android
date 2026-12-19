package ru.taxiassist

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.media.projection.MediaProjectionManager
import ru.taxiassist.capture.MapCoefficientCaptureService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.taxiassist.core.OfflineRussianOcr
import ru.taxiassist.core.OfferDetailsParser
import ru.taxiassist.core.FinancialEngine
import ru.taxiassist.core.OrderFinancialInput
import ru.taxiassist.core.ShiftCostSettings
import ru.taxiassist.core.TariffRates
import ru.taxiassist.core.TariffRateStore
import ru.taxiassist.data.OrderEntity
import ru.taxiassist.data.TaxiDatabase
import ru.taxiassist.data.TrainingOrderEntity
import android.content.Context
import java.io.File
import java.util.UUID
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val Ink = Color(0xFF14213D)
private val Muted = Color(0xFF71809A)
private val CanvasColor = Color(0xFFEAF0FA)
private val CardWhite = Color(0xFFF8FBFF)
private val Orange = Color(0xFFFF7A24)
private val Yellow = Color(0xFFFFC83D)
private val Green = Color(0xFF27B866)
private val Blue = Color(0xFF55B7F5)
private val Violet = Color(0xFF8A78F8)
private val Shadow = Color(0xFFB7C4D8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = TaxiDatabase.get(this)
        lifecycleScope.launch(Dispatchers.IO) { TariffRateStore.refreshPublicMoscowRates(this@MainActivity) }
        setContent {
            val prefs = remember { getSharedPreferences("taxi-assist-settings", MODE_PRIVATE) }
            var dark by remember { mutableStateOf(prefs.getBoolean("dark", false)) }
            MaterialTheme(colorScheme = if (dark) darkColorScheme(
                primary = Orange, onPrimary = Color.White, background = Color(0xFF101826),
                surface = Color(0xFF1B2738), onSurface = Color(0xFFEAF0FA),
                onSurfaceVariant = Color(0xFFB7C3D4), outlineVariant = Color(0xFF3B4A60),
                secondary = Yellow
            ) else lightColorScheme(primary = Orange, onPrimary = Color.White, background = CanvasColor,
                surface = CardWhite, onSurface = Ink, onSurfaceVariant = Muted, secondary = Yellow)) {
                var tab by remember { mutableStateOf("home") }
                val mapCaptureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                    if (result.resultCode == android.app.Activity.RESULT_OK && result.data != null) {
                        val captureIntent = Intent(this@MainActivity, MapCoefficientCaptureService::class.java).apply {
                            action = MapCoefficientCaptureService.ACTION_START
                            putExtra(MapCoefficientCaptureService.EXTRA_RESULT, result.resultCode)
                            putExtra(MapCoefficientCaptureService.EXTRA_DATA, result.data)
                        }
                        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(captureIntent) else startService(captureIntent)
                    }
                }
                var accessibilityEnabled by remember { mutableStateOf(false) }
                var overlayAllowed by remember { mutableStateOf(false) }
                DisposableEffect(this@MainActivity) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            accessibilityEnabled = Settings.Secure.getString(
                                contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                            ).orEmpty().contains("YandexOfferAccessibilityService", ignoreCase = true)
                            overlayAllowed = Settings.canDrawOverlays(this@MainActivity)
                        }
                    }
                    lifecycle.addObserver(observer)
                    onDispose { lifecycle.removeObserver(observer) }
                }
                val orders = remember { mutableStateListOf<OrderEntity>() }
                val money = remember { NumberFormat.getNumberInstance(Locale("ru", "RU")).apply { maximumFractionDigits = 0 } }
                var form by remember { mutableStateOf(false) }
                var fare by remember { mutableStateOf("") }
                var km by remember { mutableStateOf("") }
                var pickupKm by remember { mutableStateOf("0") }
                var factor by remember { mutableStateOf("1.0") }
                var commission by remember { mutableStateOf(prefs.getString("yandexCommission", "23") ?: "23") }
                var minutes by remember { mutableStateOf("") }
                var from by remember { mutableStateOf("") }
                var to by remember { mutableStateOf("") }
                var feedback by remember { mutableStateOf("") }
                var notifications by remember { mutableStateOf(prefs.getBoolean("notifications", true)) }
                var animations by remember { mutableStateOf(prefs.getBoolean("animations", true)) }
                var selectedTariff by remember { mutableStateOf(prefs.getString("tariff", "Комфорт+") ?: "Комфорт+") }
                var showNotifications by remember { mutableStateOf(false) }
                var rent by remember { mutableStateOf(prefs.getString("rent", "3500") ?: "3500") }
                var park by remember { mutableStateOf(prefs.getString("park", "290") ?: "290") }
                var insurance by remember { mutableStateOf(prefs.getString("insurance", "440") ?: "440") }
                var fuelPrice by remember { mutableStateOf(prefs.getString("fuelPrice", "65") ?: "65") }
                var fuelConsumption by remember { mutableStateOf(prefs.getString("fuelConsumption", "8.72") ?: "8.72") }
                var destinationFee by remember { mutableStateOf(prefs.getString("destinationFee", "4") ?: "4") }
                var plannedOrders by remember { mutableStateOf(prefs.getString("plannedOrders", "10") ?: "10") }
                var tariffRates by remember { mutableStateOf(TariffRateStore.load(this@MainActivity)) }
                val costs = remember(rent, park, insurance, fuelPrice, fuelConsumption, destinationFee, plannedOrders) {
                    fun safeAmount(value: String, fallback: Double, maximum: Double = Double.MAX_VALUE): Double =
                        (value.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() } ?: fallback).coerceIn(0.0, maximum)
                    ShiftCostSettings(
                        rentRub = safeAmount(rent, 3500.0),
                        parkFixedRub = safeAmount(park, 290.0),
                        insuranceRub = safeAmount(insurance, 440.0),
                        fuelCostPerKmRub = safeAmount(fuelPrice, 65.0) * safeAmount(fuelConsumption, 8.72) / 100.0,
                        destinationOpenFeeRate = safeAmount(destinationFee, 4.0, 100.0) / 100.0,
                        plannedOrdersPerShift = (plannedOrders.toIntOrNull() ?: 10).coerceIn(1, 1000)
                    )
                }

                LaunchedEffect(Unit) { db.orderDao().observeRecent().collect { rows -> orders.clear(); orders.addAll(rows) } }
                val midnight = remember { Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis }
                val today = orders.filter { it.createdAtMillis >= midnight && it.status == "COMPLETED" }
                val net = today.sumOf { o -> FinancialEngine.calculate(OrderFinancialInput(
                    o.driverAccrualRub ?: 0.0, o.passengerFareRub ?: 0.0, o.yandexCommissionRub,
                    o.parkCommissionRub, o.taxRub, o.totalVehicleKm ?: 0.0, costs)).netProfitRub }

                Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp,
                        modifier = Modifier.shadow(16.dp, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))) {
                        val tabs = listOf(Triple("home", "Главная", Icons.Filled.Home),
                            Triple("journal", "Журнал", Icons.Filled.ReceiptLong),
                            Triple("economy", "Экономика", Icons.Filled.BarChart),
                            Triple("settings", "Настройки", Icons.Filled.Settings))
                        tabs.forEach { (key, label, icon) ->
                            NavigationBarItem(selected = tab == key, onClick = { tab = key },
                                icon = { Icon(icon, null) }, label = { Text(label, maxLines = 1) },
                                colors = NavigationBarItemDefaults.colors(selectedIconColor = Orange, selectedTextColor = Orange,
                                    indicatorColor = if (dark) Color(0xFF49301F) else Color(0xFFFFE6D6), unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant))
                        }
                    }
                }) { padding ->
                    AnimatedContent(tab, modifier = Modifier.padding(padding), transitionSpec = { if (animations) fadeIn() togetherWith fadeOut() else EnterTransition.None togetherWith ExitTransition.None }, label = "tab") { page ->
                        when (page) {
                            "home" -> HomePage(today, orders.size, net, money, form, { form = !form },
                                fare, { fare = it }, km, { km = it }, pickupKm, { pickupKm = it }, selectedTariff, { selectedTariff = it; prefs.edit().putString("tariff", it).apply() },
                                factor, { factor = it }, commission, { commission = it; prefs.edit().putString("yandexCommission", it).apply() }, minutes, { minutes = it },
                                from, { from = it }, to, { to = it }, feedback, {
                                    fun n(s: String) = s.trim().replace(',', '.').toDoubleOrNull()
                                    val f = n(fare); val d = n(km); val p = n(pickupKm) ?: Double.NaN
                                    val mult = n(factor); val pct = n(commission); val mins = n(minutes)
                                    if (f == null || d == null || mult == null || pct == null ||
                                        !f.isFinite() || !d.isFinite() || !p.isFinite() || !mult.isFinite() || !pct.isFinite() ||
                                        f <= 0 || d <= 0 || p < 0 || mult !in 1.0..5.0 || pct !in 0.0..100.0 ||
                                        (minutes.isNotBlank() && (mins == null || !mins.isFinite() || mins < 0))) {
                                        feedback = "Проверь цену, километры, коэффициент и комиссию."
                                    } else {
                                        val yandex = f * pct / 100.0
                                        val tax = (f - yandex) * 0.06
                                        lifecycleScope.launch {
                                            db.orderDao().insert(OrderEntity(createdAtMillis = System.currentTimeMillis(),
                                                passengerFareRub = f, driverAccrualRub = f, totalVehicleKm = d + p,
                                                status = "COMPLETED", yandexCommissionRub = yandex, taxRub = tax,
                                                tariff = selectedTariff, pickupAddress = from.ifBlank { null },
                                                destinationAddress = to.ifBlank { null }, pickupKm = p, tripKm = d,
                                                tripMinutes = mins?.toInt(), surgeMultiplier = mult))
                                            fare = ""; km = ""; pickupKm = "0"; factor = "1.0"; minutes = ""; from = ""; to = ""
                                            feedback = "Сохранено в журнал · коэффициент " + mult
                                        }
                                    }
                                }, { tab = "journal" }, { tab = "training" }, { showNotifications = true })
                            "training" -> TrainingLabPage(this@MainActivity, db, costs, selectedTariff, commission)
                            "journal" -> JournalPage(orders, money) { order ->
                                val uri = Uri.parse("https://www.google.com/maps/dir/?api=1&origin=" +
                                    Uri.encode(order.pickupAddress ?: "") + "&destination=" + Uri.encode(order.destinationAddress ?: ""))
                                startActivity(Intent(Intent.ACTION_VIEW, uri))
                            }
                            "economy" -> EconomyPage(today, net, money, costs, selectedTariff, commission)
                            else -> SettingsPage(
                                notifications, { notifications = it; prefs.edit().putBoolean("notifications", it).apply() },
                                animations, { animations = it; prefs.edit().putBoolean("animations", it).apply() }, dark,
                                { dark = it; prefs.edit().putBoolean("dark", it).apply() },
                                rent, { rent = it; prefs.edit().putString("rent", it).apply() },
                                park, { park = it; prefs.edit().putString("park", it).apply() },
                                insurance, { insurance = it; prefs.edit().putString("insurance", it).apply() },
                                fuelPrice, { fuelPrice = it; prefs.edit().putString("fuelPrice", it).apply() },
                                fuelConsumption, { fuelConsumption = it; prefs.edit().putString("fuelConsumption", it).apply() },
                                destinationFee, { destinationFee = it; prefs.edit().putString("destinationFee", it).apply() },
                                plannedOrders, { plannedOrders = it; prefs.edit().putString("plannedOrders", it).apply() },
                                commission, { commission = it; prefs.edit().putString("yandexCommission", it).apply() },
                                tariffRates,
                                { rates -> if (TariffRateStore.save(this@MainActivity, rates)) { tariffRates = rates; true } else false },
                                accessibilityEnabled, overlayAllowed,
                                { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                                { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName))) },
                                { val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                    mapCaptureLauncher.launch(manager.createScreenCaptureIntent()) },
                                { startService(Intent(this@MainActivity, MapCoefficientCaptureService::class.java).setAction(MapCoefficientCaptureService.ACTION_STOP)) },
                                {
                                    val goIntent = packageManager.getLaunchIntentForPackage("ru.yandex.taxi")
                                    if (goIntent != null) {
                                        goIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        startActivity(goIntent)
                                    } else {
                                        feedback = "Установи Яндекс Go из официального магазина приложений."
                                    }
                                }
                            )
                        }
                    }
                }
                if (showNotifications) AlertDialog(
                    onDismissRequest = { showNotifications = false },
                    title = { Text("Уведомления") },
                    text = { Text(if (notifications) "Уведомления включены. Новых уведомлений пока нет." else "Уведомления отключены в настройках.") },
                    confirmButton = { TextButton(onClick = { showNotifications = false }) { Text("Закрыть") } }
                )
            }
        }
    }
}

@Composable private fun HomePage(
    today: List<OrderEntity>, total: Int, net: Double, money: NumberFormat,
    form: Boolean, toggle: () -> Unit, fare: String, setFare: (String) -> Unit,
    km: String, setKm: (String) -> Unit, pickupKm: String, setPickupKm: (String) -> Unit, selectedTariff: String, setSelectedTariff: (String) -> Unit,
    factor: String, setFactor: (String) -> Unit, commission: String, setCommission: (String) -> Unit,
    minutes: String, setMinutes: (String) -> Unit, from: String, setFrom: (String) -> Unit,
    to: String, setTo: (String) -> Unit, feedback: String, save: () -> Unit, journal: () -> Unit,
    openTraining: () -> Unit, onNotifications: () -> Unit
) {
    val revenue = today.sumOf { it.passengerFareRub ?: 0.0 }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(top = 16.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SoftIcon(Icons.Filled.LocalTaxi)
                Column { Text("Taxi Assist", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge); Text("Помощник водителя", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
            }
            SoftIcon(Icons.Filled.NotificationsNone, onClick = onNotifications)
        }
        Text("Добрый день! 👋", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineMedium)
        OutlinedButton(onClick = openTraining, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Filled.DocumentScanner, null); Spacer(Modifier.width(8.dp)); Text("Тренажёр заказов · анализ скриншотов") }
        SoftCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.DocumentScanner, null, tint = Orange, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f)) {
                    Text("Автоматическое чтение заказов", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                    Text("Яндекс Про · настройка разрешений в разделе «Настройки»",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Box(Modifier.fillMaxWidth().shadow(12.dp, RoundedCornerShape(26.dp)).background(
            androidx.compose.ui.graphics.Brush.linearGradient(listOf(Orange, Yellow)), RoundedCornerShape(26.dp)).padding(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Выручка сегодня", color = Color.White.copy(alpha = .92f))
                Text(money.format(revenue) + " ₽", color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold)
                Text("Чистый доход · оценка " + money.format(net) + " ₽", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("По данным " + today.size + " поездок", color = Color.White.copy(alpha = .88f), style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Metric("Поездки", today.size.toString(), Icons.Filled.LocalTaxi, Modifier.weight(1f))
            Metric("Пробег", money.format(today.sumOf { it.totalVehicleKm ?: 0.0 }) + " км", Icons.Filled.Route, Modifier.weight(1f))
            Metric("В журнале", total.toString(), Icons.Filled.ReceiptLong, Modifier.weight(1f))
        }
        Button(onClick = toggle, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(17.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Orange), contentPadding = PaddingValues(15.dp)) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text(if (form) "Скрыть форму" else "Добавить поездку вручную")
        }
        if (form) SoftCard {
            Text("Новая поездка · $selectedTariff", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
            Text("Цена вводится фактическая. Коэффициент сохраняется для анализа и повторно цену не умножает. Комиссия Яндекса редактируется: сверяй её с отчётом Яндекс Про.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            var tariffMenu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { tariffMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Тариф: $selectedTariff") }
                DropdownMenu(expanded = tariffMenu, onDismissRequest = { tariffMenu = false }) {
                    listOf("Эконом", "Комфорт", "Комфорт+").forEach { option ->
                        DropdownMenuItem(text = { Text(option) }, onClick = { setSelectedTariff(option); tariffMenu = false })
                    }
                }
            }
            Field("Цена пассажира, ₽", fare, setFare, KeyboardType.Decimal)
            Field("Пробег поездки, км", km, setKm, KeyboardType.Decimal)
            Field("Подача, км", pickupKm, setPickupKm, KeyboardType.Decimal)
            Field("Коэффициент (уже учтён в цене)", factor, setFactor, KeyboardType.Decimal)
            Field("Комиссия Яндекса, %", commission, setCommission, KeyboardType.Decimal)
            Field("Время поездки, мин", minutes, setMinutes, KeyboardType.Number)
            Field("Откуда", from, setFrom)
            Field("Куда", to, setTo)
            Button(onClick = save, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Orange)) { Text("Сохранить в журнал") }
            if (feedback.isNotBlank()) Text(feedback, color = if (feedback.startsWith("Сохранено")) Green else Orange, style = MaterialTheme.typography.bodySmall)
        }
        SoftCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Последние поездки", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                TextButton(onClick = journal) { Text("Все", color = Orange) }
            }
            today.take(2).forEach { o -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text((o.tripKm ?: 0.0).toString() + " км · ×" + o.surgeMultiplier, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(money.format(o.passengerFareRub ?: 0.0) + " ₽", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            } }
            if (today.isEmpty()) Text("Добавленные поездки появятся здесь.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}


@Composable private fun TrainingLabPage(context: Context, db: TaxiDatabase, costs: ShiftCostSettings, defaultTariff: String, defaultCommission: String) {
    val scope = rememberCoroutineScope()
    val money = remember { NumberFormat.getNumberInstance(Locale("ru", "RU")).apply { maximumFractionDigits = 0 } }
    val history = remember { mutableStateListOf<TrainingOrderEntity>() }
    var screenshotPath by remember { mutableStateOf("") }
    var rawText by remember { mutableStateOf("") }
    var pickup by remember { mutableStateOf("") }
    var destination by remember { mutableStateOf("") }
    var tariff by remember(defaultTariff) { mutableStateOf(defaultTariff) }
    var tariffExpanded by remember { mutableStateOf(false) }
    var pickupKm by remember { mutableStateOf("0") }
    var tripKm by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("") }
    var factor by remember { mutableStateOf("1.0") }
    var fare by remember { mutableStateOf("") }
    var commission by remember(defaultCommission) { mutableStateOf(defaultCommission) }
    var message by remember { mutableStateOf("Скриншоты обрабатываются локально на телефоне.") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { db.trainingOrderDao().observeAll().collect { rows -> history.clear(); history.addAll(rows) } }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                message = "Распознаю изображение офлайн…"
                try {
                    val dir = File(context.filesDir, "training-screenshots").apply { mkdirs() }
                    val imageFile = File(dir, "offer-${UUID.randomUUID()}.jpg")
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            imageFile.outputStream().use { output -> input.copyTo(output) }
                        } ?: error("Не удалось прочитать изображение")
                    }
                    val text = OfflineRussianOcr.recognize(context, imageFile)
                    val parsed = OfferDetailsParser.parse(text)
                    rawText = text
                    pickup = parsed.pickupAddress.orEmpty()
                    destination = parsed.destinationAddress.orEmpty()
                    tariff = parsed.tariff?.title ?: "Комфорт+"
                    pickupKm = parsed.pickupKm?.toString() ?: "0"
                    tripKm = parsed.tripKm?.toString().orEmpty()
                    minutes = parsed.tripMinutes?.toString().orEmpty()
                    factor = parsed.surgeMultiplier?.toString() ?: "1.0"
                    fare = parsed.explicitFareRub?.toString().orEmpty()
                    commission = parsed.yandexCommissionPercent?.toString() ?: commission
                    screenshotPath = imageFile.absolutePath
                    message = if (destination.isBlank()) "Точка Б не распознана. Введи адрес назначения вручную — без него тест не сохранится."
                        else "Распознано. Проверь поля и исправь ошибки перед сохранением."
                } catch (e: Exception) {
                    message = "Ошибка распознавания: ${e.message ?: "неизвестная ошибка"}"
                } finally { busy = false }
            }
        }
    }

    fun number(value: String): Double? = value.trim().replace(',', '.').toDoubleOrNull()
    val fareValue = number(fare) ?: 0.0
    val kmValue = number(tripKm) ?: 0.0
    val pickupValue = number(pickupKm) ?: Double.NaN
    val factorValue = number(factor) ?: Double.NaN
    val commissionValue = number(commission) ?: Double.NaN
    val estimatedNet = fareValue * (1.0 - commissionValue / 100.0) * 0.94 -
        fareValue * costs.destinationOpenFeeRate -
        (kmValue + pickupValue) * costs.fuelCostPerKmRub - costs.fixedCostPerOrderRub

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(top = 18.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Тренажёр заказов", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineMedium)
        Text("Отдельная тестовая база. Эти примеры не попадут в журнал реальных поездок и экономику смены.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        SoftCard {
            Button(onClick = { imagePicker.launch("image/*") }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Orange)) {
                Icon(Icons.Filled.AddPhotoAlternate, null); Spacer(Modifier.width(8.dp))
                Text(if (busy) "Распознавание…" else "Загрузить скриншот предложения")
            }
            Text(message, color = if (message.startsWith("Ошибка")) Orange else Muted, style = MaterialTheme.typography.bodySmall)
            if (screenshotPath.isNotBlank()) Text("Изображение сохранено локально", color = Green, style = MaterialTheme.typography.labelSmall)
        }
        SoftCard {
            Text("Проверь распознанные данные", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            if (fare.isBlank() || tripKm.isBlank()) {
                Text("На входящей карточке часто видны только расстояние и время подачи. Цена пассажира и полный пробег поездки могут отсутствовать — их нужно внести вручную, приложение не подставляет выдуманные значения.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Field("Точка А", pickup, { pickup = it })
            Field("Точка Б · обязательно", destination, { destination = it })
            Box {
                OutlinedButton(onClick = { tariffExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Тариф: $tariff")
                }
                DropdownMenu(expanded = tariffExpanded, onDismissRequest = { tariffExpanded = false }) {
                    listOf("Эконом", "Комфорт", "Комфорт+").forEach { item ->
                        DropdownMenuItem(text = { Text(item) }, onClick = { tariff = item; tariffExpanded = false })
                    }
                }
            }
            Field("Пробег поездки, км", tripKm, { tripKm = it }, KeyboardType.Decimal)
            Field("Подача, км", pickupKm, { pickupKm = it }, KeyboardType.Decimal)
            Field("Время поездки, мин", minutes, { minutes = it }, KeyboardType.Number)
            Field("Коэффициент", factor, { factor = it }, KeyboardType.Decimal)
            Field("Цена заказа, ₽", fare, { fare = it }, KeyboardType.Decimal)
            Field("Комиссия Яндекса, %", commission, { commission = it }, KeyboardType.Decimal)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text("Оценка чистого дохода: ${money.format(estimatedNet)} ₽", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            Text("Модель: комиссия Яндекса + налог 6% после комиссии + точка Б ${costs.destinationOpenFeeRate * 100}% + топливо по сохранённой цене литра + ${money.format(costs.fixedCostPerOrderRub)} ₽ фиксированных расходов на заказ. Это оценка, не подтверждённое начисление.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Button(onClick = {
                val minutesValue = minutes.toIntOrNull() ?: return@Button
                scope.launch {
                    db.trainingOrderDao().insert(TrainingOrderEntity(
                        createdAtMillis = System.currentTimeMillis(), screenshotPath = screenshotPath,
                        rawOcrText = rawText, pickupAddress = pickup.trim().ifBlank { null },
                        destinationAddress = destination.trim(), tariff = tariff, pickupKm = pickupValue,
                        tripKm = kmValue, tripMinutes = minutesValue, surgeMultiplier = factorValue,
                        passengerFareRub = fareValue, yandexCommissionPercent = commissionValue,
                        estimatedNetRub = estimatedNet
                    ))
                    message = "Тестовый заказ сохранён в лаборатории."
                }
            }, enabled = screenshotPath.isNotBlank() && destination.isNotBlank() && fareValue.isFinite() && fareValue > 0.0 &&
                kmValue.isFinite() && kmValue > 0.0 && pickupValue.isFinite() && pickupValue >= 0.0 &&
                (minutes.toIntOrNull()?.let { it >= 0 } == true) &&
                factorValue in 1.0..5.0 && commissionValue in 0.0..100.0,
                modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Orange)) {
                Text("Сохранить тестовый заказ")
            }
            if (rawText.isNotBlank()) {
                var showRaw by remember { mutableStateOf(false) }
                TextButton(onClick = { showRaw = !showRaw }) { Text(if (showRaw) "Скрыть распознанный текст" else "Показать распознанный текст") }
                if (showRaw) {
                    Box(Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                        Text(rawText, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        SoftCard {
            Text("История лаборатории · ${history.size}", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            if (history.isEmpty()) Text("Сохранённых тестов пока нет.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            history.take(30).forEach { item ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("${item.pickupAddress ?: "Точка А не указана"} → ${item.destinationAddress}", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text("${item.tariff} · ${item.tripKm} км · ${money.format(item.passengerFareRub)} ₽ · оценка ${money.format(item.estimatedNetRub)} ₽",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}


@Composable private fun JournalPage(orders: List<OrderEntity>, money: NumberFormat, onMap: (OrderEntity) -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp).padding(top = 18.dp)) {
        Text("Журнал поездок", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineMedium)
        Text(orders.size.toString() + " записей · новые сверху", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        if (orders.isEmpty()) SoftCard { Text("Пока поездок нет", color = MaterialTheme.colorScheme.onSurface); Text("Добавь поездку на главной странице.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(orders, key = { it.id }) { o ->
                SoftCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SoftIcon(Icons.Filled.LocalTaxi)
                            Column { Text(SimpleDateFormat("HH:mm", Locale("ru", "RU")).format(o.createdAtMillis), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold); Text(o.tariff ?: "Комфорт+", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                        }
                        Text(money.format(o.passengerFareRub ?: 0.0) + " ₽", color = Green, fontWeight = FontWeight.Bold)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Line("Маршрут", (o.pickupAddress ?: "Точка А") + " → " + (o.destinationAddress ?: "Точка Б"))
                    Line("Расстояние", (o.tripKm ?: o.totalVehicleKm ?: 0.0).toString() + " км · подача " + (o.pickupKm ?: 0.0) + " км")
                    Line("Коэффициент", "×" + o.surgeMultiplier)
                    Line("Комиссия Яндекса", money.format(o.yandexCommissionRub) + " ₽")
                    Line("После комиссии", money.format((o.driverAccrualRub ?: 0.0) - o.yandexCommissionRub) + " ₽")
                    if (o.pickupAddress != null || o.destinationAddress != null) TextButton(onClick = { onMap(o) }) { Icon(Icons.Filled.Map, null); Text("Маршрут") }
                }
            }
        }
    }
}

@Composable private fun EconomyPage(orders: List<OrderEntity>, net: Double, money: NumberFormat,
    costs: ShiftCostSettings, tariff: String, commissionPercent: String) {
    val revenue = orders.sumOf { it.passengerFareRub ?: 0.0 }
    val commission = orders.sumOf { it.yandexCommissionRub }
    val tax = orders.sumOf { it.taxRub }
    val fuel = orders.sumOf { (it.totalVehicleKm ?: 0.0) * costs.fuelCostPerKmRub }
    val fixed = orders.size * costs.fixedCostPerOrderRub
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(top = 18.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Экономика смены", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineMedium)
        Text("Выручка, удержания и расходы", color = MaterialTheme.colorScheme.onSurfaceVariant)
        SoftCard {
            Text("Итог за сегодня", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Donut(Modifier.size(220.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(money.format(net) + " ₽", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineMedium)
                    Text("Чистый доход", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        SoftCard {
            EconLine("Выручка", revenue, Orange, money)
            EconLine("Комиссия Яндекса", commission, Yellow, money)
            EconLine("Открытие точки Б · ${money.format(costs.destinationOpenFeeRate * 100)}%", revenue * costs.destinationOpenFeeRate, Orange, money)
            EconLine("Налог · модель 6%", tax, Violet, money)
            EconLine("Топливо · оценка", fuel, Blue, money)
            EconLine("Фиксированные расходы", fixed, Muted, money)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Line("Чистый доход", money.format(net) + " ₽")
        }
        SoftCard {
            Text("Параметры модели", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            Line("Тариф по умолчанию", tariff)
            Line("Комиссия Яндекса", "$commissionPercent% · редактируется")
            Line("Налог", "6% после комиссии")
            Line("Топливо", "${money.format(costs.fuelCostPerKmRub)} ₽/км")
            Line("Аренда + парк + страховка", "${money.format(costs.fixedShiftCostsRub)} ₽ / смена")
            Line("Распределение", "на ${costs.plannedOrdersPerShift} заказов")
            Line("Точка Б", "${money.format(costs.destinationOpenFeeRate * 100)}% от цены пассажира")
            Text("Расчётная модель, не оферта Яндекса. Сверяй удержания с отчётом парка.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable private fun SettingsPage(notifications: Boolean, setNotifications: (Boolean) -> Unit,
    animations: Boolean, setAnimations: (Boolean) -> Unit, dark: Boolean, setDark: (Boolean) -> Unit,
    rent: String, setRent: (String) -> Unit, park: String, setPark: (String) -> Unit,
    insurance: String, setInsurance: (String) -> Unit, fuelPrice: String, setFuelPrice: (String) -> Unit,
    fuelConsumption: String, setFuelConsumption: (String) -> Unit, destinationFee: String, setDestinationFee: (String) -> Unit,
    plannedOrders: String, setPlannedOrders: (String) -> Unit, commission: String, setCommission: (String) -> Unit,
    rates: TariffRates?, saveRates: (TariffRates) -> Boolean,
    accessibilityEnabled: Boolean, overlayAllowed: Boolean,
    accessibility: () -> Unit, overlay: () -> Unit, startMapScan: () -> Unit, stopMapScan: () -> Unit,
    openYandexGo: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(top = 18.dp, bottom = 36.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Настройки", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineMedium)
        SoftCard {
            Text("Чтение предложений Яндекс Про", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
            Text("1. Служба доступности читает текст, который Яндекс Про передаёт Android. Она не нажимает кнопки и не принимает заказы.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Setting(Icons.Filled.Accessibility, "Служба доступности") {
                TextButton(onClick = accessibility) { Text(if (accessibilityEnabled) "Включена" else "Включить") }
            }
            Text(if (accessibilityEnabled) "Статус: разрешение включено" else "Статус: служба пока выключена",
                color = if (accessibilityEnabled) Green else Orange, style = MaterialTheme.typography.labelSmall)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text("2. Разреши отображение плашки поверх Яндекс Про.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Setting(Icons.Filled.FlashOn, "Показывать поверх окон") {
                TextButton(onClick = overlay) { Text(if (overlayAllowed) "Разрешено" else "Разрешить") }
            }
            Text(if (overlayAllowed) "Статус: показ поверх окон разрешён" else "Статус: нет разрешения на плашку",
                color = if (overlayAllowed) Green else Orange, style = MaterialTheme.typography.labelSmall)
            Button(onClick = startMapScan, enabled = overlayAllowed, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Orange)) { Text("Разрешить захват экрана и включить сканер") }
            OutlinedButton(onClick = stopMapScan, modifier = Modifier.fillMaxWidth()) { Text("Остановить сканер") }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text("3. Сканер карты запрашивает системное разрешение Android на захват экрана. Изображение обрабатывается локально: видео не сохраняется и не отправляется на сервер.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        SoftCard {
            Text("Аккаунт Яндекс Go", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
            Text("Войди в свой аккаунт непосредственно в официальном приложении Яндекс Go. Taxi Assist не получает и не хранит пароль, SMS-коды или токены.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Button(onClick = openYandexGo, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Orange)) {
                Icon(Icons.Filled.Login, null)
                Spacer(Modifier.width(8.dp))
                Text("Открыть Яндекс Go и войти")
            }
            Text("После входа вернись в Taxi Assist. При проверке заказа приложение откроет маршрут в той же сессии Яндекс Go.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        SoftCard {
            Text("Уведомления", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Setting(Icons.Filled.Notifications, "Уведомления") { Switch(notifications, setNotifications, modifier = Modifier.semantics { contentDescription = "Переключатель уведомлений" }) }
        }
        SoftCard {
            Text("Расходы и удержания · сохраняются на устройстве", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Field("Аренда за смену, ₽", rent, setRent, KeyboardType.Decimal)
            Field("Комиссия парка за смену, ₽", park, setPark, KeyboardType.Decimal)
            Field("Страховка за смену, ₽", insurance, setInsurance, KeyboardType.Decimal)
            Field("Цена 1 литра топлива, ₽", fuelPrice, setFuelPrice, KeyboardType.Decimal)
            Field("Расход топлива, л/100 км", fuelConsumption, setFuelConsumption, KeyboardType.Decimal)
            Field("Комиссия Яндекса, %", commission, setCommission, KeyboardType.Decimal)
            Field("Открытие точки Б, %", destinationFee, setDestinationFee, KeyboardType.Decimal)
            Field("Заказов на смену для распределения фиксированных расходов", plannedOrders, setPlannedOrders, KeyboardType.Number)
            Text("Текущая стоимость топлива рассчитывается из цены литра и расхода автомобиля. Значения можно корректировать вручную.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        SoftCard {
            Text("Ставки тарифа для прогноза", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
            Text("Базовые ставки Комфорт+ и комиссия сервиса автоматически загружаются из публичных источников Яндекса для Москвы. Публичные цены — верхние ориентиры, а не гарантированная выплата. Комиссию парка, налог и расходы автомобиля приложение учитывает отдельно.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            var base by remember(rates) { mutableStateOf(rates?.baseFareRub?.toString() ?: "") }
            var perKm by remember(rates) { mutableStateOf(rates?.tripPerKmRub?.toString() ?: "") }
            var perMinute by remember(rates) { mutableStateOf(rates?.tripPerMinuteRub?.toString() ?: "") }
            var pickupPerKm by remember(rates) { mutableStateOf(rates?.pickupPerKmRub?.toString() ?: "0") }
            var pickupPerMinute by remember(rates) { mutableStateOf(rates?.pickupPerMinuteRub?.toString() ?: "0") }
            var minimum by remember(rates) { mutableStateOf(rates?.minimumFareRub?.toString() ?: "") }
            var parkRate by remember(rates) { mutableStateOf(((rates?.parkCommissionRate ?: 0.06) * 100).toString()) }
            var rateMessage by remember(rates) { mutableStateOf(if (rates == null) "Ставки ещё не настроены" else "Ставки сохранены") }
            Field("Базовая стоимость, ₽", base, { base = it }, KeyboardType.Decimal)
            Field("За 1 км поездки, ₽", perKm, { perKm = it }, KeyboardType.Decimal)
            Field("За 1 минуту поездки, ₽", perMinute, { perMinute = it }, KeyboardType.Decimal)
            Field("За 1 км подачи, ₽", pickupPerKm, { pickupPerKm = it }, KeyboardType.Decimal)
            Field("За 1 минуту подачи, ₽", pickupPerMinute, { pickupPerMinute = it }, KeyboardType.Decimal)
            Field("Минимальная стоимость, ₽", minimum, { minimum = it }, KeyboardType.Decimal)
            Field("Комиссия парка, %", parkRate, { parkRate = it }, KeyboardType.Decimal)
            Button(onClick = {
                fun value(v: String) = v.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
                val b = value(base); val kmRate = value(perKm); val minuteRate = value(perMinute)
                val pickupKmRate = value(pickupPerKm); val pickupMinuteRate = value(pickupPerMinute)
                val minFare = value(minimum); val parkPct = value(parkRate)
                val yandexPct = value(commission)
                val fuel = value(fuelPrice); val consumption = value(fuelConsumption)
                val fixed = ((value(rent) ?: 3500.0) + (value(park) ?: 290.0) + (value(insurance) ?: 440.0)) /
                    (plannedOrders.toIntOrNull()?.coerceAtLeast(1) ?: 10)
                if (b == null || kmRate == null || minuteRate == null || pickupKmRate == null ||
                    pickupMinuteRate == null || minFare == null || parkPct == null || yandexPct == null ||
                    fuel == null || consumption == null || parkPct > 50 || yandexPct > 100) {
                    rateMessage = "Проверь ставки и комиссии — нужны корректные числа"
                } else {
                    val configured = TariffRates(
                        baseFareRub = b, tripPerKmRub = kmRate, tripPerMinuteRub = minuteRate,
                        pickupPerKmRub = pickupKmRate, pickupPerMinuteRub = pickupMinuteRate,
                        minimumFareRub = minFare, yandexCommissionRate = yandexPct / 100.0,
                        parkCommissionRate = parkPct / 100.0, taxRate = 0.06,
                        pointBFeeRate = (value(destinationFee) ?: 4.0) / 100.0,
                        fuelPerKmRub = fuel * consumption / 100.0,
                        fixedCostPerOrderRub = fixed,
                        includedTripKm = 1.0, includedTripMinutes = 3
                    )
                    rateMessage = if (saveRates(configured)) "Ставки сохранены — прогноз включён" else "Не удалось сохранить ставки"
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить ставки тарифа") }
            Text(rateMessage, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        SoftCard {
            Text("Оформление", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Setting(Icons.Filled.DarkMode, "Тёмная тема") { Switch(dark, setDark, modifier = Modifier.semantics { contentDescription = "Переключатель тёмной темы" }) }
            Setting(Icons.Filled.AutoAwesome, "Анимации") { Switch(animations, setAnimations, modifier = Modifier.semantics { contentDescription = "Переключатель анимаций" }) }
        }
        SoftCard { Setting(Icons.Filled.Info, "О приложении") { Text("v0.7.0", color = MaterialTheme.colorScheme.onSurfaceVariant) }; Text("Taxi Assist · Помощник водителя Яндекс Про", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable private fun SoftCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(24.dp), ambientColor = Shadow.copy(alpha = .24f), spotColor = Shadow.copy(alpha = .3f)),
        shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
@Composable private fun SoftIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: (() -> Unit)? = null) {
    Surface(modifier = if (onClick == null) Modifier else Modifier.clickable { onClick() },
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 7.dp) {
        Icon(icon, if (onClick == null) null else "Открыть уведомления", tint = Orange, modifier = Modifier.padding(12.dp).size(23.dp))
    }
}
@Composable private fun Field(label: String, value: String, onValue: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(value, onValue, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard), shape = RoundedCornerShape(15.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Orange, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
}
@Composable private fun Metric(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier) {
    SoftCard(modifier = modifier) {
        Icon(icon, null, tint = Orange)
        Text(value, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 2)
    }
}
@Composable private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(.42f))
        Text(value, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(.58f))
    }
}
@Composable private fun EconLine(label: String, value: Double, color: Color, money: NumberFormat) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Text(money.format(value) + " ₽", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    }
}
@Composable private fun Setting(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface)
        Text(label, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        action()
    }
}
@Composable private fun Donut(modifier: Modifier) {
    val colors = listOf(Orange, Yellow, Green, Blue, Violet)
    Canvas(modifier) {
        val width = size.minDimension * .14f
        val diameter = size.minDimension - width
        var start = -90f
        val sweep = 360f / colors.size
        colors.forEach { color ->
            drawArc(color, start, sweep - 3f, false,
                topLeft = Offset((size.width - diameter) / 2, (size.height - diameter) / 2),
                size = androidx.compose.ui.geometry.Size(diameter, diameter),
                style = Stroke(width = width, cap = StrokeCap.Round))
            start += sweep
        }
    }
}
