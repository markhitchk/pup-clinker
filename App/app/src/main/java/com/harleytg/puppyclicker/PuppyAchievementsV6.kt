package com.harleytg.puppyclicker

data class PuppyAchievementDefinition(
    val id: String,
    val title: String,
    val description: String,
    val emoji: String,
    val target: Long,
    val rewardDescription: String,
    val progress: (V6GameState) -> Long
)

data class PuppyAchievementStatus(
    val definition: PuppyAchievementDefinition,
    val progress: Long,
    val completed: Boolean,
    val xpRewarded: Boolean
)

/**
 * Skill-tree progress for the tree achievements, mirroring the web engine's
 * PRESTIGE_TREE_NODES math (game.js): the 4 prestige roots live in
 * [V6GameState.prestigeSkills], the 8 follow-on nodes and 4 capstones live in
 * [V6GameState.skillTreeRanks] (persisted under the same
 * `prestige_skill_<id>_v6` keys the server uses, so ranks bought on the web
 * count here even though this app cannot buy them yet). Non-capstone nodes
 * cost 1 + rank/2 per rank; capstones cost a flat 3.
 */
internal object PuppySkillTreeProgress {
    val ROOT_IDS = listOf("TAP_TRAINING", "AUTO_TRAINING", "SMART_SHOPPER", "TICKET_SENSE")
    val FOLLOW_ON_IDS = listOf(
        "COMBO_KEEPER", "CRIT", "NAP_TIME", "TREAT_MACHINE",
        "BULK_BUYER", "BARGAIN_FINDER", "LUCKY_NOSE", "RARITY_SENSE"
    )
    val CAPSTONE_IDS = listOf("GOLDEN_PAW", "PACK_LEADER", "BARGAIN_HOUND", "STREAK_SAVER")
    val ALL_NODE_IDS = ROOT_IDS + FOLLOW_ON_IDS + CAPSTONE_IDS

    private const val ROOT_MAX_RANK = 5
    private const val FOLLOW_ON_MAX_RANK = 3
    private const val CAPSTONE_MAX_RANK = 1
    private const val CAPSTONE_COST = 3

    fun rank(state: V6GameState, nodeId: String): Int {
        val raw = when (nodeId) {
            in ROOT_IDS -> state.prestigeSkills[PrestigeSkill.valueOf(nodeId)] ?: 0
            else -> state.skillTreeRanks[nodeId] ?: 0
        }
        val maxRank = when (nodeId) {
            in ROOT_IDS -> ROOT_MAX_RANK
            in CAPSTONE_IDS -> CAPSTONE_MAX_RANK
            else -> FOLLOW_ON_MAX_RANK
        }
        return raw.coerceIn(0, maxRank)
    }

    fun nodesOwned(state: V6GameState): Long =
        ALL_NODE_IDS.count { rank(state, it) > 0 }.toLong()

    fun capstonesOwned(state: V6GameState): Long =
        CAPSTONE_IDS.count { rank(state, it) > 0 }.toLong()

    fun pointsSpent(state: V6GameState): Long {
        var total = 0L
        (ROOT_IDS + FOLLOW_ON_IDS).forEach { nodeId ->
            total += cumulativeCost(rank(state, nodeId))
        }
        CAPSTONE_IDS.forEach { nodeId ->
            total += CAPSTONE_COST.toLong() * rank(state, nodeId)
        }
        return total
    }

    /** Skill points spent to reach [rank]: sum of 1 + i/2 for i in 0 until rank. */
    private fun cumulativeCost(rank: Int): Long {
        var total = 0L
        for (i in 0 until rank) total += 1 + i / 2
        return total
    }
}

internal object PuppyAchievementsV6 {
    private const val REWARD = "+50 XP"

