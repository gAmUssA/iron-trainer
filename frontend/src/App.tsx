import { useCallback, useEffect, useRef, useState } from "react";
import {
  api,
  DEFAULT_CHART_DAYS,
  stravaErrorMessage,
  type AppStatus,
  type AthleteResponse,
  type PmcDay,
  type PlanResponse,
  type Readiness,
  type ReadinessToday,
  type RecoveryDay,
  type Trends,
  type WeekCompliance,
  type WeekVolume,
} from "./api";
import { LazyBoundary, lazyChunk } from "./components/LazyBoundary";
import { LoginScreen } from "./components/LoginScreen";
import { PrCards } from "./components/PrCards";
import { ReadinessCard } from "./components/ReadinessCard";
import { NutritionView } from "./components/NutritionView";
import { PlanView } from "./components/PlanView";
import { RaceCard } from "./components/RaceCard";
import { RecoveryCard } from "./components/RecoveryCard";
import { CheckinCard } from "./components/CheckinCard";
import { ConnectCard, HealthIngestCard, ProfileEditor, ZonesCard } from "./components/Setup";
import { AppleLinkCard } from "./components/AppleLinkCard";
import { TestsView } from "./components/TestsView";
import { TodayCall } from "./components/TodayCall";
import { TodaySessionCard } from "./components/TodaySessionCard";
import { SavedTodayView } from "./components/SavedTodayView";
import { prefetchWhenIdle } from "./prefetch";
import { confirmSaved, forgetSession, openSavedToday, saveToday } from "./savedToday";
import { useTheme } from "./theme";
import { useUnits } from "./units";
import { startTour } from "./tour";

// Chart tabs load on demand, so Today does not wait for recharts.
const FitnessTab = lazyChunk(() => import("./components/FitnessTab").then((m) => m.FitnessTab));
const RecoveryTrendsView = lazyChunk(() =>
  import("./components/RecoveryTrendsView").then((m) => m.RecoveryTrendsView));
const WhoopView = lazyChunk(() => import("./components/WhoopView").then((m) => m.WhoopView));

type Tab = "dashboard" | "plan" | "trends" | "recovery" | "whoop" | "nutrition" | "tests" | "settings";

const TABS: { id: Tab; label: string }[] = [
  // id stays "dashboard" (state/deep-link stability); label is the IA-overhaul
  // rename to "Today" (bean 6xpm / uywr).
  { id: "dashboard", label: "Today" },
  { id: "plan", label: "Training Plan" },
  { id: "trends", label: "Fitness" },
  { id: "recovery", label: "Recovery" },
  { id: "whoop", label: "WHOOP" },
  { id: "nutrition", label: "Nutrition" },
  { id: "tests", label: "Tests" },
  { id: "settings", label: "Settings" },
];

/** The tab lives in the URL hash, so reload and Back keep your place. */
function tabFromHash(): Tab {
  const id = window.location.hash.slice(1);
  return TABS.find((t) => t.id === id)?.id ?? "dashboard";
}
const setTab = (tab: Tab) => { window.location.hash = tab; };

function daysUntil(dateStr: string): number {
  const race = new Date(dateStr + "T00:00:00");
  return Math.ceil((race.getTime() - Date.now()) / (1000 * 60 * 60 * 24));
}
function fmtRaceDate(dateStr: string): string {
  return new Date(dateStr + "T00:00:00").toLocaleDateString(undefined, {
    weekday: "short", month: "short", day: "numeric",
  });
}

interface SeriesRequest { range: number; id: number }

/** Orders one chart's requests, whoever sends them: a response or failure counts
 * only if its range is still selected and nothing newer is on screen. */
function useSeriesRequests() {
  const series = useRef({ range: DEFAULT_CHART_DAYS, started: 0, shown: 0 });
  const [error, setError] = useState<string | null>(null);
  const begin = useCallback((range = series.current.range): SeriesRequest => {
    series.current.range = range;
    return { range, id: ++series.current.started };
  }, []);
  const isCurrent = useCallback(
    (req: SeriesRequest) => req.range === series.current.range && req.id >= series.current.shown,
    [],
  );
  const accept = useCallback((req: SeriesRequest) => {
    if (!isCurrent(req)) return false;
    series.current.shown = req.id;
    setError(null);
    return true;
  }, [isCurrent]);
  const fail = useCallback((req: SeriesRequest, e: unknown) => {
    if (isCurrent(req)) setError(String(e));
  }, [isCurrent]);
  return { begin, accept, fail, error };
}

