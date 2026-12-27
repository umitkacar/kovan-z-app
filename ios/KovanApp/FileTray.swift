import KovanKit
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// What goes along with my next words, above the field: each file by its name, and whether the computer has it.
struct FileTray: View {
    let files: [FileBasket.Attachment]
    let limits: FileLimits?
    let canRetry: (UUID) -> Bool
    let retry: (UUID) -> Void
    let remove: (UUID) -> Void
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            ForEach(files) { file in
                HStack(spacing: 10) {
                    FileSign(kind: file.kind).foregroundStyle(Theme.color(.honey)).frame(width: 24)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(verbatim: file.name).font(.subheadline).foregroundStyle(Theme.textPrimary).lineLimit(textSize.isAccessibilitySize ? 3 : 1).truncationMode(.middle)
                        Text(verbatim: words(file)).font(.footnote)
                            .foregroundStyle(failed(file) ? Theme.danger : Theme.textSecondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .accessibilityElement(children: .combine)
                    Spacer(minLength: 4)
                    if file.state == .going || file.state == .coming { ProgressView().accessibilityHidden(true) }
                    if failed(file), canRetry(file.id) {
                        button("arrow.clockwise") { retry(file.id) }.accessibilityLabel(Text("Send \(file.name) again"))
                    }
                    button("xmark") { remove(file.id) }.accessibilityLabel(Text("Remove \(file.name)"))
                }
            }
            if files.contains(where: { !$0.kind.isPicture && $0.state != .coming }) {
                Text("The agent reads this file. Send only files whose origin you know.")
                    .font(.footnote).foregroundStyle(Theme.textSecondary).fixedSize(horizontal: false, vertical: true)
                    .padding(.bottom, 4)
            }
        }
        .padding(.leading, 18)
        .padding(.trailing, 8)
        .padding(.top, 6)
    }

    private func button(_ symbol: String, _ run: @escaping () -> Void) -> some View {
        Button(action: run) {
            Image(systemName: symbol).font(.subheadline.weight(.semibold)).foregroundStyle(Theme.textSecondary)
                .frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func failed(_ file: FileBasket.Attachment) -> Bool {
        switch file.state {
        case .failed, .lost: return true
        case .coming, .going, .there: return false
        }
    }

    private func words(_ file: FileBasket.Attachment) -> String {
        switch file.state {
        case .coming: return String(localized: "The phone is reading it", comment: "A photo or file was chosen and is not read yet")
        case .going: return String(localized: "On its way to the computer", comment: "A file is being sent")
        case .there: return String(localized: "On your computer. Not sent to the agent yet.", comment: "The file has arrived")
        case .lost: return String(localized: "Remove it and add it again.")
        case .failed(.tooLong):
            guard let most = limits?.largest(file.kind) else { return String(localized: "This file is too large.") }
            return String(localized: "This file is too large. At most \(Int64(most).formatted(.byteCount(style: .file).locale(AppLanguage.now.locale))) can be sent.")
        case .failed(.wrongKind): return String(localized: "The computer takes photos, PDF and text only.")
        case .failed(.noRoom): return String(localized: "The computer has no room for it.")
        case .failed(.clock): return String(localized: "The clocks of the phone and the computer are too far apart.")
        case .failed(.busy): return String(localized: "Another file is on its way. Try again in a moment.")
        // Whether it broke off or only the answer was lost, nobody knows.
        case .failed(.noAnswer), .failed(.there): return String(localized: "It is not certain that this file has arrived. Try again.")
        case .failed(.hasPlace): return String(localized: "The photo still says where it was taken, so it was not sent.")
        case .failed(.notAllowed): return String(localized: "The computer did not take it.")
        }
    }
}

/// The two kinds of things that can go along, behind one button.
struct AddFile<Look: View>: View {
    let photos: () -> Void
    let documents: () -> Void
    @ViewBuilder let look: Look

    var body: some View {
        Menu {
            Button(action: photos) { Label("Photos", systemImage: "photo.on.rectangle") }
            Button(action: documents) { Label("Photo, PDF or text", systemImage: "doc") }
        } label: { look }
    }
}

struct FileSign: View {
    let kind: FileKind

    var body: some View {
        switch kind {
        case .jpeg, .png: Image(systemName: "photo").accessibilityLabel("Photo")
        case .pdf: Image(systemName: "doc.richtext").accessibilityLabel("PDF")
        case .text: Image(systemName: "doc.text").accessibilityLabel("Text file")
        case .gone, .other: Image(systemName: "doc").accessibilityLabel("File")
        }
    }
}

/// The files of a message in the talk: a sign and a name. The phone does not have the bytes any more.
struct SentFiles: View {
    struct One { let name: String, kind: FileKind }
    let files: [One]
    /// At the right under my words; at the left in a card.
    var isMine = true
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        VStack(alignment: isMine ? .trailing : .leading, spacing: 4) {
            ForEach(Array(files.enumerated()), id: \.offset) { _, file in
                HStack(spacing: 6) {
                    FileSign(kind: file.kind)
                    Text(verbatim: file.name).lineLimit(textSize.isAccessibilitySize ? 3 : 1).truncationMode(.middle)
                    if file.kind == .gone { Text("Not there any more") }
                }
                .font(.footnote)
                .foregroundStyle(Theme.textSecondary)
                .accessibilityElement(children: .combine)
            }
        }
        .frame(maxWidth: .infinity, alignment: isMine ? .trailing : .leading)
        .padding(.leading, isMine ? 56 : 0)
    }
}

