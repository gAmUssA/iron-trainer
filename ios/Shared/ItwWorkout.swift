import Foundation

/// Decodes the Iron Trainer Workout (.itw) JSON emitted by the backend
/// (`backend/app/export/itw_export.py`). This is *our* intermediate format, not
/// Apple's binary `.workout` — the native workout is built on-device from this.
struct ItwWorkout: Codable, Equatable, Hashable {
    /// Highest schema major version this build understands.
    static let supportedSchemaVersion = 1

    let schemaVersion: Int
    let generator: String?
    let date: String?          // ISO YYYY-MM-DD — drives scheduling
    let sport: String?         // Swim | Bike | Run | Brick | Strength
    let title: String?
    let description: String?
    let durationS: Int?
    let distanceM: Double?
    let athlete: Athlete?
    let steps: [Step]

    struct Athlete: Codable, Equatable, Hashable {
        let ftp: Double?
        let thresholdHr: Int?
        let maxHr: Int?
        let thresholdPaceRun: Double?  // sec/km
        let cssSwim: Double?           // sec/100m

        enum CodingKeys: String, CodingKey {
            case ftp
            case thresholdHr = "threshold_hr"
            case maxHr = "max_hr"
            case thresholdPaceRun = "threshold_pace_run"
            case cssSwim = "css_swim"
        }
    }

    struct Step: Codable, Equatable, Hashable {
        let type: String?        // warmup | cooldown | recovery | interval | steady
        let durationS: Int?
        let distanceM: Double?
        let notes: String?
        let target: Target?

        enum CodingKeys: String, CodingKey {
            case type
            case durationS = "duration_s"
            case distanceM = "distance_m"
            case notes
            case target
        }
    }

    struct Target: Codable, Equatable, Hashable {
        let type: String?        // power | pace | hr | open
        let low: Double?
        let high: Double?
        let unit: String?        // sec_per_km | sec_per_100m | nil
    }

    enum CodingKeys: String, CodingKey {
        case schemaVersion = "schema_version"
        case generator, date, sport, title, description, athlete, steps
        case durationS = "duration_s"
        case distanceM = "distance_m"
    }
}

enum ItwError: LocalizedError {
    case unsupportedSchema(found: Int, supported: Int)

    var errorDescription: String? {
        switch self {
        case let .unsupportedSchema(found, supported):
            return "This .itw file is version \(found); this app supports up to \(supported). Please update Iron Trainer."
        }
    }
}

extension ItwWorkout {
    /// Decode a `.itw` file and reject unknown major schema versions gracefully.
    static func decode(from data: Data) throws -> ItwWorkout {
        let workout = try JSONDecoder().decode(ItwWorkout.self, from: data)
        guard workout.schemaVersion <= supportedSchemaVersion else {
            throw ItwError.unsupportedSchema(found: workout.schemaVersion,
                                             supported: supportedSchemaVersion)
        }
        return workout
    }

    /// The planned date ("YYYY-MM-DD") parsed to a local `Date` (midnight), if present.
    var plannedDate: Date? {
        date.flatMap(PlanFormat.day)
    }
}

/// How plan dates and durations are read and shown, in the app and the widgets.
enum PlanFormat {
    /// Parses "YYYY-MM-DD" to local midnight.
    static func day(_ iso: String) -> Date? {
        let parts = iso.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return nil }
        return Calendar.current.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
    }

    /// "Thu, Dec 24"
    static func dayText(_ iso: String) -> String {
        day(iso)?.formatted(.dateTime.weekday(.abbreviated).month(.abbreviated).day()) ?? iso
    }

    /// "45 min", "1 hr, 9 min"
    static func duration(_ seconds: Int) -> String {
        Duration.seconds(seconds).formatted(.units(allowed: [.hours, .minutes, .seconds], width: .abbreviated))
    }
}

/// The whole-plan document fetched from GET /api/export/plan.itw.
struct PlanFile: Codable {
    let schemaVersion: Int
    let plan: PlanMeta?
    let workouts: [ItwWorkout]

    struct PlanMeta: Codable, Equatable {
        let raceName: String?
        let raceDate: String?
        let summary: String?

        enum CodingKeys: String, CodingKey {
            case raceName = "race_name"
            case raceDate = "race_date"
            case summary
        }

        /// The race date parsed with the same local-calendar rule as
        /// `ItwWorkout.plannedDate`, so countdown math agrees with today-matching.
        var raceDay: Date? {
            raceDate.flatMap(PlanFormat.day)
        }
    }

    enum CodingKeys: String, CodingKey {
        case schemaVersion = "schema_version"
        case plan, workouts
    }

    static func decode(from data: Data) throws -> PlanFile {
        let file = try JSONDecoder().decode(PlanFile.self, from: data)
        guard file.schemaVersion <= ItwWorkout.supportedSchemaVersion else {
            throw ItwError.unsupportedSchema(found: file.schemaVersion,
                                             supported: ItwWorkout.supportedSchemaVersion)
        }
        return file
    }
}

/// A fetched plan with its race metadata — what the app state machine carries.
/// Codable so PlanCache can persist it verbatim — both members are already
/// Codable, so this is the whole cost of an offline-capable Today view.
struct TrainingPlan: Equatable, Codable {
    let meta: PlanFile.PlanMeta?
    let workouts: [ItwWorkout]
}
