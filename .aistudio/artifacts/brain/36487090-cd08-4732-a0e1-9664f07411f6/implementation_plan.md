# Live Charts & API Key IP-Block Diagnostics

Adds real-time updating candlestick charts (showing the live forming candle, trade entry, stop loss, 2R target, and live price badge) across **Paper Mode**, **Live Mode**, and **Setup Detail**, alongside an actionable Binance API-key IP-blocked diagnostic banner displaying the device's current outbound public IP.

---

### User Review & Critical Decisions

> [!IMPORTANT] All three product choices were confirmed during Phase 1 clarification and are locked into this design.

- **Confirmed Decision 1 (Live Chart Placement)**: Display a live-updating candlestick chart in **both** an expandable chart drawer inside each **Trades** card (Paper & Live) and inside **Setup Detail** when opened from Scanner or Trades.
- **Confirmed Decision 2 (Live Feed Transport)**: Stream real-time candle and price ticks from the **Binance USD-M Futures WebSocket** (`@kline_<tf>`) with an automatic **3-second REST klines fallback** if the WebSocket fails or disconnects.
- **Confirmed Decision 3 (IP-Blocked Error UX)**: Surface Binance `-2015` / IP-whitelist and `451`/`403` errors as a dedicated **actionable IP-block banner** on both **Trades** and **Settings**, automatically looking up and displaying the device's **current public IP** with copy and step-by-step fix instructions.

---

### 1. Overview & Core Concept

- **What It Does**:
  - Turns static post-scan charts into live market monitors during active Paper and Live trading: the rightmost forming candle updates tick-by-tick (`open`, `high`, `low`, `close`, `quoteVolume`) as Binance WebSocket messages arrive, and overlays the trade's actual fill price, Stop Loss, and 2R Target directly on the chart.
  - When Binance rejects API keys due to an IP whitelist mismatch, missing Futures permission, or regional restriction, replaces cryptic raw JSON errors with a high-contrast diagnostic banner showing the device's live outbound IPv4 address so the user can whitelist it immediately in Binance API Management.
- **Target Audience / Persona**: Traders running OSFL Scanner in Paper or Live mode on Android mobile/Wi-Fi networks where carrier or router IPs change frequently.
- **Key Value**: Traders visually verify live price action around their active Short entries (`$0.50` margin, max `2` concurrent) without leaving the app, and diagnose Binance IP-lock errors in seconds.

---

### 2. User Experience & Visual Design

- **Key User Flows**:
  1. **Expandable Live Chart in Trades (Paper & Live)**:
     - Each open position card (and closed trade history card) includes a compact **Chart** toggle chip (`Expand / Collapse`) alongside **Close Market**.
     - Expanding smoothly reveals an embedded `260.dp` live candlestick chart seeded with recent candles and streamed live via WebSocket (`LIVE · WS` green dot or `REST · 3s` amber indicator).
     - The chart plots dashed horizontal `ENTRY`, `STOP`, `2R TP`, and live mark/last price lines, plus a **"Full Chart"** shortcut to jump into `SetupDetailScreen`.
     - Expanding a new card automatically collapses any previously open inline chart so only one WebSocket stream runs at a time, keeping battery and data usage low.
  2. **Live Setup Detail Chart**:
     - Opening any setup or tapping a trade card opens `SetupDetailScreen`, which now preserves the user's zoom/pan viewport while smoothly updating the live forming candle (`closed = false`) and appending newly closed bars without resetting the camera.
     - If an active Paper or Live trade exists for that setup, `SetupDetailScreen` displays a compact live trade status pill (`OPEN · +$0.14` / `LIVE @ ...`) and overlays the actual fill entry alongside the model levels.
  3. **Actionable API-Key IP-Blocked Banner**:
     - Triggered automatically whenever Binance returns error code `-2015` (*"Invalid API-key, IP, or permissions for action"*), `-2014`/`-1022` key/signature errors, or HTTP `451`/`403` region blocks during key verification, balance sync, or order placement.
     - Displays a high-contrast `#2A1513` / `#E24B3B` diagnostic card at the top of **Trades** and inside **Settings -> Binance API Keys** with:
       - Clear cause title (*"Binance Blocked This IP / API Key (-2015)"* or *"Region Restricted (HTTP 451)"*).
       - Live detected **Device Public IP** (`Your IP: x.x.x.x`) with a **Copy IP** button and **Re-check** button.
       - Concise 3-step remediation checklist (add public IP to Binance API Management whitelist, confirm **Enable Futures** is checked, verify Mainnet vs. Futures Testnet toggle matches the key).

