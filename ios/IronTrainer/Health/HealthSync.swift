import Foundation
import HealthKit

// Native HealthKit → backend sync (epic iron-trainer-2f2c, task iron-trainer-n1zt).
// Ties the reader (aw8t) + assembler (90iu) to the existing /api/health/ingest
// endpoint, replacing Health Auto Export. Delta-read → assemble → POST → advance
// anchors only on success. The backend upserts per-field (last-write-wins), so
// sending only the fields a sync actually has is safe and incremental.

// MARK: - Payload mapping

private extension QuantityMetric {
    /// The Health-export metric name the backend maps to a daily_recovery column
    /// (mirror of HealthIngest.FIELD).
    var exportName: String {
        switch self {
        case .hrv: "heart_rate_variability"
        case .restingHeartRate: "resting_heart_rate"
        case .respiratoryRate: "respiratory_rate"
        case .wristTemperature: "apple_sleeping_wrist_temperature"
        case .bodyMass: "weight_body_mass"
        case .vo2Max: "vo2max"
        }
    }

    /// Units string sent with each metric. Chosen so the backend's converters pass
    /// the value through unchanged (toKg converts only lb; toCelsius only if it
    /// contains "f") — our values are already ms / count·min⁻¹ / °C / kg.
    var exportUnits: String {
        switch self {
        case .hrv: "ms"
        case .restingHeartRate, .respiratoryRate: "count/min"
        case .wristTemperature: "degC"
        case .bodyMass: "kg"
        case .vo2Max: "mL/min·kg"
        }
    }

    func value(from r: DailyRecovery) -> Double? {
        switch self {
        case .hrv: r.hrvMs
        case .restingHeartRate: r.rhrBpm
        case .respiratoryRate: r.respiratoryRate
        case .wristTemperature: r.wristTempC
        case .bodyMass: r.bodyMassKg
        case .vo2Max: r.vo2Max
        }
    }
}

/// Builds the HAE-shaped payload and POSTs it. Payload building is pure (static)
/// so it's unit-tested without networking.
struct HealthIngestClient {
    let baseURL: URL
    let bearer: String
    var session: URLSession = .shared

