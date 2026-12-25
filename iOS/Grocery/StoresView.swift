import SwiftUI
import Foundation
import CoreLocation

@MainActor
struct StoresView: View {
    @ObservedObject var model: Grocery
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var address = ""
    @State private var selectedMatchId: UUID?
    @State private var showFinder = false
    @State private var area = ""
    @State private var selectedNearbyId: String?
    @State private var eraseConfirm = false

    private var candidates: [NearbyStore] { model.discoveryResults }
    private var nearestNearbyId: String? { candidates.first { $0.matches > 0 }?.store.id }
    private var bestNearbyId: String? { candidates.max { $0.matches < $1.matches }?.store.id }

    private func distanceText(_ meters: Double) -> String {
        String(format: "%.1f mi", meters / 1609.344)
    }

    private func nearbyHint(_ candidate: NearbyStore) -> String {
        let nearest = candidate.store.id == nearestNearbyId
        let best = candidate.store.id == bestNearbyId
        if nearest && best { return "closest · best match" }
        if nearest { return "closest useful" }
        if best { return "best match" }
        return ""
    }

    private var selectedMatch: StoreMatch? {
        if let id = selectedMatchId, let match = model.matches.first(where: { $0.id == id }) {
            return match
        }
        return model.matches.count == 1 ? model.matches.first : nil
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .center) {
                    Text("stores (\(model.stores.count))")
                        .font(.custom("PressStart2P-Regular", size: 16))
                        .accessibilityAddTraits(.isHeader)
                    Spacer()
                    Button("done") { dismiss() }.tapTarget()
                }
                savedStores
                Divider().overlay(.white.opacity(0.12))
                addStore
                Divider().overlay(.white.opacity(0.12))
                finder
                Divider().overlay(.white.opacity(0.12))
                reminderSetup
                Divider().overlay(.white.opacity(0.12))
                memoryControls
                if !model.status.isEmpty {
                    Text(model.status).font(.footnote).foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
        }
        .background(Color.black.ignoresSafeArea())
        .font(.system(.body, design: .monospaced))
        .tint(.white)
        .buttonStyle(.plain)
        .onAppear { model.refreshReminderPermissions() }
    }

    private var savedStores: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("saved stores").font(.footnote).foregroundStyle(.secondary)
            if model.stores.isEmpty && model.oneTimeStore == nil {
                Text("no saved stores").foregroundStyle(.secondary)
            }
            ForEach(model.stores) { store in
                HStack {
                    Text(store.name).frame(maxWidth: .infinity, alignment: .leading)
                    Button {
                        model.removeStore(store)
                    } label: {
                        Text("×").frame(width: 44, height: 44)
                    }
                    .accessibilityLabel("Remove \(store.name)")
                }
            }
            if let pending = model.oneTimeStore {
                HStack {
                    Text("once · \(pending.name)").frame(maxWidth: .infinity, alignment: .leading)
                }
                Button("> cancel reminder", action: model.cancelOneTimeReminder).tapTarget()
            }
        }
    }

    private var addStore: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("add a store").font(.footnote).foregroundStyle(.secondary)
            TextField("store name", text: $name)
                .textInputAutocapitalization(.words)
                .autocorrectionDisabled()
                .terminalField()
                .accessibilityLabel("Store name")
            Button("Save current location") { model.saveStore(name) }
                .tapTarget()
                .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            TextField("street address or coordinates", text: $address)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .terminalField()
                .disabled(model.searching)
                .onChange(of: address) { _, _ in
                    selectedMatchId = nil
                    model.clearMatches()
                }
                .accessibilityLabel("Street address or coordinates")
            Button("Find address") {
                selectedMatchId = nil
                model.findStore(address)
            }
            .tapTarget()
            .disabled(model.searching || address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            if model.matches.count > 1 {
                Text("Choose a matching address.").font(.footnote).foregroundStyle(.secondary)
            }
            ForEach(model.matches) { match in
                Button((selectedMatch?.id == match.id ? "[x] " : "[ ] ") + match.label) {
                    selectedMatchId = match.id
                }
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
                .accessibilityLabel("\(selectedMatch?.id == match.id ? "Selected" : "Select") \(match.label)")
            }
            if !model.matches.isEmpty {
                if name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Text("Enter a store name to save this location.").font(.footnote).foregroundStyle(.secondary)
                }
                Button("Save store") {
                    if let match = selectedMatch, model.saveMatch(name, match: match) {
                        name = ""
                        address = ""
                        selectedMatchId = nil
                    }
                }
                .tapTarget()
                .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || selectedMatch == nil)
            }
        }
    }

    private var finder: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button(showFinder ? "hide finder" : "find a store") {
                showFinder.toggle()
                if showFinder { model.discoverStores() }
            }
            .font(.custom("PressStart2P-Regular", size: 10))
            .frame(minHeight: 44)
            if showFinder {
                TextField("city or ZIP", text: $area)
                    .textInputAutocapitalization(.words)
                    .autocorrectionDisabled()
                    .terminalField()
                    .disabled(model.discovering)
                    .accessibilityLabel("City or ZIP")
                HStack(spacing: 12) {
                    Button("> near me") {
                        selectedNearbyId = nil
                        model.discoverStores()
                    }
                    .tapTarget()
                    .disabled(model.discovering)
                    Button("> search area") {
                        selectedNearbyId = nil
                        model.discoverStores(area: area)
                    }
                    .tapTarget()
                    .disabled(model.discovering || area.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
                if !model.discoveryMessage.isEmpty {
                    Text(model.discoveryMessage).font(.footnote).foregroundStyle(.secondary)
                }
                ForEach(candidates) { candidate in
                    let picked = selectedNearbyId == candidate.store.id
                    let distance = distanceText(candidate.meters)
                    let hint = nearbyHint(candidate)
                    Button {
                        selectedNearbyId = candidate.store.id
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(picked ? "[x]" : "[ ]") \(candidate.store.name)")
                            Text("\(distance) · likely \(candidate.matches)/\(model.discoveryItemCount)")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            if !candidate.address.isEmpty {
                                Text(candidate.address).font(.footnote).foregroundStyle(.secondary)
                            }
                            if !hint.isEmpty {
                                Text(hint).font(.footnote).foregroundStyle(.secondary)
                            }
                        }
                        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .accessibilityLabel("\(picked ? "Selected" : "Select") \(candidate.store.name), \(distance), likely \(candidate.matches) of \(model.discoveryItemCount)")
                    if picked {
                        HStack(spacing: 12) {
                            Button("> save store") {
                                if model.saveDiscoveryStore(candidate.store) { selectedNearbyId = nil }
                            }
                            .tapTarget()
                            Button("> remind once") {
                                if model.remindOnce(candidate.store) { selectedNearbyId = nil }
                            }
                            .tapTarget()
                        }
                    }
                }
                if !candidates.isEmpty {
                    Text("Estimates only. Check with the store for stock.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Text("Search results from Apple Maps.").font(.footnote).foregroundStyle(.secondary)
                }
            }
        }
    }

    private var reminderSetup: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("store reminders").font(.footnote).foregroundStyle(.secondary)
            Text("notifications: \(model.alertsEnabled ? "enabled" : "missing")").font(.footnote)
            Text("precise location: \(model.preciseEnabled ? "enabled" : "missing")").font(.footnote)
            Text("background location: \(model.backgroundEnabled ? "enabled" : "missing")").font(.footnote)
            if !model.alertsEnabled || !model.preciseEnabled {
                Button("enable reminders", action: model.enableReminders).tapTarget()
            }
            if model.preciseEnabled && !model.backgroundEnabled {
                Button("allow background location", action: model.requestBackgroundLocation).tapTarget()
            }
            if !model.preciseEnabled || !model.backgroundEnabled {
                Text("In Location settings, turn on Precise Location and choose Always.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                Button("location settings", action: model.openGrocerySettings).tapTarget()
            }
            Text("Optional: allow Grocery through Focus and turn on Time Sensitive notifications.")
                .font(.footnote)
                .foregroundStyle(.secondary)
            Button("notification settings", action: model.openNotificationSettings).tapTarget()
            Button("Test arrival alert", action: model.testArrivalAlert).tapTarget()
        }
    }

    @ViewBuilder
    private var memoryControls: some View {
        if model.activeListId != nil {
            Text("shared history · managed in home").font(.footnote).foregroundStyle(.secondary)
        } else {
            Text("household memory").font(.footnote).foregroundStyle(.secondary)
            Text("history stays on this phone. erasing keeps your list and home items. new activity starts a fresh history.")
                .font(.footnote)
                .foregroundStyle(.secondary)
            Button(eraseConfirm ? "confirm erase" : "erase history") {
                if eraseConfirm {
                    model.eraseHistory()
                    eraseConfirm = false
                } else {
                    eraseConfirm = true
                }
            }
            .tapTarget()
        }
    }
}
