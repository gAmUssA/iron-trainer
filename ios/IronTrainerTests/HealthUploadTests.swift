import XCTest
@testable import IronTrainer

/// Answers the ingest POST and the three readiness GETs, and counts them.
private final class UploadStub: URLProtocol {
    static let lock = NSLock()
    static var requests: [String] = []
    static var failing: Set<String> = []
    static var empty: Set<String> = []
    static var storedDays = 1

    static func reset() {
        lock.withLock { requests = []; failing = []; empty = []; storedDays = 1 }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        let path = request.url!.path()
        let (fails, isEmpty, storedDays) = Self.lock.withLock {
            Self.requests.append("\(request.httpMethod!) \(path)")
            return (Self.failing.contains(path), Self.empty.contains(path), Self.storedDays)
        }
        guard !fails else {
            client?.urlProtocol(self, didFailWithError: URLError(.timedOut))
            return
        }
        let body = switch path {
        case "/api/health/ingest": #"{"ok":true,"days":\#(storedDays)}"#
        case "/api/metrics/readiness/today": #"{"status":"ok","call":"easy","level":"amber","reasons":["because"]}"#
        case _ where isEmpty: #"{"days":[]}"#
        case "/api/health/recovery": #"{"days":[{"date":"2026-03-10","hrv_ms":41}]}"#
        default: #"{"days":[{"ctl":50,"atl":60,"tsb":-10}]}"#
        }
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil,
                                                              headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}

/// Every sync posts. Only one that may have changed the server's answer pays for the three GETs.
@MainActor
final class HealthUploadTests: XCTestCase {
    private static let readiness = "/api/metrics/readiness/today"
    private static let recovery = "/api/health/recovery"
    private static let pmc = "/api/metrics/pmc"

    private let now = Calendar.current.date(from: DateComponents(year: 2026, month: 3, day: 10, hour: 7))!
    private let nextDay = Calendar.current.date(from: DateComponents(year: 2026, month: 3, day: 11, hour: 0, minute: 1))!
    private var upload: HealthUpload!
    private var model: ImportModel!

    override func setUp() {
        super.setUp()
        UploadStub.reset()
        PlanCache.clear()
        SharedStore.clear()
        upload = HealthUpload()
        model = ImportModel()
    }

    override func tearDown() {
        UploadStub.reset()
        PlanCache.clear()
        SharedStore.clear()
        super.tearDown()
    }

    // MARK: fixtures

    private func source(_ bearer: String = "a", server: String = "https://example.test") -> PlanNetworkSource {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [UploadStub.self]
        return PlanNetworkSource(baseURL: URL(string: server)!, bearer: bearer, session: URLSession(configuration: config))
    }

    private func night(hrv: Double = 50, daysAgo: Int = 0) -> DailyRecovery {
        let day = Calendar.current.date(byAdding: .day, value: -daysAgo, to: Calendar.current.startOfDay(for: now))!
        return DailyRecovery(day: day, deepH: 1.5, hrvMs: hrv)
    }

    /// What `NativeHealthSync.sync()` does once the records are assembled.
    private func sync(_ records: [DailyRecovery]? = nil, to target: PlanNetworkSource? = nil, now: Date? = nil,
                      with other: HealthUpload? = nil) async throws {
        let (upload, target, now) = (other ?? self.upload!, target ?? source(), now ?? self.now)
        _ = try await upload.post(records ?? [night()], to: target, now: now)
        await upload.refreshIfChanged(from: target) { await self.model.refreshReadiness(from: $0, now: now) }
    }

    private func assertRequests(posts: Int, gets: Int, file: StaticString = #filePath, line: UInt = #line) {
        let requests = UploadStub.lock.withLock { UploadStub.requests }
        XCTAssertEqual(requests.filter { $0 == "POST /api/health/ingest" }.count, posts, "posts", file: file, line: line)
        XCTAssertEqual(requests.filter { $0.hasPrefix("GET ") }.count, gets, "gets", file: file, line: line)
    }

    // MARK: nothing new

