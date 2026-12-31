---
# iron-trainer-g0tz
title: iOS night assembly splits sleep across dates after long-distance travel
status: completed
type: bug
priority: normal
created_at: 2026-12-26T20:43:13Z
updated_at: 2026-12-31T06:55:47Z
---

Epic: iron-trainer-f36g. Found while fixing iron-trainer-gpy6.

NightAssembler assigns samples to nights in the phone's current time zone. After a flight of roughly 8 hours or more, home nights cross the 15:00 boundary (New York 23:00-07:00 is Tokyo 12:00-20:00), so each one is split over two dates and re-sent that way. A 180-day sync made while away (new pairing) does it to the whole history.

- [x] Assign each sample by the time zone it was recorded in (HKMetadataKeyTimeZone, where the source sets it)
- [x] Check whether HealthIngestClient.dayFormatter keeps the old time zone when the zone changes while the app is running

## Summary of Changes

Both HealthKit read paths preserve valid recording zones. Sleep uses a wall-clock cutoff and daily gauges use local dates. Reads include 48 hours of context before the first posted date. See [ADR 0090](../docs/adr/0090-recorded-healthkit-dates.md).

Synthetic New York history synced in Tokyo produced 182 dates and a 2.5-hour final night before the fix. The same history with recording metadata now yields 181 dates and 7.5 hours. Missing or malformed metadata falls back to the sync zone.

A Foundation probe changing NSTimeZone.default from New York to Tokyo moved the old formatter output from July 20 to July 21. Pinning the formatter to the assembled record prevents that shift. Signed simulator suite passed 98 tests including JSON dates, both DST changes and date-line boundaries. No new SwiftLint findings.
