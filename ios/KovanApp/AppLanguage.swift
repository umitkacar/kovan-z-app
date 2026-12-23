import Foundation
import SwiftUI

/// The language of the app: the phone's, or one the person chose in Settings. It changes at once, without a restart.
///
/// The choice is kept where iOS keeps its own setting for an app (`AppleLanguages` in the app's defaults). So the
/// language in iOS Settings and the one here are the same thing, and iOS's own dialogs follow at the next start.
///
/// Two kinds of text need two ways. `Text("...")` follows the locale of its environment. `String(localized:)` asks the
/// main bundle, which stays in the language of the start: the initializers below ask the chosen one instead, so
/// every call in the app is right without a word more.
enum AppLanguage: String, CaseIterable, Identifiable {
    case phone = "", english = "en", turkish = "tr"

    var id: String { rawValue }

    static let key = "AppleLanguages"
    static let offered = ["en", "tr"]

    /// What the person chose for this app; `phone` when nothing was chosen or it is not a language of this app.
    static func chosen(in defaults: UserDefaults = .standard, domain: String? = Bundle.main.bundleIdentifier) -> AppLanguage {
        let own = domain.flatMap { defaults.persistentDomain(forName: $0)?[key] as? [String] }
        guard let first = own?.first else { return .phone }
        return AppLanguage(rawValue: Locale(identifier: first).language.languageCode?.identifier ?? "") ?? .phone
    }

    func choose(in defaults: UserDefaults = .standard) {
        if self == .phone { defaults.removeObject(forKey: Self.key) } else { defaults.set([rawValue], forKey: Self.key) }
        Self.now = Self.effective(in: defaults)
    }

    /// The language on the screen, its texts and its locale. Times keep the region and the clock of the phone.
    struct Now {
        let code: String
        let bundle: Bundle
        let locale: Locale
    }

    private(set) static var now = effective()

    private static func effective(in defaults: UserDefaults = .standard) -> Now {
        // `phone` leaves the list of the phone itself, which may name a language this app does not have.
        let wanted = defaults.stringArray(forKey: key) ?? Locale.preferredLanguages
        let code = Bundle.preferredLocalizations(from: offered, forPreferences: wanted).first ?? "en"
        var parts = Locale.Components(locale: .current)
        parts.languageComponents.languageCode = Locale.LanguageCode(code)
        parts.languageComponents.script = nil
        let bundle = Bundle.main.path(forResource: code, ofType: "lproj").flatMap(Bundle.init(path:)) ?? .main
        return Now(code: code, bundle: bundle, locale: Locale(components: parts))
    }
}

/// What Settings shows and changes; the root of the app draws itself again when it changes.
@MainActor
final class LanguageChoice: ObservableObject {
    @Published var language = AppLanguage.chosen() {
        didSet { if language != oldValue { language.choose() } }
    }
}

extension Date {
    /// The time of day in the language on the screen: `formatted(date:time:)` alone keeps the language of the start.
    func timeText(_ style: Date.FormatStyle.TimeStyle) -> String {
        formatted(Date.FormatStyle(date: .omitted, time: style).locale(AppLanguage.now.locale))
    }

    /// The same, with the day when it is not today: a reading of yesterday must not look like one of now.
    func momentText(_ style: Date.FormatStyle.TimeStyle, now: Date = .now) -> String {
        if Calendar.current.isDate(self, inSameDayAs: now) { return timeText(style) }
        return formatted(Date.FormatStyle(date: .omitted, time: style).day().month(.wide).locale(AppLanguage.now.locale))
    }
}

extension String {
    /// Closer than Foundation's initializer of the same name, so `String(localized: "...")` in this app means this one.
    init(localized key: String.LocalizationValue, comment: StaticString? = nil) {
        self.init(localized: key, bundle: AppLanguage.now.bundle, locale: AppLanguage.now.locale, comment: comment)
    }

    init(localized key: StaticString, defaultValue: String.LocalizationValue, comment: StaticString? = nil) {
        self.init(localized: key, defaultValue: defaultValue, bundle: AppLanguage.now.bundle, locale: AppLanguage.now.locale, comment: comment)
    }
}
