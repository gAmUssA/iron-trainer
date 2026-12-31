package io.gamov.irontrainer.activity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Compares the first and second half of one recorded session (rules: ADR 0089).
 * A recording that cannot support the comparison gets a reason instead of numbers.
 *
 * @param movingS moving time of the whole recording
 * @param reason why there are no numbers; null when there are
 * @param outputFirst metres per second for a run, watts for a ride */
public record SessionHalves(String sport, int movingS, String reason,
                            Double hrFirst, Double hrSecond, Double outputFirst, Double outputSecond) {

    /** Raise this when a rule below changes: rows of another version are not used. */
    public static final int VERSION = 1;

    public static final int LONG_RUN_S = 75 * 60;
    public static final int LONG_RIDE_S = 120 * 60;

    /** Heart rate climbs at the start and falls at the end of any session. */
    static final int WARMUP_S = 10 * 60;
    static final int COOLDOWN_S = 5 * 60;
    static final int MIN_HALF_S = 20 * 60;
    /** Longer steps between two readings are a pause or lost data. Watches on
     * smart recording write a reading every few seconds. */
    static final double MAX_STEP_S = 15;
    static final double WINDOW_S = 10;
    static final double STANDING_MPS = 0.5;
    static final double MAX_RUN_MPS = 8;
    static final double MIN_COVERAGE = 0.90;
    static final double MAX_PAUSE_SHARE = 0.10;
    static final double MAX_OUTPUT_CHANGE = 0.10;

    /** One reading. Null = not recorded; metres count from the start of the file. */
    public record Sample(double seconds, Double hr, Double watts, Double metres) {
        public Sample {
            hr = finite(hr);
            watts = finite(watts);
            metres = finite(metres);
        }

        private static Double finite(Double v) {
            return v == null || !Double.isFinite(v) ? null : v;
        }
    }

    /** Time between two readings. Rates are null when the reading had none. */
    private record Step(double seconds, boolean moving, Double hr, Double output) {}

    public static boolean isLong(String sport, Number movingS) {
        return movingS != null && (("Run".equals(sport) && movingS.doubleValue() >= LONG_RUN_S)
                || ("Bike".equals(sport) && movingS.doubleValue() >= LONG_RIDE_S));
    }

    /** @param sport Run (output is speed) or Bike (output is power)
     * @param gps whether the file has positions; a run without any was on a treadmill */
    public static SessionHalves measure(String sport, List<Sample> recorded, boolean gps) {
        boolean run = "Run".equals(sport);
        List<Step> steps = steps(run, inOrder(recorded));
        double moving = 0;
        for (Step s : steps) {
            moving += s.moving() ? s.seconds() : 0;
        }
        double from = WARMUP_S;
        double half = (moving - WARMUP_S - COOLDOWN_S) / 2;
        if (half < MIN_HALF_S) {
            return without(sport, moving, "recording_gaps");
        }
        if (run && !gps) {
            return without(sport, moving, "indoor_pace");
        }

        Totals first = new Totals();
        Totals second = new Totals();
        double paused = 0;
        double at = 0;
        for (Step s : steps) {
            if (!s.moving()) {
                paused += at > from && at < from + 2 * half ? s.seconds() : 0;
                continue;
            }
            first.add(s, overlap(at, at + s.seconds(), from, from + half));
            second.add(s, overlap(at, at + s.seconds(), from + half, from + 2 * half));
            at += s.seconds();
        }

        if (first.hrSeconds + second.hrSeconds == 0) {
            return without(sport, moving, "no_hr_data");
        }
        if (first.outputSeconds + second.outputSeconds == 0) {
            return without(sport, moving, run ? "no_pace_data" : "no_power_data");
        }
        if (Math.min(first.usedSeconds, second.usedSeconds) < MIN_COVERAGE * half) {
            return without(sport, moving, "recording_gaps");
        }
        if (paused > MAX_PAUSE_SHARE * 2 * half) {
            return without(sport, moving, "long_pauses");
        }
        double out1 = first.output / first.usedSeconds;
        double out2 = second.output / second.usedSeconds;
        if (out1 <= 0 || out2 <= 0 || Math.abs(out2 / out1 - 1) > MAX_OUTPUT_CHANGE) {
            return without(sport, moving, "uneven_effort");
        }
        return new SessionHalves(sport, (int) Math.round(moving), null,
                first.heartbeats / first.usedSeconds, second.heartbeats / second.usedSeconds, out1, out2);
    }

    /** How much less output each heartbeat gave in the second half, in percent. */
    public static double driftPct(double hrFirst, double hrSecond, double outputFirst, double outputSecond) {
        return (1 - (outputSecond / hrSecond) / (outputFirst / hrFirst)) * 100;
    }

    private static SessionHalves without(String sport, double moving, String reason) {
        return new SessionHalves(sport, (int) Math.round(moving), reason, null, null, null, null);
    }

    private static final class Totals {
        double hrSeconds;
        double outputSeconds;
        /** Time with both values: only this enters the averages. */
        double usedSeconds;
        double heartbeats;
        double output;

        void add(Step s, double seconds) {
            hrSeconds += s.hr() == null ? 0 : seconds;
            outputSeconds += s.output() == null ? 0 : seconds;
            if (s.hr() != null && s.output() != null) {
                usedSeconds += seconds;
                heartbeats += s.hr() * seconds;
                output += s.output() * seconds;
            }
        }
    }

    private static double overlap(double a, double b, double from, double to) {
        return Math.max(0, Math.min(b, to) - Math.max(a, from));
    }

    /** Joins readings with the same time, and drops any that go back in time. */
    private static List<Sample> inOrder(List<Sample> recorded) {
        List<Sample> out = new ArrayList<>(recorded.size());
        for (Sample s : recorded) {
            Sample last = out.isEmpty() ? null : out.getLast();
            if (last == null || s.seconds() > last.seconds()) {
                out.add(s);
            } else if (s.seconds() == last.seconds()) {
                out.set(out.size() - 1, new Sample(s.seconds(), or(last.hr(), s.hr()),
                        or(last.watts(), s.watts()), or(last.metres(), s.metres())));
            }
        }
        return out;
    }

    private static Double or(Double a, Double b) {
        return a != null ? a : b;
    }

    private static List<Step> steps(boolean run, List<Sample> samples) {
        boolean[] standing = standing(run, samples);
        List<Step> out = new ArrayList<>(samples.size());
        int windowStart = 0;
        for (int i = 1; i < samples.size(); i++) {
            Sample a = samples.get(i - 1);
            Sample b = samples.get(i);
            double seconds = b.seconds() - a.seconds();
            Double speed = speed(a, b);
            if (seconds > MAX_STEP_S) {
                windowStart = i;
                out.add(new Step(seconds, speed != null && speed >= STANDING_MPS, null, null));
                continue;
            }
            // One step can hold the distance of several seconds, so a jump shows only over a longer time.
            while (windowStart < i - 1 && b.seconds() - samples.get(windowStart + 1).seconds() >= WINDOW_S) {
                windowStart++;
            }
            Double recent = speed(samples.get(windowStart), b);
            Double output = run ? (recent == null || recent > MAX_RUN_MPS ? null : speed)
                    : b.watts() == null || b.watts() < 0 ? null : b.watts();
            Double hr = b.hr() == null || b.hr() < 30 || b.hr() > 240 ? null : b.hr();
            out.add(new Step(seconds, !standing[i], hr, output));
        }
        return out;
    }

    /** Marks the steps to each reading that belong to a stop: no movement or pedalling for
     * WINDOW_S or longer. Some files update the distance only every few seconds, so shorter
     * stretches without distance are not stops. */
    private static boolean[] standing(boolean run, List<Sample> samples) {
        boolean[] out = new boolean[samples.size()];
        int start = 1;
        for (int i = 1; i <= samples.size(); i++) {
            if (i < samples.size() && still(run, samples.get(i - 1), samples.get(i))) {
                continue;
            }
            if (i > start && samples.get(i - 1).seconds() - samples.get(start - 1).seconds() >= WINDOW_S) {
                Arrays.fill(out, start, i, true);
            }
            start = i + 1;
        }
        return out;
    }

    private static boolean still(boolean run, Sample a, Sample b) {
        Double speed = speed(a, b);
        boolean pedalling = !run && b.watts() != null && b.watts() > 0;
        return speed != null && speed < STANDING_MPS && !pedalling;
    }

    private static Double speed(Sample a, Sample b) {
        return a.metres() == null || b.metres() == null || b.metres() < a.metres() ? null
                : (b.metres() - a.metres()) / (b.seconds() - a.seconds());
    }
}
