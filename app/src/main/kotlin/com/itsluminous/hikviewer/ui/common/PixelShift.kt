package com.itsluminous.hikviewer.ui.common

/**
 * Where the screen content sits at a given time while burn-in protection is on (see
 * [BurnInShift]). Pure arithmetic, so the schedule is tested without a window.
 *
 * The content moves over a square of positions [MAX_OFFSET_DP] dp to each side of where it
 * belongs: 5 x 5 positions, walked row by row in a snake so that every step moves it by 1 dp
 * along one axis only. At the far corner the walk turns around and comes back the same way. One
 * step every [STEP_INTERVAL_MILLIS]: a full round trip is 48 steps, 96 minutes. Step 0 is the
 * centre (no offset), which is also where the content sits with the setting off. A start, or
 * turning the switch on, puts the content straight at the position for the current time, which
 * can be up to [MAX_OFFSET_DP] dp from the centre on each axis.
 *
 * The step is a function of a clock that every screen shares, so moving from the grid to
 * fullscreen and back keeps the walk going instead of starting it again at the centre.
 */
object PixelShift {
    /** The largest offset along either axis, in dp. */
    const val MAX_OFFSET_DP: Int = 2

    /** Time between two steps. */
    const val STEP_INTERVAL_MILLIS: Long = 2 * 60 * 1000L

    private const val SIDE = 2 * MAX_OFFSET_DP + 1

    /** The 25 positions in walk order: each row of the square, every other row right to left. */
    private val walk: List<Offset> =
        (0 until SIDE).flatMap { row ->
            val xs = (-MAX_OFFSET_DP..MAX_OFFSET_DP).toList()
            (if (row % 2 == 0) xs else xs.reversed()).map { x -> Offset(x, row - MAX_OFFSET_DP) }
        }

    /** Steps in one round trip: there and back, without repeating either end. */
    val cycleLength: Int = 2 * (walk.size - 1)

    /** Where the walk starts: the centre of the square. */
    private val centre: Int = walk.indexOf(Offset(0, 0))

    /** The step in force at [elapsedMillis] of the shared clock. */
    fun stepAt(elapsedMillis: Long): Long = elapsedMillis.coerceAtLeast(0) / STEP_INTERVAL_MILLIS

    /** How long after [elapsedMillis] the next step is due; always in 1..[STEP_INTERVAL_MILLIS]. */
    fun millisUntilNextStep(elapsedMillis: Long): Long =
        STEP_INTERVAL_MILLIS - elapsedMillis.coerceAtLeast(0) % STEP_INTERVAL_MILLIS

    /** The offset at [step]; step 0 is the centre. */
    fun offsetAt(step: Long): Offset {
        val inCycle = ((step + centre) % cycleLength).toInt()
        return walk[if (inCycle < walk.size) inCycle else cycleLength - inCycle]
    }

    /** An offset in dp from where the content belongs; positive is right and down. */
    data class Offset(
        val xDp: Int,
        val yDp: Int,
    )
}
