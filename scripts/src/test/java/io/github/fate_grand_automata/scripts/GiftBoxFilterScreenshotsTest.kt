package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.locations.GiftBoxLocations
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/** Verify the actual 1440p sample regions against independently captured 720p MuMu screens. */
class GiftBoxFilterScreenshotsTest {
    private val transforms = mockk<IScriptAreaTransforms> {
        every { any<Region>().xFromCenter() } answers { firstArg<Region>() + Location(1280, 0) }
        every { any<Location>().xFromCenter() } answers { firstArg<Location>() + Location(1280, 0) }
    }
    private val gifts = GiftBoxLocations(transforms)

    private fun whiteStates(name: String, regions: List<Region>): List<Boolean> {
        val screenshot = ImageIO.read(File("../docs/reference-images/Jp/lottery/$name.png"))
        return regions.map { region ->
            val scaled = region * 0.5
            (scaled.y until scaled.bottom).all { y ->
                (scaled.x until scaled.right).all { x ->
                    val pixel = screenshot.getRGB(x, y)
                    val r = pixel shr 16 and 255
                    val g = pixel shr 8 and 255
                    val b = pixel and 255
                    0.299 * r + 0.587 * g + 0.114 * b >= 200
                }
            }
        }
    }

    @Test
    fun defaultClearsEveryCategory() {
        assertThat(whiteStates("filter-cleared-top", gifts.filterCategoryStates)).isEqualTo(List(15) { false })
    }

    @Test
    fun expIsTheOnlySelectedCategory() {
        assertThat(whiteStates("filter-exp-top", gifts.filterCategoryStates)).isEqualTo(List(15) { it == 1 })
    }

    @Test
    fun defaultClearsEveryRarity() {
        assertThat(whiteStates("filter-cleared-bottom", gifts.filterRarityStates)).isEqualTo(List(5) { false })
    }

    @Test
    fun threeAndFourAreSelectedAndFiveIsExcluded() {
        assertThat(whiteStates("filter-exp-three-four-bottom", gifts.filterRarityStates))
            .isEqualTo(listOf(false, true, true, false, false))
    }
}
