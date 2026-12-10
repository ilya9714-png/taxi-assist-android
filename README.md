# TAXI ASSIST — Android MVP

Private Android project for a driver-side taxi offer assistant.

## Current implementation
- Kotlin + Jetpack Compose app shell.
- Room/SQLite local order journal.
- Manual order entry for passenger fare, driver accrual and vehicle kilometres.
- Core order domain model and a separate financial calculation engine.
- GitHub Actions workflow to build a debug APK and run unit tests.

## Build
The GitHub Actions workflow uses JDK 17 and Gradle 8.11.1:
- `gradle assembleDebug`
- `gradle testDebugUnitTest`

The debug APK is uploaded as the `taxi-assist-debug-apk` workflow artifact when CI succeeds.

## Financial model and assumptions
The engine keeps passenger fare, driver accrual and each deduction separate. Commission and tax inputs are explicit RUB amounts because the deduction bases still need to be confirmed against a real park statement.

Current shift fixed costs: rent 3,500 ₽ + park fixed fee 290 ₽ + insurance 440 ₽ = 4,230 ₽. The current MVP allocates these evenly across a planned order count. Fuel assumption: 1,700 ₽ / 300 km = 5.67 ₽/km. Destination-opening fee: 4% of passenger fare.

Do not subtract a deduction twice. If driver accrual is already net of a particular deduction, pass zero for that deduction and record the source semantics.

## Not implemented yet
- Automatic Yandex Pro screen capture and OCR.
- Route distance/ETA provider.
- Passenger fare prediction and calibrated confidence range.
- Offer decision (take/skip) logic.
- Shift analytics and export.
- Tested APK on Samsung Galaxy S21 FE / Android 16.

## Safety and product boundaries
The app is advisory only. It does not automatically accept or reject offers or simulate taps in Yandex Pro. Screen capture will require explicit Android permission. Manual entry remains the fallback if OCR is unavailable or incomplete.

## Validation needed
Before trusting profit estimates, compare the fields with a real park payout statement and confirm whether Yandex commission, park fee and tax are already reflected in the displayed driver accrual.
