import Foundation
import HealthKit
import Testing
@testable import IronTrainer

struct RecordedZoneTests {
    private func calendar(_ identifier: String) -> Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: identifier)!
        return calendar
    }

    @Test func metadataMustContainAValidIdentifier() {
        let key = HKMetadataKeyTimeZone
        #expect(HealthKitReader.recordedZone(in: nil) == nil)
        #expect(HealthKitReader.recordedZone(in: [:]) == nil)
        #expect(HealthKitReader.recordedZone(in: [key: 123]) == nil)
        #expect(HealthKitReader.recordedZone(in: [key: "Invalid/Zone"]) == nil)
        #expect(HealthKitReader.recordedZone(in: [key: "Asia/Tokyo"]) == calendar("Asia/Tokyo").timeZone)
    }

    @Test func recordedDatesSurviveSuccessiveSyncZones() throws {
        let home = calendar("America/New_York")
        let start = home.date(from: DateComponents(year: 2026, month: 7, day: 20, hour: 23))!
        let end = start.addingTimeInterval(8 * 3600)
        let sleep = SleepSample(stage: .asleepCore, start: start, end: end, sourceBundleID: "watch",
                                uuid: UUID(), recordedZone: home.timeZone)
        let weighIn = end.addingTimeInterval(13 * 3600)
        let mass = QuantitySample(metric: .bodyMass, value: 70, start: weighIn, end: weighIn,
                                  sourceBundleID: "scale", uuid: UUID(), recordedZone: home.timeZone)
        let batches = ["America/New_York", "Asia/Tokyo", "Pacific/Honolulu"].map {
            NightAssembler.assemble(sleep: [sleep], quantities: [mass], calendar: calendar($0))
        }
        for batch in batches {
            #expect(batch.count == 1)
            let json = try JSONSerialization.data(withJSONObject: HealthIngestClient.payload(batch))
            let root = try #require(JSONSerialization.jsonObject(with: json) as? [String: Any])
            let data = try #require(root["data"] as? [String: Any])
            let metrics = try #require(data["metrics"] as? [[String: Any]])
            let points = metrics.flatMap { $0["data"] as? [[String: Any]] ?? [] }
            #expect(points.compactMap { $0["sleepEnd"] as? String } == ["2026-07-21"])
            #expect(points.compactMap { $0["date"] as? String } == ["2026-07-21"])
        }
    }

    @Test func missingZoneUsesTheSyncCalendar() {
        let tokyo = calendar("Asia/Tokyo")
        let start = tokyo.date(from: DateComponents(year: 2026, month: 7, day: 21, hour: 16))!
        let sleep = SleepSample(stage: .asleepCore, start: start, end: start.addingTimeInterval(3600),
                                sourceBundleID: "watch", uuid: UUID())
        let batch = NightAssembler.assemble(sleep: [sleep], quantities: [], calendar: tokyo)
        #expect(batch.first?.day == tokyo.date(from: DateComponents(year: 2026, month: 7, day: 22)))
    }

    @Test func cutoffAndDurationsAcrossDST() {
        let home = calendar("America/New_York")
        for (month, day, hours) in [(3, 8, 7.0), (11, 1, 9.0)] {
            let midnight = home.date(from: DateComponents(year: 2026, month: month, day: day))!
            let cutoff = home.date(bySettingHour: 15, minute: 0, second: 0, of: midnight)!
            #expect(NightAssembler.nightDate(for: cutoff.addingTimeInterval(-1), home) == midnight)
            #expect(NightAssembler.nightDate(for: cutoff, home) == home.date(byAdding: .day, value: 1, to: midnight))
            let end = home.date(bySettingHour: 7, minute: 0, second: 0, of: midnight)!
            let sleep = SleepSample(stage: .asleepDeep, start: midnight.addingTimeInterval(-3600), end: end,
                                    sourceBundleID: "watch", uuid: UUID(), recordedZone: home.timeZone)
            let batch = NightAssembler.assemble(sleep: [sleep], quantities: [], calendar: calendar("Asia/Tokyo"))
            #expect(batch.first?.sleepH == hours)
        }
    }

    @Test func oldestNightAcrossDateLine() {
        let east = calendar("Pacific/Kiritimati")
        let west = calendar("Pacific/Pago_Pago")
        let now = west.date(from: DateComponents(year: 2026, month: 7, day: 21, hour: 12))!
        let window = SyncWindow(days: 7, now: now, calendar: west)
        let start = east.date(from: DateComponents(year: 2026, month: 7, day: 13, hour: 15))!
        let sleep = SleepSample(stage: .asleepCore, start: start, end: start.addingTimeInterval(3600),
                                sourceBundleID: "watch", uuid: UUID(), recordedZone: east.timeZone)
        var older = sleep
        older.recordedZone = west.timeZone
        #expect(window.readStart <= start)
        #expect(window.records(sleep: [sleep], quantities: []).first?.day == window.firstDay)
        #expect(window.records(sleep: [older], quantities: []).isEmpty)
    }
}
