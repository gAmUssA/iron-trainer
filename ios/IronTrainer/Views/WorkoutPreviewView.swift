import SwiftUI

/// Shows the parsed .itw workout and offers "Schedule to date".
struct WorkoutPreviewView: View {
    @EnvironmentObject private var model: ImportModel
    @AppStorage(DistanceUnit.storageKey) private var unit: DistanceUnit = .km
    let workout: ItwWorkout
    @State private var working = false
    @State private var scheduleDate: Date

    init(workout: ItwWorkout) {
        self.workout = workout
        _scheduleDate = State(initialValue: WorkoutScheduling.defaultDate(for: workout))
    }

    /// True when the workout's own planned date is too far out to schedule, so we
    /// had to pre-select a closer day.
    private var plannedOutOfWindow: Bool {
        workout.date != nil && !WorkoutScheduling.plannedDateIsSchedulable(workout)
    }

    private var segments: [ProfileSegment] {
        WorkoutIntensity.segments(for: workout, athlete: workout.athlete)
    }

    /// "Bike · Thu, Dec 24 · 1 hr, 9 min · 38.0 km"
    private var facts: String {
        [workout.sport,
         workout.date.map(PlanFormat.dayText),
         workout.durationS.map(PlanFormat.duration),
         workout.distanceM.map { UnitFormat.distance(meters: $0, unit: unit, sport: workout.sport) }]
            .compactMap { $0 }.joined(separator: " · ")
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 10) {
                    Text(workout.title ?? "Workout").font(.title2.bold())
                    Text(facts).font(.subheadline).foregroundStyle(SportStyle.muted)
                    if !segments.isEmpty {
                        WorkoutProfileChart(segments: segments, sportColor: SportStyle.color(for: workout.sport))
                    }
                    if let desc = workout.description, !desc.isEmpty {
                        Text(desc).font(.subheadline)
                    }
                }
                .padding(.vertical, 4)
            }

            Section {
                DatePicker("Schedule for",
                           selection: $scheduleDate,
                           in: WorkoutScheduling.window,
                           displayedComponents: .date)
            } footer: {
                Text(plannedOutOfWindow
                     ? "Apple Watch only accepts workouts within the next 7 days, so the planned date was moved into range. You can change it."
                     : "Apple Watch only accepts workouts within the next 7 days.")
                    .foregroundStyle(SportStyle.muted)
            }

            Section {
                ForEach(Array(workout.steps.enumerated()), id: \.offset) { _, step in
                    StepRow(step: step, sport: workout.sport, unit: unit)
                }
            } header: {
                Text("Steps").foregroundStyle(SportStyle.muted)
            }
        }
        .navigationTitle("Workout")
        .navigationBarTitleDisplayMode(.inline)
        .safeAreaInset(edge: .bottom) {
            Button {
                working = true
                Task { await model.schedule(workout, on: scheduleDate); working = false }
            } label: {
                Label(working ? "Scheduling…" : "Schedule to Apple Watch",
                      systemImage: "calendar.badge.plus")
                    .frame(maxWidth: .infinity)
            }
            .primaryActionButtonStyle()
            .disabled(working)
            .padding()
        }
    }
}

private struct StepRow: View {
    let step: ItwWorkout.Step
    let sport: String?
    let unit: DistanceUnit
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            AdaptiveRow {
                Text((step.type ?? "step").capitalized).font(.headline)
                Spacer(minLength: 0)
                Text(goalText).font(.subheadline).foregroundStyle(SportStyle.muted)
            }
            if let t = targetText { Text(t).font(.caption).foregroundStyle(SportStyle.muted) }
            if let notes = step.notes, !notes.isEmpty {
                Text(notes).font(.caption).foregroundStyle(SportStyle.muted)
            }
        }
    }

    private var goalText: String {
        if let s = step.durationS { return PlanFormat.duration(s) }
        if let m = step.distanceM {
            return UnitFormat.distance(meters: m, unit: unit, sport: sport)
        }
        return "open"
    }

    private var targetText: String? {
        guard let t = step.target, let type = t.type, type != "open",
              let lo = t.low, let hi = t.high else { return nil }
        switch type {
        case "power": return "Power \(Int(lo))–\(Int(hi)) W"
        case "hr": return "HR \(Int(lo))–\(Int(hi)) bpm"
        case "pace":
            return t.unit == "sec_per_100m"
                ? "Pace \(UnitFormat.swimPaceRange(lowSecPer100: lo, highSecPer100: hi))"
                : "Pace \(UnitFormat.paceRange(lowSecPerKm: lo, highSecPerKm: hi, unit: unit))"
        default: return nil
        }
    }
}
