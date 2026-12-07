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
    @Published var openListSignal = 0

    func refreshReminderPermissions() {
        readLocationPermissions()
        Task {
            let settings = await notifications.notificationSettings()
            alertsEnabled = settings.alertSetting == .enabled
        }
    }

    private func readLocationPermissions() {
        let authorization = location.authorizationStatus
        preciseEnabled = (authorization == .authorizedWhenInUse || authorization == .authorizedAlways)
            && location.accuracyAuthorization == .fullAccuracy
        backgroundEnabled = authorization == .authorizedAlways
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

    func notificationsForTour() {
        Task {
            let settings = await notifications.notificationSettings()
            if settings.authorizationStatus == .notDetermined {
                _ = try? await notifications.requestAuthorization(options: [.alert, .sound])
                refreshReminderPermissions()
            } else { openGrocerySettings() }
        }
    }

    func preciseLocationForTour() {
        if location.authorizationStatus == .notDetermined { location.requestWhenInUseAuthorization() }
        else { openGrocerySettings() }
    }

    func backgroundLocationForTour() {
        if location.authorizationStatus == .authorizedWhenInUse {
            location.requestAlwaysAuthorization()
        } else { openGrocerySettings() }
    }

    func openGrocerySettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url, options: [:])
    }

    func requestBackgroundLocation() {
        if location.authorizationStatus == .authorizedWhenInUse {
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

private struct TourTargets: PreferenceKey {
    static var defaultValue: [Int: Anchor<CGRect>] { [:] }
    static func reduce(value: inout [Int: Anchor<CGRect>], nextValue: () -> [Int: Anchor<CGRect>]) {
        value.merge(nextValue()) { _, new in new }
    }
}

private extension View {
    func tourTarget(_ index: Int) -> some View {
        anchorPreference(key: TourTargets.self, value: .bounds) { [index: $0] }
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
    @SceneStorage("groceryTourStep") private var tourStep = -1
    @FocusState private var itemFocused: Bool
    private var spotlight: Bool { (0..<4).contains(tourStep) }
    private var permissionSheet: Binding<Bool> {
        Binding(get: { tourStep >= 4 }, set: { if !$0 && tourStep >= 4 { finishWalkthrough() } })
    }
    @State private var showStores = false
    @State private var editItem: Item?
    @State private var editName = ""
    @State private var showVoice = false
    @State private var voiceAddress = ""
    @State private var voiceToken = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("grocery").font(.custom("PressStart2P-Regular", size: 18)).foregroundStyle(.white)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Text("\(model.data.items.filter { !$0.done }.count) open").font(.caption)
            }
            HStack {
                Text(">")
                TextField("add an item", text: $draft).focused($itemFocused).submitLabel(.done).onSubmit(add).tourTarget(0)
                    .accessibilityLabel("Add an item")
                Button(action: add) { Image(systemName: "plus").frame(width: 44, height: 44) }
                    .accessibilityLabel("Add item").tourTarget(4)
                Button(action: model.toggleMic) {
                    Text(model.listening ? "stop" : "mic").frame(width: 50, height: 44)
                }
                .disabled(model.transcribing)
                .tourTarget(1)
                .accessibilityLabel(model.listening ? "Stop listening" : "Dictate items")
            }
            .padding(.leading, 12)
            .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 8))
            if !model.status.isEmpty { Text(model.status).font(.caption).foregroundStyle(.secondary) }
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 0) {
                        if spotlight && model.data.items.isEmpty {
                            Text("[ ] milk · example")
                                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                .tourTarget(2)
                        }
                        ForEach($model.data.items) { $item in
                            HStack(spacing: 0) {
                                Button { item.done.toggle() } label: {
                                    Text(item.done ? "[x]" : "[ ]")
                                        .frame(width: 44, height: 44)
                                }
                                .accessibilityLabel(item.done ? "Uncheck \(item.name)" : "Check \(item.name)")
                                .anchorPreference(key: TourTargets.self, value: .bounds) {
                                    model.data.items.first?.id == item.id ? [2: $0] : [:]
                                }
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
                            .id(item.id)
                            Divider()
                        }
                    }
                }
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: tourStep) { _, step in
                    if step == 2, let id = model.data.items.first?.id { proxy.scrollTo(id, anchor: .top) }
                }
            }
            HStack {
                Button("stores (\(model.data.stores.count))") { showStores = true }.tourTarget(3)
                Button("voice") { voiceAddress = model.voiceURL; voiceToken = model.relayToken; showVoice = true }
                Button("how to use") { itemFocused = false; tourStep = 0 }
                Spacer(minLength: 4)
                if !model.recent.isEmpty { Button("undo add", action: model.undo) }
            }
            .frame(minHeight: 44)
        }
        .buttonStyle(.plain)
        .tint(.white)
        .font(.system(.body, design: .monospaced))
        .padding(20)
        .background(Color.black.ignoresSafeArea())
        .allowsHitTesting(!spotlight)
        .accessibilityHidden(spotlight)
        .overlayPreferenceValue(TourTargets.self) { targets in
            if spotlight {
                GeometryReader { geometry in
                    let first = targets[tourStep].map { geometry[$0] }
                    let plus = targets[4].map { geometry[$0] }
                    let hole = tourStep == 0 ? first.flatMap { rect in plus.map { rect.union($0) } } ?? first : first
                    spotlightOverlay(hole, size: geometry.size)
                }
            }
        }
        .onAppear {
            if !walkthroughSeen && tourStep == -1 && model.openListSignal == 0 {
                if model.data.items.isEmpty && model.data.stores.isEmpty { tourStep = 0 }
                else { walkthroughSeen = true }
            }
            model.refreshReminderPermissions()
        }
        .onChange(of: model.openListSignal) { _, _ in
            finishWalkthrough()
            showStores = false
            showVoice = false
            editItem = nil
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { model.finishSpeech(save: false) }
            if phase == .active { model.refreshReminderPermissions() }
        }
        .sheet(isPresented: permissionSheet) {
            NavigationStack {
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        permissionPage
                        if !model.status.isEmpty { Text(model.status).foregroundStyle(.secondary) }
                        tourButtons(last: tourStep == 7)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(20)
                }
                .background(Color.black)
                .navigationTitle(permissionTitle)
                .navigationBarTitleDisplayMode(.inline)
                .tint(.white)
                .font(.system(.body, design: .monospaced))
                .onAppear { model.refreshReminderPermissions() }
            }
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

    private var permissionTitle: String {
        switch tourStep {
        case 4: "notifications"
        case 5: "precise location"
        case 6: "background location"
        default: "test arrival alert"
        }
    }

    @ViewBuilder
    private var permissionPage: some View {
        switch tourStep {
        case 4:
            Text("Show your unchecked groceries in an arrival notification.")
            Text(model.alertsEnabled ? "enabled" : "missing")
            if !model.alertsEnabled {
                Button("allow notifications", action: model.notificationsForTour)
                Button("open Grocery settings", action: model.openGrocerySettings)
            }
        case 5:
            Text("Precise location helps Grocery detect when you reach a saved store.")
            Text(model.preciseEnabled ? "enabled" : "missing")
            if !model.preciseEnabled {
                Button("allow precise location", action: model.preciseLocationForTour)
                Button("open Grocery settings", action: model.openGrocerySettings)
            }
        case 6:
            Text("For reminders with the app closed, choose Always in Location settings.")
            Text(model.backgroundEnabled ? "enabled" : "missing")
            if !model.backgroundEnabled {
                Button("allow background location", action: model.backgroundLocationForTour)
                Button("open Grocery settings", action: model.openGrocerySettings)
            }
        default:
            Text("Tap the sample notification to open your list.")
            Button("Test arrival alert", action: model.testArrivalAlert)
            Text("Optional: add Grocery to the allowed apps in your Focus settings.")
        }
    }

    private func spotlightOverlay(_ hole: CGRect?, size: CGSize) -> some View {
        let hole = hole?.insetBy(dx: -2, dy: -2)
        let titles = ["add an item", "dictate items", "check off a grocery", "save a store"]
        let captions = [
            "Type a grocery and tap + to add it.",
            "Tap mic to dictate groceries. The phone may ask for microphone and speech permissions.",
            "Tap [ ] when you pick up an item.",
            "Save a store by address or coordinates. Grocery can remind you when you arrive."
        ]
        return ZStack(alignment: (hole?.midY ?? 0) > size.height / 2 ? .top : .bottom) {
            Path { path in
                path.addRect(CGRect(origin: .zero, size: size))
                if let hole { path.addRoundedRect(in: hole, cornerSize: CGSize(width: 6, height: 6)) }
            }
            .fill(.black.opacity(0.77), style: FillStyle(eoFill: true))
            .accessibilityHidden(true)
            if let hole {
                RoundedRectangle(cornerRadius: 6).stroke(.white, lineWidth: 2)
                    .frame(width: hole.width, height: hole.height).position(x: hole.midX, y: hole.midY)
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 8) {
                Text("\(tourStep + 1)/4 · \(titles[tourStep])").accessibilityAddTraits(.isHeader)
                Text(captions[tourStep])
                tourButtons()
            }
            .padding(14)
            .frame(maxWidth: 420)
            .background(Color(white: 0.09), in: RoundedRectangle(cornerRadius: 12))
            .padding(8)
        }
        .foregroundStyle(.white)
        .font(.system(.body, design: .monospaced))
    }

    private func tourButtons(last: Bool = false) -> some View {
        HStack {
            Button("skip", action: finishWalkthrough)
            Spacer()
            if tourStep > 0 { Button("back") { tourStep -= 1 } }
            Button(last ? "finish" : "next") {
                if last { finishWalkthrough() } else { tourStep += 1 }
            }
        }
        .buttonStyle(.bordered)
        .tint(.white)
    }

    private func finishWalkthrough() {
        walkthroughSeen = true
        tourStep = -1
    }

    private func add() {
        model.add(draft)
        draft = ""
    }
}
