package io.github.fate_grand_automata.scripts.locations

import io.github.lib_automata.Location
import io.github.lib_automata.Region
import javax.inject.Inject

/** 1440p coordinates recovered from Preview build 2960 and checked against its guide screenshots. */
class SkillLevelLocations @Inject constructor(
    transforms: IScriptAreaTransforms
) : IScriptAreaTransforms by transforms {
    fun icon(index: Int) = Location(-339 + index * 575, 519).xFromCenter()

    fun iconRegion(index: Int) = Region(-465 + index * 575, if (isWide) 370 else 410, 245, 230).xFromCenter()

    fun level(index: Int) = Region(-192 + index * 575, if (isWide) 540 else 580, 225, 100).xFromCenter()

    // En and Jp labels have different widths; include both for translated JP clients.
    val resourceWarning = Region(-510, if (isWide) 190 else 220, 650, 55).xFromCenter()
    val confirmation = Region(341, 1146, 121, 60).xFromCenter()
}
