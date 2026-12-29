import SwiftUI

/// The home screen once a plan is loaded: race countdown, today's session(s)
/// with the interval profile, tomorrow's peek, and a link to the full plan.
struct TodayView: View {
    @EnvironmentObject private var auth: AuthModel
    @EnvironmentObject private var model: ImportModel
    let plan: TrainingPlan
    let onSelectDay: (String) -> Void

    private enum CheckinState: Equatable { case idle, running, failed(String) }
    @State private var checkinState: CheckinState = .idle
    @State private var story: [String]?
    @State private var askingFeel = false
    @State private var showingTests = false

    var body: some View {
        let todayKey = Self.isoDay(.now)
        let tomorrowKey = Self.isoDay(Calendar.current.date(byAdding: .day, value: 1, to: .now) ?? .now)
        let todaysWorkouts = plan.workouts.filter { $0.date == todayKey }
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if let notice = model.staleNotice {
                    Label(notice, systemImage: "exclamationmark.triangle")
                        .font(.footnote).foregroundStyle(SportStyle.color(forLevel: "amber"))
                }

                if let meta = plan.meta, let race = meta.raceDay {
                    RaceCountdownHeader(name: meta.raceName ?? "Race day", raceDay: race)
                }

                if let readiness = model.readiness, readiness.isCall(for: todayKey) {
                    ReadinessBanner(readiness: readiness)
                }

                WeekStrip(workouts: plan.workouts, selected: todayKey, onSelect: onSelectDay)

                if let hero = todaysWorkouts.first {
                    Text("Today").font(.title3).fontWeight(.semibold)
                    WorkoutHeroCard(workout: hero)
                    ForEach(Array(todaysWorkouts.dropFirst().enumerated()), id: \.offset) { _, w in
                        CompactWorkoutRow(workout: w)
                    }
                } else {
                    RestDayCard(nextSession: nextSession(after: todayKey))
                }

                if let tomorrow = plan.workouts.first(where: { $0.date == tomorrowKey }) {
                    Text("Tomorrow").font(.headline).foregroundStyle(SportStyle.muted)
                    CompactWorkoutRow(workout: tomorrow)
                }

                NavigationLink(value: PlanRoute.fullPlan(day: todayKey)) {
                    HStack {
                        Label {
                            VStack(alignment: .leading, spacing: 1) {
                                Text("View full plan")
                                Text("\(plan.workouts.count) workouts")
                                    .font(.caption).foregroundStyle(SportStyle.muted)
                            }
                        } icon: {
                            Image(systemName: "list.bullet.rectangle")
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption).foregroundStyle(.tertiary)
                    }
                    .padding(14)
                    .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 14))
                }
                .buttonStyle(.plain)

                // Gate on what runCheckin actually needs: Keychain can hold a
                // token while UserDefaults lost the server URL (seen live when
                // reinstalling) — don't render a button that can't run.
                if auth.isSignedIn && auth.serverURL != nil {
                    Button { showingTests = true } label: {
                        HStack {
                            Label("Schedule a fitness test", systemImage: "stopwatch")
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption).foregroundStyle(.tertiary)
                        }
                        .padding(14)
                        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 14))
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    Button(action: { askingFeel = true }) {
                        HStack {
                            Label(checkinState == .running ? "Checking in…" : "Weekly Check-in",
                                  systemImage: "checkmark.arrow.trianglehead.counterclockwise")
                            Spacer()
                            if checkinState == .running {
                                ProgressView().controlSize(.small)
                            } else {
                                Image(systemName: "chevron.right")
                                    .font(.caption).foregroundStyle(.tertiary)
                            }
                        }
                        .padding(14)
                        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 14))
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .disabled(checkinState == .running)
                    if case let .failed(msg) = checkinState {
                        Text("Check-in failed: \(msg)")
                            .font(.caption).foregroundStyle(SportStyle.danger)
                    }
                }
            }
            .padding()
        }
        .refreshable { await refresh() }
        .sheet(isPresented: .init(get: { story != nil }, set: { if !$0 { story = nil } })) {
            CheckinStorySheet(lines: story ?? [])
        }
        .sheet(isPresented: $askingFeel) {
            CheckinFeelSheet { feel in
                askingFeel = false
                runCheckin(feel: feel)
            }
        }
        .sheet(isPresented: $showingTests) {
            if let server = auth.serverURL, let bearer = auth.bearer {
                FitnessTestsSheet(source: PlanNetworkSource(baseURL: server, bearer: bearer))
            }
        }
        .task { await resumeActiveCheckin() }
        .task { await loadReadiness() }
        .onReceive(NotificationCenter.default.publisher(for: .NSCalendarDayChanged).receive(on: RunLoop.main)) { _ in
            Task { await loadReadiness() }
        }
    }

    /// Same loop as the web card: the backend syncs, reconciles and replans,
    /// then we re-fetch the plan (which also rewrites the widget snapshot).
    /// checkin() submits a background job and polls it — short requests that
    /// survive backgrounding, instead of one fragile 90s connection.
    @MainActor
    private func runCheckin(feel: CheckinFeel? = nil) {
        guard let server = auth.serverURL, let bearer = auth.bearer else {
            checkinState = .failed("Not connected. Pair again in Settings.")
            return
        }
        checkinState = .running
        Task {
            do {
                let source = PlanNetworkSource(baseURL: server, bearer: bearer)
                let result = try await source.checkin(feel: feel)
                await model.refreshPlanQuietly(from: source)  // plan + widgets, no .loading flash
                story = result.story
                checkinState = .idle
            } catch {
                checkinState = .failed(error.localizedDescription)
            }
        }
    }

    /// A check-in might already be running — started on the web, or here
    /// before the app was killed. Re-attach and present its story instead of
    /// pretending nothing is happening.
    @MainActor
    private func resumeActiveCheckin() async {
        guard checkinState == .idle,
              let server = auth.serverURL, let bearer = auth.bearer else { return }
        let source = PlanNetworkSource(baseURL: server, bearer: bearer)
        guard let jobID = await source.activeCheckinJobID() else { return }
        guard checkinState == .idle else { return }  // user tapped meanwhile
        checkinState = .running
        do {
            let result = try await source.pollCheckinJob(id: jobID)
            await model.refreshPlanQuietly(from: source)
            story = result.story
            checkinState = .idle
        } catch is CancellationError {
            checkinState = .idle  // left the screen — the job continues server-side
        } catch {
            checkinState = .failed(error.localizedDescription)
        }
    }

    @MainActor
    private func refresh() async {
        guard let server = auth.serverURL, let bearer = auth.bearer else { return }
        // Its own task: the plan update re-renders this view, which cancels the gesture's task.
        await Task {
            await model.loadPlan(from: PlanNetworkSource(baseURL: server, bearer: bearer))
            await loadReadiness()
        }.value
    }

    @MainActor
    private func loadReadiness() async {
        guard let server = auth.serverURL, let bearer = auth.bearer else { return }
        await model.refreshReadinessCall(from: PlanNetworkSource(baseURL: server, bearer: bearer))
    }

    /// The next planned session after today, for the rest-day card.
    private func nextSession(after todayKey: String) -> ItwWorkout? {
        plan.workouts
            .filter { ($0.date ?? "") > todayKey }
            .min { ($0.date ?? "") < ($1.date ?? "") }
    }

    static func isoDay(_ date: Date) -> String {
        let c = Calendar.current.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
    }
}

