package dev.junjo.anchor.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import dev.junjo.anchor.MainActivity

/**
 * Notification channels. Android lets you change each one's sound and importance separately
 * in system settings, so each kind of alert gets its own channel.
 */
object Notifications {
    const val CH_GOALS = "goals"
    const val CH_TIMER = "timer"
    const val CH_CUE = "timer_cue"
    const val CH_DONE = "timer_done"
    const val CH_REMINDER = "reminders"
    const val CH_REMINDER_ALARM = "reminder_alarms"
    const val CH_TRIP_HALFWAY = "trip_halfway"
    const val CH_TRIP_STOP = "trip_stop"
    const val CH_MORNING = "morning_briefing"
    const val CH_TOMORROW = "tomorrow_briefing"

    const val ID_GOALS = 1
    const val ID_TIMER = 2
    const val ID_CUE = 3
    const val ID_DONE = 4
    const val ID_TRIP_ALERT = 5
    const val ID_TOMORROW = 6
    const val ID_MORNING = 7

    fun createChannels(ctx: Context) {
        // Goal list and running timer: default importance so they show on the lock screen
        // (Android hides "silent" notifications there by default), but with no sound or buzz.
        fun quiet(id: String, name: String, about: String) =
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = about
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }

        val cue = NotificationChannel(CH_CUE, "Timer heads-ups", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "A short nudge halfway through and 5 minutes before a timer ends"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        // Rings through silent mode like an alarm clock does (and Do Not Disturb, if alarms are allowed).
        fun ringing(id: String, name: String, about: String) =
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
                description = about
                setSound(
                    alarmSound,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 400, 600)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        val done = ringing(CH_DONE, "Timer finished", "Rings until you tap Done, like an alarm clock")

        val notifSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        // In&Out cues follow the ringer (silent means no sound) and disable channel vibration
        // because Trips triggers its own short buzz even on silent.
        fun tripChannel(id: String, name: String, about: String) =
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = about
                setSound(notifSound, notifAttrs)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }

        val nm = ctx.getSystemService(NotificationManager::class.java)
        val goalsChannel = quiet(CH_GOALS, "To-do list", "Your current to-dos, kept in the shade and on the lock screen").apply {
            if (nm.isNotificationPolicyAccessGranted) setBypassDnd(true)
        }
        nm.createNotificationChannels(
            listOf(
                goalsChannel,
                quiet(CH_TIMER, "Running timer", "The countdown while a timer runs"),
                cue,
                done,
                NotificationChannel(CH_REMINDER, "Daily reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Reminders you set for a time of day"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
                ringing(CH_REMINDER_ALARM, "Reminder alarms", "Reminders set to ring like an alarm, until you tap Done or Snooze"),
                tripChannel(CH_TRIP_HALFWAY, "In&Out halfway", "Short cue halfway through an In&Out trip"),
                tripChannel(CH_TRIP_STOP, "In&Out time's up", "Cue when an In&Out trip finishes"),
                quiet(CH_MORNING, "Morning briefing", "Quiet daily summary of today's schedule, to-dos, and low counters"),
                quiet(CH_TOMORROW, "Evening briefing", "Quiet evening check of tomorrow's schedule and wake-up alarm"),
            ),
        )
    }

    /** True when the permanent To-do list channel is allowed to override Do Not Disturb. */
    fun goalsBypassDnd(ctx: Context): Boolean =
        ctx.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(CH_GOALS)
            ?.canBypassDnd() == true

    /** Applies bypass-DND programmatically on the To-do channel whenever policy access is granted. */
    fun syncGoalsChannelDnd(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.isNotificationPolicyAccessGranted) return
        val existing = nm.getNotificationChannel(CH_GOALS) ?: return
        if (!existing.canBypassDnd()) {
            existing.setBypassDnd(true)
            nm.createNotificationChannel(existing)
        }
    }

    /** Opens system channel settings straight to "To-do list" so the user can flip Override DND in 1 tap. */
    fun openGoalsChannelSettings(ctx: Context) {
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CH_GOALS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent) }.onFailure {
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    fun canPost(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    @SuppressLint("MissingPermission") // Checked by canPost.
    fun post(ctx: Context, id: Int, notification: Notification) {
        if (!canPost(ctx)) return
        try {
            NotificationManagerCompat.from(ctx).notify(id, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the post; nothing to do.
        }
    }

    fun cancel(ctx: Context, id: Int) = NotificationManagerCompat.from(ctx).cancel(id)

    fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx,
        0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
