import KovanKit
import SwiftUI

extension View {
    /// Asks before a page is opened. An agent writes the words around an address, so the person sees the whole of it, and whose it is.
    func opens(_ address: Binding<WebAddress?>) -> some View { modifier(OpensAddress(address: address)) }
}

private struct OpensAddress: ViewModifier {
    @Binding var address: WebAddress?
    /// The phone's own way out, and not one that a view around has set.
    @Environment(\.openURL) private var open

    func body(content: Content) -> some View {
        content.alert(Text("Open \(address?.host ?? "")?", comment: "The argument is the host of a page, such as example.org"),
                      isPresented: .init(get: { address != nil }, set: { if !$0 { address = nil } }), presenting: address) { page in
            Button("Open in the browser") { open(page.url) }
            #if canImport(UIKit)
            Button("Copy the address") { UIPasteboard.general.string = page.shown }
            #endif
            Button("Cancel", role: .cancel) {}
        } message: { page in
            if page.isOnTheComputer {
                Text(verbatim: page.shown) + Text(verbatim: "\n\n") + Text("This page is on the computer, not on the phone.")
            } else if page.isOpenToOthers {
                Text(verbatim: page.shown) + Text(verbatim: "\n\n") + Text("The way to this page is not encrypted.")
            } else {
                Text(verbatim: page.shown)
            }
        }
    }
}
