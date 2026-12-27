import KovanKit
import KovanTerminal
import SwiftUI

/// The live terminal of one agent, in the colours of the computer.
struct TerminalScreen: View {
    let agent: AgentID
    /// Nil: she is gone. No terminal is opened and none stays open.
    let reach: AgentReach?
    let source: any AgentSource
    /// False: a shell or another program, and nothing is said of "her" end.
    var isAgent = true
    /// Set when the computer says that this is the terminal of a plain shell.
    var isShell = Binding.constant(false)
    /// The computer knows no live terminal: whoever shows this screen may have something older to show.
    var isTooOld: () -> Void = {}
    /// Another agent may be in her place by now. True: the page has turned to that one.
    var opensAnother: () -> Bool = { false }

    @EnvironmentObject private var model: AppModel
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.verticalSizeClass) private var height
    @Environment(\.isBesideTheHive) private var isBesideTheHive
    @AppStorage("terminal.letters") private var letters = 12.0
    @State private var live: LiveTerminal?
    @State private var address: WebAddress?
    /// The last reading did not have her, and nobody else said that she ended.
    @State private var wasMissing = false

    var body: some View {
        VStack(spacing: 0) {
            if let live {
                TerminalCanvas(live, letters: $letters, showsAllColumns: isOnItsSide,
                               name: String(localized: "The picture of the terminal"),
                               copyTitle: String(localized: "Copy", comment: "Button over marked text in the terminal"),
                               openAddress: { address = $0 }, ink: Ink.text, paper: Ink.paper, cursor: Ink.cursor)
                    // Who was away for one reading has a new line, and a canvas of the old one would never open it.
                    .id(ObjectIdentifier(live))
                    // The first letter does not touch the edge of the glass.
                    .padding(.horizontal, isOnItsSide ? 0 : 8)
                    .padding(.top, 4)
                    .overlay(alignment: .bottomTrailing) {
                        if live.canFit, reach?.canType == true, live.phase == .live { FitButton(live: live) }
                    }
                    .overlay(alignment: .top) {
                        TerminalNotice(live: live, isAgent: isAgent) { if !opensAnother() { live.again() } }
                    }
                if let reach { foot(live, reach) }
            } else {
                Ink.paper
            }
        }
        .background(Ink.paper)
        .opens($address)
        .toolbar(isBesideTheHive ? .automatic : .hidden, for: .tabBar)
        .onChange(of: reach, initial: true) { _, now in take(now) }
        .onChange(of: live?.isShell) { _, now in if now == true { isShell.wrappedValue = true } }
        .onChange(of: live?.phase) { _, phase in if phase == .ended(.refused(.oldCore)) { isTooOld() } }
        .onChange(of: scenePhase) { _, phase in live?.show(phase == .active) }
        .onChange(of: model.readingAsked) { _, asked in live?.computerAnswered(asked: asked) }
        .onAppear { Turning.allow(true) }
        .onDisappear {
            Turning.allow(false)
            live?.close()
            live = nil
        }
    }

    @ViewBuilder private func foot(_ live: LiveTerminal, _ reach: AgentReach) -> some View {
        if reach.canType {
            TerminalKeyBar(live: live)
        } else if !isOnItsSide {
            HStack(spacing: 6) {
                Image(systemName: "eye").imageScale(.small).foregroundStyle(Ink.cursor)
                why(reach.refusal).lineLimit(1).minimumScaleFactor(0.75)
            }
            .font(.footnote)
            .foregroundStyle(Ink.text.opacity(0.8))
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 16)
            .padding(.vertical, 7)
            .background(Ink.bar)
            .accessibilityElement(children: .combine)
        }
    }

    private var isOnItsSide: Bool { height == .compact }

    private func take(_ reach: AgentReach?) {
        guard let reach else {
            wasMissing = live != nil
            live?.close(.agentEnded)
            return
        }
        if live == nil || wasMissing {
            wasMissing = false
            live = LiveTerminal(agent: agent, source: source, isShell: isShell.wrappedValue)
            live?.returned = { [weak model, agent] in model?.wrote(to: agent) }
        }
        live?.takesKeys = reach.canType
    }

    private func why(_ refusal: AgentReach.Refusal?) -> Text {
        switch refusal {
        case .split: Text("Watching only. Her window on the computer has more than one pane.")
        case .managed: Text("Watching only. The owner of this KOVAN allows nobody to type.")
        case .oldPairing: Text("Watching only. To type, pair this phone once more.")
        case .oldCore: Text("Watching only. Typing needs a newer KOVAN on the computer.")
        case .noProcess, .unknown, nil: Text("Watching only")
        }
    }
}

