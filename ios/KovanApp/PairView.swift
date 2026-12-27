import AVFoundation
import KovanKit
import SwiftUI
import VisionKit

struct PairView: View {
    @EnvironmentObject var model: AppModel
    @State private var scanning = false
    @State private var pasted = ""
    /// Kept here: the group leaves the screen while pairing runs, and must come back open.
    @State private var pasteOpen = false
    @FocusState private var typing: Bool
    @State private var error: String?
    /// The code of the last attempt cannot work again. Its card goes, and the reason stays until the person goes on.
    @State private var usedUp = false
    /// A link opens this card under a finger that was somewhere else a moment ago.
    @State private var card = FreshCard()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    header
                    if busy { progress }
                    if model.notice != nil { PairingNotice().waxCard() }
                    if let error {
                        VStack(alignment: .leading, spacing: 4) {
                            Label(error, systemImage: "xmark.octagon").font(.callout).foregroundStyle(Theme.danger)
                            HelpButton(topic: .pairing)
                        }
                        .waxCard()
                    }
                    if !busy {
                        if model.pendingLink != nil { opened } else { invite }
                    }
                    if textSize.isAccessibilitySize, !busy, model.pendingLink == nil { scan.padding(.horizontal, -20) }
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 32)
                .readableColumn()
                .animation(reduceMotion ? nil : Theme.arrive, value: busy)
                .animation(reduceMotion ? nil : Theme.arrive, value: model.confirmCode)
            }
            .scrollDismissesKeyboard(.interactively)
            .safeAreaInset(edge: .bottom) {
                // The main action is always in reach; it steps aside for the keyboard.
                // Such letters make it a lid over two thirds of the page: there it comes last on the page itself.
                if !busy, model.pendingLink == nil, !typing, !textSize.isAccessibilitySize { scan }
            }
            .background(Theme.background.ignoresSafeArea())
            .navigationTitle(String(localized: "Pair with your computer"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                // Whoever came here for one more computer has a hive to go back to.
                if model.pairsAnother, model.pendingLink == nil, !busy {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel") { model.pairsAnother = false } }
                }
            }
            .sensoryFeedback(.impact, trigger: model.confirmCode) { _, code in code != nil }
            .onChange(of: model.pendingLink) { _, link in
                // An older failure says nothing about a newly opened link.
                if link != nil { (error, usedUp) = (nil, false) }
            }
            .sheet(isPresented: $scanning) {
                ScanSheet { text in
                    scanning = false
                    ask(text)
                } paste: {
                    (scanning, pasteOpen) = (false, true)
                }
            }
        }
    }

    /// The whole welcome only when nothing waits for the person. A number to compare or a link to answer
    /// comes first: its buttons must be on a small screen without scrolling.
    @ViewBuilder private var header: some View {
        if !busy, model.pendingLink == nil {
            WelcomeHeader(paused: scanning)
        } else if !textSize.isAccessibilitySize {
            WelcomeHive().frame(height: 130)
        }
    }

    /// Nothing running: how to pair, and the two ways to give the code.
    @ViewBuilder private var invite: some View {
        PairSteps()
        if !ScannerView.available {
            // Two texts and not one with a choice in it: the tool that collects them sees only the first of those.
            Group {
                if ScannerView.isSwitchedOff {
                    Text("The camera is off for this app in the settings of the phone. Turn it on there, or paste the text of the code.")
                } else {
                    Text("The camera scanner is not available on this device.")
                }
            }
            .font(.footnote).foregroundStyle(Theme.textSecondary)
            if ScannerView.isSwitchedOff, let place = URL(string: UIApplication.openSettingsURLString) {
                Link(destination: place) { Text("Open the settings").fingertip() }.foregroundStyle(Theme.color(.honey))
            }
        }
        DisclosureGroup("Or paste the code text", isExpanded: $pasteOpen) {
            VStack(spacing: 12) {
                TextField(text: $pasted, axis: .vertical) { Text(verbatim: "kovan://pair?v=1&…") }
                    .font(.footnote.monospaced())
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .focused($typing)
                    .accessibilityLabel(Text("The code text"))
                    .padding(12)
                    .background(Theme.background, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                Button("Pair") { ask(pasted) }
                    .buttonStyle(HoneyButtonStyle())
                    .disabled(pasted.isEmpty)
            }
            .padding(.top, 12)
        }
        .font(.callout)
        .foregroundStyle(Theme.textPrimary)
        .waxCard()
    }

    private var scan: some View {
        VStack(spacing: 0) {
            Button {
                scanning = true
            } label: {
                Label("Scan pairing code", systemImage: "qrcode.viewfinder")
            }
            .buttonStyle(HoneyButtonStyle())
            .disabled(!ScannerView.available)
            // Whoever has no computer here is not left standing in front of a closed door.
            if model.pairing == nil {
                Button { model.startSample() } label: {
                    Text("Look around without a computer")
                        .font(.callout.weight(.semibold))
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .foregroundStyle(Theme.color(.honey))
            }
        }
        .padding(.horizontal, 20)
        .readableColumn()
        .padding(.top, 10)
        .padding(.bottom, model.pairing == nil ? 0 : 10)
        .background(Theme.background.ignoresSafeArea())   // the page behind it showed through its words
    }

    /// A code by any way, scanned, pasted or opened by another app: the person sees whose it is and decides. A code from a
    /// stranger leads to a stranger's computer, and only this card tells.
    @ViewBuilder private var opened: some View {
        VStack(alignment: .leading, spacing: 12) {
            if usedUp {
                Text("The phone stays paired with the computer from before.").fixedSize(horizontal: false, vertical: true)
                Button { (model.pendingLink, usedUp) = (nil, false) } label: { Text("Dismiss").fingertip() }
            } else if let link = model.pendingLink, let offer = try? PairingOffer.parse(link) {
                Text("Pair with \(clean(offer.name ?? offer.host))?").font(.title3.bold())
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: offer.address)
                    // Sixteen signs in fours: they are held against the window of the computer, and break only between the fours.
                    Text("certificate \(Fingerprint.beginning(offer.fp)) …", comment: "The start of the fingerprint of the computer's certificate")
                }
                .font(.footnote.monospaced()).foregroundStyle(Theme.textSecondary)
                let arrival = model.computers.arrival(of: offer)
                arrivalText(arrival)?.font(.footnote).foregroundStyle(arrival == .new || arrival == .known ? Theme.textSecondary : Theme.warning)
                    .fixedSize(horizontal: false, vertical: true)
                if arrival != .noRoom { Button("Pair") { if card.takes() { start(link) } }.buttonStyle(HoneyButtonStyle()) }
                Button(role: .cancel) {
                    model.cancelPairing()
                    model.pendingLink = nil
                } label: { Text("Cancel").frame(maxWidth: .infinity).fingertip() }
            } else {
                Text("The opened link is not a pairing code of your computer.").foregroundStyle(Theme.danger)
                Button { model.pendingLink = nil } label: { Text("Dismiss").fingertip() }
            }
        }
        .foregroundStyle(Theme.textPrimary)
        .waxCard()
        .onAppear { card.comes() }
        .onChange(of: model.pendingLink) { card.comes() }
    }

    /// What this code would do to the computers that are here already.
    private func arrivalText(_ arrival: Computers.Arrival) -> Text? {
        switch arrival {
        case .first: nil
        case .new: Text("This is a new computer. The others stay paired.")
        case .known: Text("This computer is paired already. Its pairing is made anew, and what you have not sent stays.")
        case .newOfKnownName: Text("A computer of this name shows another certificate. If you have set it up again, pair it anew; the old entry stays until you take it off.")
        case .noRoom: Text("Eight computers are the most. Take one off first.")
        }
    }

    private var progress: some View {
        VStack(spacing: 14) {
            if let code = model.confirmCode {
                ConfirmCode(code: code)
                ProgressView()
            } else if model.waitingForNetwork {
                ProgressView("Allow local network access, then pairing continues")
                Text("If iOS asks to find devices on your local network, tap Allow. Hive-Z keeps trying for up to a minute.")
                    .font(.footnote).foregroundStyle(Theme.textSecondary)
            } else {
                ProgressView("Pairing…")
            }
            Button(role: .cancel) { model.cancelPairing() } label: { Text("Cancel").fingertip() }
        }
        .frame(maxWidth: .infinity)
        .multilineTextAlignment(.center)
        .foregroundStyle(Theme.textPrimary)
        .waxCard()
    }

    var busy: Bool { model.pairingInProgress }

    /// Shows whose code it is. What is no pairing code says so at once.
    func ask(_ text: String) {
        do {
            _ = try PairingOffer.parse(text)
            (error, typing) = (nil, false)
            model.pendingLink = text
        } catch {
            self.error = Self.message(for: error, codeWasShown: false)
        }
    }

    func start(_ text: String) {
        error = nil
        model.startPairing(text) { failure in
            guard let failure else { return }
            error = Self.message(for: failure, codeWasShown: model.codeWasShown)
            guard model.codeWasShown || failure as? KovanError == .pairingRefused else { return } // another try may work
            // Back to the scanner. A phone that is paired already leaves this page with its link, so there it is asked first.
            if model.pairing == nil { model.pendingLink = nil } else { usedUp = true }
        }
    }

    static func message(for error: Error, codeWasShown: Bool) -> String {
        let what = message(for: error)
        guard codeWasShown else { return what }
        return what + "\n\n" + String(localized: "If you said yes on the computer, this phone may be on its list all the same. Look there with: kovan-app devices", comment: "After a pairing that failed when the six digits were on the screen already")
    }

    private static func message(for error: Error) -> String {
        switch error {
        case let e as PairingOffer.Invalid:
            return String(localized: "This is not a pairing code (\(e)).")
        case KovanError.pairingRefused:
            return String(localized: "Not paired: the computer said no, the code expired, or another phone used it. Run the pair command again.")
        case KovanError.networkRefused:
            return String(localized: "Still no local network access. In the phone's Settings, open Privacy & Security, Local Network, and turn this app on. Check that the phone is on the computer's network, then try again.")
        case KovanError.unreachable:
            return String(localized: "The computer did not answer, or it is not the one from this code. Check that the server window is open and that both are on the same network. Then run the pair command again and scan the new code.")
        case KovanError.badReply(let what):
            return String(localized: "Pairing failed: \(what).")
        default:
            return String(localized: "Pairing failed: \(error)")
        }
    }
}

