import SwiftUI

/// Music and sounds. A touch chooses, and the person hears the choice at once; there is nothing to save.
struct SoundPage: View {
    @AppStorage(Sounds.haveSong) private var hasMusic = true
    @AppStorage(Song.key) private var song = Song.first
    @AppStorage(Sounds.areOn) private var calls = true
    @AppStorage(Sounds.haveTouches) private var touches = true
    @AppStorage(SoundSet.key) private var set = SoundSet.wings
    @State private var heard: Song?
    @State private var listening: Task<Void, Never>?

    var body: some View {
        Form {
            Section {
                Toggle("Music when the app opens", isOn: $hasMusic)
                    .onChange(of: hasMusic) { _, on in if on { hear(song) } else { stop() } }
                if hasMusic {
                    ForEach(Song.allCases) { piece in
                        Choice(title: piece.title, note: piece.pace, isChosen: piece == song, isHeard: piece == heard) {
                            if piece == heard { return stop() }
                            song = piece
                            hear(piece)
                        }
                    }
                }
            } header: { Quiet {
                Text("Music")
            } } footer: { Quiet {
                Text("Touch a piece to hear it. The one with the mark plays once when the app opens.")
            } }
            .waxRows()
            Section {
                Toggle("The hive calls when an agent needs you", isOn: $calls)
                    .onChange(of: calls) { _, on in if on { Sounds.shared.play(.calls) } }
                Toggle("Tap sounds", isOn: $touches)
                    .onChange(of: touches) { Sounds.shared.touch() }
                if calls || touches {
                    ForEach(SoundSet.allCases) { one in
                        Choice(title: one.title, note: nil, isChosen: one == set, isHeard: false) {
                            stop()
                            set = one
                            Sounds.shared.hear(one)
                        }
                    }
                }
            } header: { Quiet {
                Text("Sounds")
            } } footer: { Quiet {
                Text("Every set says the same with another instrument. The silent switch of the phone counts.")
            } }
            .waxRows()
            Section {
                NavigationLink { VoicesView() } label: { Text("What the bees say") }
            }
            .waxRows()
        }
        .hiveGround()
        .navigationTitle(String(localized: "Music and sounds"))
        .modifier(WholeTitle())
        .onDisappear(perform: stop)
    }

    private func hear(_ piece: Song) {
        listening?.cancel()
        heard = piece
        listening = Task {
            let length = await Sounds.shared.hear(piece)
            try? await Task.sleep(for: .seconds(length))
            if !Task.isCancelled { heard = nil }
        }
    }

    private func stop() {
        listening?.cancel()
        heard = nil
        Sounds.shared.endSong()
    }
}

/// One of several: a cell of the comb, the name, and the mark on the chosen one.
private struct Choice: View {
    let title: String
    let note: String?
    let isChosen: Bool
    let isHeard: Bool
    let choose: () -> Void
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        Button(action: choose) {
            Group {
                if textSize.isAccessibilitySize {
                    // Side by side, the largest letters broke the words in the middle.
                    VStack(alignment: .leading, spacing: 8) {
                        HStack { cell; Spacer(); mark }
                        VStack(alignment: .leading, spacing: 2) { words }
                    }
                } else {
                    HStack(spacing: 14) {
                        cell
                        HStack(spacing: 8) { words }
                        mark
                    }
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isChosen ? [.isButton, .isSelected] : .isButton)
    }

    private var cell: some View {
        Image(systemName: isHeard ? "speaker.wave.2.fill" : "music.note")
            .font(.subheadline.weight(.semibold))
            .symbolEffect(.variableColor.iterative, isActive: isHeard)
            .foregroundStyle(isChosen ? Theme.accent : Theme.textSecondary)
            .frame(width: 38, height: 42)
            .background(Theme.cellLight, in: Hexagon())
            .overlay(Hexagon().stroke(isChosen ? Theme.accent : Theme.cellStroke, lineWidth: isChosen ? 2 : 1))
            .accessibilityHidden(true)
    }

    @ViewBuilder private var words: some View {
        Text(verbatim: title)
            .font(.system(.body, design: .rounded).weight(isChosen ? .semibold : .regular))
            .foregroundStyle(Theme.textPrimary)
            .frame(maxWidth: .infinity, alignment: .leading)
        if let note {
            Text(verbatim: note).font(.subheadline).foregroundStyle(Theme.textSecondary)
        }
    }

    private var mark: some View {
        Image(systemName: "checkmark")
            .font(.body.weight(.semibold))
            .foregroundStyle(Theme.accent)
            .opacity(isChosen ? 1 : 0)
            .accessibilityHidden(true)
    }
}
