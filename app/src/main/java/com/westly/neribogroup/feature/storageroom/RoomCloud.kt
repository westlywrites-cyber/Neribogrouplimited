package com.westly.neribogroup.feature.storageroom

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay

/** What the off-site cloud copy shows right now. Every size is in KB, like the rest of the room. */
internal data class CloudView(
    /** How much of the live data is already in the cloud. */
    val uploadedKb: Long,
    /** How much of the live data is still waiting to go up. */
    val waitingKb: Long,
    /** The size of the cloud plan. */
    val planKb: Long,
    /** How long the waiting data needs at the line speed. */
    val secondsLeft: Long,
    /** True until the cloud has caught up with the live data for the first time. */
    val firstUpload: Boolean
) {
    val upToDate: Boolean get() = waitingKb <= RoomCloud.UP_TO_DATE_KB
}

/**
 * The off-site copy in the cloud (Backblaze B2, 100 TB plan). It is not a drive: nothing is plugged in.
 * It starts empty (0 KB) the first time it is shown, then fills at the speed of the fibre line until it has
 * caught up with the live data. After that, every new file goes up by itself, so the waiting amount and the time
 * left are always worked out from the real live data of the company: more data shows more, less data shows less.
 * The numbers are kept on this phone only (like the old drives were) and are never written to the ledger.
 */
internal object RoomCloud {
    const val PLAN_TB = 100L
    val PLAN_KB: Long = PLAN_TB * 1024L * 1024L * 1024L

    /** The MTN FibreX line gives about 106 MB per second. */
    const val MB_PER_SECOND = 106L
    const val KB_PER_SECOND = 103_500L

    /** Less than 1 GB waiting counts as up to date. */
    const val UP_TO_DATE_KB = 1024L * 1024L

    private const val PREFS = "room_cloud"
    private const val BASE_KB = "baseKb"
    private const val BASE_MILLIS = "baseMillis"
    private const val CAUGHT_UP = "caughtUp"
    private const val KEEP_FRESH_MILLIS = 60_000L

    fun view(context: Context, liveKb: Long, nowMillis: Long): CloudView {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var baseKb = prefs.getLong(BASE_KB, -1L)
        var baseMillis = prefs.getLong(BASE_MILLIS, 0L)
        var caughtUp = prefs.getBoolean(CAUGHT_UP, false)
        if (baseKb < 0L || baseMillis <= 0L) {
            // The first time: the cloud is new, so it starts from zero.
            baseKb = 0L
            baseMillis = nowMillis
            prefs.edit().putLong(BASE_KB, 0L).putLong(BASE_MILLIS, nowMillis).putBoolean(CAUGHT_UP, false).apply()
            caughtUp = false
        }
        val live = maxOf(0L, liveKb)
        val seconds = maxOf(0L, (nowMillis - baseMillis) / 1000L)
        // The cloud never holds more than the live data. Deleted files are not counted here.
        val uploaded = minOf(live, minOf(baseKb, live) + seconds * KB_PER_SECOND)
        val waiting = live - uploaded
        if (waiting <= 0L) {
            // Caught up: keep the start point moving, so new data starts uploading from now.
            if (!caughtUp || nowMillis - baseMillis >= KEEP_FRESH_MILLIS || baseKb != live) {
                prefs.edit().putLong(BASE_KB, live).putLong(BASE_MILLIS, nowMillis).putBoolean(CAUGHT_UP, true).apply()
                caughtUp = true
            }
        }
        val left = if (waiting <= 0L) 0L else (waiting + KB_PER_SECOND - 1L) / KB_PER_SECOND
        return CloudView(uploaded, waiting, PLAN_KB, left, !caughtUp)
    }
}

/** The cloud numbers for the screen. They tick every second, so the time left counts down on its own. */
@Composable
internal fun rememberCloudView(liveKb: Long): CloudView {
    val context = LocalContext.current.applicationContext
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            now = System.currentTimeMillis()
        }
    }
    return RoomCloud.view(context, liveKb, now)
}
