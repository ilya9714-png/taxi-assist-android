package ru.taxiassist

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import ru.taxiassist.core.FinancialEngine
import ru.taxiassist.core.OrderFinancialInput
import ru.taxiassist.core.ShiftCostSettings
import ru.taxiassist.core.TariffRates
import ru.taxiassist.core.TariffRateStore
import ru.taxiassist.data.OrderEntity
import ru.taxiassist.data.TaxiDatabase
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale

private val Ink = Color(0xFF15263D)
private val Muted = Color(0xFF68788D)
private val Accent = Color(0xFF176B58)
private val Canvas = Color(0xFFF3F6F8)
private val PaleGreen = Color(0xFFE5F2ED)

@OptIn(ExperimentalLayoutApi::class)
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val database = TaxiDatabase.get(this)
        setContent {
            val scheme = lightColorScheme(
                primary = Accent,
                onPrimary = Color.White,
                secondary = Color(0xFF347D9A),
                background = Canvas,
                surface = Color.White,
                onSurface = Ink,
                onBackground = Ink
            )
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize(), color = Canvas) {
                    var fare by remember { mutableStateOf("") }
                    var accrual by remember { mutableStateOf("") }
                    var km by remember { mutableStateOf("") }
                    var yandexFee by remember { mutableStateOf("0") }
                    var parkFee by remember { mutableStateOf("0") }
                    var tax by remember { mutableStateOf("0") }
                    var tariffBase by remember { mutableStateOf("") }
                    var tariffKm by remember { mutableStateOf("") }
                    var tariffMinute by remember { mutableStateOf("") }
                    var pickupKmRate by remember { mutableStateOf("0") }
                    var pickupMinuteRate by remember { mutableStateOf("0") }
                    var minimumFare by remember { mutableStateOf("") }
                    var yandexRate by remember { mutableStateOf("") }
                    var tariffSaveMessage by remember { mutableStateOf("Укажи ставки из тарифа Яндекс Про — без них прогноз не будет выдумывать цену.") }
                    var status by remember { mutableStateOf("COMPLETED") }
                    var message by remember { mutableStateOf("Все записи сохраняются на этом телефоне") }
                    val orders = remember { mutableStateListOf<OrderEntity>() }
                    val money = remember { NumberFormat.getNumberInstance(Locale("ru", "RU")).apply { maximumFractionDigits = 2; minimumFractionDigits = 0 } }
                    val settings = remember {
                        ShiftCostSettings(
                            rentRub = 3500.0,
                            parkFixedRub = 290.0,
                            insuranceRub = 440.0,
                            fuelCostPerKmRub = 1700.0 / 300.0,
                            destinationOpenFeeRate = 0.04,
                            plannedOrdersPerShift = 10
                        )
                    }

                    LaunchedEffect(Unit) {
                        TariffRateStore.load(this@MainActivity)?.let { rates ->
                            tariffBase = rates.baseFareRub.toString()
                            tariffKm = rates.tripPerKmRub.toString()
                            tariffMinute = rates.tripPerMinuteRub.toString()
                            pickupKmRate = rates.pickupPerKmRub.toString()
                            pickupMinuteRate = rates.pickupPerMinuteRub.toString()
                            minimumFare = rates.minimumFareRub.toString()
                            yandexRate = (rates.yandexCommissionRate * 100.0).toString()
                        }
                        database.orderDao().observeRecent().collect { rows ->
                            orders.clear()
                            orders.addAll(rows)
                        }
                    }

                    val todayStart = remember {
                        Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                    }
                    val todayOrders = orders.filter { it.createdAtMillis >= todayStart }
                    val completedToday = todayOrders.filter { it.status == "COMPLETED" }
                    val todayAccrual = completedToday.sumOf { it.driverAccrualRub ?: 0.0 }
                    val todayKm = completedToday.sumOf { it.totalVehicleKm ?: 0.0 }
                    val todayProfitRows = completedToday.filter {
                        it.passengerFareRub != null && it.driverAccrualRub != null && it.totalVehicleKm != null
                    }
                    val todayNet = todayProfitRows.sumOf { order ->
                        FinancialEngine.calculate(
                            OrderFinancialInput(
                                driverAccrualBeforeListedDeductionsRub = order.driverAccrualRub!!,
                                passengerFareRub = order.passengerFareRub!!,
                                yandexCommissionRub = order.yandexCommissionRub,
                                parkCommissionRub = order.parkCommissionRub,
                                taxRub = order.taxRub,
                                totalVehicleKm = order.totalVehicleKm!!,
                                settings = settings
                            )
                        ).netProfitRub
                    }

                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("TAXI ASSIST", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = Ink)
                                Text("Умный помощник водителя", style = MaterialTheme.typography.bodySmall, color = Muted)
                            }
                            Surface(color = PaleGreen, shape = RoundedCornerShape(50)) {
                                Text("MVP 0.4", modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), color = Accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            }
                        }

                        SectionCard(title = "Автоматическое чтение заказов", subtitle = "Работает только в Яндекс Про. Нужны два разрешения Android.") {
                            Button(
                                onClick = {
                                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("1. Разрешить плавающую плашку") }
                            OutlinedButton(
                                onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("2. Включить чтение TAXI ASSIST") }
                            Text("В списке специальных возможностей выбери TAXI ASSIST и разреши службу. Сервис читает текст только из ru.yandex.taximeter; он не нажимает кнопки и не принимает заказы.", color = Muted, style = MaterialTheme.typography.bodySmall)
                        }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(containerColor = Ink)
                        ) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("ТВОЙ РЕЗУЛЬТАТ СЕГОДНЯ", color = Color(0xFFB8C7D8), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                Text("${money.format(todayNet)} ₽", color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold)
                                Text("Расчётная чистая прибыль по ${todayProfitRows.size} поездкам", color = Color(0xFFD5E0E9), style = MaterialTheme.typography.bodySmall)
                                androidx.compose.foundation.layout.FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    MetricPill("${completedToday.size} поездок")
                                    MetricPill("${money.format(todayKm)} км")
                                    MetricPill("${money.format(todayAccrual)} ₽ начислено")
                                }
                            }
                        }

                        Text("БЫСТРАЯ СВОДКА", color = Muted, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MiniMetric("Предложений", todayOrders.size.toString(), Modifier.weight(1f))
                            MiniMetric("Выполнено", completedToday.size.toString(), Modifier.weight(1f))
                            MiniMetric("В журнале", orders.size.toString(), Modifier.weight(1f))
                        }

                        SectionCard(title = "Новое предложение", subtitle = "Внеси данные поездки — расходы посчитаются автоматически.") {
                            OutlinedTextField(value = fare, onValueChange = { fare = it }, label = { Text("Цена пассажира, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = accrual, onValueChange = { accrual = it }, label = { Text("Начисление водителю до удержаний, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = km, onValueChange = { km = it }, label = { Text("Пробег с подачей, км") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            Text("УДЕРЖАНИЯ ПО ЗАКАЗУ", color = Muted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            OutlinedTextField(value = yandexFee, onValueChange = { yandexFee = it }, label = { Text("Комиссия Яндекса, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = parkFee, onValueChange = { parkFee = it }, label = { Text("Комиссия парка, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = tax, onValueChange = { tax = it }, label = { Text("Налог, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            Text("СТАТУС", color = Muted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                StatusChoice("Выполнен", "COMPLETED", status) { status = it }
                                StatusChoice("Пропущен", "SKIPPED", status) { status = it }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                StatusChoice("Истёк", "EXPIRED", status) { status = it }
                                StatusChoice("Отмена", "CANCELLED", status) { status = it }
                            }
                            Button(
                                onClick = {
                                    fun parse(value: String) = value.replace(',', '.').toDoubleOrNull()
                                    val f = parse(fare)
                                    val a = parse(accrual)
                                    val distance = parse(km)
                                    val yf = parse(yandexFee)
                                    val pf = parse(parkFee)
                                    val t = parse(tax)
                                    val invalid = listOf(f, a, distance, yf, pf, t).any { it != null && (!it.isFinite() || it < 0.0) } ||
                                        (fare.isNotBlank() && f == null) || (accrual.isNotBlank() && a == null) ||
                                        (km.isNotBlank() && distance == null) || (yandexFee.isNotBlank() && yf == null) ||
                                        (parkFee.isNotBlank() && pf == null) || (tax.isNotBlank() && t == null)
                                    if (invalid) {
                                        message = "Проверь числа: используй цифры и точку или запятую"
                                    } else {
                                        lifecycleScope.launch {
                                            database.orderDao().insert(
                                                OrderEntity(
                                                    passengerFareRub = f,
                                                    driverAccrualRub = a,
                                                    totalVehicleKm = distance,
                                                    createdAtMillis = System.currentTimeMillis(),
                                                    status = status,
                                                    yandexCommissionRub = yf ?: 0.0,
                                                    parkCommissionRub = pf ?: 0.0,
                                                    taxRub = t ?: 0.0
                                                )
                                            )
                                            fare = ""; accrual = ""; km = ""
                                            yandexFee = "0"; parkFee = "0"; tax = "0"
                                            status = "COMPLETED"
                                            message = "✓ Предложение сохранено в журнал"
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Accent)
                            ) { Text("Сохранить поездку", fontWeight = FontWeight.Bold) }
                            Text(message, style = MaterialTheme.typography.bodySmall, color = Muted)
                        }

                        SectionCard(title = "Прогноз до принятия заказа", subtitle = "Заполни ставки тарифа Комфорт+ из условий Яндекс Про. Приложение применит коэффициент заказа один раз и покажет прогноз, а не будет ждать готовую цену.") {
                            OutlinedTextField(value = tariffBase, onValueChange = { tariffBase = it }, label = { Text("Базовая стоимость, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = tariffKm, onValueChange = { tariffKm = it }, label = { Text("Стоимость поездки за 1 км, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = tariffMinute, onValueChange = { tariffMinute = it }, label = { Text("Стоимость поездки за 1 минуту, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = pickupKmRate, onValueChange = { pickupKmRate = it }, label = { Text("Подача за 1 км, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = pickupMinuteRate, onValueChange = { pickupMinuteRate = it }, label = { Text("Подача за 1 минуту, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = minimumFare, onValueChange = { minimumFare = it }, label = { Text("Минимальная стоимость, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            OutlinedTextField(value = yandexRate, onValueChange = { yandexRate = it }, label = { Text("Комиссия Яндекса, %") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                            Text("Парк: 6% • Налог: 6% • Точка Б: 4% • Топливо и фиксированные расходы — по настройкам смены. Эти значения можно уточнить отдельно.", color = Muted, style = MaterialTheme.typography.bodySmall)
                            Text("Для маршрута А–Б адреса геокодируются на телефоне; координаты отправляются в OpenStreetMap OSRM для оценки километража и времени. Это предварительный маршрут, не официальный расчёт Яндекса.", color = Muted, style = MaterialTheme.typography.bodySmall)
                            Button(
                                onClick = {
                                    fun number(v: String) = v.replace(',', '.').toDoubleOrNull()
                                    val values = listOf(tariffBase, tariffKm, tariffMinute, pickupKmRate, pickupMinuteRate, minimumFare, yandexRate).map(::number)
                                    if (values.any { it == null } || values.any { it!! < 0.0 }) {
                                        tariffSaveMessage = "Заполни все ставки числами. Нулевые ставки подачи допустимы."
                                    } else {
                                        val rates = TariffRates(
                                            baseFareRub = values[0]!!,
                                            tripPerKmRub = values[1]!!,
                                            tripPerMinuteRub = values[2]!!,
                                            pickupPerKmRub = values[3]!!,
                                            pickupPerMinuteRub = values[4]!!,
                                            minimumFareRub = values[5]!!,
                                            yandexCommissionRate = values[6]!! / 100.0
                                        )
                                        tariffSaveMessage = if (TariffRateStore.save(this@MainActivity, rates)) {
                                            "✓ Ставки сохранены на телефоне. Прогноз будет использовать эти параметры."
                                        } else {
                                            "Не удалось сохранить: проверь базовую цену, цену за км и минимальную стоимость."
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Сохранить ставки тарифа") }
                            Text(tariffSaveMessage, color = Muted, style = MaterialTheme.typography.bodySmall)
                        }

                        SectionCard(title = "Экономика смены", subtitle = "Параметры расчёта сейчас заданы по твоим исходным оценкам.") {
                            CostLine("Аренда", "3 500 ₽")
                            CostLine("Парк + страховка", "730 ₽")
                            CostLine("Фиксированные расходы", "4 230 ₽ / смена")
                            CostLine("Топливо", "5,67 ₽ / км")
                            CostLine("Открытие точки Б", "4% от цены пассажира")
                            Text("Фиксированные расходы распределяются на 10 заказов. Комиссии и налог вводятся вручную. Если начисление уже после удержания — оставь соответствующее поле равным 0.", color = Muted, style = MaterialTheme.typography.bodySmall)
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("История поездок", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Ink)
                            Text("${orders.size} записей", style = MaterialTheme.typography.bodySmall, color = Muted)
                        }
                        if (orders.isEmpty()) {
                            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                                Text("Пока записей нет. Добавь первое предложение — оно появится здесь.", Modifier.padding(16.dp), color = Muted)
                            }
                        }
                        orders.forEach { order ->
                            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(statusLabel(order.status), fontWeight = FontWeight.Bold, color = Ink)
                                        Text(java.text.SimpleDateFormat("dd.MM HH:mm", Locale("ru", "RU")).format(order.createdAtMillis), color = Muted, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text("Пассажир: ${order.passengerFareRub?.let { money.format(it) } ?: "—"} ₽  ·  Водителю: ${order.driverAccrualRub?.let { money.format(it) } ?: "—"} ₽")
                                    Text("Пробег: ${order.totalVehicleKm?.let { money.format(it) } ?: "—"} км", color = Muted, style = MaterialTheme.typography.bodySmall)
                                    if (order.passengerFareRub != null && order.driverAccrualRub != null && order.totalVehicleKm != null) {
                                        val result = FinancialEngine.calculate(
                                            OrderFinancialInput(
                                                driverAccrualBeforeListedDeductionsRub = order.driverAccrualRub,
                                                passengerFareRub = order.passengerFareRub,
                                                yandexCommissionRub = order.yandexCommissionRub,
                                                parkCommissionRub = order.parkCommissionRub,
                                                taxRub = order.taxRub,
                                                totalVehicleKm = order.totalVehicleKm,
                                                settings = settings
                                            )
                                        )
                                        Surface(color = PaleGreen, shape = RoundedCornerShape(10.dp)) {
                                            Text("Чистыми по расчёту: ${money.format(result.netProfitRub)} ₽", Modifier.padding(horizontal = 10.dp, vertical = 7.dp), color = Accent, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun MetricPill(text: String) {
    Surface(color = Color(0xFF2B3D54), shape = RoundedCornerShape(50)) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 7.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

@androidx.compose.runtime.Composable
private fun MiniMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(value, color = Ink, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge)
            Text(label, color = Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@androidx.compose.runtime.Composable
private fun SectionCard(title: String, subtitle: String, content: @androidx.compose.runtime.Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Ink)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Muted)
            content()
        }
    }
}

@androidx.compose.runtime.Composable
private fun CostLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Muted, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = Ink, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
    }
}

@androidx.compose.runtime.Composable
private fun StatusChoice(title: String, value: String, selected: String, onSelect: (String) -> Unit) {
    if (selected == value) Button(onClick = { onSelect(value) }, shape = RoundedCornerShape(12.dp)) { Text(title) }
    else OutlinedButton(onClick = { onSelect(value) }, shape = RoundedCornerShape(12.dp)) { Text(title) }
}

private fun statusLabel(status: String): String = when (status) {
    "COMPLETED" -> "Выполнен"
    "SKIPPED" -> "Пропущен"
    "EXPIRED" -> "Истёк"
    "CANCELLED" -> "Отменён"
    "CANCELLED_BY_DRIVER" -> "Отменён водителем"
    "CANCELLED_BY_RIDER" -> "Отменён пассажиром"
    "ACCEPTED" -> "Принят"
    "OFFERED" -> "Предложен"
    else -> "Неизвестный статус"
}
