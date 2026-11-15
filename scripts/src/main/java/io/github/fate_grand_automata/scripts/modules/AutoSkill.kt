package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.models.AutoSkillAction
import io.github.fate_grand_automata.scripts.models.AutoSkillCommand
import io.github.fate_grand_automata.scripts.models.NPUsage
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

@ScriptScope
class AutoSkill @Inject constructor(
    api: IFgoAutomataApi,
    private val skillCommand: AutoSkillCommand,
    private val battleConfig: IBattleConfig,
    private val state: BattleState,
    private val caster: Caster
) : IFgoAutomataApi by api {
    private val forcedSkillCommand: AutoSkillCommand? by lazy {
        if (battleConfig.skillCommandForcedSupport.isNotBlank()) {
            try {
                AutoSkillCommand.parse(battleConfig.skillCommandForcedSupport)
            } catch (e: Exception) {
                null
            }
        } else null
    }

    private val activeSkillCommand: AutoSkillCommand
        get() = if (state.isForcedSupport && battleConfig.useForcedSupportPath && forcedSkillCommand != null) {
            forcedSkillCommand!!
        } else {
            skillCommand
        }
    private fun act(action: AutoSkillAction) = when (action) {
        is AutoSkillAction.Atk -> {}
        is AutoSkillAction.ServantSkill -> caster.castServantSkill(action.skill, action.targets)
        is AutoSkillAction.MasterSkill -> caster.castMasterSkill(action.skill, action.target)
        is AutoSkillAction.CommandSpell -> caster.castCommandSpell(action.skill, action.target)
        is AutoSkillAction.TargetEnemy -> caster.selectEnemyTarget(action.enemy)
        is AutoSkillAction.OrderChange -> caster.orderChange(action)
    }

    fun execute(stage: Int, turn: Int): NPUsage {
        val commandList = activeSkillCommand[stage, turn]
        var npUsage = NPUsage.none

        if (commandList.isNotEmpty()) {
            for (action in commandList) {
                if (action is AutoSkillAction.Atk) {
                    npUsage = action.toNPUsage()
                }

                act(action)
            }
        }

        return npUsage
    }

    /**
     * The current wave's scripted turns have ended. Future waves must not block
     * fallback spam while this wave is still alive; their commands resume normally.
     */
    fun isScriptComplete(stage: Int, turn: Int): Boolean {
        val stages = activeSkillCommand.stages

        return stages.getOrNull(stage)?.drop(turn)?.all { it.isEmpty() } ?: true
    }
}
