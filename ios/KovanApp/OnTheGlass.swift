import SwiftUI

/// Tells whether something stands on the glass. Behind another tab or page it does not, and when that has gone it stands there again though its
/// place has never changed: the system speaks of a place only when it is another one.
struct OnTheGlass: ViewModifier {
    let tell: (Bool) -> Void
    let isThere: @Sendable (GeometryProxy) -> Bool
    @State private var hasPlace = false
    @State private var isDrawn = false

    func body(content: Content) -> some View {
        content
            .onGeometryChange(for: Bool.self, of: isThere) { hasPlace = $0 }
            .onAppear { isDrawn = true }
            .onDisappear {
                isDrawn = false
                tell(false)
            }
            .onChange(of: hasPlace && isDrawn, initial: true) { _, now in tell(now) }
    }
}
