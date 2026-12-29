import Foundation
import XCTest
@testable import IronTrainer

final class ReadinessAlertTests: XCTestCase {
    func testLocalWindowAndTomorrowAcrossDST() throws {
        var time = AlertTime(minute: 330)
        time.calendar.timeZone = try XCTUnwrap(TimeZone(identifier: "America/New_York"))
        let morning = try XCTUnwrap(ISO8601DateFormatter().date(from: "2026-03-07T10:30:00Z"))
        XCTAssertNil(time.dueDay(at: morning - 1))
        XCTAssertEqual(time.dueDay(at: morning), "2026-03-07")
        XCTAssertEqual(time.dueDay(at: morning + 1799), "2026-03-07")
        XCTAssertNil(time.dueDay(at: morning + 1800))
        XCTAssertEqual(time.next(after: morning - 1), morning)
        XCTAssertEqual(time.next(after: morning), morning + 23 * 3600)
    }

    func testOnlyTodaysActualCallAndReason() {
        func alert(_ call: String, reason: String = "Deep fatigue", status: String = "ok") -> ReadinessAlert {
            ReadinessAlert(day: "2026-12-29", readiness: ReadinessToday(
                status: status, call: call, level: nil, reasons: [reason]))
        }
        let today = "2026-12-29"
        XCTAssertEqual(alert("easy").message(on: today)?.title, "GO EASY")
        XCTAssertEqual(alert("hard").message(on: today)?.body, "Deep fatigue")
        XCTAssertEqual(alert("rest").message(on: today)?.title, "REST")
        XCTAssertNil(alert("hard").message(on: "2026-12-30"))
        XCTAssertNil(alert("hard", status: "insufficient_data").message(on: today))
        XCTAssertNil(alert("easy", reason: " ").message(on: today))
        XCTAssertNil(alert("unknown").message(on: today))
    }
}
