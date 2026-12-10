package com.harleytg.puppyclicker

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class PrestigeSkill(
    val title: String,
    val emoji: String,
    val description: String,
    val maxLevel: Int
) {
    TAP_TRAINING(
        "Tap Training", "👆",
        "Each CLICK upgrade bought in the Shop gains +1 extra tap power per skill level.", 5
    ),
    AUTO_TRAINING(
        "Active Training", "⚡",
        "Each ACTIVE upgrade bought in the Shop gains +1 extra Treat in the 10-tap active bonus per skill level.", 5
    ),
    SMART_SHOPPER(
        "Smart Shopper", "🛍️",
        "Shop treat prices are 5% cheaper per skill level.", 5
    ),
    TICKET_SENSE(
        "Ticket Sense", "🎟️",
        "At levels 2 and 4, matching-ticket upgrade requirements drop by 1 (minimum 1).", 5
    )
}

data class V6GameState(
    val puppyName: String = "Buddy",
    val puppyStyle: String = "classic",
    val unlockedPuppies: Set<String> = DEFAULT_V6_PUPPIES,
    val accessory: String = "None",
    val ownedAccessories: Set<String> = setOf("None"),

    val treats: Long = 0,
    val lifetimeTreats: Long = 0,
    val bones: Long = 0,
    val pupCoins: Long = 0,
    val casinoChips: Long = 0,
    val clickPower: Int = 1,
    val activeBonus: Int = 0,
    // Retained for save/source compatibility only. Passive Treat production is disabled.
    val autoPerSecond: Int = 0,
    val legitimateTaps: Long = 0,
    val upgrades: Map<String, Int> = V5_UPGRADES.associate { it.id to 0 },
    val totalShopPurchases: Long = 0,

    val ticketInventory: Map<TicketRarity, Int> = TicketRarity.entries.associateWith { 0 },
    val ticketShopPurchases: Map<TicketRarity, Int> = TicketRarity.entries.associateWith { 0 },
    val lastTicketDrop: TicketRarity? = null,
    val ticketDropSerial: Long = 0,
    val totalTicketsFound: Long = 0,

    val happiness: Int = 100,
    val fullness: Int = 100,
    val energy: Int = 100,
    val cleanliness: Int = 100,
    val bond: Int = 10,
    val careActions: Long = 0,

    val totalTaps: Long = 0,
    val combo: Int = 0,
    val bestCombo: Int = 0,
    val lastTapMs: Long = 0,

    val parkActive: Boolean = false,
    val parkReadyAtMs: Long = 0,

    val lastDailyClaimDay: Long = Long.MIN_VALUE,
    val dailyStreak: Int = 0,
    val dailyDay: Long = LocalDate.now().toEpochDay(),
    val dailyTapStart: Long = 0,
    val dailyCareStart: Long = 0,
    val dailyShopStart: Long = 0,
    val claimedDailyTasks: Set<String> = emptySet(),

    val redeemedCodeIds: Set<String> = emptySet(),
    val hapticsEnabled: Boolean = true,
    val animationsEnabled: Boolean = true,
    val compactNumbers: Boolean = true,

    val pupEyeStrikes: Int = 0,
    val cooldownUntilMs: Long = 0,

    val prestigeCount: Int = 0,
    val skillPoints: Int = 0,
    val prestigeSkills: Map<PrestigeSkill, Int> = PrestigeSkill.entries.associateWith { 0 },
    val totalPrestigePointsEarned: Long = 0,

    val afkLastClaimed: Long = 0,

    /** Lifetime Puppy Gacha pulls, for gacha achievement progress. */
    val gachaPulls: Long = 0,
    /**
     * Lifetime completed Puppy Casino rounds, for casino achievement progress.
     * Seeded from the completed-round ledger on first load, then incremented
     * as each new round id is appended to that ledger.
     */
    val casinoRounds: Long = 0,
    /**
     * Ranks of the 12 skill-tree follow-on/capstone nodes by node id, read
     * from the preserved prestige_skill_<id>_v6 save keys (written by the web
     * app / server). This app cannot buy those nodes yet; the ranks only feed
     * skill-tree achievement progress.
     */
    val skillTreeRanks: Map<String, Int> = emptyMap()
) {
    val level: Int
        get() = 1 + sqrt(lifetimeTreats.coerceAtLeast(0).toDouble() / 100.0).toInt()

    val careScore: Int
        get() = ((happiness + fullness + energy + cleanliness) / 4).coerceIn(0, 100)

    val isTired: Boolean
        get() = PuppyCareSystem.isTired(energy)

    val careTapBonus: Int
        get() = PuppyCareSystem.tapBonus(
            PuppyCareProfile(
                happiness = happiness,
                fullness = fullness,
                energy = energy,
                cleanliness = cleanliness,
                bond = bond
            )
        )

    val mood: String
        get() = when {
            careScore >= 90 && bond >= 70 -> "Best friend"
            careScore >= 85 -> "Thrilled"
            careScore >= 65 -> "Happy"
            careScore >= 40 -> "Okay"
            careScore >= 20 -> "Needs care"
            else -> "Very tired"
        }

    val ticketsOwned: Int
        get() = ticketInventory.values.sum()

    val dailyTaps: Long
        get() = (totalTaps - dailyTapStart).coerceAtLeast(0)
    val dailyCareActions: Long
        get() = (careActions - dailyCareStart).coerceAtLeast(0)
    val dailyShopPurchases: Long
        get() = (totalShopPurchases - dailyShopStart).coerceAtLeast(0)

    val prestigePointsAvailable: Int
        get() = when {
            lifetimeTreats < PRESTIGE_MIN_TREATS -> 0
            else -> (1 + ((lifetimeTreats - PRESTIGE_MIN_TREATS) / PRESTIGE_BONUS_STEP).toInt())
                .coerceIn(1, MAX_POINTS_PER_PRESTIGE)
        }

    val canPrestige: Boolean
        get() = prestigePointsAvailable > 0
}

data class V6RedeemOutcome(val success: Boolean, val message: String)

fun v6SkillCost(state: V6GameState, skill: PrestigeSkill): Int {
    val level = state.prestigeSkills[skill] ?: 0
    return 1 + level / 2
}

fun v6UpgradeTreatCost(state: V6GameState, upgrade: V5Upgrade): Long =
    PuppyEconomyV7.upgradeTreatCost(state, upgrade)

fun v6UpgradeBoneCost(upgrade: V5Upgrade): Long =
    PuppyEconomyV7.upgradeBoneCost(upgrade)

fun v6UpgradeTicketCost(state: V6GameState, upgrade: V5Upgrade): Int {
    val owned = state.upgrades[upgrade.id] ?: 0
    val base = v5TicketCost(upgrade, owned)
    val sense = (state.prestigeSkills[PrestigeSkill.TICKET_SENSE] ?: 0).coerceIn(0, 5)
    val reduction = (if (sense >= 2) 1 else 0) + (if (sense >= 4) 1 else 0)
    return (base - reduction).coerceAtLeast(1)
}

