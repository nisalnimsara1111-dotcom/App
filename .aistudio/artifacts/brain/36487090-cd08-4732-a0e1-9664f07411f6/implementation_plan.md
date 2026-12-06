# OSFL Scanner

OSFL Scanner brings the "One Setup for Life" (`osfl.html`) ICT New York macro liquidity-sweep scanner to native Android using Kotlin, Jetpack Compose, and Material 3. It scans Binance USD-M perpetual futures continuously in the background during macro windows (or all day), grades setups as `A` or `A+`, renders interactive candlestick charts with full overlay diagnostics, and delivers deduplicated local alerts for new active prints.

## User Review & Critical Decisions

> [!IMPORTANT]
> The core product decisions below incorporate your Phase 1 answers alongside the technical requirements from your specification. Review and click **Proceed** to start building, or request revisions if anything should change.

- **Confirmed App Name**: **OSFL Scanner** (12 characters, compliant with Google Play title limits and clean on the home screen).
- **Confirmed Navigation Structure**: Bottom navigation bar switching between **Scanner** and **Settings**, with tapping any setup row (or tapping a push notification) opening the dedicated **Setup Detail** screen.
- **Confirmed Mute Behavior**: Tapping **Mute 1h** on a setup notification pauses all setup notifications globally for 1 hour (with an option in Settings to clear the mute early).
- **Confirmed Pre-Macro Wake Lead-In**: When **Macro only** is active, background scanning wakes up **5 minutes before** each New York macro window starts so candle and BTC/ETH reference series are ready when the window opens.
- **Confirmed Target SDK & Platform Baseline**: Minimum SDK **26** (Android 8.0+, native `java.time` support for `America/New_York` DST transitions) and Target SDK **35** (Android 15 foreground service and exact-alarm rules).

---

## 1. Overview & Core Concept

- **What It Does**:
  - Faithfully executes the `osfl.html` market-structure model on closed Binance USD-M perpetual candles across `5m`, `15m`, `30m`, `1h`, and `2h` timeframes.
  - Detects stop hunts of pivot liquidity pools (`BSL` / `SSL`) inside premium/discount ranges, followed by `IFVG` (1st entry) and/or `Breaker` (2nd entry) confirmations, `BTCUSDT`/`ETHUSDT` SMT divergence, and 1:2 risk-to-reward levels.
  - Runs automatically in the background with a foreground `dataSync` service, exact macro wakeups via `AlarmManager`, a 15-minute `WorkManager` safety net, and boot-time recovery.
- **Target Audience**: Crypto futures traders following ICT New York macro timing who want reliable mobile alerts and an on-device chart/checklist without keeping a browser tab open.
- **Key Value**: Zero-server, zero-API-key architecture that preserves the exact grading and timing rules of `osfl.html` while adding Doze-resilient background monitoring, duplicate-free local alerts, and touch-first candlestick charting.

---

## 2. User Experience & Visual Design

### Visual Identity & Theme

- **Aesthetic Direction**: High-contrast dark financial terminal & editorial notebook, preserving the exact palette and restraint of `osfl.html` rather than generic Material gray cards.
- **Color Tokens**:
  - Background: `#12140F` | Elevated Surface: `#1A1D16` | Secondary Surface: `#22261C` | Hairline Borders: `#34392C`
  - Primary Ink: `#F3F0E6` | Muted Ink: `#A39E8F` | Faint Labels: `#6F6B5F`
  - Bullish / Long Accent: `#2F9D62` (dim tint `14%` alpha) | Bearish / Short Accent: `#E24B3B` (dim tint `14%` alpha)
- **Typography & Hierarchy**:
  - **Display Title**: `IBM Plex Serif` (Italic, Medium) for the *"One Setup for Life"* masthead and `"Model map"` watermark.
  - **UI & Tabular Data**: `IBM Plex Sans` (Regular, Medium, SemiBold) bundled locally as `.ttf` resources, using `fontFeatureSettings = "tnum"` on clocks, prices, volumes, and R:R readouts so numbers align cleanly.
