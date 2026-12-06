package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.NotifiedSetupEntity
import com.example.data.local.OsflDatabase
import com.example.data.preferences.NotifyGradeFilter
import com.example.data.preferences.UserSettings
import com.example.domain.engine.OsflEngine
import com.example.domain.model.SetupStatus
import com.example.notification.SetupNotificationManager
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: OsflDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, OsflDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `app name matches OSFL Scanner`() {
        val appName = context.getString(R.string.app_name)
        assertEquals("OSFL Scanner", appName)
    }

    @Test
    fun `room dedupe table prevents duplicate notification keys`() = runTest {
        val dao = db.osflDao()
        val (sample, _) = OsflEngine.buildSampleSetup()
        val key = OsflEngine.setupId("SOLUSDT", sample.tf, sample.side, sample.sweepTime)

        assertFalse(dao.isNotified(key))
        val firstRowId = dao.insertNotified(
            NotifiedSetupEntity(
                dedupeKey = key,
                symbol = "SOLUSDT",
                tf = sample.tf,
                side = sample.side.wire,
                sweepTime = sample.sweepTime,
                notifiedAtMs = 1000L,
            ),
        )
        assertTrue(firstRowId > 0L)
        assertTrue(dao.isNotified(key))

        val duplicateRowId = dao.insertNotified(
            NotifiedSetupEntity(
                dedupeKey = key,
                symbol = "SOLUSDT",
                tf = sample.tf,
                side = sample.side.wire,
                sweepTime = sample.sweepTime,
                notifiedAtMs = 2000L,
            ),
        )
        assertEquals(-1L, duplicateRowId)
        assertEquals(1, dao.notifiedCount())
    }

    @Test
    fun `notification manager respects quiet hours overnight wrap and non-active status`() = runTest {
        val dao = db.osflDao()
        val notifier = SetupNotificationManager(context, dao)

        val settings = UserSettings(
            quietHoursEnabled = true,
            quietStartMinutes = 22 * 60,
            quietEndMinutes = 7 * 60,
            notifyGradeFilter = NotifyGradeFilter.ALL_GRADES,
        )
        assertTrue(notifier.isWithinQuietHours(settings, LocalTime.of(23, 30)))
        assertTrue(notifier.isWithinQuietHours(settings, LocalTime.of(6, 15)))
        assertFalse(notifier.isWithinQuietHours(settings, LocalTime.of(10, 0)))

        // Non-active setups (target / stopped) must never alert
        val (sample, _) = OsflEngine.buildSampleSetup()
        val stopped = sample.copy(symbol = "ETHUSDT", isSample = false, status = SetupStatus.STOPPED)
        val target = sample.copy(symbol = "BTCUSDT", isSample = false, status = SetupStatus.TARGET)
        val count = notifier.notifyNewActiveSetups(
            setups = listOf(stopped, target),
            settings = settings.copy(quietHoursEnabled = false),
        )
        assertEquals(0, count)
        assertEquals(0, dao.notifiedCount())
    }
}
