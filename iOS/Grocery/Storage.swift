import Foundation

enum LocalStore {
    private static let fm = FileManager.default

    static var root: URL {
        let base = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let url = base.appendingPathComponent("Grocery", isDirectory: true)
        try? fm.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    static func personalURL() -> URL { root.appendingPathComponent("personal.json") }

    static func userDir(_ uid: String) -> URL {
        let url = root.appendingPathComponent("shared", isDirectory: true).appendingPathComponent(uid, isDirectory: true)
        try? fm.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    static func directoryURL(_ uid: String) -> URL { userDir(uid).appendingPathComponent("directory.json") }

    static func listURL(uid: String, listId: String) -> URL {
        userDir(uid).appendingPathComponent("list-\(listId).json")
    }

    static func load<T: Decodable>(_ type: T.Type, from url: URL) -> T? {
        guard let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(type, from: data)
    }

    @discardableResult
    static func save<T: Encodable>(_ value: T, to url: URL) -> Bool {
        let parent = url.deletingLastPathComponent()
        try? fm.createDirectory(at: parent, withIntermediateDirectories: true)
        guard let data = try? JSONEncoder().encode(value) else { return false }
        do {
            try data.write(to: url, options: .atomic)
            return true
        } catch {
            return false
        }
    }

    static func delete(_ url: URL) {
        try? fm.removeItem(at: url)
    }

    /// Clears all list data. Only used by UI tests.
    static func clearAll() {
        try? fm.removeItem(at: root)
    }

    static func removeUserCaches(_ uid: String) {
        try? fm.removeItem(at: userDir(uid))
    }

    static func cachedListIds(_ uid: String) -> [String] {
        let dir = userDir(uid)
        guard let files = try? fm.contentsOfDirectory(atPath: dir.path) else { return [] }
        return files.compactMap { file in
            guard file.hasPrefix("list-"), file.hasSuffix(".json") else { return nil }
            return String(file.dropFirst(5).dropLast(5))
        }
    }

    static func deviceURL() -> URL { root.appendingPathComponent("device.json") }

    static func loadDevice() -> DeviceData? { load(DeviceData.self, from: deviceURL()) }

    @discardableResult
    static func saveDevice(_ device: DeviceData) -> Bool { save(device, to: deviceURL()) }
}
