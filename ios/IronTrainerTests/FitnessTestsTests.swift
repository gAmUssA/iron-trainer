import XCTest
@testable import IronTrainer

private final class TestsStubURLProtocol: URLProtocol {
    static var handler: ((URLRequest) -> (Int, String))?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        guard let (status, body) = Self.handler?(request) else {
            client?.urlProtocol(self, didFailWithError: URLError(.unsupportedURL))
            return
        }
        let response = HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: nil)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}

final class FitnessTestsTests: XCTestCase {
    private var source: PlanNetworkSource!

    override func setUp() {
        super.setUp()
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [TestsStubURLProtocol.self]
        source = PlanNetworkSource(baseURL: URL(string: "https://example.test")!, bearer: "t",
                                   session: URLSession(configuration: config))
    }

    override func tearDown() {
        TestsStubURLProtocol.handler = nil
        super.tearDown()
    }

    func testReadsTheServerCatalog() async throws {
        TestsStubURLProtocol.handler = { request in
            XCTAssertEqual(request.url?.path, "/api/tests")
            XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer t")
            return (200, """
            {"tests":[
              {"slug":"bike-ftp-20","name":"Bike: 20-min FTP","sport":"Bike","measures":["ftp"],"description":"Ride.",
               "inputs":[{"field":"avg_power_w","label":"Power","unit":"W"}],"prefill_sport":"Bike",
               "last_tested":"2026-12-01","due":false},
              {"slug":"swim-css-400-200","name":"Swim: CSS (400/200)","sport":"Swim","measures":["css_swim"],
               "description":"Swim.","inputs":[],"prefill_sport":null,"last_tested":null,"due":true}
            ],"retest_days":35}
            """)
        }
        let tests = try await source.fitnessTests()
        XCTAssertEqual(tests.map(\.slug), ["bike-ftp-20", "swim-css-400-200"])
        XCTAssertEqual(tests.map(\.lastTested), ["2026-12-01", nil])
        XCTAssertEqual(tests.map(\.due), [false, true])
    }

    func testSchedulesEveryTestOnTheChosenDay() async throws {
        for slug in ["bike-ftp-20", "run-lthr-30", "swim-css-400-200"] {
            var sent: [String: String]?
            TestsStubURLProtocol.handler = { request in
                XCTAssertEqual(request.httpMethod, "POST")
                XCTAssertEqual(request.url?.path, "/api/tests/\(slug)/schedule")
                XCTAssertEqual(request.value(forHTTPHeaderField: "Content-Type"), "application/json")
                sent = request.httpBodyStream.flatMap { stream in
                    stream.open()
                    defer { stream.close() }
                    return try? JSONSerialization.jsonObject(with: stream) as? [String: String]
                }
                return (200, "{}")
            }
            try await source.scheduleTest(slug, on: "2027-01-05")
            XCTAssertEqual(sent, ["date": "2027-01-05"])
        }
    }

    func testARefusedScheduleIsAnError() async {
        for (status, message) in [(400, "You have no active plan. Create one in the web app first."),
                                  (401, "Your sign-in has expired. Pair again in Settings."),
                                  (500, "Iron Trainer's server has a problem (error 500). Try again later.")] {
            TestsStubURLProtocol.handler = { _ in (status, "") }
            do {
                try await source.scheduleTest("bike-ftp-20", on: "2027-01-05")
                XCTFail("\(status) must not look like success")
            } catch {
                XCTAssertEqual(error.localizedDescription, message)
            }
        }
    }

    func testFindsOnlyThisTestFromTodayOn() {
        let ftp = FitnessTest(slug: "bike-ftp-20", name: "Bike: 20-min FTP", sport: "Bike",
                              description: "", lastTested: nil, due: true)
        let days = [("2027-01-09", "Bike: 20-min FTP (test)"), ("2027-01-05", "Bike: 20-min FTP (test)"),
                    ("2026-12-01", "Bike: 20-min FTP (test)"), ("2027-01-04", "Run: 30-min LTHR test (test)"),
                    ("2027-01-04", "Easy ride")]
        let workouts = days.map { day, title in
            ItwWorkout(schemaVersion: 1, generator: nil, date: day, sport: "Bike", title: title,
                       description: nil, durationS: 2700, distanceM: nil, athlete: nil, steps: [])
        }
        XCTAssertEqual(ftp.plannedDays(in: workouts, from: "2027-01-04"), ["2027-01-05", "2027-01-09"])
        XCTAssertEqual(ftp.plannedDays(in: workouts, from: "2027-01-10"), [])
    }
}
