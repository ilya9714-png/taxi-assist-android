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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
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
                    var status by remember { mutableStateOf("COMPLETED") }
                    var message by remember { mutableStateOf("Записи сохраняются только на этом телефоне") }
                    val orders = remember { mutableStateListOf<OrderEntity>() }
                    val money = remember { NumberFormat.getNumberInstance(Locale("ru", "RU")) }

                    androidx.compose.runtime.LaunchedEffect(Unit) {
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

                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("TAXI ASSIST", style = MaterialTheme.typography.headlineMedium)
                        Text("MVP 0.2 · локальный журнал предложений")

                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Сегодня", style = MaterialTheme.typography.titleMedium)
                                Text("Завершено поездок: ${completedToday.size}")
                                Text("Начислено водителю: ${money.format(todayAccrual)} ₽")
                                Text("Пробег завершённых поездок: ${money.format(todayKm)} км")
                                Text("Все предложения за день: ${todayOrders.size}")
                                Text(
                                    "Это начисления до проверки удержаний и расходов, не чистая прибыль.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }

                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Добавить предложение", style = MaterialTheme.typography.titleMedium)
                                OutlinedTextField(
                                    value = fare,
                                    onValueChange = { fare = it },
                                    label = { Text("Цена пассажира, ₽ (если известна)") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                OutlinedTextField(
                                    value = accrual,
                                    onValueChange = { accrual = it },
                                    label = { Text("Начисление водителю, ₽ (если известно)") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                OutlinedTextField(
                                    value = km,
                                    onValueChange = { km = it },
                                    label = { Text("Пробег с подачей, км (если известен)") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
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
                                        val f = fare.replace(',', '.').toDoubleOrNull()
                                        val a = accrual.replace(',', '.').toDoubleOrNull()
                                        val distance = km.replace(',', '.').toDoubleOrNull()
                                        val invalid = listOf(f, a, distance).any { it != null && (!it.isFinite() || it < 0.0) }
                                        if (invalid || (fare.isNotBlank() && f == null) ||
                                            (accrual.isNotBlank() && a == null) || (km.isNotBlank() && distance == null)
                                        ) {
                                            message = "Проверь числа: используй цифры и точку или запятую"
                                        } else {
                                            lifecycleScope.launch {
                                                database.orderDao().insert(
                                                    OrderEntity(
                                                        passengerFareRub = f,
                                                        driverAccrualRub = a,
                                                        totalVehicleKm = distance,
                                                        createdAtMillis = System.currentTimeMillis(),
                                                        status = status
                                                    )
                                                )
                                                fare = ""
                                                accrual = ""
                                                km = ""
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
                                        Text(
                                            java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("ru", "RU"))
                                                .format(order.createdAtMillis),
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
private fun StatusChoice(
    title: String,
    value: String,
    selected: String,
    onSelect: (String) -> Unit
) {
    if (selected == value) {
        Button(onClick = { onSelect(value) }) { Text(title) }
    } else {
        OutlinedButton(onClick = { onSelect(value) }) { Text(title) }
    }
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
