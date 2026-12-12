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

package ru.taxiassist.core

/**
 * Parses explicit fields from Yandex Pro screenshots and accessibility text.
 * The visible offer card often has no fare or trip distance yet; those stay null
 * instead of being guessed from pickup ETA or map labels.
 */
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
    val explicitFareRub: Double? = null,
    val yandexCommissionPercent: Double? = null
)

object OfferDetailsParser {
    private fun number(value: String): Double? =
        value.replace(',', '.').replace(Regex("""\\s+"""), "").toDoubleOrNull()

    private fun cleanAddress(value: String): String? {
        val cleaned = value
            .replace(Regex("""(?iu)@?\\s*пассажир.*$"""), "")
            .replace(Regex("""(?iu)\\s+(?:зв\\s*\\d.*|рейтинг.*)$"""), "")
            .replace(Regex("""[|]+"""), " ")
            .replace(Regex("""\\s+"""), " ")
            .trim(' ', '|', '·', ',', ':', ';', '.', '-', '[', ']', '(', ')')
            .trim()
        return cleaned.takeIf { it.length >= 5 && it.any(Char::isLetter) }
    }

    private fun addressAfterLabel(text: String, label: Regex): String? =
        label.find(text)?.let { match ->
            val tail = text.substring(match.range.last + 1)
            cleanAddress(tail.substringBefore(Regex("""(?iu)@?\\s*пассажир""").find(tail)?.value ?: "\u0000"))
        }

    private fun markedAddresses(text: String): Pair<String?, String?> {
        val marker = Regex("""(?iu)(?:^|[\\n|])\\s*[\\(\\[]?\\s*([АAБB])\\s*[\\)\\].:]?\\s*""")
        val matches = marker.findAll(text).toList()
        var a: String? = null
        var b: String? = null
        matches.forEachIndexed { index, match ->
            val nextStart = matches.getOrNull(index + 1)?.range?.first ?: text.length
            val segment = text.substring(match.range.last + 1, nextStart)
            val candidate = cleanAddress(segment)
            val looksLikeAddress = candidate != null && Regex(
                """(?iu)(улиц|ул\\.?|шоссе|проспект|пр-т|переул|бульвар|набереж|район|кп\\s|пос[её]лок|дом|д\\.?\\s*\\d|\\d{1,2}к\\d)"""
            ).containsMatchIn(candidate)
            if (looksLikeAddress) {
                when (match.groupValues[1].uppercase()) {
                    "А", "A" -> if (a == null) a = candidate
                    "Б", "B" -> if (b == null) b = candidate
                }
            }
        }
        return a to b
    }

    fun parse(text: String): ParsedOfferDetails {
        val normalized = text
            .replace('\\u00A0', ' ')
            .replace('\\u202F', ' ')
            .replace('•', '·')
            .replace(Regex("""[ \\t]+"""), " ")

        // On the incoming offer card, "400 м · 2 мин" / "2,8 км · 9 мин"
        // is the pickup distance and ETA, not the passenger trip.
        val pickup = Regex(
            """(?iu)([0-9]+(?:[,.][0-9]+)?)\\s*(км|м)\\s*(?:·|[-–—])\\s*([0-9]+)\\s*мин"""
        ).find(normalized)
        val labelledTrip = Regex(
            """(?iu)(?:поездка|маршрут|путь\\s*до\\s*точки\\s*б)\\s*[:：]?\\s*([0-9]+(?:[,.][0-9]+)?)\\s*км\\s*(?:·|[-–—])\\s*([0-9]+)\\s*мин"""
        ).find(normalized)

        val tariff = when {
            Regex("""(?iu)комфорт\\s*плюс|комфорт\\s*\\+""").containsMatchIn(normalized) -> TaxiTariff.COMFORT_PLUS
            Regex("""(?iu)комфорт""").containsMatchIn(normalized) -> TaxiTariff.COMFORT
            Regex("""(?iu)эконом""").containsMatchIn(normalized) -> TaxiTariff.ECONOMY
            else -> null
        }
        val multiplier = Regex("""(?iu)(?:×|x|х)\\s*([0-9]+(?:[,.][0-9]+)?)""")
            .find(normalized)?.groupValues?.get(1)?.let(::number)
            ?.takeIf { it in 1.0..5.0 }
        val destinationExtra = Regex(
            """(?iu)(?:кэф\\s*в\\s*точке\\s*б|доплата\\s*в\\s*точке\\s*б)\\s*[:+] ?\\+?\\s*([0-9][0-9 \\u00A0]*)\\s*(?:₽|руб)?"""
        ).find(normalized)?.groupValues?.get(1)?.let(::number)
        val yandexCommission = Regex(
            """(?iu)(?:комиссия\\s*(?:яндекса|яндекс\\s*про)?|удержание\\s*(?:яндекса|яндекс\\s*про)?)\\s*[:：]?\\s*([0-9]+(?:[,.][0-9]+)?)\\s*%"""
        ).find(normalized)?.groupValues?.get(1)?.let(::number)?.takeIf { it in 0.0..100.0 }
        val fare = Regex(
            """(?iu)(?:цена(?:\\s*(?:пассажиру|факт|заказа))?|стоимость(?:\\s*(?:заказа|поездки))?)\\s*[:：]?\\s*([0-9][0-9 \\u00A0]*)(?:[,.]([0-9]{1,2}))?\\s*(?:₽|руб(?:лей|ля)?|р\\b)"""
        ).find(normalized)?.let { match ->
            val whole = match.groupValues[1].filterNot(Char::isWhitespace)
            val fraction = match.groupValues[2]
            (whole + if (fraction.isNotEmpty()) ".$fraction" else "").toDoubleOrNull()
        } ?: OfferFareParser.extractFare(normalized)

        val (markedA, markedB) = markedAddresses(normalized)
        val pickupAddress = markedA ?: addressAfterLabel(
            normalized, Regex("""(?iu)(?:точка\\s*а|откуда)\\s*[:：]?\\s*""")
        )
        val destinationAddress = markedB ?: addressAfterLabel(
            normalized, Regex("""(?iu)(?:точка\\s*б|куда)\\s*[:：]?\\s*""")
        )

        return ParsedOfferDetails(
            pickupKm = pickup?.let { match ->
                val value = number(match.groupValues[1]) ?: 0.0
                if (match.groupValues[2].equals("м", true)) value / 1000.0 else value
            },
            pickupMinutes = pickup?.groupValues?.get(3)?.toIntOrNull(),
            tripKm = labelledTrip?.groupValues?.get(1)?.let(::number),
            tripMinutes = labelledTrip?.groupValues?.get(2)?.toIntOrNull(),
            tariff = tariff,
            surgeMultiplier = multiplier,
            destinationSurchargeRub = destinationExtra,
            pickupAddress = pickupAddress,
            destinationAddress = destinationAddress,
            explicitFareRub = fare,
            yandexCommissionPercent = yandexCommission
        )
    }
}
