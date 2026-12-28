> **WARNING:** Better avoid using the Lottery script on Boxes 1-10. If you don't have enough tickets, it can reset the box as soon as you receive the Grand Prize.

Start on the event lottery page. **Lottery clicks** controls taps per batch (10–20), after which the script checks the screen again. It is not a box or roll limit.

With **Receive embers** enabled, the script handles the present-box warning, opens the present box, scans for eligible embers, receives them, closes the present box and resumes the lottery. Gold stacks larger than **Max gold ember stack size** are preserved. The gold total is a maximum for each visit; silver embers do not count against that gold limit. Five-star embers and other gifts are left untouched.

Before scanning, the script resets the present-box filter and selects **EXP only, 3★ and 4★**. It checks every category and rarity button before applying the filter. Other gifts, including 5★ embers, are excluded. The filter is left on EXP after collection. The current filter layout was checked against JP/TranslateFGO captures; an unrecognized layout stops the script before collection.

The scan verifies the top of the list and moves approximately three rows at a time, with overlapping screenshots so partially clipped rows can be read on the next screen. Each scroll has a 250 ms settling wait, adjusted by the user's wait multiplier. Checkbox verification returns immediately when the selected counter updates, with polling for slower updates. Unclear counts receive retries using both a tighter crop and another OCR pass. Persistently unreadable complete rows stop the script instead of being silently skipped. Gold stacks above the configured stack size or remaining gold total are deliberately left untouched.

The script verifies checkbox selections using the selected-item counter, then verifies a receipt using the present-box count before and after claiming. It refuses an existing selection from an interrupted run and stops if any selection, receipt, filter, or scan boundary cannot be verified. It also stops if no eligible embers remain or inventory space prevents a complete receipt. It does not sell items automatically.

### Observed MuMu flow (JP with TranslateFGO)

The translated warning says **Your Present Box is almost full (Limit: 400 items)** and offers **Close** / **Go to Present Box**. This differs from the older **Move to the Present Box** template. The new translated-button template is kept alongside the original templates.

1. At 392/400, choose **Go to Present Box**.
2. Select an eligible ember stack using its checkbox.
3. Press the yellow **Receive selected** button. No extra confirmation was shown: receiving a ×10 stack changed the present count to 391/400 and servant inventory from 577 to 587.
4. Use the upper-left **Close** button to return directly to the event lottery.
5. At 391/400, a further 100-roll attempt still showed the warning. After four more stacks were claimed (387/400), the 100-roll succeeded.
6. Dismiss the results. With the game's automatic exchange/reset setting already enabled, completing box 37 advanced to box 38 without a separate reset dialog.

Reference captures are in `docs/reference-images/Jp/lottery/`. The flow above records observed game behavior; automatic selling and long-press/mixed gestures are separate features and are not implemented here.

The updated FGA (CI) build was also tested in MuMu with a temporary gold total limit of 155 and stack size 10. It detected the translated warning, collected 155 gold embers (servant inventory 632 → 787), returned to lotto, rolled again, and detected the next present-box warning. The original total limit of 488 and original game filters were restored after testing. Collection was stopped during the following visit; its six selected stacks were then received manually (inventory 787 → 833), leaving no pending selection.

After missed entries were reported, the filter-first and overlapping-scan correction was checked using unit tests and captured filter states. This correction's MuMu inspection only configured EXP/3★/4★ and captured screens: the present count stayed **388/400**, servant inventory stayed **858/1100**, and no gifts or rolls were claimed during that inspection. The earlier live run above predates this correction.

A later premature stop was reproduced from `unreadable-ember-stop.png` using the APK's Tesseract engine on captured crops. The visible stack counts 14, 11, 11, 13 produced `x14`, `«11`, `x11`, `x13` with the outlined-text preprocessing. The count parser now accepts the observed `«` multiplication-sign misread while still rejecting corrupt digits such as `x1a`. Recognition of `«11` continues to respect the configured stack-size and total limits.

The second recognition stop, captured in `unreadable-ember-stop-second.png`, came from a visible ×5. The existing OCR returned lowercase `xs`; its other passes also failed. Enlarging the prepared outlined-text crop by 3× before running the same Tesseract engine returned `x5`, while the neighboring ×12 and ×11 remained correct. Ember counts now use that enlarged pass first. The default OCR scale for other scripts remains unchanged. Both recognition diagnoses used saved image crops without receiving items or rolling the lottery.

The third stop (`unreadable-ember-stop-third.png`) was a ×1 stack read as `xq` even at 3× scale. The primary count reader now crops **only the digits**, excluding the multiplication sign, and uses Tesseract single-line segmentation with a digits-only whitelist. The engine's previous settings are restored after each read. Real-engine tests across the three captured failures read the tested counts as **14, 11, 11, 13; 12, 11, 5; 1, 1**, all matching the screens. The existing text readers remain fallbacks. Three-row scrolling is retained.

After installation, the same nine saved crops were passed directly through the updated Android `TesseractOcrService`; all nine outputs matched. A subsequent default-mode read returned its original `xs` output, confirming the numeric whitelist and segmentation settings did not leak into ordinary OCR. These diagnostics did not receive gifts or roll the lottery.

The fourth stop (`unreadable-ember-stop-fourth.png`) was a lone ×4: numeric single-line segmentation returned blank. Re-reading the same crop with single-word segmentation returned 4. Numeric OCR now retries single-word segmentation only after a blank single-line result, retaining the digits whitelist and restoring the original engine settings afterward.

In the subsequent supervised MuMu run, the collector filtered first, scanned with three-row swipes, and successfully received **13 stacks / 100 gold embers** at a temporary total limit of 100. Present count decreased **379 → 366**, servant inventory increased **941 → 1041**, and selection returned to zero. The lottery then spent **1920 currency**, progressing from box 45 to box 48, leaving **1 currency**. It did not encounter another full-inbox warning before currency ran out, so this run did not revalidate automatic inbox-to-lottery navigation or inventory-full handling.

That run exposed a separate stop bug: JP's final single-roll digit was left of the original detection region. The region now includes that digit; the existing template matches the captured exhausted screen at 0.916 (threshold 0.85). After reinstalling, a live rerun correctly exited with **“Ran out of lottery currency”**, rather than continuing to tap. The original gold total limit of 488 was restored after testing. Inventory-full handling remains the unverified/partial-receipt stop described above.

To make lottery script work, 2 images are needed per server

1. `lottery.png`
   
   <img src="img/lottery.png" width="500">

2. `StopGifts.png`

   <img src="img/StopGifts.png" width="500">