    val definitions = listOf(
        PuppyAchievementDefinition(
            "first_treat", "First Treat", "Earn your first lifetime Treat.", "🐾", 1, REWARD
        ) { it.lifetimeTreats },
        PuppyAchievementDefinition(
            "snack_stash", "Snack Stash", "Earn 100 lifetime Treats.", "🍪", 100, REWARD
        ) { it.lifetimeTreats },
        PuppyAchievementDefinition(
            "puppy_pro", "Puppy Pro", "Earn 1,000 lifetime Treats.", "🏆", 1_000, REWARD
        ) { it.lifetimeTreats },
        PuppyAchievementDefinition(
            "combo_hero", "Combo Hero", "Reach a 20 tap combo.", "🔥", 20, REWARD
        ) { it.bestCombo.toLong() },
        PuppyAchievementDefinition(
            "ticket_hunter", "Ticket Hunter", "Find your first Upgrade Ticket.", "🎟️", 1, REWARD
        ) { it.totalTicketsFound },
        PuppyAchievementDefinition(
            "big_taps", "Big Taps", "Reach 25 Treats per tap.", "💪", 25, REWARD
        ) { it.clickPower.toLong() },
        PuppyAchievementDefinition(
            "auto_pup", "Bone Collector", "Collect 50 Bones through active play.", "🦴", 50, REWARD
        ) { it.bones },
        PuppyAchievementDefinition(
            "happy_home", "Happy Home", "Keep all four care meters at 90 or higher.", "💖", 90, REWARD
        ) { minOf(it.happiness, it.fullness, it.energy, it.cleanliness).toLong() },
        PuppyAchievementDefinition(
            "level_ten", "Best Friend", "Reach player level 10.", "💜", 10, REWARD
        ) { it.level.toLong() },
        // Later-game achievements, ids/targets/progress identical to the web
        // list (progression.js). The original 9 above stay first and unchanged
        // so already-earned XP is never re-decided.
        PuppyAchievementDefinition(
            "treat_hoard", "Treat Hoard", "Earn 10,000 lifetime Treats.", "🧺", 10_000, REWARD
        ) { it.lifetimeTreats },
        PuppyAchievementDefinition(
            "treat_tycoon", "Treat Tycoon", "Earn 100,000 lifetime Treats.", "💰", 100_000, REWARD
        ) { it.lifetimeTreats },
        PuppyAchievementDefinition(
            "treat_millionaire", "Treat Millionaire", "Earn 1,000,000 lifetime Treats.", "👑", 1_000_000, REWARD
        ) { it.lifetimeTreats },
        PuppyAchievementDefinition(
            "treat_billionaire", "Treat Billionaire", "Earn 1,000,000,000 lifetime Treats.", "💎", 1_000_000_000, REWARD
        ) { it.lifetimeTreats },
        PuppyAchievementDefinition(
            "treat_trillionaire", "Treat Trillionaire", "Earn 1,000,000,000,000 lifetime Treats.", "🚀", 1_000_000_000_000, REWARD
        ) { it.lifetimeTreats },
        PuppyAchievementDefinition(
            "treat_legend", "Treat Legend", "Earn 1,000,000,000,000,000 lifetime Treats.", "🌌", 1_000_000_000_000_000, REWARD
        ) { it.lifetimeTreats },
        PuppyAchievementDefinition(
            "busy_paws", "Busy Paws", "Tap 1,000 times.", "👆", 1_000, REWARD
        ) { it.totalTaps },
        PuppyAchievementDefinition(
            "tap_storm", "Tap Storm", "Tap 10,000 times.", "⚡", 10_000, REWARD
        ) { it.totalTaps },
        PuppyAchievementDefinition(
            "relentless_taps", "Relentless", "Tap 100,000 times.", "🔁", 100_000, REWARD
        ) { it.totalTaps },
        PuppyAchievementDefinition(
            "combo_master", "Combo Master", "Reach a 50 tap combo.", "💥", 50, REWARD
        ) { it.bestCombo.toLong() },
        PuppyAchievementDefinition(
            "combo_legend", "Combo Legend", "Reach a 100 tap combo.", "☄️", 100, REWARD
        ) { it.bestCombo.toLong() },
        PuppyAchievementDefinition(
            "level_twentyfive", "Loyal Companion", "Reach player level 25.", "💙", 25, REWARD
        ) { it.level.toLong() },
        PuppyAchievementDefinition(
            "level_fifty", "Legendary Friend", "Reach player level 50.", "🌈", 50, REWARD
        ) { it.level.toLong() },
        PuppyAchievementDefinition(
            "level_hundred", "Max Level Legend", "Reach player level 100.", "⭐", 100, REWARD
        ) { it.level.toLong() },
        PuppyAchievementDefinition(
            "care_helper", "Care Helper", "Take 25 care actions.", "🧼", 25, REWARD
        ) { it.careActions },
        PuppyAchievementDefinition(
            "care_pro", "Care Pro", "Take 100 care actions.", "🛁", 100, REWARD
        ) { it.careActions },
        PuppyAchievementDefinition(
            "care_legend", "Care Legend", "Take 500 care actions.", "🩷", 500, REWARD
        ) { it.careActions },
        PuppyAchievementDefinition(
            "inseparable", "Inseparable", "Reach a bond of 100 with your puppy.", "💞", 100, REWARD
        ) { it.bond.toLong() },
        PuppyAchievementDefinition(
            "streak_week", "Week Streak", "Reach a 7 day reward streak.", "📅", 7, REWARD
        ) { it.dailyStreak.toLong() },
        PuppyAchievementDefinition(
            "streak_month", "Month Streak", "Reach a 30 day reward streak.", "🗓️", 30, REWARD
        ) { it.dailyStreak.toLong() },
        PuppyAchievementDefinition(
            "first_prestige", "New Beginning", "Prestige for the first time.", "🔄", 1, REWARD
        ) { it.prestigeCount.toLong() },
        PuppyAchievementDefinition(
            "prestige_five", "Prestige Pro", "Prestige 5 times.", "🎖️", 5, REWARD
        ) { it.prestigeCount.toLong() },
        PuppyAchievementDefinition(
            "prestige_twentyfive", "Prestige Legend", "Prestige 25 times.", "🏵️", 25, REWARD
        ) { it.prestigeCount.toLong() },
        PuppyAchievementDefinition(
            "tree_first_steps", "First Steps", "Buy your first skill tree node.", "🌱", 1, REWARD
        ) { PuppySkillTreeProgress.nodesOwned(it) },
        PuppyAchievementDefinition(
            "tree_invested", "Invested", "Spend 10 skill points in the skill tree.", "📈", 10, REWARD
        ) { PuppySkillTreeProgress.pointsSpent(it) },
        PuppyAchievementDefinition(
            "tree_deep_roots", "Deep Roots", "Spend 40 skill points in the skill tree.", "🌳", 40, REWARD
        ) { PuppySkillTreeProgress.pointsSpent(it) },
        PuppyAchievementDefinition(
            "tree_branch_master", "Branch Master", "Complete a skill tree capstone.", "🌟", 1, REWARD
        ) { PuppySkillTreeProgress.capstonesOwned(it) },
        PuppyAchievementDefinition(
            "puppies_ten", "Puppy Collector", "Unlock 10 puppies.", "🐶", 10, REWARD
        ) { it.unlockedPuppies.size.toLong() },
        PuppyAchievementDefinition(
            "puppies_twentyfive", "Puppy Squad", "Unlock 25 puppies.", "🐕", 25, REWARD
        ) { it.unlockedPuppies.size.toLong() },
        PuppyAchievementDefinition(
            "puppies_fifty", "Half the Pack", "Unlock 50 puppies.", "🦮", 50, REWARD
        ) { it.unlockedPuppies.size.toLong() },
        PuppyAchievementDefinition(
            "puppies_seventyfive", "Pack Master", "Unlock 75 puppies.", "🐺", 75, REWARD
        ) { it.unlockedPuppies.size.toLong() },
        PuppyAchievementDefinition(
            "puppies_hundred", "Puppy Completionist", "Unlock 100 puppies.", "🏅", 100, REWARD
        ) { it.unlockedPuppies.size.toLong() },
        PuppyAchievementDefinition(
            "gacha_ten", "Capsule Fan", "Pull the Puppy Gacha 10 times.", "💊", 10, REWARD
        ) { it.gachaPulls },
        PuppyAchievementDefinition(
            "gacha_hundred", "Capsule Collector", "Pull the Puppy Gacha 100 times.", "🎁", 100, REWARD
        ) { it.gachaPulls },
        PuppyAchievementDefinition(
            "gacha_250", "Capsule Legend", "Pull the Puppy Gacha 250 times.", "💠", 250, REWARD
        ) { it.gachaPulls },
        PuppyAchievementDefinition(
            "casino_ten", "Casino Pup", "Play 10 Puppy Casino rounds.", "🎲", 10, REWARD
        ) { it.casinoRounds },
        PuppyAchievementDefinition(
            "casino_hundred", "High Roller", "Play 100 Puppy Casino rounds.", "🎰", 100, REWARD
        ) { it.casinoRounds },
        PuppyAchievementDefinition(
            "casino_250", "Casino Legend", "Play 250 Puppy Casino rounds.", "🃏", 250, REWARD
        ) { it.casinoRounds },
        PuppyAchievementDefinition(
            "tickets_ten", "Ticket Collector", "Find 10 Upgrade Tickets.", "🎫", 10, REWARD
        ) { it.totalTicketsFound },
        PuppyAchievementDefinition(
            "tickets_hundred", "Ticket Baron", "Find 100 Upgrade Tickets.", "🎟️", 100, REWARD
        ) { it.totalTicketsFound },
        PuppyAchievementDefinition(
            "tickets_250", "Ticket Legend", "Find 250 Upgrade Tickets.", "✨", 250, REWARD
        ) { it.totalTicketsFound }
    )

    fun status(
        definition: PuppyAchievementDefinition,
        state: V6GameState,
        rewardedIds: Set<String>
    ): PuppyAchievementStatus {
        val progress = definition.progress(state).coerceAtLeast(0L)
        return PuppyAchievementStatus(
            definition = definition,
            progress = progress,
            completed = progress >= definition.target,
            xpRewarded = definition.id in rewardedIds
        )
    }

    fun statuses(state: V6GameState, rewardedIds: Set<String>): List<PuppyAchievementStatus> =
        definitions.map { status(it, state, rewardedIds) }

    fun newlyCompleted(state: V6GameState, rewardedIds: Set<String>): List<PuppyAchievementDefinition> =
        definitions.filter { definition ->
            definition.id !in rewardedIds && definition.progress(state) >= definition.target
        }
}
