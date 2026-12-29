import SwiftUI

/// The fitness tests, and a way to put one in the plan. Results are entered in the web app.
struct FitnessTestsSheet: View {
    @EnvironmentObject private var model: ImportModel
    @Environment(\.dismiss) private var dismiss
    let source: PlanNetworkSource

    @State private var tests: [FitnessTest] = []
    @State private var failure: String?
    @State private var loading = true

    var body: some View {
        NavigationStack {
            Group {
                if loading {
                    ProgressView("Loading…")
                } else if let failure {
                    ContentUnavailableView {
                        Label("Couldn't load the tests", systemImage: "exclamationmark.triangle")
                    } description: {
                        Text(failure).foregroundStyle(SportStyle.muted)
                    } actions: {
                        Button("Try again") { Task { await load() } }.primaryActionButtonStyle()
                    }
                } else {
                    List {
                        Section {
                            ForEach(tests) { test in
                                NavigationLink(value: test) { TestRow(test: test, plannedDay: plannedDay(test)) }
                            }
                        } footer: {
                            Text("Test every 4 to 6 weeks to keep your training zones right. Enter your results in the web app.")
                                .foregroundStyle(SportStyle.muted)
                        }
                    }
                }
            }
            .navigationTitle("Fitness tests")
            .navigationBarTitleDisplayMode(.inline)
            .navigationDestination(for: FitnessTest.self) { ScheduleTestView(test: $0, source: source) }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
            }
            .task { if tests.isEmpty { await load() } }
        }
    }

    private func plannedDay(_ test: FitnessTest) -> String? {
        test.plannedDays(in: model.lastPlan?.workouts ?? [], from: TodayView.isoDay(.now)).first
    }

    private func load() async {
        loading = true
        failure = nil
        do {
            tests = try await source.fitnessTests()
        } catch {
            failure = error.localizedDescription
        }
        loading = false
    }
}

private struct TestRow: View {
    let test: FitnessTest
    let plannedDay: String?

    private var status: String {
        if let plannedDay { return "Planned for \(PlanFormat.dayText(plannedDay))" }
        guard let last = test.lastTested else { return "Not tested yet" }
        return (test.due ? "Due · last tested " : "Last tested ") + PlanFormat.dayText(last)
    }

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: SportStyle.icon(for: test.sport))
                .foregroundStyle(SportStyle.color(for: test.sport)).frame(minWidth: 26)
            VStack(alignment: .leading, spacing: 2) {
                Text(test.name)
                Text(status).font(.caption).foregroundStyle(SportStyle.muted)
            }
        }
    }
}

private struct ScheduleTestView: View {
    @EnvironmentObject private var model: ImportModel
    let test: FitnessTest
    let source: PlanNetworkSource

    @State private var date = Calendar.current.date(byAdding: .day, value: 1, to: .now) ?? .now
    @State private var working = false
    @State private var addedDay: String?
    @State private var failure: String?

    private var day: String { TodayView.isoDay(date) }
    private var workouts: [ItwWorkout] { model.lastPlan?.workouts ?? [] }
    private var isPlanned: Bool {
        addedDay == day || test.plannedDays(in: workouts, from: day).first == day
    }

    /// The day's other sessions, so a hard test does not land on a hard day by accident.
    private var others: [String] {
        workouts.filter { $0.date == day && $0.title != test.plannedTitle }
            .map { $0.title ?? $0.sport ?? "Workout" }
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    Text(test.name).font(.title2.bold())
                    Text(test.description).font(.subheadline)
                }
                .padding(.vertical, 4)
            }
            Section {
                DatePicker("Test day", selection: $date,
                           in: Calendar.current.startOfDay(for: .now)..., displayedComponents: .date)
                    .disabled(working)
            } footer: {
                Text(others.isEmpty
                     ? "Nothing else is planned that day."
                     : "Also planned that day: \(others.formatted()). It stays in your plan.")
                    .foregroundStyle(SportStyle.muted)
            }
            if isPlanned {
                Label("In your plan for \(PlanFormat.dayText(day))", systemImage: "checkmark.circle.fill")
                    .foregroundStyle(SportStyle.color(forLevel: "green"))
            } else if let failure {
                Label(failure, systemImage: "exclamationmark.triangle.fill")
                    .foregroundStyle(SportStyle.danger)
            }
        }
        .navigationTitle("Schedule test")
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: date) { failure = nil }
        .safeAreaInset(edge: .bottom) {
            Button(action: add) {
                Label(working ? "Adding…" : "Add to plan", systemImage: "calendar.badge.plus")
                    .frame(maxWidth: .infinity)
            }
            .primaryActionButtonStyle()
            .disabled(working || isPlanned)
            .padding()
        }
    }

    private func add() {
        let day = day
        working = true
        failure = nil
        Task {
            do {
                try await source.scheduleTest(test.slug, on: day)
                addedDay = day
            } catch {
                failure = "Couldn't add the test. \(error.localizedDescription)"
            }
            // Also after an error: a lost reply can hide a test that was added, and a retry would add it twice.
            await model.refreshPlanQuietly(from: source)
            working = false
        }
    }
}
