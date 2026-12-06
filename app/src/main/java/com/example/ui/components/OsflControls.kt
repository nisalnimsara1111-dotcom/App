package com.example.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.SettingsSuggest
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.R
import com.example.ui.theme.OsflTheme

@Composable
fun OsflSegChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selectedBg: Color = OsflTheme.colors.fg,
    selectedFg: Color = OsflTheme.colors.bg,
    compact: Boolean = false,
) {
    val bg = if (selected) selectedBg else Color.Transparent
    val fg = if (selected) selectedFg else OsflTheme.colors.muted
    val borderColor = if (selected) selectedBg else OsflTheme.colors.line
    val minHeight = if (compact) 36.dp else 44.dp

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(minHeight)
            .clip(RoundedCornerShape(2.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 10.dp else 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
fun MacroLivePill(
    isLive: Boolean,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (isLive) OsflTheme.colors.longAccent else OsflTheme.colors.faint),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isLive) OsflTheme.colors.fg else OsflTheme.colors.muted,
        )
    }
}

@Composable
fun OsflErrorBanner(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.shortDim)
            .border(1.dp, OsflTheme.colors.line)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.fg,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(
            onClick = onRetry,
            modifier = Modifier.testTag("banner_retry_button"),
            shape = RoundedCornerShape(2.dp),
            border = BorderStroke(1.dp, OsflTheme.colors.line),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.action_retry),
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.fg,
            )
        }
    }
}

@SuppressLint("BatteryLife")
@Composable
fun BackgroundOnboardingDialog(
    onEnableBackground: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var refreshTick by remember { mutableIntStateOf(0) }

    val notifGranted = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    val batteryExempt = remember(refreshTick) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    val exactAlarmAllowed = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.canScheduleExactAlarms()
        } else {
            true
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        refreshTick++
    }

    val settingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        refreshTick++
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            color = OsflTheme.colors.surface,
            border = BorderStroke(1.dp, OsflTheme.colors.line),
            shape = RoundedCornerShape(4.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.onboarding_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = OsflTheme.colors.fg,
                )
                Text(
                    text = "OSFL Scanner can monitor Binance USD-M futures during NY macros and alert you immediately. Complete these checks for reliable background delivery.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.muted,
                )

                OnboardingStepCard(
                    icon = Icons.Outlined.NotificationsActive,
                    title = stringResource(R.string.onboarding_notifications_title),
                    description = stringResource(R.string.onboarding_notifications_desc),
                    actionLabel = if (notifGranted) "Granted" else "Allow Alerts",
                    done = notifGranted,
                    testTag = "onboarding_notif_btn",
                    onAction = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                )

                OnboardingStepCard(
                    icon = Icons.Outlined.BatteryChargingFull,
                    title = stringResource(R.string.onboarding_battery_title),
                    description = stringResource(R.string.onboarding_battery_desc),
                    actionLabel = if (batteryExempt) "Unrestricted" else "Disable Optimization",
                    done = batteryExempt,
                    testTag = "onboarding_battery_btn",
                    onAction = {
                        val intent = Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}"),
                        )
                        runCatching { settingsLauncher.launch(intent) }
                            .onFailure {
                                settingsLauncher.launch(openAppDetailsIntent(context))
                            }
                    },
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    OnboardingStepCard(
                        icon = Icons.Outlined.Alarm,
                        title = stringResource(R.string.onboarding_exact_alarm_title),
                        description = stringResource(R.string.onboarding_exact_alarm_desc),
                        actionLabel = if (exactAlarmAllowed) "Allowed" else "Allow Exact Alarms",
                        done = exactAlarmAllowed,
                        testTag = "onboarding_alarm_btn",
                        onAction = {
                            val intent = Intent(
                                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:${context.packageName}"),
                            )
                            runCatching { settingsLauncher.launch(intent) }
                        },
                    )
                }

                OnboardingStepCard(
                    icon = Icons.Outlined.SettingsSuggest,
                    title = stringResource(R.string.onboarding_oem_title),
                    description = stringResource(R.string.onboarding_oem_desc),
                    actionLabel = "Open App Settings",
                    done = false,
                    testTag = "onboarding_oem_btn",
                    onAction = {
                        settingsLauncher.launch(openAppDetailsIntent(context))
                    },
                )

                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("onboarding_skip_btn"),
                    ) {
                        Text("Later", color = OsflTheme.colors.muted)
                    }
                    Button(
                        onClick = onEnableBackground,
                        modifier = Modifier.testTag("onboarding_start_btn"),
                        shape = RoundedCornerShape(2.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = OsflTheme.colors.longAccent,
                            contentColor = OsflTheme.colors.onLong,
                        ),
                    ) {
                        Text("Enable Background Monitor", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingStepCard(
    icon: ImageVector,
    title: String,
    description: String,
    actionLabel: String,
    done: Boolean,
    testTag: String,
    onAction: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.bg)
            .border(1.dp, if (done) OsflTheme.colors.longAccent else OsflTheme.colors.line)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (done) OsflTheme.colors.longAccent else OsflTheme.colors.fg,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = OsflTheme.colors.fg,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
        )
        OutlinedButton(
            onClick = onAction,
            enabled = !done,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag),
            shape = RoundedCornerShape(2.dp),
            border = BorderStroke(1.dp, if (done) OsflTheme.colors.longAccent else OsflTheme.colors.line),
        ) {
            Text(
                text = actionLabel,
                color = if (done) OsflTheme.colors.longAccent else OsflTheme.colors.fg,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

fun openAppDetailsIntent(context: Context): Intent = Intent(
    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
    Uri.parse("package:${context.packageName}"),
)
