package ru.taxiassist.core

/**
 * Transparent tariff estimator. Rates are editable assumptions, not a claim about
 * Yandex's private dynamic-pricing formula. A forecast is emitted only when route
 * distance and duration are known.
 */
enum class TaxiTariff(val title: String, val rubPerKm: Double, val rubPerMinute: Double) {
    ECONOMY("Эконом", 13.0, 13.0),
    COMFORT("Комфорт", 15.0, 15.0),
    COMFORT_PLUS("Комфорт+", 18.0, 18.0)
}

data class TariffForecastInput(
    val tripKm: Double,
    val tripMinutes: Double,
    val tariff: TaxiTariff,
    val surgeMultiplier: Double = 1.0,
    val destinationSurchargeRub: Double = 0.0
) {
    init {
        require(tripKm >= 0 && tripKm.isFinite())
        require(tripMinutes >= 0 && tripMinutes.isFinite())
        require(surgeMultiplier in 1.0..5.0)
        require(destinationSurchargeRub >= 0 && destinationSurchargeRub.isFinite())
    }
}

data class TariffForecastResult(
    val baseFareRub: Double,
    val estimatedPassengerFareRub: Double,
    val confidence: ForecastConfidence
)

enum class ForecastConfidence { LOW, MEDIUM, HIGH }

object TariffForecastEngine {
    fun calculate(input: TariffForecastInput): TariffForecastResult {
        val base = input.tripKm * input.tariff.rubPerKm +
            input.tripMinutes * input.tariff.rubPerMinute
        val total = base * input.surgeMultiplier + input.destinationSurchargeRub
        return TariffForecastResult(
            baseFareRub = base,
            estimatedPassengerFareRub = total,
            confidence = ForecastConfidence.LOW
        )
    }

    /** Scenario interval for uncertain route estimates; never silently treats it as exact. */
    fun range(
        minKm: Double, maxKm: Double,
        minMinutes: Double, maxMinutes: Double,
        tariff: TaxiTariff, surgeMultiplier: Double = 1.0,
        destinationSurchargeRub: Double = 0.0
    ): LongRange {
        require(minKm >= 0 && maxKm >= minKm && minMinutes >= 0 && maxMinutes >= minMinutes)
        val low = calculate(TariffForecastInput(minKm, minMinutes, tariff, surgeMultiplier, destinationSurchargeRub))
        val high = calculate(TariffForecastInput(maxKm, maxMinutes, tariff, surgeMultiplier, destinationSurchargeRub))
        return low.estimatedPassengerFareRub.toLong()..kotlin.math.round(high.estimatedPassengerFareRub).toLong()
    }
}

/** Parses only explicit labels from the visible Yandex Pro accessibility text. */
data class ParsedOfferDetails(
    val pickupKm: Double? = null,
    val pickupMinutes: Int? = null,
    val tripKm: Double? = null,
    val tripMinutes: Int? = null,
    val tariff: TaxiTariff? = null,
    val surgeMultiplier: Double? = null,
    val destinationSurchargeRub: Double? = null,
    val pickupAddress: String? = null,
    val destinationAddress: String? = null,
    val explicitFareRub: Double? = null
)

object OfferDetailsParser {
    private fun number(value: String): Double? =
        value.replace(',', '.').replace(" ", "").toDoubleOrNull()

    fun parse(text: String): ParsedOfferDetails {
        val normalized = text.replace('\u00A0', ' ').replace('\u202F', ' ')
        val pickup = Regex("""(?i)([0-9]+(?:[,.][0-9]+)?)\s*(км|м)\s*[·•]\s*([0-9]+)\s*мин""").find(normalized)
        val trip = Regex("""(?i)(?:поездка|маршрут)\s*[:：]?\s*([0-9]+(?:[,.][0-9]+)?)\s*км\s*[·•]\s*([0-9]+)\s*мин""").find(normalized)
        val tariff = when {
            Regex("""(?i)\bкомфорт\s*\+""").containsMatchIn(normalized) -> TaxiTariff.COMFORT_PLUS
            Regex("""(?i)\bкомфорт\b""").containsMatchIn(normalized) -> TaxiTariff.COMFORT
            Regex("""(?i)\bэко(?:ном)?\b""").containsMatchIn(normalized) -> TaxiTariff.ECONOMY
            else -> null
        }
        val multiplier = Regex("""(?i)(?:×|x)\s*([0-9]+(?:[,.][0-9]+)?)""").find(normalized)?.groupValues?.get(1)?.let(::number)
        val destinationExtra = Regex("""(?i)(?:кэф\s*в\s*точке\s*б|доплата\s*в\s*точке\s*б)\s*[:+]?\s*\+?\s*([0-9][0-9\s]*)\s*(?:₽|руб)?""")
            .find(normalized)?.groupValues?.get(1)?.let(::number)
        // Do not mistake a destination surcharge (e.g. "+540 ₽") for the order fare.
        // Accept an amount only when it is explicitly tied to a price label.
        val fare = Regex("""(?i)(?:цена\\s*(?:факт|заказа)?|стоимость\\s*(?:заказа|поездки)?)\\s*[:：]?\\s*([0-9][0-9 \\u00A0\\u202F]*)(?:[,.]([0-9]{1,2}))?\\s*(?:₽|руб(?:лей|ля)?|р\\b)""")
            .find(normalized)?.let { match ->
                val whole = match.groupValues[1].replace(" ", "").replace("\\u00A0", "").replace("\\u202F", "")
                val fraction = match.groupValues[2]
                (whole + if (fraction.isNotEmpty()) ".$fraction" else "").toDoubleOrNull()
            }
        val pickupAddress = Regex("""(?i)(?:точка\s*а|откуда)\s*[:：]?\s*([^\n·]+)""").find(normalized)?.groupValues?.get(1)?.trim()
        val destinationAddress = Regex("""(?i)(?:точка\s*б|куда)\s*[:：]?\s*([^\n·]+)""").find(normalized)?.groupValues?.get(1)?.trim()
        return ParsedOfferDetails(
            pickupKm = pickup?.let { match -> (number(match.groupValues[1]) ?: 0.0).let { if (match.groupValues[2].equals("м", true)) it / 1000.0 else it } },
            pickupMinutes = pickup?.groupValues?.get(3)?.toIntOrNull(),
            tripKm = trip?.groupValues?.get(1)?.let(::number),
            tripMinutes = trip?.groupValues?.get(2)?.toIntOrNull(),
            tariff = tariff,
            surgeMultiplier = multiplier,
            destinationSurchargeRub = destinationExtra,
            pickupAddress = pickupAddress,
            destinationAddress = destinationAddress,
            explicitFareRub = fare
        )
    }
}
