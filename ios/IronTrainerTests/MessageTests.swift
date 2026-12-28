import HealthKit
import XCTest
@testable import IronTrainer

final class MessageTests: XCTestCase {

    func testUnconnectedHealthIsNotASyncError() {
        XCTAssertNil(NativeHealthSync.message(for: HKError(.errorAuthorizationNotDetermined)))
        XCTAssertNotNil(NativeHealthSync.message(for: HKError(.errorDatabaseInaccessible)))
        XCTAssertNotNil(NativeHealthSync.message(for: URLError(.notConnectedToInternet)))
    }

    func testServerErrorsSayWhatToDo() {
        XCTAssertTrue(NetworkError.http(401).localizedDescription.contains("Pair again"))
        XCTAssertTrue(NetworkError.http(500).localizedDescription.contains("Try again later"))
        XCTAssertTrue(NetworkError.http(422).localizedDescription.contains("422"))
    }

    func testPlanDatesAndDurations() {
        XCTAssertNotNil(PlanFormat.day("2026-12-24"))
        XCTAssertNil(PlanFormat.day("2026-12"))
        XCTAssertTrue(PlanFormat.dayText("2026-12-24").contains("24"))
        XCTAssertEqual(PlanFormat.dayText("soon"), "soon")
        XCTAssertNotEqual(PlanFormat.duration(30), PlanFormat.duration(0), "short steps must not read as zero")
    }
}
