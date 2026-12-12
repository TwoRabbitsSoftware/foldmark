# Checking the screen's refresh rate on your own phone

> **Retired (2026-12-10).** The test APK no longer shows the "Refresh request" line these steps read (the operator's request of 2026-12-10, `tk-a845cd9dfafa`); the refresh-rate question they served closed on 2026-12-08 (on the Honor, the phone's own Dynamic mode decides). The line now shows only inside the instrumented tests. The page is kept as the record of how the check was done; to run it again, a build that shows the line is needed first.

**In short.** NFR-14 (`docs/spec/09-non-functional.md`) asks for the screen's highest refresh rate while anything in Foldmark moves, and for nothing at rest. No emulator has more than one rate, and no test lab has an Honor phone, so the operator's own phone is our real check. These steps are written for an **Honor Magic V5** (MagicOS), folded and open. They work on any phone with a refresh-rate overlay.

You need:
- the **test APK** of the NFR-14 build;
- Foldmark's version from before NFR-14, for the "before" numbers.

The test APK shows a small **diagnostic line at the top of the screen, just under the clock and icons**: "Refresh request: 120 Hz" while Foldmark asks for the high rate, and "Refresh request: off" when it doesn't. It shows the highest rate of the screen you're on, so on a screen whose top rate isn't 120 it shows that rate instead. If a screen offers only one rate, there is nothing to ask for, and the line says "off (60 Hz only)" while something moves: that is not a fault, but tell us if you see it. The store build never has this line.

## Before you start

- Turn on **"Show refresh rate"** in Developer options (the overlay). Its number is the rate the phone actually runs at.
- In the phone's display settings, set the screen refresh rate to **Dynamic** first.
- Make sure battery saver is off, and that the phone is cool and not charging hard.
- With **the old Foldmark** (before NFR-14), do steps 1 to 6 once, folded. Write down the numbers: these are the "before" numbers.

## The steps

Do each step twice: **folded** (on the cover screen), then **open** (on the big screen). For each one, write down two things: the **overlay's number** and the **diagnostic line**.

1. **Settings.** Open Foldmark, then open Settings from Home's menu. Scroll the list slowly, then fling it.
   - **While it moves**, the line should say "120 Hz" (or your screen's top rate), and the overlay should show 120 (or at least 90).
   - **About a second after it stops**, the line should say "off". The overlay should fall to 60 or lower, down to 1.
2. **Home and Recent files.** Fling the list of recent files. You should see the same as in step 1.
3. **A long PDF.** Open one, then:
   - drag the page and fling it;
   - pinch to zoom;
   - jump with the scrubber or with Go to page.

   You should see "120 Hz" while it moves, and "off" with a low rate once it's still.
4. **Menus and sheets.** Open the document menu (⋮) and scroll it. Then open Contents and scroll it. The line should say "120 Hz" while you scroll.
5. **The pen.** Open annotate mode and draw a long stroke. The line should say "120 Hz" while you draw.
6. **At rest.** Leave a page still for 30 seconds. The line should stay "off", and the overlay should stay low. (A moving progress bar over a still page is checked by an automated test, not by hand.)
7. **High mode.**
   - First, open the phone's per-app refresh-rate list (under High, on Honor) and check that Foldmark **isn't set to 60**. If it is, set it to the highest value, and write down that it was at 60.
   - Then switch to **High** and repeat steps 1 and 3.
8. **Standard (60 Hz).** Repeat steps 1 and 3. The overlay must never go above 60, whatever the line says: your own choice wins.
9. **Send back:**
   - for each step: folded and open, the mode, the overlay's number and the line;
   - the "before" numbers;
   - a short screen recording of steps 1 and 3, if you can.

## What the result tells us

Read the overlay **together with** the line, while something moves:

| The line | The overlay | What it means |
|---|---|---|
| "120 Hz" | 120 (or 90) | **Done:** Foldmark asks and the phone gives it. |
| "120 Hz" | 60 | **The phone holds Foldmark.** Foldmark asks, but the phone's own rule (for example Dynamic's) keeps it at 60. Help's "Smooth scrolling" item is the answer for this case. |
| "off" while something moves | any | **Foldmark's trigger is wrong**, a bug for the builder. Say which step it was. |
| "120 Hz" at rest | any | **The request stays on at rest**, a battery bug for the builder. |

On Honor, **High gives every ordinary app 120 Hz without asking**. So in High, a 120 on the overlay says nothing about Foldmark's request. Only the line does. In Dynamic, the table above tells the cases apart.
