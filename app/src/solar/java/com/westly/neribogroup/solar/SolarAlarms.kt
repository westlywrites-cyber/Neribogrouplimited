package com.westly.neribogroup.solar

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.util.Log
import com.westly.neribogroup.R

/** The three 3-second alarms (each its own sound), the quieter notices, and the wake-up for the next one. */
object SolarAlarms {
    private const val BACK = "solar_nepa_back"
    private const val GONE = "solar_nepa_gone"
    private const val LOW = "solar_battery_low"
    private const val NOTICE = "solar_notice"

    /** An event noticed later than this is old news and does not ring. */
    private const val LATE_MILLIS = 30L * 60_000L

    private fun manager(context: Context) =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun makeChannels(context: Context) {
        val manager = manager(context)
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        fun alarm(id: String, name: String) {
            val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH)
            channel.setSound(Uri.parse("android.resource://" + context.packageName + "/raw/" + id), attributes)
            channel.enableVibration(true)
            manager.createNotificationChannel(channel)
        }
        alarm(BACK, "Alarm: NEPA brought light")
        alarm(GONE, "Alarm: NEPA took light")
        alarm(LOW, "Alarm: battery low or no power")
        manager.createNotificationChannel(
            NotificationChannel(NOTICE, "Generator and diesel", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun ring(context: Context, events: List<SolarEvent>, view: SolarNow, now: Long) {
        try {
            makeChannels(context)
            for (event in events) {
                if (now - event.millis > LATE_MILLIS) continue
                when (event.kind) {
                    SolarEventKind.NEPA_BACK -> post(
                        context, BACK, 1, "NEPA brought light",
                        "Solar has stopped supplying. The panels still charge the batteries."
                    )
                    SolarEventKind.NEPA_GONE -> post(
                        context, GONE, 1, "NEPA took light",
                        if (view.solarOff) "Solar is off: the batteries are too low." else "Solar has taken over."
                    )
                    SolarEventKind.BATTERY_LOW -> post(
                        context, LOW, 2, "Battery low: " + view.batteryPercent + "%",
                        "Solar will turn off soon if NEPA does not return."
                    )
                    SolarEventKind.ROOM_DARK -> post(
                        context, LOW, 3, "No power: server room on UPS",
                        "Turn on the generator within 5 minutes to keep the server running."
                    )
                    SolarEventKind.DIESEL_LOW -> post(
                        context, NOTICE, 4, "Diesel low", "About 2 hours left in the generator."
                    )
                    SolarEventKind.DIESEL_EMPTY -> post(
                        context, NOTICE, 4, "Generator stopped", "The diesel has finished. Refill the tank."
                    )
                    SolarEventKind.ROOM_POWERED -> manager(context).cancel(3)
                }
            }
        } catch (e: Exception) {
            Log.w("SolarAlarms", "Could not ring: " + e.message)
        }
    }

    /** A sample of one alarm, for the test buttons. */
    fun test(context: Context, which: Int) {
        makeChannels(context)
        val channel = listOf(BACK, GONE, LOW)[which]
        val title = listOf("Test: NEPA brought light", "Test: NEPA took light", "Test: battery low")[which]
        manager(context).cancel(10 + which)
        post(context, channel, 10 + which, title, "This is only a test.")
    }

    fun canNotify(context: Context): Boolean = manager(context).areNotificationsEnabled()

    fun canBeExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    private fun post(context: Context, channel: String, id: Int, title: String, text: String) {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, SolarActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_neribo)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager(context).notify(id, notification)
    }

    /** Wakes the app when the next event is due (or in 6 hours when nothing is expected). */
    fun schedule(context: Context, next: SolarEvent?) {
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = PendingIntent.getBroadcast(
            context, 5101, Intent(context, SolarAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val at = maxOf(
            next?.millis?.plus(500L) ?: (System.currentTimeMillis() + 6L * 3_600_000L),
            System.currentTimeMillis() + 1_000L
        )
        try {
            if (canBeExact(context)) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            }
        } catch (e: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }
}

private fun wake(receiver: BroadcastReceiver, context: Context) {
    val pending = receiver.goAsync()
    val app = context.applicationContext
    Thread {
        try {
            SolarStore.reschedule(app)
        } catch (e: Exception) {
            Log.w("SolarAlarms", "Wake failed: " + e.message)
        } finally {
            pending.finish()
        }
    }.start()
}

class SolarAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) = wake(this, context)
}

/** Android forgets alarms when the phone restarts or the app is updated. */
class SolarBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) = wake(this, context)
}
