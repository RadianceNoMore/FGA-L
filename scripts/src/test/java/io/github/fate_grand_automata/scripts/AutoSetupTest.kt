package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.models.NPUsage
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.*
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.lib_automata.ExitManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.*

class AutoSetupTest {
    @Test
    fun partyConfirmationStartsWithoutClearingForcedSpam() {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val start = api.locations.menuStartQuestClick
        val state = BattleState().apply { forceSpam = true }
        script(api, state).startCurrentParty()
        with(api) { verify(exactly = 1) { start.click(1) } }
        assertTrue(state.forceSpam)
    }

    @Test
    fun stopChoiceDoesNotConfirmOrEnableSpam() {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val state = BattleState()
        val script = script(api, state)
        val exit = assertFailsWith<AutoBattle.BattleExitException> { script.handleAutoSetupConfirmation() }
        assertEquals(AutoBattle.ExitReason.AutoSetupRequired, exit.reason)
        assertFalse(state.forceSpam)
        with(api) { verify(exactly = 0) { locations.autoSetupConfirmClick.click(any()) } }
    }

    @Test
    fun confirmChoiceEnablesSpamAndResetsForNextBattle() {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        every { api.prefs.selectedBattleConfig.forceSpamOnAutoSetup } returns true
        val confirm = api.locations.autoSetupConfirmClick
        val start = api.locations.menuStartQuestClick
        val state = BattleState()
        script(api, state).handleAutoSetupConfirmation()
        assertTrue(state.forceSpam)
        with(api) {
            verify(exactly = 1) { confirm.click(1) }
            verify(exactly = 1) { start.click(1) }
        }
        state.nextStage()
        state.nextTurn()
        assertTrue(state.forceSpam)
        state.nextRun()
        assertFalse(state.forceSpam)
    }

    @Test
    fun forcedBattleSkipsScriptAndSpamsFromFirstTurn() {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        every { api.useSameSnapIn<Unit>(any()) } answers { firstArg<() -> Unit>().invoke() }
        val state = BattleState()
        val config = mockk<IBattleConfig>(relaxed = true)
        every { config.spamOnlyAfterScriptEnd } returns true
        val autoSkill = mockk<AutoSkill>(relaxed = true)
        val skills = mockk<SkillSpam>(relaxed = true)
        val cards = mockk<Card>(relaxed = true)
        val battle = Battle(api, mockk(relaxed = true), state, config, autoSkill,
            mockk(relaxed = true), cards, skills, mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true))
        state.forceSpam = true
        battle.performBattle()
        verify(exactly = 0) { autoSkill.execute(any(), any()) }
        verify(exactly = 1) { skills.spamSkills(true, true) }
        verify(exactly = 1) { cards.clickCommandCards(any(), NPUsage.none, true, true) }
    }

    private fun script(api: IFgoAutomataApi, state: BattleState) = AutoBattle(
        ExitManager(), api, state, mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
    )
}
