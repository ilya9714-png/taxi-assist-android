# Taxi Assist 0.6.0 — emulator demo

The emulator walkthrough covers the four app tabs and the manual trip-entry flow.

## Demo assumptions

- Tariff: Comfort+.
- Yandex commission: 23% of passenger fare for this demo; editable in the form and not a universal Yandex rate.
- Tax: 6% of the amount remaining after the modeled Yandex commission.
- Fuel: RUB 1,700 per 300 km.
- Fixed shift costs: RUB 4,230 per shift, allocated over 10 rides.
- Destination B fee: 4% of passenger fare.
- The entered passenger fare is the actual fare for the scenario. The surge multiplier is stored as metadata for comparison and is not multiplied into an already-entered fare a second time.

## Five emulator rides

| Passenger fare | Trip km | Pickup km | Surge factor | Yandex commission (23%) |
|---:|---:|---:|---:|---:|
| RUB 780 | 8.0 | 2.0 | 1.0x | RUB 179.40 |
| RUB 1,120 | 12.5 | 1.5 | 1.3x | RUB 257.60 |
| RUB 1,560 | 16.0 | 3.0 | 1.7x | RUB 358.80 |
| RUB 640 | 6.2 | 0.8 | 1.1x | RUB 147.20 |
| RUB 2,140 | 20.0 | 2.4 | 2.0x | RUB 492.20 |

The demo is a repeatable UI test dataset, not a statement of the user's real trip history or a claim about Yandex's current commission schedule.
