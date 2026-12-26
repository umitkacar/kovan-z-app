# What App Store Connect asks, beside the texts

Each answer with the place that makes it true. When that place changes, the answer changes with it. Apple's pages were read on 24 December 2026.

## App information

| Field | Answer | Why |
| --- | --- | --- |
| Primary language | English (U.S.), with Turkish beside it | `store/en-US`, `store/tr` |
| Category | Developer Tools; second Productivity | It is for people who write software with agents |
| Bundle ID | `io.github.umitkacar.kovanz` | `scripts/archive-ios.sh` |
| Content rights | No third-party content | Pictures, bees and sounds are made here (`design/`); the open source libraries are named in the app: Settings, Open source licences |
| Privacy policy | English: https://umitkacar.github.io/kovan-z/gizlilik.html#en · Turkish: https://umitkacar.github.io/kovan-z/gizlilik.html. Both are made out of `docs/privacy.md` | Also in the app: `SettingsView.swift`, "Privacy policy" |
| Support URL | https://github.com/umitkacar/kovan-z-app/blob/main/docs/troubleshooting.md, for Turkish `docs/tr/troubleshooting.md` | It leads to the issues, where a person can write to us |
| Marketing URL | https://github.com/umitkacar/kovan-z-app | |
| Copyright | `2026 Dr. Ümit Kaçar` (`store/copyright.txt`); Apple adds the sign | `NOTICE` |
| Price | Free, no purchases | No `StoreKit` in the project |
| Sign-in required | No | There is no account; the sample hive opens from the first page (`PairView.swift`) |

## Age rating: 4+

| Question | Answer | Why |
| --- | --- | --- |
| Parental controls, age assurance | No | Not there |
| Unrestricted web access | No | No web view in the app; a link is shown whole and opens in the device's browser (`OpensAddress.swift`) |
| User-generated content, social media | No | Nothing is published to anybody |
| Messaging and chat | No | Apple asks about talk between users. Here a person writes to a program on their own computer |
| Shared location, advertising | No | No `CoreLocation`, no advertising library |
| All themes: profanity, horror, substances, dating, medical, sexuality, violence, weapons, gambling, contests, loot boxes | None | The app brings none. A terminal shows what the person's own programs print |

## Privacy: data not collected

Apple calls it collecting when data leaves the device so that the developer or a partner can get at it. Nothing does.

- The app opens connections to the paired computers alone, and each only with the certificate of its pairing: `Client.swift`, `ComputerTerminal.swift`, `Fingerprint.swift`.
- No library for analytics, advertising or crashes: `ios/KovanTerminal/Package.swift` names the one library from outside, the terminal's own (SwiftTerm), by its exact revision.
- `PrivacyInfo.xcprivacy`: no tracking, no collected data, UserDefaults for the app's own settings (CA92.1), the size of files in the app's own folder (C617.1): the terminal's library can look at a picture that a pane names, and `SwiftTermEngine.swift` switches pictures off, so it never does. `scripts/privacy-ios.py` holds the file against the programs.
- An alert goes from the person's own computer to Apple and on to the phone; its content is sealed for the phone (`HiveAlert.swift`). We never see it.
- Tracking: No.

## Encryption

`ITSAppUsesNonExemptEncryption` is `NO` (`ios/KovanApp-Info.plist`). The app uses only what is built into the system: TLS by `URLSession`, `CryptoKit` (SHA-256, P-256 in the Secure Enclave, ChaCha20-Poly1305) and the Keychain. It has no encryption of its own. Apple writes that the use of encryption built into the operating system is typically exempt from uploading documents. It also says that a year-end report to the U.S. government can still be asked of the publisher, and that France has rules of its own. **Both are for the publisher to judge.** If a library with its own encryption comes in, this answer has to be looked at again.

## Rules of the review that touch this app

| Guideline | How it is met |
| --- | --- |
| 2.1 complete, reviewable | The sample hive, and `review_notes.txt` |
| 2.2 no beta | No text says beta or trial. The first version in the store should be called 1.0 |
| 2.3.1 nothing hidden | The note says that alerts exist and why nobody else sees the switch |
| 2.3.3 pictures of the app in use | All are pages of the app |
| 2.3.7 no foreign names in the keywords | `tests/test_store.py` |
| 4.2.7 remote desktop | Our reading: it does not apply, since nothing is mirrored. **A reviewer can see it differently**, because of rule (a), which wants a local network. Then the answer is in the note |
| 4.5.4 alerts not required | Off until the person switches them on |
| 5.1.1 link to the privacy policy in the app | Settings |

## Pictures

Apple requires one set for the iPhone with Dynamic Island (medium display) and, because the app also runs on the iPad, one for the 13 inch iPad ([Screenshot specifications](https://developer.apple.com/help/app-store-connect/reference/app-information/screenshot-specifications), read on 24 December 2026). The set of the large iPhone is no longer required; without it Apple scales another one. At most ten each, no transparency.

| Set | Size | State |
| --- | --- | --- |
| iPhone with Dynamic Island, medium display: **required** | 1206 x 2622 (or 1179 x 2556) | 5 in English, 5 in Turkish |
| iPhone with Dynamic Island, large display: free | 1320 x 2868 | 5 in English, 5 in Turkish |
| iPad 13 inch: **required** | 2752 x 2064 | 4 in English, 4 in Turkish |

They show the sample hive in a window of a Mac in the size of the device, not a photograph of the device. From April 2027 Apple also requires pictures for the iPhone Duo from apps that are built with the iOS 27.1 SDK or a later one.

## Mac and Apple Vision Pro

Under "Pricing and Availability" App Store Connect offers an iPhone app on Macs with Apple silicon and on Apple Vision Pro by itself. **Take both marks away for 1.0.**

Tried on a Mac on 24 December 2026, version 0.5.5 as it would come from the store: the window, the sample hive, an agent's terminal, Settings and a pairing with a computer work. But every page speaks of "this phone", of Face ID and of a passcode; the camera cannot read the code, so it has to be pasted; and the app stands in the folder Applications as `KOVAN.app`, the name of the program that a person at a Mac has already. Who sits at the computer has KOVAN itself. On an Apple Vision Pro nobody has tried it.

## Only the publisher can give

Name, telephone and email for the reviewer. The declaration as a trader for the European Union, which can make an address public. The countries. The two points under Encryption. The button "Submit".
