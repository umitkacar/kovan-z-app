/// Asks for the pairings until the phone gives them out. The word that it is unlocked can have come before the Keychain follows, and
/// it does not come twice, so nobody waits for it alone.
public enum FirstReading {
    /// After so many refusals the person hears why there is nothing to see.
    public static let patience = 4

    @MainActor
    public static func wait(pause: Duration = .seconds(1), read: () -> Bool, isLate: () -> Void) async {
        var refusals = 0
        while !Task.isCancelled, !read() {
            refusals += 1
            if refusals == patience { isLate() }
            try? await Task.sleep(for: pause)
        }
    }
}
