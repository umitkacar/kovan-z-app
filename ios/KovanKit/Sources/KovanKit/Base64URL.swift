import Foundation

/// Bytes as the computer writes them: letters, digits, "-" and "_", with nothing behind them.
enum Base64URL {
    static func written(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    static func read(_ text: String) -> Data? {
        let even = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        return Data(base64Encoded: even + String(repeating: "=", count: (4 - even.count % 4) % 4))
    }
}
