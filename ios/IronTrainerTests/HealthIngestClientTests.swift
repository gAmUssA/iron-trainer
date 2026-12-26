import XCTest
@testable import IronTrainer

/// Payload-shape tests for the native ingest client (iron-trainer-n1zt). Verifies
/// the HAE-compatible structure and that only non-nil fields are emitted (so a
/// partial sync can't overwrite fuller values under the backend's per-field upsert).
final class HealthIngestClientTests: XCTestCase {
    private func day(_ y: Int, _ m: Int, _ d: Int) -> Date {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = .current
        return c.date(from: DateComponents(year: y, month: m, day: d))!
    }

    private func metrics(_ payload: [String: Any]) -> [[String: Any]] {
        ((payload["data"] as? [String: Any])?["metrics"] as? [[String: Any]]) ?? []
    }

    func testPayloadMapsNamesAndOmitsNilFields() {
        var r = DailyRecovery(day: day(2026, 7, 21))
        r.hrvMs = 55
        r.rhrBpm = 48
        r.source = "com.whoop"   // provenance rides HRV only (aydv)
        r.deepH = 1.2
        r.coreH = 4
        r.remH = 1.5
        // vo2Max / bodyMass / respiratoryRate / wristTempC left nil

        let ms = metrics(HealthIngestClient.payload([r]))
        let names = ms.compactMap { $0["name"] as? String }
        XCTAssertTrue(names.contains("heart_rate_variability"))
        XCTAssertTrue(names.contains("resting_heart_rate"))
        XCTAssertTrue(names.contains("sleep_analysis"))
        XCTAssertFalse(names.contains("vo2max"))          // nil → omitted
        XCTAssertFalse(names.contains("weight_body_mass"))
        XCTAssertFalse(names.contains("respiratory_rate"))

        let hrv = ms.first { $0["name"] as? String == "heart_rate_variability" }!
        XCTAssertEqual(hrv["units"] as? String, "ms")
        let point = (hrv["data"] as! [[String: Any]])[0]
        XCTAssertEqual(point["qty"] as? Double, 55)
        XCTAssertNotNil(point["date"] as? String)
        XCTAssertEqual(point["source"] as? String, "com.whoop")   // provenance on HRV
        // …but not on other metrics.
        let rhr = ms.first { $0["name"] as? String == "resting_heart_rate" }!
        XCTAssertNil((rhr["data"] as! [[String: Any]])[0]["source"])

        let sleep = ms.first { $0["name"] as? String == "sleep_analysis" }!
        let srec = (sleep["data"] as! [[String: Any]])[0]
        XCTAssertEqual(srec["deep"] as? Double, 1.2)
        XCTAssertEqual(srec["core"] as? Double, 4)
        XCTAssertEqual(srec["totalSleep"] as! Double, 6.7, accuracy: 0.001)  // deep+core+rem
        XCTAssertNotNil(srec["sleepEnd"] as? String)
        XCTAssertNil(srec["awake"])   // awake was nil → omitted
    }

    func testEmptyRecordsProduceNoMetrics() {
        XCTAssertTrue(metrics(HealthIngestClient.payload([])).isEmpty)
    }

    func testGaugeOnlyRecordEmitsNoSleep() {
        var r = DailyRecovery(day: day(2026, 7, 21))
        r.bodyMassKg = 80
        let names = metrics(HealthIngestClient.payload([r])).compactMap { $0["name"] as? String }
        XCTAssertEqual(names, ["weight_body_mass"])   // no sleep_analysis
    }

    func testDayCountIsDistinctAcrossMetricsAndSleep() {
        var a = DailyRecovery(day: day(2026, 7, 21)); a.hrvMs = 55; a.deepH = 7
        var b = DailyRecovery(day: day(2026, 7, 22)); b.rhrBpm = 48
        var awakeOnly = DailyRecovery(day: day(2026, 7, 23)); awakeOnly.awakeH = 1   // never emitted

        XCTAssertEqual(HealthIngestClient.dayCount(HealthIngestClient.payload([a, b, awakeOnly])), 2)
        XCTAssertEqual(HealthIngestClient.dayCount(HealthIngestClient.payload([])), 0)
    }

    func testSyncWindowBackfillsTheGapSinceTheLastFullSync() {
        func window(_ last: Date?) -> Int {
            NativeHealthSync.windowDays(lastFullSync: last, now: day(2026, 12, 24))
        }
        XCTAssertEqual(window(day(2026, 12, 24)), 7)     // regular use: unchanged overlap
        XCTAssertEqual(window(day(2026, 11, 24)), 37)    // a month away
        XCTAssertEqual(window(day(2025, 12, 24)), 180)   // capped
        XCTAssertEqual(window(nil), 180)                 // new install or pairing
        XCTAssertEqual(window(day(2026, 12, 25)), 7)     // clock moved back
    }

    func testUpdateFromAnEarlierBuildSendsTheFullHistoryOnce() throws {
        let suite = "HealthIngestClientTests.fullSync"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let now = day(2026, 12, 26)
        func window() -> Int {
            NativeHealthSync.windowDays(
                lastFullSync: defaults.object(forKey: NativeHealthSync.lastFullSyncKey) as? Date, now: now)
        }
        defaults.set(now, forKey: "healthkit.lastFullSync")   // written by the earlier build
        XCTAssertEqual(window(), 180)
        defaults.set(now, forKey: NativeHealthSync.lastFullSyncKey)
        XCTAssertEqual(window(), 7)
    }
}
