package io.github.fate_grand_automata.scripts.locations

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import javax.inject.Inject

class GiftBoxLocations @Inject constructor(
    scriptAreaTransforms: IScriptAreaTransforms
) : IScriptAreaTransforms by scriptAreaTransforms {
    val presentCount = Region(-860, 190, 300, 70).xFromCenter()
    val selectedCount = Region(-860, 260, 300, 70).xFromCenter()
    val close = Location(-1100, 85).xFromCenter()
    val scrollBottom = Region(550, 1300, 100, 100).xFromCenter()
    val scrollTop = Region(550, 330, 100, 100).xFromCenter()
    // Advance three rows (256 script pixels each), retaining overlap at viewport edges.
    val scanSwipeStart = Location(80, 1200).xFromCenter()
    val scanSwipeEnd = Location(80, 432).xFromCenter()

    val filterButton = Location(1030, 260).xFromCenter()
    val filterFrame = Region(-1120, 35, 160, 100).xFromCenter()
    val filterDefault = Location(-830, 1270).xFromCenter()
    val filterOk = Location(830, 1270).xFromCenter()
    val filterSwipeTop = Location(480, 445).xFromCenter()
    val filterSwipeBottom = Location(480, 1040).xFromCenter()
    val filterExp = Location(-210, 496).xFromCenter()
    val filterFourStar = Location(-374, 965).xFromCenter()
    val filterThreeStar = Location(0, 965).xFromCenter()
    // Blank inner patches: selected buttons are white; deselected buttons are blue.
    // These checks do not depend on the translated button labels.
    val filterCategoryStates = (0..14).map { index ->
        Region(-786 + (index % 4) * 424, 464 + (index / 4) * 163, 10, 10).xFromCenter()
    }
    val filterRarityStates = (0..4).map { index ->
        Region(-874 + index * 376, 936, 10, 10).xFromCenter()
    }

    fun checks(xpOffsetX: Int) = Region(xpOffsetX + 1320, 350, 140, 1050)
    fun receiveSelected(xpOffsetX: Int) = Location(xpOffsetX + 1890, 750)
    fun icon(check: Region) = Region(-1480, -116, 300, 240) + check.location
    fun completeRow(check: Region) = icon(check).y >= 350 && icon(check).bottom <= 1400
    fun tightCount(check: Region) = count(check).let {
        Region(it.x + 20, it.y + 10, 220, 80)
    }
    // Exclude the multiplication sign, which otherwise makes Tesseract confuse ×1 with letters.
    fun numericCount(check: Region) = count(check).let {
        Region(it.x + 70, it.y + 10, 150, 80)
    }
    fun count(check: Region): Region {
        val offset = when (gameServer) {
            is GameServer.Jp, GameServer.Tw, GameServer.Cn -> -1000
            is GameServer.En -> -830
            GameServer.Kr -> -1010
        }
        return Region(offset, -115, 300, 100) + check.location
    }
}
