package io.github.fate_grand_automata.scripts.alerts

import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.entrypoints.AutoCEBomb
import io.github.fate_grand_automata.scripts.entrypoints.AutoFriendGacha
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.entrypoints.AutoLottery
import io.github.fate_grand_automata.scripts.entrypoints.AutoServantLevel
import io.github.fate_grand_automata.scripts.entrypoints.AutoSkillLevel
import io.github.fate_grand_automata.scripts.entrypoints.SupportImageMaker
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.lib_automata.ScriptAbortException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class ScriptStopEvent(
    val mode: ScriptModeEnum,
    val category: StopAlertCategory,
    val reasonSummary: String,
    val details: String? = null,
    val timestampIso: String = currentTimestampIso()
)

object ScriptExitClassifier {
    fun classify(
        e: Exception,
        activeMode: ScriptModeEnum,
        reasonSummary: String,
        details: String? = null,
        isKnownError: Boolean = false,
        timestampIso: String = currentTimestampIso()
    ): ScriptStopEvent {
        val resolvedMode = inferMode(e, activeMode)
        val category = classifyCategory(e, isKnownError)
        val resolvedSummary = reasonSummary.trim().ifEmpty {
            when (category) {
                StopAlertCategory.Manual -> "Stopped by user"
                StopAlertCategory.Normal -> "Script stopped"
                StopAlertCategory.Error -> e.message?.trim().orEmpty().ifEmpty { e::class.simpleName ?: "Unexpected error" }
            }
        }
        return ScriptStopEvent(
            mode = resolvedMode,
            category = category,
            reasonSummary = resolvedSummary,
            details = details?.trim()?.ifEmpty { null },
            timestampIso = timestampIso
        )
    }

    private fun inferMode(e: Exception, fallback: ScriptModeEnum): ScriptModeEnum = when (e) {
        is AutoBattle.ExitException -> ScriptModeEnum.Battle
        is AutoFriendGacha.ExitException -> ScriptModeEnum.FP
        is AutoLottery.ExitException -> ScriptModeEnum.Lottery
        is AutoGiftBox.ExitException -> ScriptModeEnum.PresentBox
        is SupportImageMaker.ExitException -> ScriptModeEnum.SupportImageMaker
        is AutoCEBomb.ExitException -> ScriptModeEnum.CEBomb
        is AutoServantLevel.ExitException -> ScriptModeEnum.ServantLevel
        is AutoSkillLevel.ExitException -> ScriptModeEnum.SkillLevel
        else -> fallback
    }

    private fun classifyCategory(e: Exception, isKnownError: Boolean): StopAlertCategory = when (e) {
        is ScriptAbortException -> StopAlertCategory.Manual

        is AutoBattle.ExitException -> when (e.reason) {
            AutoBattle.ExitReason.Abort -> StopAlertCategory.Manual
            is AutoBattle.ExitReason.Unexpected,
            is AutoBattle.ExitReason.SkillCommandParseError,
            is AutoBattle.ExitReason.CardPriorityParseError -> StopAlertCategory.Error
            else -> StopAlertCategory.Normal
        }

        is AutoServantLevel.ExitException -> when (e.reason) {
            AutoServantLevel.ExitReason.Abort -> StopAlertCategory.Manual
            is AutoServantLevel.ExitReason.Unexpected,
            AutoServantLevel.ExitReason.UnableToPerformAscension,
            AutoServantLevel.ExitReason.UnableToPerformPalingenesis,
            AutoServantLevel.ExitReason.ReturnToLevelFailed -> StopAlertCategory.Error
            else -> StopAlertCategory.Normal
        }

        is AutoSkillLevel.ExitException -> when (e.reason) {
            AutoSkillLevel.ExitReason.Abort -> StopAlertCategory.Manual
            AutoSkillLevel.ExitReason.Unexpected,
            AutoSkillLevel.ExitReason.DetectionFailed -> StopAlertCategory.Error
            else -> StopAlertCategory.Normal
        }

        is AutoLottery.ExitException -> when (e.reason) {
            AutoLottery.ExitReason.NavigationFailed -> StopAlertCategory.Error
            AutoLottery.ExitReason.PresentBoxFull,
            AutoLottery.ExitReason.RanOutOfCurrency -> StopAlertCategory.Normal
        }

        is AutoGiftBox.ExitException -> when (e.reason) {
            is AutoGiftBox.ExitReason.CannotSelectAnyMore,
            AutoGiftBox.ExitReason.NoEmbersFound -> StopAlertCategory.Normal
            AutoGiftBox.ExitReason.CannotVerifyReceipt,
            AutoGiftBox.ExitReason.FilterFailed,
            AutoGiftBox.ExitReason.SelectionNotEmpty,
            AutoGiftBox.ExitReason.SelectionFailed,
            AutoGiftBox.ExitReason.UnclearEmber,
            AutoGiftBox.ExitReason.ScanLimitReached -> StopAlertCategory.Error
        }

        is AutoFriendGacha.ExitException -> StopAlertCategory.Normal
        is AutoCEBomb.ExitException -> StopAlertCategory.Normal
        is SupportImageMaker.ExitException -> StopAlertCategory.Normal

        else -> if (isKnownError) StopAlertCategory.Error else StopAlertCategory.Error
    }
}

