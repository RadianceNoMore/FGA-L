package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.entrypoints.isInFormationRestriction
import io.github.fate_grand_automata.scripts.entrypoints.isInFormationRestrictionDialog
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.Locations
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.Battle
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.lib_automata.AutomataApi
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Location
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.ScriptAbortException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertFailsWith

class FormationRestrictionTest {
    @Test
    fun translatedJpPopupClosesAndContinuesToTheNextScreen() {
        val fixture = Screen(GameServer.Jp.Original)
        fixture.show(Images.FormationRestrictionDialog, GameServers.default)
        val battle = mockk<Battle>(relaxed = true) {
            every { isIdle() } answers { fixture.dismissed }
            every { performBattle() } throws ScriptAbortException()
        }
        val script = AutoBattle(
            ExitManager(), fixture.api, BattleState(), battle,
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true)
        )

        val exit = assertFailsWith<AutoBattle.ExitException> { script.script() }

        assertThat(exit.reason).isEqualTo(AutoBattle.ExitReason.Abort)
        assertThat(exit.state.timesRan).isEqualTo(0)
        verify(exactly = 1) { battle.performBattle() }
        with(fixture.automation) {
            verify(exactly = 1) { fixture.api.locations.formationRestrictionDialogCloseClick.click(1) }
            verify(exactly = 1) { any<Location>().click(any()) }
            verify(exactly = 0) { any<Region>().click(any()) }
        }
    }

    @Test
    fun englishPopupAndExistingQuestBadgeAreRecognized() {
        for (image in listOf(Images.FormationRestrictionDialog, Images.FormationRestriction)) {
            val fixture = Screen(GameServer.En.Original)
            fixture.show(image)
            assertThat(fixture.api.isInFormationRestriction()).isEqualTo(image == Images.FormationRestriction)
            assertThat(fixture.api.isInFormationRestrictionDialog()).isEqualTo(image == Images.FormationRestrictionDialog)
        }
    }

    @Test
    fun ordinaryPartyPageDoesNotStopTheScript() {
        val fixture = Screen(GameServer.Jp.Original)
        assertThat(fixture.api.isInFormationRestriction()).isEqualTo(false)
        assertThat(fixture.api.isInFormationRestrictionDialog()).isEqualTo(false)
    }

    private class Screen(server: GameServer) {
        private val transforms = mockk<IScriptAreaTransforms>(relaxed = true) {
            every { isWide } returns false
            every { any<Region>().xFromCenter() } answers { firstArg() }
            every { any<Region>().xFromRight() } answers { firstArg() }
            every { any<Location>().xFromCenter() } answers { firstArg() }
        }
        private val locations = Locations(
            transforms, mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk()
        )
        private val preferences = mockk<IPreferences>(relaxed = true) {
            every { gameServer } returns server
        }
        private val patterns = mutableMapOf<Pair<Images, GameServer?>, Pattern>()
        private val images = mockk<IImageLoader> {
            every { get(any(), any()) } answers {
                patterns.getOrPut(firstArg<Images>() to secondArg<GameServer?>()) { mockk() }
            }
        }
        private var visible: Pair<Pattern, Region>? = null
        var dismissed = false
            private set
        private var waits = 0
        val automation = mockk<AutomataApi>(relaxed = true) {
            every { any<Region>().contains(any<Pattern>()) } answers {
                visible == (secondArg<Pattern>() to firstArg<Region>())
            }
            every { locations.formationRestrictionDialogCloseClick.click(any()) } answers {
                visible = null
                dismissed = true
            }
            // Allow the next screen to be handled, but fail promptly if the popup was missed.
            every { any<kotlin.time.Duration>().wait() } answers {
                if (++waits > 1) throw ScriptAbortException()
            }
        }
        val api: IFgoAutomataApi = object : IFgoAutomataApi, AutomataApi by automation {
            override val prefs = preferences
            override val locations = this@Screen.locations
            override val images = this@Screen.images
            override val messages = mockk<IScriptMessages>(relaxed = true)
            override fun <T> useSameSnapIn(block: () -> T): T = block()
        }

        fun show(image: Images, templateServer: GameServer? = null) {
            val region = if (image == Images.FormationRestrictionDialog)
                locations.formationRestrictionDialogRegion else locations.formationRestrictionRegion
            visible = images[image, templateServer] to region
        }
    }
}
