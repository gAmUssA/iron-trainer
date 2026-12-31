# 0090 — Use recorded local dates for HealthKit recovery

Date: 2026-12-31
Status: Accepted
Bean: iron-trainer-g0tz

Supersedes the date calculation in [0050](0050-healthkit-night-assembler.md) and the read boundary in [0051](0051-native-healthkit-ingest-and-delivery.md).

## Context

New York sleep from 23:00 to 07:00 in July appears as 12:00 to 20:00 in Tokyo.
Grouping those stages on Tokyo time splits the night at 15:00. Pairing while
away can repeat that mistake across the entire 180-day backfill.

## Decision

Use each sample's HealthKit time zone identifier when valid. Otherwise use
the calendar captured at sync start. Assign sleep starting at or after 15:00
to the following local date. Group daily measurements by local start date.
Keep absolute timestamps for duration, overlap and overnight gauge selection.

Represent equal dates with the same midnight in the sync calendar so sources
still compete for one record per date. Keep that calendar's zone with the
record when formatting both `sleepEnd` and `date`. A phone zone change during
upload cannot change either field.

Read 48 hours before the oldest eligible midnight. The prior day's 15:00
boundary can be 9 hours plus up to 26 hours of zone difference earlier.
Discard earlier dates after assembly, preserving the existing upload window.

## Consequences

The server receives the same date-only schema. The next sync recomputes
dates in its normal window. This change does not force a historical replay
or delete previously uploaded rows. Sources without usable zone metadata
can still split a night after travel.
