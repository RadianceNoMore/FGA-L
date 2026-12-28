package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.GiftBoxLocations
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.fate_grand_automata.scripts.modules.GiftBoxFilter
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.OcrMode
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertFailsWith

class AutoGiftBoxTest {
    private val transforms = mockk<IScriptAreaTransforms>(relaxed = true) {
        every { gameServer } returns GameServer.Jp.Original
        every { any<Region>().xFromCenter() } answers { firstArg() }
    }
    private val gifts = GiftBoxLocations(transforms)
    private val patterns = mutableMapOf<Images, Pattern>()
    private val images = mockk<IImageLoader> {
        every { get(any(), any()) } answers { patterns.getOrPut(firstArg()) { mockk() } }
    }
    private val check = Region(1700, 500, 100, 100)
    private val countRegion = gifts.count(check)
    private var selected = false
    private var received = false
    private val filter = mockk<GiftBoxFilter> { every { apply() } returns true }
    private val api = mockk<IFgoAutomataApi>(relaxed = true) {
        every { this@mockk.images } returns this@AutoGiftBoxTest.images
        every { prefs.maxGoldEmberStackSize } returns 20
        every { prefs.maxGoldEmberTotalCount } returns 10
        every { locations.scriptArea.find(any<Collection<Pattern>>(), any()) } returns Match(Region(250, 400, 100, 100), 1.0)
        every { useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
        every { any<Region>().findAll(any(), any()) } answers {
            if (selected) emptyList() else listOf(Match(check, 1.0))
        }
        every { any<Region>().contains(any<Pattern>()) } answers {
            secondArg<Pattern>() == images[Images.GiftBoxScrollEnd] ||
                secondArg<Pattern>() == images[Images.GiftBoxScrollTop] ||
                secondArg<Pattern>() == images[Images.GoldXP]
        }
        every { countRegion.detectText(true) } returns "×10"
        every { gifts.presentCount.detectText(true) } answers { if (received) "391 / 400" else "392 / 400" }
        every { gifts.selectedCount.detectText(true) } answers { if (selected) "1 / 99" else "0 / 99" }
        every { check.click(any()) } answers { selected = true }
        every { gifts.receiveSelected(300).click(any()) } answers { received = true }
    }
    private fun script() = AutoGiftBox(ExitManager(), api, mockk(relaxed = true), mockk<ConnectionRetry>(relaxed = true), gifts, filter)

    @Test
    fun receiptRequiresPresentCountToFall() {
        assertThat(script().collect()).isEqualTo(AutoGiftBox.CollectionResult(1, 10))
        with(api) { verify(exactly = 1) { gifts.receiveSelected(300).click(1) } }
    }

    @Test
    fun stackExceedingRemainingGoldBudgetIsSkipped() {
        every { api.prefs.maxGoldEmberTotalCount } returns 9
        assertThat(script().collect()).isEqualTo(AutoGiftBox.CollectionResult())
        with(api) { verify(exactly = 0) { check.click(any()) } }
    }

    @Test
    fun largeStacksArePreserved() {
        every { api.prefs.maxGoldEmberStackSize } returns 1
        assertThat(script().collect()).isEqualTo(AutoGiftBox.CollectionResult())
        with(api) { verify(exactly = 0) { check.click(any()) } }
    }

    @Test
    fun unchangedCountStopsWithoutRepeatedReceiveClicks() {
        every { with(api) { gifts.presentCount.detectText(true) } } returns "392 / 400"
        val exit = assertFailsWith<AutoGiftBox.ExitException> { script().collect() }
        assertThat(exit.reason).isEqualTo(AutoGiftBox.ExitReason.CannotVerifyReceipt)
        with(api) { verify(exactly = 1) { gifts.receiveSelected(300).click(1) } }
    }

    @Test
    fun filterMustSucceedBeforeSelectingAnything() {
        every { filter.apply() } returns false
        val exit = assertFailsWith<AutoGiftBox.ExitException> { script().collect() }
        assertThat(exit.reason).isEqualTo(AutoGiftBox.ExitReason.FilterFailed)
        with(api) { verify(exactly = 0) { any<Region>().findAll(any(), any()) } }
    }

    @Test
    fun existingSelectionIsNeverClaimed() {
        every { with(api) { gifts.selectedCount.detectText(true) } } returns "1 / 99"
        val exit = assertFailsWith<AutoGiftBox.ExitException> { script().collect() }
        assertThat(exit.reason).isEqualTo(AutoGiftBox.ExitReason.SelectionNotEmpty)
        verify(exactly = 0) { filter.apply() }
    }

    @Test
    fun unreadableCompleteRowIsNotSilentlySkipped() {
        every { with(api) { countRegion.detectText(true) } } returns "unreadable"
        val exit = assertFailsWith<AutoGiftBox.ExitException> { script().collect() }
        assertThat(exit.reason).isEqualTo(AutoGiftBox.ExitReason.UnclearEmber)
        with(api) {
            verify(exactly = 3) { countRegion.detectText(true) }
            verify(exactly = 0) { check.click(any()) }
            verify(exactly = 0) { gifts.receiveSelected(300).click(any()) }
        }
    }

    @Test
    fun clippedRowIsRevisitedAfterScrollingInsteadOfReadingCutOffText() {
        every { with(api) { any<Region>().findAll(any(), any()) } } returns listOf(Match(Region(1700, 360, 100, 100), 1.0))
        assertThat(script().collect()).isEqualTo(AutoGiftBox.CollectionResult())
        with(api) { verify(exactly = 0) { countRegion.detectText(any()) } }
    }

    @Test
    fun countParserAcceptsWhitespaceAndMultiplicationSign() {
        assertThat(script().parseGoldCount("×\n10")).isEqualTo(10)
        assertThat(script().parseGoldCount("x 9.")).isEqualTo(9)
        assertThat(script().parseGoldCount("x12 other 3")).isEqualTo(null)
    }

    @Test
    fun capturedJpElevenOcrPrefixDoesNotStopCollection() {
        // Real Tesseract output from unreadable-ember-stop.png, second complete row.
        every { with(api) { countRegion.detectText(true) } } returns "«11"
        every { api.prefs.maxGoldEmberTotalCount } returns 11
        assertThat(script().collect()).isEqualTo(AutoGiftBox.CollectionResult(1, 11))
    }

    @Test
    fun recognizedElevenStillHonorsStackLimitAndDoesNotGuessCorruptDigits() {
        every { with(api) { countRegion.detectText(true) } } returns "«11"
        every { api.prefs.maxGoldEmberStackSize } returns 10
        assertThat(script().collect()).isEqualTo(AutoGiftBox.CollectionResult())
        assertThat(script().parseGoldCount("x1a")).isEqualTo(null)
    }

    @Test
    fun capturedFiveUsesUpscaledTextInsteadOfStoppingOnLowercaseXs() {
        val tight = gifts.tightCount(check)
        // Captured ×5 reads as "xs" normally and "x5" after 3x enlargement.
        every { with(api) { tight.detectText(true, 3) } } returns "x5"
        every { with(api) { tight.detectText(true) } } returns "xs"
        every { api.prefs.maxGoldEmberTotalCount } returns 5
        assertThat(script().collect()).isEqualTo(AutoGiftBox.CollectionResult(1, 5))
        with(api) { verify(exactly = 0) { countRegion.detectText(true) } }
    }

    @Test
    fun capturedOneUsesDigitsOnlyCropInsteadOfGeneralOcrXq() {
        val digits = gifts.numericCount(check)
        val tight = gifts.tightCount(check)
        every { with(api) { digits.detectText(true, 3, OcrMode.SingleLineDigits) } } returns "1"
        every { with(api) { tight.detectText(true, 3) } } returns "xq"
        every { api.prefs.maxGoldEmberTotalCount } returns 1
        assertThat(script().collect()).isEqualTo(AutoGiftBox.CollectionResult(1, 1))
        with(api) { verify(exactly = 0) { tight.detectText(true, 3) } }
    }

    @Test
    fun digitsOnlyParserRejectsLettersAndZero() {
        assertThat(script().parseNumericCount(" 11\n")).isEqualTo(11)
        assertThat(script().parseNumericCount("1")).isEqualTo(1)
        assertThat(script().parseNumericCount("0")).isEqualTo(null)
        assertThat(script().parseNumericCount("xq")).isEqualTo(null)
        assertThat(script().parseNumericCount("1 2")).isEqualTo(null)
    }

    @Test
    fun missedCheckboxTapStopsBeforeReceiving() {
        every { with(api) { check.click(any()) } } answers { }
        val exit = assertFailsWith<AutoGiftBox.ExitException> { script().collect() }
        assertThat(exit.reason).isEqualTo(AutoGiftBox.ExitReason.SelectionFailed)
        with(api) { verify(exactly = 0) { gifts.receiveSelected(300).click(any()) } }
    }
}
