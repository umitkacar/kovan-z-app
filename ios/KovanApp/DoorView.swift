import KovanKit
import LocalAuthentication
import SwiftUI

/// What a person sees while the door is closed: the queen sleeps, and one button wakes her.
struct DoorView: View {
    let isAsking: Bool
    /// The queen alone, for the app switcher. She lies where she lies in the door, so nothing jumps when it closes.
    var isCover = false
    /// The phone keeps its pairings back: words, and no button.
    var isLate = false
    /// The way in of this phone: "faceid", "touchid" or "lock.open".
    var sign = Owner.sign
    let open: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            Spacer(minLength: 24)
            ZStack {
                Image(systemName: "hexagon.fill")
                    .resizable()
                    .aspectRatio(contentMode: .fit)
                    .foregroundStyle(Theme.cellFill.gradient)
                    .shadow(color: Theme.accent.opacity(0.35), radius: 40)
                Image(systemName: "hexagon")
                    .resizable()
                    .aspectRatio(contentMode: .fit)
                    .fontWeight(.ultraLight)
                    .foregroundStyle(Theme.cellStroke)
                BeeCharacterView(character: .queenAsleep)
                    .padding(28)
            }
            .frame(maxWidth: 300, maxHeight: 300)
            .accessibilityHidden(true)
            VStack(spacing: 10) {
                (isLate ? Text("One moment") : Text("The hive is closed"))
                    .font(.system(.title, design: .rounded).weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                    .accessibilityAddTraits(.isHeader)
                (isLate ? Text("The phone does not give out its pairing yet. Hive-Z asks again each second.")
                    : Text("Your agents go on working. Open it to see them and to write."))
                    .font(.body)
                    .foregroundStyle(Theme.textSecondary)
            }
            .multilineTextAlignment(.center)
            .padding(.top, 28)
            .opacity(isCover && !isLate ? 0 : 1)
            .accessibilityHidden(isCover && !isLate)
            Spacer(minLength: 24)
            Button(action: open) { Label("Open the hive", systemImage: sign) }
                .buttonStyle(HoneyButtonStyle())
                .disabled(isAsking || isCover)
                .opacity(isCover ? 0 : 1)
                .accessibilityHidden(isCover)
        }
        .padding(.horizontal, 28)
        .padding(.bottom, 24)
        .frame(maxWidth: 520)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Theme.background.ignoresSafeArea())
    }
}

/// Asks the phone whether its owner is there: Face ID or Touch ID, else its passcode.
enum Owner {
    /// The switch: whether KOVAN asks when it opens.
    static let asks = "door.asks"

    static var sign: String {
        let context = LAContext()
        _ = context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil)
        switch context.biometryType {
        case .faceID: return "faceid"
        case .touchID: return "touchid"
        default: return "lock.open"
        }
    }

    /// Without a passcode there is nobody to ask. The door lets such a phone in; what needs the owner's yes does not take it for one.
    static var hasPasscode: Bool {
        var problem: NSError?
        return LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: &problem) || problem?.domain != LAErrorDomain || problem?.code != LAError.Code.passcodeNotSet.rawValue
    }

    static func isThere(for reason: String = String(localized: "Hive-Z opens only for you.")) async -> Bool {
        let context = LAContext()
        var problem: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &problem) else {
            // A phone without a passcode has no owner to ask: it is as open as its owner left it. Whatever else keeps the
            // phone from asking is no yes; the door stays closed and the person can ask again.
            return problem?.domain == LAErrorDomain && problem?.code == LAError.Code.passcodeNotSet.rawValue
        }
        return (try? await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)) ?? false
    }
}
