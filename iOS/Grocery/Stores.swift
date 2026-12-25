import Foundation
import UIKit
import CoreLocation
import UserNotifications
import MapKit

struct NearbyStore: Identifiable, Equatable {
    var id: String { store.id }
    let store: Store
    let address: String
    let meters: Double
    let matches: Int
}

extension Grocery {
    func refreshReminderPermissions() {
        readLocationPermissions()
        Task {
            let settings = await notifications.notificationSettings()
            alertsEnabled = settings.alertSetting == .enabled
        }
    }

    func readLocationPermissions() {
        let authorization = location.authorizationStatus
        preciseEnabled = (authorization == .authorizedWhenInUse || authorization == .authorizedAlways)
            && location.accuracyAuthorization == .fullAccuracy
        backgroundEnabled = authorization == .authorizedAlways
    }

    func enableReminders() {
        Task {
            let settings = await notifications.notificationSettings()
            if settings.authorizationStatus == .notDetermined {
                do {
                    _ = try await notifications.requestAuthorization(options: [.alert, .sound])
                } catch {
                    status = "Open Settings to allow Grocery notifications."
                }
            } else if settings.authorizationStatus == .denied {
                status = "Allow Grocery notifications in Settings."
            }
            if location.authorizationStatus == .notDetermined {
                location.requestWhenInUseAuthorization()
            }
            refreshReminderPermissions()
        }
    }

    func notificationsForTour() {
        Task {
            let settings = await notifications.notificationSettings()
            if settings.authorizationStatus == .notDetermined {
                _ = try? await notifications.requestAuthorization(options: [.alert, .sound])
                refreshReminderPermissions()
            } else if settings.authorizationStatus == .denied {
                openNotificationSettings()
            } else {
                openGrocerySettings()
            }
        }
    }

    func preciseLocationForTour() {
        if location.authorizationStatus == .notDetermined {
            location.requestWhenInUseAuthorization()
        } else {
            openGrocerySettings()
        }
    }

    func backgroundLocationForTour() {
        switch location.authorizationStatus {
        case .notDetermined:
            location.requestWhenInUseAuthorization()
        case .authorizedWhenInUse:
            location.requestAlwaysAuthorization()
        default:
            openGrocerySettings()
        }
    }

