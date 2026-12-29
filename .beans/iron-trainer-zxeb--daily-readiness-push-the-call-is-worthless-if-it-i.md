---
# iron-trainer-zxeb
title: Daily readiness push — the call is worthless if it is read after training
status: in-progress
type: feature
priority: normal
created_at: 2026-08-24T19:30:25Z
updated_at: 2026-12-29T06:30:24Z
parent: iron-trainer-flnw
---

Every project surveyed in `docs/research/ai-triathlon-coaches-landscape.md` delivers
chat-first — Telegram, WhatsApp, Claude chat — with dashboards second. Partly that is
because none of them have a UI, so it reads as a workaround.

The underlying point still holds, and it is the strongest one in the survey: **the
readiness call is worth nothing if it is read after training.** Today it waits for the
athlete to open the app, which on a 05:30 swim morning means it is read at lunchtime,
about a session that already happened.

We have an iOS app, so the native version of this is a morning push — cheaper than a
Telegram bot and better placed.

## Shape
One notification, early, carrying the call and the reason: "GO EASY — form is -30,
load ratio fine, but you're digging a hole." That text already exists in
`readiness/Readiness.java`; nothing delivers it.

## Constraints worth deciding up front
- **One a day, maximum.** A training app that pushes twice is uninstalled.
- Time must be configurable — 06:30 is wrong for anyone who swims at 05:30.
- Silence on a rest day is a feature, not a missed notification.
- Do NOT push a stale call: if the WHOOP sync has not run or the last one failed
  (`reconnect_required`), yesterday's recovery is not today's readiness. Say nothing
  rather than something confidently wrong — related to [[iron-trainer-00ww]].

## Todo
- [x] Choose local delivery with a server freshness check over APNs and device tokens. See [ADR 0084](../docs/adr/0084-daily-readiness-alert.md).
- [x] Request a background refresh and claim a fresh call at delivery time, at most once per local training day
- [x] Opt-in local time in Settings, reset on account changes
- [ ] Verify on a real device with a real 05:30 alarm, not the simulator


## Overlap check (should have been done before filing)

This was filed off the coach survey without first checking the in-progress epics, and
it lands squarely inside **[[iron-trainer-flnw]]** ("Daily Companion — the coach comes
to you… notifications, briefs") and **[[iron-trainer-03qt]]** ("iOS Companion &
Notifications… local reminders and morning briefs"). Re-parented under flnw.

**It is not a pure duplicate, and the difference is a real decision.** 03qt states the
posture explicitly:

> local reminders and morning briefs. **No servers, no background Strava — the device
> does the talking.**

This bean assumed a server-driven APNs push. Those are different architectures with
different consequences:

- **Local notification (03qt's posture):** the device schedules it from data it already
  holds. Works offline, no APNs plumbing, no server knowledge of when you wake — but it
  can only speak from the last sync the phone did, so on a morning where WHOOP has not
  synced it either says nothing or says something stale.
- **Server push (this bean):** the backend computes the call at send time from fresh
  data, and can stay silent when the data is not fresh. Costs APNs plumbing and means
  the server holds a schedule for each athlete.

Decide this deliberately rather than by whichever gets built first. The freshness
guard is the crux — see [[iron-trainer-00ww]].

## Summary of Changes

The paired phone requests a local refresh at the chosen time and checks while active. The server checks the active plan, latest WHOOP job and scored wake date, then claims the date once per athlete. The phone displays the returned call and reason immediately. ADR 0084 describes the timing and delivery trade-offs.

The simulator showed Daily readiness enabled at 05:30 using a fixture. All 88 iOS tests passed. No physical iPhone was available in xcdevice. The overnight trial remains open with steps in [the iOS guide](../ios/README.md#physical-iphone-check).
