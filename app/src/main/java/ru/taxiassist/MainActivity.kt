package ru.taxiassist

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import ru.taxiassist.core.FinancialEngine
import ru.taxiassist.core.OrderFinancialInput
import ru.taxiassist.core.ShiftCostSettings
import ru.taxiassist.data.OrderEntity
import ru.taxiassist.data.TaxiDatabase
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val Ink = Color(0xFF17243A)
private val Muted = Color(0xFF7A8798)
private val Accent = Color(0xFF167C65)
private val Canvas = Color(0xFFF4F6FA)
private val PaleGreen = Color(0xFFE6F5EF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val database = TaxiDatabase.get(this)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Accent, onPrimary = Color.White, background = Canvas, surface = Color.White, onSurface = Ink)) {
                var tab by remember { mutableStateOf("home") }
                val orders = remember { mutableStateListOf<OrderEntity>() }
                val money = remember { NumberFormat.getNumberInstance(Locale("ru", "RU")).apply { maximumFractionDigits = 2 } }
                val settings = remember { ShiftCostSettings(3500.0, 290.0, 440.0, 1700.0 / 300.0, 0.04, 10) }
                var fare by remember { mutableStateOf("") }
                var accrual by remember { mutableStateOf("") }
                var km by remember { mutableStateOf("") }
                var tariff by remember { mutableStateOf("Не определён") }
                var pickup by remember { mutableStateOf("") }
                var destination by remember { mutableStateOf("") }
                var pickupLat by remember { mutableStateOf("") }
                var pickupLon by remember { mutableStateOf("") }
                var destinationLat by remember { mutableStateOf("") }
                var destinationLon by remember { mutableStateOf("") }
                var message by remember { mutableStateOf("Заказы считываются автоматически, если Яндекс Про предоставляет данные службе доступности.") }
                var manualExpanded by remember { mutableStateOf(false) }

                LaunchedEffect(Unit) { database.orderDao().observeRecent().collect { rows -> orders.clear(); orders.addAll(rows) } }
                Scaffold(
                    containerColor = Canvas,
                    bottomBar = {
                        NavigationBar(containerColor = Color.White, tonalElevation = 5.dp) {
                            listOf("home" to "Главная", "journal" to "Журнал", "economy" to "Экономика", "settings" to "Настройки").forEach { (key, label) ->
                                NavigationBarItem(selected = tab == key, onClick = { tab = key }, icon = { Text(when(key) { "home" -> "⌂"; "journal" -> "▤"; "economy" -> "₽"; else -> "⚙" }) }, label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Accent, selectedTextColor = Accent, indicatorColor = PaleGreen, unselectedIconColor = Muted, unselectedTextColor = Muted))
                            }
                        }
                    }
                ) { insets ->
                    Column(Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 16.dp).animateContentSize(tween(220)), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("TAXI ASSIST", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = Ink)
                                Text("Умный помощник водителя", style = MaterialTheme.typography.bodySmall, color = Muted)
                            }
                            Surface(color = PaleGreen, shape = RoundedCornerShape(50)) { Text("SMART DRIVE", Modifier.padding(horizontal = 13.dp, vertical = 8.dp), color = Accent, fontWeight = FontWeight.Bold) }
                        }
                        AnimatedContent(targetState = tab, transitionSpec = { (fadeIn(tween(200)) + slideInHorizontally(tween(200)) { it / 18 }) togetherWith (fadeOut(tween(130)) + slideOutHorizontally(tween(130)) { -it / 18 }) }, label = "tab-transition") { activeTab ->
                        when (activeTab) {
                            "home" -> {
                                SectionCard("Автоматическое чтение заказов", "Работает поверх Яндекс Про. Разреши два системных доступа.") {
                                    Button(onClick = { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }, Modifier.fillMaxWidth()) { Text("Разрешить плавающую плашку") }
                                    OutlinedButton(onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("Включить чтение TAXI ASSIST") }
                                    Text("Сейчас автоматически сохраняется распознанная цена. Тариф и маршрут будут заполняться только при наличии соответствующих данных в карточке Яндекс Про.", color = Muted, style = MaterialTheme.typography.bodySmall)
                                }
                                val todayStart = remember { Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY,0); set(Calendar.MINUTE,0); set(Calendar.SECOND,0); set(Calendar.MILLISECOND,0) }.timeInMillis }
                                val today = orders.filter { it.createdAtMillis >= todayStart && it.status == "COMPLETED" }
                                val net = today.filter { it.driverAccrualRub != null && it.totalVehicleKm != null && it.passengerFareRub != null }.sumOf {
                                    FinancialEngine.calculate(OrderFinancialInput(it.driverAccrualRub!!, it.passengerFareRub!!, it.yandexCommissionRub, it.parkCommissionRub, it.taxRub, it.totalVehicleKm!!, settings)).netProfitRub
                                }
                                Card(colors = CardDefaults.cardColors(containerColor = Ink), shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("ТВОЙ РЕЗУЛЬТАТ СЕГОДНЯ", color = Color(0xFFB8C7D8), style = MaterialTheme.typography.labelMedium)
                                        AnimatedContent(net, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "profit") { Text("${money.format(it)} ₽", color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold) }
                                        Text("${today.size} выполненных поездок", color = Color.White)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MiniMetric("Предложений", orders.count { it.status == "OFFERED" }.toString(), Modifier.weight(1f))
                                    MiniMetric("Выполнено", orders.count { it.status == "COMPLETED" }.toString(), Modifier.weight(1f))
                                    MiniMetric("В журнале", orders.size.toString(), Modifier.weight(1f))
                                }
                                OutlinedButton(onClick = { manualExpanded = !manualExpanded }, Modifier.fillMaxWidth()) { Text(if (manualExpanded) "Скрыть ручной ввод" else "Ручной ввод — только если заказ не распознан") }
                                if (manualExpanded) {
                                    SectionCard("Резервное добавление поездки", "Эти поля нужны только если автоматическое распознавание не сработало.") {
                                        OutlinedTextField(fare, { fare = it }, label = { Text("Цена пассажира, ₽") }, modifier = Modifier.fillMaxWidth())
                                        OutlinedTextField(accrual, { accrual = it }, label = { Text("Начисление водителю, ₽") }, modifier = Modifier.fillMaxWidth())
                                        OutlinedTextField(km, { km = it }, label = { Text("Общий пробег с подачей, км") }, modifier = Modifier.fillMaxWidth())
                                        OutlinedTextField(tariff, { tariff = it }, label = { Text("Тариф") }, modifier = Modifier.fillMaxWidth())
                                        OutlinedTextField(pickup, { pickup = it }, label = { Text("Точка А — адрес подачи") }, modifier = Modifier.fillMaxWidth())
                                        OutlinedTextField(destination, { destination = it }, label = { Text("Точка Б — адрес назначения") }, modifier = Modifier.fillMaxWidth())
                                        OutlinedTextField(pickupLat, { pickupLat = it }, label = { Text("Широта точки А (если известна)") }, modifier = Modifier.fillMaxWidth())
                                        OutlinedTextField(pickupLon, { pickupLon = it }, label = { Text("Долгота точки А (если известна)") }, modifier = Modifier.fillMaxWidth())
                                        OutlinedTextField(destinationLat, { destinationLat = it }, label = { Text("Широта точки Б (если известна)") }, modifier = Modifier.fillMaxWidth())
                                        OutlinedTextField(destinationLon, { destinationLon = it }, label = { Text("Долгота точки Б (если известна)") }, modifier = Modifier.fillMaxWidth())
                                        Button(onClick = {
                                            fun num(s:String)=s.replace(',','.').toDoubleOrNull()
                                            val f=num(fare); val a=num(accrual); val d=num(km)
                                            val values=listOf(f,a,d,num(pickupLat),num(pickupLon),num(destinationLat),num(destinationLon))
                                            if (f==null || a==null || d==null || values.any { it!=null && (!it.isFinite() || it<0) }) message="Проверь цену, начисление, пробег и координаты."
                                            else lifecycleScope.launch {
                                                database.orderDao().insert(OrderEntity(createdAtMillis=System.currentTimeMillis(), passengerFareRub=f, driverAccrualRub=a, totalVehicleKm=d, status="COMPLETED", tariff=tariff.takeIf { it!="Не определён" }, pickupAddress=pickup.ifBlank { null }, destinationAddress=destination.ifBlank { null }, pickupLat=num(pickupLat), pickupLon=num(pickupLon), destinationLat=num(destinationLat), destinationLon=num(destinationLon), tripKm=d))
                                                fare=""; accrual=""; km=""; pickup=""; destination=""; pickupLat=""; pickupLon=""; destinationLat=""; destinationLon=""; message="Поездка сохранена."
                                            }
                                        }, Modifier.fillMaxWidth()) { Text("Сохранить поездку") }
                                        Text(message, color = Muted, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                SectionCard("Сегодня", "Краткая сводка по завершённым заказам.") {
                                    CostLine("Поездок", today.size.toString())
                                    CostLine("Начислено", "${money.format(today.sumOf { it.driverAccrualRub ?: 0.0 })} ₽")
                                    CostLine("Пробег", "${money.format(today.sumOf { it.totalVehicleKm ?: 0.0 })} км")
                                }
                            }
                            "journal" -> {
                                Text("Журнал поездок", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Ink)
                                Text("${orders.size} записей · новые сверху", color = Muted)
                                if (orders.isEmpty()) EmptyCard("Пока поездок нет. Распознанные предложения появятся здесь.")
                                orders.forEach { OrderCard(it, money) { order ->
                                    val a = order.pickupLat; val b = order.pickupLon; val c = order.destinationLat; val d = order.destinationLon
                                    val uri = if (a != null && b != null && c != null && d != null) Uri.parse("https://www.google.com/maps/dir/?api=1&origin=$a,$b&destination=$c,$d") else Uri.parse("geo:0,0?q=${Uri.encode(listOfNotNull(order.pickupAddress, order.destinationAddress).joinToString(" to "))}")
                                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                                } }
                            }
                            "economy" -> SectionCard("Экономика смены", "Текущие базовые параметры расчёта.") {
                                CostLine("Аренда", "3 500 ₽ / смена")
                                CostLine("Парк + страховка", "730 ₽ / смена")
                                CostLine("Фиксированные расходы", "4 230 ₽ / смена")
                                CostLine("Топливо", "5,67 ₽ / км")
                                CostLine("Открытие точки Б", "4% от цены пассажира")
                                Text("Фиксированные расходы распределяются на 10 заказов. Комиссии и налог учитываются только если введены отдельно.", color = Muted, style = MaterialTheme.typography.bodySmall)
                            }
                            else -> SectionCard("Настройки", "Разрешения и версия приложения.") {
                                Text("Версия приложения: 0.5.0", color = Ink)
                                Button(onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("Настройки специальных возможностей") }
                                Button(onClick = { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }, Modifier.fillMaxWidth()) { Text("Разрешение поверх других окон") }
                            }
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun SectionCard(title:String, subtitle:String, content:@Composable ColumnScope.()->Unit) {
    Card(Modifier.fillMaxWidth().animateContentSize(tween(180)), shape=RoundedCornerShape(24.dp), colors=CardDefaults.cardColors(containerColor=Color.White), elevation=CardDefaults.cardElevation(defaultElevation=1.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement=Arrangement.spacedBy(11.dp)) { Text(title, fontWeight=FontWeight.Bold, color=Ink); Text(subtitle, color=Muted, style=MaterialTheme.typography.bodySmall); content() }
    }
}
@Composable private fun MiniMetric(label:String,value:String,modifier:Modifier=Modifier) {
    Card(modifier, shape=RoundedCornerShape(18.dp), colors=CardDefaults.cardColors(containerColor=Color.White), elevation=CardDefaults.cardElevation(defaultElevation=1.dp)) { Column(Modifier.padding(12.dp), verticalArrangement=Arrangement.spacedBy(4.dp)) { Text(value, fontWeight=FontWeight.ExtraBold, color=Ink, maxLines=1); Text(label, color=Muted, style=MaterialTheme.typography.labelSmall, maxLines=2, minLines=2) } }
}
@Composable private fun CostLine(label:String,value:String) { Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) { Text(label,color=Muted); Text(value,color=Ink,fontWeight=FontWeight.SemiBold) } }
@Composable private fun EmptyCard(text:String) { Card(Modifier.fillMaxWidth(), shape=RoundedCornerShape(18.dp)) { Text(text, Modifier.padding(16.dp), color=Muted) } }
@Composable private fun OrderCard(order:OrderEntity,money:NumberFormat,onMap: (OrderEntity)->Unit) {
    Card(Modifier.fillMaxWidth(), shape=RoundedCornerShape(20.dp), colors=CardDefaults.cardColors(containerColor=Color.White)) {
        Column(Modifier.padding(16.dp).animateContentSize(tween(180)), verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                Text(when(order.status) { "COMPLETED"->"Выполнен"; "OFFERED"->"Предложен"; "SKIPPED"->"Пропущен"; "CANCELLED"->"Отменён"; else->order.status }, fontWeight=FontWeight.Bold, color=Ink)
                Text(SimpleDateFormat("dd.MM HH:mm",Locale("ru","RU")).format(order.createdAtMillis), color=Muted, style=MaterialTheme.typography.bodySmall)
            }
            Text("Тариф: ${order.tariff ?: "Не определён"}", color=Accent, fontWeight=FontWeight.SemiBold)
            Text("Пассажир: ${order.passengerFareRub?.let { money.format(it) } ?: "—"} ₽ · Водителю: ${order.driverAccrualRub?.let { money.format(it) } ?: "—"} ₽")
            Text("Подача: ${order.pickupAddress ?: "не распознана"}", color=Muted, style=MaterialTheme.typography.bodySmall)
            Text("Назначение: ${order.destinationAddress ?: "не распознано"}", color=Muted, style=MaterialTheme.typography.bodySmall)
            Text("Пробег: ${order.totalVehicleKm?.let { money.format(it) } ?: "—"} км · Подача: ${order.pickupKm?.let { money.format(it) } ?: "—"} км", color=Muted, style=MaterialTheme.typography.bodySmall)
            if (order.pickupLat != null && order.pickupLon != null && order.destinationLat != null && order.destinationLon != null) {
                Surface(color=Color(0xFFEAF1F8), shape=RoundedCornerShape(14.dp), modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) { Text("Маршрут А → Б", fontWeight=FontWeight.Bold); Text("Координаты сохранены. Открой карту для просмотра маршрута.", color=Muted, style=MaterialTheme.typography.bodySmall) }
                }
            } else Surface(color=Color(0xFFF2F4F7), shape=RoundedCornerShape(14.dp), modifier=Modifier.fillMaxWidth()) {
                Text("Карта появится после получения адресов или координат обеих точек.", Modifier.padding(12.dp), color=Muted, style=MaterialTheme.typography.bodySmall)
            }
            if (order.pickupAddress != null || order.pickupLat != null) OutlinedButton(onClick={onMap(order)}, Modifier.fillMaxWidth()) { Text("Открыть маршрут на карте") }
        }
    }
}
