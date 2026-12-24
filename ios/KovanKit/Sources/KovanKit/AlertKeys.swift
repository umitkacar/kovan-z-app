import Foundation
import Security

/// Where the keys lie that open alerts: one for each computer, by the fingerprint of its certificate.
public protocol AlertKeys: Sendable {
    func key(of computer: String) -> AlertKey?
    func save(_ key: AlertKey, of computer: String) -> Bool
    func remove(of computer: String)
    /// Of whom there is a key.
    var computers: [String] { get }
}

extension AlertKeys {
    /// Whose alert this is, by the name of the key that it carries. With two computers it need not be the one that is open.
    public func owner(of id: String) -> (computer: String, key: AlertKey)? {
        for computer in computers { if let key = key(of: computer), key.id == id { return (computer, key) } }
        return nil
    }

    /// Whether an alert is still news when the hive of `open` is on the glass: that hive says only who waits there. `id` is the name
    /// of its key, nil for the app's own words about an answer. One that nobody here can open says nothing to anybody.
    public func isNews(_ id: String?, open: String) -> Bool {
        guard let id, let owner = owner(of: id) else { return false }
        return owner.computer != open
    }
}

/// In the Keychain: on this phone only, never synced. An alert comes while the phone is locked, so they can be read from the
/// first unlocking after a start on. They open alerts and sign nothing.
public struct AlertKeychain: AlertKeys {
    let service: String
    /// Shared with the extension that opens the alerts. Nil: the app's own.
    let group: String?

    public init(service: String = "dev.kovan.app.alerts", group: String? = nil) { (self.service, self.group) = (service, group) }

    func query(_ computer: String?) -> [String: Any] {
        var query: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service]
        query[kSecAttrAccount as String] = computer
        query[kSecAttrAccessGroup as String] = group
        return query
    }

    func item(_ key: AlertKey, of computer: String) -> [String: Any]? {
        guard let data = try? JSONEncoder().encode(key) else { return nil }
        return query(computer).merging([kSecValueData as String: data, kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]) { $1 }
    }

    public func key(of computer: String) -> AlertKey? { all.first { $0.computer == computer }?.key }

    public var computers: [String] { all.map(\.computer) }

    public var all: [(computer: String, key: AlertKey)] {
        var found: CFTypeRef?
        // One call cannot give the bytes of several: first who is there, then each.
        let who = query(nil).merging([kSecReturnAttributes as String: true, kSecMatchLimit as String: kSecMatchLimitAll]) { $1 }
        guard SecItemCopyMatching(who as CFDictionary, &found) == errSecSuccess else { return [] }
        return (found as? [[String: Any]] ?? []).compactMap { $0[kSecAttrAccount as String] as? String }.compactMap { computer in
            var item: CFTypeRef?
            let one = query(computer).merging([kSecReturnData as String: true]) { $1 }
            guard SecItemCopyMatching(one as CFDictionary, &item) == errSecSuccess, let data = item as? Data,
                  let key = try? JSONDecoder().decode(AlertKey.self, from: data) else { return nil }
            return (computer, key)
        }
    }

    public func save(_ key: AlertKey, of computer: String) -> Bool {
        guard let item = item(key, of: computer) else { return false }
        remove(of: computer)
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }

    public func remove(of computer: String) { SecItemDelete(query(computer) as CFDictionary) }
}
