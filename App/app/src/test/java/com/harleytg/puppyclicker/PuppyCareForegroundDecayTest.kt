package com.harleytg.puppyclicker

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Foreground decay (PuppyCareSystem.decayForeground) must settle elapsed time
 * at the same rates as the offline settle (PuppyCareSystem.decay): repeated
 * short foreground ticks sum to the same totals as one long absence, with no
 * double-decay. This replaces the old fixed -1/-2/-1/-1 per-tick decrements,
 * which drained meters roughly twice as fast while playing as while away.
 */
class PuppyCareForegroundDecayTest {
    private val full = PuppyCareProfile(
        happiness = 100, fullness = 100, energy = 100, cleanliness = 100, bond = 10
    )

    private fun settleInTicks(totalMinutes: Int, tickMinutes: Double): PuppyCareProfile {
        var profile = full
        var remainders = PuppyCareDecayRemainders()
        var remaining = totalMinutes.toDouble()
        while (remaining > 0.0) {
            val step = minOf(tickMinutes, remaining)
            val result = PuppyCareSystem.decayForeground(profile, step, remainders)
            profile = result.profile
            remainders = result.remainders
            remaining -= step
        }
        return profile
    }

    @Test
    fun singleForegroundSettleMatchesOfflineSettle() {
        val foreground = PuppyCareSystem.decayForeground(full, 120.0, PuppyCareDecayRemainders())
        assertEquals(PuppyCareSystem.decay(full, 120), foreground.profile)
        assertEquals(60, foreground.profile.happiness)
        assertEquals(40, foreground.profile.fullness)
        assertEquals(70, foreground.profile.energy)
        assertEquals(70, foreground.profile.cleanliness)
    }

    @Test
    fun twoMinuteTicksMatchOneOfflineSettle() {
        // The ViewModel tick fires every 120 s; 60 ticks must equal 120
        // minutes away (the old fixed decrements zeroed fullness instead).
        assertEquals(PuppyCareSystem.decay(full, 120), settleInTicks(120, 2.0))
    }

    @Test
    fun oneMinuteTicksAccumulateSubPointFractions() {
        // Happiness decays 1 per 3 minutes: three 1-minute ticks deduct
        // exactly 1, where naive per-tick integer flooring would deduct 0.
        assertEquals(PuppyCareSystem.decay(full, 3), settleInTicks(3, 1.0))
        assertEquals(99, settleInTicks(3, 1.0).happiness)
    }

    @Test
    fun elapsedIsCappedAtFourHours() {
        val foreground = PuppyCareSystem.decayForeground(full, 10_000.0, PuppyCareDecayRemainders())
        assertEquals(PuppyCareSystem.decay(full, 240), foreground.profile)
    }

    @Test
    fun bondNeverDecaysAndZeroElapsedChangesNothing() {
        val result = PuppyCareSystem.decayForeground(full, 0.0, PuppyCareDecayRemainders())
        assertEquals(full, result.profile)
        assertEquals(10, PuppyCareSystem.decayForeground(full, 240.0, result.remainders).profile.bond)
    }

    @Test
    fun meterAtZeroAbsorbsFurtherDecay() {
        val empty = full.copy(happiness = 0, fullness = 1)
        val first = PuppyCareSystem.decayForeground(empty, 120.0, PuppyCareDecayRemainders())
        assertEquals(0, first.profile.happiness)
        assertEquals(0, first.profile.fullness)
        // The absorbed over-decay must not resurface later: settling again
        // after a refill only counts the new span.
        val refilled = first.profile.copy(fullness = 50)
        val second = PuppyCareSystem.decayForeground(refilled, 2.0, first.remainders)
        assertEquals(49, second.profile.fullness)
    }

    @Test
    fun repeatedSettleOfSameSpanDoesNotDoubleDecay() {
        // Settling is driven by elapsed time handed in by the caller; a
        // zero-elapsed repeat (e.g. a duplicate tick) changes nothing.
        val first = PuppyCareSystem.decayForeground(full, 120.0, PuppyCareDecayRemainders())
        val repeat = PuppyCareSystem.decayForeground(first.profile, 0.0, first.remainders)
        assertEquals(first.profile, repeat.profile)
    }
}
