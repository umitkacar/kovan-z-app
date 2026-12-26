package io.github.umitkacar.kovanz.link

import kotlinx.coroutines.CompletableDeferred

/**
 * The places for calls to one computer. Whoever finds none waits here, and is not signed yet. What holds an agent back goes before all
 * others, and the last [kept] of [all] are for it alone: else it would wait until readings that nobody answers have given up.
 */
internal class Places(private val all: Int, private val kept: Int) {
    private val first = ArrayDeque<CompletableDeferred<Unit>>()
    private val others = ArrayDeque<CompletableDeferred<Unit>>()
    private var taken = 0

    suspend fun <T> hold(isUrgent: Boolean, work: suspend () -> T): T {
        val place = CompletableDeferred<Unit>()
        synchronized(this) { (if (isUrgent) first else others) += place; fill() }
        try {
            place.await()
            return work()
        } finally {
            // Whoever leaves the line has had no place.
            synchronized(this) { if (!first.remove(place) && !others.remove(place)) taken--; fill() }
        }
    }

    private fun fill() {
        while (taken < all) {
            val next = first.removeFirstOrNull() ?: (if (taken < all - kept) others.removeFirstOrNull() else null) ?: return
            taken++
            next.complete(Unit)
        }
    }
}
