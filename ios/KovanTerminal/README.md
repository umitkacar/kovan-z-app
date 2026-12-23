# KovanTerminal

The live terminal of an agent on the phone. The computer runs KOVAN's own view of the pane (`machine-join --interactive --own-window`) and sends its bytes; this package draws them and makes bytes for the computer.

- `TerminalEngine` is all the app knows. [SwiftTerm](https://github.com/migueldeicaza/SwiftTerm) (MIT) stands behind it in `SwiftTermEngine.swift`, pinned to exactly 1.99.6.
- **What leaves the phone:** what the person typed, and three answers KOVAN's view asks for: `ESC[0n` ("I have worked off everything before this"), `ESC[?2004;…$y` (paste marks) and `ESC[?1007;2$y` (a swipe never becomes arrow keys). They leave at once and in order: the view judges a paste by whether it came before or after the answer.
- **What does not:** every other reply an engine would give to a program's question (cursor place, colours, titles, clipboard, device names), so nothing a program prints can become input. Pictures, links and the clipboard are off.
- `Tests/KovanTerminalTests/Fixtures/view.json` is a recorded view of a 100x30 pane on a private server; a script printed into it, no agent ran.

Tests run on a Mac: `cd ios/KovanTerminal && swift test` (first run fetches SwiftTerm). Xcode asks once to trust SwiftTerm's build plugin; on the command line it is `-skipPackagePluginValidation`.
