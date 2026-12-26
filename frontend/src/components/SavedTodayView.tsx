import { Component, useEffect, useState, type ReactNode } from "react";
import { callFor, forgetToday, type SavedToday } from "../savedToday";
import { ReadinessCard } from "./Dashboards";
import { RecoveryCard } from "./RecoveryCard";
import { TodayCall } from "./TodayCall";
import { TodaySessionCard } from "./TodaySessionCard";
import { PrCards } from "./TrendsView";

function savedTime(ms: number): string {
  return new Date(ms).toLocaleString(undefined, {
    weekday: "short", month: "short", day: "numeric", hour: "numeric", minute: "2-digit",
  });
}

/** A saved copy that cannot be drawn is deleted, so it cannot break every visit. */
class DropIfBroken extends Component<{ children: ReactNode }, { broken: boolean }> {
  state = { broken: false };
  static getDerivedStateFromError() {
    return { broken: true };
  }
  componentDidCatch() {
    forgetToday();
  }
  render() {
    return this.state.broken ? null : this.props.children;
  }
}

/** The current time, updated at local midnight so an open page drops yesterday's call. */
function useDay(): number {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const update = () => setNow(Date.now());
    const midnight = new Date(now);
    midnight.setHours(24, 0, 0, 0);
    const timer = window.setTimeout(update, midnight.getTime() - now + 1000);
    document.addEventListener("visibilitychange", update);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", update);
    };
  }, [now]);
  return now;
}

/** The Today tab from the copy in this browser, shown until fresh data arrives (ADR 0078). */
export function SavedTodayView({ saved, failed, onOpenPlan }: {
  saved: SavedToday;
  failed: boolean;
  onOpenPlan: () => void;
}) {
  const now = useDay();
  const call = callFor(saved, now);
  return (
    <DropIfBroken>
      <div className="card stale-banner" role="status">
        <span>
          Saved <b>{savedTime(saved.savedAt)}</b>. {failed ? "Could not update." : "Updating…"}
        </span>
      </div>
      {call && <TodayCall readiness={call} />}
      {saved.workouts && <TodaySessionCard workouts={saved.workouts} onOpenPlan={onOpenPlan} />}
      {saved.readiness && <ReadinessCard readiness={saved.readiness} raceName={saved.race.name} />}
      {saved.prs && <PrCards prs={saved.prs} />}
      {saved.recovery.length > 0 && <RecoveryCard days={saved.recovery} />}
    </DropIfBroken>
  );
}
