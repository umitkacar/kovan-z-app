import KovanKit
import SwiftUI

/// A glass with room for two: the hive stays at the left, and the agent who was opened has the rest. It is the width that
/// decides and not the device: an iPad that shares its glass with another app gets the pages of the phone.
struct HiveTab: View {
    @Environment(\.horizontalSizeClass) private var width
    @Environment(\.verticalSizeClass) private var height
    @State private var target: HiveTarget?
    @EnvironmentObject private var model: AppModel

    /// A large phone on its side is wide too, but low: there the terminal needs every row.
    private var isWide: Bool { width == .regular && height == .regular }

    var body: some View {
        pages.onChange(of: model.arrival, initial: true) { _, now in
            guard let now, now.computer == model.computer else { return }
            (target, model.arrival) = (now, nil)
        }
        .onChange(of: target) { _, now in model.stands(at: now) }
    }

    @ViewBuilder private var pages: some View {
        if isWide {
            NavigationSplitView(columnVisibility: .constant(.all)) {
                SessionsView(target: $target, isBeside: true)
                    .navigationSplitViewColumnWidth(min: 340, ideal: 390, max: 430)
                    .toolbar(removing: .sidebarToggle)
            } detail: {
                NavigationStack {
                    if let target {
                        AgentPage(target: target, close: { self.target = nil }).id(target)
                    } else {
                        nobody
                    }
                }
                .environment(\.isBesideTheHive, true)
            }
            .navigationSplitViewStyle(.balanced)
        } else {
            NavigationStack { SessionsView(target: $target) }
        }
    }

    private var nobody: some View {
        VStack(spacing: 6) {
            BeeCharacterView(character: .queen, kind: .scout, still: true).frame(width: 140, height: 140).accessibilityHidden(true)
            Text("Choose an agent").font(.system(.title2, design: .rounded).weight(.bold)).foregroundStyle(Theme.textPrimary)
            Text("Her terminal and your talk with her open here.").font(.subheadline).foregroundStyle(Theme.textSecondary)
        }
        .multilineTextAlignment(.center)
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Theme.background.ignoresSafeArea())
    }
}

extension EnvironmentValues {
    /// The page stands beside the hive and does not lie over it.
    @Entry var isBesideTheHive = false
}

extension View {
    /// Lines that an eye can follow: on a wide glass a list keeps to the middle.
    func readable() -> some View { modifier(ReadableList()) }

    /// The same for a page that is no list.
    func readableColumn() -> some View { frame(maxWidth: ReadableList.widest).frame(maxWidth: .infinity) }
}

private struct ReadableList: ViewModifier {
    static let widest: CGFloat = 700
    @State private var room: CGFloat = 0

    func body(content: Content) -> some View {
        content
            .contentMargins(.horizontal, room > Self.widest + 40 ? (room - Self.widest) / 2 : nil, for: .scrollContent)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { room = $0 }
    }
}
