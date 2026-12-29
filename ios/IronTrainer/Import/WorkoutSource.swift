import Foundation

/// Where a `.itw` workout comes from. The MVP ships `FileImportSource`; a
/// `NetworkSource` that calls the backend `/api/export/...` directly can be
/// added later without touching the rest of the app (the "Both" decision).
protocol WorkoutSource {
    func load() async throws -> ItwWorkout
}

/// Reads a `.itw` file the user opened from Files / Mail / AirDrop, or that the
/// system handed us via `onOpenURL`.
struct FileImportSource: WorkoutSource {
    let url: URL

    func load() async throws -> ItwWorkout {
        // Security-scoped access is needed for files outside our sandbox.
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let data = try Data(contentsOf: url)
        return try ItwWorkout.decode(from: data)
    }
}

enum NetworkError: LocalizedError {
    case notSignedIn
    case http(Int)

    var errorDescription: String? {
        switch self {
        case .notSignedIn: return "Connect to Iron Trainer in Settings first."
        case .http(401), .http(403): return "Your sign-in has expired. Pair again in Settings."
        case let .http(code) where code >= 500:
            return "Iron Trainer's server has a problem (error \(code)). Try again later."
        case let .http(code): return "Iron Trainer's server refused the request (error \(code))."
        }
    }
}

private func authedRequest(_ url: URL, bearer: String) -> URLRequest {
    var req = URLRequest(url: url)
    req.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization")
    req.setValue("application/json", forHTTPHeaderField: "Accept")
    return req
}

/// Fetch a single workout: GET /api/export/workout/{id}.itw (bearer-authenticated).
struct NetworkSource: WorkoutSource {
    let baseURL: URL
    let bearer: String
    let workoutID: Int
    var session: URLSession = .shared

    func load() async throws -> ItwWorkout {
        let url = baseURL.appending(path: "/api/export/workout/\(workoutID).itw")
        let (data, resp) = try await session.data(for: authedRequest(url, bearer: bearer))
        if let h = resp as? HTTPURLResponse, h.statusCode != 200 { throw NetworkError.http(h.statusCode) }
        return try ItwWorkout.decode(from: data)
    }
}

/// Fetch the whole plan: GET /api/export/plan.itw (bearer-authenticated).
struct PlanNetworkSource {
    let baseURL: URL
    let bearer: String
    var session: URLSession = .shared

    /// Returns workouts AND the plan meta (race name/date) — the Today view and
    /// widgets need the meta the old API silently discarded.
    func loadPlan() async throws -> TrainingPlan {
        let url = baseURL.appending(path: "/api/export/plan.itw")
        let (data, resp) = try await session.data(for: authedRequest(url, bearer: bearer))
        if let h = resp as? HTTPURLResponse, h.statusCode != 200 { throw NetworkError.http(h.statusCode) }
        let file = try PlanFile.decode(from: data)
        return TrainingPlan(meta: file.plan, workouts: file.workouts)
    }

    /// Run the weekly check-in as a background JOB and poll it home. Holding
    /// one request open for the whole ~30s LLM replan was fragile on a phone —
    /// backgrounding the app or a cellular blip killed the connection while
    /// the server kept working. Submit + short polls survive both.
    func checkin(feel: CheckinFeel? = nil) async throws -> CheckinStory {
        var comps = URLComponents(url: baseURL.appending(path: "/api/plan/checkin"),
                                  resolvingAgainstBaseURL: false)!
        comps.queryItems = [URLQueryItem(name: "async", value: "1")]
        var req = authedRequest(comps.url!, bearer: bearer)
        req.httpMethod = "POST"
        if let feel, !feel.isEmpty {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try JSONEncoder().encode(CheckinRequestBody(inputs: feel))
        }
        let (data, resp) = try await session.data(for: req)
        if let h = resp as? HTTPURLResponse, h.statusCode != 200 { throw NetworkError.http(h.statusCode) }
        let envelope = try JSONDecoder().decode(JobEnvelope.self, from: data)
        return try await pollCheckinJob(id: envelope.job.id)
    }

