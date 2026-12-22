import Foundation
import Security

/// Keeps the one pairing in the Keychain: this device only, never synced, readable only while unlocked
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
}

/// The app's pairing store (the standard Keychain item).
public enum PairingStore {
    public static func load() -> Pairing? { PairingKeychain.standard.load() }
    @discardableResult public static func save(_ pairing: Pairing) -> Bool { PairingKeychain.standard.save(pairing) }
    @discardableResult public static func clear() -> Bool { PairingKeychain.standard.clear() }
}
