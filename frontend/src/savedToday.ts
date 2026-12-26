import type {
  AppStatus,
  AthleteResponse,
  PlanResponse,
  PlannedWorkout,
} from "./api";

const TODAY_KEY = "iron-today";
const SIGN_IN_KEY = "iron-signed-in-at";
/** Raise this when SavedToday changes shape; other versions are deleted. */
const VERSION = 1;
const DAY_MS = 86_400_000;
/** Also Strava's limit for cached data (ADR 0007). */
const MAX_AGE_MS = 7 * DAY_MS;
/** The session cookie lasts 14 days (SessionCookie.java); stop an hour early. */
const SESSION_MS = 14 * DAY_MS - 3_600_000;

/** The description is left out because it names heart-rate zones. */
type Workout = Pick<PlannedWorkout, "id" | "date" | "sport" | "title" | "duration_s" | "intensity">;

/** The race and the next planned sessions, kept in this browser. Never add health data (ADR 0078). */
export interface SavedToday {
  version: number;
  athleteId: number;
  savedAt: number;
  authRequired: boolean;
  race: AppStatus["race"];
  /** Null without a plan; otherwise the days from savedAt to the age limit. */
  workouts: Workout[] | null;
}

export interface LiveToday {
  /** When the requests started, so the label never claims newer data. */
  fetchedAt: number;
  athlete: AthleteResponse | null;
  plan: PlanResponse | null;
}

type Store = Pick<Storage, "getItem" | "setItem" | "removeItem">;

/** Local calendar day as YYYY-MM-DD, the form workout dates use. */
export function localDay(ms: number): string {
  const d = new Date(ms);
  const p = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

/** Null when the browser blocks storage, which even reading the property can throw. */
function browserStore(): Store | null {
  try {
    return window.localStorage;
  } catch {
    return null;
  }
}

function remove(store: Store | null, ...keys: string[]) {
  try {
    for (const key of keys) store?.removeItem(key);
  } catch {
    /* blocked storage holds nothing to remove */
  }
}

/** Deletes the saved day but keeps the sign-in time. */
export function forgetToday(store = browserStore()) {
  remove(store, TODAY_KEY);
}

/** For logout and for any answer that the visitor is not signed in. */
export function forgetSession(store = browserStore()) {
  remove(store, TODAY_KEY, SIGN_IN_KEY);
}

/** Records a new session. The cookie is hidden from scripts, so this is how its end is known. */
export function markSignedIn(now = Date.now(), store = browserStore()) {
  remove(store, TODAY_KEY);
  try {
    store?.setItem(SIGN_IN_KEY, String(now));
  } catch {
    remove(store, SIGN_IN_KEY);
  }
}

function sessionLive(store: Store, now: number): boolean {
  const at = Number(store.getItem(SIGN_IN_KEY) ?? NaN);
  return at <= now && now < at + SESSION_MS;
}

function wellFormed(s: SavedToday): boolean {
  return (
    s.version === VERSION &&
    Number.isInteger(s.athleteId) &&
    Number.isFinite(s.savedAt) &&
    typeof s.authRequired === "boolean" &&
    typeof s.race?.name === "string" &&
    typeof s.race.date === "string" &&
    (s.workouts === null || Array.isArray(s.workouts))
  );
}

/** The saved day if it may be shown now. Anything else is deleted. */
export function readSavedToday(now = Date.now(), store = browserStore()): SavedToday | null {
  if (!store) return null;
  try {
    const text = store.getItem(TODAY_KEY);
    if (text === null) return null;
    const saved = JSON.parse(text) as SavedToday;
    const age = now - saved.savedAt;
    if (wellFormed(saved) && age >= 0 && age < MAX_AGE_MS && (!saved.authRequired || sessionLive(store, now))) {
      return saved;
    }
  } catch {
    /* unreadable: deleted below */
  }
  forgetToday(store);
  return null;
}

export interface Opening {
  saved: SavedToday | null;
  /** Set when this page load is the return from a Strava sign-in. */
  signedInAt: number | null;
}

/** What to show before the server answers. A return from sign-in may be a new athlete, so it shows nothing. */
export function openSavedToday(search: string, now = Date.now(), store = browserStore()): Opening {
  if (!new URLSearchParams(search).has("connected")) {
    return { saved: readSavedToday(now, store), signedInAt: null };
  }
  forgetSession(store);
  return { saved: null, signedInAt: now };
}

/** Keeps the saved day only if the server says the same athlete is signed in. */
export function confirmSaved({ saved, signedInAt }: Opening, status: AppStatus, store = browserStore()): SavedToday | null {
  if (!status.authenticated || (saved && saved.athleteId !== status.athlete_id)) {
    forgetSession(store);
    return null;
  }
  if (signedInAt !== null) markSignedIn(signedInAt, store);
  return saved;
}

/** Saves the race and the next planned sessions. */
export function saveToday(status: AppStatus, live: LiveToday, store = browserStore()) {
  const { fetchedAt } = live;
  if (!store || !status.authenticated || status.athlete_id == null || !live.athlete) return;
  try {
    if (status.auth_required && !sessionLive(store, fetchedAt)) return;
    const from = localDay(fetchedAt);
    const to = localDay(fetchedAt + MAX_AGE_MS);
    const saved: SavedToday = {
      version: VERSION,
      athleteId: status.athlete_id,
      savedAt: fetchedAt,
      authRequired: status.auth_required,
      race: status.race,
      workouts: live.plan?.plan
        ? live.plan.workouts
            .filter((w) => w.date >= from && w.date <= to)
            .map(({ id, date, sport, title, duration_s, intensity }) => ({
              id, date, sport, title, duration_s, intensity,
            }))
        : null,
    };
    store.setItem(TODAY_KEY, JSON.stringify(saved));
  } catch {
    // Full storage keeps the previous copy; delete it so it cannot outlive newer data.
    forgetToday(store);
  }
}
