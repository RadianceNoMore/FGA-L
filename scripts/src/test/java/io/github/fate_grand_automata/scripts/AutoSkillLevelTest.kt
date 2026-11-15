package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.entrypoints.AutoSkillLevel
import io.github.fate_grand_automata.scripts.entrypoints.parseSkillLevel
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.Locations
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.fate_grand_automata.scripts.models.SkillLevelConfig
import io.github.fate_grand_automata.scripts.models.SkillLevelOutcome
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.lib_automata.AutomataApi
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Location
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.ScriptAbortException
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertFailsWith

class AutoSkillLevelTest {
    @Test
    fun parserAcceptsOnlyCompleteSkillLevelLabels() {
        mapOf("Lv8/10" to 8, "Lv. 8 / 10" to 8, "8/1" to 8, "10" to 10,
            " 1 " to 1, "Ｌｖ８／１０" to 8).forEach { (text, expected) ->
            assertThat(parseSkillLevel(text)).isEqualTo(expected)
        }
        listOf("0", "11", "810", "QP 8", "Lv8 of 10", "123456", "", "8/100", "1 2").forEach {
            assertThat(parseSkillLevel(it)).isEqualTo(null)
        }
    }

    @Test
    fun independentlyUpgradesEachSkillToItsAbsoluteTarget() {
        val run = SkillRun(start = listOf(1, 4, 7))
        val exit = run.execute(listOf(3, 6, 9))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.Done)
        assertThat(exit.results.map { it.startLevel }).isEqualTo(listOf(1, 4, 7))
        assertThat(exit.results.map { it.endLevel }).isEqualTo(listOf(3, 6, 9))
        assertThat(exit.results.map { it.outcome }).isEqualTo(List(3) { SkillLevelOutcome.TargetReached })
        assertThat(run.confirmations).isEqualTo(listOf(2, 2, 2))
        assertThat(run.requests).isEqualTo(6)
    }

    @Test
    fun lockedUncheckedAndAlreadyReachedSkillsDoNotSpendMaterials() {
        val run = SkillRun(start = listOf(1, 1, 8), locked = setOf(0))
        val exit = run.execute(listOf(5, 5, 5), enabled = listOf(true, false, true))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.Done)
        assertThat(exit.results.map { it.outcome }).isEqualTo(listOf(
            SkillLevelOutcome.Locked, SkillLevelOutcome.NotSelected, SkillLevelOutcome.TargetReached))
        assertThat(exit.results[2].endLevel).isEqualTo(8)
        assertThat(run.requests).isEqualTo(0)
        assertThat(run.iconClicks).isEqualTo(0)
    }

    @Test
    fun invalidOcrStopsBeforeAnySpendingAction() {
        for (badText in listOf("", "0", "11", "810", "QP 8")) {
            val run = SkillRun(ocrOverride = mapOf(0 to badText))
            val exit = run.execute(listOf(2, 2, 2))
            assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.DetectionFailed)
            assertThat(exit.results[0].outcome).isEqualTo(SkillLevelOutcome.OcrFailed)
            assertThat(run.requests).isEqualTo(0)
            assertThat(run.iconClicks).isEqualTo(0)
        }
    }

    @Test
    fun repeatedOldFramesDoNotCauseAnotherEnhancementRequest() {
        val run = SkillRun(staleReadsAfterConfirmation = 7)
        val exit = run.execute(listOf(3, 1, 1), enabled = listOf(true, false, false))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.Done)
        assertThat(exit.results[0].endLevel).isEqualTo(3)
        assertThat(run.requests).isEqualTo(2)
        assertThat(run.confirmations).isEqualTo(listOf(2, 0, 0))
        assertThat(run.duplicateRequestsWhileAwaitingOcr).isEqualTo(0)
    }

    @Test
    fun noObservedIncrementStopsWithoutRetryingTheSpendingAction() {
        val run = SkillRun(staleReadsAfterConfirmation = 99)
        val exit = run.execute(listOf(3, 1, 1), enabled = listOf(true, false, false))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.DetectionFailed)
        assertThat(exit.results[0].outcome).isEqualTo(SkillLevelOutcome.UpgradeFailed)
        assertThat(exit.results[0].endLevel).isEqualTo(1)
        assertThat(run.requests).isEqualTo(1)
        assertThat(run.confirmations).isEqualTo(listOf(1, 0, 0))
    }

    @Test
    fun qpShortageSkipsRemainingSelectedSkills() {
        val run = SkillRun(shortages = mapOf(0 to Images.SkillInsufficientQP))
        val exit = run.execute(listOf(2, 2, 2), enabled = listOf(true, true, false))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.OutOfQP)
        assertThat(exit.results.map { it.outcome }).isEqualTo(listOf(
            SkillLevelOutcome.OutOfQP, SkillLevelOutcome.SkippedQP, SkillLevelOutcome.NotSelected))
        assertThat(run.requests).isEqualTo(0)
    }

    @Test
    fun materialShortageDoesNotPreventUpgradingOtherSkills() {
        val run = SkillRun(shortages = mapOf(0 to Images.SkillInsufficientMats))
        val exit = run.execute(listOf(2, 3, 2))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.Done)
        assertThat(exit.results.map { it.outcome }).isEqualTo(listOf(
            SkillLevelOutcome.OutOfMaterials, SkillLevelOutcome.TargetReached, SkillLevelOutcome.TargetReached))
        assertThat(run.confirmations).isEqualTo(listOf(0, 2, 1))
    }

    @Test
    fun missingConfirmationStopsAfterOneRequest() {
        val run = SkillRun(confirmationFails = true)
        val exit = run.execute(listOf(2, 2, 2))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.DetectionFailed)
        assertThat(exit.results[0].outcome).isEqualTo(SkillLevelOutcome.UpgradeFailed)
        assertThat(run.requests).isEqualTo(1)
        assertThat(run.confirmations).isEqualTo(listOf(0, 0, 0))
    }

    @Test
    fun temporaryServantWarningIsAcceptedBeforeFinalConfirmation() {
        val run = SkillRun(temporaryServant = true)
        val exit = run.execute(listOf(2, 1, 1), enabled = listOf(true, false, false))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.Done)
        assertThat(run.temporaryWarningClicks).isEqualTo(1)
        assertThat(run.confirmations).isEqualTo(listOf(1, 0, 0))
    }

    @Test
    fun jpEnglishFallbackRecognizesBothMenuAndConfirmation() {
        val run = SkillRun(englishOnly = true)
        val exit = run.execute(listOf(2, 1, 1), enabled = listOf(true, false, false))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.Done)
        assertThat(run.matchedTemplates.contains(Images.SkillMenuBanner to GameServers.default)).isEqualTo(true)
        assertThat(run.matchedTemplates.contains(Images.Ok to GameServers.default)).isEqualTo(true)
        assertThat(run.nativeTemplateAttempts > 0).isEqualTo(true)
    }

    @Test
    fun animationCanBeSkippedWithoutSubmittingAnotherUpgrade() {
        val run = SkillRun(animationSkips = 3)
        val exit = run.execute(listOf(2, 1, 1), enabled = listOf(true, false, false))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.Done)
        assertThat(run.requests).isEqualTo(1)
        assertThat(run.skips).isEqualTo(3)
    }

    @Test
    fun abortReportsLastObservedLevelAndLeavesUnprocessedSkillsPending() {
        val run = SkillRun(abortBeforeRequest = 2)
        val exit = run.execute(listOf(3, 2, 2))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.Abort)
        assertThat(exit.results[0].startLevel).isEqualTo(1)
        assertThat(exit.results[0].endLevel).isEqualTo(2)
        assertThat(exit.results.map { it.outcome }).isEqualTo(listOf(
            SkillLevelOutcome.Aborted, SkillLevelOutcome.Pending, SkillLevelOutcome.Pending))
        assertThat(run.confirmations).isEqualTo(listOf(1, 0, 0))
    }

    @Test
    fun noServantSelectedExitsBeforeAnyUpgrade() {
        val run = SkillRun(noServant = true)
        val exit = run.execute(listOf(2, 2, 2))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.NoServantSelected)
        assertThat(run.requests).isEqualTo(0)
    }

    @Test
    fun impossibleObservedLevelJumpStopsBeforeAnotherEnhancement() {
        val run = SkillRun(postConfirmLevelDelta = 2)
        val exit = run.execute(listOf(3, 2, 2))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.DetectionFailed)
        assertThat(exit.results[0].outcome).isEqualTo(SkillLevelOutcome.OcrFailed)
        assertThat(exit.results[0].endLevel).isEqualTo(1)
        assertThat(run.requests).isEqualTo(1)
        assertThat(run.confirmations).isEqualTo(listOf(1, 0, 0))
    }

    @Test
    fun configurationRejectsInvalidTargetsAndRequiresExactlyThreeSkills() {
        for (invalid in listOf(-1, 0, 11)) {
            assertFailsWith<IllegalArgumentException> { SkillLevelConfig(enabled = true, targetLevel = invalid) }
        }
        val run = SkillRun()
        assertFailsWith<IllegalArgumentException> { run.execute(listOf(2, 2)) }
        assertThat(run.requests).isEqualTo(0)
    }

    @Test
    fun lockedSlotIsNeverSelectedWhileLaterSelectedSlotStillUpgrades() {
        val run = SkillRun(locked = setOf(0))
        val exit = run.execute(listOf(3, 2, 2), enabled = listOf(true, true, false))
        assertThat(exit.reason).isEqualTo(AutoSkillLevel.ExitReason.Done)
        assertThat(run.selectedSlots).isEqualTo(listOf(1))
        assertThat(run.confirmations).isEqualTo(listOf(0, 1, 0))
        assertThat(exit.results[0].outcome).isEqualTo(SkillLevelOutcome.Locked)
    }

    private class SkillRun(
        start: List<Int> = listOf(1, 1, 1),
        private val locked: Set<Int> = emptySet(),
        private val shortages: Map<Int, Images> = emptyMap(),
        private val ocrOverride: Map<Int, String> = emptyMap(),
        private val staleReadsAfterConfirmation: Int = 0,
        private val confirmationFails: Boolean = false,
        private val temporaryServant: Boolean = false,
        private val englishOnly: Boolean = false,
        private val animationSkips: Int = 0,
        private val abortBeforeRequest: Int? = null,
        private val noServant: Boolean = false,
        private val postConfirmLevelDelta: Int = 1
    ) {
        private enum class Frame { Menu, Confirmation, TemporaryWarning, Animation }
        private var frame = Frame.Menu
        private var selected = 0
        private val levels = start.toMutableList()
        private var pendingIndex: Int? = null
        private var remainingStaleReads = 0
        private var remainingAnimationSkips = 0
        var requests = 0
            private set
        val confirmations = MutableList(3) { 0 }
        var iconClicks = 0
            private set
        val selectedSlots = mutableListOf<Int>()
        var temporaryWarningClicks = 0
            private set
        var duplicateRequestsWhileAwaitingOcr = 0
            private set
        var skips = 0
            private set
        val matchedTemplates = mutableSetOf<Pair<Images, GameServer?>>()
        var nativeTemplateAttempts = 0
            private set

        private val transforms = mockk<IScriptAreaTransforms>(relaxed = true) {
            every { gameServer } returns GameServer.Jp.Original
            every { isWide } returns false
            every { any<Region>().xFromCenter() } answers { firstArg() }
            every { any<Location>().xFromCenter() } answers { firstArg() }
        }
        private val skill = SkillLevelLocations(transforms)
        private val locations = mockk<Locations>(relaxed = true) {
            every { this@mockk.skill } returns this@SkillRun.skill
            every { emptyEnhanceRegion } returns Region(1, 1, 10, 10)
            every { enhancementBannerRegion } returns Region(20, 20, 100, 30)
        }
        private val names = mutableMapOf<Pattern, Pair<Images, GameServer?>>()
        private val patterns = mutableMapOf<Pair<Images, GameServer?>, Pattern>()
        private val images = mockk<IImageLoader> {
            every { get(any(), any()) } answers {
                val key = firstArg<Images>() to secondArg<GameServer?>()
                patterns.getOrPut(key) { mockk<Pattern>().also { names[it] = key } }
            }
        }
        private val preferences = mockk<IPreferences>(relaxed = true) {
            every { gameServer } returns GameServer.Jp.Original
        }

        private fun visible(pattern: Pattern, region: Region): Boolean {
            val key = names.getValue(pattern)
            if (key.second == null) ++nativeTemplateAttempts
            if (englishOnly && key.second != GameServers.default) return false
            val result = when (key.first) {
                Images.EmptyEnhance -> noServant && region == locations.emptyEnhanceRegion
                Images.SkillMenuBanner -> frame == Frame.Menu && region == locations.enhancementBannerRegion
                Images.SkillLocked -> frame == Frame.Menu && locked.any { region == skill.iconRegion(it) }
                Images.SkillInsufficientQP, Images.SkillInsufficientMats ->
                    frame == Frame.Menu && region == skill.resourceWarning && shortages[selected] == key.first
                Images.Ok -> frame == Frame.Confirmation && region == skill.confirmation
                Images.Execute -> frame == Frame.TemporaryWarning && region == locations.tempServantEnhancementRegion
                else -> false
            }
            if (result) matchedTemplates += key
            return result
        }

        private fun ocr(region: Region): String {
            val index = (0..2).single { region == skill.level(it) }
            ocrOverride[index]?.let { return it }
            if (pendingIndex == index) {
                if (remainingStaleReads > 0) --remainingStaleReads
                else {
                    levels[index] += postConfirmLevelDelta
                    pendingIndex = null
                }
            }
            return levels[index].toString()
        }

        private val automation = mockk<AutomataApi>(relaxed = true) {
            every { any<Region>().contains(any<Pattern>()) } answers { visible(secondArg(), firstArg()) }
            every { any<Region>().detectText(any()) } answers { ocr(firstArg()) }
            for (index in 0..2) {
                every { skill.icon(index).click(any()) } answers {
                    selected = index
                    ++iconClicks
                    selectedSlots += index
                }
            }
            every { locations.enhancementClick.click(any()) } answers {
                if (requests + 1 == abortBeforeRequest) throw ScriptAbortException()
                if (pendingIndex != null) ++duplicateRequestsWhileAwaitingOcr
                ++requests
                frame = when {
                    confirmationFails -> Frame.Menu
                    temporaryServant -> Frame.TemporaryWarning
                    else -> Frame.Confirmation
                }
            }
            every { skill.confirmation.click(any()) } answers {
                check(frame == Frame.Confirmation)
                ++confirmations[selected]
                pendingIndex = selected
                remainingStaleReads = staleReadsAfterConfirmation
                remainingAnimationSkips = animationSkips
                frame = if (animationSkips > 0) Frame.Animation else Frame.Menu
            }
            every { locations.tempServantEnhancementLocation.click(any()) } answers {
                check(frame == Frame.TemporaryWarning)
                ++temporaryWarningClicks
                frame = Frame.Confirmation
            }
            every { locations.enhancementSkipRapidClick.click(any()) } answers {
                check(frame == Frame.Animation)
                ++skips
                if (--remainingAnimationSkips == 0) frame = Frame.Menu
            }
        }
        private val api = object : IFgoAutomataApi, AutomataApi by automation {
            override val prefs = preferences
            override val locations = this@SkillRun.locations
            override val images = this@SkillRun.images
            override val messages = mockk<IScriptMessages>(relaxed = true)
            override fun <T> useSameSnapIn(block: () -> T): T = block()
        }
        private val script = AutoSkillLevel(mockk(relaxed = true), ExitManager(), api)

        fun execute(targets: List<Int>, enabled: List<Boolean> = List(3) { true }): AutoSkillLevel.ExitException {
            script.skillConfigs = targets.mapIndexed { index, target -> SkillLevelConfig(enabled[index], target) }
            return assertFailsWith { script.script() }
        }
    }
}
