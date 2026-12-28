package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.entrypoints.AutoLottery
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.GiftBoxLocations
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.Locations
import io.github.fate_grand_automata.scripts.locations.LotteryLocations
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Match
import io.github.lib_automata.Location
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.ScriptAbortException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertFailsWith

class AutoLotteryTest {
    private val transforms = mockk<IScriptAreaTransforms>(relaxed = true) {
        every { gameServer } returns GameServer.Jp.Original
        every { any<Region>().xFromCenter() } answers { firstArg() }
        every { any<Location>().xFromCenter() } answers { firstArg() }
    }
    private val lottery = LotteryLocations(transforms)
    private val gifts = GiftBoxLocations(transforms)
    private val locations = mockk<Locations>(relaxed = true) {
        every { this@mockk.lottery } returns this@AutoLotteryTest.lottery
    }
    private val patterns = mutableMapOf<Images, Pattern>()
    private val images = mockk<IImageLoader> {
        every { get(any(), any()) } answers { patterns.getOrPut(firstArg()) { mockk() } }
    }
    private val giftBox = mockk<AutoGiftBox>()
    private val retry = mockk<ConnectionRetry>(relaxed = true)
    private var screen = "warning"
    private val button = Region(100, 100, 200, 50)
    private val api = mockk<IFgoAutomataApi>(relaxed = true) {
        every { this@mockk.locations } returns this@AutoLotteryTest.locations
        every { this@mockk.images } returns this@AutoLotteryTest.images
        every { prefs.receiveEmbersWhenGiftBoxFull } returns true
        every { prefs.lotteryClickCount } returns 20
        every { useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
        every { lottery.fullPresentBoxRegion.find(any<Collection<Pattern>>(), any()) } answers {
            // Only the new translated template matches this warning.
            if (screen == "warning" && images[Images.PresentBoxFullTranslated] in secondArg<Collection<Pattern>>()) {
                Match(button, 1.0)
            } else null
        }
        every { button.click(any()) } answers { screen = "gifts" }
        every { gifts.close.click(any()) } answers { screen = "lottery" }
        every { lottery.spinClick.click(any()) } throws ScriptAbortException()
    }

    private fun script() = AutoLottery(ExitManager(), api, giftBox, retry, gifts)

    @Test
    fun persistentSingleRollButtonStopsWhenCurrencyIsExhausted() {
        screen = "lottery"
        with(api) {
            every { lottery.doneRegion.exists(images[Images.LotteryBoxFinished], any(), any()) } returns true
            every { lottery.doneRegion.waitVanish(images[Images.LotteryBoxFinished], any(), any()) } returns false
            every { lottery.spinClick.click(any()) } returns Unit
        }
        val exit = assertFailsWith<AutoLottery.ExitException> { script().script() }
        assertThat(exit.reason).isEqualTo(AutoLottery.ExitReason.RanOutOfCurrency)
        verify(exactly = 0) { giftBox.collect() }
    }

    @Test
    fun translatedWarningCollectsAndReturnsToLottery() {
        every { giftBox.presentCount() } answers { if (screen == "gifts") 392 else null }
        every { giftBox.collect() } returns AutoGiftBox.CollectionResult(10, 100)
        assertFailsWith<ScriptAbortException> { script().script() }
        assertThat(screen).isEqualTo("lottery")
        with(api) {
            verify(exactly = 1) { gifts.close.click(1) }
            verify(exactly = 1) { lottery.spinClick.click(20) }
        }
    }

    @Test
    fun noEligibleEmbersStopsInPresentBox() {
        every { giftBox.presentCount() } returns 392
        every { giftBox.collect() } returns AutoGiftBox.CollectionResult()
        val exit = assertFailsWith<AutoGiftBox.ExitException> { script().script() }
        assertThat(exit.reason).isEqualTo(AutoGiftBox.ExitReason.NoEmbersFound)
        with(api) { verify(exactly = 0) { gifts.close.click(any()) } }
    }

    @Test
    fun disabledReceiveStopsWithoutOpeningPresentBox() {
        every { api.prefs.receiveEmbersWhenGiftBoxFull } returns false
        val exit = assertFailsWith<AutoLottery.ExitException> { script().script() }
        assertThat(exit.reason).isEqualTo(AutoLottery.ExitReason.PresentBoxFull)
        with(api) { verify(exactly = 0) { button.click(any()) } }
    }

    @Test
    fun failedClaimDoesNotReturnToLottery() {
        every { giftBox.presentCount() } returns 392
        every { giftBox.collect() } throws AutoGiftBox.ExitException(AutoGiftBox.ExitReason.CannotVerifyReceipt)
        assertFailsWith<AutoGiftBox.ExitException> { script().script() }
        with(api) { verify(exactly = 0) { gifts.close.click(any()) } }
    }
}