export default function App() {
  const { theme, toggle } = useTheme();
  const { unit, toggle: toggleUnit } = useUnits();
  const [tab, setTabState] = useState<Tab>(tabFromHash);
  useEffect(() => {
    const sync = () => setTabState(tabFromHash());
    window.addEventListener("hashchange", sync);
    return () => window.removeEventListener("hashchange", sync);
  }, []);
  const [status, setStatusState] = useState<AppStatus | null>(null);
  const [opening] = useState(() => openSavedToday(window.location.search));
  const [saved, setSaved] = useState(opening.saved);
  const setStatus = useCallback((s: AppStatus) => {
    setStatusState(s);
    setSaved(confirmSaved(opening, s));
  }, [opening]);
  const [athlete, setAthlete] = useState<AthleteResponse | null>(null);
  const [pmc, setPmc] = useState<PmcDay[]>([]);
  const [pmcTotal, setPmcTotal] = useState(0);
  const [pmcRange, setPmcRange] = useState(DEFAULT_CHART_DAYS);
  const [trendsRange, setTrendsRange] = useState(DEFAULT_CHART_DAYS);
  const [weekly, setWeekly] = useState<WeekVolume[]>([]);
  const [trends, setTrends] = useState<Trends | null>(null);
  const [readiness, setReadiness] = useState<Readiness | null>(null);
  const [todayCall, setTodayCall] = useState<ReadinessToday | null>(null);
  const [recovery, setRecovery] = useState<RecoveryDay[]>([]);
  const [plan, setPlan] = useState<PlanResponse | null>(null);
  const [compliance, setCompliance] = useState<WeekCompliance[]>([]);
  const [loadError, setError] = useState<string | null>(null);
  const { begin: beginPmc, accept: acceptPmc, fail: failPmc, error: pmcError } = useSeriesRequests();
  const {
    begin: beginTrends, accept: acceptTrends, fail: failTrends, error: trendsError,
  } = useSeriesRequests();
  // Kept apart so a full load that skipped a chart cannot clear that chart's error.
  const error = loadError ?? pmcError ?? trendsError;
  const [stravaNotice, setStravaNotice] = useState<string | null>(null);

  // Surface the OAuth outcome the backend redirected us back with, then clean the URL.
  useEffect(() => {
    const q = new URLSearchParams(window.location.search);
    const err = q.get("strava_error");
    if (err) setStravaNotice(stravaErrorMessage(err));
    if (err || q.get("connected")) {
      window.history.replaceState({}, "", window.location.pathname + window.location.hash);
    }
    // WHOOP's callback lands on the dashboard, where its outcome is invisible.
    // Open the tab that owns the connection so the result is where the user
    // just was; WhoopView consumes the param and cleans the URL itself.
    if (q.get("whoop_connected") || q.get("whoop_error")) {
      setTab("whoop");
    }
  }, []);

  // Must not depend on the selected ranges: a new identity re-runs the first load.
  const loadData = useCallback(async () => {
    const fetchedAt = Date.now();
    const pmcReq = beginPmc();
    const trendsReq = beginTrends();
    const [a, p, w, t, r, rt, rec, pl, comp] = await Promise.all([
      api.athlete(),
      api.pmc(pmcReq.range),
      api.weekly(),
      api.trends(trendsReq.range),
      api.readiness(),
      // Best-effort: the banner is optional garnish — a transient failure (or
      // an older backend without the endpoint) must not reject the whole load.
      api.readinessToday().catch(() => null),
      // Optional pipeline: absence of recovery data must not break the load.
      api.recovery().catch(() => ({ days: [] as RecoveryDay[] })),
      api.plan(),
      api.compliance(),
    ]);
    setAthlete(a);
    if (acceptPmc(pmcReq)) {
      setPmc(p.days);
      setPmcTotal(p.total_days);
    }
    setWeekly(w.weeks);
    if (acceptTrends(trendsReq)) setTrends(t);
    setReadiness(r);
    setTodayCall(rt);
    setRecovery(rec.days);
    setPlan(pl);
    setCompliance(comp.weeks);
    return { fetchedAt, athlete: a, plan: pl };
  }, [beginPmc, acceptPmc, beginTrends, acceptTrends]);

  // Range changes refetch only the affected series — no full dashboard reload.
  const changePmcRange = useCallback((days: number) => {
    setPmcRange(days);
    const req = beginPmc(days);
    api.pmc(days)
      .then((r) => {
        if (!acceptPmc(req)) return; // stale response
        setPmc(r.days);
        setPmcTotal(r.total_days);
      })
      .catch((e) => failPmc(req, e));
  }, [beginPmc, acceptPmc, failPmc]);
  const changeTrendsRange = useCallback((days: number) => {
    setTrendsRange(days);
    const req = beginTrends(days);
    api.trends(days)
      .then((t) => {
        if (!acceptTrends(req)) return; // stale response
        setTrends(t);
      })
      .catch((e) => failTrends(req, e));
  }, [beginTrends, acceptTrends, failTrends]);

  // Post-action refreshes (sync, save, plan changes) are fire-and-forget from the
  // child components, so errors must be caught HERE or they vanish as unhandled
  // rejections and the UI silently keeps stale data.
  const safeLoad = useCallback(() => {
    loadData()
      .then((live) => {
        setError(null);
        if (status) saveToday(status, live);
      })
      .catch((e) => setError(String(e)));
  }, [loadData, status]);

  const reload = useCallback(() => {
    const st = api.status();
    Promise.all([st, loadData(), st.then(setStatus)])
      .then(([s, live]) => {
        setError(null);
        saveToday(s, live);
      })
      .catch((e) => setError(String(e)));
  }, [loadData, setStatus]);

  useEffect(() => {
    // Data starts alongside status to save a round trip. A signed-out visitor's
    // data calls 401, so a data error only counts once status allows the data.
    const st = api.status();
    const data = loadData();
    st.then((s) => {
      setStatus(s);
      return data.then((live) => saveToday(s, live), () => undefined); // reported below
    }).catch((e) => setError(String(e)));
    data.catch((e) =>
      st.then(
        (s) => {
          if (!s.auth_required || s.authenticated) setError(String(e));
        },
        () => undefined,
      ),
    );
  }, [loadData, setStatus]);

  const dataArrived = athlete != null;
  useEffect(() => {
    if (dataArrived) {
      prefetchWhenIdle([FitnessTab.prefetch, RecoveryTrendsView.prefetch, WhoopView.prefetch]);
    }
  }, [dataArrived]);

  function launchTour() {
    setTab("dashboard");
    window.setTimeout(startTour, 350);
  }

  async function logout() {
    forgetSession();
    await api.logout();
    window.location.reload();
  }

  // The plan records the weekly-hours target it was generated for; changing the
  // target does NOT rebuild the plan (that would discard completion history), so
  // surface the mismatch and point at Generate instead.
  const planBaseHours = plan?.plan?.base_weekly_hours;
  const targetHours = athlete?.profile.weekly_hours_target;
  const hoursMismatch =
    planBaseHours != null && targetHours != null && Math.abs(planBaseHours - targetHours) > 0.05;
  const hoursBanner = hoursMismatch ? (
    <div className="card stale-banner" role="status">
      <span>
        Your plan was built for <b>{planBaseHours} h/week</b>, but your target is now{" "}
        <b>{targetHours} h/week</b>. Regenerate the plan (Training Plan tab) to apply it. That
        replaces the current plan and its completion history.
      </span>
    </div>
  ) : null;

  // Login gate (only when the server requires auth and nobody is signed in).
  if (status && status.auth_required && !status.authenticated) {
    return <LoginScreen status={status} notice={stravaNotice} />;
  }

  const race = status?.race ?? saved?.race;
  const savedWorkouts = athlete === null ? saved?.workouts : null;

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <div className="brand-bars" aria-hidden>
            <span className="b1" />
            <span className="b2" />
            <span className="b3" />
          </div>
          <h1 className="brand-name">Iron Trainer</h1>
        </div>
        <div className="topbar-right">
          <button
            className="btn tiny"
            onClick={toggleUnit}
            title={`Distance units: ${unit} (tap to switch)`}
            aria-label={`Distance units: ${unit}. Switch`}
          >
            {unit}
          </button>
          <button
            className="btn tiny"
            onClick={toggle}
            title={theme === "dark" ? "Switch to light theme" : "Switch to dark theme"}
          >
            {theme === "dark" ? "Light" : "Dark"}
          </button>
          <button className="btn tiny" onClick={launchTour} title="Guided tour of the app">
            Tour
          </button>
          {status?.auth_required && status.authenticated && (
            <button className="btn tiny" onClick={logout} title="Sign out">
              Logout
            </button>
          )}
          {race && (
            <div className="countdown" id="tour-countdown">
              <span className="race-name">
                {race.name} · {fmtRaceDate(race.date)}
              </span>
              <span className="days">
                <span className="n">{daysUntil(race.date)}</span> <span className="lbl">days to go</span>
              </span>
            </div>
          )}
        </div>
      </header>

      <nav className="tabs" id="tour-nav" aria-label="Main">
        {TABS.map((t) => (
          <a
            key={t.id}
            href={`#${t.id}`}
            className={`tab${tab === t.id ? " active" : ""}`}
            aria-current={tab === t.id ? "page" : undefined}
          >
            {t.label}
            <span className="tab-underline" />
          </a>
        ))}
      </nav>

      <main className="content">
        {error && (
          <div className="card error" role="alert">
            Could not load your data: {error}{" "}
            <button className="btn tiny" onClick={reload}>Try again</button>
          </div>
        )}
        {!athlete && !error && !(savedWorkouts && tab === "dashboard") && ["dashboard", "plan", "trends", "settings"].includes(tab) && (
          <div className="card" role="status">Loading your training data…</div>
        )}
        {stravaNotice && (
          <div className="card error" role="alert">
            {stravaNotice}
            <button className="btn tiny" style={{ marginLeft: 12 }} onClick={() => setStravaNotice(null)}>
              Dismiss
            </button>
          </div>
        )}

        {tab === "dashboard" && (
          <div className="tab-panel">
            {saved && savedWorkouts && (
              <SavedTodayView
                savedAt={saved.savedAt}
                workouts={savedWorkouts}
                failed={error !== null}
                onOpenPlan={() => setTab("plan")}
              />
            )}
            {todayCall && <TodayCall readiness={todayCall} />}
            {plan?.plan && (
              <TodaySessionCard workouts={plan.workouts} onOpenPlan={() => setTab("plan")} />
            )}
            {athlete && (
              // Thin sync-status line replacing the ConnectCard (moved to Settings).
              // Uses athlete.connected — already in hand, no extra API call.
              <div className="sync-line" id="tour-setup">
                <span className={`status-dot${athlete.connected ? " ok" : ""}`} />
                {athlete.connected ? (
                  <span>
                    Strava connected{athlete.profile.name ? ` · ${athlete.profile.name}` : ""}.{" "}
                    <button type="button" className="linklike" onClick={() => setTab("settings")}>
                      Manage and sync in Settings
                    </button>
                  </span>
                ) : (
                  <span>
                    Strava not connected.{" "}
                    <button type="button" className="linklike" onClick={() => setTab("settings")}>
                      Set it up in Settings
                    </button>
                  </span>
                )}
              </div>
            )}
            {readiness && status && (
              <ReadinessCard readiness={readiness} raceName={status.race.name} />
            )}
            {trends && <PrCards prs={trends.insights.prs} />}
            {recovery.length > 0 && <RecoveryCard days={recovery} />}
            {plan?.plan && <CheckinCard onDone={safeLoad} />}
          </div>
        )}

        {/* Fitness — "am I getting fitter?" PMC + sport trends. (Race readiness
            and personal records live on the Today tab; tests have their own tab.) */}
        {tab === "trends" && (
          <div className="tab-panel">
            <LazyBoundary>
              <FitnessTab
                pmc={pmc}
                pmcTotal={pmcTotal}
                pmcRange={pmcRange}
                onPmcRange={changePmcRange}
                trends={trends}
                weekly={weekly}
                trendsRange={trendsRange}
                onTrendsRange={changeTrendsRange}
                connected={athlete?.connected ?? false}
                onSynced={safeLoad}
              />
            </LazyBoundary>
          </div>
        )}

        {/* Recovery — "am I recovering?" HRV/RHR, sleep, weight, load, vitals.
            Self-fetches recovery history (seq-guarded) via its own RangePicker. */}
        {tab === "recovery" && (
          <div className="tab-panel">
            <LazyBoundary>
              <RecoveryTrendsView />
            </LazyBoundary>
          </div>
        )}

        {/* WHOOP — export-ZIP upload + overlay vs Apple Health / Strava load. */}
        {tab === "whoop" && (
          <div className="tab-panel">
            <LazyBoundary>
              <WhoopView />
            </LazyBoundary>
          </div>
        )}

        {tab === "plan" && status && plan && (
          <div className="tab-panel">
            {hoursBanner}
            <PlanView
              plan={plan}
              compliance={compliance}
              anthropicReady={status.anthropic_configured}
              onChanged={safeLoad}
            />
          </div>
        )}

        {tab === "nutrition" && (
          <div className="tab-panel">
            <NutritionView
              anthropicReady={status?.anthropic_configured ?? false}
              hasBodyWeight={!!athlete?.profile.body_weight_kg}
              onGoToSettings={() => setTab("settings")}
            />
          </div>
        )}

        {tab === "tests" && (
          <div className="tab-panel">
            <TestsView profile={athlete?.profile ?? null} onChanged={safeLoad} />
          </div>
        )}

        {tab === "settings" && athlete && (
          <div className="tab-panel">
            {hoursBanner}
            {status && <ConnectCard status={status} athlete={athlete} onSynced={safeLoad} />}
            <AppleLinkCard />
            {status && <RaceCard status={status} onChanged={reload} />}
            <div className="grid-2">
              <ProfileEditor profile={athlete.profile} onSaved={safeLoad} />
              <ZonesCard thresholdHr={athlete.profile.threshold_hr} maxHr={athlete.profile.max_hr} />
            </div>
            <HealthIngestCard />
          </div>
        )}
      </main>

      <footer className="app-footer">
        <a href="https://www.strava.com" target="_blank" rel="noopener noreferrer" aria-label="Powered by Strava">
          <img src="/strava/powered_by_strava.svg" alt="Powered by Strava" height="20" />
        </a>
      </footer>
    </div>
  );
}
