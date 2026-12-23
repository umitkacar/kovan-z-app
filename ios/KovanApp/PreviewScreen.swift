import KovanKit
import SwiftUI

/// What the preview shows, without where it comes from: who the agent is, how she is, and her last lines.
struct PreviewScreen: View {
    struct Agent {
        let name: String
        var look: PaneLook?
        /// Her own bee, when the pane is in the last reading.
        var kind: WorkerKind?
        var task = ""
    }

    let agent: Agent
    let preview: PanePreview?
    let problem: String?
    let updated: Date?

    /// The person reads the newest lines. Scrolling up stops the view from following until they come back.
    @State private var following = true

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                // Lazy, so the marker below the last line knows whether it is on the screen.
                LazyVStack(alignment: .leading, spacing: 14) {
                    AgentHeader(agent: agent, updated: updated, still: problem != nil)
                    if let problem { ProblemNote(text: problem) }
                    terminal
                    Color.clear.frame(height: 1).id("end")
                        .onAppear { following = true }
                        .onDisappear { following = false }
                }
                .padding(16)
            }
            .defaultScrollAnchor(.bottom)
            .onChange(of: preview?.lines) { _, _ in
                if following { proxy.scrollTo("end", anchor: .bottom) }
            }
            .overlay(alignment: .bottom) {
                if !following, preview != nil {
                    Button {
                        withAnimation(.spring(response: 0.45, dampingFraction: 0.78)) { proxy.scrollTo("end", anchor: .bottom) }
                    } label: {
                        Label("Latest", systemImage: "arrow.down")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(Theme.background)
                            .padding(.horizontal, 16)
                            .frame(minHeight: 44)
                            .background(Theme.textPrimary, in: Capsule())
                            .shadow(color: .black.opacity(0.25), radius: 10, y: 4)
                    }
                    .buttonStyle(.plain)
                    .padding(.bottom, 12)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
            }
            .animation(.spring(response: 0.45, dampingFraction: 0.78), value: following)
        }
        .background(Theme.background.ignoresSafeArea())
    }

    @ViewBuilder private var terminal: some View {
        if let preview {
            TerminalCard(lines: preview.lines.map { clean($0) }, truncated: preview.truncated)
        } else if problem == nil {
            ProgressView("Reading the pane")
                .foregroundStyle(Theme.textSecondary)
                .frame(maxWidth: .infinity, minHeight: 160)
        }
    }
}

/// Her cell, her name, her state and what she works on.
struct AgentHeader: View {
    let agent: PreviewScreen.Agent
    let updated: Date?
    /// The reading is old: she does not move.
    var still = false

    private var tone: Color { Theme.color(agent.look?.tone ?? .gray) }

    var body: some View {
        HStack(alignment: .center, spacing: 14) {
            ZStack {
                Hexagon().fill(tone.opacity(0.16))
                Hexagon().stroke(tone, lineWidth: 2)
            }
            .frame(width: 84, height: 97)
            .overlay {
                if let character = agent.look?.character {
                    // Her own worker, the same one as in the hive. She is a little larger than her cell.
                    BeeCharacterView(character: character, kind: agent.kind ?? WorkerKind(for: agent.name), still: still)
                        .frame(width: 94, height: 94)
                } else {
                    Image(systemName: "minus").font(.system(size: 21, weight: .bold)).foregroundStyle(tone)
                }
            }
            .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 3) {
                Text(agent.name)
                    .font(.system(.title3, design: .rounded).weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                    .lineLimit(2)
                if let look = agent.look {
                    Text(verbatim: Words.state(look.word))
                        .font(.system(.subheadline, design: .rounded).weight(.semibold))
                        .foregroundStyle(tone)
                }
                if !agent.task.isEmpty {
                    Text(agent.task)
                        .font(.subheadline)
                        .foregroundStyle(Theme.textSecondary)
                        .lineLimit(3)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if let updated {
                    Label("Read only · \(updated.momentText(.standard))", systemImage: "eye")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(Theme.textSecondary)
                        .padding(.top, 1)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(16)
        .background(Theme.cellFill, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(Theme.cellStroke.opacity(0.45)))
        .accessibilityElement(children: .combine)
    }
}

extension PaneLook {
    /// The pose that shows this state. Nil: no bee, for a pane that is down or unknown.
    var character: BeeCharacter? {
        switch bee {
        case .busy: return .worker
        case .calling: return .workerCalling
        case .landed: return .workerWithHoney
        case .resting: return .workerResting
        case .none: return nil
        }
    }
}

/// The pane's last lines on dark ink in both themes, as on the Mac.
struct TerminalCard: View {
    let lines: [String]
    let truncated: Bool

    private static let ink = Color(red: 0.055, green: 0.043, blue: 0.027)
    private static let text = Color(red: 0.96, green: 0.92, blue: 0.84)

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 6) {
                ForEach(0..<3, id: \.self) { step in
                    Hexagon().fill(Theme.honeyDots[step]).frame(width: 9, height: 10.4)
                }
                Spacer()
                if truncated {
                    Text("Earlier lines are not shown").font(.caption).foregroundStyle(Self.text.opacity(0.7))
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 11)
            .background(Color.white.opacity(0.05))

            VStack(alignment: .leading, spacing: 1) {
                ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                    Text(line.isEmpty ? " " : line)
                        .font(.system(.footnote, design: .monospaced))
                        .foregroundStyle(Self.text)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .textSelection(.enabled)
            .padding(14)
        }
        .background(Self.ink)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(Theme.cellStroke.opacity(0.5)))
    }
}

/// Why the lines may be old. Not coral: that colour means an agent needs you, and nothing else.
struct ProblemNote: View {
    let text: String

    var body: some View {
        Label(text, systemImage: "exclamationmark.triangle.fill")
            .font(.subheadline.weight(.medium))
            .foregroundStyle(Theme.textPrimary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
            .background(Theme.accent.opacity(0.18), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

private extension Theme {
    static let honeyDots = [Color(red: 1, green: 0.76, blue: 0.28), Color(red: 0.96, green: 0.65, blue: 0.14), Color(red: 0.78, green: 0.45, blue: 0.06)]
}