    func openGrocerySettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url)
        }
    }

    func openNotificationSettings() {
        if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
            UIApplication.shared.open(url)
        } else {
            openGrocerySettings()
        }
    }

    func requestBackgroundLocation() {
        if location.authorizationStatus == .authorizedWhenInUse {
            location.requestAlwaysAuthorization()
        } else if location.authorizationStatus == .notDetermined {
            location.requestWhenInUseAuthorization()
        } else {
            openGrocerySettings()
        }
        status = "In Settings, choose Always and turn on Precise Location."
    }

    func saveStore(_ name: String) {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, pendingStore == nil, !locatingStore else { return }
        let limit = stores.count + (oneTimeStore == nil ? 0 : 1)
        guard limit < 100 else {
            status = "Remove a saved store first (100 max)."
            return
        }
        guard CLLocationManager.isMonitoringAvailable(for: CLCircularRegion.self) else {
            status = "Store reminders are unavailable on this device."
            return
        }
        pendingStore = clean
        requestStoreLocation()
    }

    func clearMatches() {
        matches = []
    }

    func findStore(_ query: String) {
        let clean = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, !searching else { return }
        matches = []
        let parts = clean.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }
        if parts.count == 2, let lat = Double(parts[0]), let lon = Double(parts[1]) {
            let coordinate = CLLocationCoordinate2D(latitude: lat, longitude: lon)
            if CLLocationCoordinate2DIsValid(coordinate) && (-90...90).contains(lat) && (-180...180).contains(lon) {
                matches = [StoreMatch(label: clean, coordinate: coordinate)]
                status = ""
            } else {
                status = "Enter valid latitude and longitude."
            }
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
        let limit = stores.count + (oneTimeStore == nil ? 0 : 1)
        guard limit < 100 else {
            status = "Remove a saved store first (100 max)."
            return false
        }
        guard matches.contains(where: { $0.id == match.id }) else { return false }
        let store = Store(name: clean, latitude: match.coordinate.latitude, longitude: match.coordinate.longitude)
        persistStore(store, inside: false)
        matches = []
        return true
    }

    func requestStoreLocation() {
        guard pendingStore != nil, !locatingStore else { return }
        switch location.authorizationStatus {
        case .notDetermined:
            location.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            guard location.accuracyAuthorization == .fullAccuracy else {
                pendingStore = nil
                status = "Enable Precise Location in Settings, then save the store again."
                return
            }
            location.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
            locatingStore = true
            status = "Getting your location…"
            location.requestLocation()
        default:
            pendingStore = nil
            status = "Allow location in Settings to save a store."
        }
    }

    func persistStore(_ store: Store, inside: Bool) {
        if inside { visits.insert(store.id) }
        stores.append(store)
        saveDevice()
        if location.authorizationStatus == .authorizedAlways && location.accuracyAuthorization == .fullAccuracy {
            reconcileRegions()
            status = inside ? "Saved. Reminders begin on your next visit." : "Saved. Reminder added for \(store.name)."
        } else {
            status = "Saved. Enable reminders and allow Always and Precise Location."
        }
    }

    func removeStore(_ store: Store) {
        for region in location.monitoredRegions where region.identifier == store.id {
            location.stopMonitoring(for: region)
        }
        stores.removeAll { $0.id == store.id }
        visits.remove(store.id)
        notifications.removeDeliveredNotifications(withIdentifiers: [store.id])
        saveDevice()
    }

    func cancelOneTimeReminder() {
        guard let store = oneTimeStore else { return }
        for region in location.monitoredRegions where region.identifier == store.id {
            location.stopMonitoring(for: region)
        }
        visits.remove(store.id)
        notifications.removeDeliveredNotifications(withIdentifiers: [store.id])
        oneTimeStore = nil
        saveDevice()
    }

    func remindOnce(_ store: Store) -> Bool {
        guard oneTimeStore == nil else {
            discoveryMessage = "Cancel the current one-time reminder first."
            return false
        }
        guard stores.count < 100 else {
            discoveryMessage = "Remove a saved store first (100 max)."
            return false
        }
        guard alertsEnabled && preciseEnabled && backgroundEnabled else {
            discoveryMessage = "Enable notifications and precise/background location in stores first."
            return false
        }
        guard !stores.contains(where: { sameStore($0, store) }) else {
            discoveryMessage = "This store is already covered by a saved reminder."
            return false
        }
        oneTimeStore = store
        visits.remove(store.id)
        saveDevice()
        reconcileRegions()
        status = "Reminder added for \(store.name)."
        return true
    }

    func saveDiscoveryStore(_ store: Store) -> Bool {
        guard discoveryResults.contains(where: { $0.store.id == store.id }) else { return false }
        guard !stores.contains(where: { sameStore($0, store) }) else {
            discoveryMessage = "This store is already saved."
            return false
        }
        let pending = oneTimeStore
        let existingFence = pending.flatMap { sameStore($0, store) ? $0 : nil }
        let extra = (pending != nil && existingFence == nil) ? 1 : 0
        guard stores.count + extra < 100 else {
            discoveryMessage = "Remove a saved store first (100 max)."
            return false
        }
        if existingFence != nil { oneTimeStore = nil }
        persistStore(existingFence ?? store, inside: false)
        discoveryMessage = "Saved \(store.name)."
        return true
    }

    func reconcileRegions() {
        guard location.authorizationStatus == .authorizedAlways,
              location.accuracyAuthorization == .fullAccuracy else { return }
        let desired = stores + (oneTimeStore.map { [$0] } ?? [])
        let desiredIds = Set(desired.map(\.id))
        for region in location.monitoredRegions where !desiredIds.contains(region.identifier) {
            location.stopMonitoring(for: region)
        }
        let registered = Set(location.monitoredRegions.map(\.identifier))
        for store in desired where !registered.contains(store.id) {
            let region = CLCircularRegion(
                center: CLLocationCoordinate2D(latitude: store.latitude, longitude: store.longitude),
                radius: 150, identifier: store.id
            )
            region.notifyOnEntry = true
            region.notifyOnExit = true
            location.startMonitoring(for: region)
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        readLocationPermissions()
        if pendingNearby {
            pendingNearby = false
            if authorizationAllowsUse { startDiscoveryLocation() }
            else { finishDiscovery("Allow Grocery to use location while open in Settings, or search a city or ZIP.") }
        } else {
            requestStoreLocation()
        }
        if preciseEnabled && backgroundEnabled { reconcileRegions() }
    }

    var authorizationAllowsUse: Bool {
        location.authorizationStatus == .authorizedWhenInUse || location.authorizationStatus == .authorizedAlways
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        if locatingDiscovery {
            locatingDiscovery = false
            guard locations.last != nil else {
                finishDiscovery("Couldn’t get a location fix. Try again or search a city or ZIP.")
                return
            }
            let fix = locations.last!
            loadDiscovery(fix.coordinate.latitude, fix.coordinate.longitude)
            return
        }
        guard locatingStore else { return }
        locatingStore = false
        guard let name = pendingStore else { return }
        pendingStore = nil
        guard let fix = locations.last else {
            status = "Location unavailable. Try again."
            return
        }
        guard fix.horizontalAccuracy >= 0, fix.horizontalAccuracy <= 125,
              abs(fix.timestamp.timeIntervalSinceNow) < 60 else {
            status = "Location is too imprecise. Try again near the entrance."
            return
        }
        let store = Store(name: name, latitude: fix.coordinate.latitude, longitude: fix.coordinate.longitude)
        persistStore(store, inside: true)
    }

    func locationManager(_ manager: CLLocationManager, didStartMonitoringFor region: CLRegion) {
        manager.requestState(for: region)
    }

    func locationManager(_ manager: CLLocationManager, didDetermineState state: CLRegionState, for region: CLRegion) {
        if state == .outside { visits.remove(region.identifier); saveDevice() }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        if locatingDiscovery {
            locatingDiscovery = false
            finishDiscovery("Couldn’t get a location fix. Try again or search a city or ZIP.")
        } else {
            locatingStore = false
            pendingStore = nil
            status = "No precise location. Try again near the entrance with Location on."
        }
    }

    func locationManager(_ manager: CLLocationManager, monitoringDidFailFor region: CLRegion?, withError error: Error) {
        status = "Could not register a store reminder. Check location settings."
    }

    func locationManager(_ manager: CLLocationManager, didExitRegion region: CLRegion) {
        visits.remove(region.identifier)
        saveDevice()
    }

    func locationManager(_ manager: CLLocationManager, didEnterRegion region: CLRegion) {
        let all = stores + (oneTimeStore.map { [$0] } ?? [])
        guard let store = all.first(where: { $0.id == region.identifier }),
              !visits.contains(store.id) else { return }
        visits.insert(store.id)
        saveDevice()
        let names = arrivalNames()
        guard !names.isEmpty else { return }
        postArrival(id: store.id, title: "\(store.name) · \(names.count) open", names: names)
        if oneTimeStore?.id == store.id {
            oneTimeStore = nil
            for active in location.monitoredRegions where active.identifier == store.id {
                location.stopMonitoring(for: active)
            }
            saveDevice()
        }
    }

    func arrivalNames() -> [String] {
        struct Entry { let id: String?; let name: String; let rows: [Item] }
        var entries: [Entry] = []
        for entry in lists {
            let rows: [Item]
            if entry.id == activeListId {
                rows = items
            } else if entry.id == nil {
                let cache = LocalStore.load(CacheFile.self, from: LocalStore.personalURL()) ?? CacheFile()
                rows = ListReplay.replay(cache).items
            } else if let uid, let id = entry.id {
                let cache = LocalStore.load(CacheFile.self, from: LocalStore.listURL(uid: uid, listId: id)) ?? CacheFile()
                rows = ListReplay.replay(cache).items
            } else {
                rows = []
            }
            entries.append(Entry(id: entry.id, name: entry.name, rows: rows))
        }
        let nonEmpty = entries.filter { entry in entry.rows.contains(where: { !$0.done }) }
        guard !nonEmpty.isEmpty else { return [] }
        var order: [String] = []
        var labels: [String: [String]] = [:]
        for entry in nonEmpty {
            for item in entry.rows where !item.done {
                let name = item.name
                if labels[name] == nil {
                    order.append(name)
                    labels[name] = []
                }
                if !(labels[name] ?? []).contains(entry.name) {
                    labels[name, default: []].append(entry.name)
                }
            }
        }
        let multiple = nonEmpty.count > 1
        return order.map { name in
            let listNames = labels[name] ?? []
            return multiple ? "\(name) · \(listNames.joined(separator: ", "))" : name
        }
    }

    func testArrivalAlert() {
        postArrival(id: "arrival-test", title: "Test arrival alert · 2 open", names: ["milk", "eggs"], test: true)
    }

    func postArrival(id: String, title: String, names: [String], test: Bool = false) {
        let content = UNMutableNotificationContent()
        content.title = title
        let preview = names.prefix(5).map { String($0.prefix(70)) }.joined(separator: " · ")
        content.body = names.count > 5 ? "\(preview) · +\(names.count - 5) more" : preview
        content.sound = UNNotificationSound(named: UNNotificationSoundName(rawValue: "arrival_ping.wav"))
        Task {
            let settings = await notifications.notificationSettings()
            guard settings.authorizationStatus != .denied, settings.authorizationStatus != .notDetermined else {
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

    func discoverStores(area: String = "") {
        guard !discovering else { return }
        discoveryResults = []
        guard items.contains(where: { !$0.done }) else {
            discoveryMessage = "Add an unchecked item before looking for a store."
            return
        }
        let clean = area.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.isEmpty {
            if authorizationAllowsUse {
                startDiscoveryLocation()
            } else if location.authorizationStatus == .notDetermined {
                discovering = true
                pendingNearby = true
                discoveryMessage = "Getting your location…"
                location.requestWhenInUseAuthorization()
            } else {
                finishDiscovery("Allow Grocery to use location while open in Settings, or search a city or ZIP.")
            }
            return
        }
        discovering = true
        discoveryMessage = "Finding stores…"
        Task {
            let places = (try? await geocoder.geocodeAddressString(clean)) ?? []
            guard discovering, active else { return }
            guard let center = places.first?.location?.coordinate else {
                finishDiscovery("No area found. Try a city and state or a ZIP code.")
                return
            }
            loadDiscovery(center.latitude, center.longitude)
        }
    }

    func startDiscoveryLocation() {
        guard !locatingDiscovery else { return }
        discovering = true
        discoveryMessage = "Getting your location…"
        locatingDiscovery = true
        location.desiredAccuracy = kCLLocationAccuracyHundredMeters
        location.requestLocation()
    }

    func finishDiscovery(_ message: String) {
        discovering = false
        discoveryMessage = message
    }

    func loadDiscovery(_ latitude: Double, _ longitude: Double) {
        discoveryMessage = "Finding stores…"
        let snapshot = items
        discoveryItemCount = snapshot.count { !$0.done }
        nearbySearch?.cancel()
        let request = MKLocalSearch.Request()
        request.naturalLanguageQuery = "grocery store supermarket convenience store"
        request.region = MKCoordinateRegion(center: CLLocationCoordinate2D(latitude: latitude, longitude: longitude),
                                           latitudinalMeters: 24_000, longitudinalMeters: 24_000)
        let search = MKLocalSearch(request: request)
        nearbySearch = search
        search.start { [weak self] response, _ in
            var candidates: [NearbyStore] = []
            if let response {
                for item in response.mapItems {
                    let name = (item.name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                    if name.isEmpty { continue }
                    let coordinate = item.placemark.coordinate
                    guard (-90...90).contains(coordinate.latitude),
                          (-180...180).contains(coordinate.longitude) else { continue }
                    let store = Store(name: name, latitude: coordinate.latitude, longitude: coordinate.longitude)
                    let placemark = item.placemark
                    let address = [placemark.subThoroughfare, placemark.thoroughfare,
                                   placemark.locality].compactMap { $0 }
                        .filter { !$0.isEmpty }.joined(separator: " ")
                    let meters = distanceMeters(latitude, longitude, store)
                    if meters <= 12_150 {
                        let lower = name.lowercased()
                        let kind: String
                        if lower.contains("convenience") || lower.contains("7-eleven") ||
                            lower.contains("circle k") || lower.contains("wawa") ||
                            lower.contains("speedway") || lower.contains("gas") {
                            kind = "convenience"
                        } else if lower.contains("department") || lower.contains("warehouse") ||
                                    lower.contains("wholesale") || lower.contains("costco") ||
                                    lower.contains("sam's") || lower.contains("bj's") ||
                                    lower.contains("target") || lower.contains("walmart") {
                            kind = "department_store"
                        } else {
                            kind = "grocery"
                        }
                        candidates.append(NearbyStore(store: store, address: address, meters: meters,
                                                      matches: storeCoverage(kind: kind, items: snapshot)))
                    }
                }
            }
            candidates.sort { $0.meters < $1.meters }
            var closest: [NearbyStore] = []
            for candidate in candidates {
                if !closest.contains(where: {
                    $0.store.name.caseInsensitiveCompare(candidate.store.name) == .orderedSame &&
                        distanceMeters($0.store.latitude, $0.store.longitude, candidate.store) < 75
                }) {
                    closest.append(candidate)
                }
            }
            let best = closest.max { $0.matches < $1.matches }
            let nearest = closest.first { $0.matches > 0 }
            var ranked: [NearbyStore] = []
            for candidate in [nearest, best].compactMap({ $0 }) + closest {
                if !ranked.contains(where: { $0.store.id == candidate.store.id }) {
                    ranked.append(candidate)
                }
            }
            let results = Array(ranked.prefix(6))
            Task { @MainActor in
                guard let self else { return }
                guard self.active else { return }
                self.discoveryResults = results
                if response == nil {
                    self.finishDiscovery("Store lookup unavailable. Try again or add a store below.")
                } else {
                    self.finishDiscovery(results.isEmpty ? "No mapped stores found near that area." : "")
                }
            }
        }
    }
}
