// GET a URL with Apple's URLSession, as the iPhone app does: no CA trust; the leaf certificate's SHA-256 (DER, hex)
// must equal the pinned value. Prints the HTTP status, or -1 when TLS or the pin fails.
import CryptoKit
import Foundation

let url = URL(string: CommandLine.arguments[1])!
let pinned = CommandLine.arguments[2]

final class Pin: NSObject, URLSessionDelegate {
    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        guard let trust = challenge.protectionSpace.serverTrust,
              let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate], let leaf = chain.first else {
            return completionHandler(.cancelAuthenticationChallenge, nil)
        }
        let hex = SHA256.hash(data: SecCertificateCopyData(leaf) as Data).map { String(format: "%02x", $0) }.joined()
        hex == pinned ? completionHandler(.useCredential, URLCredential(trust: trust))
                      : completionHandler(.cancelAuthenticationChallenge, nil)
    }
}

let done = DispatchSemaphore(value: 0)
var status = -1
let session = URLSession(configuration: .ephemeral, delegate: Pin(), delegateQueue: nil)
session.dataTask(with: url) { _, response, error in
    status = (response as? HTTPURLResponse)?.statusCode ?? -1
    if let error { FileHandle.standardError.write("\(error.localizedDescription)\n".data(using: .utf8)!) }
    done.signal()
}.resume()
_ = done.wait(timeout: .now() + 20)
print(status)
