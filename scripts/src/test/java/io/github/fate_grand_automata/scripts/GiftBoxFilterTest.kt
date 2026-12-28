package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.github.fate_grand_automata.scripts.locations.GiftBoxLocations
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.modules.GiftBoxFilter
import io.github.lib_automata.Location
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlin.test.Test

class GiftBoxFilterTest {
    private val transforms = mockk<IScriptAreaTransforms> {
        every { any<Region>().xFromCenter() } answers { firstArg() }
        every { any<Location>().xFromCenter() } answers { firstArg() }
    }
    private val gifts = GiftBoxLocations(transforms)
    private var stage = "opened"
    private var expTapWorks = true
    private val pattern = mockk<Pattern>()
    private val api = mockk<IFgoAutomataApi>(relaxed = true) {
        every { images[any(), any()] } returns pattern
        every { useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
        every { gifts.filterFrame.exists(any(), any(), any()) } returns true
        every { gifts.filterFrame.waitVanish(any(), any(), any()) } returns true
        every { gifts.filterDefault.click(any()) } answers { stage = "cleared" }
        every { gifts.filterExp.click(any()) } answers { if (expTapWorks) stage = "exp" }
        every { gifts.filterFourStar.click(any()) } answers { stage = "four" }
        every { gifts.filterThreeStar.click(any()) } answers { stage = "three" }
        every { any<Region>().isWhite() } answers {
            val region = firstArg<Region>()
            when (region) {
                gifts.filterCategoryStates[1] -> stage in listOf("exp", "four", "three")
                gifts.filterRarityStates[1] -> stage in listOf("four", "three")
                gifts.filterRarityStates[2] -> stage == "three"
                else -> false
            }
        }
    }
    private fun filter() = GiftBoxFilter(api, mockk(relaxed = true), gifts)

    @Test
    fun clearsOldFiltersAndVerifiesExpThreeAndFourBeforeApplying() {
        assertThat(filter().apply()).isTrue()
        with(api) {
            verifyOrder {
                gifts.filterDefault.click(1)
                gifts.filterExp.click(1)
                gifts.filterFourStar.click(1)
                gifts.filterThreeStar.click(1)
                gifts.filterOk.click(1)
            }
        }
    }

    @Test
    fun failedExpToggleDoesNotApplyUnfilteredInbox() {
        expTapWorks = false
        assertThat(filter().apply()).isFalse()
        with(api) { verify(exactly = 0) { gifts.filterOk.click(any()) } }
    }

    @Test
    fun unexpectedDialogStopsBeforeChangingFilters() {
        every { with(api) { gifts.filterFrame.exists(any(), any(), any()) } } returns false
        assertThat(filter().apply()).isFalse()
        with(api) { verify(exactly = 0) { gifts.filterDefault.click(any()) } }
    }
}
