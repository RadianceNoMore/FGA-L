package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.models.*
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.*
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutomaticSpamTest {
    @Test
    fun futureWavesDoNotBlockSpamAfterCurrentWaveCommandsEnd() {
        val command = AutoSkillCommand.parse("a,b,#,c,#,d")
        val script = AutoSkill(mockk(relaxed = true), command, mockk(relaxed = true),
            BattleState(), mockk(relaxed = true))
        assertFalse(script.isScriptComplete(0, 0))
        assertFalse(script.isScriptComplete(0, 1))
        assertTrue(script.isScriptComplete(0, 2))
        assertFalse(script.isScriptComplete(1, 0))
        assertTrue(script.isScriptComplete(1, 1))
        assertFalse(script.isScriptComplete(2, 0))
        assertTrue(script.isScriptComplete(2, 1))
        assertTrue(script.isScriptComplete(3, 0))
    }

    @Test
    fun automaticModeUsesDisabledSkillsAndNpsBeyondWaveThree() = checkSpam(true, true, 3)

    @Test
    fun automaticModeWaitsForScriptCompletion() = checkSpam(false, true, 0)

    @Test
    fun normalModeKeepsDisabledSkillsAndNpsOff() = checkSpam(true, false, 0)

    private fun checkSpam(allowed: Boolean, automatic: Boolean, expected: Int) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val state = BattleState().apply { repeat(5) { nextStage() }; nextTurn() }
        val patterns = List(3) { mockk<Pattern>() }
        val tracker = mockk<ServantTracker> {
            every { deployed } returns mapOf(FieldSlot.A to TeamSlot.A)
            every { checkImages } returns mutableMapOf(
                TeamSlot.A to ServantTracker.TeamSlotData(mutableListOf(), patterns)
            )
        }
        val caster = mockk<Caster>(relaxed = true)
        // Default configuration has every skill and NP Off.
        val config = SpamConfigPerTeamSlot(emptyList())
        with(api) { every { any<Region>().contains(any<Pattern>()) } returns true }
        SkillSpam(api, tracker, state, config, caster).spamSkills(allowed, automatic)
        verify(exactly = expected) { caster.castServantSkill(any(), null as ServantTarget?) }

        val card = Card(api, tracker, state, config, caster, mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))
        card.clickCommandCards(emptyList(), NPUsage.none, allowed, automatic)
        verify(exactly = if (expected > 0) 1 else 0) { caster.use(CommandCard.NP.list.first()) }
    }
}
