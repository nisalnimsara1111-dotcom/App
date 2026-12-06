package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.preferences.NotifyGradeFilter
import com.example.data.preferences.SettingsStore
import com.example.ui.components.OsflSegChip
import com.example.ui.components.openAppDetailsIntent
import com.example.ui.theme.OsflTheme
import com.example.ui.viewmodel.SettingsViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@SuppressLint("BatteryLife")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val tradingStatus by viewModel.tradingRuntimeStatus.collectAsStateWithLifecycle()
    val loadedCreds by viewModel.loadedCredentials.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onScreenResumed()
    }

    var editingQuietStart by remember { mutableStateOf(false) }
    var editingQuietEnd by remember { mutableStateOf(false) }

    val now = System.currentTimeMillis()
    val isMuted = settings.mutedUntilEpochMs > now

    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val batteryUnrestricted = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    val notifGranted = viewModel.hasNotificationPermission()
    val exactAlarmsGranted = viewModel.canScheduleExactAlarms()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(OsflTheme.colors.bg),
        contentAlignment = Alignment.TopCenter,
    ) {
        val wide = maxWidth >= 840.dp
        val listModifier = if (wide) {
            Modifier.widthIn(max = 760.dp).fillMaxSize()
        } else {
            Modifier.fillMaxSize()
        }

        LazyColumn(
            modifier = listModifier,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.displaySmall,
                    color = OsflTheme.colors.fg,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Configure background scanning intervals, alert grading, quiet hours, and Doze reliability.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.muted,
                )
            }

            if (isMuted) {
                item {
                    val formatted = Instant.ofEpochMilli(settings.mutedUntilEpochMs)
                        .atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("HH:mm"))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(OsflTheme.colors.shortDim)
                            .border(1.dp, OsflTheme.colors.shortAccent)
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Alerts Muted Until $formatted",
                                style = MaterialTheme.typography.titleSmall,
                                color = OsflTheme.colors.fg,
                            )
                            Text(
                                text = "Triggered by Mute 1h action.",
                                style = MaterialTheme.typography.bodySmall,
                                color = OsflTheme.colors.muted,
                            )
                        }
                        OutlinedButton(
                            onClick = viewModel::clearMute,
                            modifier = Modifier.testTag("settings_unmute_btn"),
                            shape = RoundedCornerShape(2.dp),
                            border = BorderStroke(1.dp, OsflTheme.colors.fg),
                        ) {
                            Text("Unmute", color = OsflTheme.colors.fg)
                        }
                    }
                }
            }

            item {
                TradingSettingsSection(
                    settings = settings,
                    runtimeStatus = tradingStatus,
                    initialApiKey = loadedCreds.first,
                    initialApiSecret = loadedCreds.second,
                    onSetTradeMode = viewModel::setTradeMode,
                    onSetTradeRiskMode = viewModel::setTradeRiskMode,
                    onSetMarginPerTrade = viewModel::setMarginPerTradeUsdt,
                    onSetLeverage = viewModel::setTradeLeverage,
                    onSetMaxConcurrent = viewModel::setMaxConcurrentTrades,
                    onSetSellOnly = viewModel::setSellOnlyTrades,
                    onSaveAndVerifyKeys = viewModel::saveAndVerifyApiKeys,
                    onClearKeys = viewModel::clearApiKeys,
                    onResetPaperWallet = viewModel::resetPaperWallet,
                    onRefreshPublicIp = viewModel::refreshPublicIp,
                    onRetryVerifyKeys = viewModel::retryVerifyKeys,
                    onDismissApiError = viewModel::dismissApiError,
                )
            }

            item {
                SettingsSectionCard(title = "BACKGROUND SCANNING") {
                    SettingsSwitchRow(
                        title = "Enable background monitor",
                        subtitle = if (settings.macroOnly) {
                            "Runs foreground service during NY macros (wakes 5m before start via exact alarm) plus 15m WorkManager fallback."
                        } else {
                            "Any time mode: runs foreground service continuously on the selected interval."
                        },
                        checked = settings.backgroundScanEnabled,
                        testTag = "settings_bg_switch",
                        onCheckedChange = viewModel::setBackgroundScanEnabled,
                    )

                    HorizontalDivider(color = OsflTheme.colors.line)

                    Column(
                        modifier = Modifier.padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Scan interval",
                            style = MaterialTheme.typography.titleSmall,
                            color = OsflTheme.colors.fg,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsStore.VALID_INTERVALS.forEach { mins ->
                                OsflSegChip(
                                    label = "${mins}m",
                                    selected = settings.scanIntervalMinutes == mins,
                                    onClick = { viewModel.setScanIntervalMinutes(mins) },
                                    modifier = Modifier.testTag("interval_${mins}m"),
                                )
                            }
                        }
                    }
                }
            }

            item {
                SettingsSectionCard(title = "LOCAL ALERTS & FILTERING") {
                    Column(
                        modifier = Modifier.padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Notify on setup grade",
                            style = MaterialTheme.typography.titleSmall,
                            color = OsflTheme.colors.fg,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NotifyGradeFilter.entries.forEach { mode ->
                                OsflSegChip(
                                    label = mode.label,
                                    selected = settings.notifyGradeFilter == mode,
                                    onClick = { viewModel.setNotifyGradeFilter(mode) },
                                    modifier = Modifier.testTag("notify_grade_${mode.wire}"),
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = OsflTheme.colors.line)

                    SettingsSwitchRow(
                        title = "Notify on SMT divergence only",
                        subtitle = "Alert only when BTCUSDT/ETHUSDT failed to confirm the sweep extreme.",
                        checked = settings.notifySmtOnly,
                        testTag = "settings_smt_only_switch",
                        onCheckedChange = viewModel::setNotifySmtOnly,
                    )

                    HorizontalDivider(color = OsflTheme.colors.line)

                    SettingsSwitchRow(
                        title = "Notification sound",
                        subtitle = "Play alert tone on new active setups.",
                        checked = settings.soundEnabled,
                        testTag = "settings_sound_switch",
                        onCheckedChange = viewModel::setSoundEnabled,
                    )

                    HorizontalDivider(color = OsflTheme.colors.line)

                    SettingsSwitchRow(
                        title = "Vibration",
                        subtitle = "Vibrate device on new active setups.",
                        checked = settings.vibrationEnabled,
                        testTag = "settings_vibration_switch",
                        onCheckedChange = viewModel::setVibrationEnabled,
                    )

                    HorizontalDivider(color = OsflTheme.colors.line)

                    SettingsSwitchRow(
                        title = "Quiet hours",
                        subtitle = "Suppress trade alerts during local sleep/quiet window.",
                        checked = settings.quietHoursEnabled,
                        testTag = "settings_quiet_hours_switch",
                        onCheckedChange = viewModel::setQuietHoursEnabled,
                    )

                    if (settings.quietHoursEnabled) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            QuietTimeButton(
                                label = "Quiet start",
                                minutes = settings.quietStartMinutes,
                                onClick = { editingQuietStart = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("quiet_start_btn"),
                            )
                            QuietTimeButton(
                                label = "Quiet end",
                                minutes = settings.quietEndMinutes,
                                onClick = { editingQuietEnd = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("quiet_end_btn"),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = viewModel::sendTestAlert,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_test_alert_btn"),
                        shape = RoundedCornerShape(2.dp),
                        border = BorderStroke(1.dp, OsflTheme.colors.line),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = OsflTheme.colors.fg),
                    ) {
                        Text("Send Test Alert")
                    }
                }
            }

            item {
                SettingsSectionCard(title = "ANDROID RELIABILITY & PERMISSIONS") {
                    PermissionStatusRow(
                        title = "Notifications (POST_NOTIFICATIONS)",
                        statusText = if (notifGranted) "Granted" else "Denied — tap to open settings",
                        ok = notifGranted,
                        onClick = { context.startActivity(openAppDetailsIntent(context)) },
                    )
                    HorizontalDivider(color = OsflTheme.colors.line)
                    PermissionStatusRow(
                        title = "Battery Optimization",
                        statusText = if (batteryUnrestricted) "Unrestricted" else "Optimized — tap to allow unrestricted",
                        ok = batteryUnrestricted,
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${context.packageName}"),
                            )
                            runCatching { context.startActivity(intent) }
                                .onFailure { context.startActivity(openAppDetailsIntent(context)) }
                        },
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        HorizontalDivider(color = OsflTheme.colors.line)
                        PermissionStatusRow(
                            title = "Exact Macro Alarms",
                            statusText = if (exactAlarmsGranted) "Allowed" else "Restricted — tap to grant",
                            ok = exactAlarmsGranted,
                            onClick = {
                                val intent = Intent(
                                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                    Uri.parse("package:${context.packageName}"),
                                )
                                runCatching { context.startActivity(intent) }
                            },
                        )
                    }
                    HorizontalDivider(color = OsflTheme.colors.line)
                    PermissionStatusRow(
                        title = "OEM Autostart & Boot Recovery",
                        statusText = "Open App Info to verify Autostart on MIUI/ColorOS/OnePlus",
                        ok = true,
                        onClick = { context.startActivity(openAppDetailsIntent(context)) },
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = viewModel::reopenOnboarding,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reopen_onboarding_btn"),
                        shape = RoundedCornerShape(2.dp),
                        border = BorderStroke(1.dp, OsflTheme.colors.line),
                    ) {
                        Text("Show First-Run Setup Guide", color = OsflTheme.colors.muted)
                    }
                }
            }
        }
    }

    if (editingQuietStart) {
        val pickerState = rememberTimePickerState(
            initialHour = settings.quietStartMinutes / 60,
            initialMinute = settings.quietStartMinutes % 60,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { editingQuietStart = false },
            containerColor = OsflTheme.colors.surface,
            titleContentColor = OsflTheme.colors.fg,
            title = { Text("Quiet Hours Start") },
            text = { TimePicker(state = pickerState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setQuietStartMinutes(pickerState.hour * 60 + pickerState.minute)
                        editingQuietStart = false
                    },
                ) {
                    Text("Save", color = OsflTheme.colors.longAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingQuietStart = false }) {
                    Text("Cancel", color = OsflTheme.colors.muted)
                }
            },
        )
    }

    if (editingQuietEnd) {
        val pickerState = rememberTimePickerState(
            initialHour = settings.quietEndMinutes / 60,
            initialMinute = settings.quietEndMinutes % 60,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { editingQuietEnd = false },
            containerColor = OsflTheme.colors.surface,
            titleContentColor = OsflTheme.colors.fg,
            title = { Text("Quiet Hours End") },
            text = { TimePicker(state = pickerState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setQuietEndMinutes(pickerState.hour * 60 + pickerState.minute)
                        editingQuietEnd = false
                    },
                ) {
                    Text("Save", color = OsflTheme.colors.longAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingQuietEnd = false }) {
                    Text("Cancel", color = OsflTheme.colors.muted)
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .border(1.dp, OsflTheme.colors.line)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.faint,
        )
        content()
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = OsflTheme.colors.fg,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.muted,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = OsflTheme.colors.onLong,
                checkedTrackColor = OsflTheme.colors.longAccent,
                uncheckedThumbColor = OsflTheme.colors.muted,
                uncheckedTrackColor = OsflTheme.colors.surfaceElevated,
            ),
        )
    }
}

@Composable
private fun QuietTimeButton(
    label: String,
    minutes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hh = (minutes / 60).toString().padStart(2, '0')
    val mm = (minutes % 60).toString().padStart(2, '0')
    Box(
        modifier = modifier
            .background(OsflTheme.colors.bg)
            .border(1.dp, OsflTheme.colors.line)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = OsflTheme.colors.faint,
            )
            Text(
                text = "$hh:$mm",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = OsflTheme.colors.fg,
            )
        }
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    statusText: String,
    ok: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = OsflTheme.colors.fg,
        )
        Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = if (ok) OsflTheme.colors.longAccent else OsflTheme.colors.shortAccent,
        )
    }
}
