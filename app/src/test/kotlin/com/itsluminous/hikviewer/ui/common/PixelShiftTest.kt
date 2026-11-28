package com.itsluminous.hikviewer.ui.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.abs

class PixelShiftTest {
    private val cycle = PixelShift.cycleLength.toLong()
    private val interval = PixelShift.STEP_INTERVAL_MILLIS

    @Test
    fun `step 0 is the centre, the place the content has with the setting off`() {
        assertThat(PixelShift.offsetAt(0)).isEqualTo(PixelShift.Offset(0, 0))
    }

    @Test
    fun `every offset stays within the bound on both axes`() {
        (0 until cycle).forEach { step ->
            val o = PixelShift.offsetAt(step)
            assertThat(abs(o.xDp)).isAtMost(PixelShift.MAX_OFFSET_DP)
            assertThat(abs(o.yDp)).isAtMost(PixelShift.MAX_OFFSET_DP)
        }
    }

    @Test
    fun `every step moves the content by exactly 1 dp along one axis, across the turn and the wrap too`() {
        (0..cycle + 1).forEach { step ->
            val a = PixelShift.offsetAt(step)
            val b = PixelShift.offsetAt(step + 1)
            assertThat(abs(a.xDp - b.xDp) + abs(a.yDp - b.yDp)).isEqualTo(1)
        }
    }

    @Test
    fun `one round trip visits every position of the 5 x 5 square and then repeats`() {
        val visited = (0 until cycle).map(PixelShift::offsetAt).toSet()
        assertThat(visited).hasSize(25)
        assertThat(visited).contains(PixelShift.Offset(-2, -2))
        assertThat(visited).contains(PixelShift.Offset(2, 2))
        assertThat(cycle).isEqualTo(48)
        (0 until cycle).forEach { step ->
            assertThat(PixelShift.offsetAt(step + cycle)).isEqualTo(PixelShift.offsetAt(step))
        }
    }

    @Test
    fun `the step changes every 2 minutes of the shared clock`() {
        assertThat(interval).isEqualTo(120_000L)
        assertThat(PixelShift.stepAt(0)).isEqualTo(0)
        assertThat(PixelShift.stepAt(interval - 1)).isEqualTo(0)
        assertThat(PixelShift.stepAt(interval)).isEqualTo(1)
        assertThat(PixelShift.stepAt(10 * interval + 5)).isEqualTo(10)
        // A negative reading counts as step 0.
        assertThat(PixelShift.stepAt(-5)).isEqualTo(0)
    }

    @Test
    fun `the wait to the next step is never zero and never longer than one interval`() {
        assertThat(PixelShift.millisUntilNextStep(0)).isEqualTo(interval)
        assertThat(PixelShift.millisUntilNextStep(1)).isEqualTo(interval - 1)
        assertThat(PixelShift.millisUntilNextStep(interval - 1)).isEqualTo(1)
        assertThat(PixelShift.millisUntilNextStep(interval)).isEqualTo(interval)
        listOf(7L, 59_999L, 3 * interval + 17).forEach { t ->
            assertThat(PixelShift.stepAt(t + PixelShift.millisUntilNextStep(t))).isEqualTo(PixelShift.stepAt(t) + 1)
        }
    }
}
