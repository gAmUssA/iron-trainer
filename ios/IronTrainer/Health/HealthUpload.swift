import Foundation

/// Posts every sync, and fetches readiness again only when the server may now answer
/// differently. Every sync re-sends the whole window (ADR 0051), so stored is not changed.
/// Kept in memory only: a new launch, which is also how an app update starts, fetches again.
@MainActor
final class HealthUpload {
    private struct Contents: Equatable {
        let server: URL
        let bearer: String
        let day: String
        let records: [DailyRecovery]
    }

    /// What the last POST tried to store.
    private var latest: Contents?
    /// Whether readiness was read in full after `latest` was stored.
    private var isRefreshed = false
    /// Bumped when `latest` changes, so a slow refresh can't vouch for newer data.
    private var version = 0

    /// Returns the number of days stored, and whether that is every day sent.
    func post(_ records: [DailyRecovery], to source: PlanNetworkSource,
              now: Date = .now) async throws -> (stored: Int, isComplete: Bool) {
        let contents = Contents(server: source.baseURL, bearer: source.bearer,
                                day: TodayView.isoDay(now), records: records)
        // Before the request: one that times out may still have been stored.
        if contents != latest { expect(contents) }
        let client = HealthIngestClient(baseURL: source.baseURL, bearer: source.bearer, session: source.session)
        let stored = try await client.post(records)
        let isComplete = stored >= HealthIngestClient.dayCount(HealthIngestClient.payload(records))
        // The same records can store the missing days next time, which is a change.
        if !isComplete { expect(nil) }
        return (stored, isComplete)
    }

    /// Call after a POST that stored data. `refresh` returns whether every answer arrived.
    func refreshIfChanged(from source: PlanNetworkSource,
                          _ refresh: (PlanNetworkSource) async -> Bool) async {
        guard !isRefreshed else { return }
        let asked = version
        if await refresh(source), asked == version { isRefreshed = true }
    }

    /// For sign-out and pairing.
    func forget() { expect(nil) }

    private func expect(_ contents: Contents?) {
        latest = contents
        isRefreshed = false
        version += 1
    }
}
