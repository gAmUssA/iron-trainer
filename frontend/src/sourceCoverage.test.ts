import assert from "node:assert/strict";
import { test } from "node:test";
import {
  dayCells, explanations, headline, openRuns, runDates, runLabel, syncLine, valueLabel,
} from "./sourceCoverage.ts";
import type { CoverageRun, SourceCoverage } from "./sourceCoverageApi.ts";

const run = (from: string, to: string, days: number, state: CoverageRun["state"], missing: string[] = []) =>
  ({ from, to, days, state, missing });
const RUNS = [
  run("2026-07-01", "2026-07-01", 1, "before_start"),
  run("2026-07-02", "2026-07-03", 2, "recorded"),
  run("2026-07-04", "2026-07-04", 1, "none"),
  run("2026-07-05", "2026-07-05", 1, "partial", ["sleep", "hrv"]),
  run("2026-07-06", "2026-07-07", 2, "unchecked"),
  run("2026-07-08", "2026-07-08", 1, "today"),
];
const WHOOP: SourceCoverage = {
  source: "whoop", connection: "connected", last_sync: "2026-07-06T10:00:00Z", failed_sync: null,
  first_day: "2026-07-02", counts: { recorded: 2, partial: 1, none: 1, unchecked: 2 }, runs: RUNS, rows: 3, values: [],
};
const STRAVA: SourceCoverage = { ...WHOOP, source: "strava" };
const ago = () => "2 h ago";

test("the headline counts partial days as days with data", () => {
  assert.equal(headline(WHOOP), "3 of 6 days have data.");
  assert.equal(headline(STRAVA), "3 of 6 days have an activity.");
});

test("a source without data is not described as a gap", () => {
  const none = { recorded: 0, partial: 0, none: 0, unchecked: 0 };
  assert.equal(headline({ ...WHOOP, first_day: null, counts: none }), "Nothing from WHOOP is stored yet.");
  assert.equal(headline({ ...WHOOP, counts: none }), "No finished days to check in this period.");
  assert.deepEqual(explanations({ ...WHOOP, first_day: null, counts: none }), []);
});

test("an empty Strava day is never called missing", () => {
  const text = explanations(STRAVA).join(" ");
  assert.match(text, /^1 day has no activity\. Strava looks the same after a rest day/);
  assert.doesNotMatch(text, /missing/i);
});

test("days that were never read are kept apart from empty days", () => {
  assert.deepEqual(explanations(WHOOP), [
    "1 day has no data. WHOOP returned nothing. The strap may have been off, or the day was never scored.",
    "2 days were not covered by any recorded sync. A full re-sync on the WHOOP tab can fill the gap.",
    "1 day has only some of the key values.",
  ]);
});

test("the sync line reports a later failure and a lost connection", () => {
  assert.equal(syncLine(WHOOP, ago), "Last successful sync: 2 h ago.");
  assert.equal(syncLine({ ...WHOOP, failed_sync: "2026-07-07T10:00:00Z", connection: "reconnect" }, ago),
    "Last successful sync: 2 h ago. A sync failed after that, 2 h ago. WHOOP needs to be reconnected.");
  assert.equal(syncLine({ ...WHOOP, source: "apple_health", connection: "push", last_sync: null }, ago),
    "Last received: none on record.");
  assert.equal(syncLine(WHOOP, () => null), "Last successful sync: 2026-07-06.");
});

test("every day gets one cell, in order, starting on its weekday", () => {
  const { offset, cells } = dayCells(RUNS);
  assert.equal(offset, 2); // 2026-07-01 is a Wednesday
  assert.deepEqual(cells.map((c) => c.date), [
    "2026-07-01", "2026-07-02", "2026-07-03", "2026-07-04", "2026-07-05", "2026-07-06", "2026-07-07", "2026-07-08",
  ]);
  assert.equal(cells[2].run.state, "recorded");
  assert.deepEqual(dayCells([]), { offset: 0, cells: [] });
});

test("only incomplete days are listed, newest first, with what they lack", () => {
  const open = openRuns(RUNS);
  assert.deepEqual(open.map((r) => r.state), ["unchecked", "partial", "none"]);
  assert.equal(runDates(open[0]), "2026-07-06 to 2026-07-07 (2 days)");
  assert.equal(runDates(open[1]), "2026-07-05");
  assert.equal(runLabel(open[1], "whoop"), "Partial: no sleep, no HRV");
  assert.equal(runLabel(open[2], "strava"), "No activity recorded");
});

test("an unknown code from a newer backend is shown as it is", () => {
  assert.equal(valueLabel("new_value"), "new_value");
  assert.equal(runLabel(run("2026-07-05", "2026-07-05", 1, "partial", ["x"]), "whoop"), "Partial: x");
});