/// A terminal is dark on the computer, and the agents choose their colours for that.
enum Ink {
    static let paper = Color(red: 0.063, green: 0.055, blue: 0.039)
    static let bar = Color(red: 0.13, green: 0.105, blue: 0.065)
    static let key = Color(red: 0.22, green: 0.18, blue: 0.11)
    static let text = Color(red: 1, green: 0.95, blue: 0.85)
    static let cursor = Color(red: 0.96, green: 0.65, blue: 0.14)
}

/// One line over the picture when something is to be said. The picture under it stays.
private struct TerminalNotice: View {
    let live: LiveTerminal
    var isAgent = true
    let again: () -> Void

    var body: some View {
        if let text {
            HStack(spacing: 12) {
                if live.phase == .opening || live.isTryingAgain || live.isWaiting { ProgressView().tint(Ink.cursor) }
                text.font(.footnote.weight(.semibold))
                if live.canOpenAgain, !live.isTryingAgain {
                    Button(action: again) { Text("Open again").fingertip() }
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(Ink.cursor)
                }
                if live.droppedKeys || live.fitRefusal != nil, !live.isWaiting, live.phase == .live {
                    Button("OK") {
                        live.forgetDroppedKeys()
                        live.forgetFitRefusal()
                    }
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(Ink.cursor)
                        .frame(minWidth: 44, minHeight: 44)
                }
            }
            .foregroundStyle(Ink.text)
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(Ink.bar, in: .rect(cornerRadius: 12))
            .padding(8)
            .accessibilityElement(children: .contain)
        }
    }

    private var text: Text? {
        switch live.phase {
        case .opening: return Text("Opening her terminal…")
        case .live:
            if live.isWaiting { return Text("The line broke. Connecting again…") }
            if live.droppedKeys { return Text("The picture was old. Your last keys were not sent.") }
            switch live.fitRefusal {
            case .changed: return Text("Her window was given another size on the computer. That one stays.")
            case .split: return Text("Her window has more than one pane and keeps its size.")
            case .refused, .unseen: return Text("The computer did not change the size of her window.")
            case nil: return nil
            }
        case .ended(.lost): return live.isTryingAgain ? Text("The line broke. Connecting again…") : Text("The line is broken. This is the last picture.")
        case .ended(.agentEnded): return isAgent ? Text("She has ended. This is her last picture.") : Text("This terminal has ended. This is its last picture.")
        case .ended(.paneChanged): return Text("Her window on the computer has changed. Open her again from the hive.")
        case .ended(.revoked): return Text("The computer has taken this phone off its list.")
        case .ended(.refused(.oldCore)): return Text("The live terminal needs a newer KOVAN on the computer.")
        case .ended(.other("late")): return Text("Your key came too late and was not typed.")
        case .ended(.refused), .ended(.other): return Text("The computer has closed this terminal.")
        }
    }
}

/// Her window in the size of the glass, near the thumb. It changes something on the computer, so the first time it says
/// what, and it is never done without the tap.
private struct FitButton: View {
    let live: LiveTerminal
    @AppStorage("terminal.fit.explained") private var isExplained = false
    @State private var asks = false

    var body: some View {
        Button {
            if live.isFitted { live.fitToPhone(false) } else if isExplained { live.fitToPhone(true) } else { asks = true }
        } label: {
            Image(systemName: live.isFitted ? "arrow.up.left.and.arrow.down.right" : "arrow.down.right.and.arrow.up.left")
                .font(.callout.weight(.bold))
                .dynamicTypeSize(...DynamicTypeSize.xxxLarge) // the circle does not grow
                .foregroundStyle(live.isFitted ? Ink.paper : Ink.text)
                .frame(width: 36, height: 36)
                .background((live.isFitted ? Ink.cursor : Ink.key).opacity(0.92), in: .circle)
                .frame(width: 44, height: 44)
                .contentShape(.rect)
        }
        .padding(4)
        .accessibilityLabel(live.isFitted ? Text("Give her window its old size back") : Text("Fit to phone"))
        .whenLeft { asks = false }
        .confirmationDialog("Fit her window to this phone?", isPresented: $asks, titleVisibility: .visible) {
            Button("Fit to phone") {
                isExplained = true
                live.fitToPhone(true)
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Her window on the computer gets narrow too while you look, and gets its old size back when you leave. In her history there, some lines stand twice afterwards.")
        }
    }
}

/// The keys that an answer needs and the ones that the phone's keyboard does not have. All of them are on the glass at
/// once, also without the keyboard: a person who has to push the bar aside first does not know what is there.
private struct TerminalKeyBar: View {
    let live: LiveTerminal
    @Environment(\.verticalSizeClass) private var height
    @State private var typing = false

