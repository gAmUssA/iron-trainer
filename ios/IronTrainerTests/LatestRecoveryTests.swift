import XCTest
@testable import IronTrainer

/// Records the request and answers with a canned body, so the test can see
/// exactly what the app asks the server for.
private final class RecoveryStubURLProtocol: URLProtocol {
    static var handler: ((URLRequest) throws -> (HTTPURLResponse, Data))?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        guard let handler = Self.handler else {
            client?.urlProtocol(self, didFailWithError: URLError(.unsupportedURL))
            return
        }
        do {
            let (response, data) = try handler(request)
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }
}

/// The widget and Settings only show the newest recovery row, so the app must
/// ask for one row rather than the server's 35-day default.
final class LatestRecoveryTests: XCTestCase {

    private var source: PlanNetworkSource!

    override func setUp() {
        super.setUp()
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [RecoveryStubURLProtocol.self]
        source = PlanNetworkSource(baseURL: URL(string: "https://example.test")!,
                                   bearer: "t",
                                   session: URLSession(configuration: config))
    }

    override func tearDown() {
        RecoveryStubURLProtocol.handler = nil
        super.tearDown()
    }

    private func serve(_ body: String, status: Int = 200, seen: @escaping (URLRequest) -> Void = { _ in }) {
        RecoveryStubURLProtocol.handler = { req in
            seen(req)
            return (HTTPURLResponse(url: req.url!, statusCode: status,
                                    httpVersion: nil, headerFields: nil)!, Data(body.utf8))
        }
    }

    func testAlertClaimUsesLocalZoneAndNeverFallsBackToAnOldAnswer() async {
        serve(#"{"day":"2026-12-29","readiness":{"status":"ok","call":"easy","reasons":["Deep fatigue"]}}"#) { request in
            XCTAssertEqual(request.httpMethod, "POST")
            XCTAssertEqual(request.url?.path, "/api/metrics/readiness/alert")
            XCTAssertEqual(request.url?.query, "zone=America/New_York")
            XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer t")
            XCTAssertEqual(request.cachePolicy, .reloadIgnoringLocalCacheData)
        }
        let answer = await source.claimReadinessAlert(zone: "America/New_York")
        XCTAssertEqual(answer?.message(on: "2026-12-29")?.body, "Deep fatigue")
        for status in [204, 401, 500] {
            serve("", status: status)
            let silent = await source.claimReadinessAlert(zone: "America/New_York")
            XCTAssertNil(silent)
        }
    }

    func testAsksTheServerForASingleRow() async {
        var requested: URLRequest?
        serve(#"{"days":[{"date":"2026-07-13","sleep_h":7.5,"hrv_ms":60.0,"rhr_bpm":48.0}]}"#) {
            requested = $0
        }

        _ = await source.latestRecovery()

        XCTAssertEqual(requested?.url?.absoluteString,
                       "https://example.test/api/health/recovery?days=1")
        XCTAssertEqual(requested?.value(forHTTPHeaderField: "Authorization"), "Bearer t")
    }

    func testReturnsTheNewestRow() async {
        serve(#"{"days":[{"date":"2026-07-13","sleep_h":7.5,"hrv_ms":60.0,"rhr_bpm":48.0}]}"#)

        let day = await source.latestRecovery()

        XCTAssertEqual(day?.date, "2026-07-13")
        XCTAssertEqual(day?.sleep_h, 7.5)
        XCTAssertEqual(day?.hrv_ms, 60.0)
        XCTAssertEqual(day?.rhr_bpm, 48.0)
    }

    func testNoRowsYetIsNil() async {
        serve(#"{"days":[]}"#)

        let day = await source.latestRecovery()

        XCTAssertNil(day)
    }

    func testServerErrorIsNil() async {
        serve(#"{"detail":"nope"}"#, status: 500)

        let day = await source.latestRecovery()

        XCTAssertNil(day)
    }
}
