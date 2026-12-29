import BackgroundTasks
import UserNotifications

struct ReadinessAlert: Decodable {
    let day: String
    let readiness: ReadinessToday

    func message(on localDay: String) -> (title: String, body: String)? {
        guard day == localDay, readiness.status == "ok",
              let call = readiness.call,
              let title = ["hard": "GO HARD", "easy": "GO EASY", "rest": "REST"][call],
              let reason = readiness.reasons?.first?.trimmingCharacters(in: .whitespacesAndNewlines),
              !reason.isEmpty else { return nil }
        return (title, reason)
    }
}

struct AlertTime {
    let minute: Int
    var calendar = Calendar(identifier: .gregorian)

    func target(on date: Date) -> Date? {
        guard (0..<1440).contains(minute) else { return nil }
        return calendar.date(bySettingHour: minute / 60, minute: minute % 60, second: 0, of: date)
    }

    func dueDay(at date: Date) -> String? {
        guard let target = target(on: date), (0..<1800).contains(date.timeIntervalSince(target)) else { return nil }
        let c = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!)
    }

    func next(after date: Date) -> Date? {
        guard let target = target(on: date) else { return nil }
        if target > date { return target }
        return calendar.date(byAdding: .day, value: 1, to: date).flatMap { self.target(on: $0) }
    }
}

@MainActor
final class ReadinessAlerts: NSObject, UNUserNotificationCenterDelegate {
    static let shared = ReadinessAlerts()
    static let enabledKey = "readinessEnabled"
    static let minuteKey = "readinessMinute"
    static let defaultMinute = 6 * 60 + 30
    nonisolated private static let identifier = "io.gamov.irontrainer.helper.readiness"
    private let defaults = UserDefaults.standard
    private var revision = 0
    private var foregroundTimer: Task<Void, Never>?
    private var active = false
    private var enabled: Bool { defaults.bool(forKey: Self.enabledKey) }
    private var time: AlertTime {
        AlertTime(minute: defaults.object(forKey: Self.minuteKey) as? Int ?? Self.defaultMinute)
    }

    func register() {
        UNUserNotificationCenter.current().delegate = self
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.identifier, using: .main) { task in
            let work = Task { @MainActor in
                self.schedule()
                await self.check()
                task.setTaskCompleted(success: !Task.isCancelled)
            }
            task.expirationHandler = { work.cancel() }
        }
    }

    func reset() {
        defaults.removeObject(forKey: Self.minuteKey)
        defaults.set(false, forKey: Self.enabledKey)
        changed()
    }

    func changed() {
        revision += 1
        schedule()
        if !enabled {
            let center = UNUserNotificationCenter.current()
            center.removePendingNotificationRequests(withIdentifiers: [Self.identifier])
            center.removeDeliveredNotifications(withIdentifiers: [Self.identifier])
        }
    }

    func setActive(_ active: Bool) {
        self.active = active
        foregroundTimer?.cancel()
        if active {
            schedule()
            Task { await check() }
        }
    }

    private func schedule() {
        foregroundTimer?.cancel()
        let scheduler = BGTaskScheduler.shared
        scheduler.cancel(taskRequestWithIdentifier: Self.identifier)
        guard enabled, let next = time.next(after: .now) else { return }
        if active {
            // Background refresh does not wake an app already in front.
            foregroundTimer = Task {
                do {
                    try await Task.sleep(for: .seconds(max(0, next.timeIntervalSinceNow)))
                } catch { return }
                await check()
                if !Task.isCancelled { schedule() }
            }
        }
        let request = BGAppRefreshTaskRequest(identifier: Self.identifier)
        request.earliestBeginDate = next
        do {
            try scheduler.submit(request)
        } catch {
            // Foreground checks still work when Background App Refresh is off.
            NSLog("Readiness background refresh unavailable: %@", error.localizedDescription)
        }
    }

    func check() async {
        let version = revision
        let zone = TimeZone.current.identifier
        guard enabled, let day = time.dueDay(at: .now),
              let server = defaults.string(forKey: AuthModel.serverKey).flatMap(URL.init(string:)),
              let bearer = Keychain.get(AuthModel.tokenAccount) else { return }
        let center = UNUserNotificationCenter.current()
        let status = await center.notificationSettings().authorizationStatus
        guard enabled, revision == version, !Task.isCancelled else { return }
        if status == .notDetermined { return }
        guard [.authorized, .provisional, .ephemeral].contains(status) else {
            defaults.set(false, forKey: Self.enabledKey)
            changed()
            return
        }
        let start = ContinuousClock.now
        let source = PlanNetworkSource(baseURL: server, bearer: bearer)
        guard let alert = await source.claimReadinessAlert(zone: zone),
              start.duration(to: .now) < .seconds(25),
              !Task.isCancelled, enabled, revision == version, zone == TimeZone.current.identifier,
              time.dueDay(at: .now) == day, let message = alert.message(on: day) else { return }
        let content = UNMutableNotificationContent()
        content.title = message.title
        content.body = message.body
        content.sound = .default
        do {
            try await center.add(UNNotificationRequest(identifier: Self.identifier, content: content, trigger: nil))
            if !enabled || revision != version {
                center.removeDeliveredNotifications(withIdentifiers: [Self.identifier])
            }
        } catch {
            NSLog("Readiness notification failed: %@", error.localizedDescription)
        }
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
                                           willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        notification.request.identifier == Self.identifier ? [.banner, .sound] : []
    }
}
