# 0091. Keep Strava data out of model requests

- Status: Accepted
- Date: 2026-12-31
- Bean: iron-trainer-k5d0

## Context

This supersedes the §5.3 deferral in [0007](0007-strava-compliance.md).
Activity sync can infer thresholds and weekly hours. Fitness Tests can prefill from an
activity. Stored weeks may contain earlier model output, and projected splits affect
fuel amounts and timing. Removing named load fields alone would leave these paths open.
See the [research](../research/strava-ingestion-and-ai.md) for the outstanding policy questions.

## Decision

Build requests from explicit fields. V19 records manual test entry and a separate
manual weekly goal. The web client marks a test manual only if no activity was selected
and marks hours manual only on an edit. Existing rows and clients omitting the flags
provide no evidence of manual entry. The server trusts these client declarations.

Season and week prompts use the race date, a fresh calendar (week index, start, phase,
recovery and target hours), a matching manual hours goal and current values from
applied manual tests (FTP, threshold HR, run pace and swim CSS). Use six hours when
the goal is unknown. Reconcile and check-in use the same week path. Keep notes,
load, compliance, zones and stored week text outside the prompt.

Nutrition sends weight, gel carbs, sweat rate, distance and numeric fueling targets
by phase computed with standard durations. Local projections still drive fallback,
validation and cache freshness. Rules version 2 invalidates older saved responses.
WHOOP analysis continues to use WHOOP cycles and journal statistics alone.

## Consequences

The model loses training-load context and may suggest a different schedule from
the local plan. Local safety checks and brick rules still apply. Strava login, sync,
charts and readiness continue to work. Restoring load from Apple Health belongs to
iron-trainer-yj6a. This change makes no determination about the scope of §5.3.
