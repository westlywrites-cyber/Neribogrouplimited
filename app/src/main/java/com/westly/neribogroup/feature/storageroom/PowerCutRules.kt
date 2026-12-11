package com.westly.neribogroup.feature.storageroom

/*
 * What a loss of power in the building does to the pretend server. Plain Kotlin, so it can be checked on a computer.
 * The UPS holds the server while it shuts down safely. If power comes back before the shutdown has finished
 * (NEPA, or the generator), the shutdown is cancelled and the server stays on.
 */

/** No power from [start] to [end]; [end] is 0 while it is still dark. */
data class PowerCut(val start: Long, val end: Long)

data class ServerState(
    val phase: PowerPhase,
    val startedAt: Long,
    /** True when the shutdown that is running was caused by a power cut. */
    val byCut: Boolean = false,
    /** Cuts that ended at or before this have already been dealt with. */
    val handled: Long = 0L,
    /** Cuts from before the two apps were first linked are ignored. */
    val linkedSince: Long = 0L
)

object PowerCutRules {

    /** Finishes a shutdown or a start-up whose time is over at [now]. */
    fun settle(state: ServerState, now: Long): ServerState {
        val elapsed = (now - state.startedAt) / 1000L
        return when {
            state.phase == PowerPhase.SHUTTING && elapsed >= RoomPower.SHUTDOWN_SECONDS -> state.copy(
                phase = PowerPhase.OFF, startedAt = state.startedAt + RoomPower.SHUTDOWN_SECONDS * 1000L, byCut = false
            )
            state.phase == PowerPhase.BOOTING && elapsed >= RoomPower.BOOT_SECONDS -> state.copy(
                phase = PowerPhase.ON, startedAt = state.startedAt + RoomPower.BOOT_SECONDS * 1000L
            )
            else -> state
        }
    }

    /** Applies every cut, oldest first, then settles at [now]. Running it again changes nothing. */
    fun apply(state: ServerState, cuts: List<PowerCut>, now: Long): ServerState {
        var s = if (state.linkedSince == 0L) state.copy(linkedSince = now, handled = now) else state
        for (cut in cuts.sortedBy { it.start }) {
            val over = cut.end > 0L
            if (over && cut.end <= s.handled) continue
            val from = maxOf(cut.start, s.linkedSince)
            s = settle(s, from)
            if (s.phase == PowerPhase.ON) {
                s = s.copy(phase = PowerPhase.SHUTTING, startedAt = maxOf(from, s.startedAt), byCut = true)
            } else if (s.phase == PowerPhase.BOOTING) {
                s = s.copy(phase = PowerPhase.OFF, startedAt = from, byCut = false)
            }
            if (over) {
                if (s.phase == PowerPhase.SHUTTING && s.byCut &&
                    cut.end - s.startedAt < RoomPower.SHUTDOWN_SECONDS * 1000L
                ) {
                    s = s.copy(phase = PowerPhase.ON, startedAt = cut.end, byCut = false)
                }
                s = s.copy(handled = cut.end)
            }
        }
        return settle(s, now)
    }
}
