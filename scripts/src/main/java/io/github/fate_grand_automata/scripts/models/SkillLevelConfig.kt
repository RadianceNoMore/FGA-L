package io.github.fate_grand_automata.scripts.models

/** A target for this run, rather than a number of taps or assumed successful upgrades. */
data class SkillLevelConfig(val enabled: Boolean = false, val targetLevel: Int = 9) {
    init {
        require(targetLevel in 1..10)
    }
}

enum class SkillLevelOutcome {
    NotSelected, Locked, TargetReached, OutOfMaterials, OutOfQP, SkippedQP,
    OcrFailed, UpgradeFailed, Aborted, Pending
}

data class SkillLevelResult(
    val slot: Int,
    val enabled: Boolean,
    val targetLevel: Int,
    val startLevel: Int? = null,
    val endLevel: Int? = null,
    val outcome: SkillLevelOutcome = SkillLevelOutcome.NotSelected
)
