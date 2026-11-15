package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.entrypoints.AutoServantLevel
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.Locations
import io.github.fate_grand_automata.scripts.locations.ServantLevelLocations
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.lib_automata.AutomataApi
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.ScriptAbortException
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertFailsWith

class ServantUpgradeLimitTest {
    @Test
    fun stopsAfterOneAscensionOnLevelingPageWithoutFeeding() {
        val run = UpgradeRun(listOf(false, false), limit = 1)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.AscensionLimitReached(1))
        run.assertStoppedOnLeveling(confirmations = 1, feeds = 0)
    }

    @Test
    fun combinesAscensionAndPalingenesisInOneCounter() {
        val run = UpgradeRun(listOf(false, true, true), limit = 2)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.AscensionLimitReached(2))
        run.assertStoppedOnLeveling(confirmations = 2, feeds = 1)
    }

    @Test
    fun palingenesisAloneCountsAsOneUpgrade() {
        val run = UpgradeRun(listOf(true, true), limit = 1)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.AscensionLimitReached(1))
        run.assertStoppedOnLeveling(confirmations = 1, feeds = 0)
    }

    @Test
    fun retriesReturningWithoutCountingOrPerformingAnExtraUpgrade() {
        val run = UpgradeRun(listOf(false, false), limit = 1, returnAfterClicks = 3)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.AscensionLimitReached(1))
        run.assertStoppedOnLeveling(confirmations = 1, feeds = 0)
        assertThat(run.returnClicks).isEqualTo(3)
    }

    @Test
    fun cannotReportLimitSuccessUntilLevelingPageIsDetected() {
        val run = UpgradeRun(listOf(false), limit = 1, returnAfterClicks = 99)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.ReturnToLevelFailed)
        assertThat(run.confirmations).isEqualTo(1)
        assertThat(run.feeds).isEqualTo(0)
    }

    @Test
    fun failedUpgradeDoesNotCountAsACompletedUpgrade() {
        val run = UpgradeRun(listOf(false), limit = 1, upgradeFails = true)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.UnableToPerformAscension)
        assertThat(run.confirmations).isEqualTo(0)
        assertThat(run.returnClicks).isEqualTo(0)
    }

    @Test
    fun disabledLimitContinuesLeveling() {
        val run = UpgradeRun(listOf(false, true), limit = null)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.Abort)
        run.assertStoppedOnLeveling(confirmations = 2, feeds = 2)
    }

    @Test
    fun grailAutomationRequiresExplicitOptIn() {
        val run = UpgradeRun(listOf(true), limit = 1, performGrail = false)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.RedirectGrail)
        assertThat(run.confirmations).isEqualTo(0)
    }

    @Test
    fun waitsThroughUpgradeAnimationWithoutSubmittingAgain() {
        val run = UpgradeRun(listOf(false, false), limit = 1, animationSkips = 3)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.AscensionLimitReached(1))
        run.assertStoppedOnLeveling(confirmations = 1, feeds = 0)
    }

    @Test
    fun returningFromAnUpgradeFinishedBeforeThisRunDoesNotCount() {
        val run = UpgradeRun(listOf(false, false), limit = 1, alreadyCompleted = true)
        assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.AscensionLimitReached(1))
        run.assertStoppedOnLeveling(confirmations = 1, feeds = 1)
        assertThat(run.returnClicks).isEqualTo(2)
    }

    @Test
    fun counterStartsFromZeroForEachNewRun() {
        repeat(2) {
            val run = UpgradeRun(listOf(false, true), limit = 1)
            assertThat(run.execute()).isEqualTo(AutoServantLevel.ExitReason.AscensionLimitReached(1))
            run.assertStoppedOnLeveling(confirmations = 1, feeds = 0)
        }
    }

    /** Drives the real script through screen changes and records actions, without spending game resources. */
    private class UpgradeRun(
        private val grailSteps: List<Boolean>,
        limit: Int?,
        private val returnAfterClicks: Int = 1,
        private val upgradeFails: Boolean = false,
        performGrail: Boolean = true,
        private var animationSkips: Int = 0,
        alreadyCompleted: Boolean = false
    ) {
        private enum class Screen { MaxLevel, Menu, Confirmation, Animating, Result, Leveling }
        private var screen = if (alreadyCompleted) Screen.Result else Screen.MaxLevel
        private var step = if (alreadyCompleted) -1 else 0
        var confirmations = 0
            private set
        var feeds = 0
            private set
        var returnClicks = 0
            private set
        private var clicksForCurrentReturn = 0
        private val grail get() = grailSteps.getOrElse(step) { false }
        private val banner get() = if (grail) Images.ServantGrailBanner else Images.ServantAscensionBanner

        private val transforms = mockk<IScriptAreaTransforms>(relaxed = true) {
            every { gameServer } returns GameServer.Jp.Original
            every { isWide } returns false
            every { any<Region>().xFromCenter() } answers { firstArg() }
        }
        private val servant = ServantLevelLocations(transforms)
        private val locations = mockk<Locations>(relaxed = true) {
            every { this@mockk.servant } returns this@UpgradeRun.servant
            every { emptyEnhanceRegion } returns Region(0, 0, 10, 10)
            every { enhancementBannerRegion } returns Region(0, 0, 100, 50)
        }
        private val names = mutableMapOf<Pattern, Images>()
        private val patterns = mutableMapOf<Images, Pattern>()
        private val images = mockk<IImageLoader> {
            every { get(any(), any()) } answers {
                val name = firstArg<Images>()
                patterns.getOrPut(name) { mockk<Pattern>().also { names[it] = name } }
            }
        }
        private fun visible(pattern: Pattern, region: Region): Boolean = when (names[pattern]) {
            Images.ServantMaxLevel -> screen == Screen.MaxLevel && region == servant.servantMaxLevelRegion
            Images.ServantAscensionRedirectFromMenu -> screen == Screen.MaxLevel && !grail
            Images.ServantGrailRedirectFromMenu -> screen == Screen.MaxLevel && grail
            Images.ServantAscensionBanner, Images.ServantGrailBanner ->
                screen in listOf(Screen.Menu, Screen.Animating, Screen.Result) && names[pattern] == banner
            Images.ServantAscensionReturnToLevel -> screen == Screen.Result
            Images.Ok -> screen == Screen.Confirmation && region == servant.finalConfirmRegion
            Images.ServantAutoSelect -> screen == Screen.Leveling && region == servant.servantAutoSelectRegion
            else -> false
        }
        private val preferences = mockk<IPreferences>(relaxed = true) {
            every { gameServer } returns GameServer.Jp.Original
            every { servant.shouldRedirectAscension } returns true
            every { servant.shouldPerformAscension } returns true
            every { servant.shouldRedirectGrail } returns true
        }
        private val automation = mockk<AutomataApi>(relaxed = true) {
            every { any<Region>().contains(any<Collection<Pattern>>()) } answers {
                secondArg<Collection<Pattern>>().any { visible(it, firstArg()) }
            }
            every { any<Region>().exists(any(), any(), any()) } answers { visible(secondArg(), firstArg()) }
            every { any<Map<Pattern, Region>>().exists(any(), any(), any()) } answers {
                firstArg<Map<Pattern, Region>>().any { (pattern, region) -> visible(pattern, region) }
            }
            every { servant.servantRedirectCheckRegion(GameServer.Jp.Original).click(any()) } answers {
                screen = Screen.Menu
            }
            every { locations.enhancementClick.click(any()) } answers {
                if (!upgradeFails) screen = Screen.Confirmation
            }
            every { servant.finalConfirmRegion.click(any()) } answers {
                ++confirmations
                screen = if (animationSkips > 0) Screen.Animating else Screen.Result
            }
            every { servant.returnToServantMenuFromAscensionLocation.click(any()) } answers {
                ++returnClicks
                if (++clicksForCurrentReturn >= returnAfterClicks) {
                    screen = Screen.Leveling
                    ++step
                    clicksForCurrentReturn = 0
                }
            }
            every { servant.servantAutoSelectRegion.click(any()) } answers {
                ++feeds
                if (step >= grailSteps.size) throw ScriptAbortException()
                screen = Screen.MaxLevel
            }
            every { locations.enhancementSkipRapidClick.click(any()) } answers {
                check(screen == Screen.Animating) { "Unexpected screen: $screen" }
                if (--animationSkips == 0) screen = Screen.Result
            }
        }
        private val api = object : IFgoAutomataApi, AutomataApi by automation {
            override val prefs = preferences
            override val locations = this@UpgradeRun.locations
            override val images = this@UpgradeRun.images
            override val messages = mockk<IScriptMessages>(relaxed = true)
            override fun <T> useSameSnapIn(block: () -> T): T = block()
        }
        private val script = AutoServantLevel(mockk(relaxed = true), ExitManager(), api).apply {
            ascensionLimit = limit
            shouldPerformGrail = performGrail
        }

        fun execute() = assertFailsWith<AutoServantLevel.ExitException> { script.script() }.reason

        fun assertStoppedOnLeveling(confirmations: Int, feeds: Int) {
            assertThat(screen).isEqualTo(Screen.Leveling)
            assertThat(this.confirmations).isEqualTo(confirmations)
            assertThat(this.feeds).isEqualTo(feeds)
        }
    }
}
