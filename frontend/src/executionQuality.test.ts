import assert from "node:assert/strict";
import { test } from "node:test";
import {
  aerobicNote, driftNote, easyDetail, easyHeadline, easyNumbers, keyDetail, keyHeadline, resultLabel,
  unavailableText,
} from "./executionQuality.ts";

const EASY = {
  hr_limit: 143, easy: 12, too_hard: 4, too_hard_faster_pace: 3, too_hard_planned_pace: 1, unknown: 2, recent: [],
};
const KEY = { on_target: 5, too_easy: 1, too_hard: 0, short: 1, skipped: 2, unknown: 3, recent: [] };
const NONE = { on_target: 0, too_easy: 0, too_hard: 0, short: 0, skipped: 0, unknown: 0, recent: [] };
const SESSION = { date: "2026-06-15", sport: "Run", title: "Long run", result: "easy", reason: null };

test("easy days count only the sessions that could be judged", () => {
  assert.equal(easyHeadline(EASY), "12 of 16 easy sessions averaged 143 bpm or less.");
  assert.equal(easyDetail(EASY),
    "3 runs went over the limit at a faster pace than planned. "
    + "1 run went over the limit without going faster than planned. Heat, hills or fatigue can do that. "
    + "2 could not be judged without heart rate.");
  assert.equal(easyDetail({ ...EASY, too_hard_faster_pace: 0, too_hard_planned_pace: 0, unknown: 0 }), "");
});

test("key sessions list the misses and keep unjudged ones apart", () => {
  assert.equal(keyHeadline(KEY), "5 of 9 key sessions hit the planned effort.");
  assert.equal(keyDetail(KEY), "Missed: 1 too easy, 1 cut short, 2 skipped. 3 more could not be judged.");
  assert.equal(keyDetail({ ...NONE, on_target: 2 }), "");
});

test("key sessions that nothing could judge are not reported as misses", () => {
  const unknown = { ...NONE, unknown: 1 };
  assert.equal(keyHeadline(unknown), "1 key session, and session averages could not judge any.");
  assert.equal(keyDetail(unknown), "");
});

test("the aerobic note says how many runs it used and when the band is an estimate", () => {
  const pace = {
    hr_low: 131, hr_high: 141, runs_total: 20, runs_without_hr: 1, runs_used: 6, weeks: [],
    change_pct: null, verdict: "insufficient data" as const,
  };
  assert.match(aerobicNote(pace, "lthr"), /^Uses 6 of 20 runs\..* 1 run had no heart rate\.$/);
  assert.match(aerobicNote(pace, "max_hr"), /estimated from your max heart rate/);
});

test("drift is always described as unavailable, with the sessions it would cover", () => {
  assert.match(unavailableText("no_in_session_hr"), /^Not available\..*only session averages are stored\.$/);
  assert.match(driftNote(6), /^6 long sessions in this period would qualify/);
  assert.equal(driftNote(0), "");
});

test("a session that was not judged says why", () => {
  assert.deepEqual(resultLabel(SESSION), { text: "Easy", tone: "good" });
  assert.deepEqual(resultLabel({ ...SESSION, result: "unknown", reason: "swim_rest" }),
    { text: "Not judged: swim averages can include rest", tone: "neutral" });
  assert.deepEqual(resultLabel({ ...SESSION, result: "unknown", reason: "new_code" }),
    { text: "Not judged: new_code", tone: "neutral" });
});

test("session numbers leave out what was not recorded", () => {
  const pace = (s: number) => `${s} s/km`;
  const s = { ...SESSION, avg_hr: 140, pace: 330, faster_than_planned: false };
  assert.equal(easyNumbers(s, pace), "140 bpm · 330 s/km");
  assert.equal(easyNumbers({ ...s, avg_hr: null, pace: null }, pace), "");
});
