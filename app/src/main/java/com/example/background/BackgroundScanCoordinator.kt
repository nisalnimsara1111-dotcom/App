package com.example.background

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.preferences.SettingsStore
import com.example.domain.engine.OsflEngine
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackgroundScanCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsStore: SettingsStore,
) {
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun canScheduleExactAlarms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    suspend fun syncScheduleAndService(nowMs: Long = System.currentTimeMillis()) {
        val settings = settingsStore.current()
        if (!settings.backgroundScanEnabled) {
            stopAll()
            return
        }

        enqueuePeriodicFallbackWorker()

        val shouldRunNow = if (!settings.macroOnly) {
            true
        } else {
            OsflEngine.isMacroWindowActiveOrImminent(
                now = nowMs,
                weekdaysOnly = settings.weekdaysOnly,
                leadMinutes = PRE_MACRO_LEAD_MINUTES,
            )
        }

        if (shouldRunNow) {
            cancelWakeAlarm()
            val svcIntent = Intent(context, ScannerForegroundService::class.java)
            ContextCompat.startForegroundService(context, svcIntent)
        } else {
            context.stopService(Intent(context, ScannerForegroundService::class.java))
            val nextWakeMs = OsflEngine.nextMacroWakeEpochMs(
                now = nowMs,
                weekdaysOnly = settings.weekdaysOnly,
                leadMinutes = PRE_MACRO_LEAD_MINUTES,
            )
            if (nextWakeMs != null) {
                scheduleExactWake(nextWakeMs)
            }
        }
    }

    fun stopAll() {
        context.stopService(Intent(context, ScannerForegroundService::class.java))
        cancelWakeAlarm()
        WorkManager.getInstance(context).cancelUniqueWork(WORK_FALLBACK_SCAN)
    }

    fun enqueuePeriodicFallbackWorker() {
        val request = PeriodicWorkRequestBuilder<FallbackScanWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_FALLBACK_SCAN,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun scheduleExactWake(wakeAtMs: Long) {
        val pendingIntent = wakePendingIntent()
        if (canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                wakeAtMs,
                pendingIntent,
            )
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                wakeAtMs,
                pendingIntent,
            )
        }
    }

    fun cancelWakeAlarm() {
        alarmManager.cancel(wakePendingIntent())
    }

    private fun wakePendingIntent(): PendingIntent {
        val intent = Intent(context, MacroWakeReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            REQ_MACRO_WAKE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val PRE_MACRO_LEAD_MINUTES = 5
        const val WORK_FALLBACK_SCAN = "osfl_fallback_periodic_scan"
        private const val REQ_MACRO_WAKE = 3001
    }
}

class MacroWakeReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ReceiverEntryPoint {
        fun coordinator(): BackgroundScanCoordinator
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val pendingResult = goAsync()
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "osfl:MacroWakeLock")
        wakeLock.acquire(15_000L)

        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            ReceiverEntryPoint::class.java,
        )
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                entryPoint.coordinator().syncScheduleAndService()
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
                pendingResult.finish()
            }
        }
    }
}

class BootCompletedReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ReceiverEntryPoint {
        fun coordinator(): BackgroundScanCoordinator
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val pendingResult = goAsync()
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            ReceiverEntryPoint::class.java,
        )
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                entryPoint.coordinator().syncScheduleAndService()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