    /// POST the payload; returns the number of days the server actually stored.
    /// The backend answers HTTP 200 `{ok:true, days:0}` when it persists nothing
    /// (e.g. a stale/revoked bearer is swallowed per-day), so callers must check
    /// the count — a 2xx alone does not mean the data landed.
    @discardableResult
    func post(_ records: [DailyRecovery]) async throws -> Int {
        var req = URLRequest(url: baseURL.appending(path: "/api/health/ingest"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization")
        req.setValue("native", forHTTPHeaderField: "X-Ingest-Client") // admin ingest-log source tag (bean j05e)
        req.httpBody = try JSONSerialization.data(withJSONObject: Self.payload(records))
        let (data, resp) = try await session.data(for: req)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw NetworkError.http((resp as? HTTPURLResponse)?.statusCode ?? -1)
        }
        return (try? JSONDecoder().decode(IngestAck.self, from: data))?.days ?? 0
    }

    private struct IngestAck: Decodable { let days: Int? }

    /// `{data:{metrics:[{name, units, data:[{date, qty}]}]}}`. Only non-nil fields
    /// are emitted, so a partial sync never overwrites a fuller value (per-field
    /// upsert). Sleep is one `sleep_analysis` record per night keyed by `sleepEnd`.
    static func payload(_ records: [DailyRecovery]) -> [String: Any] {
        var metrics: [[String: Any]] = []

        for metric in QuantityMetric.allCases {
            let data: [[String: Any]] = records.compactMap { r in
                guard let v = metric.value(from: r) else { return nil }
                var point: [String: Any] = ["date": dayString(r.day), "qty": v]
                // Carry provenance on HRV (the recovery driver) so the server can label
                // readiness by source for the WHOOP overlay (bean aydv).
                if metric == .hrv, let src = r.source { point["source"] = src }
                return point
            }
            if !data.isEmpty {
                metrics.append(["name": metric.exportName, "units": metric.exportUnits, "data": data])
            }
        }

        let sleep: [[String: Any]] = records.compactMap { r in
            // Emit a sleep record only when there's an asleep total or a stage.
            guard r.sleepH != nil || r.deepH != nil || r.remH != nil else { return nil }
            var rec: [String: Any] = ["sleepEnd": dayString(r.day)]
            if let v = r.sleepH { rec["totalSleep"] = v }
            if let v = r.deepH { rec["deep"] = v }
            if let v = r.coreH { rec["core"] = v }
            if let v = r.remH { rec["rem"] = v }
            if let v = r.awakeH { rec["awake"] = v }
            return rec
        }
        if !sleep.isEmpty {
            metrics.append(["name": "sleep_analysis", "data": sleep])
        }

        return ["data": ["metrics": metrics]]
    }

    private static let dayFormatter: DateFormatter = {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    /// Distinct days a payload carries: what the server's `days` should equal when
    /// everything was stored.
    static func dayCount(_ payload: [String: Any]) -> Int {
        let metrics = (payload["data"] as? [String: Any])?["metrics"] as? [[String: Any]] ?? []
        let points = metrics.flatMap { $0["data"] as? [[String: Any]] ?? [] }
        return Set(points.compactMap { ($0["date"] ?? $0["sleepEnd"]) as? String }).count
    }

    static func dayString(_ d: Date) -> String { dayFormatter.string(from: d) }
}

// MARK: - Sync orchestrator

/// Reads recovery deltas, assembles, POSTs, and advances anchors only after the
/// server confirms. Registers observer queries + hourly background delivery, and
/// exposes a foreground/manual `sync()`. Self-contained auth (reads the same
/// UserDefaults/Keychain AuthModel writes) so it works from a background wake-up.
@MainActor
final class NativeHealthSync: ObservableObject {
    static let shared = NativeHealthSync()

    /// How many recent days each sync re-reads and re-sends. Overlapping re-sends
    /// (like HAE's) make the sync self-healing: a failed/no-op POST, an edit, or a
    /// deletion within the window is corrected on the next sync. The backend upsert
    /// dedupes. Bounds cost — a week of samples is tiny.
    nonisolated static let syncWindowDays = 7

    /// Cleared on pairing changes, so a new server or account gets a full backfill.
    /// Renaming the key makes every install send its full history once more: version 2
    /// repairs nights that earlier builds overwrote with partial ones.
    nonisolated static let lastFullSyncKey = "healthkit.lastFullSync.v2"

    /// Days to read so a gap since the last fully stored sync is backfilled. Without
    /// one (new install, new pairing) it reads the longest supported history.
    nonisolated static func windowDays(lastFullSync: Date?, now: Date) -> Int {
        let longest = HealthKitReader.historyWindowDays
        guard let lastFullSync else { return longest }
        let gap = Calendar.current.dateComponents([.day], from: lastFullSync, to: now).day ?? longest
        return min(longest, max(0, gap) + syncWindowDays)
    }

    private let store = HKHealthStore()
    private let reader = HealthKitReader()
    private var observers: [HKObserverQuery] = []

    @Published private(set) var isSyncing = false
    @Published private(set) var lastSync: Date?
    @Published private(set) var lastError: String?

    /// Runs after a sync that stored something new, with the session that stored it.
    /// Returns whether every answer arrived; if not, the next sync runs it again.
    var onStored: ((PlanNetworkSource) async -> Bool)?

    let upload = HealthUpload()

    private init() {}

    private var baseURL: URL? {
        UserDefaults.standard.string(forKey: AuthModel.serverKey).flatMap(URL.init(string:))
    }
    private var bearer: String? { Keychain.get(AuthModel.tokenAccount) }

    /// Register ONE observer + hourly background delivery PER read type. Observers
    /// are created once (guarded on the whole set, not per iteration); background
    /// delivery is re-enabled on every call so it activates once the user grants
    /// access. Safe to call before auth — the handler no-ops until signed in.
    func registerBackgroundDelivery() {
        guard HKHealthStore.isHealthDataAvailable() else { return }
        let sampleTypes = HealthKitAuthorizer.readTypes.compactMap { $0 as? HKSampleType }
        if observers.isEmpty {
            for sampleType in sampleTypes {
                let observer = HKObserverQuery(sampleType: sampleType, predicate: nil) { [weak self] _, completion, _ in
                    Task { @MainActor in
                        defer { completion() }   // ALWAYS — 3 misses disables delivery
                        await self?.sync()
                    }
                }
                store.execute(observer)
                observers.append(observer)
            }
        }
        for sampleType in sampleTypes {
            store.enableBackgroundDelivery(for: sampleType, frequency: .hourly) { _, _ in }
        }
    }

    /// Read the window since the last full sync → assemble → POST. Idempotent and self-healing:
    /// no anchors are advanced, so nothing is ever consumed-past-unsent. A 2xx that
    /// stored 0 days (revoked bearer) is treated as a failure, not success, and the
    /// next sync retries the same window.
    func sync() async {
        guard !isSyncing, let baseURL, let bearer else { return }
        // Outside storeWindow, so a slow answer here can't block the next sync.
        // A re-pair during the POST must not fetch the old account's readiness.
        let source = PlanNetworkSource(baseURL: baseURL, bearer: bearer)
        if await storeWindow(to: source), self.bearer == bearer, let onStored {
            await upload.refreshIfChanged(from: source, onStored)
        }
    }

    /// A new session starts with a full backfill and a readiness refresh.
    func forgetSession() {
        UserDefaults.standard.removeObject(forKey: Self.lastFullSyncKey)
        upload.forget()
    }

    /// Returns whether the server stored anything.
    private func storeWindow(to source: PlanNetworkSource) async -> Bool {
        isSyncing = true
        defer { isSyncing = false }
        do {
            let started = Date()
            let lastFullSync = UserDefaults.standard.object(forKey: Self.lastFullSyncKey) as? Date
            let days = Self.windowDays(lastFullSync: lastFullSync, now: started)
            let window = SyncWindow(days: days, now: started)
            let (quantities, sleep) = try await reader.recentSamples(in: window)
            let records = window.records(sleep: sleep, quantities: quantities)
            // Nothing to send is not an error, but it is not a full sync either: denied
            // read access looks exactly like this.
            guard !records.isEmpty else {
                lastSync = Date()
                lastError = nil
                return false
            }
            let (stored, isComplete) = try await upload.post(records, to: source)
            if stored == 0 {
                lastError = "The server saved no data. Your sign-in may have expired, so pair again."
                return false
            } else {
                lastSync = Date()
                lastError = nil
                // A re-pair during the POST must not mark the new account as synced.
                if isComplete, self.bearer == source.bearer {
                    UserDefaults.standard.set(started, forKey: Self.lastFullSyncKey)
                }
                return true
            }
        } catch {
            lastError = Self.message(for: error)
            return false
        }
    }

    /// Nil before the user has connected Apple Health: that is not a sync failure.
    nonisolated static func message(for error: Error) -> String? {
        (error as? HKError)?.code == .errorAuthorizationNotDetermined ? nil : error.localizedDescription
    }
}