/// The camera, or the words that it did not open: a dark page says nothing, and there is another way to give the code.
private struct ScanSheet: View {
    let found: (String) -> Void
    let paste: () -> Void
    @Environment(\.openURL) private var openURL
    @State private var attempt = 0
    @State private var hasFailed = false

    var body: some View {
        if hasFailed {
            // In the largest letters it is higher than a small glass.
            ViewThatFits(in: .vertical) {
                words
                ScrollView { words }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Theme.background.ignoresSafeArea())
        } else {
            ScannerView(found: found, failed: { hasFailed = true }).id(attempt).ignoresSafeArea()
        }
    }

    private var words: some View {
        VStack(spacing: 16) {
            Image(systemName: "camera.fill").font(.largeTitle).foregroundStyle(Theme.textSecondary).accessibilityHidden(true)
            // Whoever has said No to iOS gets no picture by trying again.
            if ScannerView.isSwitchedOff, let place = URL(string: UIApplication.openSettingsURLString) {
                Text("The camera is off for this app in the settings of the phone. Turn it on there, or paste the text of the code.").font(.body).foregroundStyle(Theme.textPrimary)
                Button("Open the settings") { openURL(place) }.buttonStyle(HoneyButtonStyle())
            } else {
                Text("The camera did not open. Try again, or paste the text of the code.").font(.body).foregroundStyle(Theme.textPrimary)
                Button("Try again") { (attempt, hasFailed) = (attempt + 1, false) }.buttonStyle(HoneyButtonStyle())
            }
            Button(action: paste) { Text("Paste the code text").fingertip() }.foregroundStyle(Theme.color(.honey))
        }
        .multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
        .padding(28)
    }
}

