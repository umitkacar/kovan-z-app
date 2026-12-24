package io.github.umitkacar.kovanz.hive

/**
 * The place each worker keeps in the header while others come and go: her part of the air and her spot at the queen (HivePlaces
 * of the iPhone app). Without it, one pane that closes would move every bee behind it.
 */
data class HivePlaces(private val seats: Map<String, Seat> = emptyMap()) {
    data class Seat(
        /** Her part of the air. */
        val air: Int = 0,
        /** Her spot at the queen, also kept for the flight away from it. */
        val turn: Int = 0,
        val waits: Boolean = false,
        /** When the trips of her last time in the air began, if that is known: a change starts where she was. */
        val tripMs: Long? = null,
    )

    internal val remembered: Int get() = seats.size

    operator fun get(id: String): Seat = seats[id] ?: Seat()

    /** The places after a reading. The same workers again change nothing. */
    fun updated(workers: List<HiveStory.Worker>): HivePlaces {
        val present = workers.map { it.id }.toSet()
        // One who is away for a reading finds her place again. The list of those does not grow for ever.
        val next = (if (seats.size > present.size + 64) seats.filterKeys { it in present } else seats).toMutableMap()

        var held = next.values.map { it.air }.toMutableSet()
        if (held.size >= HiveFlight.AIR_PLACES) held = next.filterKeys { it in present }.values.map { it.air }.toMutableSet()
        for (id in present) if (id !in next) {
            val air = lowestNotIn(held)
            held += air
            next[id] = Seat(air)
        }

        val calling = workers.filter { it.place == HiveStory.Place.AT_QUEEN }.map { it.id }.toSet()
        for ((id, seat) in next.toMap()) if (seat.waits && id !in calling) next[id] = seat.copy(waits = false)
        for (worker in workers) {
            var seat = next.getValue(worker.id)
            if (worker.place == HiveStory.Place.AT_QUEEN && !seat.waits) {
                seat = seat.copy(turn = lowestNotIn(next.values.filter { it.waits }.map { it.turn }.toSet()), waits = true)
            }
            if (worker.place == HiveStory.Place.OUT) seat = seat.copy(tripMs = HiveFlight.tripStart(worker))
            next[worker.id] = seat
        }
        return HivePlaces(next)
    }

    private fun lowestNotIn(taken: Set<Int>): Int = generateSequence(0) { it + 1 }.first { it !in taken }
}
