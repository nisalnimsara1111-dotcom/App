package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.preferences.SettingsStore
import com.example.data.preferences.TradeMode
import com.example.data.preferences.TradeRiskMode
import com.example.data.preferences.UserSettings
import com.example.data.trading.TradingRuntimeStatus
import com.example.ui.components.ApiErrorDiagnosticBanner
import com.example.ui.components.OsflSegChip
import com.example.ui.theme.OsflTheme
import java.util.Locale

@Composable
fun TradingSettingsSection(
    settings: UserSettings,
    runtimeStatus: TradingRuntimeStatus,
    initialApiKey: String,
    initialApiSecret: String,
    onSetTradeMode: (TradeMode) -> Unit,
    onSetTradeRiskMode: (TradeRiskMode) -> Unit,
    onSetMarginPerTrade: (Double) -> Unit,
    onSetLeverage: (Int) -> Unit,
    onSetMaxConcurrent: (Int) -> Unit,
    onSetSellOnly: (Boolean) -> Unit,
    onSaveAndVerifyKeys: (String, String) -> Unit,
    onClearKeys: () -> Unit,
    onResetPaperWallet: () -> Unit,
    onRefreshPublicIp: () -> Unit,
    onRetryVerifyKeys: () -> Unit,
    onDismissApiError: () -> Unit,
) {
    var apiKeyInput by remember { mutableStateOf(initialApiKey) }
    var apiSecretInput by remember { mutableStateOf(initialApiSecret) }
    var showSecret by remember { mutableStateOf(false) }
    var marginText by remember { mutableStateOf(String.format(Locale.US, "%.2f", settings.marginPerTradeUsdt)) }
    var showLiveConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(initialApiKey, initialApiSecret) {
        if (apiKeyInput.isBlank() && initialApiKey.isNotBlank()) apiKeyInput = initialApiKey
        if (apiSecretInput.isBlank() && initialApiSecret.isNotBlank()) apiSecretInput = initialApiSecret
    }

    LaunchedEffect(settings.marginPerTradeUsdt) {
        val formatted = String.format(Locale.US, "%.2f", settings.marginPerTradeUsdt)
        if (marginText.toDoubleOrNull() != settings.marginPerTradeUsdt) {
            marginText = formatted
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .border(1.dp, OsflTheme.colors.line)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "PAPER & LIVE TRADING (BINANCE USD-M)",
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.faint,
        )

        // Mode chips
        Text(
            text = "Execution mode",
            style = MaterialTheme.typography.titleSmall,
            color = OsflTheme.colors.fg,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TradeMode.entries.forEach { mode ->
                val bg = when (mode) {
                    TradeMode.OFF -> OsflTheme.colors.fg
                    TradeMode.PAPER -> OsflTheme.colors.longAccent
                    TradeMode.LIVE -> OsflTheme.colors.shortAccent
                }
                val fg = when (mode) {
                    TradeMode.OFF -> OsflTheme.colors.bg
                    TradeMode.PAPER -> OsflTheme.colors.onLong
                    TradeMode.LIVE -> OsflTheme.colors.onShort
                }
                OsflSegChip(
                    label = mode.label,
                    selected = settings.tradeMode == mode,
                    onClick = {
                        if (mode == TradeMode.LIVE) {
                            showLiveConfirm = true
                        } else {
                            onSetTradeMode(mode)
                        }
                    },
                    selectedBg = bg,
                    selectedFg = fg,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_trade_mode_${mode.wire}"),
                )
            }
        }

        HorizontalDivider(color = OsflTheme.colors.line)

        // Minimum margin per trade ($0.50 floor)
        Text(
            text = "Margin per trade (USDT, min $0.50)",
            style = MaterialTheme.typography.titleSmall,
            color = OsflTheme.colors.fg,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = marginText,
                onValueChange = { raw ->
                    marginText = raw
                    raw.toDoubleOrNull()?.let { parsed ->
                        if (parsed >= 0.50) onSetMarginPerTrade(parsed)
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = osflTextFieldColors(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_margin_input"),
            )
            listOf(0.50, 1.00, 5.00).forEach { preset ->
                OsflSegChip(
                    label = "$${String.format(Locale.US, "%.2f", preset)}",
                    selected = kotlin.math.abs(settings.marginPerTradeUsdt - preset) < 0.001,
                    onClick = {
                        marginText = String.format(Locale.US, "%.2f", preset)
                        onSetMarginPerTrade(preset)
                    },
                    compact = true,
                )
            }
        }
        Text(
            text = "Order notional = $${String.format(Locale.US, "%.2f", settings.marginPerTradeUsdt * settings.tradeLeverage)} USDT (${settings.tradeLeverage}x isolated margin).",
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
        )

        // Leverage chips
        Text(
            text = "Isolated leverage",
            style = MaterialTheme.typography.titleSmall,
            color = OsflTheme.colors.fg,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsStore.VALID_LEVERAGES.forEach { lev ->
                OsflSegChip(
                    label = "${lev}x",
                    selected = settings.tradeLeverage == lev,
                    onClick = { onSetLeverage(lev) },
                    modifier = Modifier.testTag("leverage_${lev}x"),
                )
            }
        }

        HorizontalDivider(color = OsflTheme.colors.line)

        // Max concurrent trades (default 2)
        Text(
            text = "Max concurrent open trades",
            style = MaterialTheme.typography.titleSmall,
            color = OsflTheme.colors.fg,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 2, 3).forEach { maxCount ->
                OsflSegChip(
                    label = "$maxCount trades",
                    selected = settings.maxConcurrentTrades == maxCount,
                    onClick = { onSetMaxConcurrent(maxCount) },
                    modifier = Modifier.testTag("max_trades_$maxCount"),
                )
            }
        }

        // Sell-only toggle (default true)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Only SELL (Short) trades",
                    style = MaterialTheme.typography.titleSmall,
                    color = OsflTheme.colors.fg,
                )
                Text(
                    text = "Restrict Paper and Live auto-execution strictly to SHORT setups.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.muted,
                )
            }
            Switch(
                checked = settings.sellOnlyTrades,
                onCheckedChange = onSetSellOnly,
                modifier = Modifier.testTag("settings_sell_only_switch"),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = OsflTheme.colors.onShort,
                    checkedTrackColor = OsflTheme.colors.shortAccent,
                    uncheckedThumbColor = OsflTheme.colors.muted,
                    uncheckedTrackColor = OsflTheme.colors.surfaceElevated,
                ),
            )
        }

        HorizontalDivider(color = OsflTheme.colors.line)

        // SL / TP target rule (Prev Liquidity vs 1:2 R:R)
        Text(
            text = "SL / TP target rule",
            style = MaterialTheme.typography.titleSmall,
            color = OsflTheme.colors.fg,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TradeRiskMode.entries.forEach { rMode ->
                OsflSegChip(
                    label = rMode.label,
                    selected = settings.tradeRiskMode == rMode,
                    onClick = { onSetTradeRiskMode(rMode) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_risk_mode_${rMode.wire}"),
                )
            }
        }
        Text(
            text = if (settings.tradeRiskMode == TradeRiskMode.PREV_LIQUIDITY) {
                "Stop places above/below prior protected swing liquidity; TP targets prior opposing SSL/BSL liquidity."
            } else {
                "Stop places at the sweep extreme; TP targets fixed 1:2 risk-to-reward."
            },
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
        )

        HorizontalDivider(color = OsflTheme.colors.line)

        // Paper balance reset
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Paper wallet (Binance USD-M Futures prices)",
                    style = MaterialTheme.typography.titleSmall,
                    color = OsflTheme.colors.fg,
                )
                Text(
                    text = "$${String.format(Locale.US, "%.2f", settings.paperBalanceUsdt)} USDT",
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.longAccent,
                )
            }
            OutlinedButton(
                onClick = onResetPaperWallet,
                modifier = Modifier.testTag("settings_reset_paper_btn"),
                shape = RoundedCornerShape(2.dp),
                border = BorderStroke(1.dp, OsflTheme.colors.line),
            ) {
                Text("Reset Paper ($100)", color = OsflTheme.colors.fg)
            }
        }

        HorizontalDivider(color = OsflTheme.colors.line)

        // Binance API Keys section
        Text(
            text = "BINANCE API KEYS (ENCRYPTED IN ANDROID KEYSTORE)",
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.faint,
        )
        OutlinedTextField(
            value = apiKeyInput,
            onValueChange = { apiKeyInput = it },
            label = { Text("Binance API Key") },
            singleLine = true,
            colors = osflTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_api_key_input"),
        )
        OutlinedTextField(
            value = apiSecretInput,
            onValueChange = { apiSecretInput = it },
            label = { Text("Binance API Secret") },
            singleLine = true,
            visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showSecret = !showSecret }) {
                    Icon(
                        imageVector = if (showSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showSecret) "Hide API secret" else "Show API secret",
                        tint = OsflTheme.colors.muted,
                    )
                }
            },
            colors = osflTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_api_secret_input"),
        )

        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Network: Binance USD-M Futures Mainnet",
                style = MaterialTheme.typography.titleSmall,
                color = OsflTheme.colors.fg,
            )
            Text(
                text = "Both Live execution and Paper simulation use fapi.binance.com & fstream.binance.com.",
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.muted,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { onSaveAndVerifyKeys(apiKeyInput, apiSecretInput) },
                enabled = apiKeyInput.isNotBlank() && apiSecretInput.isNotBlank() && !runtimeStatus.isVerifyingCredentials,
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_save_verify_keys_btn"),
                shape = RoundedCornerShape(2.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = OsflTheme.colors.longAccent,
                    contentColor = OsflTheme.colors.onLong,
                ),
            ) {
                Text(
                    text = if (runtimeStatus.isVerifyingCredentials) "Verifying…" else "Save & Verify Keys",
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (settings.hasApiKeys) {
                OutlinedButton(
                    onClick = {
                        apiKeyInput = ""
                        apiSecretInput = ""
                        onClearKeys()
                    },
                    modifier = Modifier.testTag("settings_clear_keys_btn"),
                    shape = RoundedCornerShape(2.dp),
                    border = BorderStroke(1.dp, OsflTheme.colors.shortAccent),
                ) {
                    Text("Clear", color = OsflTheme.colors.shortAccent)
                }
            }
        }

        if (runtimeStatus.apiError != null) {
            ApiErrorDiagnosticBanner(
                apiError = runtimeStatus.apiError,
                useTestnet = settings.useBinanceTestnet,
                onRetry = onRetryVerifyKeys,
                onRecheckIp = onRefreshPublicIp,
                onDismiss = onDismissApiError,
                isVerifying = runtimeStatus.isVerifyingCredentials,
            )
        } else if (!runtimeStatus.lastErrorMessage.isNullOrBlank()) {
            Text(
                text = runtimeStatus.lastErrorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.shortAccent,
            )
        } else if (runtimeStatus.liveBalanceUsdt != null) {
            Text(
                text = "Verified Binance USDT balance: $${String.format(Locale.US, "%.2f", runtimeStatus.liveBalanceUsdt)}",
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.longAccent,
            )
        }
    }

    if (showLiveConfirm) {
        AlertDialog(
            onDismissRequest = { showLiveConfirm = false },
            containerColor = OsflTheme.colors.surface,
            titleContentColor = OsflTheme.colors.fg,
            title = { Text("Switch to Live Trading?") },
            text = {
                Text(
                    text = if (!settings.hasApiKeys) {
                        "Save and verify your Binance API Key and Secret below before enabling Live mode."
                    } else {
                        "Live mode submits real orders ($${String.format(Locale.US, "%.2f", settings.marginPerTradeUsdt)} margin @ ${settings.tradeLeverage}x, max ${settings.maxConcurrentTrades} open)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.muted,
                )
            },
            confirmButton = {
                if (settings.hasApiKeys) {
                    Button(
                        onClick = {
                            showLiveConfirm = false
                            onSetTradeMode(TradeMode.LIVE)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = OsflTheme.colors.shortAccent,
                            contentColor = OsflTheme.colors.onShort,
                        ),
                    ) {
                        Text("Confirm Live")
                    }
                } else {
                    TextButton(onClick = { showLiveConfirm = false }) {
                        Text("OK", color = OsflTheme.colors.fg)
                    }
                }
            },
            dismissButton = {
                if (settings.hasApiKeys) {
                    TextButton(onClick = { showLiveConfirm = false }) {
                        Text("Cancel", color = OsflTheme.colors.muted)
                    }
                }
            },
        )
    }
}
