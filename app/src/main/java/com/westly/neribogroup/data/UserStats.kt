package com.westly.neribogroup.data

import java.time.Instant
import java.time.ZoneId

/**
 * Stage 2: the counts an app needs from its listed users while the users themselves are NOT loaded into memory.
 * The answers come from the phone's saved copy (a small index, one row per user). Every function is a plain count,
 * so a screen never needs the whole user list just to show a number. The day limits are worked out by the caller
 * with [startOfDayPlus] and [dayStartMillis], exactly like the old code did, so the numbers are identical.
 */
interface UserStats {
    /** Listed users (one by one). */
    fun listed(): Long

    /** Listed users on [plan]. */
    fun count(plan: Plan): Long

    /** Listed users per channel. */
    fun channelCounts(): Map<Channel, Int>

    /** Sum of max(1, sites) over the listed users. */
    fun totalSites(): Long

    /** Listed Free users with a typed storage amount. */
    fun customStorageUsers(): List<AppUser>

    /** Listed users added in [startMillis, endMillis). */
    fun addedBetween(startMillis: Long, endMillis: Long): Long

    /** Listed users on [plan] whose current plan started in [startMillis, endMillis). */
    fun planStartedBetween(plan: Plan, startMillis: Long, endMillis: Long): Long

    /** Listed users last seen at or after [startMillis]. */
    fun lastSeenAtLeast(startMillis: Long): Long

    /** Listed users last seen before [limitMillis]. */
    fun lastSeenBefore(limitMillis: Long): Long

    /** Listed paying users with an end date before [limitMillis]. */
    fun expiringBefore(limitMillis: Long): Long

    /** Listed users you added yourself (not made by the dice): how many, and the sum of max(1, sites). */
    fun ownUsers(): Pair<Long, Long>

    /** Listed users made by the dice: how many, and the sum of max(1, sites). */
    fun diceUsers(): Pair<Long, Long>
}

/** The start of the day that is [days] days after the day of [now], in the phone's time zone. */
fun startOfDayPlus(now: Long, days: Long): Long {
    val zone = ZoneId.systemDefault()
    return Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(days).atStartOfDay(zone)
        .toInstant().toEpochMilli()
}