- **App Icon**: Custom adaptive launcher icon featuring a crisp stylized candlestick stop-hunt & target motif in `#2F9D62` / `#E24B3B` centered on a `#12140F` background.

### Key User Flows

1. **First-Run & Permissions Onboarding**:
   - On first launch, a focused non-blocking onboarding sheet guides the user through: (a) granting `POST_NOTIFICATIONS` (Android 13+), (b) requesting exemption from battery optimization (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) for uninterrupted scanning, (c) checking exact alarm capability (`SCHEDULE_EXACT_ALARM` on Android 12+), and (d) viewing a concise OEM Autostart guidance card (for Xiaomi, Samsung, Oppo, Vivo, OnePlus).
2. **Scanner Screen (Home Tab)**:
   - **Masthead**: *"One Setup for Life"* editorial header, live New York clock (`HH:mm:ss NY`), and a dynamic macro status pill (`In macro 9:50–10:10 · Xm left` with a live green dot, or `Next 9:50–10:10 · Xh Ym`).
   - **Background Monitor Strip**: Shows whether background monitoring is active, paused until the next macro wake time, or stopped, with a quick toggle.
   - **Controls & Filters**: Multi-select timeframe chips (`5m`, `15m`, `30m`, `1h`, `2h`), side selector (`All`, `Long`, `Short`), grade selector (`All`, `A+`, `A`), book selector (`Active`, `Recent`), minimum 24h quote volume field (`2M` default with `K`/`M`/`B` parsing), session toggles (`NY weekdays`, `Macro only` / `Any time`), primary `Scan` / `Stop` action button, linear progress bar, and symbol search box.
   - **Setups List & Banners**: Displays a clear error/status banner with a `Retry` button on HTTP `451`/`403` (restricted region) or network failures. Shows the synthetic `MODEL` map setup before the first live scan, and sorted live setups (`Active` > `A+` > `SMT` > `Primary macro` > newest sweep) afterward.
3. **Setup Detail Screen (Tap Row or Notification)**:
   - **Interactive Candlestick Chart (Custom Compose `Canvas`)**: Supports horizontal drag-to-pan, two-finger pinch-to-zoom, crosshair touch inspection with live OHLC + NY timestamp header, and double-tap to re-center on the setup.
   - **Overlay & Scale Toggles**: Independent chips for `PD` (Premium/Discount + `EQ` line), `IFVG`, `Breaker`, `Hunt` (key level + sweep arrow), `1:2` (entry, stop, 2R lines + right-axis tags), `Volume` histogram, and `Fit model` vs `Fit price` scaling. Macro candle columns are shaded subtly, with the sweep candle highlighted.
   - **Diagnostic Rail**: Key price levels (`Entry`, `Stop`, `2R`, `Grade`), the 8-point setup checklist (`Timing/Macro`, `PD Array`, `Stop hunt`, `1st IFVG`, `2nd Breaker`, `Stop`, `1:2`, `SMT`), and the full 9-window ICT NY Macro schedule table.
4. **Settings Screen (Settings Tab)**:
   - **Background & Schedule**: Enable/disable background monitor, scan interval chips (`1m`, `2m`, `5m`, `15m`), and live status of exact-alarm / battery-optimization permissions with deep-link buttons to system settings.
   - **Alert Rules**: Grade threshold (`A & A+` vs `A+ only`), `SMT only` toggle, `Sound` and `Vibration` toggles, configurable Quiet Hours (`Start` / `End` time pickers), and an indicator/reset button when `Mute 1h` is currently active.

---

## 3. Key Product Decisions & Trade-Offs

- **Exact JS-to-Kotlin Engine Port**:
  - *Chosen Approach*: Port every mathematical and structural step from `osfl.html` (`pivots`, `fairValueGaps`, `atr`, `legStatus`, `smtAt`, `findSetups`, `rejectReason`, `candleMacroList`, `nextMacro`, `buildModelMap`) into pure Kotlin using `java.time.ZoneId.of("America/New_York")` for exact DST-aware NY offsets.
  - *Why*: Ensures 100% parity with the web scanner and enables deterministic JVM unit testing against `buildModelMap()`.
