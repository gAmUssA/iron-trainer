import SwiftUI

/// The fetched plan as a list. Tap a workout to open the date-picker preview, or
/// schedule everything in the next 7 days at once.
struct WorkoutListView: View {
    @EnvironmentObject private var model: ImportModel
    let workouts: [ItwWorkout]
    @State var day: String
    @State private var working = false

    var body: some View {
        ScrollViewReader { proxy in
            List {
                Section {
                    ForEach(Array(workouts.enumerated()), id: \.offset) { i, w in
                        NavigationLink(value: PlanRoute.workout(w)) { Row(workout: w) }
                            .buttonStyle(.plain)
                            .id(i)
                    }
                } footer: {
                    Text("Tap a workout to pick a date, or schedule the next 7 days below.")
                }
            }
            .safeAreaInset(edge: .top, spacing: 0) {
                WeekStrip(workouts: workouts, selected: day) {
                    day = $0
                    scroll(proxy)
                }
                .padding(8)
                .background(.bar)
            }
            .onAppear {
                // Deferred a runloop so List has laid out before we scroll.
                DispatchQueue.main.async { scroll(proxy) }
            }
        }
        .navigationTitle("Your plan")
        .safeAreaInset(edge: .bottom) {
            Button {
                working = true
                Task { await model.scheduleAllWithinWindow(workouts); working = false }
            } label: {
                Label(working ? "Scheduling…" : "Schedule next 7 days",
                      systemImage: "calendar.badge.plus")
                    .frame(maxWidth: .infinity)
            }
            .primaryActionButtonStyle()
            .disabled(working)
            .padding()
        }
    }

    private func scroll(_ proxy: ScrollViewProxy) {
        guard let row = Self.row(for: day, in: workouts) else { return }
        proxy.scrollTo(row, anchor: .top)
    }

    /// The day's first session, else the next one, else the last. Compares dates because
    /// the plan's order is not guaranteed.
    static func row(for day: String, in workouts: [ItwWorkout]) -> Int? {
        let dated = workouts.enumerated().filter { $0.element.date != nil }
        return dated.filter { $0.element.date! >= day }.min { $0.element.date! < $1.element.date! }?.offset
            ?? dated.max { $0.element.date! < $1.element.date! }?.offset
    }
}

private struct Row: View {
    let workout: ItwWorkout
    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: SportStyle.icon(for: workout.sport))
                .foregroundStyle(SportStyle.color(for: workout.sport)).frame(width: 24)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    if isTest {
                        Text("TEST").font(.caption2).fontWeight(.bold)
                            .padding(.horizontal, 5).padding(.vertical, 1)
                            .background(.tint.opacity(0.15), in: Capsule())
                            .foregroundStyle(.tint)
                    }
                    Text(workout.title ?? workout.sport ?? "Workout").font(.body)
                }
                HStack(spacing: 6) {
                    if let d = workout.date { Text(d) }
                    if let dur = workout.durationS { Text("· \(dur / 60) min") }
                }
                .font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
        }
        .contentShape(Rectangle())
    }

    private var isTest: Bool {
        (workout.title ?? "").localizedCaseInsensitiveContains("test")
    }
}
