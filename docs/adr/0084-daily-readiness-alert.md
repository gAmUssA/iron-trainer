# 0084 Daily readiness alerts

**Status** Accepted

**Date** 2026-12-29

## Context

The [morning brief](0018-checkin-feel-and-notifications.md) can schedule a week of plan summaries. A readiness recommendation can change overnight. Only the backend knows whether WHOOP returned a scored recovery and whether the active plan still has a workout. Its usual 10 am sync misses early sessions.

## Decision

Keep opt-in and wall-clock time on the paired iPhone. Request an iOS background refresh at the selected time and check on activation. Within 30 minutes of that time, ask the server for an exclusive claim. Present the answer immediately as a local notification. Never schedule a recommendation in advance. APNs would let a server initiate delivery more precisely but requires device registration, credentials and storing schedules. The local approach preserves the existing notification model and avoids background Strava access.

The authenticated POST to `/api/metrics/readiness/alert?zone=America/New_York` uses server time in the phone's zone. Require a planned training session on the active plan and a connected WHOOP account. If today's sync has yet to run, submit the existing incremental job. Return 202 during sync and 204 for silence. Only the latest successful job can attest to today's scored wake date. An older job format, archive import or retained score cannot establish freshness.

Manual synchronous WHOOP syncs now record their outcome in the same job history. They return 409 if a sync is already active. The async route continues returning the existing job in that case.

Compute the [usual call](0016-daily-readiness-call.md) for that date. WHOOP gates delivery. The algorithm still uses training load and separate daily recovery data. Suppress a call influenced by a previous night's recovery. A REST recommendation on a planned training day is actionable.

## Consequences

A 200 response contains the local day and readiness object. V16 stores the last claimed date under an athlete row lock. A dropped response or failed display costs that day's alert. Multiple phones, time edits and re-pairing cannot reclaim the date. Older clients keep their existing GET contract. Older servers leave the new switch silent.

iOS may delay or skip background work. Offline phones, late wakes, expired tasks and unscored nights can all mean silence. The independent morning brief retains its own opt-in and rest-day content.
