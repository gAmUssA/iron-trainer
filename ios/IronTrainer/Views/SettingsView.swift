import SwiftUI

/// Connect the app to an Iron Trainer server: scan the web QR, or enter the
/// server URL + pairing code by hand. Stores a bearer token in the Keychain.
struct SettingsView: View {
    @EnvironmentObject private var auth: AuthModel
    @EnvironmentObject private var model: ImportModel
    @Environment(\.dismiss) private var dismiss
    @AppStorage(DistanceUnit.storageKey) private var unit: DistanceUnit = .km
    @AppStorage("checkinReminderEnabled") private var checkinReminder = false
    @AppStorage(Notifications.briefEnabledKey) private var morningBrief = false
    @AppStorage(ReadinessAlerts.enabledKey) private var readinessEnabled = false
    @AppStorage(ReadinessAlerts.minuteKey) private var readinessMinute = ReadinessAlerts.defaultMinute
    @State private var denied = false
    @State private var ingestToken: IngestToken?
    @State private var ingestBusy = false
    @State private var ingestError: String?
    @State private var lastRecovery: RecoveryDay?

    @StateObject private var health = HealthKitAuthorizer()
    @State private var healthBusy = false
    @State private var healthError: String?
    @ObservedObject private var nativeSync = NativeHealthSync.shared

    @State private var serverText = ""
    @State private var code = ""
    @State private var scanning = false
    @State private var busy = false
    @State private var error: String?
    @State private var confirmingSignOut = false

