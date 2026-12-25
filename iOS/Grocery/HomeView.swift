import SwiftUI

@MainActor
struct HomeView: View {
    @ObservedObject var model: Grocery
    let close: () -> Void
    let openLists: () -> Void
    @State private var selectedId: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .center) {
                Text("home")
                    .font(.custom("PressStart2P-Regular", size: 18))
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Button("lists & household") { openLists() }.tapTarget()
                Button("back") { close() }.tapTarget()
            }
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if model.inventory.isEmpty {
                        Text("confirm purchases to see them here.").foregroundStyle(.secondary).padding(.vertical, 12)
                    }
                    ForEach(rooms, id: \.self) { room in
                        let group = model.inventory.filter { $0.room == room }
                        if !group.isEmpty {
                            Text(room)
                                .font(.custom("PressStart2P-Regular", size: 11))
                                .padding(.top, 16)
                                .padding(.bottom, 6)
                                .accessibilityAddTraits(.isHeader)
                            ForEach(group) { entry in
                                Button {
                                    selectedId = selectedId == entry.id ? nil : entry.id
                                } label: {
                                    HStack {
                                        Text(entry.name).frame(maxWidth: .infinity, alignment: .leading)
                                        Text(entry.level).foregroundStyle(.secondary)
                                    }
                                    .frame(minHeight: 48)
                                    .contentShape(Rectangle())
                                }
                                .accessibilityLabel("\(entry.name), \(entry.level)")
                                if selectedId == entry.id {
                                    StockEditor(model: model, entry: entry) { selectedId = nil }
                                }
                                if entry.level != "have" &&
                                    !model.items.contains(where: { normalized($0.name) == entry.name }) {
                                    Button("[+] add to list") { model.restock(entry.name) }
                                        .tapTarget()
                                        .accessibilityLabel("Add \(entry.name) to list")
                                }
                                Divider().overlay(.white.opacity(0.12))
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .buttonStyle(.plain)
        .padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}

@MainActor
private struct StockEditor: View {
    @ObservedObject var model: Grocery
    let entry: InventoryItem
    let close: () -> Void
    @State private var name: String
    @State private var room: String
    @State private var level: String

    init(model: Grocery, entry: InventoryItem, close: @escaping () -> Void) {
        self.model = model
        self.entry = entry
        self.close = close
        _name = State(initialValue: entry.name)
        _room = State(initialValue: entry.room)
        _level = State(initialValue: entry.level)
    }

    private var clean: String { normalized(name) }
    private var duplicate: Bool {
        model.inventory.contains { $0.id != entry.id && $0.name == clean }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if entry.count > 0 {
                Text("bought \(entry.count)× · last \(Date(timeIntervalSince1970: Double(entry.last) / 1000).formatted(date: .numeric, time: .omitted))")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            TextField("item name", text: $name)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .terminalField()
                .onChange(of: name) { _, value in
                    let lower = value.lowercased()
                    if lower != value { name = lower }
                }
                .accessibilityLabel("Item name")
            if duplicate { Text("already in home").font(.footnote).foregroundStyle(.secondary) }
            HStack(spacing: 8) {
                ForEach(levels, id: \.self) { value in
                    Button(level == value ? "[\(value)]" : value) { level = value }
                        .tapTarget()
                        .accessibilityLabel("Status \(value)\(level == value ? ", selected" : "")")
                }
            }
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    ForEach(Array(rooms.prefix(2)), id: \.self) { value in
                        Button(room == value ? "[\(value)]" : value) { room = value }
                            .tapTarget()
                            .accessibilityLabel("Room \(value)\(room == value ? ", selected" : "")")
                    }
                }
                HStack(spacing: 8) {
                    ForEach(Array(rooms.dropFirst(2)), id: \.self) { value in
                        Button(room == value ? "[\(value)]" : value) { room = value }
                            .tapTarget()
                            .accessibilityLabel("Room \(value)\(room == value ? ", selected" : "")")
                    }
                }
            }
            HStack(spacing: 12) {
                Button("> save") {
                    model.correctStock(old: entry.stock,
                                       new: Stock(id: entry.id, name: clean, room: room, level: level))
                    close()
                }
                .tapTarget()
                .disabled(duplicate || clean.isEmpty)
                Button("remove") {
                    model.correctStock(old: entry.stock, new: nil)
                    close()
                }
                .tapTarget()
            }
        }
        .padding(.vertical, 8)
    }
}
