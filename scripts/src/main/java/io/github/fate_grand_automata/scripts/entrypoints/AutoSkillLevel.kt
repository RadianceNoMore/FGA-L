package io.github.fate_grand_automata.scripts.entrypoints

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.models.SkillLevelConfig
import io.github.fate_grand_automata.scripts.models.SkillLevelOutcome
import io.github.fate_grand_automata.scripts.models.SkillLevelResult
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.ScriptAbortException
import io.github.lib_automata.dagger.ScriptScope
import java.text.Normalizer
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/** Skill upgrades are counted only when OCR observes the next level, never from taps. */
@ScriptScope
class AutoSkillLevel @Inject constructor(
    private val connectionRetry: ConnectionRetry,
    exitManager: ExitManager,
    api: IFgoAutomataApi
) : EntryPoint(exitManager), IFgoAutomataApi by api {
    enum class ExitReason { Done, NoServantSelected, WrongScreen, OutOfQP, Abort, DetectionFailed, Unexpected }

    class ExitException(
        val reason: ExitReason,
        val results: List<SkillLevelResult>,
        cause: Exception? = null
    ) : Exception(cause)

    var skillConfigs: List<SkillLevelConfig> = List(3) { SkillLevelConfig() }
        set(value) {
            require(value.size == 3)
            field = value.toList()
        }

    private class Stop(val reason: ExitReason) : Exception()
    private var active = -1
    private val results = mutableListOf<SkillLevelResult>()

    override fun script(): Nothing {
        results.clear()
        results += skillConfigs.mapIndexed { index, config ->
            SkillLevelResult(index + 1, config.enabled, config.targetLevel,
                outcome = if (config.enabled) SkillLevelOutcome.Pending else SkillLevelOutcome.NotSelected)
        }
        try {
            if (findImage(locations.emptyEnhanceRegion, Images.EmptyEnhance)) throw Stop(ExitReason.NoServantSelected)
            if (!waitForMenu()) throw Stop(ExitReason.WrongScreen)
            for (index in skillConfigs.indices) {
                if (!skillConfigs[index].enabled) continue
                active = index
                upgrade(index)
            }
            throw Stop(ExitReason.Done)
        } catch (e: Stop) {
            throw ExitException(e.reason, results.toList())
        } catch (e: ScriptAbortException) {
            setActiveOutcome(SkillLevelOutcome.Aborted)
            throw ExitException(ExitReason.Abort, results.toList())
        } catch (e: Exception) {
            setActiveOutcome(SkillLevelOutcome.UpgradeFailed)
            throw ExitException(ExitReason.Unexpected, results.toList(), e)
        }
    }

    private fun setActiveOutcome(outcome: SkillLevelOutcome) {
        if (active in results.indices && results[active].outcome == SkillLevelOutcome.Pending) {
            results[active] = results[active].copy(outcome = outcome)
        }
    }

    private fun retryConnection() {
        if (connectionRetry.needsToRetry()) connectionRetry.retry()
    }

    private fun menuVisible() = findImage(locations.enhancementBannerRegion, Images.SkillMenuBanner)

    private fun confirmationVisible() = findImage(locations.skill.confirmation, Images.Ok) ||
        (prefs.gameServer is GameServer.Kr && findImage(locations.skill.confirmation, Images.OkKR))

    private fun waitForMenu(): Boolean {
        repeat(20) {
            retryConnection()
            if (useSameSnapIn { menuVisible() && !confirmationVisible() }) return true
            0.5.seconds.wait()
        }
        return false
    }

    private fun upgrade(index: Int) {
        if (!waitForMenu()) fail(SkillLevelOutcome.UpgradeFailed)
        if (findImage(locations.skill.iconRegion(index), Images.SkillLocked)) {
            setActiveOutcome(SkillLevelOutcome.Locked)
            return
        }
        var level = readStableLevel(index) ?: fail(SkillLevelOutcome.OcrFailed)
        results[index] = results[index].copy(startLevel = level, endLevel = level)
        val target = skillConfigs[index].targetLevel
        if (level >= target) {
            setActiveOutcome(SkillLevelOutcome.TargetReached)
            return
        }

        locations.skill.icon(index).click()
        0.5.seconds.wait()
        // Selecting a skill must not change its observed level.
        if (readStableLevel(index) != level) fail(SkillLevelOutcome.OcrFailed)

        while (level < target) {
            retryConnection()
            if (!waitForMenu()) fail(SkillLevelOutcome.UpgradeFailed)
            if (handleResources()) return
            // Never issue an enhancement request based on stale OCR from an earlier iteration.
            if (readStableLevel(index) != level) fail(SkillLevelOutcome.OcrFailed)
            locations.enhancementClick.click()
            if (!waitForConfirmation()) return
            locations.skill.confirmation.click()
            0.5.seconds.wait()
            level = waitForNextLevel(index, level, target)
            results[index] = results[index].copy(endLevel = level)
        }
        setActiveOutcome(SkillLevelOutcome.TargetReached)
    }

    /** A shortage for one skill does not imply a material shortage for every other skill. */
    private fun handleResources(): Boolean {
        val shortage = useSameSnapIn {
            when {
                findImage(locations.skill.resourceWarning, Images.SkillInsufficientQP) -> SkillLevelOutcome.OutOfQP
                findImage(locations.skill.resourceWarning, Images.SkillInsufficientMats) -> SkillLevelOutcome.OutOfMaterials
                else -> null
            }
        } ?: return false
        setActiveOutcome(shortage)
        if (shortage == SkillLevelOutcome.OutOfQP) {
            for (index in active + 1 until results.size) {
                if (results[index].enabled) results[index] = results[index].copy(outcome = SkillLevelOutcome.SkippedQP)
            }
            throw Stop(ExitReason.OutOfQP)
        }
        return true
    }

    private fun waitForConfirmation(): Boolean {
        var temporaryWarningClicked = false
        repeat(20) {
            retryConnection()
            val dialog = useSameSnapIn {
                when {
                    confirmationVisible() -> 1
                    findImage(locations.tempServantEnhancementRegion, Images.Execute) ||
                        findImage(locations.tempServantEnhancementRegion, Images.Ok) -> 2
                    else -> 0
                }
            }
            if (dialog == 1) return true
            if (dialog == 2 && !temporaryWarningClicked) {
                locations.tempServantEnhancementLocation.click()
                temporaryWarningClicked = true
            } else if (dialog == 0 && menuVisible() && handleResources()) {
                return false
            }
            0.25.seconds.wait()
        }
        fail(SkillLevelOutcome.UpgradeFailed)
    }

    private fun readStableLevel(index: Int): Int? {
        var previous: Int? = null
        repeat(6) {
            retryConnection()
            val level = useSameSnapIn {
                if (menuVisible() && !confirmationVisible()) parseSkillLevel(locations.skill.level(index).detectText()) else null
            }
            if (level != null && level == previous) return level
            previous = level
            0.25.seconds.wait()
        }
        return null
    }

    private fun waitForNextLevel(index: Int, oldLevel: Int, target: Int): Int {
        var previous: Int? = null
        repeat(40) {
            retryConnection()
            val (inMenu, confirming, level) = useSameSnapIn {
                val inMenu = menuVisible()
                val confirming = confirmationVisible()
                Triple(inMenu, confirming,
                    if (inMenu && !confirming) parseSkillLevel(locations.skill.level(index).detectText()) else null)
            }
            if (level != null && level == previous && level != oldLevel) {
                if (level != oldLevel + 1 || level > target) fail(SkillLevelOutcome.OcrFailed)
                return level
            }
            previous = level
            if (!inMenu && !confirming) locations.enhancementSkipRapidClick.click()
            0.5.seconds.wait()
        }
        fail(SkillLevelOutcome.UpgradeFailed)
    }

    private fun fail(outcome: SkillLevelOutcome): Nothing {
        setActiveOutcome(outcome)
        throw Stop(ExitReason.DetectionFailed)
    }
}

/** Reject unrelated numbers and invalid ranges instead of guessing before a material-spending action. */
internal fun parseSkillLevel(text: String): Int? {
    val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
    val match = Regex("^\\s*(?:Lv\\.?\\s*)?(10|[1-9])\\s*(?:/\\s*10?)?\\s*$", RegexOption.IGNORE_CASE)
        .matchEntire(normalized) ?: return null
    return match.groupValues[1].toInt()
}
