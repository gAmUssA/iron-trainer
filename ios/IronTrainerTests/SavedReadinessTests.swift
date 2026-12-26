import XCTest
@testable import IronTrainer

/// Answers by path. A request whose bearer is in `held` waits for `release`,
/// so a test can choose the order in which overlapping requests are answered.
private final class ReadinessStub: URLProtocol {
    static let lock = NSLock()
    static var calls: [String: String] = [:]   // bearer → call; a missing bearer is offline
    static var held: Set<String> = []
    static var waiting: [String: [() -> Void]] = [:]
    static var onRequest: (() -> Void)?

    static func reset() {
        lock.withLock { calls = [:]; held = []; waiting = [:]; onRequest = nil }
    }

    static func release(_ bearer: String) {
        let answers = lock.withLock { held.remove(bearer); return waiting.removeValue(forKey: bearer) ?? [] }
        answers.forEach { $0() }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        let bearer = request.value(forHTTPHeaderField: "Authorization")?.replacingOccurrences(of: "Bearer ", with: "") ?? ""
        let hold = Self.lock.withLock {
            guard Self.held.contains(bearer) else { return false }
            Self.waiting[bearer, default: []].append { self.answer(bearer) }
            return true
        }
        Self.lock.withLock { Self.onRequest }?()
        if !hold { answer(bearer) }
    }

