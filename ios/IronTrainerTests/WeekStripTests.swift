import XCTest
@testable import IronTrainer

final class WeekStripTests: XCTestCase {

    private func calendar(firstWeekday: Int) -> Calendar {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "America/New_York")!
        c.firstWeekday = firstWeekday
        return c
    }

    private func day(_ y: Int, _ m: Int, _ d: Int, _ c: Calendar) -> Date {
        c.date(from: DateComponents(year: y, month: m, day: d))!
    }

    private func workout(_ date: String?, _ sport: String?) -> ItwWorkout {
        ItwWorkout(schemaVersion: 1, generator: "test", date: date, sport: sport, title: nil,
                   description: nil, durationS: nil, distanceM: nil, athlete: nil, steps: [])
    }

    func testWeeksAreWholeAndHonourTheFirstWeekday() {
        for (firstWeekday, startDay) in [(1, 20), (2, 21)] {
            let c = calendar(firstWeekday: firstWeekday)
            let weeks = WeekStrip.weeks(covering: [day(2027, 1, 1, c), day(2026, 12, 24, c)], calendar: c)
            XCTAssertEqual(weeks.map(\.count), [7, 7])
            XCTAssertEqual(c.component(.day, from: weeks[0][0]), startDay)
        }
    }

    func testWeeksCrossTheClockChangeWithoutSkippingADay() {
        let c = calendar(firstWeekday: 2)
        let days = WeekStrip.weeks(covering: [day(2027, 3, 8, c), day(2027, 3, 21, c)], calendar: c).flatMap { $0 }
        XCTAssertEqual(days.map { c.component(.day, from: $0) }, Array(8...21))
    }

    func testNoDatesMeansNoWeeks() {
        XCTAssertTrue(WeekStrip.weeks(covering: []).isEmpty)
    }

    func testSportsKeepPlanOrderWithoutRepeats() {
        let sports = WeekStrip.sports(in: [workout("2026-12-24", "Swim"), workout("2026-12-24", "Run"),
                                           workout("2026-12-24", "Swim"), workout(nil, "Bike")])
        XCTAssertEqual(sports, ["2026-12-24": ["Swim", "Run"]])
    }

    func testRowIsTheDayThenTheNextThenTheLast() {
        let plan = [workout("2026-12-28", "Run"), workout("2026-12-22", "Swim"),
                    workout(nil, "Bike"), workout("2026-12-24", "Bike")]
        XCTAssertEqual(WorkoutListView.row(for: "2026-12-24", in: plan), 3)
        XCTAssertEqual(WorkoutListView.row(for: "2026-12-25", in: plan), 0)
        XCTAssertEqual(WorkoutListView.row(for: "2027-01-05", in: plan), 0)
        XCTAssertNil(WorkoutListView.row(for: "2026-12-24", in: []))
    }
}
