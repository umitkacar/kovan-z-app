import KovanKit
import PDFKit
import SwiftUI

/// A file that she has given: a card in the talk. Nothing of it is on the phone before the tap.
struct GivenCard: View {
    let file: GivenFile
    let isLoading: Bool
    let trouble: GivenShelf.Trouble?
    let open: () -> Void
    let takeOut: () -> Void
    @State private var asks = false

    var body: some View {
        Group {
            if file.canBeShown { Button(action: open) { card }.buttonStyle(.plain) } else { card }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAction(named: Text("Take it out of the talk")) { asks = true }
        .contextMenu {
            Button(role: .destructive) { asks = true } label: { Label("Take it out of the talk", systemImage: "trash") }
        }
        .confirmationDialog("Take this file out of the talk?", isPresented: $asks, titleVisibility: .visible) {
            Button("Take it out of the talk", role: .destructive, action: takeOut)
            Button("Cancel", role: .cancel) {}
        } message: { Text("The copy on the computer goes. Her own file stays.") }
    }

    private var card: some View {
        HStack(spacing: 14) {
            FileSign(kind: file.kind).font(.title2).foregroundStyle(Theme.color(.honey)).frame(width: 34)
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: file.name)
                    .font(.body.weight(.semibold)).foregroundStyle(Theme.textPrimary).lineLimit(2).truncationMode(.middle)
                words
                    .font(.footnote).foregroundStyle(trouble == nil || isLoading ? Theme.textSecondary : Theme.danger)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
            if isLoading { ProgressView().accessibilityHidden(true) }
        }
        .waxCard()
        .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private var words: Text {
        if isLoading { return Text("Loading…") }
        switch trouble {
        case nil where file.canBeShown: return Text(verbatim: size + " · ") + Text("Tap to open")
        case .gone: return Text("This file is not on the computer any more.")
        case .busy: return Text("Another file is on its way. Try again in a moment.")
        case .broken: return Text("The file did not arrive whole. Try again.")
        case .noAnswer: return Text("The computer does not answer")
        case .notShown where file.canBeShown: return Text("This file is too large.")
        case nil, .notShown: return Text("Something this app cannot show")
        }
    }

    private var size: String { Int64(file.size).formatted(.byteCount(style: .file).locale(AppLanguage.now.locale)) }
}

/// One file of hers, shown by the phone itself. It is a page of the stack and no sheet over it: so the door of the app and
/// the blur of the app switcher cover it like every other page.
struct GivenPage: View {
    let shown: GivenShelf.Shown
    @State private var content: Content?
    @State private var shares = false
    @State private var address: WebAddress?
    @Environment(\.scenePhase) private var scene

    private enum Content {
        case pages(PDFDocument, isPicture: Bool)
        case words(String), letters(String)
        case none
    }

    var body: some View {
        Group {
            switch content {
            case nil: ProgressView()
            case .pages(let document, let isPicture): Pages(document: document, isPicture: isPicture) { address = WebAddress($0.absoluteString) }
            case .words(let text): ScrollView { TalkBlocks(text).padding(.horizontal, 16).padding(.vertical, 12).readableColumn() }
            case .letters(let text): Letters(text: text)
            case Content.none?: ContentUnavailableView("This file could not be opened.", systemImage: "doc")
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Theme.background.ignoresSafeArea())
        .navigationTitle(Text(verbatim: shown.file.name))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if shown.place != nil {
                ToolbarItem(placement: .primaryAction) {
                    Button { shares = true } label: { Label("Share", systemImage: "square.and.arrow.up") }
                }
            }
        }
        .sheet(isPresented: $shares) {
            if let place = shown.place { Sharing(place: place).presentationDetents([.medium, .large]).ignoresSafeArea() }
        }
        // It lies over the door of the app, so it does not wait there.
        .onChange(of: scene) { _, now in if now == .background { shares = false } }
        .opens($address)
        .onAppear { Turning.allow(true) }
        .onDisappear { Turning.allow(false) }
        .task { if content == nil { content = await Self.content(of: shown) } }
    }

    private struct Picture: @unchecked Sendable { let image: CGImage? }

    private static func content(of shown: GivenShelf.Shown) async -> Content {
        let data = shown.data
        switch shown.file.kind {
        case .pdf:
            guard let document = PDFDocument(data: data), document.pageCount > 0 else { return .none }
            return .pages(document, isPicture: false)
        case .jpeg, .png:
            let picture = await Task.detached { Picture(image: FileForm.picture(data)) }.value
            let document = PDFDocument()
            guard let image = picture.image, let page = PDFPage(image: UIImage(cgImage: image)) else { return .none }
            document.insert(page, at: 0)
            return .pages(document, isPicture: true)
        case .text:
            guard let text = String(data: data, encoding: .utf8).map(TalkText.clean) else { return .none }
            // Her notes read like her words. Of a table or a log every column counts.
            return shown.file.name.lowercased().hasSuffix(".md") && data.count <= 100_000 ? .words(text) : .letters(text)
        case .gone, .other: return .none
        }
    }
}

/// Pages to read and to enlarge. A picture is a page too.
private struct Pages: UIViewRepresentable {
    let document: PDFDocument
    let isPicture: Bool
    /// An address in the file. The phone opens none by itself.
    let tapped: (URL) -> Void

    func makeUIView(context: Context) -> PDFView {
        let view = PDFView()
        view.delegate = context.coordinator
        view.backgroundColor = UIColor(Theme.background)
        view.displayMode = isPicture ? .singlePage : .singlePageContinuous
        view.pageShadowsEnabled = !isPicture
        view.document = document
        view.autoScales = true
        return view
    }
    func updateUIView(_ view: PDFView, context: Context) { context.coordinator.tapped = tapped }
    func makeCoordinator() -> Asker { Asker(tapped) }

    final class Asker: NSObject, PDFViewDelegate {
        var tapped: (URL) -> Void
        init(_ tapped: @escaping (URL) -> Void) { self.tapped = tapped }
        func pdfViewWillClick(onLink sender: PDFView, with url: URL) { tapped(url) }
    }
}

/// A text as it is, a megabyte too: only what is on the screen is drawn. No address in it can be touched.
private struct Letters: UIViewRepresentable {
    let text: String

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.isEditable = false
        view.dataDetectorTypes = []
        view.backgroundColor = UIColor(Theme.background)
        view.textColor = UIColor(Theme.textPrimary)
        view.font = UIFontMetrics(forTextStyle: .callout).scaledFont(for: .monospacedSystemFont(ofSize: 14, weight: .regular))
        view.adjustsFontForContentSizeCategory = true
        view.textContainerInset = .init(top: 12, left: 12, bottom: 24, right: 12)
        view.text = text
        return view
    }
    func updateUIView(_ view: UITextView, context: Context) {}
}

/// The phone's own page: here a person keeps the file or passes it on. The app does neither.
private struct Sharing: UIViewControllerRepresentable {
    let place: URL
    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: [place], applicationActivities: nil) }
    func updateUIViewController(_ page: UIActivityViewController, context: Context) {}
}