    private func answer(_ bearer: String) {
        guard let call = Self.lock.withLock({ Self.calls[bearer] }) else {
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
        let body: String
        switch request.url!.path() {
        case "/api/metrics/readiness/today":
            body = call == "none" ? #"{"status":"insufficient_data","reasons":["too little data"]}"#
                                  : #"{"status":"ok","call":"\#(call)","level":"amber","reasons":["because"]}"#
        case "/api/health/recovery": body = #"{"days":[{"date":"2026-03-10","hrv_ms":41}]}"#
        default: body = #"{"days":[{"ctl":50,"atl":60,"tsb":-10}]}"#
        }
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil,
                                                              headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}

/// The banner starts from the call saved for the widgets. That is only safe while an
/// old call, another account's call or a superseded answer can never pass for today's.
@MainActor
final class SavedReadinessTests: XCTestCase {
    private let today = "2026-03-10"
    private let now = Calendar.current.date(from: DateComponents(year: 2026, month: 3, day: 10, hour: 7))!
    private let nextDay = Calendar.current.date(from: DateComponents(year: 2026, month: 3, day: 11, hour: 0, minute: 1))!

    override func setUp() {
        super.setUp()
        ReadinessStub.reset()
        PlanCache.clear()
        SharedStore.clear()
    }

    override func tearDown() {
        ReadinessStub.reset()
        PlanCache.clear()
        SharedStore.clear()
        super.tearDown()
    }

    // MARK: fixtures

    private func source(_ bearer: String) -> PlanNetworkSource {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [ReadinessStub.self]
        return PlanNetworkSource(baseURL: URL(string: "https://example.test")!, bearer: bearer,
                                 session: URLSession(configuration: config))
    }

    private func saved(_ call: String?, day: String?) -> WidgetSnapshot.Readiness {
        .init(call: call, level: "green", hrvMs: 50, rhrBpm: 48, ctl: 50, atl: 60, tsb: -10, reason: "saved", day: day)
    }

    /// A model as it is right after launch, with `readiness` saved by an earlier run.
    private func launch(saving readiness: WidgetSnapshot.Readiness?) -> ImportModel {
        let plan = TrainingPlan(meta: nil, workouts: [
            ItwWorkout(schemaVersion: 1, generator: nil, date: today, sport: "Bike", title: "Ride", description: nil,
                       durationS: 3600, distanceM: nil, athlete: nil, steps: []),
        ])
        PlanCache.write(plan)
        XCTAssertTrue(SharedStore.write(WidgetSnapshot.build(from: plan, today: now, readiness: readiness)))
        return ImportModel()
    }

    private func shownCall(_ model: ImportModel, on day: String) -> String? {
        model.readiness.flatMap { $0.isCall(for: day) ? $0.call : nil }
    }

    // MARK: what is on screen before any answer

    func testTodaysSavedCallIsThereAtLaunch() {
        XCTAssertEqual(shownCall(launch(saving: saved("hard", day: "2026-03-10")), on: today), "hard")
    }

    func testAnotherDaysOrUndatedCallIsNotShown() {
        XCTAssertNil(shownCall(launch(saving: saved("hard", day: "2026-03-09")), on: today))
        XCTAssertNil(shownCall(launch(saving: saved("hard", day: "2026-03-11")), on: today))
        XCTAssertNil(shownCall(launch(saving: saved("hard", day: nil)), on: today))
        XCTAssertNil(shownCall(launch(saving: saved(nil, day: "2026-03-10")), on: today))
    }

    func testCorruptSnapshotShowsNothingAndIsRepaired() async throws {
        _ = launch(saving: saved("hard", day: today))
        let dir = try XCTUnwrap(FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: SharedStore.appGroupID))
        try Data("not json".utf8).write(to: dir.appendingPathComponent("snapshot.json"))
        let model = ImportModel()
        XCTAssertNil(model.readiness)

        ReadinessStub.calls = ["a": "easy"]
        await model.refreshReadiness(from: source("a"), now: now)
        XCTAssertEqual(shownCall(model, on: today), "easy")
        XCTAssertEqual(SharedStore.read()?.readiness?.call, "easy")
    }

    // MARK: network answers

    func testNetworkAnswerReplacesTheSavedCall() async {
        let model = launch(saving: saved("hard", day: today))
        ReadinessStub.calls = ["a": "easy"]
        await model.refreshReadinessCall(from: source("a"), now: now)
        XCTAssertEqual(shownCall(model, on: today), "easy")
    }

    func testNoCallIsAnAnswerAndRemovesTheSavedOne() async {
        let model = launch(saving: saved("hard", day: today))
        ReadinessStub.calls = ["a": "none"]
        await model.refreshReadinessCall(from: source("a"), now: now)
        XCTAssertNil(shownCall(model, on: today))
    }

    func testFailedRequestsKeepTheSavedCall() async {
        let model = launch(saving: saved("hard", day: today))
        await model.refreshReadinessCall(from: source("offline"), now: now)
        await model.refreshReadiness(from: source("offline"), now: now)
        XCTAssertEqual(shownCall(model, on: today), "hard")
        XCTAssertEqual(SharedStore.read()?.readiness, saved("hard", day: today))
    }

    func testRefreshAfterASyncUpdatesBannerAndSnapshot() async {
        let model = launch(saving: saved("hard", day: today))
        ReadinessStub.calls = ["a": "easy"]
        await model.refreshReadiness(from: source("a"), now: now)
        XCTAssertEqual(shownCall(model, on: today), "easy")
        XCTAssertEqual(SharedStore.read()?.readiness,
                       .init(call: "easy", level: "amber", hrvMs: 41, rhrBpm: nil, ctl: 50, atl: 60, tsb: -10,
                             reason: "because", day: "2026-03-10"))
    }

    func testAnswerFromBeforeTheSyncCannotUndoTheOneAfterIt() async {
        let model = launch(saving: nil)
        ReadinessStub.calls = ["before": "hard", "after": "easy"]
        let before = await start("before") { await model.refreshReadiness(from: self.source("before"), now: self.now) }

        await model.refreshReadiness(from: source("after"), now: now)
        ReadinessStub.release("before")
        await before.value

        XCTAssertEqual(shownCall(model, on: today), "easy")
        XCTAssertEqual(SharedStore.read()?.readiness?.call, "easy")
    }

    // MARK: accounts and days

    func testForgettingThePlanDropsTheCallAndAnyAnswerStillOnItsWay() async {
        let model = launch(saving: saved("hard", day: today))
        ReadinessStub.calls = ["old": "rest"]
        let old = await start("old") { await model.refreshReadiness(from: self.source("old"), now: self.now) }

        model.forgetPlan()
        XCTAssertNil(model.readiness)
        ReadinessStub.release("old")
        await old.value

        XCTAssertNil(model.readiness, "the old account's answer must not reach the new one")
        XCTAssertNil(SharedStore.read())
    }

    func testYesterdaysCallLeavesTheScreenWhenTheDayChangesOffline() async {
        let model = launch(saving: saved("hard", day: today))
        await model.refreshReadinessCall(from: source("offline"), now: nextDay)
        XCTAssertNil(model.readiness)
    }

    func testAnswerAskedForBeforeMidnightIsNotTheNewDaysCall() async {
        let model = launch(saving: nil)
        ReadinessStub.calls = ["a": "hard"]
        await model.refreshReadiness(from: source("a"), now: now)
        XCTAssertNil(shownCall(model, on: "2026-03-11"))
        XCTAssertEqual(SharedStore.read()?.readiness?.isStale(on: "2026-03-11"), true)
    }

    /// Starts `work` and returns once its first request, held for `bearer`, has been sent.
    private func start(_ bearer: String, _ work: @escaping @MainActor () async -> Void) async -> Task<Void, Never> {
        let sent = expectation(description: "\(bearer) sent")
        sent.assertForOverFulfill = false
        ReadinessStub.lock.withLock {
            ReadinessStub.held = [bearer]
            ReadinessStub.onRequest = { sent.fulfill() }
        }
        let task = Task { await work() }
        await fulfillment(of: [sent], timeout: 5)
        ReadinessStub.lock.withLock { ReadinessStub.onRequest = nil }
        return task
    }
}
