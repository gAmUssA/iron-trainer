import assert from "node:assert/strict";
import { test } from "node:test";
import { countCell, coverageNote, hasSessions, splitBars, type IntensitySplitWeek } from "./intensity.ts";

const week = (over: Partial<IntensitySplitWeek>): IntensitySplitWeek => ({
  week_start: "2026-03-02", in_progress: false, status: "ok",
  easy: 4, moderate: 1, hard: 0, unclassified: 0,
  easy_pct: 80, moderate_pct: 20, hard_pct: 0, ...over,
});
const none = { easy_pct: null, moderate_pct: null, hard_pct: null };

test("a week with a split is drawn from its shares and has no placeholder", () => {
  const [bar] = splitBars([week({})]);
  assert.equal(bar.label, "03-02");
  assert.equal(bar.easy_pct, 80);
  assert.equal(bar.no_split, null);
});

test("a week without enough data gets the placeholder and no shares", () => {
  const [bar] = splitBars([week({ status: "insufficient_data", easy: 1, moderate: 0, ...none })]);
  assert.equal(bar.no_split, 100);
  assert.equal(bar.easy_pct, null);
});

test("a week without sessions stays empty, and the current week is marked", () => {
  const [empty, current] = splitBars([
    week({ status: "no_sessions", easy: 0, moderate: 0, ...none }),
    week({ in_progress: true }),
  ]);
  assert.equal(empty.no_split, null);
  assert.equal(current.label, "03-02*");
});

test("hasSessions counts weeks with unusable data but not empty weeks", () => {
  assert.equal(hasSessions([]), false);
  assert.equal(hasSessions([week({ status: "no_sessions" })]), false);
  assert.equal(hasSessions([week({ status: "insufficient_data" })]), true);
});

test("the coverage note states what was left out", () => {
  assert.equal(coverageNote([week({}), week({ unclassified: 2 })]),
    "2 of 12 swim, bike and run sessions had no usable intensity data and are left out of the split.");
  assert.equal(coverageNote([week({})]), "All 5 swim, bike and run sessions had usable intensity data.");
});

test("a count shows a share only when the week has a split", () => {
  assert.equal(countCell(4, 66.7), "4 (67%)");
  assert.equal(countCell(4, null), "4");
});