    func testIdenticalSyncsPostEachTimeButRefreshOnce() async throws {
        try await sync()
        try await sync()
        assertRequests(posts: 2, gets: 3)
        XCTAssertEqual(model.readiness?.call, "easy")
    }

    func testAnEmptyListIsAnAnswerNotAFailure() async throws {
        UploadStub.empty = [Self.recovery, Self.pmc]
        try await sync()
        try await sync()
        assertRequests(posts: 2, gets: 3)
    }

    // MARK: something new

    func testAChangedValueRefreshes() async throws {
        try await sync()
        try await sync([night(hrv: 51)])
        assertRequests(posts: 2, gets: 6)
    }

    func testANewLocalDayRefreshes() async throws {
        try await sync()
        try await sync(now: nextDay)
        assertRequests(posts: 2, gets: 6)
    }

    func testANewBearerRefreshes() async throws {
        try await sync()
        try await sync(to: source("b"))
        assertRequests(posts: 2, gets: 6)
    }

    func testANewServerRefreshes() async throws {
        try await sync()
        try await sync(to: source(server: "https://other.test"))
        assertRequests(posts: 2, gets: 6)
    }

    func testTheLongSyncAfterAnUpdateRefreshes() async throws {
        UploadStub.storedDays = 180
        try await sync()
        try await sync((0..<180).reversed().map { night(daysAgo: $0) })
        assertRequests(posts: 2, gets: 6)
    }

    // MARK: failures

    func testAnyFailedAnswerIsAskedForAgain() async throws {
        for path in [Self.readiness, Self.recovery, Self.pmc] {
            UploadStub.reset()
            let upload = HealthUpload()
            UploadStub.failing = [path]
            try await sync(with: upload)
            UploadStub.failing = []
            try await sync(with: upload)
            try await sync(with: upload)
            assertRequests(posts: 3, gets: 6)
        }
    }

    func testAPartlyStoredSyncRefreshesAgainOnceTheRestIsStored() async throws {
        let records = [night(daysAgo: 1), night()]
        try await sync(records)
        UploadStub.storedDays = 2
        try await sync(records)
        try await sync(records)
        assertRequests(posts: 3, gets: 6)
    }

    /// The server may have stored a POST whose answer never came back.
    func testGoingBackToOldValuesAfterAFailedPostRefreshes() async throws {
        try await sync()
        UploadStub.failing = ["/api/health/ingest"]
        do {
            try await sync([night(hrv: 51)])
            XCTFail("the POST must fail")
        } catch {}
        UploadStub.failing = []
        try await sync()
        assertRequests(posts: 3, gets: 6)
    }

    func testARefreshOvertakenByNewDataDoesNotCount() async throws {
        let target = source()
        _ = try await upload.post([night()], to: target, now: now)
        await upload.refreshIfChanged(from: target) { _ in
            _ = try? await self.upload.post([self.night(hrv: 51)], to: target, now: self.now)
            return true
        }
        try await sync([night(hrv: 51)])
        assertRequests(posts: 3, gets: 3)
    }

    // MARK: sessions

    func testForgettingTheSessionRefreshesAgain() async throws {
        try await sync()
        upload.forget()
        try await sync()
        assertRequests(posts: 2, gets: 6)
    }

    /// Sign-out and pairing call this. `AuthModel.signOut` itself would revoke a real token.
    func testForgettingTheSharedSessionForgetsItsUpload() async throws {
        let shared = NativeHealthSync.shared
        let key = NativeHealthSync.lastFullSyncKey
        let saved = UserDefaults.standard.object(forKey: key)
        addTeardownBlock { @MainActor in
            shared.upload.forget()
            UserDefaults.standard.set(saved, forKey: key)
        }
        UserDefaults.standard.set(now, forKey: key)
        try await sync(with: shared.upload)

        shared.forgetSession()

        XCTAssertNil(UserDefaults.standard.object(forKey: key))
        try await sync(with: shared.upload)
        assertRequests(posts: 2, gets: 6)
    }
}