/// Today's readiness call: GO HARD / GO EASY / REST with the one-line why.
/// Same signal-not-noise rule as the web — green stays quiet-looking, amber
/// and red draw the eye.
private struct ReadinessBanner: View {
    let readiness: WidgetSnapshot.Readiness

    private var label: String {
        switch readiness.call {
        case "hard": "GO HARD"
        case "easy": "GO EASY"
        case "rest": "REST"
        default: (readiness.call ?? "").uppercased()
        }
    }

    private var tint: Color { SportStyle.color(forLevel: readiness.level) }

    var body: some View {
        AdaptiveRow {
            Text(label)
                .font(.caption.weight(.bold))
                .monospaced()
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(tint.opacity(0.10), in: Capsule())
                .foregroundStyle(tint)
            Text(readiness.reason ?? "")
                .font(.caption)
                .foregroundStyle(SportStyle.muted)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 14))
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(tint.opacity(readiness.level == "green" ? 0 : 0.35), lineWidth: 1)
        )
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Today's readiness: \(label). \(readiness.reason ?? "")")
    }
}

/// Ten-second "how did the week feel?" before the check-in runs. Every answer is
/// optional: the backend compares them with the load data and calls out where
/// feel and numbers disagree.
private struct CheckinFeelSheet: View {
    @Environment(\.dismiss) private var dismiss
    let onSubmit: (CheckinFeel?) -> Void

