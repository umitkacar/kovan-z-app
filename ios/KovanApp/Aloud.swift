import SwiftUI

/// What became of something is said to whoever hears the screen. The button that was touched is gone by then, and a sound alone does not say what.
enum Aloud {
    @MainActor static func say(_ words: String) {
        var words = AttributedString(words)
        // The reader's frame moves on at this very moment, and that would cut an ordinary word off.
        words.accessibilitySpeechAnnouncementPriority = .high
        AccessibilityNotification.Announcement(words).post()
    }
}
