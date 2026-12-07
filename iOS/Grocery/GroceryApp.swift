import SwiftUI
import CoreLocation
import UserNotifications
import AVFoundation
import Speech

struct Item: Codable, Identifiable {
    var id = UUID()
    var name: String
    var done = false
}

struct Store: Codable, Identifiable {
    var id = UUID().uuidString
    var name: String
    var latitude: Double
    var longitude: Double
}

struct StoreMatch: Identifiable {
    let id = UUID()
    let label: String
    let coordinate: CLLocationCoordinate2D
}

struct GroceryData: Codable {
    var items: [Item] = []
    var stores: [Store] = []
    var visits: Set<String> = []
}

@MainActor
final class Grocery: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published var data: GroceryData {
        didSet {
            if let bytes = try? JSONEncoder().encode(data) {
                UserDefaults.standard.set(bytes, forKey: "grocery")
            }
        }
    }
    @Published var status = ""
    @Published var recent = Set<UUID>()
    @Published var listening = false
    @Published var matches: [StoreMatch] = []
    @Published var searching = false

    private let location = CLLocationManager()
    private let geocoder = CLGeocoder()
    private let notifications = UNUserNotificationCenter.current()
    private var pendingStore: String?
    private var locatingStore = false
    @Published var transcribing = false
    @Published var voiceURL = UserDefaults.standard.string(forKey: "voiceURL") ?? ""
    @Published var relayToken = UserDefaults.standard.string(forKey: "relayToken") ?? ""
    private var recorder: AVAudioRecorder?
    private var recordingURL: URL?
    private var nativeSpeechFile: URL?
    private var nativeSpeechTask: SFSpeechRecognitionTask?
    private var speechTimeout: Task<Void, Never>?

    override init() {
        data = UserDefaults.standard.data(forKey: "grocery")
            .flatMap { try? JSONDecoder().decode(GroceryData.self, from: $0) } ?? GroceryData()
        super.init()
        data.items = data.items.map { var item = $0; item.name = item.name.lowercased(); return item }
        location.delegate = self
    }

    func add(_ text: String, dictated: Bool = false) {
        let normalized = dictated
            ? text.replacingOccurrences(of: #"(?i)(^|[,\s])next(?=[,\s.!?]|$)"#, with: "$1,", options: .regularExpression)
            : text
        let names = normalized.components(separatedBy: CharacterSet(charactersIn: ",\n"))
            .map {
                var name = $0.trimmingCharacters(in: .whitespacesAndNewlines)
                if dictated { while let last = name.last, ".!?".contains(last) { name.removeLast() } }
                return name.trimmingCharacters(in: .whitespaces).lowercased()
            }
            .filter { !$0.isEmpty }
        let added = names.map { Item(name: $0) }
        guard !added.isEmpty else { return }
        data.items += added
        recent = Set(added.map(\.id))
    }

    func undo() {
        data.items.removeAll { recent.contains($0.id) }
        recent = []
    }

    func saveStore(_ name: String) {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, pendingStore == nil else { return }
        guard data.stores.count < 20 else { status = "Remove a saved store first (20 max)."; return }
        guard CLLocationManager.isMonitoringAvailable(for: CLCircularRegion.self) else {
            status = "Store reminders are unavailable on this device."
            return
        }
        pendingStore = clean
        requestStoreLocation()
    }

    func findStore(_ query: String) {
        let clean = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, !searching else { return }
        matches = []
        let parts = clean.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }
        if parts.count == 2, let lat = Double(parts[0]), let lon = Double(parts[1]) {
            let coordinate = CLLocationCoordinate2D(latitude: lat, longitude: lon)
            if CLLocationCoordinate2DIsValid(coordinate) {
                matches = [StoreMatch(label: clean, coordinate: coordinate)]
                status = ""
            } else { status = "Enter valid latitude and longitude." }
            return
        }
        searching = true
        status = "Looking up the address…"
        Task {
            defer { searching = false }
            let places = (try? await geocoder.geocodeAddressString(clean)) ?? []
            matches = places.prefix(5).compactMap { place in
                guard let coordinate = place.location?.coordinate else { return nil }
                let street = [place.subThoroughfare, place.thoroughfare].compactMap { $0 }.joined(separator: " ")
                let label = [street.isEmpty ? place.name : street, place.locality,
                             place.administrativeArea, place.postalCode, place.country]
                    .compactMap { $0 }.joined(separator: ", ")
                return StoreMatch(label: label.isEmpty ? "\(coordinate.latitude), \(coordinate.longitude)" : label,
                                  coordinate: coordinate)
            }
            status = matches.isEmpty ? "No address found. Add the city or paste coordinates." : ""
        }
    }

    func saveMatch(_ name: String, match: StoreMatch) -> Bool {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, !searching, pendingStore == nil else { return false }
        guard data.stores.count < 20 else { status = "Remove a saved store first (20 max)."; return false }
        let store = Store(name: clean, latitude: match.coordinate.latitude, longitude: match.coordinate.longitude)
        save(store, inside: false)
        matches = []
        return true
    }

    private func requestStoreLocation() {
        guard pendingStore != nil, !locatingStore else { return }
        switch location.authorizationStatus {
        case .notDetermined: location.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            guard location.accuracyAuthorization == .fullAccuracy else {
                pendingStore = nil
                status = "Enable Precise Location in Settings, then save the store again."
                return
            }
            location.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
            locatingStore = true
            location.requestLocation()
            status = "Getting your location…"
        default:
            pendingStore = nil
            status = "Allow location in Settings to save a store."
        }
    }

    @Published var preciseEnabled = false
    @Published var backgroundEnabled = false
    @Published var alertsEnabled = false
    @Published var notificationsNeedSettings = false
    @Published var preciseNeedsSettings = false
    @Published var backgroundNeedsSettings = false
    @Published var openListSignal = 0

    func refreshReminderPermissions() {
        readLocationPermissions()
        Task {
            let settings = await notifications.notificationSettings()
            alertsEnabled = settings.alertSetting == .enabled
            notificationsNeedSettings = !alertsEnabled && settings.authorizationStatus != .notDetermined
        }
    }

    private func readLocationPermissions() {
        let authorization = location.authorizationStatus
        preciseEnabled = (authorization == .authorizedWhenInUse || authorization == .authorizedAlways)
            && location.accuracyAuthorization == .fullAccuracy
        backgroundEnabled = authorization == .authorizedAlways
        preciseNeedsSettings = !preciseEnabled && authorization != .notDetermined
        backgroundNeedsSettings = !backgroundEnabled
            && (UserDefaults.standard.bool(forKey: "askedAlways") || authorization == .denied || authorization == .restricted)
    }

    func requestNotifications() {
        Task {
            _ = try? await notifications.requestAuthorization(options: [.alert, .sound])
            refreshReminderPermissions()
        }
    }

    func requestPreciseLocation() {
        if location.authorizationStatus == .notDetermined { location.requestWhenInUseAuthorization() }
    }

    func requestAlwaysLocation() {
        guard location.authorizationStatus == .authorizedWhenInUse else { return requestPreciseLocation() }
        UserDefaults.standard.set(true, forKey: "askedAlways")
        backgroundNeedsSettings = true
        location.requestAlwaysAuthorization()
    }

    func enableReminders() {
        Task {
            do {
                _ = try await notifications.requestAuthorization(options: [.alert, .sound])
            } catch { status = "Open Settings to allow Grocery notifications." }
            if location.authorizationStatus == .notDetermined { location.requestWhenInUseAuthorization() }
            refreshReminderPermissions()
        }
    }

    func requestBackgroundLocation() {
        if location.authorizationStatus == .authorizedWhenInUse {
            UserDefaults.standard.set(true, forKey: "askedAlways")
            backgroundNeedsSettings = true
            location.requestAlwaysAuthorization()
        } else if location.authorizationStatus == .notDetermined {
            location.requestWhenInUseAuthorization()
        }
        status = "In Settings, choose Always and turn on Precise Location."
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        readLocationPermissions()
        requestStoreLocation()
        if preciseEnabled && backgroundEnabled { reconcileRegions() }
    }

    private func reconcileRegions() {
        let registered = Set(location.monitoredRegions.map(\.identifier))
        for store in data.stores where !registered.contains(store.id) { monitor(store) }
    }

    private func monitor(_ store: Store) {
        let region = CLCircularRegion(
            center: CLLocationCoordinate2D(latitude: store.latitude, longitude: store.longitude),
            radius: 150, identifier: store.id
        )
        location.startMonitoring(for: region)
    }

    func removeStore(_ store: Store) {
        for region in location.monitoredRegions where region.identifier == store.id {
            location.stopMonitoring(for: region)
        }
        data.stores.removeAll { $0.id == store.id }
        data.visits.remove(store.id)
        notifications.removeDeliveredNotifications(withIdentifiers: [store.id])
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        locatingStore = false
        guard let name = pendingStore else { return }
        pendingStore = nil
        guard let fix = locations.last else { status = "Location unavailable. Try again."; return }
        guard fix.horizontalAccuracy >= 0, fix.horizontalAccuracy <= 125,
              abs(fix.timestamp.timeIntervalSinceNow) < 60 else {
            status = "Location is too imprecise. Try again near the entrance."
            return
        }
        let store = Store(name: name, latitude: fix.coordinate.latitude, longitude: fix.coordinate.longitude)
        save(store, inside: true)
    }

    private func save(_ store: Store, inside: Bool) {
        data.stores.append(store)
        if inside { data.visits.insert(store.id) }
        if location.authorizationStatus == .authorizedAlways && location.accuracyAuthorization == .fullAccuracy {
            monitor(store)
            status = inside ? "Saved. Reminders begin on your next visit." : "Saved. Reminder added for \(store.name)."
        } else {
            status = "Saved. Tap Enable reminders and allow Always and Precise Location."
        }
    }

    func locationManager(_ manager: CLLocationManager, didStartMonitoringFor region: CLRegion) {
        manager.requestState(for: region)
    }

    func locationManager(_ manager: CLLocationManager, didDetermineState state: CLRegionState, for region: CLRegion) {
        if state == .outside { data.visits.remove(region.identifier) }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        locatingStore = false
        pendingStore = nil
        status = "Location unavailable. Try again."
    }

    func locationManager(_ manager: CLLocationManager, monitoringDidFailFor region: CLRegion?, withError error: Error) {
        status = "Could not register a store reminder. Check location settings."
    }

    func locationManager(_ manager: CLLocationManager, didExitRegion region: CLRegion) {
        data.visits.remove(region.identifier)
    }

    func locationManager(_ manager: CLLocationManager, didEnterRegion region: CLRegion) {
        guard let store = data.stores.first(where: { $0.id == region.identifier }),
              !data.visits.contains(store.id) else { return }
        data.visits.insert(store.id)
        let names = data.items.filter { !$0.done }.map(\.name)
        guard !names.isEmpty else { return }
        postArrival(id: store.id, title: "\(store.name) · \(names.count) open", names: names)
    }

    func testArrivalAlert() {
        postArrival(id: "arrival-test", title: "Test arrival alert · 2 open", names: ["milk", "eggs"], test: true)
    }

    private func postArrival(id: String, title: String, names: [String], test: Bool = false) {
        let content = UNMutableNotificationContent()
        content.title = title
        let preview = names.prefix(5).map { String($0.prefix(70)) }.joined(separator: " · ")
        content.body = names.count > 5 ? "\(preview) · +\(names.count - 5) more" : preview
        content.sound = UNNotificationSound(named: UNNotificationSoundName(rawValue: "arrival_ping.wav"))
        Task {
            let settings = await notifications.notificationSettings()
            guard settings.authorizationStatus != .denied && settings.authorizationStatus != .notDetermined else {
                if test { status = "Allow Grocery notifications in Settings to test." }
                return
            }
            content.interruptionLevel = settings.timeSensitiveSetting == .enabled ? .timeSensitive : .active
            do {
                try await notifications.add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
                if test { status = "Test alert sent. Tap it to open the list." }
            } catch {
                status = "Could not post a store reminder. Check notification settings."
            }
        }
    }

    func configureVoice(_ address: String, token: String) -> Bool {
        let clean = address.trimmingCharacters(in: .whitespacesAndNewlines)
        if !clean.isEmpty, endpoint(clean) == nil {
            status = "Enter an HTTPS transcription URL."
            return false
        }
        voiceURL = clean
        relayToken = token.trimmingCharacters(in: .whitespacesAndNewlines)
        UserDefaults.standard.set(voiceURL, forKey: "voiceURL")
        UserDefaults.standard.set(relayToken, forKey: "relayToken")
        status = ""
        return true
    }

    private func endpoint(_ address: String) -> URL? {
        guard let parts = URLComponents(string: address), parts.scheme?.lowercased() == "https",
              parts.host != nil, parts.user == nil, parts.fragment == nil, parts.query == nil else { return nil }
        return parts.url
    }

    func toggleMic() {
        if listening { finishSpeech(); return }
        guard !transcribing else { return }
        Task {
            guard await AVAudioApplication.requestRecordPermission() else {
                status = "Allow microphone access to dictate."
                return
            }
            guard !listening, !transcribing, UIApplication.shared.applicationState == .active else { return }
            let session = AVAudioSession.sharedInstance()
            let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".m4a")
            do {
                try session.setCategory(.record, mode: .default)
                try session.setActive(true)
                let active = try AVAudioRecorder(url: file, settings: [
                    AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 16_000,
                    AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 32_000
                ])
                guard active.record() else { throw URLError(.cannotCreateFile) }
                recorder = active
                recordingURL = file
                listening = true
                status = "recording…"
                speechTimeout = Task { [weak self] in
                    try? await Task.sleep(for: .seconds(20))
                    if !Task.isCancelled { self?.finishSpeech() }
                }
            } catch {
                try? FileManager.default.removeItem(at: file)
                try? session.setActive(false)
                status = "Could not start the microphone."
            }
        }
    }

    func finishSpeech(save: Bool = true) {
        guard let recorder, let file = recordingURL else { return }
        let duration = recorder.currentTime
        recorder.stop()
        self.recorder = nil
        recordingURL = nil
        listening = false
        speechTimeout?.cancel()
        try? AVAudioSession.sharedInstance().setActive(false)
        status = ""
        guard save, duration >= 0.25 else {
            try? FileManager.default.removeItem(at: file)
            if save { status = "Recording too short. Try again or type an item." }
            return
        }
        guard let url = endpoint(voiceURL), !relayToken.isEmpty else {
            usePhoneDictation(file)
            return
        }
        var request = URLRequest(url: url, timeoutInterval: 25)
        request.httpMethod = "POST"
        request.setValue("audio/mp4", forHTTPHeaderField: "Content-Type")
        request.setValue("Bearer \(relayToken)", forHTTPHeaderField: "Authorization")
        transcribing = true
        status = "transcribing…"
        Task {
            defer {
                transcribing = false
                try? FileManager.default.removeItem(at: file)
            }
            do {
                let (bytes, response) = try await URLSession.shared.upload(for: request, fromFile: file, delegate: NoRedirect())
                guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
                struct Transcript: Decodable { let text: String }
                let transcript = try JSONDecoder().decode(Transcript.self, from: bytes).text
                status = transcript.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "No groceries heard." : ""
                add(transcript, dictated: true)
            } catch {
                status = "Transcription unavailable. Try again or type an item."
            }
        }
    }

    private func usePhoneDictation(_ file: URL) {
        nativeSpeechFile = file
        transcribing = true
        status = "transcribing…"
        Task {
            let authorized = await withCheckedContinuation { continuation in
                SFSpeechRecognizer.requestAuthorization { continuation.resume(returning: $0 == .authorized) }
            }
            guard authorized, let recognizer = SFSpeechRecognizer(), recognizer.isAvailable else {
                finishPhoneDictation(file, text: nil)
                return
            }
            let request = SFSpeechURLRecognitionRequest(url: file)
            request.requiresOnDeviceRecognition = recognizer.supportsOnDeviceRecognition
            request.addsPunctuation = true
            nativeSpeechTask = recognizer.recognitionTask(with: request) { [weak self] result, error in
                let final = result?.isFinal == true
                let text = result?.bestTranscription.formattedString
                let failed = error != nil
                guard final || failed else { return }
                Task { @MainActor in
                    guard let self, self.nativeSpeechFile == file else { return }
                    self.finishPhoneDictation(file, text: final ? text : nil)
                }
            }
            speechTimeout = Task { [weak self] in
                try? await Task.sleep(for: .seconds(25))
                if !Task.isCancelled {
                    self?.nativeSpeechTask?.cancel()
                    self?.finishPhoneDictation(file, text: nil)
                }
            }
        }
    }

    private func finishPhoneDictation(_ file: URL, text: String?) {
        nativeSpeechFile = nil
        nativeSpeechTask = nil
        speechTimeout?.cancel()
        try? FileManager.default.removeItem(at: file)
        transcribing = false
        guard let text, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            status = "Phone dictation unavailable. Check Speech Recognition access or type an item."
            return
        }
        status = ""
        add(text, dictated: true)
    }

}

