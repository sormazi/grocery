import Foundation
import Security
import CryptoKit

struct AccountError: Error {
    let display: String
    var network = false
}

final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

enum Keychain {
    private static let service = "app.grocerylist.local.account"
    private static let account = "session"

    static func save(_ data: Data) -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
        var item = query
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }

    static func load() -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess else { return nil }
        return result as? Data
    }

    static func delete() {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
    }
}

private struct SessionRecord: Codable {
    var uid: String
    var refresh: String
}

@MainActor
final class AccountClient {
    let base: String?
    let publishableKey: String
    private let session: URLSession
    private var access = ""
    private var expiresAt: Int64 = 0
    private(set) var uid: String?
    private var refresh: String?
    private var refreshTask: Task<String, Error>?

    var configured: Bool { base != nil && !publishableKey.isEmpty }

    init() {
        let info = Bundle.main.infoDictionary
        let url = (info?["GrocerySupabaseURL"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let key = (info?["GrocerySupabasePublishableKey"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if url.range(of: "^https://[a-z0-9-]+\\.supabase\\.co$", options: .regularExpression) != nil {
            base = url
        } else {
            base = nil
        }
        publishableKey = key.hasPrefix("sb_publishable_") ? key : ""
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 20
        session = URLSession(configuration: config, delegate: NoRedirect(), delegateQueue: nil)
    }

    func loadSession() {
        guard let data = Keychain.load(), let record = try? JSONDecoder().decode(SessionRecord.self, from: data) else { return }
        uid = record.uid
        refresh = record.refresh
        access = ""
        expiresAt = 0
    }

    func clearSession() {
        access = ""
        expiresAt = 0
        refresh = nil
        uid = nil
        Keychain.delete()
    }

    private func saveSession(uid: String, refresh: String) -> Bool {
        guard let data = try? JSONEncoder().encode(SessionRecord(uid: uid, refresh: refresh)) else { return false }
        return Keychain.save(data)
    }

    private func sessionResponse(_ json: [String: Any], fallbackUid: String? = nil) throws -> String {
        guard let accessToken = json["access_token"] as? String,
              let refreshToken = json["refresh_token"] as? String else {
            throw AccountError(display: "could not complete request · try again")
        }
        let user = json["user"] as? [String: Any]
        let userId = (user?["id"] as? String) ?? fallbackUid
        guard let userId else { throw AccountError(display: "could not complete request · try again") }
        let expires = (json["expires_in"] as? NSNumber)?.int64Value ?? 3600
        access = accessToken
        expiresAt = nowMs() + expires * 1000
        refresh = refreshToken
        uid = userId
        _ = saveSession(uid: userId, refresh: refreshToken)
        return userId
    }

    private func token() async throws -> String {
        if !access.isEmpty && expiresAt > nowMs() + 60_000 { return access }
        if let existing = refreshTask { return try await existing.value }
        guard let refresh, let userId = uid else { throw AccountError(display: "sign in again") }
        let task = Task { [weak self] () -> String in
            guard let self else { throw AccountError(display: "sign in again") }
            do {
                let json = try await self.post("/auth/v1/token?grant_type=refresh_token",
                                               body: ["refresh_token": refresh], bearer: nil, checkAuth: true)
                return try self.sessionResponse(json, fallbackUid: userId)
            } catch let error as AccountError where !error.network && error.display == "sign in again" {
                self.clearSession()
                throw error
            }
        }
        refreshTask = task
        defer { refreshTask = nil }
        return try await task.value
    }

    private func post(_ path: String, body: [String: Any], bearer: String?,
                      checkAuth: Bool = false) async throws -> [String: Any] {
        guard let base, let url = URL(string: base + path) else {
            throw AccountError(display: "account unavailable in this build")
        }
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.httpMethod = "POST"
        request.setValue(publishableKey, forHTTPHeaderField: "apikey")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let bearer { request.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization") }
        request.httpBody = try? JSONSerialization.data(withJSONObject: body)
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch {
            throw AccountError(display: "connection unavailable · retry", network: true)
        }
        let text = String(data: data, encoding: .utf8) ?? ""
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(code) else {
            throw AccountError(display: mapError(text: text, code: code, path: path, checkAuth: checkAuth))
        }
        if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return [:] }
        guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
        return object
    }

    private func mapError(text: String, code: Int, path: String, checkAuth: Bool) -> String {
        if text.contains("remove members first") { return "remove other members first" }
        if text.contains("invite expired") { return "invite expired or already used" }
        if code == 429 { return "try again later" }
        if path.contains("verify") { return "invalid or expired sign-in link or code" }
        if (checkAuth && path.contains("token?")) || code == 401 { return "sign in again" }
        return "could not complete request · try again"
    }

    func otp(email: String) async throws {
        _ = try await post("/auth/v1/otp", body: ["email": email], bearer: nil)
    }

    func verify(email: String, codeOrLink: String) async throws -> String {
        guard let base else { throw AccountError(display: "account unavailable in this build") }
        let input = codeOrLink.trimmingCharacters(in: .whitespacesAndNewlines)
        var body: [String: Any] = ["type": "email"]
        if input.range(of: "^[0-9]{6,8}$", options: .regularExpression) != nil {
            body["email"] = email
            body["token"] = input
        } else {
            guard let link = URLComponents(string: input),
                  link.scheme == "https",
                  link.host == URL(string: base)?.host,
                  link.path == "/auth/v1/verify",
                  let hash = link.queryItems?.first(where: { $0.name == "token_hash" })?.value,
                  !hash.isEmpty,
                  let type = link.queryItems?.first(where: { $0.name == "type" })?.value,
                  ["signup", "magiclink", "email"].contains(type) else {
                throw AccountError(display: "copy the sign-in link from your grocery email")
            }
            body["token_hash"] = hash
        }
        let result = try await post("/auth/v1/verify", body: body, bearer: nil)
        let user = result["user"] as? [String: Any]
        let returned = user?["email"] as? String ?? ""
        guard returned.caseInsensitiveCompare(email) == .orderedSame else {
            throw AccountError(display: "use the link for this email address")
        }
        return try sessionResponse(result)
    }

    func logout() async {
        guard configured, let token = try? await token() else { return }
        _ = try? await post("/auth/v1/logout?scope=local", body: [:], bearer: token, checkAuth: true)
    }

    func rpc(_ command: String, house: String?, arg: String? = nil, after: Int64 = 0,
             ops: [[String: Any]] = [], options: [String: Any] = [:]) async throws -> [String: Any] {
        let bearer = try await token()
        var body: [String: Any] = [
            "options": options,
            "command": command,
            "after_seq": after,
            "ops": ops
        ]
        if let house { body["house"] = house } else { body["house"] = NSNull() }
        if let arg { body["arg"] = arg } else { body["arg"] = NSNull() }
        return try await post("/rest/v1/rpc/grocery_v2", body: body, bearer: bearer)
    }

    var currentUid: String? { uid }
    var isSignedIn: Bool { uid != nil && refresh != nil }
}

final class RelaySigner {
    private let tag = "app.grocerylist.local.voice".data(using: .utf8)!
    let voiceURL: URL?

    init() {
        let info = Bundle.main.infoDictionary
        let address = (info?["GroceryVoiceURL"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if address.range(of: "^https://[A-Za-z0-9.-]+(:[0-9]+)?/infer$", options: .regularExpression) != nil {
            voiceURL = URL(string: address)
        } else {
            voiceURL = nil
        }
    }

    private func privateKey() -> SecKey? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassKey,
            kSecAttrKeyType as String: kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrApplicationTag as String: tag,
            kSecReturnRef as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var item: CFTypeRef?
        if SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess, let item {
            return item as? SecKey
        }
        var privateAttrs: [String: Any] = [
            kSecAttrIsPermanent as String: true,
            kSecAttrApplicationTag as String: tag
        ]
        var attrs: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeECSECPrimeRandom,
            kSecAttrKeySizeInBits as String: 256
        ]
        if SecureEnclave.isAvailable {
            if let acl = SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
                                                         [.privateKeyUsage], nil) {
                privateAttrs[kSecAttrAccessControl as String] = acl
            }
            attrs[kSecAttrTokenID as String] = kSecAttrTokenIDSecureEnclave
        } else {
            privateAttrs[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        }
        attrs[kSecPrivateKeyAttrs as String] = privateAttrs
        return SecKeyCreateRandomKey(attrs as CFDictionary, nil)
    }

    func signature(timestamp: String, audio: Data) -> String? {
        guard let key = privateKey(),
              var message = timestamp.data(using: .utf8) else { return nil }
        message.append(audio)
        guard let signatureRef = SecKeyCreateSignature(key, .ecdsaSignatureMessageX962SHA256,
                                                       message as CFData, nil) else { return nil }
        return (signatureRef as Data).base64EncodedString()
    }
}
