---
# iron-trainer-8v7o
title: Skip files of activities older than the history limit on archive import
status: completed
type: task
priority: normal
created_at: 2026-12-27T01:02:15Z
updated_at: 2026-12-27T02:22:39Z
---

Part of epic iron-trainer-f36g (10x Win Hunt). StravaArchive opens and parses the FIT/GPX/TCX file of every activity, and the same import then deletes activities older than irontrainer.history-years. Do not open files of activities that the import is certain to delete.

- [x] Compute the cutoff once per import and share it between parsing and pruning
- [x] Skip the files, keep rows and counts
- [x] Read GPX numbers only from power and heart-rate tags (separate commit)
- [x] Tests: boundary day, malformed dates and files, history-years 0, repeated ids, identical stored rows
- [x] Measure old against new, including bad conditions


## Summary of Changes

- One cutoff date per import, used by both the parser and the prune. Files of activities dated before it are not opened. Rows and all other counts are unchanged.
- `with_streams` counts files that were read and had power. The web import message now also shows how many old activities were pruned. ADR 0083.
- GPX: numbers are read only from power and heart-rate tags (separate commit).
- Writing old rows and deleting them again costs about 0.1 s of a 12 s import, so it stays.
- Measured, not done: a hand-written FIT reader, parallel parsing, skipping files of stored activities.