    @State private var energy: Int?
    @State private var sleep: Int?
    @State private var body_: Int?
    @State private var stress: Int?
    @State private var note = ""

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    feelRow("Energy", low: "flat", high: "charged", value: $energy)
                    feelRow("Sleep", low: "poor", high: "great", value: $sleep)
                    feelRow("Body", low: "beat up", high: "fresh", value: $body_)
                    feelRow("Life stress", low: "maxed", high: "calm", value: $stress)
                } header: {
                    Text("How did the week feel?").foregroundStyle(SportStyle.muted)
                } footer: {
                    Text("Answers are optional. Checking in reviews last week and can change your plan.")
                        .foregroundStyle(SportStyle.muted)
                }
                Section {
                    TextField("Note", text: $note,
                              prompt: Text("Anything else, like a niggle or travel?").foregroundStyle(SportStyle.muted),
                              axis: .vertical)
                        .lineLimit(2...4)
                }
            }
            .navigationTitle("Weekly Check-in")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Check in", action: submit).fontWeight(.semibold)
                }
            }
        }
    }

    private func submit() {
        var feel = CheckinFeel(energy: energy, sleep: sleep, body: body_, stress: stress)
        let trimmed = note.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty { feel.note = String(trimmed.prefix(280)) }
        onSubmit(feel.isEmpty ? nil : feel)
    }

    private func feelRow(_ label: String, low: String, high: String,
                         value: Binding<Int?>) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label)
            HStack(spacing: 8) {
                ForEach(1...5, id: \.self) { v in
                    let isSelected = value.wrappedValue == v
                    Button {
                        value.wrappedValue = isSelected ? nil : v
                    } label: {
                        Text("\(v)")
                            .fontWeight(.semibold)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .background(isSelected ? SportStyle.accentFill : Color(.tertiarySystemFill),
                                        in: RoundedRectangle(cornerRadius: 10))
                            .foregroundStyle(isSelected ? .white : .primary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(label), \(v) of 5\(v == 1 ? ", \(low)" : v == 5 ? ", \(high)" : "")")
                    .accessibilityAddTraits(isSelected ? .isSelected : [])
                }
            }
            HStack {
                Text(low)
                Spacer()
                Text(high)
            }
            .font(.caption).foregroundStyle(SportStyle.muted)
            .accessibilityHidden(true)
        }
        .padding(.vertical, 4)
    }
}

/// The check-in story, straight from the backend — same lines the web card shows.
private struct CheckinStorySheet: View {
    @Environment(\.dismiss) private var dismiss
    let lines: [String]

    var body: some View {
        NavigationStack {
            List {
                ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                    Text(line).font(.subheadline)
                }
            }
            .navigationTitle("Weekly Check-in")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationBackground(Color(.systemGroupedBackground))
    }
}

/// Navigation routes for value-based pushes (full list, workout detail).
/// Pushing — rather than swapping the root via ImportModel state — is what
/// gives the detail screen a system back button.
enum PlanRoute: Hashable {
    case fullPlan(day: String)
    case workout(ItwWorkout)
}

private struct RaceCountdownHeader: View {
    @Environment(\.dynamicTypeSize) private var size
    let name: String
    let raceDay: Date

    private var daysToGo: Int {
        Calendar.current.dateComponents(
            [.day],
            from: Calendar.current.startOfDay(for: .now),
            to: Calendar.current.startOfDay(for: raceDay)
        ).day ?? 0
    }

    var body: some View {
        AdaptiveRow {
            VStack(alignment: .leading, spacing: 2) {
                Text(name).font(.headline)
                Text(raceDay.formatted(date: .abbreviated, time: .omitted))
                    .font(.caption).foregroundStyle(SportStyle.muted)
            }
            Spacer(minLength: 0)
            if daysToGo > 0 {
                VStack(alignment: size.isAccessibilitySize ? .leading : .trailing, spacing: 0) {
                    Text("\(daysToGo)")
                        .font(.system(.largeTitle, design: .rounded, weight: .bold))
                        .monospacedDigit()
                        .foregroundStyle(SportStyle.accent)
                    Text(daysToGo == 1 ? "day to go" : "days to go").font(.caption2).foregroundStyle(SportStyle.muted)
                }
            } else if daysToGo == 0 {
                Text("RACE DAY").font(.headline).fontWeight(.heavy)
                    .foregroundStyle(SportStyle.accent)
            } else {
                Text("Raced \(-daysToGo) \(daysToGo == -1 ? "day" : "days") ago").font(.caption).foregroundStyle(SportStyle.muted)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16))
        .accessibilityElement(children: .combine)
    }
}

private struct RestDayCard: View {
    let nextSession: ItwWorkout?

    var body: some View {
        VStack(spacing: 10) {
            Image(systemName: "moon.zzz.fill")
                .font(.system(size: 36))
                .foregroundStyle(SportStyle.muted)
            Text("Rest day. Recover well.").font(.headline)
            if let next = nextSession, let date = next.date {
                Text("Next up: \(next.title ?? next.sport ?? "workout") on \(PlanFormat.dayText(date))")
                    .font(.subheadline).foregroundStyle(SportStyle.muted)
                    .multilineTextAlignment(.center)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 28)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 20))
    }
}

/// A one-line workout row (extra sessions today, tomorrow's peek) that pushes
/// the workout detail.
struct CompactWorkoutRow: View {
    let workout: ItwWorkout

    var body: some View {
        NavigationLink(value: PlanRoute.workout(workout)) {
            HStack(spacing: 12) {
                Image(systemName: SportStyle.icon(for: workout.sport))
                    .foregroundStyle(SportStyle.color(for: workout.sport))
                    .frame(minWidth: 26)
                VStack(alignment: .leading, spacing: 1) {
                    Text(workout.title ?? workout.sport ?? "Workout").font(.subheadline)
                    if let dur = workout.durationS {
                        Text(PlanFormat.duration(dur)).font(.caption).foregroundStyle(SportStyle.muted)
                    }
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
            }
            .padding(12)
            .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 14))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
