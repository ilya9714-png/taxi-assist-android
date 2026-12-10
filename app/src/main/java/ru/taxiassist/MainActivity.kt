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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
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
import ru.taxiassist.data.OrderEntity
import ru.taxiassist.data.TaxiDatabase
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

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
                    var message by remember { mutableStateOf("Журнал пока пуст") }
                    val orders = remember { mutableStateListOf<OrderEntity>() }

                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        database.orderDao().observeRecent().collect { rows ->
                            orders.clear()
                            orders.addAll(rows)
                        }
                    }

                    Column(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("TAXI ASSIST", style = MaterialTheme.typography.headlineMedium)
                        Text("Версия 0.1 · локальный журнал заказов")
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Быстрая запись заказа", style = MaterialTheme.typography.titleMedium)
                                OutlinedTextField(fare, { fare = it }, label = { Text("Цена пассажира, ₽") }, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(accrual, { accrual = it }, label = { Text("Начисление водителю, ₽") }, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(km, { km = it }, label = { Text("Пробег с подачей, км") }, modifier = Modifier.fillMaxWidth())
                                Button(onClick = {
                                    val f = fare.toDoubleOrNull()
                                    val a = accrual.toDoubleOrNull()
                                    val distance = km.toDoubleOrNull()
                                    if (f == null || a == null || distance == null || f < 0 || a < 0 || distance < 0) {
                                        message = "Проверь введённые значения"
                                    } else {
                                        lifecycleScope.launch {
                                            database.orderDao().insert(
                                                OrderEntity(
                                                    passengerFareRub = f,
                                                    driverAccrualRub = a,
                                                    totalVehicleKm = distance,
                                                    createdAtMillis = System.currentTimeMillis()
                                                )
                                            )
                                            fare = ""; accrual = ""; km = ""
                                            message = "Заказ сохранён"
                                        }
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить заказ") }
                                Text(message, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Text("История заказов", style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.weight(1f))
                            Text("Всего: ${orders.size}")
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(orders.size) { index ->
                                val order = orders[index]
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text("Пассажир: ${order.passengerFareRub} ₽")
                                        Text("Водителю: ${order.driverAccrualRub} ₽")
                                        Text("Пробег: ${order.totalVehicleKm} км")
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
