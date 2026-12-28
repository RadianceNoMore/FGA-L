package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.locations.GiftBoxLocations
import io.github.lib_automata.Swiper
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

class GiftBoxFilter @Inject constructor(
    api: IFgoAutomataApi,
    private val swipe: Swiper,
    private val gift: GiftBoxLocations
) : IFgoAutomataApi by api {
    /** Configure EXP only, with silver/gold rarities, and verify each control before applying. */
    fun apply(): Boolean {
        gift.filterButton.click()
        if (!gift.filterFrame.exists(images[Images.GiftBoxFilterFrame], timeout = 3.seconds)) return false
        gift.filterDefault.click()
        repeat(2) { swipe(gift.filterSwipeTop, gift.filterSwipeBottom) }
        1.seconds.wait()
        if (gift.filterCategoryStates.any { it.isWhite() }) return false
        gift.filterExp.click()
        1.seconds.wait()
        if (!categoriesVerified()) return false

        repeat(2) { swipe(gift.filterSwipeBottom, gift.filterSwipeTop) }
        1.seconds.wait()
        if (gift.filterRarityStates.any { it.isWhite() }) return false
        gift.filterFourStar.click()
        gift.filterThreeStar.click()
        1.seconds.wait()
        if (!raritiesVerified()) return false
        gift.filterOk.click()
        return gift.filterFrame.waitVanish(images[Images.GiftBoxFilterFrame], timeout = 3.seconds)
    }

    private fun categoriesVerified() = useSameSnapIn {
        gift.filterCategoryStates.map { it.isWhite() } == List(15) { it == 1 }
    }

    private fun raritiesVerified() = useSameSnapIn {
        gift.filterRarityStates.map { it.isWhite() } == listOf(false, true, true, false, false)
    }
}