    var body: some View {
        Grid(horizontalSpacing: 5, verticalSpacing: 5) {
            if height == .compact {
                GridRow { escape; tab; backTab; control; numbers; left; up; down; right; enter; keyboard }
            } else {
                GridRow { escape; numbers; up; enter.gridCellColumns(2) }
                GridRow { tab; backTab; control; left; down; right; keyboard }
            }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(Ink.bar)
        .onAppear { Sounds.shared.prepareKeys() }
        .disabled(live.phase != .live)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in typing = true }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in typing = false }
    }

    private var escape: some View { key(Text("esc"), .escape, says: Text("Escape")) }
    private var tab: some View { key(Text("tab"), .tab, says: Text("Tab")) }
    private var backTab: some View { key(Text("⇧tab"), .backTab, says: Text("Shift and tab")) }
    @ViewBuilder private var numbers: some View {
        key(Text("1"), .character("1"), says: Text("One"))
        key(Text("2"), .character("2"), says: Text("Two"))
        key(Text("3"), .character("3"), says: Text("Three"))
    }
    private var up: some View { arrow("arrow.up", .up, says: Text("Up")) }
    private var down: some View { arrow("arrow.down", .down, says: Text("Down")) }
    private var left: some View { arrow("arrow.left", .left, says: Text("Left")) }
    private var right: some View { arrow("arrow.right", .right, says: Text("Right")) }
    private var enter: some View {
        Button { press(.enter) } label: { Image(systemName: "return").modifier(KeyLook()) }
            .accessibilityLabel(Text("Enter"))
    }

    /// Heard as the phone's own keyboard is heard: with the sounds of the app on, and the silent switch off.
    private func press(_ key: TerminalKey) {
        live.press(key) // first: the key does not wait for the audio of the phone to wake
        Sounds.shared.tap(isEnter: key == .enter)
    }

    private var keyboard: some View {
        Button {
            typing.toggle()
            live.keyboard(typing)
            Sounds.shared.tap()
        } label: {
            Image(systemName: typing ? "keyboard.chevron.compact.down" : "keyboard").modifier(KeyLook(on: typing))
        }
        .accessibilityLabel(typing ? Text("Close the keyboard") : Text("Open the keyboard"))
    }

    private var control: some View {
        Button {
            live.control.tap()
            Sounds.shared.tap()
        } label: {
            Text("ctrl")
                .underline(live.control == .locked)
                .modifier(KeyLook(on: live.control.isDown))
        }
        .accessibilityLabel(Text("Control"))
        .accessibilityValue(live.control == .locked ? Text("locked") : live.control == .once ? Text("for the next key") : Text("off"))
    }

    private func key(_ label: Text, _ key: TerminalKey, says name: Text) -> some View {
        Button { press(key) } label: { label.modifier(KeyLook()) }
            .accessibilityLabel(name)
    }

    private func arrow(_ picture: String, _ key: TerminalKey, says name: Text) -> some View {
        Button { press(key) } label: { Image(systemName: picture).modifier(KeyLook()) }
            .buttonRepeatBehavior(.enabled)
            .accessibilityLabel(name)
    }
}

private struct KeyLook: ViewModifier {
    var on = false

    func body(content: Content) -> some View {
        content
            .font(.system(.callout, design: .monospaced).weight(.medium))
            // The bar has a fixed number of places: very large letters would push keys off the glass.
            .dynamicTypeSize(...DynamicTypeSize.xLarge)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .foregroundStyle(on ? Ink.paper : Ink.text)
            .padding(.horizontal, 3)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(on ? Ink.cursor : Ink.key, in: .rect(cornerRadius: 9))
            .contentShape(.rect)
    }
}
