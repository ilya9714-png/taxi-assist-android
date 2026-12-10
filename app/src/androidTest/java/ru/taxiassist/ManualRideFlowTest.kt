package ru.taxiassist

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManualRideFlowTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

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
            composeRule.onNodeWithText("Цена пассажира, ₽").performScrollTo().performTextInput(ride.fare)
            composeRule.onNodeWithText("Пробег поездки, км").performScrollTo().performTextInput(ride.km)
            composeRule.onNodeWithText("Подача, км").performScrollTo().performTextInput(ride.pickup)
            composeRule.onNodeWithText("Коэффициент (уже учтён в цене)").performScrollTo().performTextInput(ride.factor)
            composeRule.onNodeWithText("Комиссия Яндекса, %").performScrollTo().performTextInput("23")
            composeRule.onNodeWithText("Время поездки, мин").performScrollTo().performTextInput(ride.minutes)
            composeRule.onNodeWithText("Сохранить в журнал").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Скрыть форму").assertExists()
        }

        composeRule.onNodeWithText("Журнал").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("5 записей · новые сверху").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("×1.0").assertExists()
        composeRule.onNodeWithText("×1.3").assertExists()
        composeRule.onNodeWithText("×1.7").assertExists()
        composeRule.onNodeWithText("×1.1").assertExists()
        composeRule.onNodeWithText("×2.0").assertExists()
    }
}
