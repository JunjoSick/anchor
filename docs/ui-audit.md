# Anchor UI review

## Design decisions

The current value should answer two questions at a glance. What did I choose? Where do I change it?

- **Editable values** show a label, the full value and a pencil. The whole row opens the picker. Text buttons underneath apply common values in one tap. Choosing a shortcut updates the same field.
- **Exclusive choices** use one filled, rounded selection. Multiple independent alerts use check marks. An outline marks today in the agenda, while a fill marks the selected day.
- **Timing feedback** shows the day and clock time alongside a relative delay. The date sheet keeps the next one-off alert or a warning beside Save. An event can still be saved with no alerts.
- **Recovery** keeps the Quick Add draft when backing out of Date or Repeat. Date starts at the displayed time with an alert at the start. Repeat inherits explicit choices and otherwise starts at the next whole hour with Ring off. An end time is added only after confirmation.

The working-memory rationale comes from [Alderson et al., 2013](https://pubmed.ncbi.nlm.nih.gov/23688211/), a meta-analysis of 38 studies in adults with ADHD. The design applies [W3C cognitive accessibility guidance](https://www.w3.org/TR/coga-usable/) on recognizable controls, hierarchy and reducing recall, and [Android Compose guidance](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) on touch targets and single accessible switch rows. These sources motivate the design. Its effect on real users still needs usability testing.

## Usability check

Give people who use reminders, including people with ADHD, a real calendar date 9–12 days away. Ask them to schedule a dentist visit for 14:30 and receive an alert 30 minutes beforehand. Avoid mentioning the calendar, pencil or shortcuts. Before saving, ask when the first alert will arrive. Then try a second reminder for tomorrow to check the shortcut path.

Compare the old and new builds with equivalent dates, varying which build people see first. Record the first tap on the date sheet, whether they found the calendar unaided, wrong turns, the alert they expected and the one they actually saved. A faster task with more scheduling errors is a regression.

## Regression checks

| Surface | Check |
| --- | --- |
| Quick Add → Remind | Choose 1 h, turn Ring off, open Date. Check the target date, clock time, At start and Ring. Back should restore the original draft. |
| Date and Schedule → New event | Use Today, Tomorrow, In 1 week, then select an unrelated calendar day. Check the field, cancel a second pick, save and reopen. Schedule keeps its own event defaults. |
| Event times and alerts | Cancel adding an end, then try an end earlier than the start. Check all-day filtering, empty alerts and elapsed alerts. Check the first alert against the configured morning briefing. |
| Repeat | From Quick Add, try an explicit time, then try the defaults. Switch between Once, Days and Interval. Try weekday overrides, a zero interval and the keyboard shortcut. Check the next occurrence and verify Save stays reachable. |
| To-do and Note | Check placement, checklist and privacy controls with the keyboard open. Verify the Add long press still puts a to-do first. |
| Focus, snooze and Settings | Try a preset and a custom duration. The saved snooze default has a four-hour limit. Check that the ringing screen separates custom snooze from immediate actions. |
| Agenda | Cross a month boundary, select a day and clear the selection. Check that today and the selected date remain distinguishable. |

Repeat with large text, light and dark themes and a screen reader. On a narrow device, verify weekday names and checked states by touch exploration. The seven-column calendar can have less than 48 dp per column.

The floating bubble, widget, lock-screen actions, In&Out stop card, Anchor overlays and briefing cards were also reviewed for hidden pickers. Their direct actions and fixed choices do not need a custom date or duration field. Test their entry points on a configured device before release.
