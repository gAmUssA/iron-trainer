import SwiftUI

/// A pairing request awaiting user confirmation (deep link while already signed in).
struct PendingPairing: Identifiable {
    let server: URL
    let code: String
    var id: String { server.absoluteString + code }
}

@main
struct IronTrainerApp: App {
    @StateObject private var model: ImportModel
    @StateObject private var auth = AuthModel()
    @Environment(\.scenePhase) private var scenePhase
    @State private var pendingPairing: PendingPairing?
    @State private var pairingError: String?

    init() {
        ReadinessAlerts.shared.register()
        let model = ImportModel()
        _model = StateObject(wrappedValue: model)
        // Last night's data can change today's call. Set here, not in a view, so
        // a background sync updates the widgets too.
        NativeHealthSync.shared.onStored = { await model.refreshReadiness(from: $0) }
        // Register HealthKit observers + hourly background delivery once at
        // launch (Apple's guidance: app init, not a view's onAppear). No-ops
        // until the user grants access; the foreground catch-up below is the
        // reliable path regardless.
        NativeHealthSync.shared.registerBackgroundDelivery()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(model)
                .environmentObject(auth)
                // Foreground catch-up: native HealthKit sync every time the app
                // becomes active (beats HAE's practical reliability on its own).
                .onChange(of: scenePhase) { _, phase in
                    if phase == .active { Task { await NativeHealthSync.shared.sync() } }
                }
                .onChange(of: scenePhase, initial: true) { _, phase in
                    ReadinessAlerts.shared.setActive(phase == .active)
                }
                // A pairing link (irontrainer://pair?…) signs in and loads the plan;
                // anything else is a .itw file from Files / Mail / AirDrop.
                .onOpenURL { url in
                    if let (server, code) = parsePairingPayload(url.absoluteString) {
                        // Already paired to a different server? A stray/malicious
                        // link must not silently replace the session — confirm.
                        if auth.isSignedIn, auth.serverURL != server {
                            pendingPairing = PendingPairing(server: server, code: code)
                        } else {
                            Task { await pair(server: server, code: code) }
                        }
                    } else {
                        Task { await model.importFrom(FileImportSource(url: url)) }
                    }
                }
                .alert(item: $pendingPairing) { pending in
                    Alert(
                        title: Text("Switch server?"),
                        message: Text("This link pairs the app with \(pending.server.absoluteString), replacing your current sign-in."),
                        primaryButton: .destructive(Text("Switch")) {
                            Task { await pair(server: pending.server, code: pending.code) }
                        },
                        secondaryButton: .cancel()
                    )
                }
                .alert("Pairing failed", isPresented: .init(
                    get: { pairingError != nil },
                    set: { if !$0 { pairingError = nil } }
                )) {
                    Button("OK", role: .cancel) {}
                } message: {
                    Text(pairingError ?? "")
                }
        }
    }

    @MainActor
    private func pair(server: URL, code: String) async {
        do {
            try await auth.signIn(server: server, code: code)
        } catch {
            // Failed pairing must not fall through to a plan refresh against the
            // previously stored server/bearer — and must not fail silently.
            pairingError = error.localizedDescription
            return
        }
        // A new pairing is a new session — and possibly a new athlete, even on
        // the SAME server. The plan is now cached on disk and auto-restored at
        // launch, so it has to be dropped here: without this, a pair whose first
        // fetch fails leaves the previous athlete's plan to reappear on the next
        // offline launch, under the new session.
        model.forgetPlan()
        if let s = auth.serverURL, let b = auth.bearer {
            await model.loadPlan(from: PlanNetworkSource(baseURL: s, bearer: b))
        }
    }
}