- **Hybrid Foreground Service + Exact Alarm + WorkManager Scheduling**:
  - *Chosen Approach*: When monitoring is active and inside a live/pre-macro window (or `Any time` is selected), a `dataSync` foreground service drives the 1–15 minute coroutine scan loop. When `Macro only` is on and outside a window (minus the 5-minute lead-in), the service stops to save battery and schedules an exact wakeup via `AlarmManager.setExactAndAllowWhileIdle` (falling back gracefully to inexact/WorkManager if exact alarm permission is denied). A 15-minute `PeriodicWorkRequest` runs as a fallback if the OS terminates the process.
  - *Why*: Meets Android 14/15 foreground service and Doze constraints while guaranteeing zero missed macro openings without draining battery overnight or on weekends.
- **Local Room Cache + Notification Deduplication**:
  - *Chosen Approach*: Store discovered setups, recent candles (for instant chart rendering upon notification tap or process death), and a dedicated `notified_setups` table keyed by `symbol|tf|side|sweepTime` in Room; store user filters and scanner settings in Preferences DataStore.
  - *Why*: Guarantees the exact same setup never triggers two notifications even across app restarts, and tapping a notification opens the full candlestick chart immediately even offline.
- **Direct OkHttp + Coroutines Pool (5 Workers)**:
  - *Chosen Approach*: Execute `/fapi/v1/exchangeInfo`, `/fapi/v1/ticker/24hr`, and `/fapi/v1/klines` requests with OkHttp, Moshi, and a 5-worker coroutine channel with `CancellationException`-safe abort and shared per-timeframe `BTCUSDT`/`ETHUSDT` reference caching.
  - *Why*: Mirrors the 5-worker concurrency, `429`/`418` retry backoff, and immediate abort/451/403 short-circuiting from `osfl.html`.

---

## 4. Technical Architecture & Data Strategy

### Architecture & Component Diagram

```
┌─────────────────────────────────────────────────────────────────────────┐
│                          Jetpack Compose UI                             │
│  ┌─────────────────────┐  ┌──────────────────────┐  ┌────────────────┐  │
│  │   ScannerScreen     │  │  SetupDetailScreen   │  │ SettingsScreen │  │
│  │ (NY Clock, Filters, │  │ (Canvas Chart, Pinch │  │ (Interval, A+, │  │
│  │  Progress, Book)    │  │  Zoom/Pan, Checklist)│  │  Quiet Hours)  │  │
│  └──────────┬──────────┘  └──────────┬───────────┘  └───────┬────────┘  │
│             │                        │                      │           │
│             ▼                        ▼                      ▼           │
│       ScannerViewModel        DetailViewModel        SettingsViewModel  │
└─────────────┬────────────────────────┬──────────────────────┬───────────┘
              │                        │                      │
              ▼                        ▼                      ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                      Domain & Repository Layer (Hilt)                   │
│  ┌──────────────────┐  ┌─────────────────────────┐  ┌────────────────┐  │
│  │   OsflEngine     │  │   ScannerRepository     │  │ SettingsStore  │  │
│  │ (Pure Kotlin ICT │  │ (5-Worker Scan Pool,    │  │ (DataStore     │  │
│  │  Setup Detector) │  │  BTC/ETH Ref Cache)     │  │  Preferences)  │  │
│  └────────▲─────────┘  └─────┬─────────────┬─────┘  └───────▲────────┘  │
│           │                  │             │                │           │
│  ┌────────┴─────────┐  ┌─────▼─────┐ ┌─────▼──────┐         │           │
│  │ BinanceFuturesApi│  │ Room DB   │ │ Notifier & │         │           │
│  │ (OkHttp + Moshi) │  │ (Setups,  │ │ Mute1h     ├─────────┘           │
│  │                  │  │  Candles, │ │ Receiver   │                     │
│  └──────────────────┘  │  Dedupe)  │ └────────────┘                     │
│                        └───────────┘                                    │
└─────────────────────────────────▲───────────────────────────────────────┘
                                  │
┌─────────────────────────────────┴───────────────────────────────────────┐
│                    Background Execution & Scheduling                    │
│  ┌──────────────────────┐  ┌──────────────────┐  ┌───────────────────┐  │
│  │ ScannerForegroundSvc │  │ MacroAlarmSched  │  │ FallbackScanWorker│  │
│  │ (dataSync Loop)      │  │ (Exact Idle Wake)│  │ (WorkManager 15m) │  │
│  └──────────▲───────────┘  └────────┬─────────┘  └─────────┬─────────┘  │
│             └───────────────────────┴──────────────────────┘            │
│                         BootCompletedReceiver                           │
└─────────────────────────────────────────────────────────────────────────┘
```

