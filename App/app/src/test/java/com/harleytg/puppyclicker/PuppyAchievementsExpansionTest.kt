package com.harleytg.puppyclicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 41 later-game achievements appended in 1.7.21 must match the web list
 * (progression.js) exactly: same ids, same order, same targets, +50 XP each.
 */
class PuppyAchievementsExpansionTest {
    private fun definition(id: String) = PuppyAchievementsV6.definitions.first { it.id == id }

    private fun progress(id: String, state: V6GameState): Long =
        PuppyAchievementsV6.status(definition(id), state, emptySet()).progress

    private fun completed(id: String, state: V6GameState): Boolean =
        PuppyAchievementsV6.status(definition(id), state, emptySet()).completed

    @Test
    fun fullListMatchesWebOrderAndSize() {
        assertEquals(
            listOf(
                "first_treat", "snack_stash", "puppy_pro", "combo_hero", "ticket_hunter",
                "big_taps", "auto_pup", "happy_home", "level_ten",
                "treat_hoard", "treat_tycoon", "treat_millionaire", "treat_billionaire",
                "treat_trillionaire", "treat_legend",
                "busy_paws", "tap_storm", "relentless_taps",
                "combo_master", "combo_legend",
                "level_twentyfive", "level_fifty", "level_hundred",
                "care_helper", "care_pro", "care_legend",
                "inseparable", "streak_week", "streak_month",
                "first_prestige", "prestige_five", "prestige_twentyfive",
                "tree_first_steps", "tree_invested", "tree_deep_roots", "tree_branch_master",
                "puppies_ten", "puppies_twentyfive", "puppies_fifty",
                "puppies_seventyfive", "puppies_hundred",
                "gacha_ten", "gacha_hundred", "gacha_250",
                "casino_ten", "casino_hundred", "casino_250",
                "tickets_ten", "tickets_hundred", "tickets_250"
            ),
            PuppyAchievementsV6.definitions.map { it.id }
        )
        assertEquals(50, PuppyAchievementsV6.definitions.map { it.id }.distinct().size)
    }

    @Test
    fun everyAchievementRewardsFiftyXp() {
        assertTrue(PuppyAchievementsV6.definitions.all { it.rewardDescription == "+50 XP" })
    }

    @Test
    fun freshSaveCompletesNoneOfTheExpansion() {
        val fresh = V6GameState()
        PuppyAchievementsV6.definitions.drop(9).forEach { definition ->
            assertFalse(
                "fresh save must not complete ${definition.id}",
                PuppyAchievementsV6.status(definition, fresh, emptySet()).completed
            )
        }
    }

    @Test
    fun treatsLadderTopsOutAtQuadrillion() {
        val rich = V6GameState(lifetimeTreats = 1_000_000_000_000_000L)
        assertTrue(completed("treat_legend", rich))
        assertTrue(completed("treat_trillionaire", rich))
        val almost = V6GameState(lifetimeTreats = 999_999_999_999_999L)
        assertFalse(completed("treat_legend", almost))
        assertTrue(completed("treat_trillionaire", almost))
    }

    @Test
    fun counterAchievementsReadTheirOwnCounters() {
        val state = V6GameState(
            totalTaps = 100_000L,
            bestCombo = 100,
            careActions = 500L,
            bond = 100,
            dailyStreak = 30,
            prestigeCount = 25,
            gachaPulls = 250L,
            casinoRounds = 100L,
            totalTicketsFound = 250L
        )
        assertTrue(completed("relentless_taps", state))
        assertTrue(completed("combo_legend", state))
        assertTrue(completed("care_legend", state))
        assertTrue(completed("inseparable", state))
        assertTrue(completed("streak_month", state))
        assertTrue(completed("prestige_twentyfive", state))
        assertTrue(completed("gacha_250", state))
        assertTrue(completed("casino_hundred", state))
        assertFalse(completed("casino_250", state))
        assertTrue(completed("tickets_250", state))
    }

    @Test
    fun puppyCountAchievementsUseUnlockedSetSize() {
        val ten = V6GameState(unlockedPuppies = (1..10).map { "pup_$it" }.toSet())
        assertTrue(completed("puppies_ten", ten))
        assertFalse(completed("puppies_twentyfive", ten))
        assertEquals(4L, progress("puppies_ten", V6GameState()))
    }

    @Test
    fun skillTreeProgressMirrorsWebMath() {
        // Root TAP_TRAINING 5 (cost 1+1+2+2+3 = 9), follow-ons COMBO_KEEPER 3
        // and CRIT 3 (1+1+2 = 4 each), capstone GOLDEN_PAW 1 (flat 3):
        // spent = 9 + 4 + 4 + 3 = 20, nodes owned = 4, capstones owned = 1.
        val state = V6GameState(
            prestigeSkills = PrestigeSkill.entries.associateWith {
                if (it == PrestigeSkill.TAP_TRAINING) 5 else 0
            },
            skillTreeRanks = mapOf("COMBO_KEEPER" to 3, "CRIT" to 3, "GOLDEN_PAW" to 1)
        )
        assertEquals(4L, progress("tree_first_steps", state))
        assertEquals(20L, progress("tree_invested", state))
        assertTrue(completed("tree_invested", state))
        assertFalse(completed("tree_deep_roots", state))
        assertTrue(completed("tree_branch_master", state))
    }

    @Test
    fun skillTreeRanksAreCappedAtNodeMaxRanks() {
        // A corrupt or over-ranked save cannot inflate tree progress past the
        // web maximums (roots 5, follow-ons 3, capstones 1).
        val state = V6GameState(
            prestigeSkills = PrestigeSkill.entries.associateWith { 99 },
            skillTreeRanks = mapOf("NAP_TIME" to 99, "PACK_LEADER" to 99)
        )
        // Roots: 4 * (1+1+2+2+3) = 36; NAP_TIME 3 -> 4; PACK_LEADER 1 -> 3.
        assertEquals(43L, PuppySkillTreeProgress.pointsSpent(state))
        assertEquals(6L, PuppySkillTreeProgress.nodesOwned(state))
        assertEquals(1L, PuppySkillTreeProgress.capstonesOwned(state))
    }
}
