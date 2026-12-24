import Foundation
import Security

/// Keeps one pairing in the Keychain: this device only, never synced, readable only while unlocked
/// (the app polls only in the foreground).
public struct PairingKeychain: Sendable {
    let service: String
    let account: String
    let accessible: String
    /// Adds and deletes go to the data protection keychain (iOS always uses it). Tests on macOS set it to make
    /// an add or a delete fail for real (no entitlement there: errSecMissingEntitlement), which shows what a
    /// failed write or a failed delete does.
    let dataProtectionKeychain: Bool

    public static let standard = PairingKeychain(
        service: "dev.kovan.app.pairing", account: "default", accessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly)

    public init(service: String, account: String = "default", accessible: CFString = kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
                dataProtectionKeychain: Bool = false) {
        self.service = service
        self.account = account
        self.accessible = accessible as String
        self.dataProtectionKeychain = dataProtectionKeychain
    }

    var query: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
    }

    public func load() -> Pairing? {
        var q = query
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &item) == errSecSuccess, let data = item as? Data else { return nil }
        return try? JSONDecoder().decode(Pairing.self, from: data)
    }

    /// Replaces the stored pairing in place. The old item is never deleted first, so a failed write leaves the
    /// previous pairing as it was (it is still there at the next launch).
    @discardableResult
    public func save(_ pairing: Pairing) -> Bool {
        guard let data = try? JSONEncoder().encode(pairing) else { return false }
        let updated = SecItemUpdate(query as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if updated == errSecSuccess { return true }
        guard updated == errSecItemNotFound else { return false }
        var attrs = query
        attrs[kSecAttrAccessible as String] = accessible
        attrs[kSecValueData as String] = data
        if dataProtectionKeychain { attrs[kSecUseDataProtectionKeychain as String] = true }
        return SecItemAdd(attrs as CFDictionary, nil) == errSecSuccess
    }

    /// True when no pairing is stored afterwards (deleted now, or there was none). False means the Keychain
    /// refused and the pairing is still on this phone: the caller must say so.
    @discardableResult
    public func clear() -> Bool {
        var q = query
        if dataProtectionKeychain { q[kSecUseDataProtectionKeychain as String] = true }
        let status = SecItemDelete(q as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

    /// Whether the Keychain has something and keeps it back now. "Nothing found" has an own code, and an item that cannot be decoded
    /// is no locked one: else a single damaged entry would close the app for good.
    static func keepsBack(_ service: String) -> Bool {
        let some: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service]
        func isRefused(_ more: [String: Any]) -> Bool {
            var item: CFTypeRef?
            return SecItemCopyMatching(some.merging(more) { $1 } as CFDictionary, &item) == errSecInteractionNotAllowed
        }
        return isRefused([kSecReturnAttributes as String: true, kSecMatchLimit as String: kSecMatchLimitAll])
            || accounts(of: service).contains { isRefused([kSecAttrAccount as String: $0, kSecReturnData as String: true]) }
    }

    /// The names of all items of this service. Their data is read one by one: macOS refuses to hand over all at once.
    static func accounts(of service: String) -> [String] {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                    kSecReturnAttributes as String: true, kSecMatchLimit as String: kSecMatchLimitAll]
        var items: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &items) == errSecSuccess, let rows = items as? [[String: Any]] else { return [] }
        return rows.compactMap { $0[kSecAttrAccount as String] as? String }
    }
}
