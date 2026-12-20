package ru.taxiassist.core

import kotlin.test.Test
import kotlin.test.assertEquals

class YandexGoScreenParserTest {
    @Test fun recognizesLoginRequiredInsteadOfReadingUnrelatedAmounts() {
        assertEquals(YandexGoScreenState.LoginRequired,
            YandexGoScreenParser.parse("Войти в аккаунт. Баланс 1 500 ₽"))
    }

    @Test fun rejectsBalanceWithoutTripContext() {
        assertEquals(YandexGoScreenState.Waiting,
            YandexGoScreenParser.parse("Баланс: 1 500 ₽"))
    }

    @Test fun parsesFareWhenTripTariffAndCurrencyAreVisible() {
        assertEquals(YandexGoScreenState.Fare(1250),
            YandexGoScreenParser.parse("Маршрут Москва. Комфорт+ 1 250 ₽ Заказать"))
    }

    @Test fun doesNotGuessFromCurrencyAlone() {
        assertEquals(YandexGoScreenState.Waiting,
            YandexGoScreenParser.parse("1 250 ₽"))
    }

    @Test fun keepsWaitingWhenRouteHasNoPrice() {
        assertEquals(YandexGoScreenState.Waiting,
            YandexGoScreenParser.parse("Маршрут. Комфорт+. Выберите тариф"))
    }
}
