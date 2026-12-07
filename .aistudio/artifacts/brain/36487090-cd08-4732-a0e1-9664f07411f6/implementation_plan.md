# Entry-Now Valid-Zone Scanner Filtering

Restrict the market scanner, background alerts, and auto-execution feed to fresh **Entry Now** setups confirmed within the last 1–2 candles whose live price remains inside or near the valid entry zone under 0.5R progress, excluding all expired, chased, or completed signals during every scan.

## User Review & Critical Decisions

> [!IMPORTANT]
> The following behavior reflects your confirmed choices and defines the exact scanning and filtering thresholds.

- **Confirmed Decision 1 — Entry Freshness Window**: A live setup only qualifies as **Entry Now** if its active entry (IFVG inversion or Breaker break) confirmed within the **last 1 to 2 candles** relative to the latest candle on that timeframe.
- **Confirmed Decision 2 — Valid Zone & Price Condition**: Live price must still be favorable against the stop and target, remain near or inside the IFVG/Breaker entry zone, and have progressed **less than 0.5R** toward the target (no chased breakouts).
- **Confirmed Decision 3 — Expired & Completed Signal Handling**: All expired, aged (`> 2` candles), extended (`>= 0.5R`), stopped-out, or already-targeted setups are **excluded during the scan itself** rather than stored or surfaced in a Recent history list.

---

## 1. Overview & Core Concept

- **What It Does**: Updates the OSFL signal engine, scan repository, and Scanner UI so every manual or background scan returns strictly actionable, in-zone **Entry Now** opportunities instead of historical or stale setups.
- **Target Audience / Persona**: Active USD-M Futures traders running live or paper execution who only want immediate, non-chased entries inside fresh IFVG/Breaker zones.
- **Key Value**: Eliminates false noise in the Scanner book, prevents alerts on hours-old signals, and guarantees Paper/Live auto-execution only evaluates setups that are genuinely tradable right now.

---

## 2. User Experience & Visual Design

- **Key User Flows**:
  1. **Scan Launch**: User taps **Scan Binance** (or background monitor wakes on macro/interval). The 5-worker scan pipeline evaluates all qualifying USDT-M perpetuals across selected timeframes.
  2. **Entry-Now Screening**: As each market completes, only setups with an entry confirmed within 0–2 candles, `ACTIVE` status, and live price near the entry zone (`< 0.5R` progress) enter the live match count and Scanner book.
  3. **Live Setup Book**: Matching rows display an explicit **Entry Now** freshness pill (e.g., `0–2c · 0.18R` and `Valid Zone`) alongside direction, grade, Entry, Stop, 2R, Liq SL, and Liq TP metrics.
  4. **Zero-Match Feedback**: When all markets lack a fresh in-zone entry, the Scanner displays a clear dark-surface empty card explaining that expired/extended prints were filtered out and no Entry-Now zones are active yet.
- **Visual Identity & Theme**:
  - *Aesthetic Direction*: Preserves the existing high-contrast dark editorial trading terminal aesthetic with crisp `1.dp` hairline dividers and dense numeric readability.
  - *Color Palette & Mood*: Deep charcoal/black canvas (`OsflTheme.colors.bg` / `surface`), emerald green (`longAccent`) for valid-zone/long indicators, coral red (`shortAccent`) for short highlights and stops, and muted slate (`muted`/`faint`) for secondary metrics.
  - *Typography & Hierarchy*: Display serif masthead title paired with clean tabular sans-serif numeric metrics and uppercase micro-labels (`ENTRY NOW`, `VALID ZONE`).
  - *Component Styling & Layout*: Existing segmented controls with `minimumInteractiveComponentSize()` (`48.dp`), `FlowRow` price readouts, and full-width hairline-bordered cards without visual clutter.
- **Interactive Feedback & Motion**:
  - Live pipeline counter (`liveMatchedCount`) updates smoothly in real time showing only valid Entry-Now matches rather than inflating with expired historical trades.

---

## 3. Key Product Decisions & Trade-Offs

