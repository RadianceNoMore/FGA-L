# Skill leveling: reconstruction notes

This implementation adapts the regular three-skill enhancement feature in ArthurKun21's
FGA Preview build 2960 to this repository's JVM scripts and Android UI. Append enhancement
is a separate feature and is not included.

## Sources and identity

- Supplied artifact: `FGA-Preview_by_ArthurKun21/fga-preview-alpha-build-2960.apk`.
- SHA-256: `9de30ed8ebd6ddbb75ff3bc943210765541339dff0835bdc3a6e7a809447179b`.
- Package: `io.github.fate_grand_automata.ci`; version code 2960.
- [Author's skill-leveling guide](https://arthurkun21.github.io/FGA-Preview-Build/scripts/auto-level-skills/).
- Guide screenshots `Level Skill.png` and `Level Skill Limited.png` supplied the English
  720p reference images in `docs/reference-images/En/skill-enhancement/`.

REA 6.4.0 with the installed JADX headless MCP 0.7.1 JAR inspected the APK statically.
The connected MCP server did not inherit its JAR configuration, so the existing CLI was
used with the already-configured shell environment. No analysis software was installed.
Complete CLI evidence is retained in ignored `_scratch/skill-level-port/` files.

## Evidence ledger

| Evidence | Observation |
| --- | --- |
| `ev_59bcad59b2dcb9b183124aaad632c1802557928f59033bcdf79ca97ce5b6459e` | APK identity, manifest, 11,096 parsed classes. |
| `ev_e8687c067efbe313748fddfd920570fdd2533b91b15b16d9fbdf0af666a1b41c` | Retained `AutoLevelSkill` summary/exit-state classes. |
| `ev_a66ab7856f64c1a03d763060d5c55f112858acc63164f44abc77f544509f8156` | Exit-state references identify the obfuscated script class `defpackage.lz7`. |
| `ev_1a33b5ee00b46d7857eacca385e6f11683680561ee3ffa93b1e74f55cd38749c` | Script members and delegated automation API. |
| `ev_74c2428d954987f935032e4aefd510350c6e8d95cbb5a365b862911ee07497dc` | `lz7.p`: complete smali fallback for the upgrade flow, including skill selection coordinates. Java reconstruction was incomplete. |
| `ev_783a53bf382a698a87595cb160997d795af62b21d9183e90692689d03ef37710` | `d32.n`: level regions at center X -192 + 575 × slot index, Y 580 (540 wide), size 225 × 100, in 1440p coordinates. |
| `ev_0eb6107f6ed59e2efee116cbf273fd87ea6f9732b957fd92e6f9fa4b843a886e` | Per-skill summary includes selected/available status and starting, ending, and target levels. |

Focused JADX CLI reads of `lz7`, `qv7`, `u15`, and `d32` additionally identified the
shared confirmation region and resource-warning regions. Those reads are ordinary shell
analysis, not separate REA Evidence. Packaged English/Japanese banner and resource-warning
templates were extracted unchanged from `assets/composeResources/io.github.fga.data.resources/files/`.
The language-independent locked-slot template was cropped from the normalized guide screenshot.

## Adaptation choices and limits

- The launcher explicitly requests absolute target levels 1–10 for each selected skill.
  The guide mixes incremental settings terminology with absolute-level slider screenshots;
  this UI labels the intended final level directly.
- Settings and progress belong to one run. Unchecked skills are untouched.
- Two consistent OCR observations are required before a spending action. After confirmation,
  another upgrade is blocked until the next level is observed twice. Impossible level jumps,
  missing confirmation, and missing progress stop the run with a per-skill report.
- Material shortages skip that skill; QP shortages skip the remaining selected skills.
- JP checks accept native and English templates, preserving JP coordinates and behavior.
- Static evidence does not establish successful execution on a device. Unit tests simulate
  state changes and failures; they do not spend QP or materials in FGO.

The live MuMu JP skill screen was checked without game actions: its banner matched the
packaged JP template at approximately 0.967 normalized correlation in the expected region.
The locked-slot template scored below 0.26 against its three unlocked skill icons.
