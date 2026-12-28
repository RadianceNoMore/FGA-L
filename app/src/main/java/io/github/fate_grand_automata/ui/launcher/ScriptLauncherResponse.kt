package io.github.fate_grand_automata.ui.launcher

import io.github.fate_grand_automata.scripts.models.SkillLevelConfig

sealed class ScriptLauncherResponse {
    data object Cancel : ScriptLauncherResponse()
    data class FP(val limit: Int?) : ScriptLauncherResponse()
    data class Lottery(
        val giftBox: GiftBox?,
        val clickCount: Int
    ) : ScriptLauncherResponse()

    data class GiftBox(
        val maxGoldEmberStackSize: Int,
        val maxGoldEmberTotalCount: Int
    ) : ScriptLauncherResponse()

    data class CEBomb(val targetRarity: Int) : ScriptLauncherResponse()
    data object SupportImageMaker : ScriptLauncherResponse()
    data object Battle : ScriptLauncherResponse()

    data class ServantEnhancement(
        val ascensionLimit: Int?,
        val performGrail: Boolean
    ) : ScriptLauncherResponse()

    data class SkillEnhancement(val skills: List<SkillLevelConfig>) : ScriptLauncherResponse()
}

class ScriptLauncherResponseBuilder(
    val canBuild: () -> Boolean,
    val build: () -> ScriptLauncherResponse
)
