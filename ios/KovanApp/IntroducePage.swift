import KovanKit
import SwiftUI

/// One more computer without a QR code: the open one brings the phone there. Says first whom the person trusts with it.
struct IntroducePage: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    @StateObject private var room: IntroductionRoom
    /// As the owner of the open computer calls it, and how the open one is called here.
    let name: String, from: String
    /// The person goes to the new hive, and the list below this page goes too.
    let opened: () -> Void

    init(room: @autoclosure @escaping () -> IntroductionRoom, name: String, from: String, opened: @escaping () -> Void) {
        _room = StateObject(wrappedValue: room())
        (self.name, self.from, self.opened) = (name, from, opened)
    }

    private var there: String { clean(name) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) { content }
                    .foregroundStyle(Theme.textPrimary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .labelStyle(RoomyLabelStyle())
                    .waxCard()
                    .padding(20)
                    .readableColumn()
            }
            .hiveGround()
            .navigationTitle(String(localized: "Add a computer"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { if !room.phase.isBusy { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } } }
        }
        .interactiveDismissDisabled(room.phase.isBusy)
        .onDisappear { room.close() }
    }

    @ViewBuilder private var content: some View {
        switch room.phase {
        case .idle:
            way
            Text("You trust \(there) because \(from) says that it is \(there). If you are not sure of \(from), scan the code at \(there) instead.", comment: "Three names of computers: the new one, the open one")
                .font(.callout).fixedSize(horizontal: false, vertical: true)
            add
        case .asksOwner: waits(Text("Waiting for you…"))
        case .calls: waits(Text("\(from) calls \(there)…", comment: "One computer calls another one"))
        case .pairs: waits(Text("Pairing…"))
        case .sameName:
            Label { Text("A computer of this name shows another certificate. If you have set it up again, pair it anew; the old entry stays until you take it off.").fixedSize(horizontal: false, vertical: true) }
                icon: { Image(systemName: "exclamationmark.triangle.fill") }.foregroundStyle(Theme.warning)
            Button("Pair") { Task { await room.goOn() } }.buttonStyle(HoneyButtonStyle())
        case .done(let pairing): done(pairing)
        case .failed(let failure):
            Label { words(failure).fixedSize(horizontal: false, vertical: true) } icon: { Image(systemName: "xmark.octagon") }.foregroundStyle(Theme.danger)
            if mayHelp(failure) { add }
        }
    }

    private var way: some View {
        // Side by side two names have three letters each, and it is the names that the person has to know.
        let isLarge = textSize.isAccessibilitySize
        return (isLarge ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(spacing: 10))) {
            Text(verbatim: from).lineLimit(isLarge ? nil : 2)
            Image(systemName: isLarge ? "arrow.down" : "arrow.right").foregroundStyle(Theme.color(.honey))
            Text(verbatim: there).lineLimit(isLarge ? nil : 2)
        }
        .font(.system(.title3, design: .rounded).weight(.bold))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text("From \(from) to \(there)", comment: "Two computers"))
    }

    private var add: some View {
        Button { Task { await room.begin(name) } } label: { Label("Add \(there)", systemImage: Owner.sign) }.buttonStyle(HoneyButtonStyle())
    }

    private func waits(_ words: Text) -> some View {
        HStack(spacing: 12) { ProgressView(); words }.frame(maxWidth: .infinity, minHeight: 60)
    }

    @ViewBuilder private func done(_ pairing: Pairing) -> some View {
        Label { Text("\(model.names[pairing.computer] ?? clean(pairing.name)) is on this phone.") } icon: { Image(systemName: "checkmark.circle.fill").foregroundStyle(Theme.color(.honey)) }
            .font(.system(.title3, design: .rounded).weight(.bold))
        VStack(alignment: .leading, spacing: 4) {
            Text(verbatim: Fingerprint.beginning(pairing.computer)).font(.system(.body, design: .monospaced).weight(.semibold)).textSelection(.enabled)
            Text("On that computer, kovan-app devices shows the same signs. That is a help and no proof.").font(.footnote).foregroundStyle(Theme.textSecondary)
        }
        Button("Open its hive") {
            model.open(pairing.computer)
            dismiss()
            opened()
        }
        .buttonStyle(HoneyButtonStyle())
    }

    private func mayHelp(_ failure: IntroductionRoom.Failure) -> Bool {
        switch failure {
        case .known, .noRoom, .not(.itself), .not(.noName), .notAllowed: false
        default: true
        }
    }

    private func words(_ failure: IntroductionRoom.Failure) -> Text {
        switch failure {
        case .noPasscode: Text("Set a passcode for this phone first. Without one it cannot tell that it is you. The code at \(there) can be scanned all the same.")
        case .notYou: Text("The phone did not recognise you. Nothing was asked.")
        case .not(.noName): Text("\(from) does not know \(there) any more.")
        case .not(.noWay): Text("\(from) could not reach \(there) without a question. Look whether SSH works between them without a password.")
        case .not(.noHost): Text("No KOVAN app server answers on \(there), or it is an older one. Start it there, then try again.")
        case .not(.off): Text("Introductions are switched off on \(there). Scan its code instead.")
        case .not(.itself): Text("That is the same computer.")
        case .busy: Text("\(from) is bringing somebody else at the moment. Try again shortly.")
        case .notAllowed: Text("\(from) does not allow this phone to do that.")
        case .noAnswer: Text("\(from) did not answer.")
        case .known: Text("This computer is paired already. Nothing was changed.")
        case .noRoom: Text("Eight computers are the most. Take one off first.")
        case .outOfReach(false): Text("\(there) is ready, but this phone cannot reach it from here. It may stand in another network.")
        case .outOfReach(true): Text("\(there) is ready, but this phone cannot reach it from here. It may stand in another network. If kovan-app devices names this phone there, take it off.")
        case .refused: Text("\(there) did not take the phone: the time was over. Try again.")
        case .notSaved: Text("This phone could not keep the pairing. On \(there), take the phone off again: `kovan-app devices` shows its ID, `kovan-app revoke ID` does it.")
        }
    }
}