private final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

@MainActor
final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    let grocery = Grocery()

    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        guard response.actionIdentifier == UNNotificationDefaultActionIdentifier else { return }
        await MainActor.run { grocery.openListSignal += 1 }
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }
}

@main
struct GroceryApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    var body: some Scene {
        WindowGroup { GroceryScreen(model: delegate.grocery).preferredColorScheme(.dark) }
    }
}

@MainActor
struct GroceryScreen: View {
    @ObservedObject var model: Grocery
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    @State private var draft = ""
    @State private var storeName = ""
    @State private var storeAddress = ""
    @AppStorage("walkthroughSeen") private var walkthroughSeen = false
    @AppStorage("onboardingStep") private var onboardingStep = 0
    @State private var onboardingOpen = false
    @State private var showStores = false
    @State private var editItem: Item?
    @State private var editName = ""
    @State private var showVoice = false
    @State private var voiceAddress = ""
    @State private var voiceToken = ""

    private var touring: Bool { onboardingOpen && onboardingStep < tourSteps }
    private var showsExample: Bool { touring && model.data.items.isEmpty }

    var body: some View {
        ZStack {
            if onboardingOpen && !touring {
                PermissionSetup(model: model, index: min(onboardingStep, onboardingSteps - 1) - tourSteps,
                                back: { onboardingStep -= 1 }, next: { onboardingStep += 1 }, finish: finishOnboarding)
            } else {
                list
            }
        }
        .onAppear {
            // Earlier versions only stored walkthroughSeen; anyone with saved data has already used the app.
            if !walkthroughSeen && UserDefaults.standard.object(forKey: "onboardingStep") == nil
                && (!model.data.items.isEmpty || !model.data.stores.isEmpty) {
                walkthroughSeen = true
            }
            if !walkthroughSeen && model.openListSignal == 0 {
                onboardingStep = min(max(onboardingStep, 0), onboardingSteps - 1)
                onboardingOpen = true
            }
            model.refreshReminderPermissions()
        }
        .onChange(of: model.openListSignal) { _, _ in
            if onboardingOpen { finishOnboarding() }
            showStores = false
            showVoice = false
            editItem = nil
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { model.finishSpeech(save: false) }
            if phase == .active { model.refreshReminderPermissions() }
        }
        .alert("Edit item", isPresented: Binding(get: { editItem != nil }, set: { if !$0 { editItem = nil } })) {
            TextField("Item", text: $editName)
            Button("Save") {
                let clean = editName.trimmingCharacters(in: .whitespacesAndNewlines)
                if !clean.isEmpty, let index = model.data.items.firstIndex(where: { $0.id == editItem?.id }) {
                    model.data.items[index].name = clean.lowercased()
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .sheet(isPresented: $showVoice) {
            NavigationStack {
                Form {
                    Text("Short clips go to OpenAI through your transcription relay.")
                    TextField("HTTPS relay URL", text: $voiceAddress).textInputAutocapitalization(.never)
                    SecureField("Relay token", text: $voiceToken)
                    if !model.status.isEmpty { Text(model.status) }
                }
                .navigationTitle("voice setup")
                .toolbar {
                    Button("save") {
                        if model.configureVoice(voiceAddress, token: voiceToken) { showVoice = false }
                    }
                }
                .tint(.white)
            }
        }
        .sheet(isPresented: $showStores) {
            NavigationStack {
                Form {
                    Section("Saved stores") {
                        if model.data.stores.isEmpty { Text("no saved stores") }
                        ForEach(model.data.stores) { store in
                            HStack {
                                Text(store.name)
                                Spacer()
                                Button(role: .destructive) { model.removeStore(store) } label: { Image(systemName: "trash") }
                                    .accessibilityLabel("Remove \(store.name)")
                            }
                        }
                    }
                    Section("Add a store") {
                        TextField("Store name", text: $storeName)
                        Button("Save current location") { model.saveStore(storeName) }
                            .disabled(storeName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        TextField("Street address or coordinates", text: $storeAddress)
                            .disabled(model.searching)
                            .onChange(of: storeAddress) { _, _ in model.matches = [] }
                        Button("Find address") { model.findStore(storeAddress) }
                            .disabled(model.searching || storeAddress.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        if !model.matches.isEmpty { Text("Tap a result to save it.").font(.footnote) }
                        ForEach(model.matches) { match in
                            Button(match.label) {
                                if model.saveMatch(storeName, match: match) {
                                    storeName = ""
                                    storeAddress = ""
                                }
                            }
                            .disabled(storeName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        }
                        Button("Test arrival alert", action: model.testArrivalAlert)
                        reminderSetup
                        if !model.status.isEmpty { Text(model.status).font(.footnote) }
                    }

                }
                .navigationTitle("Stores")
                .toolbar { Button("Done") { showStores = false } }
                .tint(.white)
            }
        }
    }

    private var list: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("grocery").font(.custom("PressStart2P-Regular", size: 18)).foregroundStyle(.white)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Text("\(model.data.items.filter { !$0.done }.count) open").font(.caption)
            }
            HStack {
                Text(">")
                TextField("add an item", text: $draft).submitLabel(.done).onSubmit(add)
                    .accessibilityLabel("Add an item")
                    .tourTarget(.entry)
                Button(action: add) { Image(systemName: "plus").frame(width: 44, height: 44) }
                    .accessibilityLabel("Add item")
                    .tourTarget(.add)
                Button(action: model.toggleMic) {
                    Text(model.listening ? "stop" : "mic").frame(width: 50, height: 44)
                }
                .disabled(model.transcribing)
                .accessibilityLabel(model.listening ? "Stop listening" : "Dictate items")
                .tourTarget(.mic)
            }
            .padding(.leading, 12)
            .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 8))
            if !model.status.isEmpty { Text(model.status).font(.caption).foregroundStyle(.secondary) }
            ScrollView {
                LazyVStack(spacing: 0) {
                    if showsExample {
                        HStack(spacing: 0) {
                            Text("[ ]").frame(width: 44, height: 44)
                            Text("milk").frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                            Image(systemName: "xmark").foregroundStyle(.secondary).frame(width: 44, height: 44)
                        }
                        .tourTarget(.row)
                        Divider()
                    }
                    ForEach($model.data.items) { $item in
                        HStack(spacing: 0) {
                            Button { item.done.toggle() } label: {
                                Text(item.done ? "[x]" : "[ ]")
                                    .frame(width: 44, height: 44)
                            }
                            .accessibilityLabel(item.done ? "Uncheck \(item.name)" : "Check \(item.name)")
                            Button {
                                editName = item.name
                                editItem = item
                            } label: {
                                Text(item.name).strikethrough(item.done)
                                    .foregroundStyle(item.done ? Color.secondary : Color.primary)
                                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                    .contentShape(Rectangle())
                            }
                            .accessibilityLabel("Edit \(item.name)")
                            Button {
                                let id = item.id
                                model.data.items.removeAll { $0.id == id }
                            } label: {
                                Image(systemName: "xmark").foregroundStyle(.secondary).frame(width: 44, height: 44)
                            }
                            .accessibilityLabel("Delete \(item.name)")
                        }
                        .anchorPreference(key: TourAnchorKey.self, value: .bounds) {
                            item.id == model.data.items.first?.id ? [.row: $0] : [:]
                        }
                        Divider()
                    }
                }
            }
            .scrollDismissesKeyboard(.interactively)
            HStack {
                Button("stores (\(model.data.stores.count))") { showStores = true }.tourTarget(.stores)
                Button("voice") { voiceAddress = model.voiceURL; voiceToken = model.relayToken; showVoice = true }
                Button("how to use", action: openOnboarding)
                Spacer(minLength: 4)
                if !model.recent.isEmpty { Button("undo add", action: model.undo) }
            }
            .frame(minHeight: 44)
        }
        .accessibilityHidden(touring)
        .buttonStyle(.plain)
        .tint(.white)
        .font(.system(.body, design: .monospaced))
        .padding(20)
        .background(Color.black.ignoresSafeArea())
        .overlayPreferenceValue(TourAnchorKey.self) { anchors in
            if touring {
                GeometryReader { proxy in
                    let step = min(max(onboardingStep, 0), tourSteps - 1)
                    TourOverlay(
                        step: step,
                        hole: tourStops[step].targets.compactMap { anchors[$0].map { proxy[$0] } }
                            .reduce(nil as CGRect?) { $0?.union($1) ?? $1 },
                        exampleRow: showsExample,
                        back: { if step > 0 { onboardingStep = step - 1 } },
                        skip: { onboardingStep = tourSteps },
                        next: { onboardingStep = step + 1 }
                    )
                }
            }
        }
    }

    private var reminderSetup: some View {
        Group {
            Text("store reminders")
            Text("notifications: \(model.alertsEnabled ? "enabled" : "missing")")
            Text("precise location: \(model.preciseEnabled ? "enabled" : "missing")")
            Text("background location: \(model.backgroundEnabled ? "enabled" : "missing")")
            if !model.alertsEnabled || !model.preciseEnabled {
                Button("enable reminders", action: model.enableReminders)
            }
            if model.preciseEnabled && !model.backgroundEnabled {
                Button("allow background location", action: model.requestBackgroundLocation)
            }
            if !model.alertsEnabled || !model.preciseEnabled || !model.backgroundEnabled {
                Text("In Grocery settings, choose Always and turn on Precise Location.")
                Button("Grocery settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                }
            }
            Text("Optional: add Grocery to the allowed apps in your Focus settings.")
        }
        .font(.footnote.monospaced())
    }

    private func openOnboarding() {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        model.status = ""
        onboardingStep = 0
        onboardingOpen = true
    }

    private func finishOnboarding() {
        walkthroughSeen = true
        onboardingOpen = false
        onboardingStep = 0
    }

    private func add() {
        model.add(draft)
        draft = ""
    }
}

private let tourSteps = 4
private let onboardingSteps = 8

enum TourTarget: Hashable { case entry, add, mic, row, stores }

struct TourAnchorKey: PreferenceKey {
    static var defaultValue: [TourTarget: Anchor<CGRect>] { [:] }
    static func reduce(value: inout [TourTarget: Anchor<CGRect>], nextValue: () -> [TourTarget: Anchor<CGRect>]) {
        value.merge(nextValue()) { $1 }
    }
}

extension View {
    func tourTarget(_ target: TourTarget) -> some View {
        anchorPreference(key: TourAnchorKey.self, value: .bounds) { [target: $0] }
    }
}

struct TourStop {
    let title: String
    let targets: [TourTarget]
    let caption: String
}

let tourStops = [
    TourStop(title: "add items", targets: [.entry, .add],
             caption: "Type a grocery and tap +. Separate items with commas to add several at once."),
    TourStop(title: "dictate", targets: [.mic],
             caption: "Tap mic and say “milk, next, eggs.” iOS asks for Microphone and Speech Recognition access only when you first dictate."),
    TourStop(title: "check off", targets: [.row],
             caption: "Tap [ ] when it’s in your cart. Tap the name to edit it, or × to delete it."),
    TourStop(title: "stores", targets: [.stores],
             caption: "Save the stores you shop at. When you arrive within 150 meters, Grocery shows what’s still unchecked.")
]

private struct TourDim: Shape {
    var hole: CGRect

    var animatableData: CGRect.AnimatableData {
        get { hole.animatableData }
        set { hole.animatableData = newValue }
    }

    func path(in rect: CGRect) -> Path {
        var path = Path(rect.insetBy(dx: -1000, dy: -1000))
        if !hole.isEmpty { path.addRoundedRect(in: hole, cornerSize: CGSize(width: 8, height: 8)) }
        return path
    }
}

struct TourOverlay: View {
    let step: Int
    let hole: CGRect?
    let exampleRow: Bool
    let back: () -> Void
    let skip: () -> Void
    let next: () -> Void

    var body: some View {
        let stop = tourStops[step]
        let cutout = hole?.insetBy(dx: -6, dy: -6) ?? .zero
        GeometryReader { proxy in
            ZStack(alignment: .topLeading) {
                TourDim(hole: cutout)
                    .fill(Color.black.opacity(0.8), style: FillStyle(eoFill: true))
                    .contentShape(Rectangle())
                    .onTapGesture {}
                    .accessibilityHidden(true)
                if !cutout.isEmpty {
                    RoundedRectangle(cornerRadius: 8).stroke(.white, lineWidth: 2)
                        .frame(width: cutout.width, height: cutout.height)
                        .position(x: cutout.midX, y: cutout.midY)
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                }
                if cutout.midY < proxy.size.height / 2 {
                    VStack(spacing: 0) {
                        Color.clear.frame(maxHeight: cutout.maxY + 16)
                        card(stop).layoutPriority(1)
                    }
                    .frame(maxHeight: .infinity, alignment: .top)
                } else {
                    VStack(spacing: 0) {
                        card(stop).layoutPriority(1)
                        Color.clear.frame(maxHeight: max(proxy.size.height - cutout.minY + 16, 0))
                    }
                    .frame(maxHeight: .infinity, alignment: .bottom)
                }
            }
            .animation(.easeInOut(duration: 0.25), value: step)
        }
    }

    private func card(_ stop: TourStop) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("tour \(step + 1)/\(tourSteps) · \(stop.title)").accessibilityAddTraits(.isHeader)
            Text(exampleRow && stop.targets == [.row] ? stop.caption + " This example row isn’t saved." : stop.caption)
                .fixedSize(horizontal: false, vertical: true)
            ViewThatFits {
                HStack(spacing: 12) { buttons }
                VStack(alignment: .trailing, spacing: 4) { buttons }
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.black, in: RoundedRectangle(cornerRadius: 8))
        .overlay(RoundedRectangle(cornerRadius: 8).stroke(.white, lineWidth: 1))
        .accessibilityElement(children: .contain)
    }

    @ViewBuilder private var buttons: some View {
        if step > 0 { Button("back", action: back).frame(minHeight: 44) }
        Spacer(minLength: 0)
        Button("skip tour", action: skip).frame(minHeight: 44)
        OutlinedButton(title: "next", action: next)
    }
}

private struct OutlinedButton: View {
    let title: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title).padding(.horizontal, 14).frame(minHeight: 44)
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(.white, lineWidth: 1))
        }
    }
}

