package io.github.fate_grand_automata.ui.launcher

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.models.SkillLevelConfig

@Composable
fun skillLevelLauncher(modifier: Modifier = Modifier): ScriptLauncherResponseBuilder {
    var skills by remember { mutableStateOf(List(3) { SkillLevelConfig() }) }

    LazyColumn(modifier = modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
        item {
            Text(
                text = stringResource(R.string.skill_level_title),
                style = MaterialTheme.typography.headlineSmall
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Text(
                text = stringResource(R.string.skill_level_description),
                style = MaterialTheme.typography.bodyMedium
            )
        }
        itemsIndexed(skills) { index, skill ->
            LimitItem(
                shouldLimit = skill.enabled,
                onShouldLimitChange = { enabled ->
                    skills = skills.toMutableList().apply { this[index] = skill.copy(enabled = enabled) }
                },
                text = stringResource(R.string.skill_level_target, index + 1),
                count = skill.targetLevel,
                onCountChange = { level ->
                    skills = skills.toMutableList().apply { this[index] = skill.copy(targetLevel = level) }
                },
                valueRange = 1..10
            )
            HorizontalDivider()
        }
        item {
            Text(
                text = stringResource(R.string.skill_level_session_settings),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }

    return ScriptLauncherResponseBuilder(
        canBuild = { skills.any { it.enabled } },
        build = { ScriptLauncherResponse.SkillEnhancement(skills.toList()) }
    )
}
