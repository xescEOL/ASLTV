package com.xesc.asltv

import com.xesc.asltv.utils.DelayLimits
import com.xesc.asltv.utils.planDelayChange
import org.junit.Assert.assertEquals
import org.junit.Test

class DelayPlanTest {

    @Test
    fun negativeDelayPausesVideo() {
        val plan = planDelayChange(0, -5)
        assertEquals(0, plan.audioCatchUpSeconds)
        assertEquals(0, plan.videoCatchUpSeconds)
        assertEquals(0, plan.audioPauseSeconds)
        assertEquals(5, plan.videoPauseSeconds)
    }

    @Test
    fun increasingNegativeDelayPausesMoreVideo() {
        val plan = planDelayChange(-5, -15)
        assertEquals(10, plan.videoPauseSeconds)
        assertEquals(0, plan.videoCatchUpSeconds)
    }

    @Test
    fun reducingNegativeDelaySpeedsVideoUp() {
        val plan = planDelayChange(-10, -5)
        assertEquals(5, plan.videoCatchUpSeconds)
        assertEquals(0, plan.videoPauseSeconds)
    }

    @Test
    fun removingNegativeDelaySpeedsVideoUp() {
        val plan = planDelayChange(-15, 0)
        assertEquals(15, plan.videoCatchUpSeconds)
        assertEquals(0, plan.videoPauseSeconds)
    }

    @Test
    fun positiveDelayPausesAudio() {
        val plan = planDelayChange(0, 20)
        assertEquals(20, plan.audioPauseSeconds)
        assertEquals(0, plan.audioCatchUpSeconds)
    }

    @Test
    fun reducingPositiveDelaySpeedsAudioUp() {
        val plan = planDelayChange(20, 10)
        assertEquals(10, plan.audioCatchUpSeconds)
        assertEquals(0, plan.audioPauseSeconds)
    }

    @Test
    fun crossingFromPositiveToNegativeCatchesAudioUpFirst() {
        val plan = planDelayChange(10, -5)
        assertEquals(10, plan.audioCatchUpSeconds)
        assertEquals(5, plan.videoPauseSeconds)
        assertEquals(0, plan.videoCatchUpSeconds)
        assertEquals(0, plan.audioPauseSeconds)
    }

    @Test
    fun crossingFromNegativeToPositiveCatchesVideoUpFirst() {
        val plan = planDelayChange(-5, 10)
        assertEquals(5, plan.videoCatchUpSeconds)
        assertEquals(10, plan.audioPauseSeconds)
        assertEquals(0, plan.audioCatchUpSeconds)
        assertEquals(0, plan.videoPauseSeconds)
    }

    @Test
    fun limitsAreEnforced() {
        assertEquals(-15, DelayLimits.clamp(-99))
        assertEquals(180, DelayLimits.clamp(999))
        assertEquals(0, DelayLimits.clamp(0))
        assertEquals(15, planDelayChange(0, -99).videoPauseSeconds)
        assertEquals(180, planDelayChange(0, 999).audioPauseSeconds)
    }
}