struct PermissionSetup: View {
    @ObservedObject var model: Grocery
    let index: Int
    let back: () -> Void
    let next: () -> Void
    let finish: () -> Void
    @Environment(\.openURL) private var openURL

    private static let titles = ["notifications", "precise location", "background location", "test arrival alert"]

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("grocery").font(.custom("PressStart2P-Regular", size: 18)).foregroundStyle(.white)
                Spacer()
                Button("skip setup", action: finish).frame(minHeight: 44)
            }
            Text("setup \(index + 1)/\(Self.titles.count) · \(Self.titles[index])").accessibilityAddTraits(.isHeader)
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    content
                    if !model.status.isEmpty { Text(model.status).foregroundStyle(.secondary) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            ViewThatFits {
                HStack(spacing: 12) { navigation }
                VStack(alignment: .trailing, spacing: 4) { navigation }
            }
        }
        .buttonStyle(.plain)
        .tint(.white)
        .font(.system(.body, design: .monospaced))
        .padding(20)
        .background(Color.black.ignoresSafeArea())
    }

    private var granted: Bool {
        switch index {
        case 0: model.alertsEnabled
        case 1: model.preciseEnabled
        case 2: model.backgroundEnabled
        default: true
        }
    }

    @ViewBuilder private var content: some View {
        switch index {
        case 0:
            status("notifications", model.alertsEnabled)
            Text("When you arrive at a saved store, Grocery posts one notification listing what’s still unchecked.")
            if !model.alertsEnabled {
                hint(model.notificationsNeedSettings
                     ? "iOS won’t ask again. In Settings, turn on Allow Notifications, then come back."
                     : "iOS will ask next. Choose Allow.")
            }
            Text("optional · focus").padding(.top, 8)
            hint("To get alerts during a Focus, add Grocery to the allowed apps in Settings → Focus. Turn on Time Sensitive Notifications in Grocery’s notification settings.")
        case 1:
            status("precise location", model.preciseEnabled)
            Text("Precise location lets Grocery save a store where you stand and tell when you’ve arrived.")
            if !model.preciseEnabled {
                hint(model.preciseNeedsSettings
                     ? "In Settings, open Location, choose While Using the App, and turn on Precise Location."
                     : "iOS will ask next. Keep Precise on and choose Allow While Using App.")
            }
        case 2:
            status("background location", model.backgroundEnabled)
            Text("Background location lets arrival alerts work while Grocery is closed.")
            if !model.backgroundEnabled {
                hint(!model.preciseEnabled ? "Allow precise location first."
                     : model.backgroundNeedsSettings ? "In Settings, open Location and choose Always."
                     : "iOS will ask next. Choose Change to Always Allow.")
            }
        default:
            Text("Send a sample alert, then tap it to open your shopping list.")
            Button("Test arrival alert", action: model.testArrivalAlert).frame(minHeight: 44)
            hint("Real alerts need a saved store and an arrival there. Your phone’s notification, location, and Focus settings can delay or silence them.")
            Text("Replay the tour anytime under how to use.")
        }
    }

    @ViewBuilder private var navigation: some View {
        Button("back", action: back).frame(minHeight: 44)
        Spacer(minLength: 0)
        if !granted { Button("skip", action: next).frame(minHeight: 44) }
        primary
    }

    private var primary: OutlinedButton {
        if index == 3 { return OutlinedButton(title: "done", action: finish) }
        if granted { return OutlinedButton(title: "next", action: next) }
        switch index {
        case 0:
            return model.notificationsNeedSettings
                ? OutlinedButton(title: "open settings") { open(UIApplication.openNotificationSettingsURLString) }
                : OutlinedButton(title: "allow notifications", action: model.requestNotifications)
        case 1:
            return model.preciseNeedsSettings
                ? OutlinedButton(title: "open settings") { open(UIApplication.openSettingsURLString) }
                : OutlinedButton(title: "allow precise location", action: model.requestPreciseLocation)
        default:
            if !model.preciseEnabled {
                return model.preciseNeedsSettings
                    ? OutlinedButton(title: "open settings") { open(UIApplication.openSettingsURLString) }
                    : OutlinedButton(title: "allow precise location", action: model.requestPreciseLocation)
            }
            return model.backgroundNeedsSettings
                ? OutlinedButton(title: "open settings") { open(UIApplication.openSettingsURLString) }
                : OutlinedButton(title: "allow background", action: model.requestAlwaysLocation)
        }
    }

    private func status(_ name: String, _ enabled: Bool) -> some View {
        Text("\(enabled ? "[x]" : "[ ]") \(name): \(enabled ? "on" : "off")")
            .accessibilityLabel("\(name) \(enabled ? "on" : "off")")
    }

    private func hint(_ text: String) -> some View {
        Text(text).foregroundStyle(.secondary)
    }

    private func open(_ address: String) {
        if let url = URL(string: address) { openURL(url) }
    }
}
