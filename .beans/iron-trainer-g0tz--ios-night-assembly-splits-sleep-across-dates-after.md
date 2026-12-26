---
# iron-trainer-g0tz
title: iOS night assembly splits sleep across dates after long-distance travel
status: todo
type: bug
created_at: 2026-12-26T20:43:13Z
updated_at: 2026-12-26T20:43:13Z
---

Epic: iron-trainer-f36g. Found while fixing iron-trainer-gpy6.

NightAssembler assigns samples to nights in the phone's current time zone. After a flight of roughly 8 hours or more, home nights cross the 15:00 boundary (New York 23:00-07:00 is Tokyo 12:00-20:00), so each one is split over two dates and re-sent that way. A 180-day sync made while away (new pairing) does it to the whole history.

- [ ] Assign each sample by the time zone it was recorded in (HKMetadataKeyTimeZone, where the source sets it)
- [ ] Check whether HealthIngestClient.dayFormatter keeps the old time zone when the zone changes while the app is running
