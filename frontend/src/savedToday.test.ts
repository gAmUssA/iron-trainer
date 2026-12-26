import assert from "node:assert/strict";
import { beforeEach, test } from "node:test";
import {
  callFor, confirmSaved, forgetSession, markSignedIn, openSavedToday, readSavedToday, saveToday,
} from "./savedToday.ts";

process.env.TZ = "UTC";
const DAY = 86_400_000;
const NOON = Date.parse("2025-06-10T12:00:00Z");

class FakeStore {
  items = new Map<string, string>();
  full = false;
  getItem(key: string) { return this.items.get(key) ?? null; }
  setItem(key: string, value: string) {
    if (this.full) throw new DOMException("full", "QuotaExceededError");
    this.items.set(key, value);
  }
  removeItem(key: string) { this.items.delete(key); }
}

const status = (athleteId: number | null, authRequired = true) => ({
  version: "1", race: { name: "Race", date: "2025-09-01" }, strava_configured: true,
  anthropic_configured: false, auth_required: authRequired, authenticated: athleteId !== null,
  athlete_id: athleteId,
});
const workout = (id: number, date: string) => ({
  id, date, sport: "Run", title: "Easy", description: null, duration_s: 1800, distance_m: 5000,
  planned_tss: 30, intensity: "easy", steps: [{ secret: 1 }],
});
const live = (fetchedAt = NOON) => ({
  fetchedAt,
  athlete: { connected: true, profile: { name: "Ann", body_weight_kg: 60 } },
  readiness: null,
  todayCall: { status: "ok", call: "rest", level: "red", reasons: ["tired"] },
  recovery: [{ date: "2025-06-10", sleep_h: 7, deep_h: 1, rem_h: 2, hrv_ms: 50, rhr_bpm: 48, weight_kg: 60 }],
  plan: { plan: { id: 1 }, workouts: [workout(1, "2025-06-09"), workout(2, "2025-06-10"), workout(3, "2025-07-01")] },
  trends: null,
}) as any;

let store: FakeStore;
beforeEach(() => { store = new FakeStore(); });
const signInAndSave = () => {
  markSignedIn(NOON, store);
  saveToday(status(7), live(), store);
};

test("a signed-in athlete gets the saved day back", () => {
  signInAndSave();
  const saved = readSavedToday(NOON + 60_000, store);
  assert.equal(saved?.athleteId, 7);
  assert.equal(saved?.savedAt, NOON);
  assert.equal(callFor(saved!, NOON + 60_000)?.call, "rest");
});

test("only what the Today tab shows is saved", () => {
  signInAndSave();
  const text = store.items.get("iron-today")!;
  assert.deepEqual(JSON.parse(text).workouts.map((w: { id: number }) => w.id), [2]);
  assert.ok(!text.includes("secret") && !text.includes("weight_kg") && !text.includes("Ann"));
});

test("the readiness call is dropped on the next day", () => {
  signInAndSave();
  const nextDay = Date.parse("2025-06-11T00:00:01Z");
  const saved = readSavedToday(nextDay, store);
  assert.ok(saved);
  assert.equal(callFor(saved, nextDay), null);
});

test("nothing is saved or shown without a known sign-in", () => {
  saveToday(status(7), live(), store);
  assert.equal(store.items.size, 0);
  signInAndSave();
  store.removeItem("iron-signed-in-at");
  assert.equal(readSavedToday(NOON, store), null);
  assert.equal(store.items.has("iron-today"), false);
});

test("nothing is shown once the session cookie has expired", () => {
  markSignedIn(NOON - 13.9 * DAY, store);
  saveToday(status(7), live(), store);
  assert.ok(readSavedToday(NOON + 60_000, store));
  assert.equal(readSavedToday(NOON + 0.1 * DAY, store), null);
});

test("a copy older than seven days, or from the future, is deleted", () => {
  signInAndSave();
  assert.equal(readSavedToday(NOON + 7 * DAY, store), null);
  signInAndSave();
  assert.equal(readSavedToday(NOON - 1, store), null);
  assert.equal(store.items.has("iron-today"), false);
});

test("a server without sign-in needs no sign-in time", () => {
  saveToday(status(1, false), live(), store);
  assert.equal(readSavedToday(NOON, store)?.athleteId, 1);
});

test("the server's answer decides whether the copy stays", () => {
  signInAndSave();
  const opening = openSavedToday("", NOON, store);
  assert.ok(confirmSaved(opening, status(7), store));
  assert.equal(confirmSaved(opening, status(8), store), null);
  assert.equal(store.items.size, 0);
  signInAndSave();
  assert.equal(confirmSaved(opening, status(null), store), null);
  assert.equal(store.items.size, 0);
});

test("a signed-out answer ends the recorded session even without a copy", () => {
  markSignedIn(NOON, store);
  confirmSaved({ saved: null, signedInAt: null }, status(null), store);
  assert.equal(store.items.size, 0);
});

test("a server that does not name the athlete never confirms a copy", () => {
  signInAndSave();
  const { athlete_id: _, ...old } = status(7);
  assert.equal(confirmSaved(openSavedToday("", NOON, store), old, store), null);
});

test("returning from sign-in shows nothing and starts a new session", () => {
  signInAndSave();
  const opening = openSavedToday("?connected=1", NOON + 1000, store);
  assert.equal(opening.saved, null);
  assert.equal(store.items.size, 0);
  confirmSaved(opening, status(8), store);
  saveToday(status(8), live(NOON + 1000), store);
  assert.equal(readSavedToday(NOON + 2000, store)?.athleteId, 8);
});

test("a load that finishes after logout is not saved", () => {
  signInAndSave();
  forgetSession(store);
  saveToday(status(7), live(), store);
  assert.equal(store.items.size, 0);
});

test("unreadable copies and other versions are deleted", () => {
  signInAndSave();
  const good = JSON.parse(store.items.get("iron-today")!);
  for (const bad of ["{", "null", "[]", "5", JSON.stringify({ ...good, version: 0 }),
    JSON.stringify({ ...good, recovery: null }), JSON.stringify({ ...good, race: null })]) {
    store.setItem("iron-today", bad);
    assert.equal(readSavedToday(NOON, store), null, bad);
    assert.equal(store.items.has("iron-today"), false, bad);
  }
});

test("full storage deletes the older copy instead of keeping it", () => {
  signInAndSave();
  store.full = true;
  saveToday(status(7), live(NOON + 1000), store);
  assert.equal(store.items.has("iron-today"), false);
});