/// The two ways to choose something. The system shows its own page, and the app gets only what the person picks: it
/// has no right to the photos and asks for none.
struct FilePicking: ViewModifier {
    @Binding var photos: Bool
    @Binding var documents: Bool
    let places: Int
    /// At the moment of the choice: a place for each, so that nothing is sent without them.
    let expect: (_ names: [String], _ isPhoto: Bool) -> [UUID]
    /// Without data: it cannot be read.
    let take: (_ data: Data?, _ id: UUID, _ isPhoto: Bool) async -> Void
    @State private var picked: [PhotosPickerItem] = []
    @State private var unread = false
    /// So many of more came along.
    @State private var only: Int?

    /// Nothing larger is even read: no computer takes it, and a phone has little memory. A photo gets smaller later.
    private static let largest = 60_000_000

    func body(content: Content) -> some View {
        content
            .photosPicker(isPresented: $photos, selection: $picked, maxSelectionCount: max(1, places), matching: .images)
            .onChange(of: picked) { _, now in
                guard !now.isEmpty else { return }
                picked = []
                let ids = expect(now.map { _ in String(localized: "Photo") + ".jpg" }, true)
                Task {
                    for (item, id) in zip(now, ids) {
                        let data = try? await item.loadTransferable(type: Data.self)
                        if data == nil { unread = true }
                        await take(data, id, true)
                    }
                }
            }
            .fileImporter(isPresented: $documents, allowedContentTypes: [.pdf, .text, .image], allowsMultipleSelection: true) { result in
                guard case .success(let urls) = result else { return }
                let ids = expect(urls.map(\.lastPathComponent), false)
                Task {
                    var added = 0
                    for (url, id) in zip(urls, ids) {
                        let data = await Self.read(url)
                        if data != nil { added += 1 }
                        await take(data, id, false)
                    }
                    // One alert has room for one of both, and the number is that of the files that were read.
                    if ids.count < urls.count { only = added } else if added < ids.count { unread = true }
                }
            }
            .alert(Text("Files added: \(only ?? 0). No more can go at once."), isPresented: .init(get: { only != nil }, set: { if !$0 { only = nil } })) { Button("OK") {} }
            .alert("This file cannot be read", isPresented: $unread) { Button("OK") {} } message: {
                Text("It may be too large, or not on the phone yet.")
            }
    }

    private static func read(_ url: URL) async -> Data? {
        await Task.detached {
            let open = url.startAccessingSecurityScopedResource()
            defer { if open { url.stopAccessingSecurityScopedResource() } }
            guard let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize, size <= largest else { return nil }
            return try? Data(contentsOf: url)
        }.value
    }
}
