import SwiftUI
import WorkoutKit

/// Today's session, front and center: sport chip, interval profile, fueling
/// line, and a one-tap Send to Watch. Scheduling here is LOCAL state — routing
/// it through ImportModel would flip the global state and dismiss this screen.
struct WorkoutHeroCard: View {
    let workout: ItwWorkout

    private enum SendState: Equatable { case idle, sending, sent, failed(String) }
    @State private var sendState: SendState = .idle
    @State private var showError = false

    private var sportColor: Color { SportStyle.color(for: workout.sport) }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            NavigationLink(value: PlanRoute.workout(workout)) { summary }
                .buttonStyle(.plain)

            Button(action: send) {
                Label(buttonTitle, systemImage: buttonIcon)
                    .frame(maxWidth: .infinity)
            }
            .primaryActionButtonStyle()
            .disabled(sendState == .sending || sendState == .sent)
        }
        .padding(16)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 20))
        .alert("Couldn't send to Watch", isPresented: $showError) {
            Button("OK", role: .cancel) { sendState = .idle }
        } message: {
            if case let .failed(msg) = sendState { Text(msg) }
        }
    }

    private var summary: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                AdaptiveRow(alignment: .center) {
                    Image(systemName: SportStyle.icon(for: workout.sport))
                        .font(.title3)
                        .foregroundStyle(sportColor)
                        .padding(6)
                        .frame(minWidth: 34, minHeight: 34)
                        .background(sportColor.opacity(0.15), in: Circle())
                    VStack(alignment: .leading, spacing: 1) {
                        Text(workout.title ?? workout.sport ?? "Workout")
                            .font(.headline)
                            .fixedSize(horizontal: false, vertical: true)
                        if let dur = workout.durationS {
                            Text(PlanFormat.duration(dur))
                                .font(.subheadline).foregroundStyle(SportStyle.muted)
                        }
                    }
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
            }

            let segments = WorkoutIntensity.segments(for: workout, athlete: workout.athlete)
            if !segments.isEmpty {
                WorkoutProfileChart(segments: segments, sportColor: sportColor)
            }

            if let fuel = FuelParser.fuelLine(from: workout.description) {
                Label(fuel, systemImage: "fork.knife")
                    .font(.caption)
                    .foregroundStyle(SportStyle.muted)
            }
        }
        .contentShape(Rectangle())
    }

    private var buttonTitle: String {
        switch sendState {
        case .idle, .failed: return "Send to Watch"
        case .sending: return "Sending…"
        case .sent: return "Sent. Open Workout on your Watch."
        }
    }

    private var buttonIcon: String {
        sendState == .sent ? "checkmark" : "applewatch"
    }

    private func send() {
        sendState = .sending
        Task {
            do {
                try await WorkoutScheduling.schedule(
                    workout, on: WorkoutScheduling.defaultDate(for: workout))
                sendState = .sent
            } catch {
                sendState = .failed(error.localizedDescription)
                showError = true
            }
        }
    }
}
