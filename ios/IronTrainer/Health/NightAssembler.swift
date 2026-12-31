import Foundation
import HealthKit

// Turns raw HealthKit reader output (SleepSample[], QuantitySample[]) into per-day
// recovery records — the part Health Auto Export did server-side for us (epic
// iron-trainer-2f2c, task iron-trainer-90iu). Pure functions over samples, no
// HealthKit runtime, so it's fully unit-tested. The IngestClient (n1zt) maps
// these records to the backend's HAE-shaped payload and POSTs them.

/// One day's assembled recovery values. Sleep is per-stage hours; gauges are
/// daily rollups. `day` is the local start-of-day for the wake-up date.
struct DailyRecovery: Equatable {
    let day: Date
    var dayZone: TimeZone = .current
    var deepH: Double?
    var coreH: Double?
    var remH: Double?
    var unspecifiedH: Double?
    var awakeH: Double?
    var hrvMs: Double?
    var rhrBpm: Double?
    var respiratoryRate: Double?
    var wristTempC: Double?
    var bodyMassKg: Double?
    var vo2Max: Double?
    /// Bundle id of the source that provided this night's HRV (the recovery driver,
    /// and exactly what WHOOP also writes to Apple Health). Lets the server label the
    /// readiness by origin so a WHOOP vs Apple-Watch overlay is genuinely two sources
    /// (bean aydv). nil when there was no overnight HRV.
    var source: String?

    /// Total asleep = deep+core+rem+unspecified. `inBed` and `awake` are excluded
    /// (per research), so the bar never overstates sleep.
    var sleepH: Double? {
        let parts = [deepH, coreH, remH, unspecifiedH].compactMap { $0 }
        return parts.isEmpty ? nil : parts.reduce(0, +)
    }
}

enum NightAssembler {
    private static let secondsPerHour = 3600.0

    /// The cutoff is a wall-clock hour, even on a 23- or 25-hour day.
    static func nightDate(for start: Date, _ cal: Calendar) -> Date {
        if cal.component(.hour, from: start) < 15 { return cal.startOfDay(for: start) }
        return cal.dateInterval(of: .day, for: start)!.end
    }

    /// Use the same midnight to key equal civil dates from different sources.
    /// Only the key moves. Sleep durations and overnight gauges use absolute instants.
    private static func dayKey(for start: Date, zone: TimeZone?, calendar: Calendar, sleep: Bool) -> Date {
        var local = calendar
        if let zone { local.timeZone = zone }
        let day = sleep ? nightDate(for: start, local) : local.startOfDay(for: start)
        guard local.timeZone != calendar.timeZone else { return day }
        return calendar.date(from: local.dateComponents([.year, .month, .day], from: day))!
    }

    /// Total covered seconds of a set of half-open [start,end) intervals, unioning
    /// overlaps so a source that re-syncs the same night (Garmin) isn't
    /// double-counted.
    static func unionSeconds(_ intervals: [(start: Date, end: Date)]) -> Double {
        let sorted = intervals.filter { $0.end > $0.start }.sorted { $0.start < $1.start }
        guard var cur = sorted.first else { return 0 }
        var total = 0.0
        for iv in sorted.dropFirst() {
            if iv.start > cur.end {                 // disjoint — bank the run
                total += cur.end.timeIntervalSince(cur.start)
                cur = iv
            } else if iv.end > cur.end {            // overlap — extend
                cur.end = iv.end
            }
        }
        return total + cur.end.timeIntervalSince(cur.start)
    }

    private static let asleepStages: Set<HKCategoryValueSleepAnalysis> =
        [.asleepCore, .asleepDeep, .asleepREM, .asleepUnspecified]

