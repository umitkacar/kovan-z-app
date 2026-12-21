import KovanKit
import SwiftUI
import VisionKit

struct PairView: View {
    @EnvironmentObject var model: AppModel
    @State private var scanning = false
    @State private var pasted = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text("On the Mac, run `kovan-app pair` and scan the code it shows, here or with the iPhone camera. The phone then trusts only that Mac's certificate.")
                        .font(.callout)
                    if let link = model.pendingLink, let offer = try? PairingOffer.parse(link) {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("Pair with \(clean(offer.name ?? offer.host))?").font(.headline)
                            Text(verbatim: "\(offer.address) · certificate \(offer.fp.prefix(12))…").font(.caption.monospaced())
                            HStack {
                                Button("Pair") { Task { await pair(link) } }.buttonStyle(.borderedProminent)
                                Button("Cancel", role: .cancel) { model.pendingLink = nil }
                            }
                        }
                    } else if model.pendingLink != nil {
                        Text("The opened link is not a KOVAN pairing code.").foregroundStyle(.red)
                        Button("Dismiss") { model.pendingLink = nil }
                    }
                    if model.pairing != nil {
                        Text("Pairing again replaces the current pairing on this phone.").font(.caption).foregroundStyle(.secondary)
                    }
                    if let notice = model.notice {
                        Text(notice).font(.callout).foregroundStyle(.orange)
                    }
                }
                Section {
                    Button {
                        scanning = true
                    } label: {
                        Label("Scan pairing code", systemImage: "qrcode.viewfinder")
                    }
                    .disabled(busy || !ScannerView.available)
                    if !ScannerView.available {
                        Text("The camera scanner is not available on this device.").font(.caption).foregroundStyle(.secondary)
                    }
                }
                Section("Or paste the code text") {
                    TextField("kovan://pair?v=1&…", text: $pasted, axis: .vertical)
                        .font(.caption.monospaced())
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    Button("Pair") { Task { await pair(pasted) } }
                        .disabled(busy || pasted.isEmpty)
                }
                if busy {
                    Section {
                        if let code = model.confirmCode {
                            VStack(spacing: 10) {
                                Text("Confirm on your Mac").font(.headline)
                                Text(code)
                                    .font(.system(size: 44, weight: .semibold, design: .monospaced))
                                    .accessibilityLabel("Confirmation code \(code.map { String($0) }.joined(separator: " "))")
                                Text("Answer y on the Mac only if it shows this same number.")
                                    .font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
                                ProgressView()
                            }
                            .frame(maxWidth: .infinity)
                        } else {
                            ProgressView("Pairing…")
                        }
                    }
                }
                if let error {
                    Section { Text(error).foregroundStyle(.red) }
                }
            }
            .navigationTitle("Pair with KOVAN")
            .sheet(isPresented: $scanning) {
                ScannerView { text in
                    scanning = false
                    Task { await pair(text) }
                }
                .ignoresSafeArea()
            }
        }
    }

    func pair(_ text: String) async {
        busy = true
        error = nil
        defer { busy = false }
        do {
            try await model.pair(with: text)
            model.pendingLink = nil
        } catch let e as PairingOffer.Invalid {
            error = "This is not a KOVAN pairing code (\(e))."
        } catch KovanError.pairingRefused {
            error = "Not paired: the Mac said no, the code expired, or another phone used it. Run `kovan-app pair` again."
        } catch KovanError.unreachable(let why) {
            error = "Could not reach the Mac, or its certificate did not match the code. \(why)"
        } catch {
            self.error = "Pairing failed: \(error)"
        }
    }
}

/// Camera QR scanner (VisionKit). Calls back once with the first QR payload.
struct ScannerView: UIViewControllerRepresentable {
    let found: (String) -> Void

    @MainActor static var available: Bool {
        DataScannerViewController.isSupported && DataScannerViewController.isAvailable
    }

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let vc = DataScannerViewController(
            recognizedDataTypes: [.barcode(symbologies: [.qr])],
            qualityLevel: .balanced,
            recognizesMultipleItems: false,
            isHighFrameRateTrackingEnabled: false,
            isHighlightingEnabled: true
        )
        vc.delegate = context.coordinator
        try? vc.startScanning()
        return vc
    }

    func updateUIViewController(_ vc: DataScannerViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(found: found) }

    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        let found: (String) -> Void
        var done = false

        init(found: @escaping (String) -> Void) { self.found = found }

        func dataScanner(_ scanner: DataScannerViewController, didAdd items: [RecognizedItem], allItems: [RecognizedItem]) {
            guard !done else { return }
            for item in items {
                if case .barcode(let code) = item, let text = code.payloadStringValue {
                    done = true
                    scanner.stopScanning()
                    found(text)
                    return
                }
            }
        }
    }
}
