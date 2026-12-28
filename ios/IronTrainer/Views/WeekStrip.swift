import SwiftUI

/// One swipeable week per page, with a dot per planned sport under each day.
struct WeekStrip: View {
    let weeks: [[Date]]
    let sports: [String: [String]]
    let selected: String
    let onSelect: (String) -> Void
    @State private var page: Int?

    init(workouts: [ItwWorkout], selected: String, onSelect: @escaping (String) -> Void) {
        weeks = Self.weeks(covering: workouts.compactMap(\.plannedDate) + [.now])
        sports = Self.sports(in: workouts)
        self.selected = selected
        self.onSelect = onSelect
        _page = State(initialValue: weeks.firstIndex { $0.contains { TodayView.isoDay($0) == selected } })
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let first = weeks[page ?? 0].first, let last = weeks[page ?? 0].last {
                Text((first..<last).formatted(.interval.month(.abbreviated).day()))
                    .font(.caption).foregroundStyle(SportStyle.muted)
                    .padding(.horizontal, 8)
            }
            ScrollView(.horizontal) {
                LazyHStack(spacing: 0) {
                    ForEach(weeks.indices, id: \.self) { i in
                        HStack(spacing: 0) {
                            ForEach(weeks[i], id: \.self, content: dayButton)
                        }
                        .containerRelativeFrame(.horizontal)
                    }
                }
                .scrollTargetLayout()
            }
            .scrollTargetBehavior(.paging)
            .scrollPosition(id: $page)
            .scrollIndicators(.hidden)
            .fixedSize(horizontal: false, vertical: true)
        }
        // Seven columns cannot grow past this without clipping the numbers.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }

    private func dayButton(_ day: Date) -> some View {
        let key = TodayView.isoDay(day)
        let isSelected = key == selected
        let planned = sports[key] ?? []
        return Button { onSelect(key) } label: {
            VStack(spacing: 4) {
                Text(day, format: .dateTime.weekday(.narrow))
                    .font(.caption2).foregroundStyle(SportStyle.muted)
                Text(day, format: .dateTime.day())
                    .font(.callout.weight(Calendar.current.isDateInToday(day) ? .bold : .regular))
                    .monospacedDigit()
                    .foregroundStyle(isSelected ? Color(.systemBackground) : .primary)
                    .padding(6)
                    .frame(minWidth: 34)
                    .background(isSelected ? Color(.label) : .clear, in: Capsule())
                HStack(spacing: 3) {
                    ForEach(planned, id: \.self) { sport in
                        Circle().fill(SportStyle.color(for: sport)).frame(width: 6, height: 6)
                    }
                }
                .frame(height: 6)
            }
            .frame(maxWidth: .infinity, minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(day, format: .dateTime.weekday(.wide).month(.wide).day()))
        .accessibilityValue(planned.isEmpty ? "Rest" : planned.joined(separator: ", "))
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    /// Whole weeks from the earliest to the latest date.
    static func weeks(covering dates: [Date], calendar: Calendar = .current) -> [[Date]] {
        guard let first = dates.min(), let last = dates.max(),
              var start = calendar.dateInterval(of: .weekOfYear, for: first)?.start else { return [] }
        var weeks: [[Date]] = []
        while start <= last {
            weeks.append((0..<7).compactMap { calendar.date(byAdding: .day, value: $0, to: start) })
            guard let next = calendar.date(byAdding: .day, value: 7, to: start) else { break }
            start = next
        }
        return weeks
    }

    /// Each day's sports, in plan order, without repeats.
    static func sports(in workouts: [ItwWorkout]) -> [String: [String]] {
        workouts.reduce(into: [:]) { days, w in
            guard let day = w.date else { return }
            let sport = w.sport ?? "Workout"
            if days[day]?.contains(sport) != true { days[day, default: []].append(sport) }
        }
    }
}
