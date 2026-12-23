/// Whether what stands on the glass is the picture of now. A key answers what the person sees, so it waits for that.
///
/// At the start the first bytes are the present picture, and an empty glass takes no key. After a pause an old picture
/// stands there. A computer that says when the present one is complete is believed and nothing else: other bytes can be
/// the old picture, drawn anew for another size.
struct Sight {
    var saysPresent = false
    private var isSeen = true
    private var drawn = 0
    /// Looks that the computer has not answered yet. It answers each one, in their order.
    private var unanswered = 0
    /// How much has to be drawn until the picture is the one of now.
    private var end: Int? = 1

    /// Her window is getting another size, and her program draws itself anew.
    private var isChanging = false

    var isFresh: Bool { isSeen && !isChanging && unanswered == 0 && end.map { drawn >= $0 } == true }

    mutating func look(_ visible: Bool) {
        isSeen = visible
        guard visible else { return }
        if saysPresent {
            unanswered += 1
            end = nil
        } else {
            end = drawn + 1
        }
    }

    mutating func present(at bytes: Int) {
        guard unanswered > 0 else { return }
        unanswered -= 1
        if unanswered == 0 { end = max(1, bytes) }
    }

    mutating func changes() { isChanging = true }

    /// - Parameter redraws: the window has another size now, so new bytes are on their way.
    mutating func changed(redraws: Bool) {
        guard isChanging else { return }
        isChanging = false
        if redraws, let was = end { end = max(was, drawn + 1) }
    }

    mutating func drew(until total: Int) { drawn = total }
}
