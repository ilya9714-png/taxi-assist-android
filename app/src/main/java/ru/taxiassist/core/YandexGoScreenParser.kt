package ru.taxiassist.core

sealed interface YandexGoScreenState {
    data class Fare(val amountRub: Int) : YandexGoScreenState
    data object LoginRequired : YandexGoScreenState
    data object Waiting : YandexGoScreenState
}

/** Conservative screen classifier: only a fare shown with trip/tariff context is accepted. */
object YandexGoScreenParser {
    fun parse(text: String): YandexGoScreenState {
        val normalized = text.lowercase().replace('\u00a0', ' ').replace('\u202f', ' ')
        val loginSignals = listOf("войти в аккаунт", "войдите в аккаунт", "номер телефона",
            "код из смс", "введите код", "авториз", "вход в аккаунт")
        if (loginSignals.any { normalized.contains(it) }) return YandexGoScreenState.LoginRequired

        val hasTripContext = listOf("комфорт", "эконом", "комфорт+", "маршрут", "куда", "откуда",
            "поездка", "заказать").any { normalized.contains(it) }
        if (!hasTripContext) return YandexGoScreenState.Waiting

        val labelled = Regex("""(?iu)(?:стоимость поездки|цена поездки|стоимость маршрута|к оплате|итого)[^0-9]{0,32}([0-9][0-9 ]{0,7})\s*(?:₽|руб(?:лей|ля)?|р\b)""")
            .find(normalized)?.groupValues?.get(1)
        val tariffAdjacent = Regex("""(?iu)(?:комфорт\+?|эконом)[^0-9]{0,48}([0-9][0-9 ]{0,7})\s*(?:₽|руб(?:лей|ля)?|р\b)""")
            .find(normalized)?.groupValues?.get(1)
        val raw = labelled ?: tariffAdjacent ?: return YandexGoScreenState.Waiting
        val amount = raw.filterNot(Char::isWhitespace).toIntOrNull()
            ?: return YandexGoScreenState.Waiting
        return if (amount in 50..100000) YandexGoScreenState.Fare(amount)
            else YandexGoScreenState.Waiting
    }
}
