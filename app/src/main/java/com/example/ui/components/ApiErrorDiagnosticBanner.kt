package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.trading.TradingApiError
import com.example.data.trading.TradingApiErrorKind
import com.example.ui.theme.OsflTheme

@Composable
fun ApiErrorDiagnosticBanner(
    apiError: TradingApiError,
    useTestnet: Boolean,
    onRetry: () -> Unit,
    onRecheckIp: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isVerifying: Boolean = false,
    onEditKeys: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    var copiedIp by remember(apiError.detectedPublicIp) { mutableStateOf(false) }

    val headline = when (apiError.kind) {
        TradingApiErrorKind.IP_OR_PERMISSION_BLOCKED ->
            "Binance Blocked This IP / API Key (${apiError.binanceCode ?: -2015})"
        TradingApiErrorKind.RESTRICTED_REGION ->
            "Binance Restricted Region (${apiError.binanceCode ?: 451})"
        TradingApiErrorKind.INVALID_CREDENTIALS ->
            "Invalid API Key or Signature (${apiError.binanceCode ?: ""})"
        TradingApiErrorKind.NETWORK ->
            "Network Error Reaching Binance"
        TradingApiErrorKind.OTHER ->
            "Binance API Error"
    }

    val showIpPanel = apiError.kind == TradingApiErrorKind.IP_OR_PERMISSION_BLOCKED ||
        apiError.kind == TradingApiErrorKind.RESTRICTED_REGION

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.shortDim)
            .border(1.dp, OsflTheme.colors.shortAccent)
            .padding(14.dp)
            .testTag("api_error_diagnostic_banner"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = headline,
                tint = OsflTheme.colors.shortAccent,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = headline,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = OsflTheme.colors.fg,
            )
        }

        Text(
            text = apiError.rawMessage,
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
        )

        if (showIpPanel) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(OsflTheme.colors.bg)
                    .border(1.dp, OsflTheme.colors.line)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "CURRENT DEVICE PUBLIC IP",
                        style = MaterialTheme.typography.labelSmall,
                        color = OsflTheme.colors.faint,
                    )
                    Text(
                        text = when {
                            apiError.isFetchingIp -> "Detecting public IP…"
                            !apiError.detectedPublicIp.isNullOrBlank() -> apiError.detectedPublicIp
                            else -> "Unavailable (check internet)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = OsflTheme.colors.fg,
                        modifier = Modifier.testTag("detected_public_ip_text"),
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!apiError.detectedPublicIp.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(apiError.detectedPublicIp))
                                copiedIp = true
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("copy_public_ip_btn"),
                            shape = RoundedCornerShape(2.dp),
                            border = BorderStroke(1.dp, OsflTheme.colors.line),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "Copy public IP",
                                tint = OsflTheme.colors.fg,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(
                                text = if (copiedIp) "Copied" else "Copy IP",
                                style = MaterialTheme.typography.bodySmall,
                                color = OsflTheme.colors.fg,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onRecheckIp,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("recheck_public_ip_btn"),
                        shape = RoundedCornerShape(2.dp),
                        border = BorderStroke(1.dp, OsflTheme.colors.line),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Re-check public IP",
                            tint = OsflTheme.colors.muted,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            if (!apiError.diagnosticHint.isNullOrBlank()) {
                Text(
                    text = apiError.diagnosticHint,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = OsflTheme.colors.fg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(OsflTheme.colors.bg)
                        .border(1.dp, OsflTheme.colors.shortAccent)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("api_error_diagnostic_hint"),
                )
            }

            if (apiError.kind == TradingApiErrorKind.IP_OR_PERMISSION_BLOCKED) {
                Text(
                    text = "How to fix:\n" +
                        "1. Whitelist the public IP above in Binance API Management (mobile/Wi-Fi IPs rotate).\n" +
                        "2. Ensure 'Enable Futures' permission is checked on this API key.\n" +
                        "3. Confirm your API key was created on Binance Mainnet (fapi.binance.com), not Testnet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.fg,
                )
            } else {
                Text(
                    text = "Binance blocked USD-M Futures from this region/IP. Connect via a VPN in an eligible region and tap Retry.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.fg,
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onRetry,
                enabled = !isVerifying,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("api_error_retry_btn"),
                shape = RoundedCornerShape(2.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = OsflTheme.colors.fg,
                    contentColor = OsflTheme.colors.bg,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                if (isVerifying) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = OsflTheme.colors.bg,
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Verifying…", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Retry", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (onEditKeys != null) {
                OutlinedButton(
                    onClick = onEditKeys,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("api_error_edit_keys_btn"),
                    shape = RoundedCornerShape(2.dp),
                    border = BorderStroke(1.dp, OsflTheme.colors.fg),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text("Edit Keys", color = OsflTheme.colors.fg, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Text("Dismiss", color = OsflTheme.colors.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