    /// Assemble nightly sleep + daily gauges into one record per day.
    static func assemble(
        sleep: [SleepSample],
        quantities: [QuantitySample],
        calendar: Calendar = .current
    ) -> [DailyRecovery] {
        var byDay: [Date: DailyRecovery] = [:]
        func record(_ day: Date) -> DailyRecovery { byDay[day] ?? DailyRecovery(day: day, dayZone: calendar.timeZone) }

        // ── Sleep: one winning source per night, union per stage ──────────────
        let sleepByNight = Dictionary(grouping: sleep) {
            dayKey(for: $0.start, zone: $0.recordedZone, calendar: calendar, sleep: true)
        }
        var windowByNight: [Date: (start: Date, end: Date)] = [:]

        for (night, samples) in sleepByNight {
            // Winning source = the one with the most unioned asleep time. Score
            // each source ONCE (not inside the comparator), and break ties by
            // bundle id so the winner is deterministic across launches (Swift
            // dictionary order is randomized per process). Sources are never merged.
            guard let winner = Dictionary(grouping: samples, by: \.sourceBundleID)
                .map({ (samples: $0.value, asleep: asleepSeconds($0.value), src: $0.key) })
                .filter({ $0.asleep > 0 })
                .max(by: { ($0.asleep, $0.src) < ($1.asleep, $1.src) })?.samples
            else { continue }

            var rec = record(night)
            rec.deepH = hours(winner, stage: .asleepDeep)
            rec.coreH = hours(winner, stage: .asleepCore)
            rec.remH = hours(winner, stage: .asleepREM)
            rec.unspecifiedH = hours(winner, stage: .asleepUnspecified)
            rec.awakeH = hours(winner, stage: .awake)
            byDay[night] = rec

            // Sleep window = asleep span, for the overnight gauge means (HRV/resp).
            let asleep = winner.filter { asleepStages.contains($0.stage) }
            if let lo = asleep.map(\.start).min(), let hi = asleep.map(\.end).max() {
                windowByNight[night] = (lo, hi)
            }
        }

        // ── Overnight gauges: mean within the night's sleep window ────────────
        for (night, window) in windowByNight {
            var rec = record(night)
            if let hrv = windowMeanWithSource(quantities, .hrv, window: window) {
                rec.hrvMs = hrv.mean
                rec.source = hrv.source   // provenance = the HRV winner (bean aydv)
            }
            rec.respiratoryRate = windowMean(quantities, .respiratoryRate, window: window)
            rec.wristTempC = windowMean(quantities, .wristTemperature, window: window)
            byDay[night] = rec
        }

        // ── Calendar-day gauges ───────────────────────────────────────────────
        applyDaily(quantities, .restingHeartRate, calendar, perSource: true, reduce: average,
                   set: { rec, v in rec.rhrBpm = v }, into: &byDay)
        applyDaily(quantities, .bodyMass, calendar, perSource: false, reduce: latest,
                   set: { rec, v in rec.bodyMassKg = v }, into: &byDay)
        applyDaily(quantities, .vo2Max, calendar, perSource: false, reduce: latest,
                   set: { rec, v in rec.vo2Max = v }, into: &byDay)

        return byDay.values.sorted { $0.day < $1.day }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static func asleepSeconds(_ samples: [SleepSample]) -> Double {
        unionSeconds(samples.filter { asleepStages.contains($0.stage) }.map { ($0.start, $0.end) })
    }

    private static func hours(_ samples: [SleepSample], stage: HKCategoryValueSleepAnalysis) -> Double? {
        let intervals = samples.filter { $0.stage == stage }.map { ($0.start, $0.end) }
        guard !intervals.isEmpty else { return nil }
        return unionSeconds(intervals) / secondsPerHour
    }

    /// Mean of one overnight gauge inside the sleep window. Two corrections over a
    /// naive filter: (1) an interval sample is kept when it OVERLAPS the window
    /// (respiratory rate / wrist temp are multi-minute intervals that can straddle
    /// the window edge), not only when its start falls inside; (2) values are taken
    /// from a single dominant source (most in-window samples, deterministic
    /// tie-break) rather than blended across sources with different calibrations.
    private static func windowMean(
        _ samples: [QuantitySample], _ metric: QuantityMetric,
        window: (start: Date, end: Date)
    ) -> Double? {
        windowMeanWithSource(samples, metric, window: window)?.mean
    }

    /// windowMean plus the winning source's bundle id — used to record HRV
    /// provenance (bean aydv) without changing the mean.
    private static func windowMeanWithSource(
        _ samples: [QuantitySample], _ metric: QuantityMetric,
        window: (start: Date, end: Date)
    ) -> (mean: Double, source: String)? {
        let inWindow = samples.filter {
            $0.metric == metric && $0.end >= window.start && $0.start <= window.end
        }
        guard let best = Dictionary(grouping: inWindow, by: \.sourceBundleID)
            .max(by: { ($0.value.count, $0.key) < ($1.value.count, $1.key) })
        else { return nil }
        let mean = best.value.map(\.value).reduce(0, +) / Double(best.value.count)
        return (mean, best.key)
    }

    private static func average(_ v: [Double]) -> Double { v.reduce(0, +) / Double(v.count) }
    private static func latest(_ v: [Double]) -> Double { v.last ?? 0 }

    /// Group one metric's samples by calendar day, reduce, and apply to the day's
    /// record. `reduce` receives the day's values in chronological order.
    private static func applyDaily(
        _ samples: [QuantitySample], _ metric: QuantityMetric, _ calendar: Calendar,
        perSource: Bool,
        reduce: ([Double]) -> Double,
        set: (inout DailyRecovery, Double) -> Void,
        into byDay: inout [Date: DailyRecovery]
    ) {
        let ofMetric = samples.filter { $0.metric == metric }
        let byCalDay = Dictionary(grouping: ofMetric) {
            dayKey(for: $0.start, zone: $0.recordedZone, calendar: calendar, sleep: false)
        }
        for (day, daySamples) in byCalDay {
            // `perSource` isolates the day to one source (most samples, deterministic
            // tie-break) so an AVERAGE never blends two wearables' readings of the same
            // metric — Apple Watch + WHOOP both writing RHR to Apple Health (bean aydv).
            // A `latest` reducer must NOT isolate: the globally-newest reading wins
            // regardless of source (a fresh weigh-in on a second scale still counts).
            let chosen: [QuantitySample]
            if perSource {
                guard let winner = Dictionary(grouping: daySamples, by: \.sourceBundleID)
                    .max(by: { ($0.value.count, $0.key) < ($1.value.count, $1.key) })?.value
                else { continue }
                chosen = winner
            } else {
                chosen = daySamples
            }
            let vals = chosen.sorted { $0.start < $1.start }.map(\.value)
            var rec = byDay[day] ?? DailyRecovery(day: day, dayZone: calendar.timeZone)
            set(&rec, reduce(vals))
            byDay[day] = rec
        }
    }
}

/// Read extra context, then drop older records so a partial night cannot
/// replace a complete one on the server.
struct SyncWindow {
    let firstDay: Date
    let readStart: Date
    private let calendar: Calendar

    /// Covers the `days` calendar days before `now`, plus today.
    init(days: Int, now: Date, calendar: Calendar = .current) {
        let oldest = calendar.date(byAdding: .day, value: -days, to: now)
            ?? now.addingTimeInterval(-Double(days) * 86_400)
        firstDay = calendar.startOfDay(for: oldest)
        // A 15:00 start can precede midnight by 9 hours plus the difference
        // between recording and sync zones (up to 26 hours across the date line).
        readStart = firstDay.addingTimeInterval(-48 * 3600)
        self.calendar = calendar
    }

    func records(sleep: [SleepSample], quantities: [QuantitySample]) -> [DailyRecovery] {
        NightAssembler.assemble(sleep: sleep, quantities: quantities, calendar: calendar)
            .filter { $0.day >= firstDay }
    }
}
