package io.github.fate_grand_automata.runner

import android.content.Context
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.entrypoints.AutoSkillLevel
import io.github.fate_grand_automata.scripts.models.SkillLevelOutcome

internal fun formatSkillLevelExit(context: Context, exit: AutoSkillLevel.ExitException): String = buildString {
    val reason = when (exit.reason) {
        AutoSkillLevel.ExitReason.Done -> R.string.skill_level_done
        AutoSkillLevel.ExitReason.NoServantSelected -> R.string.servant_enhancement_none_selected
        AutoSkillLevel.ExitReason.WrongScreen -> R.string.skill_level_wrong_screen
        AutoSkillLevel.ExitReason.OutOfQP -> R.string.skill_level_out_of_qp
        AutoSkillLevel.ExitReason.Abort -> R.string.skill_level_aborted
        AutoSkillLevel.ExitReason.DetectionFailed -> R.string.skill_level_detection_failed
        AutoSkillLevel.ExitReason.Unexpected -> R.string.unexpected_error
    }
    append(context.getString(reason))
    if (exit.reason == AutoSkillLevel.ExitReason.Unexpected) {
        exit.cause?.message?.let { append("\n").append(it) }
    }

    for (result in exit.results) {
        val outcome = when (result.outcome) {
            SkillLevelOutcome.NotSelected -> R.string.skill_level_not_selected
            SkillLevelOutcome.Locked -> R.string.skill_level_locked
            SkillLevelOutcome.TargetReached -> R.string.skill_level_target_reached
            SkillLevelOutcome.OutOfMaterials -> R.string.skill_level_out_of_materials
            SkillLevelOutcome.OutOfQP -> R.string.skill_level_out_of_qp
            SkillLevelOutcome.SkippedQP -> R.string.skill_level_skipped_qp
            SkillLevelOutcome.OcrFailed -> R.string.skill_level_ocr_failed
            SkillLevelOutcome.UpgradeFailed -> R.string.skill_level_upgrade_failed
            SkillLevelOutcome.Aborted -> R.string.skill_level_aborted
            SkillLevelOutcome.Pending -> R.string.skill_level_pending
        }
        val unknown = context.getString(R.string.skill_level_unknown)
        append("\n\n")
        append(
            context.getString(
                R.string.skill_level_result,
                result.slot,
                result.startLevel?.toString() ?: unknown,
                result.endLevel?.toString() ?: unknown,
                result.targetLevel,
                context.getString(outcome)
            )
        )
    }
}