    /// Poll a check-in job to a terminal state (2s interval, 10min cap).
    /// Mirrors the web's tolerance: a few dropped polls are fine — one blip
    /// must not fail a job that's still running server-side. Definitive
    /// answers (401/403/404) fail fast. Cancellation-cooperative via
    /// Task.sleep, so leaving the screen stops the loop cleanly.
    func pollCheckinJob(id: Int) async throws -> CheckinStory {
        let deadline = Date.now.addingTimeInterval(10 * 60)
        var misses = 0
        while true {
            do {
                let url = baseURL.appending(path: "/api/jobs/\(id)")
                let (data, resp) = try await session.data(for: authedRequest(url, bearer: bearer))
                if let h = resp as? HTTPURLResponse, h.statusCode != 200 {
                    // Any 4xx except 429 is a definitive answer about THIS
                    // request (bad id, lost auth, validation) — fail fast.
                    // 5xx and 429 are proxy/overload noise → miss budget.
                    if (400...499).contains(h.statusCode) && h.statusCode != 429 {
                        throw NetworkError.http(h.statusCode)
                    }
                    throw TransientPollError()
                }
                misses = 0
                let job = try JSONDecoder().decode(CheckinJob.self, from: data)
                switch job.status {
                case "succeeded":
                    guard let story = job.result else { throw NetworkError.http(500) }
                    return story
                case "failed":
                    throw CheckinFailed(message: job.error ?? "check-in failed")
                default:
                    break  // queued / running — keep polling
                }
            } catch is TransientPollError {
                misses += 1
                if misses > 4 { throw NetworkError.http(503) }
            } catch let e as URLError {
                misses += 1  // offline blip / app was suspended mid-request
                if misses > 4 { throw e }
            }
            guard Date.now < deadline else {
                throw CheckinFailed(message: "The check-in is taking too long. Pull down to refresh later.")
            }
            try await Task.sleep(for: .seconds(2))
        }
    }

    /// Today's readiness call (go hard / go easy / rest) from the athlete's
    /// acute:chronic training load. Best-effort: the Today view renders fine
    /// without it, so any failure just means no banner.
    func readinessToday() async -> ReadinessToday? {
        let url = baseURL.appending(path: "/api/metrics/readiness/today")
        guard let (data, resp) = try? await session.data(for: authedRequest(url, bearer: bearer)),
              (resp as? HTTPURLResponse)?.statusCode == 200,
              let readiness = try? JSONDecoder().decode(ReadinessToday.self, from: data)
        else { return nil }
        return readiness
    }

    /// Latest PMC row (CTL/ATL/TSB) for the readiness glance. Nil means the request
    /// failed; an empty list is the answer for an athlete with no training yet.
    private func pmcRows() async -> [PmcRow]? {
        var comps = URLComponents(url: baseURL.appending(path: "/api/metrics/pmc"),
                                  resolvingAgainstBaseURL: false)!
        comps.queryItems = [URLQueryItem(name: "days", value: "1")]
        guard let url = comps.url,
              let (data, resp) = try? await session.data(for: authedRequest(url, bearer: bearer)),
              (resp as? HTTPURLResponse)?.statusCode == 200,
              let out = try? JSONDecoder().decode(PmcDays.self, from: data)
        else { return nil }
        return out.days
    }

    /// Assemble the render-ready readiness glance for the widget snapshot from
    /// readiness/today (+ latest pmc + latest recovery). Best-effort: any missing
    /// piece is left nil, and no readiness at all means the widget shows its
    /// placeholder — the plan snapshot is written independently. `day` is the
    /// day of asking, so an answer that lands after midnight is not taken for the new day's.
    /// `isComplete` is false when a number is missing because its request failed.
    func readinessSnapshot(day: String) async -> (glance: WidgetSnapshot.Readiness, isComplete: Bool)? {
        async let readinessF = readinessToday()
        async let recoveryF = recoveryRows()
        async let pmcF = pmcRows()
        let (readiness, recovery, pmc) = await (readinessF, recoveryF, pmcF)
        guard let readiness else { return nil }
        return (readiness.glance(day: day, recovery: recovery?.first, pmc: pmc?.last),
                recovery != nil && pmc != nil)
    }

    /// Mint a bearer token for the Health Auto Export automation (shown once).
    func mintIngestToken() async throws -> IngestToken {
        var req = authedRequest(baseURL.appending(path: "/api/device/ingest-token"),
                                bearer: bearer)
        req.httpMethod = "POST"
        let (data, resp) = try await session.data(for: req)
        if let h = resp as? HTTPURLResponse, h.statusCode != 200 { throw NetworkError.http(h.statusCode) }
        return try JSONDecoder().decode(IngestToken.self, from: data)
    }

    /// Latest ingested recovery row — the "is my phone actually pushing?" check.
    func latestRecovery() async -> RecoveryDay? {
        await recoveryRows()?.first
    }