/// Camera QR scanner (VisionKit). Calls back once with the first QR payload.
struct ScannerView: UIViewControllerRepresentable {
    let found: (String) -> Void
    /// Another app holds the camera, the owner of the phone has switched it off, or it does not come: once at most.
    let failed: () -> Void
    /// So long a camera may take to begin.
    static let patience = Duration.seconds(6)

    static var isSwitchedOff: Bool { [.denied, .restricted].contains(AVCaptureDevice.authorizationStatus(for: .video)) }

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
        let coordinator = context.coordinator
        vc.delegate = coordinator
        try? vc.startScanning()
        // It says by itself when it breaks off, and nothing when it never began.
        coordinator.watch = Task { [weak vc, weak coordinator] in
            // Nothing scans before the person has answered whether this app may use the camera, and that may take as long as it takes.
            while AVCaptureDevice.authorizationStatus(for: .video) == .notDetermined {
                try? await Task.sleep(for: .milliseconds(300))
                if Task.isCancelled { return }
            }
            guard let vc, !vc.isScanning else { return }
            do { try vc.startScanning() } catch { coordinator?.fail(); return }
            try? await Task.sleep(for: Self.patience)
            if !Task.isCancelled, !vc.isScanning { coordinator?.fail() }
        }
        return vc
    }

    func updateUIViewController(_ vc: DataScannerViewController, context: Context) {}

    static func dismantleUIViewController(_ vc: DataScannerViewController, coordinator: Coordinator) {
        coordinator.watch?.cancel()
        vc.stopScanning()
    }

    func makeCoordinator() -> Coordinator { Coordinator(found: found, failed: failed) }

    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        let found: (String) -> Void
        let failed: () -> Void
        var done = false
        var watch: Task<Void, Never>?

        init(found: @escaping (String) -> Void, failed: @escaping () -> Void) { (self.found, self.failed) = (found, failed) }

        func fail() {
            guard !done else { return }
            done = true
            failed()
        }

        func dataScanner(_ dataScanner: DataScannerViewController, becameUnavailableWithError error: DataScannerViewController.ScanningUnavailable) { fail() }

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

/// What did not go well when a computer was taken off this phone, and the way to try it once more.
struct PairingNotice: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        if let notice = model.notice {
            VStack(alignment: .leading, spacing: 4) {
                Label(notice, systemImage: "exclamationmark.triangle").font(.callout).foregroundStyle(Theme.warning)
                if !model.unremoved.isEmpty { Button { model.removeAgain() } label: { Text("Try again").fingertip() }.foregroundStyle(Theme.color(.honey)) }
            }
        }
    }
}
