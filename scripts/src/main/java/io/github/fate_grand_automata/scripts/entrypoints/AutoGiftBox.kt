package io.github.fate_grand_automata.scripts.entrypoints

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.locations.GiftBoxLocations
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.fate_grand_automata.scripts.modules.GiftBoxFilter
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Region
import io.github.lib_automata.OcrMode
import io.github.lib_automata.Swiper
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@ScriptScope
class AutoGiftBox @Inject constructor(
    exitManager: ExitManager,
    api: IFgoAutomataApi,
    private val swipe: Swiper,
    private val connectionRetry: ConnectionRetry,
    private val giftLocations: GiftBoxLocations,
    private val filter: GiftBoxFilter
) : EntryPoint(exitManager), IFgoAutomataApi by api {
    sealed class ExitReason {
        object NoEmbersFound : ExitReason()
        object CannotVerifyReceipt : ExitReason()
        object FilterFailed : ExitReason()
        object SelectionNotEmpty : ExitReason()
        object SelectionFailed : ExitReason()
        object UnclearEmber : ExitReason()
        object ScanLimitReached : ExitReason()
        class CannotSelectAnyMore(val pickedStacks: Int, val pickedGoldEmbers: Int) : ExitReason()
    }

    class ExitException(val reason: ExitReason) : Exception()

    data class CollectionResult(val pickedStacks: Int = 0, val pickedGoldEmbers: Int = 0)

    companion object {
        const val maxClickCount = 99
        const val maxNullStreak = 3
        private const val maxPages = 450
        private val scrollSettleTime = 250.milliseconds
        private val selectionPollInterval = 250.milliseconds
    }

    override fun script(): Nothing {
        val result = collect()
        throw ExitException(
            if (result.pickedStacks == 0) ExitReason.NoEmbersFound else
                ExitReason.CannotSelectAnyMore(result.pickedStacks, result.pickedGoldEmbers)
        )
    }

    /** Returns only verified receipts, allowing lottery to resume after making room. */
    fun collect(): CollectionResult {
        // Never receive a selection left by the user or an interrupted earlier run.
        if (parseCounter(giftLocations.selectedCount.detectText(true)) != 0) {
            throw ExitException(ExitReason.SelectionNotEmpty)
        }
        if (!filter.apply()) throw ExitException(ExitReason.FilterFailed)
        var selected = CollectionResult()
        var xpOffsetX: Int? = null
        var emptyPagesAtEnd = 0
        var aroundEnd = false
        // A fixed number of swipes can leave newer gifts above the starting viewport.
        var atTop = false
        for (attempt in 1..maxPages) {
            if (images[Images.GiftBoxScrollTop] in giftLocations.scrollTop) {
                atTop = true
                break
            }
            swipe(giftLocations.scanSwipeEnd, giftLocations.scanSwipeStart)
            scrollSettleTime.wait()
        }
        if (!atTop) throw ExitException(ExitReason.ScanLimitReached)

        repeat(maxPages) {
            if (connectionRetry.needsToRetry()) connectionRetry.retry()
            aroundEnd = aroundEnd || images[Images.GiftBoxScrollEnd] in giftLocations.scrollBottom
            if (xpOffsetX == null) {
                xpOffsetX = locations.scriptArea.find(
                    listOf(images[Images.GoldXP], images[Images.SilverXP], images[Images.Gold5StarXP])
                )?.region?.center?.x
            }

            val picked = xpOffsetX?.let { offset ->
                val picked = pickGifts(
                    giftLocations.checks(offset),
                    maxClickCount - selected.pickedStacks,
                    prefs.maxGoldEmberTotalCount - selected.pickedGoldEmbers
                )
                selected = CollectionResult(
                    selected.pickedStacks + picked.pickedStacks,
                    selected.pickedGoldEmbers + picked.pickedGoldEmbers
                )
                picked
            } ?: CollectionResult()
            if (aroundEnd) emptyPagesAtEnd = if (picked.pickedStacks == 0) emptyPagesAtEnd + 1 else 0

            val limitReached = selected.pickedStacks >= maxClickCount ||
                selected.pickedGoldEmbers >= prefs.maxGoldEmberTotalCount
            if (limitReached || emptyPagesAtEnd >= maxNullStreak) {
                if (selected.pickedStacks > 0) receiveSelected(requireNotNull(xpOffsetX), selected.pickedStacks)
                return selected
            }

            swipe(giftLocations.scanSwipeStart, giftLocations.scanSwipeEnd)
            scrollSettleTime.wait()
        }

        // A truncated scan must not be reported as a complete visit.
        throw ExitException(ExitReason.ScanLimitReached)
    }

    fun presentCount(): Int? {
        return parseCounter(giftLocations.presentCount.detectText(true))
    }

    private fun receiveSelected(xpOffsetX: Int, selectedStacks: Int) {
        val before = presentCount() ?: throw ExitException(ExitReason.CannotVerifyReceipt)
        giftLocations.receiveSelected(xpOffsetX).click()
        repeat(10) {
            1.seconds.wait()
            if (connectionRetry.needsToRetry()) {
                connectionRetry.retry()
            } else {
                val after = presentCount()
                if (after != null && before - after == selectedStacks) return
            }
        }
        // Stop on full servant inventory, partial receipts, or unexpected dialogs.
        throw ExitException(ExitReason.CannotVerifyReceipt)
    }

    private fun pickGifts(checkRegion: Region, stackBudget: Int, goldBudget: Int): CollectionResult {
        var selectedGoldCards = 0
        val checks = checkRegion.findAll(images[Images.GiftBoxCheck]).sorted()
            .map { it.region }.filter { giftLocations.completeRow(it) }
        val picked = mutableListOf<Region>()
        for (check in checks) {
            if (picked.size >= stackBudget) break
            var ember = readEmber(check)
            for (retry in 1..2) {
                if (ember != null) break
                1.seconds.wait()
                ember = readEmber(check)
            }
            // The filter guarantees EXP, so an unrecognized complete row must be reviewed.
            val count = (ember ?: throw ExitException(ExitReason.UnclearEmber)).goldCount
            if (count != null) {
                if (count !in 1..prefs.maxGoldEmberStackSize || count > goldBudget - selectedGoldCards) continue
                selectedGoldCards += count
            }
            picked += check
        }
        // Gesture side effects happen after the cached screenshot has been inspected.
        if (picked.isEmpty()) return CollectionResult()
        val before = parseCounter(giftLocations.selectedCount.detectText(true))
            ?: throw ExitException(ExitReason.SelectionFailed)
        picked.forEach { it.click() }
        repeat(4) {
            if (parseCounter(giftLocations.selectedCount.detectText(true)) == before + picked.size) {
                return CollectionResult(picked.size, selectedGoldCards)
            }
            selectionPollInterval.wait()
        }
        throw ExitException(ExitReason.SelectionFailed)
    }

    private data class Ember(val goldCount: Int?)

    private fun readEmber(check: Region): Ember? {
        val (gold, silver) = useSameSnapIn {
            val icon = giftLocations.icon(check)
            (images[Images.GoldXP] in icon) to (images[Images.SilverXP] in icon)
        }
        if (gold) {
            if (prefs.maxGoldEmberStackSize == 0) return Ember(0)
            // The tiny outlined ×5 can read as "xs" at 720p; upscale the prepared text first.
            val count = parseNumericCount(giftLocations.numericCount(check).detectText(
                outlinedText = true,
                textScale = 3,
                mode = OcrMode.SingleLineDigits
            ))
                ?: parseGoldCount(giftLocations.tightCount(check).detectText(true, textScale = 3))
                ?: parseGoldCount(giftLocations.tightCount(check).detectText(true))
                ?: parseGoldCount(giftLocations.count(check).detectText(true))
                ?: parseGoldCount(giftLocations.tightCount(check).detectText(false))
            return count?.let { Ember(it) }
        }
        return if (silver) Ember(null) else null
    }

    internal fun parseCounter(text: String): Int? = Regex("""(\d+)\s*/\s*\d+""")
        .find(text.replace("O", "0"))?.groupValues?.get(1)?.toIntOrNull()

    internal fun parseNumericCount(text: String): Int? = text.trim().let {
        if (it.matches(Regex("""\d+"""))) it.toIntOrNull()?.takeIf { count -> count > 0 } else null
    }

    // Tesseract reads the outlined multiplication sign as « on the captured JP ×11 row.
    internal fun parseGoldCount(text: String): Int? = Regex("""[x×«]\s*(\d+)\s*[.,]?\s*$""").find(
        text.replace("%", "x").replace("S", "5").replace("O", "0").lowercase().trim()
    )?.groupValues?.get(1)?.toIntOrNull()
}
