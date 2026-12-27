# 0080: Archive import does not read files older than the history limit

- Status: Accepted
- Date: 2026-12-26

## Context

The Strava archive import (ADR 0039) opened the FIT, GPX or TCX file of every activity. The same
import then deleted the activities older than `irontrainer.history-years`. Reading files is most
of the import time, so an archive of ten years paid for five years of work that was thrown away.

## Decision

- An import computes its cutoff date once. The parser and the prune both use it.
- The parser does not open the file of an activity dated before the cutoff. The activity stays in
  the import with its CSV values, so the upsert, the prune and their counts work as before.
- Only a date that the parser understood counts as before the cutoff. Any other date text is
  stored as it came and compared by the database, so its file is still read.
- `with_streams` counts the activities whose file was read and had power. Files that were not read
  are not counted, because nothing knows whether they had power.
- `history-years` 0 keeps all history, so every file is read.

## Consequences

- Stored activities and fitness history are the same as before.
- `with_streams` is lower than before for an archive that reaches past the limit. The web app is
  its only reader, and it now also shows how many old activities were pruned.
- An athlete with less history than the limit gains nothing.
- Exports whose dates are not in English gain nothing, because those dates are not understood.
- An import that runs past midnight prunes by the day it started. The next sync or import removes
  the one day in between.
