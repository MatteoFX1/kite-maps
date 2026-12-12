import Foundation
import KiteShared
import Security

/**
 * The iPhone's Keychain, for the few things Kite must keep secret (your own Google key for Smart
 * search). The Keychain is the iPhone's protected store: what is in it is locked with the phone,
 * stays on this iPhone only, and is in no backup. The shared app asks through this.
 */
final class KeychainSecrets: NSObject, SecretBridge {
    private func item(_ name: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "app.kitemaps.secrets",
            kSecAttrAccount as String: name,
        ]
    }

    func read(name: String) -> String? {
        var query = item(name)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var found: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess, let data = found as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func write(name: String, value: String?) -> Bool {
        let gone = SecItemDelete(item(name) as CFDictionary)
        guard let value = value, !value.isEmpty, let data = value.data(using: .utf8) else {
            return gone == errSecSuccess || gone == errSecItemNotFound
        }
        var add = item(name)
        add[kSecValueData as String] = data
        // Readable while the phone has been unlocked since it started, on this iPhone only: never in a backup.
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(add as CFDictionary, nil) == errSecSuccess
    }
}