class PuppyClickerV6ViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val recentTapTimes = ArrayDeque<Long>()
    private var suspicionHits = 0
    private var suspicionWindowStartedMs = 0L
    private var suppressPersistence = false

    // Foreground care decay settles elapsed time from this anchor through
    // PuppyCareSystem.decayForeground; the remainders carry sub-point decay
    // fractions between ticks so foreground totals match the offline settle.
    // Both reset whenever a puppy's care profile is (re)loaded from its own
    // stored clock, so no span of time is ever decayed twice.
    private var careForegroundAnchorMs: Long = System.currentTimeMillis()
    private var careDecayRemainders = PuppyCareDecayRemainders()

    private fun resetForegroundCareClock() {
        careForegroundAnchorMs = System.currentTimeMillis()
        careDecayRemainders = PuppyCareDecayRemainders()
    }

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<V6GameState> = _state.asStateFlow()

    private val initialCasinoInspection = PuppyCasinoPersistence.inspectActiveRound(prefs)
    private val _casinoRound = MutableStateFlow(initialCasinoInspection.round)
    internal val casinoRound: StateFlow<PuppyCasinoRound?> = _casinoRound.asStateFlow()

    private val _casinoRecoveryIssue = MutableStateFlow(initialCasinoInspection.issue)
    internal val casinoRecoveryIssue: StateFlow<String?> =
        _casinoRecoveryIssue.asStateFlow()

    private val _casinoRewardLedger = MutableStateFlow(PuppyCasinoRewardPersistence.load(prefs))
    internal val casinoRewardLedger: StateFlow<PuppyCasinoRewardLedger> =
        _casinoRewardLedger.asStateFlow()

    private val _lastCasinoTicketReward = MutableStateFlow<PuppyCasinoTicketReward?>(null)
    internal val lastCasinoTicketReward: StateFlow<PuppyCasinoTicketReward?> =
        _lastCasinoTicketReward.asStateFlow()

    private val _casinoPuppyRewardLedger =
        MutableStateFlow(PuppyCasinoPuppyRewardPersistence.load(prefs))
    internal val casinoPuppyRewardLedger: StateFlow<PuppyCasinoPuppyRewardLedger> =
        _casinoPuppyRewardLedger.asStateFlow()

    private val _lastCasinoPuppyReward =
        MutableStateFlow<PuppyCasinoPuppyReward?>(null)
    internal val lastCasinoPuppyReward: StateFlow<PuppyCasinoPuppyReward?> =
        _lastCasinoPuppyReward.asStateFlow()

    init {
        viewModelScope.launch {
            PupAccountCloudSave.restoreEvents.collectLatest {
                reloadImportedSave()
            }
        }

        rollDailyDayIfNeeded()
        consumeClaimedAfkReward()
        unlockDiscordRolePuppy()
        viewModelScope.launch {
            var seconds = 0
            while (isActive) {
                delay(1_000)
                seconds++
                consumeClaimedAfkReward()
                // Keep Today's Goals and their claim ledger correct even if the app
                // remains open across local midnight.
                if (seconds % 30 == 0) rollDailyDayIfNeeded()

                val now = System.currentTimeMillis()
                // No passive Treat generation. AUTO upgrades are active 10-tap bonuses.
                if (_state.value.combo > 0 && now - _state.value.lastTapMs > COMBO_TIMEOUT_MS) {
                    _state.update { it.copy(combo = 0) }
                }
                if (PuppyAppRuntime.isForeground && seconds % 120 == 0) decayNeeds()
            }
        }
    }

    @Synchronized
    internal fun beginCasinoRound(
        game: PuppyCasinoGame,
        wagerTreats: Long,
        wagerPayload: String? = null
    ): PuppyCasinoTransactionResult {
        val current = _state.value
        val completed = PuppyCasinoPersistence.loadCompletedRoundIds(prefs)
        if (!PupEyeAuthority.isGameplayAllowed(getApplication<Application>())) {
            return PuppyCasinoTransactionResult(
                success = false,
                state = current,
                activeRound = _casinoRound.value,
                completedRoundIds = completed,
                failure = PuppyCasinoTransactionFailure.CORRUPT_SAVE
            )
        }
        if (_casinoRecoveryIssue.value != null) {
            return PuppyCasinoTransactionResult(
                success = false,
                state = current,
                activeRound = _casinoRound.value,
                completedRoundIds = completed,
                failure = PuppyCasinoTransactionFailure.CORRUPT_SAVE
            )
        }
        val roundId = PuppyCasinoRoundIds.newId()
        val flagSnapshot = PuppyFeatureFlags.flags.value
        val result = PuppyCasinoTransactionEngine.acceptWager(
            before = current,
            activeRound = _casinoRound.value,
            completedRoundIds = completed,
            roundId = roundId,
            game = game,
            wagerTreats = wagerTreats,
            featureAvailable = PuppyCasinoFeaturePolicy.canStartNewRound(
                game = game,
                flags = flagSnapshot
            ),
            acceptedAtMs = System.currentTimeMillis(),
            wagerPayload = wagerPayload
        )
        return persistCasinoMutation(current, completed, result)
    }

    @Synchronized
    internal fun startSlotsSpin(wagerTreats: Long): PuppySlotsStartResult {
        if (!PuppySlotsEngine.isValidWager(wagerTreats)) {
            return PuppySlotsStartResult(
                success = false,
                failure = PuppySlotsStartFailure.INVALID_WAGER
            )
        }

        val accepted = beginCasinoRound(
            game = PuppyCasinoGame.SLOTS,
            wagerTreats = wagerTreats
        )
        if (!accepted.success) {
            return PuppySlotsStartResult(
                success = false,
                failure = PuppySlotsStartFailure.TRANSACTION_REJECTED,
                transactionFailure = accepted.failure
            )
        }

        val round = accepted.activeRound
            ?: return PuppySlotsStartResult(
                success = false,
                failure = PuppySlotsStartFailure.TRANSACTION_REJECTED
            )

        val outcome = runCatching {
            PuppySlotsEngine.randomSpin(wagerTreats)
        }.getOrElse {
            refundCasinoRound(round.roundId)
            return PuppySlotsStartResult(
                success = false,
                failure = PuppySlotsStartFailure.OUTCOME_GENERATION_FAILED
            )
        }

        val committed = commitCasinoOutcome(
            roundId = round.roundId,
            outcomePayload = PuppySlotsOutcomeCodec.encode(outcome),
            payoutTreats = outcome.payoutTreats
        )
        if (!committed.success) {
            return PuppySlotsStartResult(
                success = false,
                roundId = round.roundId,
                outcome = outcome,
                failure = PuppySlotsStartFailure.OUTCOME_COMMIT_FAILED,
                transactionFailure = committed.failure
            )
        }

        return PuppySlotsStartResult(
            success = true,
            roundId = round.roundId,
            outcome = outcome
        )
    }

    @Synchronized
    internal fun startRouletteSpin(
        bet: PuppyRouletteBet,
        wagerTreats: Long
    ): PuppyRouletteStartResult {
        if (!PuppyRouletteEngine.isValidWager(wagerTreats)) {
            return PuppyRouletteStartResult(
                success = false,
                failure = PuppyRouletteStartFailure.INVALID_WAGER
            )
        }
        if (!PuppyRouletteEngine.isValidBet(bet)) {
            return PuppyRouletteStartResult(
                success = false,
                failure = PuppyRouletteStartFailure.INVALID_BET
            )
        }

        val wagerPayload = PuppyRouletteBetCodec.encode(bet)
        val accepted = beginCasinoRound(
            game = PuppyCasinoGame.ROULETTE,
            wagerTreats = wagerTreats,
            wagerPayload = wagerPayload
        )
        if (!accepted.success) {
            return PuppyRouletteStartResult(
                success = false,
                failure = PuppyRouletteStartFailure.TRANSACTION_REJECTED,
                transactionFailure = accepted.failure
            )
        }

        val round = accepted.activeRound
            ?: return PuppyRouletteStartResult(
                success = false,
                failure = PuppyRouletteStartFailure.TRANSACTION_REJECTED
            )

        val outcome = runCatching {
            PuppyRouletteEngine.randomSpin(
                wagerTreats = wagerTreats,
                bet = bet
            )
        }.getOrElse {
            refundCasinoRound(round.roundId)
            return PuppyRouletteStartResult(
                success = false,
                failure = PuppyRouletteStartFailure.OUTCOME_GENERATION_FAILED
            )
        }

        val committed = commitCasinoOutcome(
            roundId = round.roundId,
            outcomePayload = PuppyRouletteOutcomeCodec.encode(outcome),
            payoutTreats = outcome.payoutTreats
        )
        if (!committed.success) {
            return PuppyRouletteStartResult(
                success = false,
                roundId = round.roundId,
                outcome = outcome,
                failure = PuppyRouletteStartFailure.OUTCOME_COMMIT_FAILED,
                transactionFailure = committed.failure
            )
        }

        return PuppyRouletteStartResult(
            success = true,
            roundId = round.roundId,
            outcome = outcome
        )
    }

    @Synchronized
    internal fun startPlinkoDrop(wagerTreats: Long): PuppyPlinkoStartResult {
        if (!PuppyPlinkoEngine.isValidWager(wagerTreats)) {
            return PuppyPlinkoStartResult(
                success = false,
                failure = PuppyPlinkoStartFailure.INVALID_WAGER
            )
        }

        val accepted = beginCasinoRound(
            game = PuppyCasinoGame.PLINKO,
            wagerTreats = wagerTreats
        )
        if (!accepted.success) {
            return PuppyPlinkoStartResult(
                success = false,
                failure = PuppyPlinkoStartFailure.TRANSACTION_REJECTED,
                transactionFailure = accepted.failure
            )
        }
        val round = accepted.activeRound
            ?: return PuppyPlinkoStartResult(
                success = false,
                failure = PuppyPlinkoStartFailure.TRANSACTION_REJECTED
            )

        val outcome = runCatching {
            PuppyPlinkoEngine.randomDrop(wagerTreats)
        }.getOrElse {
            refundCasinoRound(round.roundId)
            return PuppyPlinkoStartResult(
                success = false,
                failure = PuppyPlinkoStartFailure.OUTCOME_GENERATION_FAILED
            )
        }

        val committed = commitCasinoOutcome(
            roundId = round.roundId,
            outcomePayload = PuppyPlinkoOutcomeCodec.encode(outcome),
            payoutTreats = outcome.payoutTreats
        )
        if (!committed.success) {
            return PuppyPlinkoStartResult(
                success = false,
                roundId = round.roundId,
                outcome = outcome,
                failure = PuppyPlinkoStartFailure.OUTCOME_COMMIT_FAILED,
                transactionFailure = committed.failure
            )
        }
        return PuppyPlinkoStartResult(
            success = true,
            roundId = round.roundId,
            outcome = outcome
        )
    }

    @Synchronized
    internal fun startScratcher(wagerTreats: Long): PuppyScratcherStartResult {
        if (!PuppyScratchersEngine.isValidWager(wagerTreats)) {
            return PuppyScratcherStartResult(
                success = false,
                failure = PuppyScratcherStartFailure.INVALID_WAGER
            )
        }

        val accepted = beginCasinoRound(
            game = PuppyCasinoGame.SCRATCHERS,
            wagerTreats = wagerTreats
        )
        if (!accepted.success) {
            return PuppyScratcherStartResult(
                success = false,
                failure = PuppyScratcherStartFailure.TRANSACTION_REJECTED,
                transactionFailure = accepted.failure
            )
        }
        val round = accepted.activeRound
            ?: return PuppyScratcherStartResult(
                success = false,
                failure = PuppyScratcherStartFailure.TRANSACTION_REJECTED
            )

        val outcome = runCatching {
            PuppyScratchersEngine.randomCard(wagerTreats)
        }.getOrElse {
            refundCasinoRound(round.roundId)
            return PuppyScratcherStartResult(
                success = false,
                failure = PuppyScratcherStartFailure.OUTCOME_GENERATION_FAILED
            )
        }

        val committed = commitCasinoOutcome(
            roundId = round.roundId,
            outcomePayload = PuppyScratcherOutcomeCodec.encode(outcome),
            payoutTreats = outcome.payoutTreats
        )
        if (!committed.success) {
            return PuppyScratcherStartResult(
                success = false,
                roundId = round.roundId,
                outcome = outcome,
                failure = PuppyScratcherStartFailure.OUTCOME_COMMIT_FAILED,
                transactionFailure = committed.failure
            )
        }
        return PuppyScratcherStartResult(
            success = true,
            roundId = round.roundId,
            outcome = outcome
        )
    }

    @Synchronized
    internal fun startLuckyPupWheel(wagerTreats: Long): LuckyPupWheelStartResult {
        if (!PuppyLuckyWheelEngine.isValidWager(wagerTreats)) {
            return LuckyPupWheelStartResult(
                success = false,
                failure = LuckyPupWheelStartFailure.INVALID_WAGER
            )
        }

        val accepted = beginCasinoRound(
            game = PuppyCasinoGame.LUCKY_WHEEL,
            wagerTreats = wagerTreats
        )
        if (!accepted.success) {
            return LuckyPupWheelStartResult(
                success = false,
                failure = LuckyPupWheelStartFailure.TRANSACTION_REJECTED,
                transactionFailure = accepted.failure
            )
        }
        val round = accepted.activeRound
            ?: return LuckyPupWheelStartResult(
                success = false,
                failure = LuckyPupWheelStartFailure.TRANSACTION_REJECTED
            )

        val today = LocalDate.now().toEpochDay()
        val puppyLedger = _casinoPuppyRewardLedger.value
        val puppyUnlockAllowed =
            puppyLedger.dailyEpochDay != today ||
                puppyLedger.dailyPuppyUnlocks < PuppyCasinoPuppyRewardEngine.MAX_DAILY_CASINO_PUPPIES
        val availablePuppies = PuppyCasinoPuppyRewardEngine.eligibleStyleIds
            .filterNot { it in _state.value.unlockedPuppies }

        val outcome = runCatching {
            PuppyLuckyWheelEngine.randomSpin(
                wagerTreats = wagerTreats,
                availablePuppyStyleIds = availablePuppies,
                puppyUnlockAllowed = puppyUnlockAllowed
            )
        }.getOrElse {
            refundCasinoRound(round.roundId)
            return LuckyPupWheelStartResult(
                success = false,
                failure = LuckyPupWheelStartFailure.OUTCOME_GENERATION_FAILED
            )
        }

        val committed = commitCasinoOutcome(
            roundId = round.roundId,
            outcomePayload = LuckyPupWheelOutcomeCodec.encode(outcome),
            payoutTreats = outcome.payoutTreats
        )
        if (!committed.success) {
            return LuckyPupWheelStartResult(
                success = false,
                roundId = round.roundId,
                outcome = outcome,
                failure = LuckyPupWheelStartFailure.OUTCOME_COMMIT_FAILED,
                transactionFailure = committed.failure
            )
        }
        return LuckyPupWheelStartResult(
            success = true,
            roundId = round.roundId,
            outcome = outcome
        )
    }

    @Synchronized
    internal fun startBlackjackRound(wagerTreats: Long): PuppyBlackjackCommandResult {
        if (!PuppyBlackjackEngine.isValidInitialWager(wagerTreats)) {
            return PuppyBlackjackCommandResult(
                success = false,
                failure = PuppyBlackjackCommandFailure.INVALID_WAGER
            )
        }

        val blackjackState = runCatching {
            PuppyBlackjackEngine.newRound(wagerTreats)
        }.getOrElse {
            return PuppyBlackjackCommandResult(
                success = false,
                failure = PuppyBlackjackCommandFailure.INVALID_SAVED_STATE
            )
        }

        val accepted = beginCasinoRound(
            game = PuppyCasinoGame.BLACKJACK,
            wagerTreats = wagerTreats,
            wagerPayload = PuppyBlackjackStateCodec.encode(blackjackState)
        )
        if (!accepted.success) {
            return PuppyBlackjackCommandResult(
                success = false,
                failure = PuppyBlackjackCommandFailure.TRANSACTION_REJECTED,
                transactionFailure = accepted.failure
            )
        }

        val roundId = accepted.activeRound?.roundId
            ?: return PuppyBlackjackCommandResult(
                success = false,
                failure = PuppyBlackjackCommandFailure.TRANSACTION_REJECTED
            )

        return if (blackjackState.complete) {
            commitCompletedBlackjack(roundId, blackjackState)
        } else {
            PuppyBlackjackCommandResult(
                success = true,
                roundId = roundId,
                state = blackjackState
            )
        }
    }

    @Synchronized
    internal fun blackjackHit(): PuppyBlackjackCommandResult =
        runBlackjackAction(PuppyBlackjackEngine::hit)

    @Synchronized
    internal fun blackjackStand(): PuppyBlackjackCommandResult =
        runBlackjackAction(PuppyBlackjackEngine::stand)

    @Synchronized
    internal fun blackjackDouble(): PuppyBlackjackCommandResult =
        runBlackjackAction(PuppyBlackjackEngine::doubleDown)

    @Synchronized
    internal fun blackjackSplit(): PuppyBlackjackCommandResult =
        runBlackjackAction(PuppyBlackjackEngine::split)

    @Synchronized
    internal fun finalizePendingBlackjackRound(): PuppyBlackjackCommandResult {
        val round = _casinoRound.value
            ?.takeIf {
                it.game == PuppyCasinoGame.BLACKJACK &&
                    it.state == PuppyCasinoRoundState.WAGER_ACCEPTED
            }
            ?: return PuppyBlackjackCommandResult(
                success = false,
                failure = PuppyBlackjackCommandFailure.INVALID_SAVED_STATE
            )

        val blackjackState = PuppyBlackjackStateCodec.decodeAndValidate(round.wagerPayload)
            ?: return PuppyBlackjackCommandResult(
                success = false,
                roundId = round.roundId,
                failure = PuppyBlackjackCommandFailure.INVALID_SAVED_STATE
            )

        if (!blackjackState.complete) {
            return PuppyBlackjackCommandResult(
                success = false,
                roundId = round.roundId,
                state = blackjackState,
                failure = PuppyBlackjackCommandFailure.ACTION_NOT_ALLOWED
            )
        }

        return commitCompletedBlackjack(round.roundId, blackjackState)
    }

    private fun runBlackjackAction(
        action: (PuppyBlackjackState) -> PuppyBlackjackActionResult
    ): PuppyBlackjackCommandResult {
        val round = _casinoRound.value
            ?.takeIf {
                it.game == PuppyCasinoGame.BLACKJACK &&
                    it.state == PuppyCasinoRoundState.WAGER_ACCEPTED
            }
            ?: return PuppyBlackjackCommandResult(
                success = false,
                failure = PuppyBlackjackCommandFailure.INVALID_SAVED_STATE
            )

        val blackjackState = PuppyBlackjackStateCodec.decodeAndValidate(round.wagerPayload)
            ?: return PuppyBlackjackCommandResult(
                success = false,
                roundId = round.roundId,
                failure = PuppyBlackjackCommandFailure.INVALID_SAVED_STATE
            )

        val actionResult = action(blackjackState)
        if (!actionResult.success) {
            return PuppyBlackjackCommandResult(
                success = false,
                roundId = round.roundId,
                state = blackjackState,
                failure = PuppyBlackjackCommandFailure.ACTION_NOT_ALLOWED,
                actionError = actionResult.error
            )
        }

        val current = _state.value
        val completed = PuppyCasinoPersistence.loadCompletedRoundIds(prefs)
        val persisted = PuppyCasinoTransactionEngine.updateAcceptedRound(
            before = current,
            activeRound = round,
            completedRoundIds = completed,
            roundId = round.roundId,
            wagerPayload = PuppyBlackjackStateCodec.encode(actionResult.state),
            additionalWagerTreats = actionResult.additionalWagerTreats
        )
        val saved = persistCasinoMutation(current, completed, persisted)
        if (!saved.success) {
            return PuppyBlackjackCommandResult(
                success = false,
                roundId = round.roundId,
                state = blackjackState,
                failure = PuppyBlackjackCommandFailure.TRANSACTION_REJECTED,
                transactionFailure = saved.failure
            )
        }

        return if (actionResult.state.complete) {
            commitCompletedBlackjack(round.roundId, actionResult.state)
        } else {
            PuppyBlackjackCommandResult(
                success = true,
                roundId = round.roundId,
                state = actionResult.state
            )
        }
    }

    private fun commitCompletedBlackjack(
        roundId: String,
        blackjackState: PuppyBlackjackState
    ): PuppyBlackjackCommandResult {
        val round = _casinoRound.value
            ?.takeIf { it.roundId == roundId && it.game == PuppyCasinoGame.BLACKJACK }
            ?: return PuppyBlackjackCommandResult(
                success = false,
                roundId = roundId,
                state = blackjackState,
                failure = PuppyBlackjackCommandFailure.INVALID_SAVED_STATE
            )

        if (
            !blackjackState.complete ||
            PuppyBlackjackEngine.totalWager(blackjackState) != round.wagerTreats
        ) {
            return PuppyBlackjackCommandResult(
                success = false,
                roundId = roundId,
                state = blackjackState,
                failure = PuppyBlackjackCommandFailure.INVALID_SAVED_STATE
            )
        }

        val outcome = runCatching {
            PuppyBlackjackEngine.outcome(blackjackState)
        }.getOrElse {
            return PuppyBlackjackCommandResult(
                success = false,
                roundId = roundId,
                state = blackjackState,
                failure = PuppyBlackjackCommandFailure.INVALID_SAVED_STATE
            )
        }

        val committed = commitCasinoOutcome(
            roundId = roundId,
            outcomePayload = PuppyBlackjackOutcomeCodec.encode(outcome),
            payoutTreats = outcome.totalPayoutTreats
        )
        if (!committed.success) {
            return PuppyBlackjackCommandResult(
                success = false,
                roundId = roundId,
                state = blackjackState,
                outcome = outcome,
                failure = PuppyBlackjackCommandFailure.OUTCOME_COMMIT_FAILED,
                transactionFailure = committed.failure
            )
        }

        return PuppyBlackjackCommandResult(
            success = true,
            roundId = roundId,
            state = blackjackState,
            outcome = outcome
        )
    }

    @Synchronized
    internal fun commitCasinoOutcome(
        roundId: String,
        outcomePayload: String,
        payoutTreats: Long
    ): PuppyCasinoTransactionResult {
        val current = _state.value
        val completed = PuppyCasinoPersistence.loadCompletedRoundIds(prefs)
        val result = PuppyCasinoTransactionEngine.commitOutcome(
            before = current,
            activeRound = _casinoRound.value,
            completedRoundIds = completed,
            roundId = roundId,
            outcomePayload = outcomePayload,
            payoutTreats = payoutTreats,
            committedAtMs = System.currentTimeMillis()
        )
        return persistCasinoMutation(current, completed, result)
    }

    @Synchronized
    internal fun settleCasinoRound(roundId: String): PuppyCasinoTransactionResult {
        val current = _state.value
        val completed = PuppyCasinoPersistence.loadCompletedRoundIds(prefs)
        val active = _casinoRound.value

        if (active?.roundId == roundId && active.state == PuppyCasinoRoundState.OUTCOME_COMMITTED) {
            val validOutcome = when (active.game) {
                PuppyCasinoGame.SLOTS -> PuppySlotsOutcomeCodec.decodeAndValidate(
                    raw = active.outcomePayload,
                    wagerTreats = active.wagerTreats
                )?.takeIf { it.payoutTreats == active.payoutTreats } != null

                PuppyCasinoGame.ROULETTE -> {
                    val bet = PuppyRouletteBetCodec.decodeAndValidate(active.wagerPayload)
                    bet != null &&
                        PuppyRouletteOutcomeCodec.decodeAndValidate(
                            raw = active.outcomePayload,
                            wagerTreats = active.wagerTreats,
                            expectedBet = bet
                        )?.takeIf { it.payoutTreats == active.payoutTreats } != null
                }

                PuppyCasinoGame.BLACKJACK -> {
                    val blackjackState = PuppyBlackjackStateCodec.decodeAndValidate(active.wagerPayload)
                    blackjackState != null &&
                        blackjackState.complete &&
                        PuppyBlackjackEngine.totalWager(blackjackState) == active.wagerTreats &&
                        PuppyBlackjackOutcomeCodec.decodeAndValidate(
                            raw = active.outcomePayload,
                            state = blackjackState
                        )?.takeIf { it.totalPayoutTreats == active.payoutTreats } != null
                }

                PuppyCasinoGame.PLINKO ->
                    PuppyPlinkoOutcomeCodec.decodeAndValidate(
                        raw = active.outcomePayload,
                        wagerTreats = active.wagerTreats
                    )?.takeIf { it.payoutTreats == active.payoutTreats } != null

                PuppyCasinoGame.SCRATCHERS ->
                    PuppyScratcherOutcomeCodec.decodeAndValidate(
                        raw = active.outcomePayload,
                        wagerTreats = active.wagerTreats
                    )?.takeIf { it.payoutTreats == active.payoutTreats } != null

                PuppyCasinoGame.LUCKY_WHEEL ->
                    LuckyPupWheelOutcomeCodec.decodeAndValidate(
                        raw = active.outcomePayload,
                        wagerTreats = active.wagerTreats
                    )?.takeIf { it.payoutTreats == active.payoutTreats } != null
            }
            if (!validOutcome) {
                return PuppyCasinoTransactionResult(
                    success = false,
                    state = current,
                    activeRound = active,
                    completedRoundIds = completed,
                    failure = PuppyCasinoTransactionFailure.INVALID_OUTCOME
                )
            }
        }

        val result = PuppyCasinoTransactionEngine.settle(
            before = current,
            activeRound = active,
            completedRoundIds = completed,
            roundId = roundId
        )
        if (!result.success || active == null) {
            return persistCasinoMutation(current, completed, result)
        }

        val rewardApplication = PuppyCasinoRewardEngine.apply(
            before = result.state,
            settledRound = active,
            ledger = _casinoRewardLedger.value
        )
        val wheelOutcome = if (active.game == PuppyCasinoGame.LUCKY_WHEEL) {
            LuckyPupWheelOutcomeCodec.decodeAndValidate(
                raw = active.outcomePayload,
                wagerTreats = active.wagerTreats
            )
        } else {
            null
        }
        val puppyApplication =
            if (
                wheelOutcome?.prize == LuckyPupWheelPrize.PUPPY_UNLOCK &&
                wheelOutcome.puppyStyleId != null
            ) {
                PuppyCasinoPuppyRewardEngine.applyGuaranteedUnlock(
                    before = rewardApplication.state,
                    settledRound = active,
                    styleId = wheelOutcome.puppyStyleId,
                    ledger = _casinoPuppyRewardLedger.value
                )
            } else {
                PuppyCasinoPuppyRewardEngine.apply(
                    before = rewardApplication.state,
                    settledRound = active,
                    ledger = _casinoPuppyRewardLedger.value
                )
            }
        val rewardedResult = result.copy(state = puppyApplication.state)
        val persisted = persistCasinoMutation(
            before = current,
            completedBefore = completed,
            result = rewardedResult,
            rewardLedger = rewardApplication.ledger,
            puppyRewardLedger = puppyApplication.ledger
        )
        if (persisted.success) {
            _lastCasinoTicketReward.value = rewardApplication.reward
            _lastCasinoPuppyReward.value = puppyApplication.reward
        }
        return persisted
    }

    @Synchronized
    internal fun refundCasinoRound(roundId: String): PuppyCasinoTransactionResult {
        val current = _state.value
        val completed = PuppyCasinoPersistence.loadCompletedRoundIds(prefs)
        val active = _casinoRound.value
        if (
            active?.roundId == roundId &&
            active.game == PuppyCasinoGame.BLACKJACK &&
            PuppyBlackjackStateCodec.decodeAndValidate(active.wagerPayload) != null
        ) {
            return PuppyCasinoTransactionResult(
                success = false,
                state = current,
                activeRound = active,
                completedRoundIds = completed,
                failure = PuppyCasinoTransactionFailure.INVALID_ROUND_STATE
            )
        }
        val result = PuppyCasinoTransactionEngine.refund(
            before = current,
            activeRound = active,
            completedRoundIds = completed,
            roundId = roundId
        )
        return persistCasinoMutation(current, completed, result)
    }

    fun tapPuppy() {
        val now = System.currentTimeMillis()
        val current = _state.value
        val enforcePupEyeFairPlay =
            PuppyPlayerIdentity.shouldEnforcePupEyeFairPlay(getApplication<Application>())

        if (enforcePupEyeFairPlay && now < current.cooldownUntilMs) return
        if (current.isTired) return

        if (enforcePupEyeFairPlay) {
            recentTapTimes.addLast(now)
            while (recentTapTimes.isNotEmpty() && recentTapTimes.first < now - FAIR_PLAY_HISTORY_MS) {
                recentTapTimes.removeFirst()
            }
        } else if (recentTapTimes.isNotEmpty() || suspicionHits != 0 || suspicionWindowStartedMs != 0L) {
            // Developer exemption applies only to behavioral fair-play detection.
            // Reset transient detector state so an old player-mode sample cannot leak
            // into a verified developer session.
            recentTapTimes.clear()
            suspicionHits = 0
            suspicionWindowStartedMs = 0L
        }

        val suspiciousThisTap = enforcePupEyeFairPlay && looksAutomated(now)
        if (suspiciousThisTap) {
            if (suspicionWindowStartedMs == 0L || now - suspicionWindowStartedMs > SUSPICION_CONFIRM_WINDOW_MS) {
                suspicionWindowStartedMs = now
                suspicionHits = 1
            } else {
                suspicionHits++
            }

            if (suspicionHits >= REQUIRED_SUSPICION_HITS) {
                recentTapTimes.clear()
                suspicionHits = 0
                suspicionWindowStartedMs = 0L
                val strike = current.pupEyeStrikes + 1
                val cooldown = (BASE_FAIR_PLAY_COOLDOWN_MS + (strike - 1) * 2_000L)
                    .coerceAtMost(MAX_FAIR_PLAY_COOLDOWN_MS)
                _state.value = current.copy(
                    pupEyeStrikes = strike,
                    cooldownUntilMs = now + cooldown,
                    combo = 0
                )
                saveState()
                return
            }
        } else if (suspicionWindowStartedMs != 0L && now - suspicionWindowStartedMs > SUSPICION_CONFIRM_WINDOW_MS) {
            suspicionHits = 0
            suspicionWindowStartedMs = 0L
        }

        val combo = if (now - current.lastTapMs <= COMBO_CHAIN_MS) {
            (current.combo + 1).coerceAtMost(50)
        } else 1

        val nextTaps = safeAdd(current.totalTaps, 1)
        val legitimateTap = !suspiciousThisTap
        val nextLegitimateTaps =
            if (legitimateTap) safeAdd(current.legitimateTaps, 1L) else current.legitimateTaps
        val activeBonusPayout =
            if (
                legitimateTap &&
                nextLegitimateTaps % PuppyEconomyV7.ACTIVE_BONUS_TAP_INTERVAL == 0L
            ) {
                current.activeBonus.toLong()
            } else {
                0L
            }
        val careBonusPayout = if (legitimateTap) current.careTapBonus.toLong() else 0L
        val tapPayout = safeAdd(
            safeAdd(current.clickPower.toLong(), activeBonusPayout),
            careBonusPayout
        )
        val boneDrop =
            if (
                legitimateTap &&
                nextLegitimateTaps % PuppyEconomyV7.BONE_TAP_INTERVAL == 0L
            ) PuppyEconomyV7.CARE_ACTION_BONES else 0L
        val pupCoinDrop =
            if (
                legitimateTap &&
                nextLegitimateTaps % PuppyEconomyV7.PUP_COIN_TAP_INTERVAL == 0L
            ) 1L else 0L

        // Upgrade Tickets are rare secondary drops. Suspicious/machine-like taps never roll.
        val ticketDrop =
            if (
                legitimateTap &&
                PuppyEconomyV7.shouldDropTicket(
                    Random.nextInt(PuppyEconomyV7.TICKET_DROP_DENOMINATOR)
                )
            ) {
                rollTicketRarityV6()
            } else {
                null
            }
        val inventory = if (ticketDrop == null) current.ticketInventory else {
            current.ticketInventory.toMutableMap().apply {
                this[ticketDrop] = ((this[ticketDrop] ?: 0) + 1).coerceAtMost(MAX_TICKETS_PER_RARITY)
            }
        }

        _state.value = current.copy(
            treats = safeAdd(current.treats, tapPayout),
            lifetimeTreats = safeAdd(current.lifetimeTreats, tapPayout),
            bones = safeAdd(current.bones, boneDrop),
            pupCoins = safeAdd(current.pupCoins, pupCoinDrop),
            totalTaps = nextTaps,
            legitimateTaps = nextLegitimateTaps,
            combo = combo,
            bestCombo = maxOf(current.bestCombo, combo),
            lastTapMs = now,
            energy = if (nextTaps % 12L == 0L) (current.energy - 1).coerceAtLeast(0) else current.energy,
            happiness = if (nextTaps % 15L == 0L) (current.happiness + 1).coerceAtMost(100) else current.happiness,
            ticketInventory = inventory,
            lastTicketDrop = ticketDrop ?: current.lastTicketDrop,
            ticketDropSerial = if (ticketDrop != null) current.ticketDropSerial + 1 else current.ticketDropSerial,
            totalTicketsFound = if (ticketDrop != null) safeAdd(current.totalTicketsFound, 1) else current.totalTicketsFound
        )
        // Persist the accepted tap from the active ViewModel instead of relying on a
        // background save loop, which can let stale ViewModel instances overwrite newer state.
        saveState()
    }

    fun buyCookieUpgrade(upgrade: V5Upgrade) {
        if (upgrade.type != V5UpgradeType.COOKIE) return
        val current = _state.value
        val owned = current.upgrades[upgrade.id] ?: 0
        val cost = v6UpgradeTreatCost(current, upgrade)
        val boneCost = v6UpgradeBoneCost(upgrade)
        if (current.treats < cost || current.bones < boneCost) return
        applyUpgradePurchase(
            current = current,
            upgrade = upgrade,
            owned = owned,
            nextTreats = current.treats - cost,
            nextBones = current.bones - boneCost,
            inventory = current.ticketInventory
        )
    }

    fun buyTicketUpgrade(upgrade: V5Upgrade) {
        if (upgrade.type != V5UpgradeType.TICKET || upgrade.rarity == null) return
        val current = _state.value
        val owned = current.upgrades[upgrade.id] ?: 0
        val ticketCost = v6UpgradeTicketCost(current, upgrade)
        val ownedTickets = current.ticketInventory[upgrade.rarity] ?: 0
        val treatFee = v6UpgradeTreatCost(current, upgrade)
        val boneCost = v6UpgradeBoneCost(upgrade)
        if (
            ownedTickets < ticketCost ||
            current.treats < treatFee ||
            current.bones < boneCost
        ) return

        val inventory = current.ticketInventory.toMutableMap().apply {
            this[upgrade.rarity] = (ownedTickets - ticketCost).coerceAtLeast(0)
        }
        applyUpgradePurchase(
            current = current,
            upgrade = upgrade,
            owned = owned,
            nextTreats = current.treats - treatFee,
            nextBones = current.bones - boneCost,
            inventory = inventory
        )
    }

    private fun applyUpgradePurchase(
        current: V6GameState,
        upgrade: V5Upgrade,
        owned: Int,
        nextTreats: Long,
        nextBones: Long,
        inventory: Map<TicketRarity, Int>
    ) {
        val nextUpgrades = current.upgrades.toMutableMap().apply { this[upgrade.id] = owned + 1 }
        val tapSkill = current.prestigeSkills[PrestigeSkill.TAP_TRAINING] ?: 0
        val autoSkill = current.prestigeSkills[PrestigeSkill.AUTO_TRAINING] ?: 0
        val actualAmount = when (upgrade.effect) {
            V5UpgradeEffect.CLICK -> upgrade.amount + tapSkill
            V5UpgradeEffect.AUTO -> upgrade.amount + autoSkill
        }
        val nextActiveBonus = PuppyEconomyV7.activeBonus(nextUpgrades, autoSkill)

        _state.value = current.copy(
            treats = nextTreats,
            bones = nextBones,
            upgrades = nextUpgrades,
            ticketInventory = inventory,
            clickPower = current.clickPower + if (upgrade.effect == V5UpgradeEffect.CLICK) actualAmount else 0,
            activeBonus = nextActiveBonus,
            autoPerSecond = 0,
            totalShopPurchases = safeAdd(current.totalShopPurchases, 1),
            happiness = (current.happiness + 2).coerceAtMost(100)
        )
        saveState()
    }

    fun feedPuppy() {
        rollDailyDayIfNeeded()
        val s = _state.value
        if (s.treats < FEED_COST || s.fullness >= 100) return
        _state.value = s.copy(
            treats = s.treats - FEED_COST,
            fullness = (s.fullness + 25).coerceAtMost(100),
            happiness = (s.happiness + 5).coerceAtMost(100),
            bond = (s.bond + 1).coerceAtMost(100),
            cleanliness = (s.cleanliness - 1).coerceAtLeast(0),
            careActions = safeAdd(s.careActions, 1)
        )
        saveState()
    }

    fun playWithPuppy() {
        rollDailyDayIfNeeded()
        val s = _state.value
        if (
            s.bones < PLAY_BONE_COST ||
            s.energy < 12 ||
            (s.happiness >= 100 && s.bond >= 100)
        ) return
        _state.value = s.copy(
            bones = s.bones - PLAY_BONE_COST,
            happiness = (s.happiness + 20).coerceAtMost(100),
            fullness = (s.fullness - 4).coerceAtLeast(0),
            energy = (s.energy - 12).coerceAtLeast(0),
            cleanliness = (s.cleanliness - 3).coerceAtLeast(0),
            bond = (s.bond + 3).coerceAtMost(100),
            careActions = safeAdd(s.careActions, 1)
        )
        saveState()
    }

    fun restPuppy() {
        rollDailyDayIfNeeded()
        val s = _state.value
        if (s.energy >= 100) return
        _state.value = s.copy(
            energy = (s.energy + 30).coerceAtMost(100),
            happiness = (s.happiness + 3).coerceAtMost(100),
            careActions = safeAdd(s.careActions, 1)
        )
        saveState()
    }

    fun groomPuppy() {
        rollDailyDayIfNeeded()
        val s = _state.value
        if (s.treats < GROOM_COST || s.cleanliness >= 100) return
        _state.value = s.copy(
            treats = s.treats - GROOM_COST,
            cleanliness = (s.cleanliness + 35).coerceAtMost(100),
            happiness = (s.happiness + 4).coerceAtMost(100),
            bond = (s.bond + 2).coerceAtMost(100),
            careActions = safeAdd(s.careActions, 1)
        )
        saveState()
    }

    fun cuddlePuppy() {
        rollDailyDayIfNeeded()
        val s = _state.value
        if (s.happiness >= 100 && s.bond >= 100) return
        _state.value = s.copy(
            happiness = (s.happiness + 8).coerceAtMost(100),
            bond = (s.bond + 2).coerceAtMost(100),
            careActions = safeAdd(s.careActions, 1)
        )
        saveState()
    }

    fun startParkAdventure() {
        val s = _state.value
        if (s.parkActive || s.energy < 20) return
        val readyAt = System.currentTimeMillis() + PARK_ADVENTURE_MS
        _state.value = s.copy(
            parkActive = true,
            parkReadyAtMs = readyAt,
            energy = (s.energy - 20).coerceAtLeast(0)
        )
        saveState()
        PuppyNotificationCenter.scheduleParkReady(getApplication(), readyAt)
    }

    fun claimParkAdventure() {
        val s = _state.value
        if (!s.parkActive || System.currentTimeMillis() < s.parkReadyAtMs) return
        val reward = 250L + s.level * 50L
        _state.value = s.copy(
            treats = safeAdd(s.treats, reward),
            lifetimeTreats = safeAdd(s.lifetimeTreats, reward),
            happiness = (s.happiness + 12).coerceAtMost(100),
            fullness = (s.fullness - 5).coerceAtLeast(0),
            cleanliness = (s.cleanliness - 5).coerceAtLeast(0),
            bond = (s.bond + 3).coerceAtMost(100),
            parkActive = false,
            parkReadyAtMs = 0
        )
        saveState()
        PuppyNotificationCenter.cancelParkReady(getApplication())
    }

    fun claimDailyReward() {
        rollDailyDayIfNeeded()
        val s = _state.value
        val today = LocalDate.now().toEpochDay()
        if (s.lastDailyClaimDay == today) return
        val streak = if (s.lastDailyClaimDay == today - 1) (s.dailyStreak + 1).coerceAtMost(365) else 1
        val reward = 150L + streak * 25L + s.level * 10L
        _state.value = s.copy(
            treats = safeAdd(s.treats, reward),
            lifetimeTreats = safeAdd(s.lifetimeTreats, reward),
            bones = safeAdd(s.bones, PuppyEconomyV7.DAILY_BONES),
            pupCoins = safeAdd(s.pupCoins, PuppyEconomyV7.DAILY_PUP_COINS),
            lastDailyClaimDay = today,
            dailyStreak = streak,
            happiness = (s.happiness + 8).coerceAtMost(100),
            bond = (s.bond + 1).coerceAtMost(100)
        )
        saveState()
        PuppyNotificationCenter.cancelDailyReward(getApplication())
    }

    fun claimDailyTask(id: String) {
        rollDailyDayIfNeeded()
        val s = _state.value
        if (id in s.claimedDailyTasks) return

        // Reward values are resolved from the validated repository schedule inside
        // the ViewModel rather than trusted from UI arguments.
        val goal = PuppyMonthlyRewards.goalToday(id) ?: return
        if (!goal.isComplete(s)) return

        _state.value = s.copy(
            treats = safeAdd(s.treats, goal.rewardTreats),
            lifetimeTreats = safeAdd(s.lifetimeTreats, goal.rewardTreats),
            bones = safeAdd(s.bones, PuppyEconomyV7.DAILY_TASK_BONES),
            pupCoins = safeAdd(s.pupCoins, PuppyEconomyV7.DAILY_TASK_PUP_COINS),
            claimedDailyTasks = s.claimedDailyTasks + id
        )
        saveState()
    }

    fun redeemCode(rawCode: String): V6RedeemOutcome {
        val reward = LocalRedeemCodes.find(rawCode)
            ?: return V6RedeemOutcome(false, "That Puppy Code is invalid or unavailable in this version.")
        val s = _state.value
        if (reward.id in s.redeemedCodeIds) {
            return V6RedeemOutcome(false, "That Puppy Code was already redeemed on this device.")
        }

        val puppy = reward.puppyId?.let { id -> V6_PUPPY_STYLES.firstOrNull { it.id == id } }
        val switchingPuppy = puppy != null && puppy.id != s.puppyStyle
        if (switchingPuppy) saveState()
        val targetCare = if (switchingPuppy) {
            loadCareForPuppy(puppy!!.id)
        } else {
            careProfile(s)
        }
        _state.value = withCare(
            s.copy(
                treats = safeAdd(s.treats, reward.treats),
                lifetimeTreats = safeAdd(s.lifetimeTreats, reward.treats),
                unlockedPuppies = if (puppy != null) s.unlockedPuppies + puppy.id else s.unlockedPuppies,
                puppyStyle = puppy?.id ?: s.puppyStyle,
                puppyName = puppy?.let { nameForStyle(it.id) } ?: s.puppyName,
                redeemedCodeIds = s.redeemedCodeIds + reward.id
            ),
            targetCare
        )
        saveState()
        return V6RedeemOutcome(true, reward.message)
    }

    fun prestige() {
        if (_casinoRound.value != null) return
        val current = _state.value
        val gained = current.prestigePointsAvailable
        if (gained <= 0) return
        val today = LocalDate.now().toEpochDay()

        // Current run economy resets. Collection, code history, settings and skills remain.
        _state.value = current.copy(
            treats = 0,
            lifetimeTreats = 0,
            bones = 0,
            clickPower = 1,
            activeBonus = 0,
            autoPerSecond = 0,
            legitimateTaps = 0,
            upgrades = V5_UPGRADES.associate { it.id to 0 },
            totalShopPurchases = 0,
            ticketInventory = TicketRarity.entries.associateWith { 0 },
            lastTicketDrop = null,
            ticketDropSerial = current.ticketDropSerial,
            happiness = 100,
            fullness = 100,
            energy = 100,
            cleanliness = 100,
            careActions = 0,
            totalTaps = 0,
            combo = 0,
            bestCombo = 0,
            lastTapMs = 0,
            parkActive = false,
            parkReadyAtMs = 0,
            lastDailyClaimDay = Long.MIN_VALUE,
            dailyStreak = 0,
            dailyDay = today,
            dailyTapStart = 0,
            dailyCareStart = 0,
            dailyShopStart = 0,
            claimedDailyTasks = emptySet(),
            prestigeCount = current.prestigeCount + 1,
            skillPoints = current.skillPoints + gained,
            totalPrestigePointsEarned = safeAdd(current.totalPrestigePointsEarned, gained.toLong()),
            cooldownUntilMs = 0
        )
        recentTapTimes.clear()
        suspicionHits = 0
        suspicionWindowStartedMs = 0L
        saveState(clearUpgradeKeys = true)
    }

    fun buyPrestigeSkill(skill: PrestigeSkill) {
        val s = _state.value
        val level = s.prestigeSkills[skill] ?: 0
        if (level >= skill.maxLevel) return
        val cost = v6SkillCost(s, skill)
        if (s.skillPoints < cost) return
        val nextSkills = s.prestigeSkills.toMutableMap().apply { this[skill] = level + 1 }
        _state.value = s.copy(skillPoints = s.skillPoints - cost, prestigeSkills = nextSkills)
        saveState()
    }

    private fun metadataPuppyName(styleId: String): String =
        DynamicPuppyRoster.style(styleId)?.name
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.take(18)
            ?: "Puppy"

    private fun savedPuppyName(styleId: String): String? =
        prefs.getString(puppyNameKey(styleId), null)
            ?.trim()
            ?.replace("\n", " ")
            ?.take(18)
            ?.takeIf { it.isNotBlank() }

    private fun nameForStyle(styleId: String): String =
        savedPuppyName(styleId) ?: metadataPuppyName(styleId)

    private fun careProfile(state: V6GameState): PuppyCareProfile =
        PuppyCareProfile(
            happiness = state.happiness,
            fullness = state.fullness,
            energy = state.energy,
            cleanliness = state.cleanliness,
            bond = state.bond
        )

    private fun withCare(state: V6GameState, care: PuppyCareProfile): V6GameState =
        state.copy(
            happiness = care.happiness,
            fullness = care.fullness,
            energy = care.energy,
            cleanliness = care.cleanliness,
            bond = care.bond
        )

    private fun loadCareForPuppy(styleId: String): PuppyCareProfile {
        // The incoming puppy's stored clock takes over from here. The save
        // around the switch rewrites the outgoing puppy's profile timestamp,
        // which closes its unsettled sub-tick span without decaying it, so
        // the foreground anchor restarts with no overlap and no double-decay.
        resetForegroundCareClock()
        val savedBond = PuppyProgressionStore.decodeBondMap(
            prefs.getString(PuppyProgressionStore.KEY_BOND_BY_PUPPY, null)
        )[styleId] ?: 10
        return PuppyCareSystem.load(
            prefs = prefs,
            styleId = styleId,
            nowMs = System.currentTimeMillis(),
            legacyFallback = PuppyCareProfile(bond = savedBond)
        )
    }

    fun renamePuppy(name: String) {
        val clean = name.trim().replace("\n", " ").take(18)
        if (clean.isBlank()) return
        _state.update { it.copy(puppyName = clean) }
        saveState()
    }

    @Synchronized
    internal fun pullPuppyGacha(payment: PuppyGachaPayment): PuppyGachaPullResult {
        val app = getApplication<Application>()
        if (!PupEyeAuthority.isGameplayAllowed(app)) {
            return PuppyGachaPullResult(
                success = false,
                payment = payment,
                failure = PuppyGachaFailure.PUPEYE_BLOCKED
            )
        }

        val current = _state.value
        val styles = DynamicPuppyRoster.groups.value.flatMap { it.puppies }
        val candidates = PuppyGachaEngine.pullPool(
            styles = styles,
            unlocked = current.unlockedPuppies
        )
        if (candidates.isEmpty()) {
            return PuppyGachaPullResult(
                success = false,
                payment = payment,
                failure = PuppyGachaFailure.NO_ELIGIBLE_PUPPIES
            )
        }

        val commonTickets = current.ticketInventory[TicketRarity.COMMON] ?: 0
        when (payment) {
            PuppyGachaPayment.TREATS -> {
                if (current.treats < PuppyGachaEngine.COST_TREATS) {
                    return PuppyGachaPullResult(
                        success = false,
                        costTreats = PuppyGachaEngine.COST_TREATS,
                        payment = payment,
                        failure = PuppyGachaFailure.NOT_ENOUGH_TREATS
                    )
                }
            }
            PuppyGachaPayment.COMMON_TICKET -> {
                if (commonTickets < PuppyGachaEngine.COST_COMMON_TICKETS) {
                    return PuppyGachaPullResult(
                        success = false,
                        costTickets = PuppyGachaEngine.COST_COMMON_TICKETS,
                        payment = payment,
                        failure = PuppyGachaFailure.NOT_ENOUGH_TICKETS
                    )
                }
            }
        }

        val selected = PuppyGachaEngine.select(
            candidates = candidates,
            roll = Random.nextInt(candidates.size)
        ) ?: return PuppyGachaPullResult(
            success = false,
            payment = payment,
            failure = PuppyGachaFailure.NO_ELIGIBLE_PUPPIES
        )
        val isNewUnlock = selected.id !in current.unlockedPuppies
        val gachaTransactionId = PupEyeEconomyLedger.newTransactionId("gacha")
        val gachaRecorded = PupEyeEconomyLedger.recordGacha(
            context = app,
            transactionId = gachaTransactionId,
            payment = payment,
            puppyId = selected.id,
            costTreats = if (payment == PuppyGachaPayment.TREATS) {
                PuppyGachaEngine.COST_TREATS
            } else {
                0L
            },
            costTickets = if (payment == PuppyGachaPayment.COMMON_TICKET) {
                PuppyGachaEngine.COST_COMMON_TICKETS
            } else {
                0
            }
        )
        if (!gachaRecorded) {
            return PuppyGachaPullResult(
                success = false,
                payment = payment,
                failure = PuppyGachaFailure.PUPEYE_BLOCKED
            )
        }

        val nextInventory = if (payment == PuppyGachaPayment.COMMON_TICKET) {
            current.ticketInventory + (
                TicketRarity.COMMON to
                    (commonTickets - PuppyGachaEngine.COST_COMMON_TICKETS).coerceAtLeast(0)
            )
        } else {
            current.ticketInventory
        }

        _state.value = current.copy(
            treats = if (payment == PuppyGachaPayment.TREATS) {
                current.treats - PuppyGachaEngine.COST_TREATS
            } else {
                current.treats
            },
            // NOTE: keep the ticketInventory/unlockedPuppies lines below
            // byte-identical and adjacent — the Android 1.0 build patch
            // (tools/patch_android_1_0_completion.py, "Gacha ownership XP")
            // anchors on them.
            gachaPulls = current.gachaPulls + 1,
            ticketInventory = nextInventory,
            unlockedPuppies = current.unlockedPuppies + selected.id
        )
        saveState()

        return PuppyGachaPullResult(
            success = true,
            puppyId = selected.id,
            puppyName = selected.name,
            puppyEmoji = selected.emoji,
            costTreats = if (payment == PuppyGachaPayment.TREATS) {
                PuppyGachaEngine.COST_TREATS
            } else {
                0L
            },
            costTickets = if (payment == PuppyGachaPayment.COMMON_TICKET) {
                PuppyGachaEngine.COST_COMMON_TICKETS
            } else {
                0
            },
            payment = payment,
            isNewUnlock = isNewUnlock
        )
    }

    fun setPuppyStyle(id: String) {
        val s = _state.value
        if (id !in s.unlockedPuppies || id !in V6_PUPPY_IDS) return
        if (id == s.puppyStyle) return

        // Persist the outgoing puppy before loading the selected puppy's own needs.
        saveState()
        val care = loadCareForPuppy(id)
        _state.value = withCare(
            s.copy(
                puppyStyle = id,
                puppyName = nameForStyle(id)
            ),
            care
        )
        saveState()
    }

    fun receiveExchangePuppy(puppyId: String): Boolean {
        val asset = DynamicPuppyRoster.asset(puppyId) ?: return false
        val policy = asset.transferPolicy
        if (!policy.giftable || policy.bound) return false
        val current = _state.value
        if (asset.style.id in current.unlockedPuppies) return true
        _state.value = current.copy(unlockedPuppies = current.unlockedPuppies + asset.style.id)
        saveState()
        return true
    }

    fun maxDeveloperAccount(): String {
        val app = getApplication<Application>()
        if (!PupEyeAuthority.isHarleyTgDeveloper(app)) {
            return "PupEye did not verify this installation as HarleyTG Developer."
        }

        val allKnownPuppies = (
            V6_PUPPY_IDS +
                DynamicPuppyRoster.groups.value.flatMap { group -> group.puppies.map { it.id } }
            ).toSet()
        if (allKnownPuppies.isEmpty()) {
            return "Puppy roster is not ready yet. Try again after the roster finishes loading."
        }

        val maxLong = 9_000_000_000_000_000L
        val maxCounter = 9_000_000_000L
        val maxUpgrades = V5_UPGRADES.associate { it.id to 999 }
        val maxSkills = PrestigeSkill.entries.associateWith { it.maxLevel }
        val maxTapSkill = maxSkills[PrestigeSkill.TAP_TRAINING] ?: 0
        val maxAutoSkill = maxSkills[PrestigeSkill.AUTO_TRAINING] ?: 0
        val maxClickPower = 1 + V5_UPGRADES
            .filter { it.effect == V5UpgradeEffect.CLICK }
            .sumOf { (it.amount + maxTapSkill) * (maxUpgrades[it.id] ?: 0) }
        val maxActiveBonus = PuppyEconomyV7.activeBonus(maxUpgrades, maxAutoSkill)

        PupEyeSaveGuard.noteAuthorizedPreferenceChange(app)

        val current = _state.value
        _state.value = current.copy(
            unlockedPuppies = current.unlockedPuppies + allKnownPuppies,
            ownedAccessories = current.ownedAccessories + ACCESSORIES,
            treats = maxLong,
            lifetimeTreats = maxLong,
            bones = maxLong,
            pupCoins = maxLong,
            casinoChips = maxLong,
            clickPower = maxClickPower,
            activeBonus = maxActiveBonus,
            autoPerSecond = 0,
            legitimateTaps = maxCounter,
            upgrades = maxUpgrades,
            totalShopPurchases = maxCounter,
            ticketInventory = TicketRarity.entries.associateWith {
                PuppyCasinoRewardEngine.MAX_TICKETS_PER_RARITY
            },
            ticketShopPurchases = TicketRarity.entries.associateWith { 999 },
            totalTicketsFound = maxCounter,
            happiness = 100,
            fullness = 100,
            energy = 100,
            cleanliness = 100,
            bond = 100,
            careActions = maxCounter,
            totalTaps = maxCounter,
            combo = 0,
            bestCombo = 50,
            parkActive = false,
            parkReadyAtMs = 0L,
            dailyStreak = 365,
            claimedDailyTasks = setOf("tap_time", "good_care", "shop_visit", "wellness"),
            pupEyeStrikes = 0,
            cooldownUntilMs = 0L,
            prestigeCount = 999,
            skillPoints = 9_999,
            prestigeSkills = maxSkills,
            totalPrestigePointsEarned = 9_999L
        )
        recentTapTimes.clear()
        suspicionHits = 0
        suspicionWindowStartedMs = 0L
        saveState(clearUpgradeKeys = true)

        val maxCareUpdatedAt = System.currentTimeMillis()
        val progressionEditor = prefs.edit()
            .putLong(PuppyProgressionStore.KEY_PLAYER_XP, maxLong)
            .putString(
                PuppyProgressionStore.KEY_BOND_BY_PUPPY,
                PuppyProgressionStore.encodeBondMap(
                    allKnownPuppies.associateWith { 100 }
                )
            )
            .putStringSet(
                PuppyProgressionStore.KEY_ACHIEVEMENT_REWARDED,
                PuppyAchievementsV6.definitions.map { it.id }.toSet()
            )
            .putStringSet(
                "profile_badge_ids_v1",
                prefs.getStringSet("profile_badge_ids_v1", emptySet()).orEmpty() +
                    PuppyReleaseMilestones.RELEASE_1_0_BADGE_ID
            )
        allKnownPuppies.forEach { styleId ->
            PuppyCareSystem.write(
                progressionEditor,
                styleId,
                PuppyCareProfile(
                    happiness = 100,
                    fullness = 100,
                    energy = 100,
                    cleanliness = 100,
                    bond = 100
                ),
                maxCareUpdatedAt
            )
        }
        if (!progressionEditor.commit()) {
            return "Puppy Clicker could not persist the developer max state."
        }

        val sealed = PupEyeSaveGuard.seal(app, prefs)
        if (!sealed) {
            return "The account was maxed, but PupEye could not seal the updated save. Do not export it yet."
        }

        PupEyeAuthority.recordEvent(
            app,
            "DEVELOPER_MAX_ACCOUNT",
            "Verified HarleyTG developer maxed local progression and resealed the save"
        )
        return "Developer account maxed and resealed by PupEye."
    }

    fun unlockDiscordRolePuppy(): Boolean {
        val app = getApplication<Application>()
        val access = DiscordSignupAuth.observe(app).value.guildAccess ?: return false
        if (access.guildId != DiscordSignupAuth.GUILD_ID) return false

        val current = _state.value
        if (access.role == DiscordGuildRole.DEVELOPER) {
            // Developer is a privileged test/content entitlement: unlock every puppy currently
            // known by the roster plus every wearable accessory, without modifying currencies,
            // XP, achievements, streaks, or other progression counters.
            val allKnownPuppies = (
                V6_PUPPY_IDS +
                    DynamicPuppyRoster.groups.value.flatMap { group -> group.puppies.map { it.id } }
                ).toSet()
            if (allKnownPuppies.isEmpty()) return false

            PuppyDeveloperPreferences.setUnlocked(app, true)
            val nextUnlocked = current.unlockedPuppies + allKnownPuppies
            val nextAccessories = current.ownedAccessories + ACCESSORIES
            if (
                nextUnlocked == current.unlockedPuppies &&
                nextAccessories == current.ownedAccessories
            ) return true

            _state.value = current.copy(
                unlockedPuppies = nextUnlocked,
                ownedAccessories = nextAccessories
            )
            saveState()
            return true
        }

        val puppyIds = DiscordSignupAuth.unlockPuppyIdsFor(access.role)
        if (puppyIds.isEmpty() || puppyIds.any { it !in V2_PUPPY_IDS }) return false

        val nextUnlocked = current.unlockedPuppies + puppyIds
        if (nextUnlocked == current.unlockedPuppies) return true
        _state.value = current.copy(unlockedPuppies = nextUnlocked)
        saveState()
        return true
    }

    fun applyExchangeTrade(
        sentPuppyIds: Set<String>,
        receivedPuppyIds: Set<String>,
        recoveryTransactionId: String? = null
    ): Boolean {
        if (sentPuppyIds.isEmpty() || receivedPuppyIds.isEmpty()) return false
        if (sentPuppyIds.size > PuppyExchangeLedger.MAX_TRADE_ITEMS ||
            receivedPuppyIds.size > PuppyExchangeLedger.MAX_TRADE_ITEMS
        ) return false
        val current = _state.value
        if (!current.unlockedPuppies.containsAll(sentPuppyIds)) return false

        val localPlayerId = PuppyPlayerIdentity.playerId(getApplication())
        val lockedPuppies = PuppyExchangeLedger(getApplication()).lockedPuppyIdsFor(
            playerId = localPlayerId,
            excludingTransactionId = recoveryTransactionId
        )
        if (sentPuppyIds.any { it in lockedPuppies }) return false

        val sentAssets = sentPuppyIds.map { DynamicPuppyRoster.asset(it) ?: return false }
        val receivedAssets = receivedPuppyIds.map { DynamicPuppyRoster.asset(it) ?: return false }
        if ((sentAssets + receivedAssets).any { asset ->
                val policy = asset.transferPolicy
                !policy.tradeable || policy.bound || policy.sourceCopy
            }
        ) return false

        val nextUnlocked = (current.unlockedPuppies - sentPuppyIds) + receivedPuppyIds
        if (nextUnlocked.isEmpty()) return false
        val nextStyle = if (current.puppyStyle in sentPuppyIds) {
            nextUnlocked.firstOrNull { it in V6_PUPPY_IDS } ?: nextUnlocked.first()
        } else current.puppyStyle

        val nextName = if (nextStyle == current.puppyStyle) {
            current.puppyName
        } else {
            nameForStyle(nextStyle)
        }
        if (nextStyle != current.puppyStyle) saveState()
        val nextState = current.copy(
            unlockedPuppies = nextUnlocked,
            puppyStyle = nextStyle,
            puppyName = nextName
        )
        _state.value = if (nextStyle != current.puppyStyle) {
            withCare(
                nextState,
                loadCareForPuppy(nextStyle)
            )
        } else {
            nextState
        }
        saveState()
        return true
    }

    fun cancelRecoveredExchangeTrade(
        sentPuppyIds: Set<String>,
        receivedPuppyIds: Set<String>,
        receivedAlreadyOwnedIds: Set<String>,
        selectedPuppyBeforeCommit: String?
    ): Boolean {
        if (sentPuppyIds.isEmpty() || receivedPuppyIds.isEmpty()) return false
        val current = _state.value
        val newlyReceived = receivedPuppyIds - receivedAlreadyOwnedIds
        val nextUnlocked = (current.unlockedPuppies - newlyReceived) + sentPuppyIds
        if (nextUnlocked.isEmpty()) return false

        val nextStyle = when {
            current.puppyStyle in nextUnlocked -> current.puppyStyle
            selectedPuppyBeforeCommit != null && selectedPuppyBeforeCommit in nextUnlocked ->
                selectedPuppyBeforeCommit
            else -> nextUnlocked.firstOrNull { it in V6_PUPPY_IDS } ?: nextUnlocked.first()
        }

        val nextName = if (nextStyle == current.puppyStyle) {
            current.puppyName
        } else {
            nameForStyle(nextStyle)
        }
        if (nextStyle != current.puppyStyle) saveState()
        val nextState = current.copy(
            unlockedPuppies = nextUnlocked,
            puppyStyle = nextStyle,
            puppyName = nextName
        )
        _state.value = if (nextStyle != current.puppyStyle) {
            withCare(
                nextState,
                loadCareForPuppy(nextStyle)
            )
        } else {
            nextState
        }
        saveState()
        return true
    }

    fun setAccessory(value: String) {
        if (value !in ACCESSORIES) return
        val current = _state.value
        if (value != "None" && value !in current.ownedAccessories) return
        val next = current.copy(accessory = value)
        if (!prefs.edit().putString(KEY_ACCESSORY, value).commit()) return
        _state.value = next
    }

    @Synchronized
    fun buyAccessoryWithPupCoins(accessory: String): Boolean {
        val price = PuppyEconomyV7.accessoryPrice(accessory) ?: return false
        val current = _state.value
        if (accessory in current.ownedAccessories) return true
        if (current.pupCoins < price) return false
        val next = current.copy(
            pupCoins = current.pupCoins - price,
            ownedAccessories = current.ownedAccessories + accessory
        )
        val persisted = prefs.edit()
            .putLong(KEY_PUP_COINS, next.pupCoins)
            .putStringSet(KEY_OWNED_ACCESSORIES, next.ownedAccessories)
            .commit()
        if (!persisted) return false
        _state.value = next
        return true
    }

    fun buyUpgradeTicketWithPupCoins(rarity: TicketRarity): Boolean {
        val current = _state.value
        val purchased = current.ticketShopPurchases[rarity] ?: 0
        val cost = PuppyEconomyV7.ticketShopCost(rarity, purchased)
        val ownedTickets = current.ticketInventory[rarity] ?: 0
        if (current.pupCoins < cost || ownedTickets >= MAX_TICKETS_PER_RARITY) return false
        _state.value = current.copy(
            pupCoins = current.pupCoins - cost,
            ticketInventory = current.ticketInventory + (
                rarity to (ownedTickets + 1).coerceAtMost(MAX_TICKETS_PER_RARITY)
            ),
            ticketShopPurchases = current.ticketShopPurchases + (
                rarity to (purchased + 1).coerceAtLeast(0)
            )
        )
        saveState()
        return true
    }

    fun convertTreatsToCasinoChips(spendTreats: Long): Boolean {
        val current = _state.value
        val chips = PuppyEconomyV7.chipsForTreats(spendTreats) ?: return false
        if (current.treats < spendTreats) return false
        _state.value = current.copy(
            treats = current.treats - spendTreats,
            casinoChips = safeAdd(current.casinoChips, chips)
        )
        saveState()
        return true
    }

    @Synchronized
    fun claimSystemReward(notificationId: String): Boolean {
        val app = getApplication<Application>()
        val item = PuppyNotificationHistory.findById(app, notificationId) ?: return false
        if (
            item.type != PuppyNotificationType.SYSTEM_REWARD ||
            item.rewardCurrency == null ||
            item.rewardAmount <= 0L
        ) return false
        if (item.claimed) return true

        val claimedIds = prefs.getStringSet(KEY_SYSTEM_REWARD_CLAIMS, emptySet())
            ?.toSet()
            .orEmpty()
        if (notificationId in claimedIds) {
            // The game-save claim ledger is authoritative. If a process stopped after the
            // currency commit but before history was updated, repair the UI without re-crediting.
            PuppyNotificationHistory.markRewardClaimed(app, notificationId)
            return true
        }

        val current = _state.value
        val amount = item.rewardAmount
        val next = when (item.rewardCurrency) {
            PuppyRewardCurrency.TREATS -> current.copy(
                treats = safeAdd(current.treats, amount),
                lifetimeTreats = safeAdd(current.lifetimeTreats, amount),
                afkLastClaimed =
                    if (notificationId.startsWith("afk:")) amount else current.afkLastClaimed
            )
            PuppyRewardCurrency.BONES ->
                current.copy(bones = safeAdd(current.bones, amount))
            PuppyRewardCurrency.PUP_COINS ->
                current.copy(pupCoins = safeAdd(current.pupCoins, amount))
            PuppyRewardCurrency.CASINO_CHIPS ->
                current.copy(casinoChips = safeAdd(current.casinoChips, amount))
        }

        val nextClaims = claimedIds + notificationId
        val editor = prefs.edit()
            .putStringSet(KEY_SYSTEM_REWARD_CLAIMS, nextClaims)
            .putLong(KEY_TREATS, next.treats)
            .putLong(KEY_LIFETIME, next.lifetimeTreats)
            .putLong(KEY_BONES, next.bones)
            .putLong(KEY_PUP_COINS, next.pupCoins)
            .putLong(KEY_CASINO_CHIPS, next.casinoChips)
        if (!editor.commit()) return false

        _state.value = next
        PuppyNotificationHistory.markRewardClaimed(app, notificationId)
        return true
    }

    fun setHapticsEnabled(value: Boolean) { _state.update { it.copy(hapticsEnabled = value) }; saveState() }
    fun setAnimationsEnabled(value: Boolean) { _state.update { it.copy(animationsEnabled = value) }; saveState() }
    fun setCompactNumbers(value: Boolean) { _state.update { it.copy(compactNumbers = value) }; saveState() }

    /** Reload state after an authenticated portable-save import without recreating the Activity. */
    fun reloadImportedSave() {
        recentTapTimes.clear()
        suspicionHits = 0
        suspicionWindowStartedMs = 0L
        _state.value = loadState()
        resetForegroundCareClock()
        val casinoInspection = PuppyCasinoPersistence.inspectActiveRound(prefs)
        _casinoRound.value = casinoInspection.round
        _casinoRecoveryIssue.value = casinoInspection.issue
        _casinoRewardLedger.value = PuppyCasinoRewardPersistence.load(prefs)
        _lastCasinoTicketReward.value = null
        _casinoPuppyRewardLedger.value = PuppyCasinoPuppyRewardPersistence.load(prefs)
        _lastCasinoPuppyReward.value = null
    }

    /**
     * Stops this ViewModel from writing its old in-memory state after "Delete Local Save Data".
     * Activity/task teardown normally calls onCleared(), which otherwise saves the state again.
     */
    fun prepareForFullLocalDataErase() {
        suppressPersistence = true
        recentTapTimes.clear()
        suspicionHits = 0
        suspicionWindowStartedMs = 0L
        _casinoRound.value = null
        _casinoRecoveryIssue.value = null
        _casinoRewardLedger.value = PuppyCasinoRewardLedger()
        _lastCasinoTicketReward.value = null
        _casinoPuppyRewardLedger.value = PuppyCasinoPuppyRewardLedger()
        _lastCasinoPuppyReward.value = null
        _state.value = V6GameState()
    }

    /**
     * Resets player gameplay to a fresh state while preserving account identity,
     * app settings and account-tied puppy entitlements.
     *
     * Local progression/reward unlocks are intentionally removed. Verified Discord
     * entitlements and Puppy Exchange ownership tied to this Player ID survive.
     * PupEye security identity/history remains outside the gameplay preference reset.
     */
    fun resetRunWithoutPrestige() {
        if (_casinoRound.value != null) return

        val app = getApplication<Application>()
        val keep = _state.value
        val playerId = PuppyPlayerIdentity.playerId(app)
        val exchangeSnapshot = PuppyExchangeLedger(app).snapshot()
        val exchangeOwnedPuppies = exchangeSnapshot.ownership
            .asSequence()
            .filter {
                it.ownerPlayerId == playerId &&
                    it.status == OwnershipStatus.ACTIVE
            }
            .map { it.puppyId }
            .filter { it in V6_PUPPY_IDS }
            .toSet()
        val preservedExchangeLedger = prefs.getString("puppy_exchange_ledger_v1", null)

        val access = DiscordSignupAuth.observe(app).value.guildAccess
            ?.takeIf { it.guildId == DiscordSignupAuth.GUILD_ID }
        val verifiedDeveloper =
            PuppyPlayerIdentity.isHarleyTgDeveloper(app) ||
                access?.role == DiscordGuildRole.DEVELOPER

        val allKnownPuppies = (
            V6_PUPPY_IDS +
                DynamicPuppyRoster.groups.value.flatMap { group -> group.puppies.map { it.id } }
            ).toSet()
        val rolePuppies = when {
            verifiedDeveloper -> allKnownPuppies
            access != null -> DiscordSignupAuth.unlockPuppyIdsFor(access.role)
            else -> emptySet()
        }
        val accountEntitledPuppies =
            (DEFAULT_V6_PUPPIES + rolePuppies + exchangeOwnedPuppies)
                .filter { it in V6_PUPPY_IDS || DynamicPuppyRoster.style(it) != null }
                .toSet()

        // Reset Game Progress is separate from Reset Settings.
        val haptics = keep.hapticsEnabled
        val animations = keep.animationsEnabled
        val compactNumbers = keep.compactNumbers
        val settingEntries = prefs.all
            .filterKeys { key ->
                key.startsWith("setting_") ||
                    key == "performance_preset_v1"
            }

        PupEyeSaveGuard.noteAuthorizedPreferenceChange(app)
        check(prefs.edit().clear().commit()) {
            "Unable to clear Puppy Clicker gameplay preferences"
        }

        val preservedEditor = prefs.edit()
        settingEntries.forEach { (key, value) ->
            when (value) {
                is Boolean -> preservedEditor.putBoolean(key, value)
                is Int -> preservedEditor.putInt(key, value)
                is Long -> preservedEditor.putLong(key, value)
                is Float -> preservedEditor.putFloat(key, value)
                is String -> preservedEditor.putString(key, value)
                is Set<*> -> preservedEditor.putStringSet(
                    key,
                    value.filterIsInstance<String>().toSet()
                )
            }
        }
        preservedExchangeLedger?.let {
            preservedEditor.putString("puppy_exchange_ledger_v1", it)
        }
        check(preservedEditor.commit()) {
            "Unable to restore account-tied Puppy Clicker data"
        }

        _casinoRound.value = null
        _casinoRecoveryIssue.value = null
        _casinoRewardLedger.value = PuppyCasinoRewardLedger()
        _lastCasinoTicketReward.value = null
        _casinoPuppyRewardLedger.value = PuppyCasinoPuppyRewardLedger()
        _lastCasinoPuppyReward.value = null

        PuppyNotificationHistory.clearAll(app)
        app.getSharedPreferences(SeasonalPuppyStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove("seen_cycles")
            .commit()

        recentTapTimes.clear()
        suspicionHits = 0
        suspicionWindowStartedMs = 0L

        _state.value = V6GameState(
            puppyName = metadataPuppyName("classic"),
            puppyStyle = "classic",
            unlockedPuppies = accountEntitledPuppies,
            accessory = "None",
            ownedAccessories = if (verifiedDeveloper) ACCESSORIES.toSet() else setOf("None"),
            hapticsEnabled = haptics,
            animationsEnabled = animations,
            compactNumbers = compactNumbers
        )
        saveState(clearUpgradeKeys = true)

        // The fresh state becomes the new authenticated baseline for this installation.
        PupEyeSaveGuard.seal(app, prefs)
        ExternalGameSave.write(app, prefs)
        PupEyeAuthority.recordEvent(
            app,
            "GAME_PROGRESS_RESET",
            "Gameplay reset to fresh state; account entitlements preserved"
        )
    }

    private fun consumeClaimedAfkReward() {
        // Compatibility migration only. Economy V7 never auto-deposits AFK rewards.
        val amount = prefs.getLong(KEY_AFK_CLAIM_READY, 0L).coerceIn(0L, 7_000L)
        if (amount <= 0L) return
        val claimId = prefs.getString(PuppyAfkPolicy.KEY_CLAIM_SETTLEMENT_ID, null)
            ?.takeIf { it.isNotBlank() }
            ?: "afk:legacy-claim:$amount"
        val recorded = PuppyNotificationHistory.recordSystemReward(
            context = getApplication<Application>(),
            id = claimId,
            title = "Your puppies saved some Treats!",
            body = "Welcome back. Claim your saved Treats from this system message.",
            currency = PuppyRewardCurrency.TREATS,
            amount = amount
        )
        if (recorded == null) return
        prefs.edit()
            .putLong(KEY_AFK_CLAIM_READY, 0L)
            .remove(PuppyAfkPolicy.KEY_CLAIM_SETTLEMENT_ID)
            .putString(PuppyAfkPolicy.KEY_LAST_SETTLED_ID, claimId)
            .commit()
    }

    private fun rollTicketRarityV6(): TicketRarity =
        PuppyEconomyV7.ticketRarityForRoll(Random.nextInt(10_000))

    private fun rollDailyDayIfNeeded() {
        val today = LocalDate.now().toEpochDay()
        val s = _state.value
        if (s.dailyDay == today) return
        _state.value = s.copy(
            dailyDay = today,
            dailyTapStart = s.totalTaps,
            dailyCareStart = s.careActions,
            dailyShopStart = s.totalShopPurchases,
            claimedDailyTasks = emptySet()
        )
        saveState()
    }

    private fun decayNeeds() {
        // Settle elapsed foreground time through the SAME rates as the offline
        // settle (PuppyCareSystem.decayForeground mirrors decay: happiness
        // 1/3 min, fullness 1/2 min, energy 1/4 min, cleanliness 1/4 min, bond
        // never, 240-minute cap). The old fixed per-tick decrements
        // (-1/-2/-1/-1 every 120 s) drained meters roughly twice as fast as
        // being away; elapsed-based settling is idempotent, so repeated ticks
        // cannot double-decay, and the per-puppy clock restarts from the
        // profile's own stored timestamp whenever a puppy is loaded.
        val now = System.currentTimeMillis()
        val elapsedMinutes = (now - careForegroundAnchorMs).coerceAtLeast(0L) / 60_000.0
        careForegroundAnchorMs = now
        if (elapsedMinutes <= 0.0) return
        val current = careProfile(_state.value)
        val result = PuppyCareSystem.decayForeground(current, elapsedMinutes, careDecayRemainders)
        careDecayRemainders = result.remainders
        if (result.profile == current) return
        _state.update { withCare(it, result.profile) }
        saveState()
    }

    private fun looksAutomated(now: Long): Boolean {
        val taps = recentTapTimes.filter { it >= now - FAIR_PLAY_SAMPLE_MS }
        if (taps.size < MIN_FAIR_PLAY_SAMPLE_TAPS) return false
        if (taps.size >= EXTREME_TAPS_IN_SAMPLE) return true
        val intervals = taps.zipWithNext { a, b -> (b - a).toDouble() }
        if (intervals.size < MIN_INTERVAL_SAMPLE) return false
        if (intervals.takeLast(8).count { it <= IMPOSSIBLE_INTERVAL_MS } >= 6) return true
        val mean = intervals.average()
        if (mean <= 0.0 || mean > MACHINE_MEAN_MAX_MS) return false
        val variance = intervals.sumOf { (it - mean) * (it - mean) } / intervals.size
        val stdDev = sqrt(variance)
        val nearMeanRatio = intervals.count { abs(it - mean) <= MACHINE_NEAR_MEAN_MS }.toDouble() / intervals.size
        return stdDev <= MACHINE_STDDEV_MAX_MS && nearMeanRatio >= MACHINE_REGULARITY_RATIO
    }

    private fun addTreats(amount: Long) {
        if (amount <= 0) return
        _state.update {
            it.copy(
                treats = safeAdd(it.treats, amount),
                lifetimeTreats = safeAdd(it.lifetimeTreats, amount)
            )
        }
    }

    private fun persistCasinoMutation(
        before: V6GameState,
        completedBefore: List<String>,
        result: PuppyCasinoTransactionResult,
        rewardLedger: PuppyCasinoRewardLedger? = null,
        puppyRewardLedger: PuppyCasinoPuppyRewardLedger? = null
    ): PuppyCasinoTransactionResult {
        if (!result.success) return result
        if (!PupEyeAuthority.isGameplayAllowed(getApplication<Application>())) {
            return PuppyCasinoTransactionResult(
                success = false,
                state = before,
                activeRound = _casinoRound.value,
                completedRoundIds = completedBefore,
                failure = PuppyCasinoTransactionFailure.CORRUPT_SAVE
            )
        }

        // A round id this mutation appends to the completed ledger is a newly
        // played round. Count it in the lifetime casino-rounds counter inside
        // the same commit, so the counter and the ledger can never drift.
        val committedState = if (
            result.completedRoundIds.lastOrNull()?.let { it !in completedBefore } == true
        ) {
            result.state.copy(casinoRounds = result.state.casinoRounds + 1)
        } else {
            result.state
        }

        val editor = prefs.edit()
            .putLong(KEY_TREATS, result.state.treats)
            .putLong(KEY_LIFETIME, result.state.lifetimeTreats)
            .putLong(KEY_CASINO_CHIPS, result.state.casinoChips)
            .putLong(KEY_CASINO_ROUNDS, committedState.casinoRounds)
            .putLong(KEY_TOTAL_TICKETS_FOUND, result.state.totalTicketsFound)
            .putStringSet(KEY_UNLOCKED_PUPPIES, result.state.unlockedPuppies)
        TicketRarity.entries.forEach { rarity ->
            editor.putInt(
                ticketKey(rarity),
                (result.state.ticketInventory[rarity] ?: 0)
                    .coerceIn(0, MAX_TICKETS_PER_RARITY)
            )
        }
        PuppyCasinoPersistence.write(
            editor = editor,
            activeRound = result.activeRound,
            completedRoundIds = result.completedRoundIds
        )
        rewardLedger?.let { PuppyCasinoRewardPersistence.write(editor, it) }
        puppyRewardLedger?.let {
            PuppyCasinoPuppyRewardPersistence.write(editor, it)
        }
        if (!editor.commit()) {
            return PuppyCasinoTransactionResult(
                success = false,
                state = before,
                activeRound = _casinoRound.value,
                completedRoundIds = completedBefore,
                failure = PuppyCasinoTransactionFailure.PERSISTENCE_FAILED
            )
        }

        // Casino state is committed first. If the protected ledger cannot authenticate
        // or append this transition, Pupeye hard-flags progression so no further Casino
        // or Gacha economy mutations are accepted until Support review.
        PupEyeEconomyLedger.recordCasinoResult(
            context = getApplication<Application>(),
            completedBefore = completedBefore,
            result = result
        )

        _state.value = committedState
        _casinoRound.value = result.activeRound
        rewardLedger?.let { _casinoRewardLedger.value = it }
        puppyRewardLedger?.let { _casinoPuppyRewardLedger.value = it }
        return if (committedState === result.state) result else result.copy(state = committedState)
    }

    private fun loadState(): V6GameState {
        val skills = PrestigeSkill.entries.associateWith { skill ->
            prefs.getInt(skillKey(skill), 0).coerceIn(0, skill.maxLevel)
        }
        val owned = V5_UPGRADES.associate { upgrade ->
            upgrade.id to prefs.getInt("upgrade_${upgrade.id}", 0).coerceAtLeast(0)
        }
        val tapSkill = skills[PrestigeSkill.TAP_TRAINING] ?: 0
        val autoSkill = skills[PrestigeSkill.AUTO_TRAINING] ?: 0
        val clickPower = 1 + V5_UPGRADES
            .filter { it.effect == V5UpgradeEffect.CLICK }
            .sumOf { (it.amount + tapSkill) * (owned[it.id] ?: 0) }
        val activeBonus = PuppyEconomyV7.activeBonus(owned, autoSkill)

        val now = System.currentTimeMillis()
        val lastSeen = prefs.getLong(KEY_LAST_SEEN, now)
        val totalTaps = prefs.getLong(KEY_TOTAL_TAPS, 0L).coerceAtLeast(0L)
        val careActions = prefs.getLong(KEY_CARE_ACTIONS, prefs.getInt("care_actions", 0).toLong()).coerceAtLeast(0L)
        val totalShop = prefs.getLong(KEY_TOTAL_SHOP, owned.values.sum().toLong()).coerceAtLeast(0L)
        val today = LocalDate.now().toEpochDay()
        val savedDailyDay = prefs.getLong(KEY_DAILY_DAY, today)
        val isToday = savedDailyDay == today

        val unlocked = (prefs.getStringSet(KEY_UNLOCKED_PUPPIES, DEFAULT_V6_PUPPIES)?.toSet() ?: DEFAULT_V6_PUPPIES) + DEFAULT_V6_PUPPIES
        val style = prefs.getString(KEY_PUPPY_STYLE, "classic")
            ?.takeIf { it in unlocked && it in V6_PUPPY_IDS }
            ?: "classic"
        val inventory = TicketRarity.entries.associateWith { rarity ->
            prefs.getInt(ticketKey(rarity), 0).coerceIn(0, MAX_TICKETS_PER_RARITY)
        }
        val legacyName = prefs.getString(KEY_NAME, null)
            ?.trim()
            ?.replace("\n", " ")
            ?.take(18)
            ?.takeIf { it.isNotBlank() }
        val activePuppyName = savedPuppyName(style)
            ?: legacyName
            ?: metadataPuppyName(style)
        val legacyBondByPuppy = PuppyProgressionStore.decodeBondMap(
            prefs.getString(PuppyProgressionStore.KEY_BOND_BY_PUPPY, null)
        )
        val legacyCare = PuppyCareProfile(
            happiness = prefs.getInt(KEY_HAPPINESS, 100).coerceIn(0, 100),
            fullness = prefs.getInt(KEY_FULLNESS, 100).coerceIn(0, 100),
            energy = prefs.getInt(KEY_ENERGY, 100).coerceIn(0, 100),
            cleanliness = prefs.getInt(KEY_CLEANLINESS, 100).coerceIn(0, 100),
            bond = (legacyBondByPuppy[style] ?: prefs.getInt(KEY_BOND, 10)).coerceIn(0, 100)
        )
        val activeCare = PuppyCareSystem.load(
            prefs = prefs,
            styleId = style,
            nowMs = now,
            legacyFallback = legacyCare,
            legacyUpdatedAtMs = lastSeen
        )
        // Lifetime casino rounds: the stored counter is authoritative once it
        // exists; older saves seed it from the completed-round ledger (capped
        // at 256 ids, so this is a floor for very long histories).
        val casinoRounds = if (prefs.contains(KEY_CASINO_ROUNDS)) {
            prefs.getLong(KEY_CASINO_ROUNDS, 0L).coerceAtLeast(0L)
        } else {
            PuppyCasinoPersistence.loadCompletedRoundIds(prefs).size.toLong()
        }
        // Skill-tree follow-on/capstone ranks preserved in the save under the
        // server key shape prestige_skill_<id>_v6 (either casing). The roots
        // are already in prestigeSkills above; these keys are never written by
        // this app, only read for achievement progress.
        val treeRanks = buildMap {
            prefs.all.forEach { (key, value) ->
                if (key.startsWith("prestige_skill_") && key.endsWith("_v6") && value is Number) {
                    val nodeId = key.removePrefix("prestige_skill_").removeSuffix("_v6").uppercase()
                    if (nodeId in PuppySkillTreeProgress.FOLLOW_ON_IDS ||
                        nodeId in PuppySkillTreeProgress.CAPSTONE_IDS
                    ) {
                        put(nodeId, value.toInt().coerceAtLeast(0))
                    }
                }
            }
        }

        return V6GameState(
            puppyName = activePuppyName,
            puppyStyle = style,
            unlockedPuppies = unlocked,
            accessory = prefs.getString(KEY_ACCESSORY, "None")?.takeIf { it in ACCESSORIES } ?: "None",
            ownedAccessories = (
                prefs.getStringSet(KEY_OWNED_ACCESSORIES, emptySet())?.toSet().orEmpty() +
                    setOf("None") +
                    listOfNotNull(prefs.getString(KEY_ACCESSORY, null)?.takeIf { it in ACCESSORIES })
            ),
            treats = prefs.getLong(KEY_TREATS, 0L).coerceAtLeast(0L),
            lifetimeTreats = prefs.getLong(KEY_LIFETIME, 0L).coerceAtLeast(0L),
            bones = prefs.getLong(KEY_BONES, 0L).coerceAtLeast(0L),
            pupCoins = prefs.getLong(KEY_PUP_COINS, 0L).coerceAtLeast(0L),
            casinoChips = prefs.getLong(KEY_CASINO_CHIPS, 0L).coerceAtLeast(0L),
            clickPower = clickPower,
            activeBonus = activeBonus,
            autoPerSecond = 0,
            legitimateTaps = prefs.getLong(KEY_LEGITIMATE_TAPS, totalTaps).coerceAtLeast(0L),
            upgrades = owned,
            totalShopPurchases = totalShop,
            ticketInventory = inventory,
            ticketShopPurchases = TicketRarity.entries.associateWith { rarity ->
                prefs.getInt(ticketShopPurchaseKey(rarity), 0).coerceAtLeast(0)
            },
            totalTicketsFound = prefs.getLong(KEY_TOTAL_TICKETS_FOUND, 0L).coerceAtLeast(0L),
            happiness = activeCare.happiness,
            fullness = activeCare.fullness,
            energy = activeCare.energy,
            cleanliness = activeCare.cleanliness,
            bond = activeCare.bond,
            careActions = careActions,
            totalTaps = totalTaps,
            bestCombo = prefs.getInt(KEY_BEST_COMBO, 0).coerceAtLeast(0),
            parkActive = prefs.getBoolean(KEY_PARK_ACTIVE, false),
            parkReadyAtMs = prefs.getLong(KEY_PARK_READY_AT, 0L),
            lastDailyClaimDay = prefs.getLong(KEY_DAILY_CLAIM, Long.MIN_VALUE),
            dailyStreak = prefs.getInt(KEY_DAILY_STREAK, 0).coerceAtLeast(0),
            dailyDay = today,
            dailyTapStart = if (isToday) prefs.getLong(KEY_DAILY_TAP_START, totalTaps) else totalTaps,
            dailyCareStart = if (isToday) prefs.getLong(KEY_DAILY_CARE_START, careActions) else careActions,
            dailyShopStart = if (isToday) prefs.getLong(KEY_DAILY_SHOP_START, totalShop) else totalShop,
            claimedDailyTasks = if (isToday) prefs.getStringSet(KEY_DAILY_TASKS, emptySet())?.toSet() ?: emptySet() else emptySet(),
            redeemedCodeIds = prefs.getStringSet(KEY_REDEEMED_CODES, emptySet())?.toSet() ?: emptySet(),
            hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
            animationsEnabled = prefs.getBoolean(KEY_ANIMATIONS, true),
            compactNumbers = prefs.getBoolean(KEY_COMPACT_NUMBERS, true),
            pupEyeStrikes = prefs.getInt(KEY_STRIKES, 0).coerceAtLeast(0),
            cooldownUntilMs = prefs.getLong(KEY_COOLDOWN, 0L).coerceAtLeast(0L),
            prestigeCount = prefs.getInt(KEY_PRESTIGE_COUNT, 0).coerceAtLeast(0),
            skillPoints = prefs.getInt(KEY_SKILL_POINTS, 0).coerceAtLeast(0),
            prestigeSkills = skills,
            totalPrestigePointsEarned = prefs.getLong(KEY_TOTAL_PRESTIGE_POINTS, 0L).coerceAtLeast(0L),
            gachaPulls = prefs.getLong(KEY_GACHA_PULLS, 0L).coerceAtLeast(0L),
            casinoRounds = casinoRounds,
            skillTreeRanks = treeRanks
        )
    }

    private fun saveState(clearUpgradeKeys: Boolean = false) {
        if (suppressPersistence) return
        val s = _state.value
        val now = System.currentTimeMillis()
        val bondByPuppy = PuppyProgressionStore.decodeBondMap(
            prefs.getString(PuppyProgressionStore.KEY_BOND_BY_PUPPY, null)
        ).toMutableMap().apply {
            this[s.puppyStyle] = s.bond
        }
        prefs.edit().apply {
            putString(KEY_NAME, s.puppyName)
            putString(puppyNameKey(s.puppyStyle), s.puppyName)
            putString(KEY_PUPPY_STYLE, s.puppyStyle)
            putStringSet(KEY_UNLOCKED_PUPPIES, s.unlockedPuppies)
            putString(KEY_ACCESSORY, s.accessory)
            putStringSet(KEY_OWNED_ACCESSORIES, s.ownedAccessories)
            putLong(KEY_TREATS, s.treats)
            putLong(KEY_LIFETIME, s.lifetimeTreats)
            putLong(KEY_BONES, s.bones)
            putLong(KEY_PUP_COINS, s.pupCoins)
            putLong(KEY_CASINO_CHIPS, s.casinoChips)
            putLong(KEY_LEGITIMATE_TAPS, s.legitimateTaps)
            putLong(KEY_TOTAL_SHOP, s.totalShopPurchases)
            putLong(KEY_TOTAL_TICKETS_FOUND, s.totalTicketsFound)
            TicketRarity.entries.forEach { rarity ->
                putInt(ticketKey(rarity), s.ticketInventory[rarity] ?: 0)
                putInt(ticketShopPurchaseKey(rarity), s.ticketShopPurchases[rarity] ?: 0)
            }
            if (clearUpgradeKeys) V5_UPGRADES.forEach { remove("upgrade_${it.id}") }
            s.upgrades.forEach { (id, count) -> putInt("upgrade_$id", count) }
            putInt(KEY_HAPPINESS, s.happiness)
            putInt(KEY_FULLNESS, s.fullness)
            putInt(KEY_ENERGY, s.energy)
            putInt(KEY_CLEANLINESS, s.cleanliness)
            putInt(KEY_BOND, s.bond)
            PuppyCareSystem.write(this, s.puppyStyle, careProfile(s), now)
            putString(
                PuppyProgressionStore.KEY_BOND_BY_PUPPY,
                PuppyProgressionStore.encodeBondMap(bondByPuppy)
            )
            putLong(KEY_CARE_ACTIONS, s.careActions)
            putLong(KEY_TOTAL_TAPS, s.totalTaps)
            putInt(KEY_BEST_COMBO, s.bestCombo)
            putBoolean(KEY_PARK_ACTIVE, s.parkActive)
            putLong(KEY_PARK_READY_AT, s.parkReadyAtMs)
            putLong(KEY_DAILY_CLAIM, s.lastDailyClaimDay)
            putInt(KEY_DAILY_STREAK, s.dailyStreak)
            putLong(KEY_DAILY_DAY, s.dailyDay)
            putLong(KEY_DAILY_TAP_START, s.dailyTapStart)
            putLong(KEY_DAILY_CARE_START, s.dailyCareStart)
            putLong(KEY_DAILY_SHOP_START, s.dailyShopStart)
            putStringSet(KEY_DAILY_TASKS, s.claimedDailyTasks)
            putStringSet(KEY_REDEEMED_CODES, s.redeemedCodeIds)
            putBoolean(KEY_HAPTICS, s.hapticsEnabled)
            putBoolean(KEY_ANIMATIONS, s.animationsEnabled)
            putBoolean(KEY_COMPACT_NUMBERS, s.compactNumbers)
            putInt(KEY_STRIKES, s.pupEyeStrikes)
            putLong(KEY_COOLDOWN, s.cooldownUntilMs)
            putInt(KEY_PRESTIGE_COUNT, s.prestigeCount)
            putInt(KEY_SKILL_POINTS, s.skillPoints)
            putLong(KEY_TOTAL_PRESTIGE_POINTS, s.totalPrestigePointsEarned)
            PrestigeSkill.entries.forEach { skill -> putInt(skillKey(skill), s.prestigeSkills[skill] ?: 0) }
            putLong(KEY_GACHA_PULLS, s.gachaPulls)
            putLong(KEY_CASINO_ROUNDS, s.casinoRounds)
            putLong(KEY_LAST_SEEN, now)
        }.apply()
    }

    override fun onCleared() {
        saveState()
        super.onCleared()
    }

    private fun safeAdd(a: Long, b: Long): Long =
        if (b > 0L && a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b

    companion object {
        const val PREFS_NAME = "puppy_clicker_save"
        val ACCESSORIES = listOf("None", "Bandana", "Bow", "Crown")
        const val FEED_COST = 20L
        const val PLAY_BONE_COST = 1L
        const val GROOM_COST = 10L
        const val PARK_ADVENTURE_MS = 60_000L

        private const val PRESTIGE_MIN_TREATS = 50_000L
        private const val PRESTIGE_BONUS_STEP = 100_000L
        private const val MAX_POINTS_PER_PRESTIGE = 8

        private const val KEY_NAME = "puppy_name"
        private const val KEY_PUPPY_STYLE = "puppy_style"
        private const val KEY_UNLOCKED_PUPPIES = "unlocked_puppies"
        private const val KEY_ACCESSORY = "accessory"
        private const val KEY_OWNED_ACCESSORIES = "owned_accessories_v7"
        private const val KEY_TREATS = "treats"
        private const val KEY_LIFETIME = "lifetime_treats"
        private const val KEY_BONES = "bones_v7"
        private const val KEY_PUP_COINS = "pup_coins_v7"
        private const val KEY_CASINO_CHIPS = "casino_chips_v7"
        private const val KEY_LEGITIMATE_TAPS = "legitimate_taps_v7"
        private const val KEY_SYSTEM_REWARD_CLAIMS = "system_reward_claims_v1"
        private const val KEY_TOTAL_SHOP = "total_shop_purchases_v5"
        private const val KEY_TOTAL_TICKETS_FOUND = "total_tickets_found"
        private const val KEY_HAPPINESS = "happiness"
        private const val KEY_FULLNESS = "fullness"
        private const val KEY_ENERGY = "energy"
        private const val KEY_CLEANLINESS = "cleanliness_v5"
        private const val KEY_BOND = "bond_v5"
        private const val KEY_CARE_ACTIONS = "care_actions_v5"
        private const val KEY_TOTAL_TAPS = "total_taps"
        private const val KEY_BEST_COMBO = "best_combo"
        private const val KEY_PARK_ACTIVE = "park_active"
        private const val KEY_PARK_READY_AT = "park_ready_at"
        private const val KEY_DAILY_CLAIM = "daily_claim_day"
        private const val KEY_DAILY_STREAK = "daily_streak_v5"
        private const val KEY_DAILY_DAY = "daily_day_v5"
        private const val KEY_DAILY_TAP_START = "daily_tap_start_v5"
        private const val KEY_DAILY_CARE_START = "daily_care_start_v5"
        private const val KEY_DAILY_SHOP_START = "daily_shop_start_v5"
        private const val KEY_DAILY_TASKS = "daily_tasks_v5"
        private const val KEY_REDEEMED_CODES = "redeemed_code_ids"
        private const val KEY_HAPTICS = "setting_haptics"
        private const val KEY_ANIMATIONS = "setting_animations"
        private const val KEY_COMPACT_NUMBERS = "setting_compact_numbers"
        private const val KEY_STRIKES = "pup_eye_strikes"
        private const val KEY_COOLDOWN = "fair_play_cooldown_until"
        private const val KEY_LAST_SEEN = "last_seen"

        private const val KEY_PRESTIGE_COUNT = "prestige_count_v6"
        private const val KEY_SKILL_POINTS = "prestige_skill_points_v6"
        private const val KEY_TOTAL_PRESTIGE_POINTS = "prestige_total_points_v6"
        private const val KEY_GACHA_PULLS = "gacha_pulls_v1"
        private const val KEY_CASINO_ROUNDS = "casino_rounds_v1"

        private const val KEY_AFK_CLAIM_READY = "afk_claim_ready_v6"

        private const val MAX_TICKETS_PER_RARITY =
            PuppyCasinoRewardEngine.MAX_TICKETS_PER_RARITY
        private const val COMBO_CHAIN_MS = 900L
        private const val COMBO_TIMEOUT_MS = 1_600L
        private const val FAIR_PLAY_HISTORY_MS = 3_000L
        private const val FAIR_PLAY_SAMPLE_MS = 2_000L
        private const val MIN_FAIR_PLAY_SAMPLE_TAPS = 12
        private const val MIN_INTERVAL_SAMPLE = 11
        private const val EXTREME_TAPS_IN_SAMPLE = 48
        private const val IMPOSSIBLE_INTERVAL_MS = 22.0
        private const val MACHINE_MEAN_MAX_MS = 115.0
        private const val MACHINE_STDDEV_MAX_MS = 5.5
        private const val MACHINE_NEAR_MEAN_MS = 7.0
        private const val MACHINE_REGULARITY_RATIO = 0.82
        private const val REQUIRED_SUSPICION_HITS = 2
        private const val SUSPICION_CONFIRM_WINDOW_MS = 5_000L
        private const val BASE_FAIR_PLAY_COOLDOWN_MS = 4_000L
        private const val MAX_FAIR_PLAY_COOLDOWN_MS = 20_000L

        private fun puppyNameKey(styleId: String) = "puppy_name_for_$styleId"
        private fun ticketKey(rarity: TicketRarity) = "upgrade_ticket_${rarity.name.lowercase()}"
        private fun ticketShopPurchaseKey(rarity: TicketRarity) =
            "ticket_shop_purchase_${rarity.name.lowercase()}_v7"
        private fun skillKey(skill: PrestigeSkill) = "prestige_skill_${skill.name.lowercase()}_v6"
    }
}

private val DEFAULT_V6_PUPPIES = setOf("classic", "golden", "poodle", "spotty")
private const val PRESTIGE_MIN_TREATS = 50_000L
private const val PRESTIGE_BONUS_STEP = 100_000L
private const val MAX_POINTS_PER_PRESTIGE = 8