### Data Model & State

- **Pure Engine Models**:
  - `Candle(t, o, h, l, c, v, closed)`
  - `MacroWindow(id, label, startMinute, endMinute, session, primary, off)`
  - `LegConfirmation` (`IfvgLeg`, `BreakerLeg` with zone bounds, confirm index, entry index, entry, sl, tp, risk, status)
  - `TradeSetup(id, symbol, tf, side, grade, sweepIndex, sweepTime, poolIndex, keyLevel, eq, rangeLow, rangeHigh, rangeFrom, macro, ifvg, breaker, smt, status, entry, sl, tp, entryIndex, entryTime, vol, dp, isSample)`
- **Room Persistence**:
  - `NotifiedSetupEntity`: Primary key `dedupeKey = "$symbol|$tf|$side|$sweepTime"`, `notifiedAtMs` — prevents duplicate alerts forever.
  - `StoredSetupEntity` & `StoredCandleSeriesEntity`: Caches latest scan results and serialized OHLCV candles so tapping a notification or restoring after process death loads the exact chart immediately.
- **DataStore Preferences**:
  - Selected timeframes, side/grade/book filters, min 24h quote volume, `weekdaysOnly`, `macroOnly`, `backgroundEnabled`, `scanIntervalMinutes` (`1, 2, 5, 15`), `notifyAPlusOnly`, `notifySmtOnly`, `soundEnabled`, `vibrationEnabled`, `quietHoursEnabled`, `quietStartMinutes`, `quietEndMinutes`, `mutedUntilEpochMs`, and `onboardingDismissed`.

### Interactive Component & State Mapping

- **Live NY Clock & Macro Countdown**: Driven by a 1-second ticker flow using `OsflEngine.nextMacro(now)` and `OsflEngine.fmtNY(now, true)`, rendering the active macro or countdown across Scanner and Foreground Service notifications.
- **Filter Controls (`ScannerScreen`)**: Mutate DataStore preferences and re-filter the visible setups flow reactively without re-fetching Binance unless `Scan` is triggered (or `Macro only` / `Any time` requires fetching off-macro prints).
- **Manual & Background Scan Coordination**: A shared scan coordinator prevents overlapping foreground/manual scans, emits `ScanProgressState(isScanning, completedJobs, totalJobs, currentSymbol, statusMessage, errorType)` via `StateFlow`, and exposes an `abortScan()` handle wired to coroutine `Job.cancel()`.
- **Notification Pipeline**: After each background or manual scan completes, active setups not yet in `notified_setups` are filtered by `A+ only`, `SMT only`, `Quiet Hours`, and `mutedUntilEpochMs`. Qualifying setups insert into `notified_setups` and post a high-importance notification with a deep-link `PendingIntent` (`setupId`) and a `"Mute 1h"` action `PendingIntent` targeting `MuteNotificationReceiver`.

### Key Sequences & Dependencies

- **Binance Regional & Network Handling**: HTTP `451` and `403` responses containing restricted-location/eligibility messages immediately abort remaining workers and surface a clear banner explaining that Binance Futures is blocked in the current region (with a `Retry` action and guidance in `README.md`).
- **Libraries & Build Setup**: Hilt (DI + WorkManager integration), WorkManager, Room (KSP), Preferences DataStore, Navigation Compose (type-safe `@Serializable` routes), OkHttp, Moshi (KSP codegen), Jetpack Compose Material 3, and Robolectric + JUnit4 + Coroutines Test for `buildModelMap()` and engine verification.