object StopAlertFormatter {
    private const val MAX_SUBJECT_REASON_LEN = 80
    private const val MAX_DETAILS_LEN = 4000

    fun sanitizeHeaderValue(value: String): String =
        value.replace(Regex("[\\r\\n]+"), " ").trim()

    fun formatSubject(event: ScriptStopEvent): String {
        val cleanReason = sanitizeHeaderValue(event.reasonSummary)
            .let { if (it.length > MAX_SUBJECT_REASON_LEN) it.take(MAX_SUBJECT_REASON_LEN - 1) + "…" else it }
        return "[FGA] ${event.mode.displayName()} stopped (${event.category.displayName()}): $cleanReason"
    }

    fun formatBody(event: ScriptStopEvent): String = buildString {
        appendLine("Fate/Grand Automata script stopped.")
        appendLine()
        appendLine("Script mode: ${event.mode.displayName()}")
        appendLine("Stop category: ${event.category.displayName()}")
        appendLine("Reason: ${event.reasonSummary}")
        appendLine("Time: ${event.timestampIso}")
        val details = event.details?.takeIf { it.isNotBlank() }
        if (details != null) {
            appendLine()
            appendLine("Details:")
            if (details.length > MAX_DETAILS_LEN) {
                appendLine(details.take(MAX_DETAILS_LEN))
                appendLine("... (truncated)")
            } else {
                appendLine(details)
            }
        }
    }

    fun formatTestEvent(timestampIso: String = currentTimestampIso()): ScriptStopEvent =
        ScriptStopEvent(
            mode = ScriptModeEnum.Battle,
            category = StopAlertCategory.Normal,
            reasonSummary = "Test alert from Fate/Grand Automata",
            details = "Your stop alert settings are working and notifications can be delivered.",
            timestampIso = timestampIso
        )

    fun ScriptModeEnum.displayName(): String = when (this) {
        ScriptModeEnum.Battle -> "Battle"
        ScriptModeEnum.FP -> "Friend Gacha"
        ScriptModeEnum.Lottery -> "Lottery"
        ScriptModeEnum.PresentBox -> "Present Box"
        ScriptModeEnum.SupportImageMaker -> "Support Image Maker"
        ScriptModeEnum.CEBomb -> "CE Bomb"
        ScriptModeEnum.ServantLevel -> "Servant Level"
        ScriptModeEnum.SkillLevel -> "Skill Level"
    }

    fun StopAlertCategory.displayName(): String = when (this) {
        StopAlertCategory.Normal -> "Normal"
        StopAlertCategory.Error -> "Error"
        StopAlertCategory.Manual -> "Manual"
    }
}

internal fun currentTimestampIso(): String {
    val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
    sdf.timeZone = TimeZone.getDefault()
    return sdf.format(Date())
}
