package ru.taxiassist

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import ru.taxiassist.core.FinancialEngine
import ru.taxiassist.core.OrderFinancialInput
import ru.taxiassist.core.ShiftCostSettings
import ru.taxiassist.data.OrderEntity
import ru.taxiassist.data.TaxiDatabase
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val database = TaxiDatabase.get(this)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    var fare by remember { mutableStateOf("") }
                    var accrual by remember { mutableStateOf("") }
                    var km by remember { mutableStateOf("") }
                    var yandexFee by remember { mutableStateOf("0") }
                    var parkFee by remember { mutableStateOf("0") }
                    var tax by remember { mutableStateOf("0") }
                    var status by remember { mutableStateOf("COMPLETED") }
                    var message by remember { mutableStateOf("Записи сохраняются только на этом телефоне") }
                    val orders = remember { mutableStateListOf<OrderEntity>() }
                    val money = remember { NumberFormat.getNumberInstance(Locale("ru", "RU")) }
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
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("TAXI ASSIST", style = MaterialTheme.typography.headlineMedium)
                        Text("MVP 0.2 · журнал и экономика заказа")

                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Сегодня", style = MaterialTheme.typography.titleMedium)
                                Text("Завершено поездок: ${completedToday.size}")
                                Text("Начислено водителю: ${money.format(todayAccrual)} ₽")
                                Text("Пробег завершённых поездок: ${money.format(todayKm)} км")
                                Text("Расчётная чистая прибыль: ${money.format(todayNet)} ₽")
                                Text("Учтено в расчёте: ${todayProfitRows.size} из ${completedToday.size} поездок")
                                Text("Все предложения за день: ${todayOrders.size}")
                                Text(
                                    "Оценка по введённым удержаниям и текущим настройкам. Не является фактическим отчётом парка.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }

                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Добавить предложение", style = MaterialTheme.typography.titleMedium)
                                OutlinedTextField(value = fare, onValueChange = { fare = it }, label = { Text("Цена пассажира, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                OutlinedTextField(value = accrual, onValueChange = { accrual = it }, label = { Text("Начисление водителю до удержаний, ₽") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                OutlinedTextField(value = km, onValueChange = { km = it }, label = { Text("Пробег с подачей, км") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                Text("Удержания по этому заказу (₽)", style = MaterialTheme.typography.labelLarge)
                                OutlinedTextField(value = yandexFee, onValueChange = { yandexFee = it }, label = { Text("Комиссия Яндекса") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                OutlinedTextField(value = parkFee, onValueChange = { parkFee = it }, label = { Text("Комиссия парка") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                OutlinedTextField(value = tax, onValueChange = { tax = it }, label = { Text("Налог") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                Text("Статус предложения", style = MaterialTheme.typography.labelLarge)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusChoice("Выполнен", "COMPLETED", status) { status = it }
                                    StatusChoice("Пропущен", "SKIPPED", status) { status = it }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                        val values = listOf(f, a, distance, yf, pf, t)
                                        val invalid = values.any { it != null && (!it.isFinite() || it < 0.0) } ||
                                            (fare.isNotBlank() && f == null) ||
                                            (accrual.isNotBlank() && a == null) ||
                                            (km.isNotBlank() && distance == null) ||
                                            (yandexFee.isNotBlank() && yf == null) ||
                                            (parkFee.isNotBlank() && pf == null) ||
                                            (tax.isNotBlank() && t == null)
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
                                                fare = ""
                                                accrual = ""
                                                km = ""
                                                yandexFee = "0"
                                                parkFee = "0"
                                                tax = "0"
                                                status = "COMPLETED"
                                                message = "Предложение сохранено"
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Сохранить в журнал") }
                                Text(message, style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("Как считается прибыль", style = MaterialTheme.typography.titleMedium)
                                Text("Аренда 3 500 + парк 290 + страховка 440 = 4 230 ₽ за смену.")
                                Text("Для оценки фиксированные расходы делятся на 10 заказов: 423 ₽ на заказ.")
                                Text("Топливо: 1 700 ₽ / 300 км = 5,67 ₽/км.")
                                Text("Открытие точки Б: 4% от цены пассажира.")
                                Text("Комиссии и налог вводятся вручную. Если начисление уже после удержания — оставь соответствующее поле 0, чтобы не вычитать дважды.")
                            }
                        }

                        Row(Modifier.fillMaxWidth()) {
                            Text("История предложений", style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.weight(1f))
                            Text("Всего: ${orders.size}")
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            orders.forEach { order ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(statusLabel(order.status), style = MaterialTheme.typography.titleSmall)
                                        Text("Пассажир: ${order.passengerFareRub?.let { money.format(it) } ?: "не указана"} ₽")
                                        Text("Водителю: ${order.driverAccrualRub?.let { money.format(it) } ?: "не указано"} ₽")
                                        Text("Пробег: ${order.totalVehicleKm?.let { money.format(it) } ?: "не указан"} км")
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
                                            Text("Расчётная чистая прибыль: ${money.format(result.netProfitRub)} ₽")
                                        }
                                        Text(
                                            java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("ru", "RU")).format(order.createdAtMillis),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun StatusChoice(title: String, value: String, selected: String, onSelect: (String) -> Unit) {
    if (selected == value) Button(onClick = { onSelect(value) }) { Text(title) }
    else OutlinedButton(onClick = { onSelect(value) }) { Text(title) }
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