    /// Nil means the request failed; an empty list means nothing was ingested yet.
    private func recoveryRows() async -> [RecoveryDay]? {
        // days is a row limit, newest first: 1 is the latest row, not "today only".
        let url = baseURL.appending(path: "/api/health/recovery")
            .appending(queryItems: [URLQueryItem(name: "days", value: "1")])
        guard let (data, resp) = try? await session.data(for: authedRequest(url, bearer: bearer)),
              (resp as? HTTPURLResponse)?.statusCode == 200,
              let out = try? JSONDecoder().decode(RecoveryDays.self, from: data)
        else { return nil }
        return out.days
    }

    /// The id of a check-in job that's already running for this athlete
    /// (started on the web, or before the app was killed) — lets the Today
    /// view re-attach instead of showing nothing.
    func activeCheckinJobID() async -> Int? {
        let url = baseURL.appending(path: "/api/jobs/summary")
        guard let (data, resp) = try? await session.data(for: authedRequest(url, bearer: bearer)),
              (resp as? HTTPURLResponse)?.statusCode == 200,
              let summary = try? JSONDecoder().decode(JobsSummary.self, from: data)
        else { return nil }
        return summary.active["checkin"]?.id
    }
}

struct IngestToken: Decodable {
    let token: String
    let header: String
    let path: String
}

struct RecoveryDay: Decodable {
    let date: String
    let sleep_h: Double?
    let hrv_ms: Double?
    let rhr_bpm: Double?
}

private struct RecoveryDays: Decodable {
    let days: [RecoveryDay]
}

/// One PMC row (subset of /api/metrics/pmc) — training-load state.
struct PmcRow: Decodable {
    let ctl: Double?
    let atl: Double?
    let tsb: Double?
}

private struct PmcDays: Decodable {
    let days: [PmcRow]
}

/// Subjective check-in inputs — 1-5, higher is better, everything optional.
struct CheckinFeel: Encodable, Equatable {
    var energy: Int?
    var sleep: Int?
    var body: Int?
    var stress: Int?
    var note: String?

    var isEmpty: Bool {
        energy == nil && sleep == nil && body == nil && stress == nil
            && (note?.isEmpty ?? true)
    }
}

private struct CheckinRequestBody: Encodable {
    let inputs: CheckinFeel
}

/// Today's readiness call (subset of /api/metrics/readiness/today).
struct ReadinessToday: Decodable, Equatable {
    let status: String
    let call: String?
    let level: String?
    // Optional: the insufficient_data/partial shape omits `reasons` entirely.
    let reasons: [String]?

    /// The render-ready form the banner and the widgets share.
    func glance(day: String, recovery: RecoveryDay? = nil, pmc: PmcRow? = nil) -> WidgetSnapshot.Readiness {
        WidgetSnapshot.Readiness(
            call: status == "ok" ? call : nil, level: level,
            hrvMs: recovery?.hrv_ms, rhrBpm: recovery?.rhr_bpm,
            ctl: pmc?.ctl, atl: pmc?.atl, tsb: pmc?.tsb,
            reason: reasons?.first,
            day: day
        )
    }
}

/// The narrated result of a weekly check-in (subset of the API payload).
struct CheckinStory: Decodable {
    let status: String?
    let story: [String]
}

// ── Job-API payloads (subset of fields the app needs) ────────────────────────

struct JobEnvelope: Decodable {
    let job: JobStatus
}

struct JobStatus: Decodable {
    let id: Int
    let status: String
}

/// A polled check-in job: `result` is the full check-in payload, which
/// CheckinStory decodes (unknown keys ignored).
struct CheckinJob: Decodable {
    let status: String
    let error: String?
    let result: CheckinStory?
}

struct JobsSummary: Decodable {
    let active: [String: JobStatus]
}

struct CheckinFailed: LocalizedError {
    let message: String
    var errorDescription: String? { message }
}

private struct TransientPollError: Error {}

extension PlanNetworkSource {
    func claimReadinessAlert(zone: String) async -> ReadinessAlert? {
        let url = baseURL.appending(path: "/api/metrics/readiness/alert")
            .appending(queryItems: [URLQueryItem(name: "zone", value: zone)])
        var request = authedRequest(url, bearer: bearer)
        request.httpMethod = "POST"
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.timeoutInterval = 6
        // A 202 means today's WHOOP job is still running. Bound polling
        // to leave time for delivery before iOS expires the refresh.
        for attempt in 0..<8 {
            guard !Task.isCancelled,
                  let (data, response) = try? await session.data(for: request),
                  let http = response as? HTTPURLResponse else { return nil }
            if http.statusCode == 200 { return try? JSONDecoder().decode(ReadinessAlert.self, from: data) }
            guard http.statusCode == 202, attempt < 7 else { return nil }
            try? await Task.sleep(for: .seconds(2))
        }
        return nil
    }
}
