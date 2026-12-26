import { Component, useEffect, useState, type ReactNode } from "react";
import { forgetToday, type SavedToday } from "../savedToday";
import { TodaySessionCard } from "./TodaySessionCard";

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

/** Draws again at local midnight, so an open page moves to the new day's session. */
function useDay() {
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
}

/** Today's planned session from the copy in this browser, shown until fresh data arrives (ADR 0078). */
export function SavedTodayView({ savedAt, workouts, failed, onOpenPlan }: {
  savedAt: number;
  workouts: NonNullable<SavedToday["workouts"]>;
  failed: boolean;
  onOpenPlan: () => void;
}) {
  useDay();
  return (
    <DropIfBroken>
      <div className="card stale-banner" role="status">
        <span>
          Plan saved <b>{savedTime(savedAt)}</b>.{" "}
          {failed ? "Could not load the latest data." : "Loading the latest data…"}
        </span>
      </div>
      <TodaySessionCard workouts={workouts} onOpenPlan={onOpenPlan} />
    </DropIfBroken>
  );
}
