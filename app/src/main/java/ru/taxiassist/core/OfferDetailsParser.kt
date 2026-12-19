package ru.taxiassist.core

/** Tariff labels used by the offer parser and UI. */
enum class TaxiTariff(val title: String) {
    ECONOMY("Эконом"),
    COMFORT("Комфорт"),
    COMFORT_PLUS("Комфорт+")
}

/** Parses visible Yandex Pro text. Missing values remain null; pickup ETA is never mistaken for trip distance. */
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
        value.replace(',', '.').replace(Regex("""\s+"""), "").toDoubleOrNull()

    private fun cleanAddress(value: String): String? {
        val cleaned = value
            .replace(Regex("""(?iu)@?\s*пассажир.*$"""), "")
            .replace(Regex("""(?iu)\s+(?:зв\s*\d.*|рейтинг.*)$"""), "")
            .replace(Regex("""[|]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '|', '·', ',', ':', ';', '.', '-', '[', ']', '(', ')')
            .trim()
        return cleaned.takeIf { it.length >= 5 && it.any(Char::isLetter) }
    }

    private fun markedAddresses(text: String): Pair<String?, String?> {
        val marker = Regex("""(?iu)(?:^|[\n|·])\s*[\(\[]?\s*([АAБB])\s*[\)\].:]?\s*""")
        val matches = marker.findAll(text).toList()
        var a: String? = null
        var b: String? = null
        matches.forEachIndexed { index, match ->
            val nextStart = matches.getOrNull(index + 1)?.range?.first ?: text.length
            val candidate = cleanAddress(text.substring(match.range.last + 1, nextStart))
            val addressLike = candidate != null && Regex(
                """(?iu)(улиц|ул\.?|проезд|пр-д|шоссе|проспект|пр-т|переул|бульвар|набереж|район|кп\s|пос[её]лок|дом|д\.?\s*\d|\d{1,2}к\d)"""
            ).containsMatchIn(candidate)
            if (addressLike) {
                when (match.groupValues[1].uppercase()) {
                    "А", "A" -> if (a == null) a = candidate
                    "Б", "B" -> if (b == null) b = candidate
                }
            }
        }
        return a to b
    }

    private fun labelledAddress(text: String, label: Regex): String? {
        val match = label.find(text) ?: return null
        val tail = text.substring(match.range.last + 1)
        val stop = Regex("""(?iu)(?:точка\s*[БB]|куда|@?\s*пассажир)""").find(tail)?.range?.first ?: tail.length
        return cleanAddress(tail.substring(0, stop))
    }

    private fun addressesFromOfferCard(text: String): Pair<String?, String?> {
        val pickupLabel = Regex("""(?iu)(?:ближняя|средняя|дальняя)\s+подача""").find(text) ?: return null to null
        val tail = text.substring(pickupLabel.range.last + 1)
        val end = Regex("""(?iu)(?:@?\s*пассажир|принять|\b[хx×]\s*1[,.])""").find(tail)?.range?.first ?: tail.length
        val route = tail.substring(0, end)
        val starts = Regex(
            """(?iu)(район|кп\s|пос[её]лок|деревня|город|мкр\.?|микрорайон|жилой\s+комплекс|улица|ул\.?|шоссе|проспект|пр-т|переулок|бульвар|набережная)"""
        ).findAll(route).toList()
        if (starts.size < 2) return null to null
        val secondIndex = starts.indexOfFirst { match ->
            match.range.first > starts.first().range.first &&
                Regex("""(?iu)^(район|кп|пос[её]лок|деревня|город|мкр|микрорайон|жилой)""")
                    .containsMatchIn(match.groupValues[1])
        }.takeIf { it >= 0 } ?: 1
        val routeStart = Regex("""(?iu)^\s*[|·]?\s*[\(\[]?[АA][\)\].:]?\s*""")
            .find(route)?.range?.last?.plus(1) ?: 0
        val first = cleanAddress(route.substring(routeStart, starts[secondIndex].range.first))
        val secondIsArea = Regex("""(?iu)^(район|кп|пос[её]лок|деревня|город|мкр|микрорайон|жилой)""")
            .containsMatchIn(starts[secondIndex].groupValues[1])
        val secondEnd = if (secondIsArea) route.length else (starts.getOrNull(secondIndex + 1)?.range?.first ?: route.length)
        val second = cleanAddress(route.substring(starts[secondIndex].range.first, secondEnd))
        return first to second
    }


    /**
     * Incoming offers have a pickup category and an accept action.
     * Navigation during an already accepted ride has route ETA/distance but neither marker.
     */
    fun isIncomingOffer(text: String): Boolean {
        val hasPickupCategory = Regex("""(?iu)(?:ближняя|средняя|дальняя)\s+подача""")
            .containsMatchIn(text)
        val hasAcceptAction = Regex("""(?iu)\bпринять\b|новый\s+заказ""")
            .containsMatchIn(text)
        val hasPickupMetric = Regex(
            """(?iu)[0-9]+(?:[,.][0-9]+)?\s*(?:км|м)\s*(?:[:：.·•]|[-–—])\s*[0-9]+\s*мин"""
        ).containsMatchIn(text)
        return hasPickupCategory && hasAcceptAction && hasPickupMetric
    }

    fun parse(text: String): ParsedOfferDetails {
        val normalized = text.replace('\u00A0', ' ').replace('\u202F', ' ')
            .replace('•', '·').replace(Regex("""[ \t]+"""), " ")

        // On offer cards, 400 м · 2 мин or 2,8 км · 9 мин describes pickup.
        val pickup = Regex(
            """(?iu)([0-9]+(?:[,.][0-9]+)?)\s*(км|м)\s*(?:[:：.·•]|[-–—])\s*([0-9]+)\s*мин"""
        ).find(normalized)
        val trip = Regex(
            """(?iu)(?:поездка|маршрут|путь\s*до\s*точки\s*б)\s*[:：]?\s*([0-9]+(?:[,.][0-9]+)?)\s*км\s*(?:·|[-–—])\s*([0-9]+)\s*мин"""
        ).find(normalized)

        val tariff = when {
            Regex("""(?iu)комфорт\s*плюс|комфорт\s*\+""").containsMatchIn(normalized) -> TaxiTariff.COMFORT_PLUS
            Regex("""(?iu)комфорт""").containsMatchIn(normalized) -> TaxiTariff.COMFORT
            Regex("""(?iu)эконом|\bэко\b""").containsMatchIn(normalized) -> TaxiTariff.ECONOMY
            else -> null
        }
        val multiplier = Regex("""(?iu)(?:×|x|х)\s*([0-9]+(?:[,.][0-9]+)?)""")
            .find(normalized)?.groupValues?.get(1)?.let(::number)?.takeIf { it in 1.0..5.0 }
        val destinationExtra = Regex(
            """(?iu)(?:кэф\s*в\s*точке\s*б|доплата\s*в\s*точке\s*б)\s*[:+]?\s*\+?\s*([0-9][0-9 \u00A0]*)\s*(?:₽|руб)?"""
        ).find(normalized)?.groupValues?.get(1)?.let(::number)
        val commission = Regex(
            """(?iu)(?:комиссия\s*(?:яндекса|яндекс\s*про)?|удержание\s*(?:яндекса|яндекс\s*про)?)\s*[:：]?\s*([0-9]+(?:[,.][0-9]+)?)\s*%"""
        ).find(normalized)?.groupValues?.get(1)?.let(::number)?.takeIf { it in 0.0..100.0 }
        // Destination surcharges are metadata, not the passenger's full offer fare.
        // Exclude that labelled amount before the conservative currency fallback.
        val fareSearchText = normalized.replace(
            Regex("""(?iu)(?:кэф\s*в\s*точке\s*б|доплата\s*в\s*точке\s*б)\s*[:+]?\s*\+?\s*[0-9][0-9 \u00A0]*\s*(?:₽|руб)?"""),
            " "
        )
        val fare = Regex(
            """(?iu)(?:цена(?:\s*(?:пассажиру|факт|заказа))?|стоимость(?:\s*(?:заказа|поездки))?)\s*[:：]?\s*([0-9][0-9 \u00A0]*)(?:[,.]([0-9]{1,2}))?\s*(?:₽|руб(?:лей|ля)?|р\b)"""
        ).find(normalized)?.let { m ->
            val whole = m.groupValues[1].filterNot(Char::isWhitespace)
            val fraction = m.groupValues[2]
            (whole + if (fraction.isNotEmpty()) ".$fraction" else "").toDoubleOrNull()
        } ?: OfferFareParser.extractFare(fareSearchText)

        val (markedA, markedB) = markedAddresses(normalized)
        val (cardA, cardB) = addressesFromOfferCard(normalized)
        val pickupAddress = if (markedB == null && cardB != null) cardA else markedA
            ?: labelledAddress(normalized, Regex("""(?iu)(?:точка\s*[АA]|откуда)\s*[:：]?\s*"""))
        val destinationAddress = markedB ?: cardB
            ?: labelledAddress(normalized, Regex("""(?iu)(?:точка\s*[БB]|куда)\s*[:：]?\s*"""))

        return ParsedOfferDetails(
            pickupKm = pickup?.let { m ->
                val value = number(m.groupValues[1]) ?: 0.0
                if (m.groupValues[2].equals("м", true)) value / 1000.0 else value
            },
            pickupMinutes = pickup?.groupValues?.get(3)?.toIntOrNull(),
            tripKm = trip?.groupValues?.get(1)?.let(::number),
            tripMinutes = trip?.groupValues?.get(2)?.toIntOrNull(),
            tariff = tariff,
            surgeMultiplier = multiplier,
            destinationSurchargeRub = destinationExtra,
            pickupAddress = pickupAddress,
            destinationAddress = destinationAddress,
            explicitFareRub = fare,
            yandexCommissionPercent = commission
        )
    }
}