    var body: some View {
        NavigationStack {
            Form {
                if auth.isSignedIn {
                    Section {
                        fact("Server", auth.serverURL?.host() ?? "Unknown")
                        if let n = auth.athleteName { fact("Athlete", n) }
                        // Widget-data diagnostic: pinpoints whether a blank widget
                        // means "app never wrote the snapshot" or a widget-side issue.
                        fact("Widgets", widgetDataStatus)
                        Button("Sign out", role: .destructive) { confirmingSignOut = true }
                            .foregroundStyle(SportStyle.danger)
                            .confirmationDialog("Sign out of Iron Trainer?",
                                                isPresented: $confirmingSignOut, titleVisibility: .visible) {
                                // forgetPlan before signOut: the cached plan would otherwise
                                // reappear at launch for whoever pairs next.
                                Button("Sign out", role: .destructive) {
                                    model.forgetPlan()
                                    auth.signOut()
                                }
                            } message: {
                                Text("This removes the saved plan from this iPhone. You need a new pairing code to connect again.")
                            }
                    } header: {
                        header("Connected")
                    }
                } else {
                    Section {
                        if QRScannerView.isSupported {
                            Button {
                                error = nil
                                scanning = true
                            } label: {
                                Label("Scan QR from the web app", systemImage: "qrcode.viewfinder")
                            }
                        }
                    } header: {
                        header("Connect")
                    } footer: {
                        note("In the web app, open Settings and find Connect iOS app. Scan the code there, or enter the details below.")
                    }

                    Section {
                        TextField("Server address", text: $serverText, prompt: prompt("Server address (https://…)"))
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                        TextField("Pairing code", text: $code, prompt: prompt("Pairing code"))
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Button(busy ? "Connecting…" : "Connect") {
                            Task { await connect(server: serverText, code: code) }
                        }
                        .disabled(busy || serverText.isEmpty || code.isEmpty)
                    } header: {
                        header("Or enter the details")
                    }
                }

                Section {
                    Toggle("Weekly check-in reminder", isOn: $checkinReminder)
                        .onChange(of: checkinReminder) { _, on in
                            Task { @MainActor in
                                if on {
                                    let ok = await Notifications.scheduleCheckinReminder()
                                    if !ok { checkinReminder = false }  // permission denied
                                } else {
                                    Notifications.cancelCheckinReminder()
                                }
                            }
                        }
                    Toggle("Morning brief", isOn: $morningBrief)
                        .onChange(of: morningBrief) { _, on in
                            Task { @MainActor in
                                if on {
                                    guard await Notifications.ensureAuthorized() else {
                                        morningBrief = false
                                        return
                                    }
                                    if let plan = model.lastPlan {
                                        await Notifications.rescheduleMorningBriefs(from: plan)
                                    }
                                } else {
                                    await Notifications.cancelMorningBriefs()
                                }
                            }
                        }
                } header: {
                    header("Notifications")
                } footer: {
                    note("The reminder comes on Mondays at 8:00. The morning brief comes daily at 6:45 with the day's session, fuel and race countdown.")
                }

                Section {
                    Toggle("Daily readiness", isOn: $readinessEnabled)
                        .disabled(!auth.isSignedIn)
                        .onChange(of: readinessEnabled) { _, enabled in
                            if enabled {
                                Task {
                                    let allowed = await Notifications.ensureAuthorized()
                                    guard readinessEnabled else { return }
                                    denied = !allowed
                                    readinessEnabled = allowed
                                    ReadinessAlerts.shared.changed()
                                }
                            } else {
                                ReadinessAlerts.shared.changed()
                            }
                        }
                    if readinessEnabled {
                        DatePicker("Local time", selection: Binding(
                            get: { AlertTime(minute: readinessMinute).target(on: .now) ?? .now },
                            set: { date in
                                let calendar = Calendar.current
                                readinessMinute = calendar.component(.hour, from: date) * 60
                                    + calendar.component(.minute, from: date)
                                ReadinessAlerts.shared.changed()
                            }
                        ), displayedComponents: .hourAndMinute)
                    }
                } footer: {
                    if denied {
                        note("Allow notifications for Iron Trainer in iPhone Settings.")
                    } else if !auth.isSignedIn {
                        note("Connect to Iron Trainer to get your readiness call on training days.")
                    } else {
                        note("Get the call and reason on training days with fresh WHOOP data. Allow Background App Refresh. If iOS wakes the app more than 30 minutes late, it skips the alert.")
                    }
                }

                Section {
                    Picker("Distance units", selection: $unit) {
                        ForEach(DistanceUnit.allCases) { u in Text(u.label).tag(u) }
                    }
                    .pickerStyle(.segmented)
                } header: {
                    header("Units")
                } footer: {
                    note("Applies to distances and to run and bike paces in the plan. Swim paces stay per 100 m.")
                }

                Section {
                    if !health.isAvailable {
                        note("Apple Health isn’t available on this device.")
                    } else if health.needsRequest {
                        Button(healthBusy ? "Requesting…" : "Connect Apple Health") {
                            requestHealth()
                        }
                        .disabled(healthBusy)
                    } else {
                        // Re-requesting won't re-present the sheet (iOS asks once
                        // per type), so guide the user to Health instead of a
                        // button that would silently do nothing.
                        note("Access requested. To change what Iron Trainer can read, open the Health app, then Sharing, Apps, Iron Trainer.")
                    }
                    if health.isAvailable && !health.needsRequest && auth.isSignedIn {
                        Button(nativeSync.isSyncing ? "Syncing…" : "Sync now") {
                            Task { await nativeSync.sync() }
                        }
                        .disabled(nativeSync.isSyncing)
                        if let last = nativeSync.lastSync {
                            note("Last sync: \(last.formatted(.relative(presentation: .named)))")
                        }
                    }
                    if let r = lastRecovery {
                        note(recoveryLine(r))
                    } else if auth.isSignedIn {
                        note("No health data received yet.")
                    }
                    if let e = nativeSync.lastError {
                        Text("Couldn’t sync. \(e)").foregroundStyle(SportStyle.danger).font(.footnote)
                    }
                    if let healthError {
                        Text(healthError).foregroundStyle(SportStyle.danger).font(.footnote)
                    }
                } header: {
                    header("Apple Health")
                } footer: {
                    note("Reads sleep, HRV, resting heart rate, respiratory rate, wrist temperature, body mass and VO₂ max for your daily readiness. Syncs when you open the app, and up to once an hour in the background. HRV needs an Apple Watch, because Garmin doesn’t write it to Health.")
                }

                Section {
                    DisclosureGroup("Health Auto Export app") {
                        if let t = ingestToken {
                            note("Access key created. It is shown only once, so copy it now.")
                            Button("Copy Authorization header") {
                                UIPasteboard.general.string = t.header
                            }
                            if let server = auth.serverURL {
                                Button("Copy URL") {
                                    UIPasteboard.general.string =
                                        server.appending(path: t.path).absoluteString
                                }
                            }
                        } else {
                            Button(ingestBusy ? "Working…" : "Create access key") {
                                mintIngestToken()
                            }
                            .disabled(ingestBusy || !auth.isSignedIn)
                        }
                        if let ingestError {
                            Text(ingestError).foregroundStyle(SportStyle.danger).font(.footnote)
                        }
                        note("Only needed if you don’t use Apple Health above. In Health Auto Export, open Automations and add a REST API. Paste the URL and header, select sleep, HRV and resting heart rate, choose JSON, aggregate by day and turn Summarize on.")
                    }
                } header: {
                    header("Other health sources")
                }

                if let error {
                    Section { Text(error).foregroundStyle(SportStyle.danger).font(.footnote) }
                }
            }
            .navigationTitle("Settings")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } }
            }
            .task { await loadRecoveryStatus() }
            .task { await health.refreshStatus() }
            .sheet(isPresented: $scanning) {
                NavigationStack {
                    QRScannerView { payload in
                        scanning = false
                        guard let (url, scanned) = parsePairingPayload(payload) else {
                            error = "That QR isn’t an Iron Trainer pairing code."
                            return
                        }
                        Task { await connect(server: url.absoluteString, code: scanned) }
                    }
                    .ignoresSafeArea()
                    .navigationTitle("Scan QR")
                    .toolbar {
                        ToolbarItem(placement: .topBarTrailing) {
                            Button("Cancel") { scanning = false }
                        }
                    }
                }
            }
        }
    }

    private func header(_ text: String) -> some View {
        Text(text).foregroundStyle(SportStyle.muted)
    }

    private func note(_ text: String) -> some View {
        Text(text).font(.footnote).foregroundStyle(SportStyle.muted)
    }

    private func prompt(_ text: String) -> Text {
        Text(text).foregroundStyle(SportStyle.muted)
    }

    private func fact(_ label: String, _ value: String) -> some View {
        LabeledContent(label) { Text(value).foregroundStyle(SportStyle.muted) }
    }

    private var widgetDataStatus: String {
        guard let snapshot = SharedStore.read() else { return "not written yet" }
        return "updated " + snapshot.generatedAt.formatted(.relative(presentation: .named))
    }

    private func connect(server: String, code: String) async {
        guard let url = URL(string: server.trimmingCharacters(in: .whitespaces)) else {
            error = "That server address isn’t valid."
            return
        }
        busy = true
        error = nil
        do {
            try await auth.signIn(server: url, code: code)
            model.forgetPlan()   // nothing saved for an earlier account may show under this one
            dismiss()
        } catch {
            self.error = error.localizedDescription
        }
        busy = false
    }

    private func requestHealth() {
        healthBusy = true
        healthError = nil
        Task { @MainActor in
            defer { healthBusy = false }
            do {
                try await health.requestAuthorization()
                // Access just granted → activate background delivery and pull now.
                nativeSync.registerBackgroundDelivery()
                await nativeSync.sync()
            } catch {
                healthError = error.localizedDescription
            }
        }
    }


    private func mintIngestToken() {
        guard let server = auth.serverURL, let bearer = auth.bearer else { return }
        ingestBusy = true
        ingestError = nil
        Task { @MainActor in
            defer { ingestBusy = false }
            do {
                ingestToken = try await PlanNetworkSource(baseURL: server, bearer: bearer)
                    .mintIngestToken()
            } catch {
                ingestError = error.localizedDescription
            }
        }
    }

    @MainActor
    private func loadRecoveryStatus() async {
        guard let server = auth.serverURL, let bearer = auth.bearer else { return }
        lastRecovery = await PlanNetworkSource(baseURL: server, bearer: bearer).latestRecovery()
    }

    private func recoveryLine(_ r: RecoveryDay) -> String {
        var bits: [String] = []
        if let s = r.sleep_h { bits.append(String(format: "sleep %.1f h", s)) }
        if let h = r.hrv_ms { bits.append(String(format: "HRV %.0f ms", h)) }
        if let b = r.rhr_bpm { bits.append(String(format: "resting heart rate %.0f", b)) }
        let detail = bits.isEmpty ? "received" : bits.joined(separator: " · ")
        return "Latest data, \(PlanFormat.dayText(r.date)): \(detail)"
    }

}