- **Decision 1 — Engine-Level Filtering vs. UI-Only Filtering**
  - *Chosen Approach*: Enforce freshness (`<= 2` candles since entry) and `< 0.5R` zone validity inside the core setup detector when running live scans (`entryNowOnly = true`), keeping a bypass flag only for the illustrative Sample Model Map.
  - *Why*: Filtering during detection prevents stale setups from reaching local storage, firing push notifications, or triggering Paper/Live orders, while keeping the illustrative model map intact for onboarding/empty-launch charts.
  - *Alternatives Considered*: Filtering only in the Scanner screen ViewModel would still allow expired setups into notifications and database cache.
- **Decision 2 — Removing Expired History from Scanner Book**
  - *Chosen Approach*: Replace the `Active / Recent` split with a streamlined **Entry Now** scope (persisting only valid Entry-Now setups after each scan), while closed/historical executed trades remain accessible in the **Trades** tab.
  - *Why*: Directly satisfies excluding expired signals during scan without losing execution history for actual Paper/Live trades.
  - *Alternatives Considered*: Retaining a `Recent` toggle with empty results once expired setups are excluded at scan time.
- **Decision 3 — Risk Baseline for 0.5R Progress Check**
  - *Chosen Approach*: Measure `progressR` against the active stop-to-entry risk distance using the current candle close (`candles.last().c`), rejecting any signal at or beyond `0.5R` toward target or already invalid beyond stop.
  - *Why*: Ensures a uniform, objective cutoff whether the signal trades off IFVG, Breaker, or Previous Liquidity SL/TP.

---

## 4. Technical Architecture & Data Strategy

- **Architecture & Component Diagram**:

```
┌──────────────────────────────────────────────────────────────────────┐
│                        Binance USD-M Futures                         │
│             Closed + Live Forming Klines & Ticker Prices             │
└──────────────────────────────────┬───────────────────────────────────┘
                                   │
                                   ▼
┌──────────────────────────────────────────────────────────────────────┐
│                       OSFL Signal Engine                             │
│  1. Sweep + PD Array + IFVG/Breaker Detection                        │
│  2. Entry-Now Gate (when entryNowOnly = true):                       │
│     • Status must be ACTIVE (never TARGET or STOPPED)                │
│     • Entry candle age: 0..2 bars from latest candle                 │
│     • Live price valid against SL & < 0.5R progress toward TP        │
│     • Live price inside or retesting IFVG / Breaker / entry zone     │
└──────────────────────────────────┬───────────────────────────────────┘
                                   │ Valid Entry-Now Setups Only
                                   ▼
┌──────────────────────────────────────────────────────────────────────┐
│                       Scan Repository & Cache                        │
│  • Stores only Entry-Now valid setups (clears prior expired rows)    │
│  • Emits accurate liveMatchedCount to Scan Pipeline UI               │
│  • Forwards only Entry-Now setups to Alerts & Paper/Live Trader      │
└───────────────────────────┬──────────────────────┬───────────────────┘
                            │                      │
                            ▼                      ▼
┌──────────────────────────────────┐  ┌────────────────────────────────┐
│          Scanner Screen          │  │     Alerts & Auto-Trading      │
│  • "Entry Now · Valid Zone" bar  │  │  • Notifies on fresh zones     │
│  • Freshness & R-progress pill   │  │  • Executes Paper/Live entries │
└──────────────────────────────────┘  └────────────────────────────────┘
```

- **Data Model & State**:
  - Extend the setup model with optional, backward-compatible zone telemetry fields (`candlesSinceEntry`, `progressR`, `inValidZone`) so cards can show exact age (e.g., `0c`, `1c`, `2c`) and R-progress (`0.12R`).
  - Extend scan options with `entryNowOnly` (defaulting to `true` for live market scans and `false` only for the static illustrative sample chart).
- **Interactive Component & State Mapping**:
  - **Scan Trigger / Stop Button**: Starts a fresh scan that replaces any old cached setups exclusively with newly validated Entry-Now setups.
  - **Scanner Book Bar & Filter Chips**: Reflects `Entry Now` counts (`X entry now`) and continues supporting Side (`All`/`Long`/`Short`), Grade (`All`/`A+`/`A`), Timeframe, Macro/Weekdays, and Symbol search filters over the Entry-Now set.
  - **Setup Cards**: Clicking any Entry-Now setup opens the full interactive candlestick chart and checklist to inspect the active zone or place a manual Paper/Live order.
