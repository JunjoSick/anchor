package dev.junjo.anchor.calendar

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import dev.junjo.anchor.AnchorApp
import dev.junjo.anchor.AppPrefs
import dev.junjo.anchor.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** Metadata for one local Android calendar account/layer (for per-calendar visibility switches in Settings). */
data class DeviceCalendar(
    val id: Long,
    val name: String,
    val accountName: String,
    val color: Int,
)

/**
 * 100% offline local reader for Android's `CalendarContract` (Google/work/Proton/Nextcloud calendars
 * already synced on-device). Requires zero internet permission and runs no background service.
 */
object DeviceCalendars {
    fun hasPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun listCalendars(ctx: Context): List<DeviceCalendar> {
        if (!hasPermission(ctx)) return emptyList()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.VISIBLE,
        )
        return runCatching {
            buildList {
                ctx.contentResolver.query(
                    CalendarContract.Calendars.CONTENT_URI,
                    projection,
                    "${CalendarContract.Calendars.VISIBLE} = 1",
                    null,
                    "${CalendarContract.Calendars.ACCOUNT_NAME} ASC, ${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC",
                )?.use { c ->
                    while (c.moveToNext()) {
                        add(
                            DeviceCalendar(
                                id = c.getLong(0),
                                name = c.getString(1)?.takeIf { it.isNotBlank() } ?: "Calendar",
                                accountName = c.getString(2).orEmpty(),
                                color = c.getInt(3),
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Queries expanded recurring + one-off instances in `[startDate, endDate]` inclusive.
     * Normalizes Android's UTC-midnight `ALL_DAY` instances safely so they never shift a day in western zones.
     */
    fun queryInstances(
        ctx: Context,
        startDate: LocalDate,
        endDate: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<DeviceEvent> {
        if (!hasPermission(ctx)) return emptyList()
        val hidden = AppPrefs.hiddenCalendarIds(ctx)
        // Pad query window by ±1 day to cover UTC-midnight all-day entries safely, then filter exact local date.
        val beginMs = startDate.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = endDate.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            ContentUris.appendId(this, beginMs)
            ContentUris.appendId(this, endMs)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.VISIBLE,
        )
        return runCatching {
            buildList {
                ctx.contentResolver.query(
                    uri,
                    projection,
                    "${CalendarContract.Instances.VISIBLE} = 1",
                    null,
                    "${CalendarContract.Instances.BEGIN} ASC",
                )?.use { c ->
                    while (c.moveToNext()) {
                        val calId = c.getLong(1)
                        if (calId in hidden) continue
                        val eventId = c.getLong(0)
                        val title = c.getString(3)?.trim().orEmpty()
                        if (title.isEmpty()) continue
                        val begin = c.getLong(4)
                        val end = c.getLong(5)
                        val allDay = c.getInt(6) != 0
                        val calName = c.getString(2).orEmpty()
                        val color = c.getInt(7)

                        if (allDay) {
                            // CalendarContract stores all-day begin/end at UTC midnight.
                            val firstDay = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
                            val lastExclusive = Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate()
                            var d = firstDay
                            var guard = 0
                            while (d.isBefore(lastExclusive) && guard < 31) {
                                if (!d.isBefore(startDate) && !d.isAfter(endDate)) {
                                    val dayStart = d.atStartOfDay(zone).toInstant().toEpochMilli()
                                    add(
                                        DeviceEvent(
                                            externalKey = "$eventId|$d",
                                            calendarId = calId,
                                            calendarName = calName,
                                            title = title,
                                            date = d,
                                            startAt = dayStart,
                                            endAt = dayStart,
                                            allDay = true,
                                            color = color,
                                        ),
                                    )
                                }
                                d = d.plusDays(1)
                                guard++
                            }
                        } else {
                            val d = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate()
                            if (!d.isBefore(startDate) && !d.isAfter(endDate)) {
                                add(
                                    DeviceEvent(
                                        externalKey = "$eventId|$begin",
                                        calendarId = calId,
                                        calendarName = calName,
                                        title = title,
                                        date = d,
                                        startAt = begin,
                                        endAt = end,
                                        allDay = false,
                                        color = color,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}

/**
 * Zero-polling native `TriggerContentUri` job that refreshes the Glance widget and alerts whenever
 * external Android calendars change (coalescing multi-event sync bursts into one update).
 */
class CalendarChangeJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        val app = applicationContext
        AnchorApp.scope.launch(Dispatchers.IO) {
            try {
                CalendarAlerts.scheduleAll(app)
                Briefings.evaluateEvening(app)
                Widgets.refresh(app, scheduleBoundary = true)
                // TriggerContentUri jobs are one-shot in Android: re-arm right away while widget & permission are active.
                sync(app, force = true)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    companion object {
        private const val JOB_ID = 42_100

        fun sync(ctx: Context, force: Boolean = false) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (!DeviceCalendars.hasPermission(ctx) || !Widgets.isPlaced(ctx)) {
                js.cancel(JOB_ID)
                return
            }
            // Skip redundant cancel+reschedule churn when the TriggerContentUri job is already armed.
            if (!force && js.getPendingJob(JOB_ID) != null) return
            val info = JobInfo.Builder(JOB_ID, ComponentName(ctx, CalendarChangeJobService::class.java))
                .addTriggerContentUri(
                    JobInfo.TriggerContentUri(
                        CalendarContract.CONTENT_URI,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS,
                    ),
                )
                .setTriggerContentUpdateDelay(5_000L)
                .setTriggerContentMaxDelay(30_000L)
                .build()
            runCatching { js.schedule(info) }
        }
    }
}
