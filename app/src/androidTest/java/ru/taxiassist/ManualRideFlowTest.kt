package ru.taxiassist

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import ru.taxiassist.core.OfflineRussianOcr
import ru.taxiassist.core.OfferDetailsParser
import ru.taxiassist.data.TaxiDatabase
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManualRideFlowTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun enter(label: String, value: String) {
        val field = composeRule.onNodeWithText(label)
        field.performScrollTo()
        field.performTextClearance()
        field.performTextInput(value)
    }

    @Test
    fun savesFiveComfortPlusRidesAndShowsThemInJournal() {
        data class Ride(val fare: String, val km: String, val pickup: String, val factor: String, val minutes: String)
        val rides = listOf(
            Ride("780", "8", "2", "1.0", "24"),
            Ride("1120", "12.5", "1.5", "1.3", "32"),
            Ride("1560", "16", "3", "1.7", "40"),
            Ride("640", "6.2", "0.8", "1.1", "18"),
            Ride("2140", "20", "2.4", "2.0", "50")
        )

        composeRule.onNodeWithText("Добавить поездку вручную").performScrollTo().performClick()
        rides.forEach { ride ->
            enter("Цена пассажира, ₽", ride.fare)
            enter("Пробег поездки, км", ride.km)
            enter("Подача, км", ride.pickup)
            enter("Коэффициент (уже учтён в цене)", ride.factor)
            enter("Комиссия Яндекса, %", "23")
            enter("Время поездки, мин", ride.minutes)
            composeRule.onNodeWithText("Сохранить в журнал").performScrollTo().performClick()
            composeRule.waitForIdle()
        }

        composeRule.onNodeWithText("Журнал").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("5 записей · новые сверху").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("×2.0").assertIsDisplayed()
        val saved = runBlocking {
            TaxiDatabase.get(composeRule.activity).orderDao().getAll()
        }
        assertEquals(5, saved.size)
        assertEquals(setOf(1.0, 1.3, 1.7, 1.1, 2.0), saved.map { it.surgeMultiplier }.toSet())

        // The training lab is a separate data set and cannot save an order until point B is known.
        composeRule.onNodeWithText("Главная").performClick()
        composeRule.onNodeWithText("Тренажёр заказов · анализ скриншотов").performScrollTo().performClick()
        composeRule.onNodeWithText("Тренажёр заказов").assertIsDisplayed()
        composeRule.onNodeWithText("Точка Б · обязательно").assertIsDisplayed()
        composeRule.onNodeWithText("Сохранить тестовый заказ").assertIsNotEnabled()
        val trainingCount = runBlocking {
            TaxiDatabase.get(composeRule.activity).trainingOrderDao().count()
        }
        assertEquals(0, trainingCount)

        // Settings, persistent preferences, theme switch, and notification bell.
        composeRule.onNodeWithText("Настройки").performClick()
        composeRule.onNodeWithText("Цена 1 литра топлива, ₽").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Тёмная тема").performScrollTo().assertIsDisplayed()
        val notificationsSwitch = composeRule.onNodeWithContentDescription("Переключатель уведомлений")
        val darkSwitch = composeRule.onNodeWithContentDescription("Переключатель тёмной темы")
        val animationsSwitch = composeRule.onNodeWithContentDescription("Переключатель анимаций")
        notificationsSwitch.performScrollTo()
        notificationsSwitch.assertIsOn()
        notificationsSwitch.performClick()
        composeRule.waitForIdle()
        notificationsSwitch.assertIsOff()
        darkSwitch.performScrollTo()
        darkSwitch.assertIsOff()
        darkSwitch.performClick()
        composeRule.waitForIdle()
        darkSwitch.assertIsOn()
        animationsSwitch.performScrollTo()
        animationsSwitch.assertIsOn()
        animationsSwitch.performClick()
        composeRule.waitForIdle()
        animationsSwitch.assertIsOff()

        composeRule.onNodeWithText("Главная").performClick()
        composeRule.onNodeWithContentDescription("Открыть уведомления").performClick()
        composeRule.onNodeWithText("Уведомления").assertIsDisplayed()
        composeRule.onNodeWithText("Закрыть").performClick()

        // Tariff dropdown changes the selected tariff and can be restored.
        composeRule.onNodeWithText("Тариф: Комфорт+").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Эконом").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Эконом").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Тариф: Эконом").assertIsDisplayed()
        composeRule.onNodeWithText("Тариф: Эконом").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Комфорт+").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Комфорт+").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Тариф: Комфорт+").assertIsDisplayed()

        // Run the real Russian OCR engine against a generated offer screenshot.
        val bitmap = Bitmap.createBitmap(900, 700, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 44f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        listOf(
            "КОМФОРТ ПЛЮС",
            "Подача 1.2 км",
            "Поездка 8.5 км",
            "Точка А: Москва, Тверская, 1",
            "Точка Б: Москва, улица Арбат, 10",
            "Цена заказа: 950 рублей",
            "Комиссия Яндекса: 23%"
        ).forEachIndexed { index, line -> canvas.drawText(line, 36f, 80f + index * 92f, paint) }
        val screenshot = File(composeRule.activity.cacheDir, "offline-ocr-test.png")
        FileOutputStream(screenshot).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val recognized = runBlocking { OfflineRussianOcr.recognize(composeRule.activity, screenshot) }
        assertTrue("Russian OCR did not recognize point B: $recognized", recognized.contains("Точка Б", ignoreCase = true))
        assertTrue("Russian OCR did not recognize destination: $recognized", recognized.contains("Арбат", ignoreCase = true))
        assertEquals(23.0, OfferDetailsParser.parse("Комиссия Яндекса: 23%").yandexCommissionPercent ?: 0.0, 0.1)
    }
}
