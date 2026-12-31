import XCTest
import HealthKit
@testable import IronTrainer

/// Every record a sync posts must equal the one assembled from the athlete's whole
/// history, because the server replaces what it stored with whatever is posted.
final class SyncWindowTests: XCTestCase {
    private struct History {
        var sleep: [SleepSample] = []
        var quantities: [QuantitySample] = []
    }

    private let newYork = SyncWindowTests.calendar("America/New_York")

    private static func calendar(_ zone: String) -> Calendar {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: zone)!
        return c
    }

    private func at(_ y: Int, _ mo: Int, _ d: Int, _ h: Int, _ mi: Int = 0, _ s: Int = 0) -> Date {
        newYork.date(from: DateComponents(year: y, month: mo, day: d, hour: h, minute: mi, second: s))!
    }

    /// Wall-clock time on the day `offset` days from `day`; hours may be negative (the evening before).
    private func clock(_ day: Date, _ hour: Int, _ minute: Int = 0) -> Date {
        let date = newYork.date(byAdding: .day, value: hour < 0 ? -1 : 0, to: day)!
        return newYork.date(bySettingHour: (hour + 24) % 24, minute: minute, second: 0, of: date)!
    }

    private func sleep(_ stage: HKCategoryValueSleepAnalysis, _ start: Date, _ end: Date) -> SleepSample {
        SleepSample(stage: stage, start: start, end: end, sourceBundleID: "watch", uuid: UUID())
    }

    private func qty(_ m: QuantityMetric, _ v: Double, _ start: Date, _ end: Date? = nil) -> QuantitySample {
        QuantitySample(metric: m, value: v, start: start, end: end ?? start, sourceBundleID: "watch", uuid: UUID())
    }

    /// Staged sleep 23:00 to 07:00 with gauges that differ between the halves of the night
    /// and of the day, so any missing part changes a value.
    private func nights(_ count: Int, through last: Date) -> History {
        var h = History()
        for back in 0..<count {
            let d = newYork.date(byAdding: .day, value: -back, to: newYork.startOfDay(for: last))!
            h.sleep += [
                sleep(.asleepDeep, clock(d, -1), clock(d, 1)),
                sleep(.asleepCore, clock(d, 1), clock(d, 4)),
                sleep(.awake, clock(d, 4), clock(d, 4, 30)),
                sleep(.asleepREM, clock(d, 4, 30), clock(d, 7)),
            ]
            h.quantities += [
                qty(.hrv, 40, clock(d, 0)), qty(.hrv, 80, clock(d, 6)),
                qty(.respiratoryRate, 12, clock(d, -1), clock(d, 0)),
                qty(.respiratoryRate, 16, clock(d, 5), clock(d, 6)),
                qty(.wristTemperature, 35, clock(d, -1), clock(d, 7)),
                qty(.restingHeartRate, 48, clock(d, 0, 30)), qty(.restingHeartRate, 56, clock(d, 20)),
                qty(.bodyMass, 80, clock(d, 7, 30)), qty(.vo2Max, 50, clock(d, 9)),
            ]
        }
        return h
    }

    /// What HealthKit returns: with no strict option a sample only has to overlap the range.
    private func read(_ h: History, from start: Date, now: Date, strict: Bool = false) -> History {
        History(sleep: h.sleep.filter { (strict ? $0.start : $0.end) >= start && $0.end <= now },
                quantities: h.quantities.filter { (strict ? $0.start : $0.end) >= start && $0.end <= now })
    }

    @discardableResult
    private func assertCompleteRecords(
        _ history: History, days: Int = 7, now: Date, calendar: Calendar? = nil,
        file: StaticString = #filePath, line: UInt = #line
    ) -> [DailyRecovery] {
        let cal = calendar ?? newYork
        let window = SyncWindow(days: days, now: now, calendar: cal)
        let all = read(history, from: .distantPast, now: now)
        let truth = NightAssembler.assemble(sleep: all.sleep, quantities: all.quantities, calendar: cal)
        var posted: [DailyRecovery] = []
        for strict in [true, false] {
            let part = read(history, from: window.readStart, now: now, strict: strict)
            posted = window.records(sleep: part.sleep, quantities: part.quantities)
            for record in posted {
                XCTAssertEqual(record, truth.first { $0.day == record.day }, "at \(now)", file: file, line: line)
            }
            // Today and the `days` days before it are all there.
            let today = cal.startOfDay(for: now)
            for back in 0...days {
                let day = cal.date(byAdding: .day, value: -back, to: today)!
                guard truth.contains(where: { $0.day == day }) else { continue }
                XCTAssertTrue(posted.contains { $0.day == day }, "\(day) missing at \(now)", file: file, line: line)
            }
        }
        return posted
    }

    func testOldestNightIsCompleteWhenSyncingDuringSleepHours() throws {
        let history = nights(14, through: at(2026, 7, 21, 0))
        for hour in [2, 5, 12] {
            let posted = assertCompleteRecords(history, now: at(2026, 7, 21, hour))
            XCTAssertEqual(posted.count, 8)
            let oldest = try XCTUnwrap(posted.first)
            XCTAssertEqual(oldest.day, at(2026, 7, 14, 0))
            XCTAssertEqual(try XCTUnwrap(oldest.sleepH), 7.5, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(oldest.deepH), 2, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(oldest.awakeH), 0.5, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(oldest.hrvMs), 60, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(oldest.respiratoryRate), 14, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(oldest.wristTempC), 35, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(oldest.rhrBpm), 52, accuracy: 0.001)
        }
    }

    func testExactBoundaries() {
        let history = nights(14, through: at(2026, 7, 21, 0))
        for (h, m, s) in [(0, 0, 0), (0, 0, 1), (7, 0, 0), (14, 59, 59), (15, 0, 0), (23, 0, 0), (23, 59, 59)] {
            assertCompleteRecords(history, now: at(2026, 7, 21, h, m, s))
        }
    }

    func testBothDaylightSavingChanges() {
        XCTAssertEqual(newYork.dateInterval(of: .day, for: at(2026, 3, 8, 12))!.duration, 23 * 3600)
        XCTAssertEqual(newYork.dateInterval(of: .day, for: at(2026, 11, 1, 12))!.duration, 25 * 3600)
        for change in [at(2026, 3, 8, 0), at(2026, 11, 1, 0)] {
            let history = nights(24, through: newYork.date(byAdding: .day, value: 9, to: change)!)
            for hour in 0..<(10 * 24) {
                assertCompleteRecords(history, now: change.addingTimeInterval(Double(hour) * 3600))
            }
        }
    }

    func testNapsOnBothSidesOfTheNightBoundary() {
        var history = nights(14, through: at(2026, 7, 21, 0))
        for d in 7...21 {
            history.sleep.append(sleep(.asleepCore, at(2026, 7, d, 14), at(2026, 7, d, 14, 40)))
            history.sleep.append(sleep(.asleepCore, at(2026, 7, d, 16), at(2026, 7, d, 16, 30)))
        }
        // 07:30 is after the night but before the nap that belongs to the same record.
        for (h, m) in [(7, 30), (14, 20), (15, 30), (16, 15), (20, 0)] {
            assertCompleteRecords(history, now: at(2026, 7, 21, h, m))
        }
    }

    func testDaySleeperAcrossTheNightBoundary() {
        var history = History()
        for d in 5...21 {
            history.sleep.append(sleep(.asleepCore, at(2026, 7, d, 9), at(2026, 7, d, 14, 30)))
            history.sleep.append(sleep(.asleepREM, at(2026, 7, d, 14, 30), at(2026, 7, d, 16)))
            history.sleep.append(sleep(.asleepDeep, at(2026, 7, d, 16), at(2026, 7, d, 17)))
        }
        for hour in 0..<24 { assertCompleteRecords(history, now: at(2026, 7, 21, hour)) }
    }

    func testOneSampleForTheWholeNightStraddlingTheReadStart() {
        var history = History()
        for d in 5...21 {
            history.sleep.append(sleep(.asleepUnspecified, at(2026, 7, d - 1, 22), at(2026, 7, d, 6)))
        }
        for hour in 0..<24 { assertCompleteRecords(history, now: at(2026, 7, 21, hour)) }
    }

    func testSyncInAnotherTimeZone() {
        let history = nights(14, through: at(2026, 7, 21, 0))
        for zone in ["Asia/Tokyo", "Europe/Berlin", "Pacific/Honolulu"] {
            for hour in 0..<24 {
                assertCompleteRecords(history, now: at(2026, 7, 21, hour), calendar: Self.calendar(zone))
            }
        }
    }

    func testNewYorkHistorySyncedInTokyo() throws {
        var history = nights(190, through: at(2026, 7, 21, 0))
        for index in history.sleep.indices { history.sleep[index].recordedZone = newYork.timeZone }
        for index in history.quantities.indices { history.quantities[index].recordedZone = newYork.timeZone }
        let tokyo = Self.calendar("Asia/Tokyo")
        let now = at(2026, 7, 21, 8)
        let posted = assertCompleteRecords(history, days: 180, now: now, calendar: tokyo)
        XCTAssertEqual(posted.count, 181)
        let last = try XCTUnwrap(posted.last)
        XCTAssertEqual(last.sleepH, 7.5)
        XCTAssertEqual(last.hrvMs, 60)
        XCTAssertEqual(last.rhrBpm, 48)
        XCTAssertEqual(posted.first?.rhrBpm, 52)
        XCTAssertEqual(posted.first?.sleepH, 7.5)
    }

    func testLongWindow() {
        let history = nights(190, through: at(2026, 7, 21, 0))
        for hour in [2, 5, 12] {
            let now = at(2026, 7, 21, hour)
            let days = NativeHealthSync.windowDays(lastFullSync: nil, now: now)
            XCTAssertEqual(assertCompleteRecords(history, days: days, now: now).count, 181)
        }
    }

    func testNewestNightIsStillPosted() throws {
        let history = nights(14, through: at(2026, 7, 21, 0))
        let newest = try XCTUnwrap(assertCompleteRecords(history, now: at(2026, 7, 21, 7, 5)).last)
        XCTAssertEqual(newest.day, at(2026, 7, 21, 0))
        XCTAssertEqual(try XCTUnwrap(newest.sleepH), 7.5, accuracy: 0.001)
        XCTAssertEqual(try XCTUnwrap(newest.hrvMs), 60, accuracy: 0.001)
        // Mid-sleep the night in progress is posted as far as it goes, as before.
        let partial = try XCTUnwrap(assertCompleteRecords(history, now: at(2026, 7, 21, 4)).last)
        XCTAssertEqual(try XCTUnwrap(partial.sleepH), 5, accuracy: 0.001)
    }

    func testOnlyDataBeforeTheFirstDayPostsNothing() {
        let history = nights(3, through: at(2026, 7, 13, 0))
        XCTAssertTrue(assertCompleteRecords(history, now: at(2026, 7, 21, 5)).isEmpty)
    }
}
