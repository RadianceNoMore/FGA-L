# Auto Level Skills

1. In FGO, open **Enhancement → Skill** and select the Servant to upgrade.
2. Press FGA's play button on the Skill Enhancement screen.
3. Check each skill you want to upgrade, then choose its **target level** from 1 to 10.
4. Press **OK** to start.

The numbers are final levels. For example, a skill at level 4 with target 6 receives two upgrades. A skill already at or above its target is skipped. All skills start unchecked, and the selections apply only to the current run.

The script processes regular skills 1–3 in order. Locked skills are skipped. It checks the current level before upgrading and verifies progress afterward. If the level cannot be read or an upgrade cannot be confirmed, it stops rather than assuming the upgrade succeeded.

Upgrades spend the materials and QP shown in the game. A material shortage is reported for the affected skill. A QP shortage stops further upgrade attempts and marks the remaining selected skills as skipped.

The exit dialog lists each skill's starting level, ending level, target, and reason for stopping. You can stop a run with FGA's stop button.

Keep the game server set to the server you play on. English-patched JP still uses the **JP** setting. Append Skill unlocking and leveling are a separate feature and are not part of this mode.

This mode was reconstructed using the supplied preview APK and [ArthurKun21's Auto Level Skills documentation](https://arthurkun21.github.io/FGA-Preview-Build/scripts/auto-level-skills/). This implementation uses explicit final target levels in its launcher.
