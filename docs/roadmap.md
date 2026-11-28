# Anchor Roadmap — Dogfooding Overhaul (3 Waves)

Design pillars:
- **Functional minimalism:** `functionality > efficiency > beauty` (zero extra tabs, zero visual bloat, zero wasted battery).
- **ADHD neuroscience:** point-of-performance externalization, working-memory protection, anti-habituation salience, and zero-guilt frictionless recovery.
- **No regressions:** keep every existing feature intact and coherent across Home, Floating Bubble, Widget, Lock-screen notification, and JSON backups.

---

## Wave 1 — Core List, Alarm & Routine Polish *(0 new permissions)*

1. **Manual to-do sorting (`#1`)**
   - Fractional `order: Double` on `Todo` (auto-rebalanced when gaps shrink `< 1e-6`), reflected identically across Home, Bubble, Widget, and Lock-screen notification.
   - Long-press and drag on Home rows to reorder (zero `≡` handle clutter); dragging updates only the moved item so neighbors' 3-day staleness clocks stay untouched.
   - New manual `+` to-dos append to the **bottom**; triggered reminders and `Put first` move to the **top** (`min - 1000.0`).
   - Top-ordered ordinary to-dos still participate in the 3-day *"Still on?"* check so #1 never becomes invisible wallpaper (repeating routine to-dos stay exempt).
2. **Reminder alarm UX (`#2`)**
   - When `Put on my list` is ON, `ReminderAlarmActivity` (and its notification) removes the reflexive `"Done ✓"` action so silencing the ring never wipes the newly added to-do.
   - Primary action: **`Got it · On my list`** (silences alarm, keeps to-do at #1 until physically ticked off).
   - Snooze row: **`+10m` · `+30m` · `+1h` · `Pick…`** (reusing `RemindWhenDialog`).
3. **Dot-only completion & Bubble inline expand (`#6`)**
   - Tapping the `○` dot (`48dp` target on Home/Bubble, `40dp` in Widget) is the **only** way to complete a to-do everywhere.
   - **Home:** to-dos & inline checklists are always expanded; tapping text opens `EditSheet`; long-press & drag reorders.
   - **Bubble:** rows collapse to 2 lines; tapping text expands/collapses full text and inline checklist sub-steps right inside the overlay.
4. **Checklists on To-dos & Reusable Routine Checklists (`#5`)**
   - Any `Todo` can optionally carry inline checklist sub-steps (reusing `Checklist.kt` `☐`/`☑` serialization in `steps: String?`, 100% backup-compatible).
   - Expanded inline on Home; compact progress (`2/5`) in Bubble & Glance Widget with inline expand & sub-step ticking directly in both Bubble and Widget.
   - Ticking the final sub-step completes the parent to-do (with Undo on Home).
   - **Reusable routines:** `Reminder` supports optional `steps` and an **"On demand" (no clock required)** mode with a 1-tap **`▶ Start`** button (plus 1-tap *"Save as routine"* from a checklist to-do's `EditSheet`, and Checklist Notes' *"Make it a to-do"* copies all sub-steps).

---

## Wave 2 — Unified `Anchor` (Anti-Drift & Checkpoint)

- Unifies proactive on-phone anchoring (`#3`) and reactive screenshot-fast context freezing (`#4`) into **one `Anchor` tool** alongside `Focus` and `In&Out`:
  - 1-tap `Anchor` (Bubble / Edge-tab long-press / Quick Settings tile) + **"5s-too-late"** recent-app capture via optional local `UsageStatsManager` (`PACKAGE_USAGE_STATS`) + Android **Share sheet** (`ACTION_SEND` URL/screenshot capture).
  - LIFO stack capped at **3** with a depth-3 circuit-breaker alert and a **non-wakeup `AlarmManager.RTC`** long-time-away nudge.
  - **Anti-Chain-Hop Detector** (`App A → App B → App C`, filtering Anchor / Home Launcher / `SystemUI`): sparse rolling-cursor `queryEvents(lastQueryMs, nowMs)` (10–15s inside `App A`, 5–6s in detour `App B`, 0 IPCs when idle or screen-off) escalates to a Back-blocking `StopCard` (`↩ Back` · `Anchor detour too` · `2m In&Out` · `Drop`).
  - Whole-minute away pill (`↩ Kindle · 3m`) = 0 recompositions/min inside `App A`, 1/min while away.

---

## Wave 3 — Unified `Schedule`, Calendar & Silent `Today` / `Tomorrow`

- Dedicated local `EventStore` (`events.json` + `Backup.kt`) + optional 100% offline `READ_CALENDAR` (`CalendarContract.Instances`) overlay with per-calendar toggles and locally attachable advance alert presets (**`1w before` · `2d before` · `Day before 10:00` · `Morning of` · `30m` · `At start`**; date-level offsets fire at `10:00` with explicit non-panic phrasing).
- Single top-bar **`ScheduleScreen` (`Agenda` | `Routines`)** evolving `RemindersScreen` in place, with free-time gap callouts and anti-noise filtering (future days `> Tomorrow` show Events + One-offs only, not daily routines).
- `QuickAdd` stays 4 pills (`To-do · Remind · Note · Focus`): `Remind` keeps fast `In 10m..2h` one-offs plus `Date…` for full dated Events.
- **Adaptive silent `Today`** on Home (morning briefing card above To-dos → tucks below once acknowledged, surfacing a 1-line strip whenever an event is within 90 min).
- **Silent unmissable Evening `Tomorrow` briefing:** smart-escalates when tomorrow has timed/early events via warm untuckable amber pill + dynamic `ACTION_USER_PRESENT` / `ACTION_POWER_CONNECTED` silent `TomorrowCard` + `AlarmManager.getNextAlarmClock()` wake-alarm verification (`[tomorrow 03:00, firstEvent]`, excluding Anchor's own alarms) + 1-tap `AlarmClock.ACTION_SET_ALARM`.
- **`Today → To-Dos` Home-Screen Widget:** upgrades `GoalsWidget` in place (`targetCellHeight = 3`, single `LazyColumn`, responsive `SizeMode.Exact`), generalizes `DayRollover` to boundary-only non-waking `AlarmManager.RTC` refreshes, plus a coalesced `TriggerContentUri` `JobService` for external Calendar edits.
