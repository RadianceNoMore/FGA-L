package io.github.fate_grand_automata.scripts.entrypoints

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.GiftBoxLocations
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/**
 * Continually opens lottery boxes until either the present box is full or there is no currency left.
 */
@ScriptScope
class AutoLottery @Inject constructor(
    exitManager: ExitManager,
    api: IFgoAutomataApi,
    private val giftBox: AutoGiftBox,
    private val connectionRetry: ConnectionRetry,
    private val giftLocations: GiftBoxLocations
) : EntryPoint(exitManager), IFgoAutomataApi by api {
    sealed class ExitReason {
        object RanOutOfCurrency : ExitReason()
        object PresentBoxFull : ExitReason()
        object NavigationFailed : ExitReason()
    }

    class ExitException(val reason: ExitReason) : Exception()

    private fun spin() {
        // Don't increase this too much or you'll regret when you're not able to stop the script
        // And your phone won't let you press anything
        locations.lottery.spinClick.click(prefs.lotteryClickCount.coerceIn(10, 20))
    }

    private fun fullPresentBoxButton() = locations.lottery.fullPresentBoxRegion.find(
        listOf(
            images[Images.PresentBoxFull],
            images[Images.PresentBoxFull, GameServers.default],
            images[Images.PresentBoxFullTranslated]
        )
    )

    private fun presentBoxFull() {
        if (!prefs.receiveEmbersWhenGiftBoxFull) throw ExitException(ExitReason.PresentBoxFull)
        val button = fullPresentBoxButton() ?: throw ExitException(ExitReason.NavigationFailed)
        button.region.click()
        var opened = false
        for (attempt in 1..10) {
            1.seconds.wait()
            if (connectionRetry.needsToRetry()) connectionRetry.retry()
            if (giftBox.presentCount() != null) {
                opened = true
                break
            }
        }
        if (!opened) throw ExitException(ExitReason.NavigationFailed)

        val received = giftBox.collect()
        if (received.pickedStacks == 0) throw AutoGiftBox.ExitException(AutoGiftBox.ExitReason.NoEmbersFound)
        giftLocations.close.click()
        3.seconds.wait()
        if (giftBox.presentCount() != null) throw ExitException(ExitReason.NavigationFailed)
    }

    private fun isTransition() = images[Images.LotteryTransition] in locations.lottery.transitionRegion


    private fun isLotteryDone() = locations.lottery.doneRegion.exists(
        images[Images.LotteryBoxFinished],
        similarity = 0.85
    )

    private fun confirmIfLotteryDone() {
        run verify@{
            repeat(2) {
                if (connectionRetry.needsToRetry()) {
                    connectionRetry.retry()
                }
                spin()
                val falseDetection = locations.lottery.doneRegion.waitVanish(
                    images[Images.LotteryBoxFinished],
                    timeout = 5.seconds,
                    similarity = 0.85
                )
                if (falseDetection) {
                    return@verify
                }
            }
            val exist = isLotteryDone()
            if (exist) {
                throw ExitException(ExitReason.RanOutOfCurrency)
            }
        }
    }

    override fun script(): Nothing {
        val screens: Map<() -> Boolean, () -> Unit> = mapOf(
            { connectionRetry.needsToRetry() } to { connectionRetry.retry() },
            { fullPresentBoxButton() != null } to { presentBoxFull() },
            { isLotteryDone() } to { confirmIfLotteryDone() },
            { isTransition() } to { locations.lottery.transitionRegion.click() }
        )

        while (true) {
            val actor = useSameSnapIn {
                screens
                    .asSequence()
                    .filter { (validator, _) -> validator() }
                    .map { (_, actor) -> actor }
                    .firstOrNull()
            } ?: { spin() }

            actor.invoke()
        }
    }
}
