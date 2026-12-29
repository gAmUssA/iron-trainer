import Foundation

/// One protocol from GET /api/tests (subset of the payload).
struct FitnessTest: Decodable, Equatable, Hashable, Identifiable {
    let slug: String
    let name: String
    let sport: String
    let description: String
    let lastTested: String?
    let due: Bool

    var id: String { slug }

    enum CodingKeys: String, CodingKey {
        case slug, name, sport, description, due
        case lastTested = "last_tested"
    }

    /// The title the server gives this test in the plan, which carries no test id.
    var plannedTitle: String { "\(name) (test)" }

    /// Days on or after `today` that already hold this test, earliest first.
    func plannedDays(in workouts: [ItwWorkout], from today: String) -> [String] {
        workouts.filter { $0.title == plannedTitle }
            .compactMap(\.date).filter { $0 >= today }.sorted()
    }
}

private struct FitnessTestCatalog: Decodable {
    let tests: [FitnessTest]
}

struct NoActivePlan: LocalizedError {
    var errorDescription: String? { "You have no active plan. Create one in the web app first." }
}

extension PlanNetworkSource {
    func fitnessTests() async throws -> [FitnessTest] {
        let request = authedRequest(baseURL.appending(path: "/api/tests"), bearer: bearer)
        let (data, response) = try await session.data(for: request)
        if let http = response as? HTTPURLResponse, http.statusCode != 200 {
            throw NetworkError.http(http.statusCode)
        }
        return try JSONDecoder().decode(FitnessTestCatalog.self, from: data).tests
    }

    /// Adds the test to the active plan as a workout on `day` (YYYY-MM-DD).
    func scheduleTest(_ slug: String, on day: String) async throws {
        var request = authedRequest(baseURL.appending(path: "/api/tests/\(slug)/schedule"), bearer: bearer)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONEncoder().encode(["date": day])
        let (_, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse, http.statusCode != 200 else { return }
        // For a known test and a date, the server answers 400 only when there is no plan.
        if http.statusCode == 400 { throw NoActivePlan() }
        throw NetworkError.http(http.statusCode)
    }
}
