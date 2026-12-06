package com.example.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.NotifiedSetupEntity
import com.example.data.local.OsflDao
import com.example.data.preferences.NotifyGradeFilter
import com.example.data.preferences.SettingsStore
import com.example.data.preferences.UserSettings
import com.example.domain.engine.OsflEngine
import com.example.domain.model.MacroStatus
import com.example.domain.model.SetupGrade
import com.example.domain.model.SetupStatus
import com.example.domain.model.TradeSetup
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SetupNotificationManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val osflDao: OsflDao,
) {
    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        ensureChannels()
    }

    fun ensureChannels() {
        val scanChannel = NotificationChannel(
            CHANNEL_SCAN_STATUS,
            context.getString(R.string.channel_scan_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.channel_scan_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        notificationManager.createNotificationChannel(scanChannel)

        createAlertChannel(CHANNEL_ALERT_SOUND_VIBE, sound = true, vibe = true)
        createAlertChannel(CHANNEL_ALERT_SOUND_ONLY, sound = true, vibe = false)
        createAlertChannel(CHANNEL_ALERT_VIBE_ONLY, sound = false, vibe = true)
        createAlertChannel(CHANNEL_ALERT_SILENT, sound = false, vibe = false)
    }

    private fun createAlertChannel(id: String, sound: Boolean, vibe: Boolean) {
        val channel = NotificationChannel(
            id,
            context.getString(R.string.channel_alert_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.channel_alert_desc)
            enableVibration(vibe)
            if (!vibe) {
                vibrationPattern = longArrayOf(0L)
            }
            if (!sound) {
                setSound(null, null)
            }
        }
        notificationManager.createNotificationChannel(channel)
    }

    fun buildForegroundScanNotification(
        statusText: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Notification {
        val macroSummary = when (val m = OsflEngine.nextMacro(nowMs)) {
            is MacroStatus.Live -> "In macro ${m.macro.label} (${m.minsLeft}m left)"
            is MacroStatus.Upcoming -> {
                val startTime = m.next.label.substringBefore("–")
                "Next macro $startTime"
            }
        }
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            REQ_OPEN_APP,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(context, CHANNEL_SCAN_STATUS)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("OSFL Scanner · $macroSummary")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    suspend fun notifyNewActiveSetups(
        setups: List<TradeSetup>,
        settings: UserSettings,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        if (!hasNotificationPermission()) return 0
        if (nowMs < settings.mutedUntilEpochMs) return 0
        if (isWithinQuietHours(settings)) return 0

        var posted = 0
        for (setup in setups) {
            if (setup.isSample || setup.status != SetupStatus.ACTIVE) continue
            if (settings.notifyGradeFilter == NotifyGradeFilter.A_PLUS_ONLY && setup.grade != SetupGrade.A_PLUS) continue
            if (settings.notifySmtOnly && !setup.smt) continue

            val dedupeKey = OsflEngine.setupId(setup.symbol, setup.tf, setup.side, setup.sweepTime)
            if (osflDao.isNotified(dedupeKey)) continue

            val inserted = osflDao.insertNotified(
                NotifiedSetupEntity(
                    dedupeKey = dedupeKey,
                    symbol = setup.symbol,
                    tf = setup.tf,
                    side = setup.side.wire,
                    sweepTime = setup.sweepTime,
                    notifiedAtMs = nowMs,
                ),
            )
            if (inserted == -1L) continue

            postSetupNotification(setup, settings)
            posted++
        }
        return posted
    }

    fun sendTestAlert(settings: UserSettings) {
        if (!hasNotificationPermission()) return
        val (sample, _) = OsflEngine.buildSampleSetup()
        val testSetup = sample.copy(
            id = "sample",
            symbol = "SOLUSDT",
            tf = "15m",
            isSample = false,
        )
        postSetupNotification(testSetup, settings, overrideId = 99001, targetSetupId = "sample")
    }

    private fun postSetupNotification(
        setup: TradeSetup,
        settings: UserSettings,
        overrideId: Int? = null,
        targetSetupId: String = setup.id,
    ) {
        val channelId = when {
            settings.soundEnabled && settings.vibrationEnabled -> CHANNEL_ALERT_SOUND_VIBE
            settings.soundEnabled && !settings.vibrationEnabled -> CHANNEL_ALERT_SOUND_ONLY
            !settings.soundEnabled && settings.vibrationEnabled -> CHANNEL_ALERT_VIBE_ONLY
            else -> CHANNEL_ALERT_SILENT
        }

        val body = OsflEngine.formatAlertBody(setup)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_SETUP_ID, targetSetupId)
        }
        val reqCode = overrideId ?: setup.id.hashCode()
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            reqCode,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val muteIntent = Intent(context, MuteNotificationReceiver::class.java).apply {
            action = ACTION_MUTE_1H
        }
        val mutePendingIntent = PendingIntent.getBroadcast(
            context,
            REQ_MUTE_1H,
            muteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("${setup.grade.wire} ${setup.side.alertUpper} · ${setup.symbol}")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setSilent(!settings.soundEnabled && !settings.vibrationEnabled)
            .setContentIntent(contentPendingIntent)
            .addAction(
                0,
                context.getString(R.string.action_mute_1h),
                mutePendingIntent,
            )
            .build()

        NotificationManagerCompat.from(context).notify(reqCode, notification)
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun isWithinQuietHours(settings: UserSettings, nowTime: LocalTime = LocalTime.now()): Boolean {
        if (!settings.quietHoursEnabled) return false
        val nowMins = nowTime.hour * 60 + nowTime.minute
        val start = settings.quietStartMinutes
        val end = settings.quietEndMinutes
        return if (start == end) {
            false
        } else if (start < end) {
            nowMins in start until end
        } else {
            nowMins >= start || nowMins < end
        }
    }

    companion object {
        const val CHANNEL_SCAN_STATUS = "osfl_scan_status"
        const val CHANNEL_ALERT_SOUND_VIBE = "osfl_alerts_sv"
        const val CHANNEL_ALERT_SOUND_ONLY = "osfl_alerts_s"
        const val CHANNEL_ALERT_VIBE_ONLY = "osfl_alerts_v"
        const val CHANNEL_ALERT_SILENT = "osfl_alerts_silent"
        const val FOREGROUND_NOTIFICATION_ID = 1001
        const val EXTRA_SETUP_ID = "extra_setup_id"
        const val ACTION_MUTE_1H = "com.example.action.MUTE_1H"
        private const val REQ_OPEN_APP = 2001
        private const val REQ_MUTE_1H = 2002
    }
}

class MuteNotificationReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ReceiverEntryPoint {
        fun settingsStore(): SettingsStore
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != SetupNotificationManager.ACTION_MUTE_1H) return
        val pendingResult = goAsync()
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            ReceiverEntryPoint::class.java,
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                entryPoint.settingsStore().setMutedUntil(System.currentTimeMillis() + 3_600_000L)
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.activeNotifications
                    .filter { it.id != SetupNotificationManager.FOREGROUND_NOTIFICATION_ID }
                    .forEach { nm.cancel(it.id) }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