- **Visual Identity & Theme**:
  - Preserves the established dark editorial palette (`#12140F` background, `#191C15` surface, `#292E23` hairline borders, `#F2F0E8` primary ink, `#2F9D62` long/live green, `#E24B3B` short/alert red) and `IBM Plex Sans` + `IBM Plex Serif` typography.
  - Feed status pills (`WS LIVE` in `#2F9D62`, `REST 3s` in `#F2F0E8`, `CONNECTING` in `#9BA092`) follow the existing `MacroLivePill` dot-and-label style.
  - Interactive touch targets respect `48.dp` minimum size, Material ripples, and `WindowInsets.safeDrawing` / `navigationBars` edge-to-edge padding.

---

### 3. Key Product Decisions & Trade-Offs

- **Decision 1: Single Active Live Kline Stream**
  - *Chosen Approach*: Stream one active `(symbol, tf, useTestnet)` WebSocket kline subscription at a time for the currently expanded Trade card or open Setup Detail view, automatically closing when collapsed or navigating away.
  - *Why*: Eliminates background socket churn, avoids battery drain, and cleanly stays within `SetupDetail` and `Trades` lifecycles.
  - *Alternatives Considered*: Multiplexing all open symbols in a combined stream even when charts are collapsed — unnecessary complexity since max concurrent trades is `2` and collapsed cards only need 5s price ticker updates.

- **Decision 2: Seamless WebSocket-to-REST Fallback**
  - *Chosen Approach*: Fetch an initial 120–250 bar REST snapshot (`/fapi/v1/klines` including the unclosed bar) so the chart paints immediately, then attach the OkHttp WebSocket (`wss://fstream.binance.com/ws/<symbol>@kline_<tf>` or `wss://fstream.binancefuture.com/ws/...` for Testnet). If the socket fails or goes silent for >8s, seamlessly switch to a 3-second REST poll while retrying the socket with backoff.
  - *Why*: Ensures charts work even on restrictive corporate/mobile networks or VPNs that throttle WebSockets while delivering sub-second updates when sockets succeed.

- **Decision 3: Typed API Error Classification + Lazy Public IP Lookup**
  - *Chosen Approach*: Map Binance JSON error codes (`-2015`, `-2014`, `-1022`, `451`, `403`) into a structured `BinanceApiException.ApiKeyIpOrPermissionError` carrying raw code/message, and fetch the device's public IP from `https://api.ipify.org` only when such an error occurs (cached briefly in memory).
  - *Why*: Avoids extra network calls during normal operation while giving the user their exact egress IP (which frequently differs from Wi-Fi local IPs and rotates on mobile carrier/VPN connections) right when Binance asks for an IP whitelist.

---

### 4. Technical Architecture & Data Strategy

- **Architecture & Component Diagram**:

