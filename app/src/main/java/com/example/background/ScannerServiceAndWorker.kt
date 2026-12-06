package com.example.background

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.preferences.SettingsStore
import com.example.data.repository.ScannerRepository
import com.example.domain.engine.OsflEngine
import com.example.notification.SetupNotificationManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ScannerForegroundService : Service() {

    @Inject lateinit var settingsStore: SettingsStore
    @Inject lateinit var scannerRepository: ScannerRepository
    @Inject lateinit var notificationManager: SetupNotificationManager
    @Inject lateinit var coordinator: BackgroundScanCoordinator

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager.ensureChannels()
        val initial = notificationManager.buildForegroundScanNotification("Initializing macro monitor…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                SetupNotificationManager.FOREGROUND_NOTIFICATION_ID,
                initial,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(SetupNotificationManager.FOREGROUND_NOTIFICATION_ID, initial)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (loopJob?.isActive != true) {
            loopJob = serviceScope.launch { runScanLoop() }
        }
        return START_STICKY
    }

    private suspend fun runScanLoop() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            while (true) {
                val settings = settingsStore.current()
                val now = System.currentTimeMillis()
                if (!settings.backgroundScanEnabled) {
                    stopSelf()
                    return
                }

                if (settings.macroOnly && !OsflEngine.isMacroWindowActiveOrImminent(
                        now = now,
                        weekdaysOnly = settings.weekdaysOnly,
                        leadMinutes = BackgroundScanCoordinator.PRE_MACRO_LEAD_MINUTES,
                    )
                ) {
                    val wakeAt = OsflEngine.nextMacroWakeEpochMs(
                        now = now,
                        weekdaysOnly = settings.weekdaysOnly,
                        leadMinutes = BackgroundScanCoordinator.PRE_MACRO_LEAD_MINUTES,
                    )
                    if (wakeAt != null) {
                        coordinator.scheduleExactWake(wakeAt)
                    }
                    stopSelf()
                    return
                }

                val intervalMin = settings.scanIntervalMinutes
                val modeLabel = if (settings.macroOnly) "Macro mode" else "Any time"
                nm.notify(
                    SetupNotificationManager.FOREGROUND_NOTIFICATION_ID,
                    notificationManager.buildForegroundScanNotification(
                        "Scanning Binance ($modeLabel · every ${intervalMin}m)…",
                        now,
                    ),
                )

                val scanResult = scannerRepository.runScan(notifyNewSetups = true)
                val finishedAt = System.currentTimeMillis()
                val postText = scanResult.fold(
                    onSuccess = { setups ->
                        val active = setups.count { it.status == com.example.domain.model.SetupStatus.ACTIVE }
                        "$active active · next cycle in ${intervalMin}m"
                    },
                    onFailure = {
                        "Last scan unavailable · retrying in ${intervalMin}m"
                    },
                )
                nm.notify(
                    SetupNotificationManager.FOREGROUND_NOTIFICATION_ID,
                    notificationManager.buildForegroundScanNotification(postText, finishedAt),
                )

                delay(intervalMin * 60_000L)
            }
        } catch (_: CancellationException) {
            // Clean shutdown
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

@HiltWorker
class FallbackScanWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val settingsStore: SettingsStore,
    private val scannerRepository: ScannerRepository,
    private val coordinator: BackgroundScanCoordinator,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val settings = settingsStore.current()
        if (!settings.backgroundScanEnabled) {
            return Result.success()
        }

        val now = System.currentTimeMillis()
        coordinator.syncScheduleAndService(now)

        val shouldScanNow = !settings.macroOnly || OsflEngine.isMacroWindowActiveOrImminent(
            now = now,
            weekdaysOnly = settings.weekdaysOnly,
            leadMinutes = BackgroundScanCoordinator.PRE_MACRO_LEAD_MINUTES,
        )
        if (shouldScanNow) {
            val lastScan = scannerRepository.scanState.value.lastScanEpochMs ?: 0L
            val minStaleMs = (settings.scanIntervalMinutes * 60_000L).coerceAtLeast(45_000L)
            if (now - lastScan >= minStaleMs) {
                scannerRepository.runScan(notifyNewSetups = true)
            }
        }
        return Result.success()
    }
}
