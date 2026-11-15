package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.entrypoints.AutoServantLevel
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.Locations
import io.github.fate_grand_automata.scripts.locations.ServantLevelLocations
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.ScriptAbortException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertFailsWith

class AutoServantLevelTest {
    @Test
    fun translatedJpDialogConfirmsWithoutAnimationSkipOrDisablingAutoFill() {
        verifyEmberDialog(GameServer.Jp.Original, Images.Ok, GameServers.default)
    }

    @Test
    fun translatedBetterFgoJpDialogConfirms() {
        verifyEmberDialog(GameServer.Jp.BetterFGO, Images.Ok, GameServers.default)
    }

    @Test
    fun nativeDialogsStillConfirm() {
        verifyEmberDialog(GameServer.Jp.Original, Images.Execute)
        verifyEmberDialog(GameServer.Kr, Images.Execute)
        verifyEmberDialog(GameServer.Cn, Images.Execute)
        verifyEmberDialog(GameServer.En.Original, Images.Ok)
        verifyEmberDialog(GameServer.Tw, Images.Ok)
    }

    private fun verifyEmberDialog(server: GameServer, button: Images, templateServer: GameServer? = null) {
        val transforms = mockk<IScriptAreaTransforms>(relaxed = true) {
            every { gameServer } returns server
            every { isWide } returns false
            every { any<Region>().xFromCenter() } answers { firstArg() }
        }
        val servant = ServantLevelLocations(transforms)
        val locations = mockk<Locations>(relaxed = true) {
            every { this@mockk.servant } returns servant
            every { emptyEnhanceRegion } returns Region(0, 0, 100, 100)
        }
        val patterns = mutableMapOf<Pair<Images, GameServer?>, Pattern>()
        val images = mockk<IImageLoader> {
            every { get(any(), any()) } answers {
                patterns.getOrPut(firstArg<Images>() to secondArg<GameServer?>()) { mockk() }
            }
        }
        val buttonPattern = images[button, templateServer]
        val onPattern = images[Images.StateON]
        val api = mockk<IFgoAutomataApi>(relaxed = true) {
            every { prefs.gameServer } returns server
            every { this@mockk.locations } returns locations
            every { this@mockk.images } returns images
            every { useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { any<Region>().contains(any<Collection<Pattern>>()) } answers {
                val region = firstArg<Region>()
                val candidates = secondArg<Collection<Pattern>>()
                (region == servant.emberConfirmationDialogRegion && buttonPattern in candidates) ||
                    (region == servant.autoFillStateRegion && onPattern in candidates)
            }
            // End after the dialog has been accepted and enhancement has been requested.
            every { locations.enhancementClick.click(any()) } throws ScriptAbortException()
            // A missed detector must fail the test instead of running the script forever.
            every { locations.enhancementSkipRapidClick.click(any()) } throws AssertionError("Dialog was not recognized")
        }
        val script = AutoServantLevel(mockk(relaxed = true), ExitManager(), api)

        val exit = assertFailsWith<AutoServantLevel.ExitException> { script.script() }
        assertThat(exit.reason).isEqualTo(AutoServantLevel.ExitReason.Abort)
        with(api) {
            verify(exactly = 1) { servant.emberConfirmationDialogRegion.click(1) }
            verify(exactly = 1) { locations.enhancementClick.click(1) }
            verify(exactly = 0) { servant.autoFillStateRegion.click(any()) }
            verify(exactly = 0) { locations.enhancementSkipRapidClick.click(any()) }
        }
    }
}
