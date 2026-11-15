package io.github.fate_grand_automata.scripts.entrypoints

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Highlighter
import io.github.lib_automata.ScriptAbortException
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/*
 * The greyed out auto select button is a dimmed copy of the enabled one, and template matching
 * normalizes brightness away, so each state scores around 0.82 against the other one's image.
 * At the default similarity either image matches either state.
 */
private const val autoSelectSimilarity = 0.85


@ScriptScope
class AutoServantLevel @Inject constructor(
    private val connectionRetry: ConnectionRetry,
    exitManager: ExitManager,
    api: IFgoAutomataApi
) : EntryPoint(exitManager), IFgoAutomataApi by api {

    /**
     * This is the reason why the script exited.
     */
    sealed class ExitReason {
        /**
         * The script exited because it has no servants selected.
         */

        data object NoServantSelected : ExitReason()

        /**
         * The script exited because it ran out of embers or QP.
         * Just combine the two reasons into one to save logic.
         */

        data object NoEmbersOrQPLeft : ExitReason()

        /**
         * The script exited because the user aborted the script.
         */
        data object Abort : ExitReason()

        /**
         * The script exited because it encountered an unexpected exception.
         */

        class Unexpected(val exception: Exception) : ExitReason()

        /**
         * The script exited because it reached the max level.
         */

        data object MaxLevelAchieved : ExitReason()

        /**
         * The script exited because it was redirected to the ascension menu.
         * If the user didn't enabled the option to perform ascension, the script will exit.
         */
        data object RedirectAscension : ExitReason()

        /**
         * The script exited because it was redirected to the ascension menu.
         * While the user enabled the option to perform ascension, it was unable to do so.
         */

        data object UnableToPerformAscension : ExitReason()

        /**
         * The script exited because it was redirected to the grail menu.
         */
        data object RedirectGrail : ExitReason()

        data class AscensionLimitReached(val count: Int) : ExitReason()
        data object UnableToPerformPalingenesis : ExitReason()
        data object ReturnToLevelFailed : ExitReason()
    }

    class ServantUpgradeException(val reason: ExitReason) : Exception()

    class ExitException(val reason: ExitReason) : Exception()


    override fun script(): Nothing {
        try {
            loop()
        } catch (e: ServantUpgradeException) {
            throw ExitException(e.reason)
        } catch (e: ScriptAbortException) {
            throw ExitException(ExitReason.Abort)
        } catch (e: Exception) {
            val reason = ExitReason.Unexpected(e)
            throw ExitException(reason = reason)
        }
    }

    /** Set by the launcher for this run; null keeps leveling without an upgrade limit. */
    var ascensionLimit: Int? = null
        set(value) {
            require(value == null || value > 0)
            field = value
        }

    var shouldPerformGrail = false

    private enum class Upgrade { Ascension, Palingenesis }
    private var upgrade: Upgrade? = null
    private var upgradeConfirmed = false
    private var returningToLevel = false
    private var completedAscensions = 0

    /**
     * On the servers with the reworked enhancement screen, the ember selection dialog can auto
     * fill the embers, which makes the enhancement faster. This tracks whether that toggle is
     * currently ON.
     */
    private var stateAutoFill = false

    /**
     * On the servers with the reworked enhancement screen, leveling up a servant refunds the
     * extra embers/QP that went unused, which shows another prompt on top of the one for
     * running out of embers/QP.
     */
    private var isRefundWindowClicked = false

    /**
     * Whether the server's enhancement screen has the auto fill toggle. On those servers an
     * enhancement is followed by the ember/QP refund prompt.
     */
    private val hasAutoFillEnhancement
        get() = when (prefs.gameServer) {
            is GameServer.Tw -> false
            else -> true
        }

    private fun loop(): Nothing {
        if (isServantEmpty()) {
            throw ServantUpgradeException(ExitReason.NoServantSelected)
        }

        val screens: Map<() -> Boolean, () -> Unit> = mapOf(
            { connectionRetry.needsToRetry() } to { connectionRetry.retry() },
            { returningToLevel } to { handleReturnToEnhancementMenu() },
            { upgrade == null && isMaxLevel() } to { checkMaxLevelRedirectOrExit() },
            { isAutoSelectMinimumEmberForLowQP(prefs.gameServer) } to { performMinimumEmberForLowQPEnhancement() },
            { isEmberSelectionDialogVisible() } to { performEnhancement() },
            { isTemporaryServant() } to { locations.tempServantEnhancementLocation.click() },
            { isEmptyEmberOrQPDialogVisible() } to {
                handlePromptDialog()
            },
            { isFinalConfirmDialogVisible(prefs.gameServer) } to { confirmEnhancement() },
            { isInAscensionMenu() || (shouldPerformGrail && isInGrailMenu()) } to { handlePerformedUpgrade() },
            { isAutoSelectVisible() } to { performAutoSelect() },
            { isAutoSelectOff() } to { throw ServantUpgradeException(ExitReason.MaxLevelAchieved) },
        )

        while (true) {
            val actor = useSameSnapIn {
                screens
                    .asSequence()
                    .filter { (validator, _) -> validator() }
                    .map { (_, actor) -> actor }
                    .firstOrNull()
            } ?: { locations.enhancementSkipRapidClick.click(5) }
            actor.invoke()

            0.5.seconds.wait()
        }
    }

    /**
     * This function will check if the max level is achieved.
     *
     * If it is, it will check if the user enabled the option to redirect to the ascension menu or grail menu.
     *
     * If the user enabled the option to redirect to the ascension menu,
     * it will wait until the ascension menu is visible.
     *
     * If the user enabled the option to redirect to the grail menu, it will wait until the grail menu is visible.
     *
     * If the user didn't enabled any of the options, it will exit the script.
     */
    private fun checkMaxLevelRedirectOrExit() {
        // reset of isRefundWindowClicked state
        isRefundWindowClicked = false

        if (prefs.platformPrefs.debugMode) {
            // wait for debug rectangles to disappear
            (Highlighter.DEFAULT_DURATION + 0.1.seconds).wait()
        }
        var ascensionRedirect = false
        var grailRedirect = false
        useSameSnapIn {
            ascensionRedirect = prefs.servant.shouldRedirectAscension && isRedirectAscensionVisible()
            grailRedirect = prefs.servant.shouldRedirectGrail && isRedirectGrailVisible()
        }
        when {
            ascensionRedirect -> {
                while (true) {
                    locations.servant.servantRedirectCheckRegion(prefs.gameServer).click()
                    val isVisible = waitUntilAscensionVisible()
                    if (isVisible) {
                        break
                    }
                }
                if (!prefs.servant.shouldPerformAscension) {
                    throw ServantUpgradeException(ExitReason.RedirectAscension)
                }
                upgrade = Upgrade.Ascension
            }

            grailRedirect -> {
                while (true) {
                    locations.servant.servantRedirectCheckRegion(prefs.gameServer).click()
                    val isVisible = waitUntilGrailVisible()
                    if (isVisible) {
                        break
                    }
                }
                if (!shouldPerformGrail) {
                    throw ServantUpgradeException(ExitReason.RedirectGrail)
                }
                upgrade = Upgrade.Palingenesis
            }

            else -> {
                throw ServantUpgradeException(ExitReason.MaxLevelAchieved)
            }
        }
    }

    /**
     * Perform an Ascension or Palingenesis, then return to leveling after it finishes.
     *
     * @see isReturnToLevel
     */
    private fun handlePerformedUpgrade() {
        if (isReturnToLevel()) {
            returningToLevel = true
            handleReturnToEnhancementMenu()
            return
        }
        if (upgrade == null) {
            upgrade = if (isInGrailMenu()) Upgrade.Palingenesis else Upgrade.Ascension
        }

        // A confirmed upgrade is still animating. Never submit another one while waiting
        // for its return-to-level button to become available.
        if (upgradeConfirmed) {
            locations.enhancementSkipRapidClick.click(5)
            return
        }

        var confirmationVisible = false
        val retry = 5

        run ascension@{
            repeat(retry) {
                locations.enhancementClick.click()
                confirmationVisible = waitForEnhancementConfirmation()

                if (confirmationVisible) {
                    return@ascension
                }
                if (connectionRetry.needsToRetry()) {
                    connectionRetry.retry()
                    0.5.seconds.wait()
                }
            }
        }

        if (!confirmationVisible) {
            val reason = if (upgrade == Upgrade.Palingenesis)
                ExitReason.UnableToPerformPalingenesis else ExitReason.UnableToPerformAscension
            throw ServantUpgradeException(reason)
        }
    }

    /**
     * This function will check if the script is in the ascension menu.
     */
    private fun isInAscensionMenu() = imagePatterns(Images.ServantAscensionBanner) in
            locations.enhancementBannerRegion

    private fun isInGrailMenu() = imagePatterns(Images.ServantGrailBanner) in
            locations.enhancementBannerRegion

    /**
     * This function will handle the return to enhancement menu.
     * It will also wait until the servant menu is visible to ensure that the script is in the right menu.
     *
     * @see waitUntilServantMenuVisible
     */
    private fun handleReturnToEnhancementMenu() {
        repeat(5) {
            locations.servant.returnToServantMenuFromAscensionLocation.click()
            0.5.seconds.wait()
            if (waitUntilServantMenuVisible()) {
                if (upgradeConfirmed) ++completedAscensions
                upgrade = null
                upgradeConfirmed = false
                returningToLevel = false
                isRefundWindowClicked = false
                if (ascensionLimit?.let { completedAscensions >= it } == true) {
                    throw ServantUpgradeException(ExitReason.AscensionLimitReached(completedAscensions))
                }
                return
            }
            if (connectionRetry.needsToRetry()) connectionRetry.retry()
        }
        throw ServantUpgradeException(ExitReason.ReturnToLevelFailed)
    }

    /**
     * This function will perform the auto select.
     * This will start the script to get the ember to enhance the servant.
     *
     * @see isAutoSelectVisible
     */
    private fun performAutoSelect() {
        if (stateAutoFill) {
            locations.enhancementClick.click()
            0.5.seconds.wait()
            if (!waitForEnhancementConfirmation()) {
                throw ServantUpgradeException(ExitReason.NoEmbersOrQPLeft)
            }
            return
        }
        else {
            locations.servant.servantAutoSelectRegion.click()
        }
    }

    /**
     * This function will attempt to enable the auto fill feature if it is available.
     * It checks if the feature is already ON, and if not, it tries to click the toggle.
     *
     * @see stateAutoFill
     */
    private fun tryEnableAutoFill() {
        if (!hasAutoFillEnhancement) return

        stateAutoFill = imagePatterns(Images.StateON) in locations.servant.autoFillStateRegion

        run retry@{
            repeat(2) {
                if (stateAutoFill) return@retry
                locations.servant.autoFillStateRegion.click()
                0.5.seconds.wait()
                stateAutoFill = imagePatterns(Images.StateON) in locations.servant.autoFillStateRegion
            }
        }
    }

    /**
     * This function will perform the enhancement.
     * This is the function that will be called when the ember selection dialog is visible.
     *
     * If the "isEmptyEmberOrQPDialogVisible" is true after the initial click.
     * It won't be able to detect it immediately as the enhancement click is still needed to be clicked.
     *
     * @see isEmberSelectionDialogVisible
     * @see isEmptyEmberOrQPDialogVisible
     */
    private fun performEnhancement() {
        tryEnableAutoFill()
        locations.servant.emberConfirmationDialogRegion.click()
        1.seconds.wait()
        locations.enhancementClick.click()
        0.5.seconds.wait()
    }



    /**
     * This function will confirm the enhancement.
     * This is the function that will be called when the final confirmation dialog is visible.
     *
     * @see isFinalConfirmDialogVisible
     */
    private fun confirmEnhancement() {
        locations.servant.finalConfirmRegion.click()
        if (upgrade != null) upgradeConfirmed = true
        1.0.seconds.wait()

    }

    /**
     * This function will perform the minimum ember for low QP enhancement.
     * This happens if you got low qp and the script will try to use the minimum ember to enhance.
     */
    private fun performMinimumEmberForLowQPEnhancement() {
        locations.servant.autoSelectMinEmberLowQPLocation.click()
        1.0.seconds.wait()
        locations.enhancementClick.click()
        0.5.seconds.wait()
    }

    /**
     * This function will check if the servant is empty.
     */
    private fun isServantEmpty() = imagePatterns(Images.EmptyEnhance) in locations.emptyEnhanceRegion

    /**
     * This function will check if the auto select is visible to start the selection of embers.
     */
    private fun isAutoSelectVisible() = imagePatterns(Images.ServantAutoSelect).any {
        locations.servant.servantAutoSelectRegion.exists(it, similarity = autoSelectSimilarity)
    }

    /**
     * This function will check if the ember selection dialog is visible.
     */
    private fun isEmberSelectionDialogVisible(): Boolean {
        val patterns = when (prefs.gameServer) {
            // TranslateFGO uses "OK" here, while unpatched JP uses "Execute".
            is GameServer.Jp -> imagePatterns(Images.Execute) + images[Images.Ok, GameServers.default]
            is GameServer.Kr, is GameServer.Cn -> imagePatterns(Images.Execute)
            else -> imagePatterns(Images.Ok)
        }
        return patterns in locations.servant.emberConfirmationDialogRegion
    }

    /**
     * This function will check if the empty ember or QP dialog is visible.
     */
    private fun isEmptyEmberOrQPDialogVisible() =
        imagePatterns(Images.Close) in locations.servant.emptyEmberOrQPDialogRegion
    
    /**
     * This function will handle the prompt dialog.
     *
     * During an upgrade, dismiss completion prompts without treating them as missing embers.
     * @see isInAscensionMenu
     */
    private fun handlePromptDialog() {
        if (upgrade != null) {
            locations.servant.emptyEmberOrQPDialogRegion.click()
            return
        }
        /* On the servers with the refund prompt, the first prompt is the refund one, so it gets
           dismissed. Only the next prompt means there are no embers or QP left. */
        val isRefundAvailable = hasAutoFillEnhancement && !isRefundWindowClicked
        if (isRefundAvailable) {
            isRefundWindowClicked = true
            locations.servant.emptyEmberOrQPDialogRegion.click()
            0.5.seconds.wait()
        } else {
            throw ServantUpgradeException(ExitReason.NoEmbersOrQPLeft)
        }
    }

    /**
     * This function will check if the final confirmation dialog is visible.
     * After clicking the button, it would then perform the enhancement.
     */
    private fun isFinalConfirmDialogVisible(gameServer: GameServer) =
        okButtonPatterns(gameServer) in locations.servant.finalConfirmRegion

    /**
     * This function will check if the servant is max level.
     * This is added instead of having the script to check for grail menu and ascension menu
     * to save time and computation.
     *
     * @see isRedirectAscensionVisible
     * @see isRedirectGrailVisible
     */
    private fun isMaxLevel() = imagePatterns(Images.ServantMaxLevel) in locations.servant.servantMaxLevelRegion

    /**
     * This function will check if the servant is temporary.
     * Temporary servants have additional check to ensure that they are going to be enhanced.
     */
    private fun isTemporaryServant() = imagePatterns(Images.Execute) in locations.tempServantEnhancementRegion

    /**
     * This function will check if the servant can auto select the minimum ember for low QP.
     */
    private fun isAutoSelectMinimumEmberForLowQP(gameServer: GameServer) =
        okButtonPatterns(gameServer) in locations.servant.autoSelectMinEmberLowQPRegion


    /**
     * This function is for the temporary servants as they cannot do palingenesis and
     * thus needed another way to check if they are max level at FA.
     */
    private fun isAutoSelectOff() = imagePatterns(Images.ServantAutoSelectOff).any {
        locations.servant.servantAutoSelectRegion.exists(it, similarity = autoSelectSimilarity)
    }

    /**
     * This function will check if the servant can redirect to the grail menu.
     */
    private fun isRedirectGrailVisible() = imagePatterns(Images.ServantGrailRedirectFromMenu) in
            locations.servant.servantRedirectCheckRegion(prefs.gameServer)

    /**
     * This function will check if the servant can redirect to the ascension menu.
     */
    private fun isRedirectAscensionVisible() = imagePatterns(Images.ServantAscensionRedirectFromMenu) in
            locations.servant.servantRedirectCheckRegion(prefs.gameServer)

    /**
     * This function will wait until the grail menu is visible.
     */
    private fun waitUntilGrailVisible() = imagePatterns(Images.ServantGrailBanner)
        .associateWith { locations.enhancementBannerRegion }
        .exists(similarity = 0.7, timeout = 5.seconds)

    /**
     * This function will wait until the ascension menu is visible.
     */
    private fun waitUntilAscensionVisible() = imagePatterns(Images.ServantAscensionBanner)
        .associateWith { locations.enhancementBannerRegion }
        .exists(similarity = 0.7, timeout = 5.seconds)

    /**
     * This function will check if the servant menu is visible.
     * This is used to ensure that the script is in the right menu.
     * and it delays the script to save computation for checking in the loop.
     */
    private fun waitUntilServantMenuVisible() = (imagePatterns(Images.ServantAutoSelect) + imagePatterns(Images.ServantAutoSelectOff))
        .associateWith { locations.servant.servantAutoSelectRegion }
        .exists(similarity = 0.7, timeout = 5.seconds)

    /**
     * This function will only run if the script is in the ascension menu.
     * This will check if the script would return to the enhancement menu.
     */
    private fun isReturnToLevel() = imagePatterns(Images.ServantAscensionReturnToLevel) in
            locations.servant.ascensionReturnToLevelRegion

    /**
     * Waits for either dialog that a click on the enhancement button can bring up: the final
     * confirmation, or the extra one temporary servants get.
     */
    private fun waitForEnhancementConfirmation(): Boolean {
        val dialogs = okButtonPatterns(prefs.gameServer)
            .associateWith { locations.servant.finalConfirmRegion } +
                imagePatterns(Images.Execute).associateWith { locations.tempServantEnhancementRegion }

        return dialogs.exists(timeout = 3.seconds)
    }

    private fun okButtonPatterns(gameServer: GameServer) = when (gameServer) {
        // KR has 2 OK buttons
        is GameServer.Kr -> imagePatterns(Images.Ok) + images[Images.OkKR]
        else -> imagePatterns(Images.Ok)
    }

    /** Keep the server's layout and behavior, but also accept TranslateFGO's English labels. */
    private fun imagePatterns(image: Images) = when (prefs.gameServer) {
        is GameServer.Jp -> listOf(images[image], images[image, GameServers.default])
        else -> listOf(images[image])
    }
}