```text
┌────────────────────────────────────────────────────────────────────┐
│                        UI Layer (Jetpack Compose)                  │
│  ┌──────────────────────────┐    ┌──────────────────────────────┐  │
│  │       TradesScreen       │    │      SetupDetailScreen       │  │
│  │ • Expandable Trade Chart │    │ • Live Candles + Trade Overlay│ │
│  │ • IP-Block Action Banner │    │ • Preserved Zoom/Pan Camera  │  │
│  └────────────┬─────────────┘    └──────────────┬───────────────┘  │
│               │                                 │                  │
│  ┌────────────▼─────────────┐    ┌──────────────▼───────────────┐  │
│  │      TradesViewModel     │    │     SetupDetailViewModel     │  │
│  │ + SettingsViewModel      │    │   (liveCandleStream + trade) │  │
│  └────────────┬─────────────┘    └──────────────┬───────────────┘  │
└───────────────┼─────────────────────────────────┼──────────────────┘
                │                                 │
┌───────────────▼─────────────────────────────────▼──────────────────┐
│                     Domain & Data Services                         │
│  ┌──────────────────────────┐    ┌──────────────────────────────┐  │
│  │   LiveCandleRepository   │    │         TradeManager         │  │
│  │ • REST seed + 3s fallback│    │ • Structured ApiErrorState   │  │
│  │ • OkHttp WS @kline_<tf>  │    │ • Paper/Live trade status    │  │
│  └────────────┬─────────────┘    └──────────────┬───────────────┘  │
│               │                                 │                  │
│  ┌────────────▼─────────────┐    ┌──────────────▼───────────────┐  │
│  │   BinanceFuturesClient   │    │     BinanceSignedClient      │  │
│  │ • fetchKlines(closed/all)│    │ • Classify -2015 / 451 / 403 │  │
│  │ • Kline WebSocket listener│   │ • PublicIpResolver (ipify)   │  │
│  └──────────────────────────┘    └──────────────────────────────┘  │
└────────────────────────────────────────────────────────────────────┘
```

- **Data Model & State**:
  - **Live Chart Feed State**: Holds `candles: List<Candle>` (with live updating last candle), `feedSource: LiveFeedSource` (`CONNECTING`, `WEBSOCKET`, `REST_FALLBACK`, `ERROR`), and `lastTickPrice: Double?`.
  - **Candle Camera Preservation**: Update `CandlestickChart` so live candle ticks updating the final bar (`candles.lastIndex`) or appending 1 new bar do **not** wipe out the user's current `viewStart` / `viewCount` zoom and pan state; only reset camera when `setup.id` changes or the user double-taps.
  - **Active Trade Chart Overlay**: Optional `TradeChartOverlay(entryPrice, slPrice, tpPrice, livePrice, isShort)` parameter on `CandlestickChart` so expanded Paper/Live Trade cards render the exact fill price, stop, and 2R target even when viewing an older or sample-free trade record directly from Room.
  - **Structured API Error State (`TradingApiError`)**: Captures `kind` (`IP_OR_PERMISSION_BLOCKED`, `RESTRICTED_REGION`, `INVALID_CREDENTIALS`, `NETWORK`, `OTHER`), `binanceCode`, `rawMessage`, `detectedPublicIp`, and `isFetchingIp` inside `TradingRuntimeStatus`, shared across both `TradesViewModel` and `SettingsViewModel`.

- **Interactive Component & State Mapping**:
  - **Trades Card Chart Toggle**: Tapping `Chart` sets `expandedTradeId` in `TradesViewModel`, starting a `flatMapLatest` live candle stream for that trade's `(symbol, tf, testnet)` and feeding updates into the card's embedded `CandlestickChart` (with `TradeChartOverlay`) plus feeding the latest close into unrealized PnL display; tapping again collapses and cancels the stream.
  - **Setup Detail Live Feed**: `SetupDetailViewModel` merges cached Room candles with a live `LiveCandleRepository.streamCandles(...)` flow whenever `setup != null && !setup.isSample`, plus observes any matching trade from `TradeManager.allTradesFlow` to display live trade PnL and entry line.
  - **IP-Block Diagnostic Banner**: When `BinanceSignedClient` catches Binance `-2015` (or `451`/`403`), `TradeManager` populates `TradingRuntimeStatus.apiError` and triggers a non-blocking lookup on `https://api.ipify.org`. Users can tap **Copy IP** (copies via `LocalClipboardManager`), **Settings / Keys** to adjust Testnet or keys, or **Retry** to re-verify immediately.
