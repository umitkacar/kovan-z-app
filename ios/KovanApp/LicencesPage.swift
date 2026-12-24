import SwiftUI

/// Whose work goes along inside this app, in the words that its authors ask to be kept. Each file of Licences/ is one of them.
struct LicencesPage: View {
    private struct Part: Identifiable {
        let id: String, words: String
    }

    @State private var parts: [Part] = []

    /// Every word and every paragraph stays. Only the ends of lines go that were set for a wide page; each name keeps its own.
    static func flowing(_ text: String) -> String {
        text.replacing(#/([^\n])\n(?!\n|Copyright)/#) { "\($0.output.1) " }.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var body: some View {
        Form {
            Section {} footer: { Quiet { Text("Hive-Z carries the work of others. These are their names and their terms, in their own words.") } }
            ForEach(parts) { part in
                Section {
                    Text(verbatim: part.words).font(.footnote).foregroundStyle(Theme.textSecondary).textSelection(.enabled).environment(\.locale, Locale(identifier: "en"))
                } header: { Quiet { Text(verbatim: part.id) } }
                .waxRows()
            }
        }
        .hiveGround()
        .navigationTitle(String(localized: "Open source licences"))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            parts = (Bundle.main.urls(forResourcesWithExtension: "txt", subdirectory: nil) ?? []).compactMap { file in
                (try? String(contentsOf: file, encoding: .utf8)).map { Part(id: file.deletingPathExtension().lastPathComponent, words: Self.flowing($0)) }
            }.sorted { $0.id < $1.id }
        }
    }
}
