# OSFL Scanner (Android)

Native Android implementation of the **One Setup for Life** (`osfl.html`) ICT New York macro liquidity-sweep scanner built with Kotlin, Jetpack Compose, Hilt, Room, DataStore, OkHttp, and WorkManager.

## Important Regional Note (Binance USD-M Futures)

This app queries the **public Binance USD-M Futures REST API** directly from the device (`https://fapi.binance.com/fapi/v1/exchangeInfo`, `/fapi/v1/ticker/24hr`, and `/fapi/v1/klines`).

- **Binance blocks certain jurisdictions** (returning HTTP `451` or HTTP `403` restricted-location / eligibility errors).
- If you see `"Binance refused this network (restricted region)"`, connect via a VPN to a supported region or run the app from a network where Binance Futures is reachable.

---

## Build & Test Steps

### Prerequisites
- Android Studio / JDK 17+ (or 11+ compatible with Gradle toolchain)
- Android SDK Platform 36 / Build Tools (minSdk `26`, targetSdk `35`)

### Build Debug APK
```bash
gradle :app:assembleDebug
```
The output APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

### Run Unit & Robolectric Tests
```bash
gradle :app:testDebugUnitTest
```
Includes:
- `OsflEngineTest`: replays `OsflEngine.buildModelMap()` and verifies the single short `A+` setup during the `9:50–10:10` NY macro, `America/New_York` EST/EDT offsets, 5-minute pre-macro wake calculation, symbol filter rules, and notification formatting.
- `ExampleRobolectricTest`: verifies Room alert deduplication (`symbol|tf|side|sweepTime`), overnight quiet-hours calculation, and suppression of `target`/`stopped` setups.

---

## Architecture Highlights

- **Exact Engine Port (`OsflEngine`)**: 1:1 Kotlin port of `osfl.html` (`TF_MS`, `MACROS`, `OFF_MACRO`, `nyOffset` via `java.time.ZoneId.of("America/New_York")`, `candleMacroList`, `nextMacro`, `rejectReason`, `pivots`, `fairValueGaps`, `atr`, `legStatus`, `smtAt`, `findSetups`, `buildModelMap`).
- **5-Worker Binance Pipeline (`BinanceFuturesClient` + `ScannerRepository`)**: OkHttp + Coroutines with 5 parallel workers, shared `BTCUSDT`/`ETHUSDT` reference cache, immediate abort support, `429`/`418` retry backoff, and `451`/`403`/network error handling.
- **Background Monitoring (`ScannerForegroundService`, `MacroAlarmScheduler`, `FallbackScanWorker`, `BootCompletedReceiver`)**:
  - `dataSync` foreground service scanning every `1m` (default), `2m`, `5m`, or `15m`.
  - When **Macro only** is enabled, scans during live macro windows (plus a 5-minute pre-macro lead-in) and sleeps outside them using `AlarmManager.setExactAndAllowWhileIdle` until 5 minutes before the next NY macro.
  - When **Any time** is enabled, scans continuously at the configured interval.
  - 15-minute `WorkManager` periodic job restarts/recovers monitoring if the OS kills the service; `BOOT_COMPLETED` restores scheduling after reboot.
- **Deduplicated Local Alerts (`SetupNotificationManager` + Room `notified_setups`)**:
  - Notifies only for newly discovered **active** setups matching grade (`A & A+` or `A+ only`), `SMT only`, quiet hours, and mute status.
  - Tapping a notification opens `SetupDetailScreen` directly for that setup; tapping **Mute 1h** silences all setup alerts globally for 1 hour.
- **Paper & Live Execution (`TradeManager` + `BinanceSignedClient` + `KeystoreCrypto`)**:
  - **Paper Mode**: Evaluates active setups against live `/fapi/v1/ticker/price` prices, simulates TP/SL exits, and tracks realized/unrealized PnL and a resettable $100 paper balance.
  - **Live Mode**: Prompts for Binance Futures API Key & Secret (encrypted in Android Keystore) and places isolated `SELL` market entries + `STOP_MARKET` / `TAKE_PROFIT_MARKET` brackets on `fapi.binance.com` or `testnet.binancefuture.com`.
  - **Guardrails**: Enforces `$0.50` minimum margin per trade (default `20x` isolated leverage), max `2` concurrent open trades, and `Only SELL (Short)` trades by default.

---

## Manual Device Test Checklist

1. **First-Run Permissions & Battery Guide**
   - Fresh install -> launch app -> verify onboarding dialog appears.
   - Tap **Allow Alerts** (`POST_NOTIFICATIONS` on Android 13+) -> confirm status turns green (`Granted`).
   - Tap **Disable Optimization** (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) -> approve unrestricted battery -> confirm status updates to `Unrestricted`.
   - Tap **Allow Exact Alarms** (Android 12+) -> grant `Alarms & reminders` -> confirm `Allowed`.
   - Verify OEM Autostart hint card opens App Info when tapped.
2. **Live NY Clock & Scanner Controls**
   - Verify the live NY clock ticks every second (`HH:mm:ss NY`) and the macro pill switches between `Next <macro> · Xh Ym` and green-dot `In macro <macro> · Xm left`.
   - Before scanning, verify the synthetic `MODEL` short `A+` setup is visible; tap it to open **Setup Detail** and confirm `Model map` watermark, `PD`, `IFVG`, `BREAKER`, `STOP HUNT · BSL`, and `1:2` lines render cleanly.
3. **Interactive Chart Gestures**
   - On **Setup Detail**, pinch with two fingers to zoom in/out, drag horizontally to pan, touch/drag to inspect OHLC crosshair values, and double-tap to re-center on the sweep candle.
   - Toggle `PD`, `IFVG`, `Breaker`, `Hunt`, `1:2`, `Volume`, and `Fit model` / `Fit price` chips and confirm immediate chart updates.
4. **Live Binance Scan & Error Handling**
   - Tap **Scan Binance** -> confirm progress bar advances across up to 160 USDT-M perps and tap **Stop** mid-scan to verify clean cancellation.
   - Test from a restricted IP -> confirm the HTTP 451/403 regional restriction banner and **Retry** button appear without crashing.
   - Test offline / Airplane Mode -> confirm the network error banner appears cleanly.
5. **Notifications & Deduplication**
   - In **Settings**, tap **Send Test Alert** -> verify high-importance sound/vibration notification appears -> tap the notification body -> verify app opens directly to that setup's chart.
   - Trigger another test alert and tap **Mute 1h** -> verify Settings displays `"Alerts Muted Until HH:mm"` with an **Unmute** button, and subsequent scans do not post notifications until unmuted or 1 hour passes.
   - Verify a real active setup found across two consecutive background scan cycles triggers only **one** notification (Room `notified_setups` deduplication).
6. **Background Service, Doze, & Boot Recovery**
   - Enable **Background monitor** in **Any time** mode -> lock device / send app to background -> confirm low-priority `"OSFL Scanner · ..."` notification stays active and runs scans on the configured interval (`1m`/`2m`/`5m`/`15m`).
   - Switch to **Macro only** outside a NY macro window -> confirm foreground service stops and schedules the exact alarm for 5 minutes before the next macro window.
   - Leave **Background monitor** enabled and reboot the device -> confirm monitoring/alarm scheduling resumes automatically after boot without opening the app.
